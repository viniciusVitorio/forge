package forge.game.extendedlog;

import java.util.List;
import java.util.Map;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import forge.card.MagicColor;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.mana.ManaPool;
import forge.game.phase.PhaseHandler;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/** The visible board and every hand at one moment. Holds no engine object, so later changes cannot alter it. */
public record StateSnapshot(int turn, String phase, List<PlayerState> players) {

    /**
     * @param hand                 private to its owner while the game runs
     * @param manaPool             floating mana by color symbol (W, U, B, R, G, C)
     * @param untappedManaSources  ids of untapped permanents with a mana ability
     */
    public record PlayerState(int playerId, int life, int librarySize, List<LoggedCard> hand,
                              List<LoggedCard> battlefield, List<LoggedCard> graveyard, List<LoggedCard> exile,
                              Map<String, Integer> manaPool, List<Integer> untappedManaSources) {
    }

    private static final String[] MANA_SYMBOLS = {"W", "U", "B", "R", "G", "C"};

    public static StateSnapshot capture(final Game game) {
        final ImmutableList.Builder<PlayerState> players = ImmutableList.builder();
        for (final Player p : game.getRegisteredPlayers()) {
            players.add(capture(p));
        }
        final PhaseHandler ph = game.getPhaseHandler();
        return new StateSnapshot(ph.getTurn(), ph.getPhase() == null ? null : ph.getPhase().name(), players.build());
    }

    private static PlayerState capture(final Player p) {
        final ImmutableList.Builder<Integer> sources = ImmutableList.builder();
        for (final Card c : p.getCardsIn(ZoneType.Battlefield)) {
            if (!c.isTapped() && !c.getManaAbilities().isEmpty()) {
                sources.add(c.getId());
            }
        }
        final ManaPool pool = p.getManaPool();
        final ImmutableMap.Builder<String, Integer> mana = ImmutableMap.builder();
        for (int i = 0; i < MagicColor.WUBRGC.length; i++) {
            final int amount = pool.getAmountOfColor(MagicColor.WUBRGC[i]);
            if (amount > 0) {
                mana.put(MANA_SYMBOLS[i], amount);
            }
        }
        return new PlayerState(p.getId(), p.getLife(), p.getCardsIn(ZoneType.Library).size(),
                LoggedCard.listOf(p.getCardsIn(ZoneType.Hand)),
                LoggedCard.listOf(p.getCardsIn(ZoneType.Battlefield)),
                LoggedCard.listOf(p.getCardsIn(ZoneType.Graveyard)),
                LoggedCard.listOf(p.getCardsIn(ZoneType.Exile)),
                mana.build(), sources.build());
    }
}
