package forge.game.extendedlog;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.eventbus.Subscribe;

import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameOutcome;
import forge.game.GameStage;
import forge.game.card.Card;
import forge.game.event.GameEvent;
import forge.game.event.GameEventCardChangeZone;
import forge.game.event.GameEventGameOutcome;
import forge.game.event.GameEventPlayerPriority;
import forge.game.event.IGameEventVisitor;
import forge.game.phase.PhaseHandler;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.BuildInfo;

/**
 * Structured record of one game for later analysis: what each player saw and decided, with a snapshot of the state
 * whenever a player receives priority. Off unless {@link Game#enableExtendedLog()} was called, and separate from the
 * {@link forge.game.GameLog} shown in the UI.
 *
 * <p>Hidden cards (hands, scry, searches) are recorded for every player, so nothing can be read back before the game
 * is over. Entries written after an undo or rollback checkpoint are dropped together with the game state.
 */
public class ExtendedGameLog extends IGameEventVisitor.Base<Void> {
    public static final int SCHEMA_VERSION = 1;

    public static final String HAND = "hand";
    public static final String CARD = "card";
    public static final String LOOKED = "looked";
    public static final String AVAILABLE = "available";
    public static final String CHOSEN = "chosen";
    public static final String TOP = "top";
    public static final String BOTTOM = "bottom";
    public static final String GRAVEYARD = "graveyard";

    public record LoggedPlayer(int id, String name, boolean ai) {}
    public record Result(boolean draw, int winnerPlayerId, String reason, int lastTurn) {}

    private final Game game;
    private final String gameId = UUID.randomUUID().toString();
    private final String forgeVersion = BuildInfo.getVersionString();
    private final long startedAt = System.currentTimeMillis();
    private final List<LoggedPlayer> players;

    private final List<ExtendedLogEntry> entries = new ArrayList<>();
    private long nextId = 1;
    private StateSnapshot lastSnapshot;
    private long endedAt = -1;
    private Result result;

    public ExtendedGameLog(final Game game0) {
        game = game0;
        final ImmutableList.Builder<LoggedPlayer> b = ImmutableList.builder();
        for (final Player p : game.getRegisteredPlayers()) {
            b.add(new LoggedPlayer(p.getId(), p.getName(), p.isAI()));
        }
        players = b.build();
    }

    // ---- read access: only once nothing is hidden any more

    public String getGameId() { return gameId; }
    public String getForgeVersion() { return forgeVersion; }
    public long getStartedAt() { return startedAt; }
    public List<LoggedPlayer> getPlayers() { return players; }

    public long getEndedAt() {
        requireGameOver();
        return endedAt;
    }

    public Result getResult() {
        requireGameOver();
        return result;
    }

    public List<ExtendedLogEntry> getEntries() {
        requireGameOver();
        synchronized (entries) {
            return ImmutableList.copyOf(entries);
        }
    }

    private void requireGameOver() {
        if (!game.isGameOver()) {
            throw new IllegalStateException("The extended log holds hidden information until the game is over");
        }
    }

    // ---- rollback support

    public int size() {
        synchronized (entries) {
            return entries.size();
        }
    }

    /** Undo support: drops every entry added after the log had {@code size} entries. */
    public void truncateTo(final int size) {
        synchronized (entries) {
            if (size < 0 || size >= entries.size()) {
                return;
            }
            entries.subList(size, entries.size()).clear();
            lastSnapshot = null; // the restored state may differ from the last one kept
        }
    }

    // ---- engine hooks

    public void recordOpeningHand(final Player p) {
        add(ExtendedLogEntryType.OPENING_HAND, p, true, null, null, ImmutableMap.of(HAND, hand(p)));
    }

    public void recordMulliganDecision(final Player p, final boolean keep) {
        add(ExtendedLogEntryType.MULLIGAN_DECISION, p, true, null, keep ? "KEEP" : "MULLIGAN",
                ImmutableMap.of(HAND, hand(p)));
    }

    public void recordMulliganBottom(final Player p, final Iterable<Card> cards) {
        add(ExtendedLogEntryType.MULLIGAN_BOTTOM, p, true, null, null,
                ImmutableMap.of(BOTTOM, LoggedCard.listOf(cards), HAND, hand(p)));
    }

    public void recordMulliganKept(final Player p) {
        add(ExtendedLogEntryType.MULLIGAN_KEPT, p, true, null, null, ImmutableMap.of(HAND, hand(p)));
    }

    public void recordDraw(final Player p, final Iterable<Card> drawn, final SpellAbility cause) {
        if (game.getAge() != GameStage.Play) {
            return; // the opening hand is recorded by the mulligan entries
        }
        add(ExtendedLogEntryType.DRAW, p, true, sourceName(cause), null,
                ImmutableMap.of(CARD, LoggedCard.listOf(drawn), HAND, hand(p)));
    }

    public void recordScry(final Player p, final Iterable<Card> looked, final Iterable<Card> top,
                           final Iterable<Card> bottom, final SpellAbility cause) {
        add(ExtendedLogEntryType.SCRY, p, true, sourceName(cause), null, ImmutableMap.of(
                LOOKED, LoggedCard.listOf(looked), TOP, LoggedCard.listOf(top), BOTTOM, LoggedCard.listOf(bottom)));
    }

