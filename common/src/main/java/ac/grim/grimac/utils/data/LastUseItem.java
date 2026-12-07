package ac.grim.grimac.utils.data;

import java.util.ArrayList;
import java.util.List;

/**
 * The last use item the client sent for each hand: the ticks since, and what the use it's letting go of can have started
 * with. A client that is using an item sends no use item (Minecraft#handleKeybinds), so a use started with that packet
 * or after it, when the server told a client that wasn't using an item that it is (LocalPlayer#onSyncedDataUpdated).
 * It has gone on for at most the ticks since the packet, and LivingEntity#releaseUsingItem only releases the item it
 * started with. The count is never below the client's own, so a release this rules out is one the client doesn't act on.
 *
 * @param <I> the item, compared with equals
 */
public final class LastUseItem<I> {
    // Before the first use item we see for a hand the client could have been using anything for any time
    static final int UNKNOWN = Integer.MAX_VALUE;

    private final Hand<I> mainHand = new Hand<>(), offHand = new Hand<>();
    // The client tells us of a new slot at the start of its next tick, so what it held when the server's word reached it
    // can be the item in the slot we hear of before that tick ends
    private boolean serverStartedMainHand;

    private static final class Hand<I> {
        private int ticks = UNKNOWN;
        // What the client held when it sent the use item, and each time the server has told it since that it's using one
        private final List<I> items = new ArrayList<>(2);

        private void add(I held) {
            if (ticks != UNKNOWN && !items.contains(held)) items.add(held);
        }
    }

    public void onUseItem(boolean inMainHand, I held) {
        Hand<I> used = inMainHand ? mainHand : offHand;
        used.ticks = 0;
        used.items.clear();
        used.items.add(held);
    }

    /** The server's word that the client is using an item starts a use of what it holds, if it wasn't using one. */
    public void onServerStartedUse(boolean inMainHand, I held) {
        (inMainHand ? mainHand : offHand).add(held);
        if (inMainHand) serverStartedMainHand = true;
    }

    /** The client ended a tick: LivingEntity#updateUsingItem counts one in every tick, the one the use starts in too. */
    public void onTick(I heldInMainHand) {
        if (serverStartedMainHand) {
            serverStartedMainHand = false;
            mainHand.add(heldInMainHand);
        }
        if (mainHand.ticks != UNKNOWN) mainHand.ticks++;
        if (offHand.ticks != UNKNOWN) offHand.ticks++;
    }

    /**
     * What the main hand holds as the client lets go, for a client whose ticks we don't see. It can stand still for many
     * ticks with no movement packet, so the slot it told us of after the server's word is still to be counted
     */
    public void onRelease(I heldInMainHand) {
        if (serverStartedMainHand) mainHand.add(heldInMainHand);
    }

    /**
     * Whether the client can have been using this item in this hand for this many ticks. For a client we can't count
     * the ticks of pass 0, which leaves the item.
     */
    public boolean canHaveUsed(boolean inMainHand, I held, int forTicks) {
        Hand<I> used = inMainHand ? mainHand : offHand;
        return used.ticks == UNKNOWN || used.ticks >= forTicks && used.items.contains(held);
    }
}
