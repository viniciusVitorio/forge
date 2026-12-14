package forge.game.extendedlog;

import java.util.List;
import java.util.Map;

/**
 * One immutable record of the extended log.
 *
 * @param id       unique within the game and never reused, also after a rollback drops later entries
 * @param playerId the acting player, or -1
 * @param hidden   true when only {@code playerId} could know the cards of this entry while the game was running;
 *                 a snapshot is public except for each player's hand and face-down cards
 * @param source   name of the card whose effect caused the entry, if any
 * @param detail   short machine-readable qualifier, e.g. KEEP / MULLIGAN or Library->Hand
 * @param cards    named card groups, e.g. looked / top / bottom
 * @param snapshot the game state, for {@link ExtendedLogEntryType#PRIORITY_SNAPSHOT} only
 */
public record ExtendedLogEntry(long id, ExtendedLogEntryType type, long timestamp, int turn, String phase,
                               int playerId, boolean hidden, String source, String detail,
                               Map<String, List<LoggedCard>> cards, StateSnapshot snapshot) {
}
