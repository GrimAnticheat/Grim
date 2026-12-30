package ac.grim.grimac.utils.data;

import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.util.Vector3d;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Range;

// This is to keep all the packet data out of the main player class
// Helps clean up the player class and makes devs aware they are sync'd to the netty thread
public class PacketStateData {
    public boolean packetPlayerOnGround = false;
    public boolean lastPacketWasTeleport = false;
    public boolean cancelDuplicatePacket, lastPacketWasOnePointSeventeenDuplicate = false;
    public boolean lastTransactionPacketWasValid = false;
    public @Range(from = 0, to = 8) byte lastSlotSelected;
    @Getter private boolean isUsingItemInOffHand;
    public long lastRiptide = 0;
    public boolean tryingToRiptide = false;
    public final LastUseItem<ItemType> lastUseItem = new LastUseItem<>();
    // The riptide claimed is from a use only the server's word can have started (see LastUseItem)
    public boolean riptideUseUnproven;
    // The tick ends since PlayerBaseTick last ran, 2 for any more: 1 while the client's last tick was our last base tick.
    // Never 1 for a client that sends no tick end
    public byte tickEndsSinceBaseTick = 2;
    public int slowedByUsingItemTransaction = Integer.MIN_VALUE;
    public volatile int serverUseTransaction = -1;
    public volatile int serverUseDeadline;
    // The ping the server's last gliding change was applied on. It went out in front of that packet
    public int glidingChangeTransaction = Integer.MIN_VALUE;
    public boolean receivedSteerVehicle = false;
    // This works on 1.8 only
    public boolean didLastLastMovementIncludePosition = false;
    public boolean didLastMovementIncludePosition = false;
    // This works on 1.21.2+ only
    public boolean didSendMovementBeforeTickEnd = false;
    public static final int MAX_LOADING_TICKS = 60;
    public int loadingTicksLeft = MAX_LOADING_TICKS;
    public KnownInput knownInput = KnownInput.DEFAULT;
    public Vector3d lastClaimedPosition = Vector3d.zero();
    public boolean lastHealthUpdateWasDead;
    public byte lastFood;
    public boolean lastServerTransWasValid = false;
    @Getter
    private @Range(from = -1, to = 8) byte slowedByUsingItemSlot = -1;
    public int remainingItemUsageTicks; // 1.8 only
    public boolean sendingBundlePacket;
    public boolean showsDeathScreen = true;

    // If true, the player's rotation was forced to the horse's rotation only on 1.13-
    public boolean horseInteractCausedForcedRotation = false;

    public void setSlowedByUsingItem(boolean slowedByUsingItem) {
        slowedByUsingItemSlot = slowedByUsingItem ? lastSlotSelected : -1;
    }

    public boolean isSlowedByUsingItem() {
        return slowedByUsingItemSlot != -1;
    }

    public void setItemInUseHand(@NotNull InteractionHand hand) {
        this.isUsingItemInOffHand = hand == InteractionHand.OFF_HAND;
    }

    public @NotNull InteractionHand getItemInUseHand() {
        return isUsingItemInOffHand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
    }
}
