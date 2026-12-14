package forge.gamemodes.extendedlog;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.stream.JsonWriter;

import forge.game.Game;
import forge.game.extendedlog.ExtendedGameLog;
import forge.game.extendedlog.ExtendedLogEntry;
import forge.game.extendedlog.LoggedCard;
import forge.game.extendedlog.StateSnapshot;
import forge.localinstance.properties.ForgeConstants;

/**
 * Writes a finished game's {@link ExtendedGameLog} as one JSON file. The layout is spelled out here rather than
 * reflected from the classes, so that it only changes together with {@link ExtendedGameLog#SCHEMA_VERSION}:
 * <pre>
 * { schemaVersion, gameId, forgeVersion, gameType, startedAt, endedAt,   (times in epoch milliseconds)
 *   players:   [ { id, name, ai } ],
 *   result:    { draw, winnerPlayerId, reason, lastTurn },
 *   events:    [ { id, type, timestamp, turn, phase, playerId, hidden, source?, detail?, cards: { group: [card] },
 *                  snapshotId? } ],
 *   snapshots: [ { id, turn, phase, players: [ { playerId, life, librarySize, hand, battlefield, graveyard, exile,
 *                                                manaPool: { W/U/B/R/G/C: n }, untappedManaSources: [id] } ] } ] }
 * card: { id, name, set, ownerId, tapped?, faceDown? }   (tapped / faceDown only when true)
 * </pre>
 * A snapshot has the id of the event that took it.
 */
public final class ExtendedLogWriter {
    static final String EXTENSION = ".json";
    /** Logs kept on disk; the oldest go first. A long game with many snapshots can take a few megabytes. */
    private static final int KEEP = 20;

    private ExtendedLogWriter() {
    }

    public static File directory() {
        final File dir = new File(ForgeConstants.USER_GAME_LOGS_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    /** Writes the log of a finished game into {@link #directory()} and returns the file. */
    public static File write(final Game game) throws IOException {
        prune(KEEP - 1);
        final ExtendedGameLog log = game.getExtendedLog();
        final String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date(log.getStartedAt()));
        final File file = new File(directory(), "gamelog-" + stamp + "-" + log.getGameId().substring(0, 8) + EXTENSION);
        write(game, file);
        return file;
    }

    /** Fails with IllegalStateException while the game runs: the log holds hidden cards until then. */
    public static void write(final Game game, final File file) throws IOException {
        final ExtendedGameLog log = game.getExtendedLog();
        final List<ExtendedLogEntry> entries = log.getEntries();
        final File tmp = new File(file.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8);
             JsonWriter json = new JsonWriter(w)) {
            json.beginObject();
            json.name("schemaVersion").value(ExtendedGameLog.SCHEMA_VERSION);
            json.name("gameId").value(log.getGameId());
            json.name("forgeVersion").value(log.getForgeVersion());
            json.name("gameType").value(game.getRules().getGameType().name());
            json.name("startedAt").value(log.getStartedAt());
            json.name("endedAt").value(log.getEndedAt());

            json.name("players").beginArray();
            for (final ExtendedGameLog.LoggedPlayer p : log.getPlayers()) {
                json.beginObject().name("id").value(p.id()).name("name").value(p.name()).name("ai").value(p.ai())
                        .endObject();
            }
            json.endArray();

            json.name("result");
            final ExtendedGameLog.Result r = log.getResult();
            if (r == null) {
                json.nullValue();
            } else {
                json.beginObject().name("draw").value(r.draw()).name("winnerPlayerId").value(r.winnerPlayerId())
                        .name("reason").value(r.reason()).name("lastTurn").value(r.lastTurn()).endObject();
            }

            json.name("events").beginArray();
            for (final ExtendedLogEntry e : entries) {
                writeEvent(json, e);
            }
            json.endArray();

            json.name("snapshots").beginArray();
            for (final ExtendedLogEntry e : entries) {
                if (e.snapshot() != null) {
                    writeSnapshot(json, e.id(), e.snapshot());
                }
            }
            json.endArray();
            json.endObject();
        } catch (final IOException | RuntimeException ex) {
            tmp.delete();
            throw ex;
        }
        if ((file.exists() && !file.delete()) || !tmp.renameTo(file)) {
            tmp.delete();
            throw new IOException("Could not write " + file);
        }
    }

    private static void writeEvent(final JsonWriter json, final ExtendedLogEntry e) throws IOException {
        json.beginObject();
        json.name("id").value(e.id());
        json.name("type").value(e.type().name());
        json.name("timestamp").value(e.timestamp());
        json.name("turn").value(e.turn());
        json.name("phase").value(e.phase());
        json.name("playerId").value(e.playerId());
        json.name("hidden").value(e.hidden());
        if (e.source() != null) {
            json.name("source").value(e.source());
        }
        if (e.detail() != null) {
            json.name("detail").value(e.detail());
        }
        json.name("cards").beginObject();
        for (final Map.Entry<String, List<LoggedCard>> group : e.cards().entrySet()) {
            json.name(group.getKey());
            writeCards(json, group.getValue());
        }
        json.endObject();
        if (e.snapshot() != null) {
            json.name("snapshotId").value(e.id());
        }
        json.endObject();
    }

    private static void writeSnapshot(final JsonWriter json, final long id, final StateSnapshot s) throws IOException {
        json.beginObject();
        json.name("id").value(id);
        json.name("turn").value(s.turn());
        json.name("phase").value(s.phase());
        json.name("players").beginArray();
        for (final StateSnapshot.PlayerState p : s.players()) {
            json.beginObject();
            json.name("playerId").value(p.playerId());
            json.name("life").value(p.life());
            json.name("librarySize").value(p.librarySize());
            json.name("hand");
            writeCards(json, p.hand());
            json.name("battlefield");
            writeCards(json, p.battlefield());
            json.name("graveyard");
            writeCards(json, p.graveyard());
            json.name("exile");
            writeCards(json, p.exile());
            json.name("manaPool").beginObject();
            for (final Map.Entry<String, Integer> m : p.manaPool().entrySet()) {
                json.name(m.getKey()).value(m.getValue());
            }
            json.endObject();
            json.name("untappedManaSources").beginArray();
            for (final Integer id2 : p.untappedManaSources()) {
                json.value(id2);
            }
            json.endArray();
            json.endObject();
        }
        json.endArray();
        json.endObject();
    }

    private static void writeCards(final JsonWriter json, final List<LoggedCard> cards) throws IOException {
        json.beginArray();
        for (final LoggedCard c : cards) {
            json.beginObject();
            json.name("id").value(c.id());
            json.name("name").value(c.name());
            json.name("set").value(c.setCode());
            json.name("ownerId").value(c.ownerId());
            if (c.tapped()) {
                json.name("tapped").value(true);
            }
            if (c.faceDown()) {
                json.name("faceDown").value(true);
            }
            json.endObject();
        }
        json.endArray();
    }

    private static void prune(final int keep) {
        final File[] files = directory().listFiles((dir, name) -> name.endsWith(EXTENSION));
        if (files == null || files.length <= keep) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        for (int i = keep; i < files.length; i++) {
            files[i].delete();
        }
    }
}
