package forge.game.extendedlog;

import java.util.ArrayList;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameStage;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.event.GameEventPlayerPriority;
import forge.game.mulligan.MulliganService;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.spellability.SpellAbility;
import forge.game.undo.UndoManager;
import forge.game.zone.ZoneType;

public class ExtendedGameLogTest extends AITest {

    private static List<ExtendedLogEntry> ofType(final List<ExtendedLogEntry> entries, final ExtendedLogEntryType type) {
        final List<ExtendedLogEntry> result = new ArrayList<>();
        for (final ExtendedLogEntry e : entries) {
            if (e.type() == type) {
                result.add(e);
            }
        }
        return result;
    }

    private static List<Integer> ids(final List<LoggedCard> cards) {
        final List<Integer> result = new ArrayList<>();
        for (final LoggedCard c : cards) {
            result.add(c.id());
        }
        return result;
    }

    private static List<Integer> cardIds(final Iterable<Card> cards) {
        final List<Integer> result = new ArrayList<>();
        for (final Card c : cards) {
            result.add(c.getId());
        }
        return result;
    }

    private static List<ExtendedLogEntry> endAndRead(final Game game) {
        game.setGameOver(GameEndReason.Draw);
        return game.getExtendedLog().getEntries();
    }

    private void resolve(final Card spell, final Player p) {
        final SpellAbility sa = spell.getFirstSpellAbility();
        sa.setActivatingPlayer(p);
        AbilityUtils.resolve(sa);
    }

    @Test
    public void hiddenCardsCannotBeReadBeforeTheGameIsOver() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        fillLibrary(p, 3);
        game.enableExtendedLog();
        p.drawCard();

        try {
            game.getExtendedLog().getEntries();
            AssertJUnit.fail("entries must stay unreadable while the game runs");
        } catch (final IllegalStateException expected) {
            // hidden information
        }

