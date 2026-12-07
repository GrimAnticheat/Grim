package ac.grim.grimac.utils.data;

import java.util.ArrayList;
import java.util.List;

/**
 * The last use item the client sent for each hand: the ticks since, and what the use it's letting go of can have started
 * with. A client that is using an item sends no use item (Minecraft#handleKeybinds), so a use started with that packet
 * or after it. It has gone on for at most the ticks since the packet, and LivingEntity#releaseUsingItem only releases
 * the item it started with. The count is never below the client's own.
 * <p>
 * A use can also start when the server's using item flag reaches a client that isn't using one, with whatever it holds
 * then (LocalPlayer#onSyncedDataUpdated). With the use key up the client lets go of that on its next tick, and with it
 * down it sends a use item of its own as soon as its four ticks between uses are over. So one of those only lasts if
 * the server's stop then takes ticks to arrive, which no packet can tell from a client holding its answers back: that
 * case is kept apart from a use the client started itself.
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
        // What the client held when it sent the use item
        private I startedWith;
        // What it held each time the server has told it since that it's using an item
        private final List<I> fromServer = new ArrayList<>(2);

        private void addFromServer(I held) {
            if (ticks != UNKNOWN && !fromServer.contains(held)) fromServer.add(held);
        }
    }

    private Hand<I> hand(boolean main) {
        return main ? mainHand : offHand;
    }

    public void onUseItem(boolean inMainHand, I held) {
        Hand<I> used = hand(inMainHand);
        used.ticks = 0;
        used.startedWith = held;
        used.fromServer.clear();
    }

    /** The server's word that the client is using an item starts a use of what it holds, if it wasn't using one. */
    public void onServerStartedUse(boolean inMainHand, I held) {
        hand(inMainHand).addFromServer(held);
        if (inMainHand) serverStartedMainHand = true;
    }

    /** The client ended a tick: LivingEntity#updateUsingItem counts one in every tick, the one the use starts in too. */
    public void onTick(I heldInMainHand) {
        if (serverStartedMainHand) {
            serverStartedMainHand = false;
            mainHand.addFromServer(heldInMainHand);
        }
        if (mainHand.ticks != UNKNOWN) mainHand.ticks++;
        if (offHand.ticks != UNKNOWN) offHand.ticks++;
    }

    /**
     * What the main hand holds as the client lets go, for a client whose ticks we don't see. It can stand still for many
     * ticks with no movement packet, so the slot it told us of after the server's word is still to be counted
     */
    public void onRelease(I heldInMainHand) {
        if (serverStartedMainHand) mainHand.addFromServer(heldInMainHand);
    }

    /**
     * Whether the use the client is letting go of can be one it started itself with this item, this many ticks ago or
     * more. For a client we can't count the ticks of pass 0, which leaves the item.
     */
    public boolean clientStarted(boolean inMainHand, I held, int forTicks) {
        Hand<I> used = hand(inMainHand);
        return used.ticks == UNKNOWN || used.ticks >= forTicks && held.equals(used.startedWith);
    }

    /** Whether it can be one the server's word started with this item instead, see above. */
    public boolean serverMayHaveStarted(boolean inMainHand, I held, int forTicks) {
        Hand<I> used = hand(inMainHand);
        return used.ticks != UNKNOWN && used.ticks >= forTicks && used.fromServer.contains(held);
    }
}
