package forge.game.extendedlog;

import java.util.Comparator;
import java.util.List;

import com.google.common.collect.ImmutableList;

import forge.card.CardStateName;
import forge.game.card.Card;

/**
 * Detached copy of what a card was at one moment. The id is the game's card id, which a card keeps when it changes
 * zones, so entries and snapshots of the same game can be matched on it.
 */
public record LoggedCard(int id, String name, String setCode, int ownerId, boolean tapped, boolean faceDown) {

    /** Hidden zones must not leak their order through the log. */
    private static final Comparator<LoggedCard> BY_NAME =
            Comparator.comparing(LoggedCard::name, Comparator.nullsFirst(Comparator.naturalOrder()))
                    .thenComparingInt(LoggedCard::id);

    public static LoggedCard of(final Card c) {
        final boolean faceDown = c.isFaceDown();
        final String name = faceDown ? c.getState(CardStateName.Original).getName() : c.getName();
        return new LoggedCard(c.getId(), name, c.getSetCode(), c.getOwner() == null ? -1 : c.getOwner().getId(),
                c.isTapped(), faceDown);
    }

    public static List<LoggedCard> listOf(final Iterable<Card> cards) {
        final ImmutableList.Builder<LoggedCard> b = ImmutableList.builder();
        if (cards != null) {
            for (final Card c : cards) {
                b.add(of(c));
            }
        }
        return b.build();
    }

    public static List<LoggedCard> sortedListOf(final Iterable<Card> cards) {
        return ImmutableList.sortedCopyOf(BY_NAME, listOf(cards));
    }
}
