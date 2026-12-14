package forge.game.mulligan;

import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

public class HoustonMulligan extends AbstractMulligan {

    private static final int TUCK_COUNT = 3;

    @Override
    public int handSizeAfterNextMulligan() {
        return player.getMaxHandSize();
    }

    public HoustonMulligan(Player p, boolean firstMullFree) {
        super(p, firstMullFree);
    }

    public int tuckCardsDuringMulligan() {
        return TUCK_COUNT;
    }

    @Override
    public int cardsToBottomIfKept() {
        return TUCK_COUNT; // put back by keep()
    }

    public void beforeFirstMulligan() {
        player.drawCards(TUCK_COUNT);
    }

    @Override
    public void keep() {
        super.keep();
        CardCollection hand = new CardCollection(player.getCardsIn(ZoneType.Hand));
        final CardCollectionView tucked = player.getController().tuckCardsViaMulligan(hand, tuckCardsDuringMulligan());
        for (final Card c : tucked) {
            player.getGame().getAction().moveToLibrary(c, -1, null);
        }
        if (player.getGame().getExtendedLog() != null && !tucked.isEmpty()) {
            player.getGame().getExtendedLog().recordMulliganBottom(player, tucked);
        }
    }

    @Override
    public boolean canMulligan() {
        return false;
    }
}