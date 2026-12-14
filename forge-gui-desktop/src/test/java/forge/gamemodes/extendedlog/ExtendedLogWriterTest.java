package forge.gamemodes.extendedlog;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.ai.AITest;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.card.Card;
import forge.game.event.GameEventPlayerPriority;
import forge.game.extendedlog.ExtendedGameLog;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.zone.ZoneType;

public class ExtendedLogWriterTest extends AITest {

    @Test
    public void writesNothingWhileTheGameRunsAndTheWholeLogAfterwards() throws IOException {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        fillLibrary(p, 3);
        addCard("Mountain", p);
        game.enableExtendedLog();
        p.drawCard();
        final PlayerView pv = PlayerView.get(p);
        game.fireEvent(new GameEventPlayerPriority(pv, game.getPhaseHandler().getPhase(), pv));

        final File file = File.createTempFile("gamelog", ".json");
        file.deleteOnExit();
        try {
            ExtendedLogWriter.write(game, file);
            AssertJUnit.fail("hidden cards must not be written before the game is over");
        } catch (final IllegalStateException expected) {
            AssertJUnit.assertEquals(0, file.length());
        }

        game.setGameOver(GameEndReason.Draw);
        ExtendedLogWriter.write(game, file);

        final JsonObject root = JsonParser.parseString(
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        AssertJUnit.assertEquals(ExtendedGameLog.SCHEMA_VERSION, root.get("schemaVersion").getAsInt());
        AssertJUnit.assertEquals(game.getExtendedLog().getGameId(), root.get("gameId").getAsString());
        AssertJUnit.assertEquals(2, root.getAsJsonArray("players").size());
        AssertJUnit.assertTrue(root.getAsJsonObject("result").get("draw").getAsBoolean());

        final Card drawn = p.getCardsIn(ZoneType.Hand).get(0);
        boolean drawFound = false;
        long snapshotId = -1;
        for (final JsonElement el : root.getAsJsonArray("events")) {
            final JsonObject ev = el.getAsJsonObject();
            if ("DRAW".equals(ev.get("type").getAsString())) {
                final JsonObject ref = ev.getAsJsonObject("cards").getAsJsonArray(ExtendedGameLog.CARD)
                        .get(0).getAsJsonObject();
                drawFound = ref.get("id").getAsInt() == drawn.getId();
                AssertJUnit.assertFalse("names live in the card list, not in each reference", ref.has("name"));
            }
            if ("PRIORITY_SNAPSHOT".equals(ev.get("type").getAsString())) {
                snapshotId = ev.get("snapshotId").getAsLong();
            }
        }
        AssertJUnit.assertTrue(drawFound);

        boolean listed = false;
        for (final JsonElement el : root.getAsJsonArray("cards")) {
            final JsonObject c = el.getAsJsonObject();
            if (c.get("id").getAsInt() == drawn.getId()) {
                listed = drawn.getName().equals(c.get("name").getAsString())
                        && c.get("ownerId").getAsInt() == p.getId();
            }
        }
        AssertJUnit.assertTrue("every referenced card is in the card list", listed);

        boolean snapshotFound = false;
        for (final JsonElement el : root.getAsJsonArray("snapshots")) {
            snapshotFound |= el.getAsJsonObject().get("id").getAsLong() == snapshotId;
        }
        AssertJUnit.assertTrue("events point at their snapshot", snapshotFound);
    }
}
