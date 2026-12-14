package forge.gamemodes.extendedlog;

import java.io.File;
import java.io.IOException;
import java.util.List;

import forge.game.Game;
import forge.game.player.Player;
import forge.gamemodes.net.ProtocolGuiGame;
import forge.gamemodes.net.server.HostingServer;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.model.FModel;
import forge.player.PlayerControllerHuman;
import forge.util.IHasForgeLog;

/**
 * Keeps the extended log of one local game against the AI and writes it once the game is over. {@code HostedMatch}
 * calls {@link #begin} before the game starts and {@link #finish} after it. A session never throws into the match.
 */
public final class ExtendedLogSession implements IHasForgeLog {
    private record Written(int gameId, File file) {}

    /** The last log written, so the end-of-game screen of that game can point at it. */
    private static volatile Written lastWritten;

    private final Game game;

    private ExtendedLogSession(final Game game0) {
        game = game0;
    }

    /** Turns the log on for {@code game}, or returns null when it is off or the game is not one human against AI. */
    public static ExtendedLogSession begin(final Game game, final List<PlayerControllerHuman> humans) {
        try {
            if (!FModel.getPreferences().getPrefBoolean(FPref.UI_EXTENDED_GAME_LOG) || humans.size() != 1
                    || HostingServer.isHosting() || humans.get(0).getGui() instanceof ProtocolGuiGame) {
                return null;
            }
            final Player human = humans.get(0).getPlayer();
            for (final Player p : game.getPlayers()) {
                if (p != human && !p.isAI()) {
                    return null;
                }
            }
            game.enableExtendedLog();
            return new ExtendedLogSession(game);
        } catch (final RuntimeException e) {
            guiLog.error(e, "Could not start the extended game log");
            return null;
        }
    }

    /** The log file of the game with this id, or null when it was not (or not yet) written. */
    public static File fileOf(final int gameId) {
        final Written w = lastWritten;
        return w != null && w.gameId() == gameId ? w.file() : null;
    }

    /** Writes the log when the game ended normally; a game left unfinished writes nothing. */
    public File finish() {
        if (!game.isGameOver()) {
            return null;
        }
        try {
            final File file = ExtendedLogWriter.write(game);
            lastWritten = new Written(game.getId(), file);
            return file;
        } catch (final IOException | RuntimeException e) {
            guiLog.error(e, "Could not write the extended game log");
            return null;
        }
    }
}
