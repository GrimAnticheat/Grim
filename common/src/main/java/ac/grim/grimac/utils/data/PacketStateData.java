package ac.grim.grimac.utils.data;

import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.util.Vector3d;
import lombok.Getter;

// This is to keep all the packet data out of the main player class
// Helps clean up the player class and makes devs aware they are sync'd to the netty thread
public class PacketStateData {
    public boolean packetPlayerOnGround = false;
    public boolean lastPacketWasTeleport = false;
    public boolean cancelDuplicatePacket, lastPacketWasOnePointSeventeenDuplicate, isReceivingQueuedDuplicate;
    public QueuedDuplicate queuedDuplicate;
    // Whether the queued duplicate being replayed is a 1.17 duplicate (the packet behind it was a USE_ITEM).
    // lastPacketWasOnePointSeventeenDuplicate can't hold this: on 1.21.2+ servers ViaBackwards puts a CLIENT_TICK_END in
    // front of the replayed packet, and the reset at the end of CheckManagerListener#onPacketReceive clears it first
    public boolean queuedDuplicateIsDuplicate;
    public boolean lastTransactionPacketWasValid = false;
    public int lastSlotSelected;
    public InteractionHand itemInUseHand = InteractionHand.MAIN_HAND;
    public long lastRiptide = 0;
    public boolean tryingToRiptide = false;
    public final LastUseItem<ItemType> lastUseItem = new LastUseItem<>();
    // The riptide claimed is from a use only the server's word can have started (see LastUseItem)
    public boolean riptideUseUnproven;
    // The tick ends since PlayerBaseTick last ran, 2 for any more: 1 while the client's last tick was our last base tick.
    // Never 1 for a client that sends no tick end
    public int tickEndsSinceBaseTick = 2;
    public int slowedByUsingItemTransaction = Integer.MIN_VALUE;
    // The ping the server's last gliding change was applied on. It went out in front of that packet
    public int glidingChangeTransaction = Integer.MIN_VALUE;
    public boolean receivedSteerVehicle = false;
    // This works on 1.8 only
    public boolean didLastLastMovementIncludePosition = false;
    public boolean didLastMovementIncludePosition = false;
    // This works on 1.21.2+ only
    public boolean didSendMovementBeforeTickEnd = false;
    public KnownInput knownInput = KnownInput.DEFAULT;
    public Vector3d lastClaimedPosition = Vector3d.zero();
    public float lastHealth, lastSaturation;
    public int lastFood;
    public boolean lastServerTransWasValid = false;
    @Getter
    private int slowedByUsingItemSlot = Integer.MIN_VALUE;
    public boolean sendingBundlePacket;
    public boolean showsDeathScreen = true;

    // If true, the player's rotation was forced to the horse's rotation only on 1.13-
    public boolean horseInteractCausedForcedRotation = false;

    public void setSlowedByUsingItem(boolean slowedByUsingItem) {
        slowedByUsingItemSlot = slowedByUsingItem ? lastSlotSelected : Integer.MIN_VALUE;
    }

    public boolean isSlowedByUsingItem() {
        return slowedByUsingItemSlot != Integer.MIN_VALUE;
    }
}