        final List<ExtendedLogEntry> entries = endAndRead(game);
        final ExtendedLogEntry draw = ofType(entries, ExtendedLogEntryType.DRAW).get(0);
        AssertJUnit.assertTrue(draw.hidden());
        AssertJUnit.assertEquals(cardIds(p.getCardsIn(ZoneType.Hand)), ids(draw.cards().get(ExtendedGameLog.HAND)));
        AssertJUnit.assertTrue(game.getExtendedLog().getResult().draw());
        AssertJUnit.assertEquals(1, ofType(entries, ExtendedLogEntryType.GAME_RESULT).size());
    }

    @Test
    public void scryAndSurveilRecordTheCardsSeenAndWhereTheyWent() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        fillLibrary(p, 5);
        final Card opt = addCardToZone("Opt", p, ZoneType.Hand);
        final Card consider = addCardToZone("Consider", p, ZoneType.Hand);
        game.enableExtendedLog();

        final int topBeforeScry = p.getCardsIn(ZoneType.Library).get(0).getId();
        resolve(opt, p);
        final int topBeforeSurveil = p.getCardsIn(ZoneType.Library).get(0).getId();
        resolve(consider, p);

        final List<ExtendedLogEntry> entries = endAndRead(game);
        final ExtendedLogEntry scry = ofType(entries, ExtendedLogEntryType.SCRY).get(0);
        AssertJUnit.assertEquals(List.of(topBeforeScry), ids(scry.cards().get(ExtendedGameLog.LOOKED)));
        AssertJUnit.assertEquals(1, scry.cards().get(ExtendedGameLog.TOP).size()
                + scry.cards().get(ExtendedGameLog.BOTTOM).size());
        AssertJUnit.assertEquals("Opt", scry.source());

        final ExtendedLogEntry surveil = ofType(entries, ExtendedLogEntryType.SURVEIL).get(0);
        AssertJUnit.assertEquals(List.of(topBeforeSurveil), ids(surveil.cards().get(ExtendedGameLog.LOOKED)));
        AssertJUnit.assertEquals(1, surveil.cards().get(ExtendedGameLog.TOP).size()
                + surveil.cards().get(ExtendedGameLog.GRAVEYARD).size());
    }

    @Test
    public void librarySearchRecordsTheChoicesByNameNotLibraryOrder() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        addCardToZone("Mountain", p, ZoneType.Library);
        addCardToZone("Island", p, ZoneType.Library);
        addCardToZone("Forest", p, ZoneType.Library);
        final Card tutor = addCardToZone("Demonic Tutor", p, ZoneType.Hand);
        game.enableExtendedLog();

        resolve(tutor, p);

        final ExtendedLogEntry search = ofType(endAndRead(game), ExtendedLogEntryType.LIBRARY_SEARCH).get(0);
        final List<String> names = new ArrayList<>();
        for (final LoggedCard c : search.cards().get(ExtendedGameLog.AVAILABLE)) {
            names.add(c.name());
        }
        AssertJUnit.assertEquals(List.of("Forest", "Island", "Mountain"), names);
        final List<LoggedCard> chosen = search.cards().get(ExtendedGameLog.CHOSEN);
        AssertJUnit.assertEquals(1, chosen.size());
        AssertJUnit.assertTrue(cardIds(p.getCardsIn(ZoneType.Hand)).contains(chosen.get(0).id()));
    }

    @Test
    public void digRecordsTheCardsLookedAtAndTheOneTaken() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        fillLibrary(p, 6);
        final Card impulse = addCardToZone("Impulse", p, ZoneType.Hand);
        game.enableExtendedLog();
        final List<Integer> topFour = cardIds(p.getCardsIn(ZoneType.Library, 4));

        resolve(impulse, p);

        final ExtendedLogEntry dig = ofType(endAndRead(game), ExtendedLogEntryType.DIG).get(0);
        AssertJUnit.assertEquals(topFour, ids(dig.cards().get(ExtendedGameLog.LOOKED)));
        AssertJUnit.assertEquals(1, dig.cards().get(ExtendedGameLog.CHOSEN).size());
        AssertJUnit.assertTrue(dig.hidden());
    }

    @Test
    public void prioritySnapshotsSkipRepeatsAndDoNotFollowLaterChanges() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        final Card mountain = addCard("Mountain", p);
        game.enableExtendedLog();
        final PlayerView pv = PlayerView.get(p);
        final GameEventPlayerPriority priority =
                new GameEventPlayerPriority(pv, game.getPhaseHandler().getPhase(), pv);

        game.fireEvent(priority);
        game.fireEvent(priority);
        mountain.tap(true, null, null);
        game.fireEvent(priority);

        final List<ExtendedLogEntry> snapshots = ofType(endAndRead(game), ExtendedLogEntryType.PRIORITY_SNAPSHOT);
        AssertJUnit.assertEquals("an unchanged state is kept once", 2, snapshots.size());
        final StateSnapshot.PlayerState before = playerState(snapshots.get(0).snapshot(), p);
        final StateSnapshot.PlayerState after = playerState(snapshots.get(1).snapshot(), p);
        AssertJUnit.assertEquals(List.of(mountain.getId()), before.untappedManaSources());
        AssertJUnit.assertFalse("the first snapshot must not see the later tap", before.battlefield().get(0).tapped());
        AssertJUnit.assertTrue(after.untappedManaSources().isEmpty());
        AssertJUnit.assertTrue(after.battlefield().get(0).tapped());
    }

    private static StateSnapshot.PlayerState playerState(final StateSnapshot s, final Player p) {
        for (final StateSnapshot.PlayerState ps : s.players()) {
            if (ps.playerId() == p.getId()) {
                return ps;
            }
        }
        throw new AssertionError("no state for " + p);
    }

    @Test
    public void rollbackDropsEntriesOfTheUndoneAction() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        final Card bolt = addCardToZone("Lightning Bolt", p, ZoneType.Hand);
        game.getAction().checkStateEffects(true);
        game.enableExtendedLog();

        final UndoManager.Mark mark = game.getUndoManager().markForRollback(game);
        AssertJUnit.assertNotNull(mark);
        game.getAction().moveToGraveyard(bolt, null);
        AssertJUnit.assertEquals(1, game.getExtendedLog().size());
        AssertJUnit.assertTrue(game.getUndoManager().rollbackTo(game, mark));

        AssertJUnit.assertTrue(ofType(endAndRead(game), ExtendedLogEntryType.HAND_CHANGE).isEmpty());
    }

    @Test
    public void mulliganRecordsTheOpeningAndTheKeptHand() {
        final Game game = initAndCreateGame();
        game.enableExtendedLog();
        game.setAge(GameStage.Mulligan);
        for (final Player p : game.getPlayers()) {
            for (int i = 0; i < 20; i++) {
                addCardToZone(i % 2 == 0 ? "Mountain" : "Runeclaw Bear", p, ZoneType.Library);
            }
            p.drawCards(7);
        }

        new MulliganService(game.getPlayers().get(0)).perform();
        final List<List<Integer>> keptHands = new ArrayList<>();
        for (final Player p : game.getPlayers()) {
            keptHands.add(cardIds(p.getCardsIn(ZoneType.Hand)));
        }

        final List<ExtendedLogEntry> entries = endAndRead(game);
        AssertJUnit.assertTrue("opening draws are not mid-game draws", ofType(entries, ExtendedLogEntryType.DRAW).isEmpty());
        final List<ExtendedLogEntry> opening = ofType(entries, ExtendedLogEntryType.OPENING_HAND);
        final List<ExtendedLogEntry> kept = ofType(entries, ExtendedLogEntryType.MULLIGAN_KEPT);
        AssertJUnit.assertEquals(2, opening.size());
        AssertJUnit.assertEquals(2, kept.size());
        for (final ExtendedLogEntry e : opening) {
            AssertJUnit.assertEquals(7, e.cards().get(ExtendedGameLog.HAND).size());
        }
        for (int i = 0; i < game.getPlayers().size(); i++) {
            final Player p = game.getPlayers().get(i);
            for (final ExtendedLogEntry e : kept) {
                if (e.playerId() == p.getId()) {
                    AssertJUnit.assertEquals(keptHands.get(i), ids(e.cards().get(ExtendedGameLog.HAND)));
                }
            }
        }
    }
}