    public void recordSurveil(final Player p, final Iterable<Card> looked, final Iterable<Card> top,
                              final Iterable<Card> graveyard, final SpellAbility cause) {
        add(ExtendedLogEntryType.SURVEIL, p, true, sourceName(cause), null, ImmutableMap.of(
                LOOKED, LoggedCard.listOf(looked), TOP, LoggedCard.listOf(top),
                GRAVEYARD, LoggedCard.listOf(graveyard)));
    }

    /** The searcher sees the choosable cards but not the library order, so they are kept sorted by name. */
    public void recordLibrarySearch(final Player searcher, final Player libraryOwner, final Iterable<Card> available,
                                    final Iterable<Card> chosen, final SpellAbility cause) {
        add(ExtendedLogEntryType.LIBRARY_SEARCH, searcher, true, sourceName(cause),
                "libraryOwner=" + libraryOwner.getId(), ImmutableMap.of(
                        AVAILABLE, LoggedCard.sortedListOf(available), CHOSEN, LoggedCard.listOf(chosen)));
    }

    /** Looking at the top cards of a library and choosing some of them (Impulse, Anticipate, ...). */
    public void recordDig(final Player chooser, final Iterable<Card> looked, final Iterable<Card> chosen,
                          final boolean revealed, final SpellAbility cause) {
        add(ExtendedLogEntryType.DIG, chooser, !revealed, sourceName(cause), null, ImmutableMap.of(
                LOOKED, LoggedCard.listOf(looked), CHOSEN, LoggedCard.listOf(chosen)));
    }

    // ---- game events

    @Subscribe
    public void receive(final GameEvent ev) {
        ev.visit(this);
    }

    @Override
    public Void visit(final GameEventCardChangeZone ev) {
        if (game.getAge() != GameStage.Play || ev.card() == null || ev.from() == null || ev.to() == null) {
            return null;
        }
        final boolean fromHand = ev.from().zoneType() == ZoneType.Hand;
        final boolean toHand = ev.to().zoneType() == ZoneType.Hand;
        if (fromHand == toHand) {
            return null;
        }
        final Player owner = game.getPlayer(toHand ? ev.to().player() : ev.from().player());
        final Card c = game.findById(ev.card().getId());
        if (owner == null || c == null) {
            return null;
        }
        add(ExtendedLogEntryType.HAND_CHANGE, owner, true, null, ev.from().zoneType() + "->" + ev.to().zoneType(),
                ImmutableMap.of(CARD, ImmutableList.of(LoggedCard.of(c)), HAND, hand(owner)));
        return null;
    }

    /** Players decide when they get priority, so this is where the state and the mana they can use are kept. */
    @Override
    public Void visit(final GameEventPlayerPriority ev) {
        final StateSnapshot snapshot = StateSnapshot.capture(game);
        synchronized (entries) {
            if (snapshot.equals(lastSnapshot)) {
                return null;
            }
            lastSnapshot = snapshot;
        }
        final Player p = ev.priority() == null ? null : game.getPlayer(ev.priority());
        add(ExtendedLogEntryType.PRIORITY_SNAPSHOT, p, false, null, null, ImmutableMap.of(), snapshot);
        return null;
    }

    @Override
    public Void visit(final GameEventGameOutcome ev) {
        final GameOutcome outcome = game.getOutcome();
        if (outcome == null) {
            return null;
        }
        final boolean draw = outcome.isDraw() || outcome.getWinCondition() == GameEndReason.Draw;
        int winner = -1;
        if (!draw && outcome.getWinningPlayer() != null) {
            for (final Player p : game.getRegisteredPlayers()) {
                if (p.getRegisteredPlayer() == outcome.getWinningPlayer()) {
                    winner = p.getId();
                }
            }
        }
        result = new Result(draw, winner, String.valueOf(outcome.getWinCondition()),
                outcome.getLastTurnNumber());
        endedAt = System.currentTimeMillis();
        add(ExtendedLogEntryType.GAME_RESULT, null, false, null, result.reason(), ImmutableMap.of(),
                StateSnapshot.capture(game));
        return null;
    }

    // ---- helpers

    private static List<LoggedCard> hand(final Player p) {
        return LoggedCard.listOf(p.getCardsIn(ZoneType.Hand));
    }

    private static String sourceName(final SpellAbility sa) {
        return sa == null || sa.getHostCard() == null ? null : sa.getHostCard().getName();
    }

    private void add(final ExtendedLogEntryType type, final Player p, final boolean hidden, final String source,
                     final String detail, final Map<String, List<LoggedCard>> cards) {
        add(type, p, hidden, source, detail, cards, null);
    }

    private void add(final ExtendedLogEntryType type, final Player p, final boolean hidden, final String source,
                     final String detail, final Map<String, List<LoggedCard>> cards, final StateSnapshot snapshot) {
        final PhaseHandler ph = game.getPhaseHandler();
        final String phase = ph.getPhase() == null ? null : ph.getPhase().name();
        synchronized (entries) {
            entries.add(new ExtendedLogEntry(nextId++, type, System.currentTimeMillis(), ph.getTurn(), phase,
                    p == null ? -1 : p.getId(), hidden, source, detail, cards, snapshot));
        }
    }
}
