package ac.grim.grimac.utils.data.packetentity;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.util.Vector3d;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public class PacketEntityShulker extends PacketEntity {
    // How far the lid eases towards its target each client tick, Shulker#updatePeekAmount
    private static final float LID_STEP = 0.05F;
    // The most one of those steps moves the lid, at half open
    private static final double LARGEST_LID_PUSH = 0.0786;
    // Ticks after a box appears, changes block or moves its lid where Phase lets a player be found inside it
    private static final int BOX_CHANGED_TICKS = 3;

    private final GrimPlayer player;
    public BlockFace facing = BlockFace.DOWN;
    // Mob flag 1. Without AI a shulker only moves, turns or opens when a plugin makes it, and plugins use them as solid
    // boxes: GSit's crawl holds one over the player's head
    public boolean noAI = false;
    // The spawn packet has passed its first transaction but not its second, so the client may not have this box yet
    private boolean arriving = true;
    // The destroy packet has passed its first transaction, so the client may not have this box anymore
    public boolean removing = false;

    // The lid, 0 closed to 1 open. The client eases it towards the peek the server sent and never jumps it, so the two
    // bounds only differ while it is moving
    private float lidLow, lidHigh;
    private float lastLidLow, lastLidHigh;
    private float lidLowTwoTicksAgo;
    // The peeks the client can be easing towards. They differ from when the client may have a new peek (the transaction
    // before its packet) until it must have it (the one after)
    private float targetLow, targetHigh;
    // The peek it ends up with once every packet on the way has arrived, a range only when we can't know if the
    // client reset it
    private float newestLow, newestHigh;
    private int metadataInFlight;
    private int ticksSinceBoxChanged;
    // A move to another block or a turn the client may not have yet, and the box it leaves
    private boolean blockChangeInFlight;
    private boolean turnInFlight;
    private SimpleCollisionBox boxBeforeChange;
    // Player ticks left where the box isn't trusted after it stopped riding something
    private int ticksUntilSettled;
    // The client's shulker has ticked, which is when a move to another block starts resetting its peek
    private final int createdAtTransaction;
    private boolean hasTicked;
    private boolean oddPeek;
    private double lastScale = 1;

    public PacketEntityShulker(GrimPlayer player, UUID uuid, EntityType type, double x, double y, double z) {
        super(player, uuid, type, x, y, z);
        this.player = player;
        this.createdAtTransaction = player.lastTransactionReceived.get();
    }

    @Override
    public double clampScale(double scale) {
        return Math.min(scale, 3);
    }

    /**
     * Whether the client has this shulker as a box we know exactly. Since 1.17 a shulker that isn't riding anything
     * sits on the block grid (Shulker#setPos) and isn't interpolated, so it is as exact as a block. Before 1.17 it sat
     * on a block position from its metadata, which isn't handled here.
     * Only the ones without AI for now, a shulker with AI opens, teleports and dies on its own.
     */
    public boolean isBox() {
        return noAI && !isDead && riding == null
                && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_17)
                && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_17)
                && getAttributeValue(Attributes.SCALE) == 1 && lastScale == 1 && ticksUntilSettled == 0 && !oddPeek;
    }

    /**
     * {@link #isBox()} and the client has it where we do for sure. Around a packet that adds, moves, turns or removes
     * it the client has the box or doesn't, from the transaction before the packet to the one after. In that time it
     * is in no collision here, see {@link #isUncertain()}.
     */
    public boolean hasExactBox() {
        return isBox() && !arriving && !removing && !blockChangeInFlight && !turnInFlight;
    }

    /**
     * A box of this shulker, or a part of one, that the client may have and we don't collide with: the whole box
     * while a packet is on the way, and the stretch of a moving lid that we can't place.
     */
    public boolean isUncertain() {
        return !hasExactBox() || getLidUncertainty() > 0;
    }

    /** The transaction after its spawn packet */
    public void onSpawnArrived() {
        arriving = false;
        ticksSinceBoxChanged = 0;
        onMetadataArrived();
    }

    public void setFacing(BlockFace face) {
        if (face == facing) return;
        rememberBoxBeforeChange(getLargestBox());
        turnInFlight = true;
        facing = face;
    }

    // The client may still have this box until the packet that changes it has arrived for sure
    private void rememberBoxBeforeChange(SimpleCollisionBox box) {
        if (boxBeforeChange == null) {
            boxBeforeChange = box;
        } else {
            boxBeforeChange.encompass(box);
        }
    }

    public void setPeek(int rawPeek) {
        // Outside of 0 to 100 the lid doesn't reach further the higher the peek is, such a shulker is never a box here
        if (rawPeek < 0 || rawPeek > 100) oddPeek = true;
        newestLow = newestHigh = rawPeek * 0.01F;
        targetLow = Math.min(targetLow, newestLow);
        targetHigh = Math.max(targetHigh, newestHigh);
    }

    /** The transaction before a metadata packet of this shulker, the client may have it from here */
    public void onMetadataSent() {
        metadataInFlight++;
    }

    /** The transaction after it, the client has it */
    public void onMetadataArrived() {
        if (metadataInFlight > 0) metadataInFlight--;
        if (metadataInFlight == 0) {
            targetLow = newestLow;
            targetHigh = newestHigh;
            if (turnInFlight) {
                turnInFlight = false;
                ticksSinceBoxChanged = 0;
            }
            if (!blockChangeInFlight) boxBeforeChange = null;
        }
    }

    @Override
    public void onFirstTransaction(boolean relative, boolean hasPos, double relX, double relY, double relZ,
                                   @Nullable Float packetXRot, @Nullable Float packetYRot, GrimPlayer player, @Nullable PositionPath path, boolean positionSync, int transaction) {
        Vector3d before = trackedServerPosition.getPos();
        SimpleCollisionBox boxBefore = getLargestBox();
        super.onFirstTransaction(relative, hasPos, relX, relY, relZ, packetXRot, packetYRot, player, path, positionSync, transaction);
        Vector3d after = trackedServerPosition.getPos();
        if (Math.floor(before.x) == Math.floor(after.x) && Math.floor(before.y + 0.5) == Math.floor(after.y + 0.5) && Math.floor(before.z) == Math.floor(after.z)) {
            return;
        }

        blockChangeInFlight = true;
        rememberBoxBeforeChange(boxBefore);
        // Shulker#setPos closes the lid when the block changes, unless the shulker hasn't ticked yet
        if (hasTicked) newestHigh = 0;
        newestLow = 0;
        targetLow = 0;
        metadataInFlight++;
    }

    @Override
    public void onSecondTransaction(int transaction) {
        super.onSecondTransaction(transaction);
        if (blockChangeInFlight) {
            blockChangeInFlight = false;
            ticksSinceBoxChanged = 0;
            onMetadataArrived();
        }
    }

    @Override
    public void onMovement(boolean tickingReliably) {
        super.onMovement(tickingReliably);
        if (ticksSinceBoxChanged < BOX_CHANGED_TICKS) ticksSinceBoxChanged++;
        // The player has ticked with the shulker there for sure, and so has the shulker
        if (!hasTicked && player.lastTransactionReceived.get() > createdAtTransaction) hasTicked = true;
        // After a ride it is wherever its vehicle left it until the server says, and a new size is on the client
        // somewhere around its packet. Not a box we know until that has settled
        double scale = getAttributeValue(Attributes.SCALE);
        if (riding != null || scale != lastScale) {
            ticksUntilSettled = 5;
        } else if (ticksUntilSettled > 0) {
            ticksUntilSettled--;
        }
        lastScale = scale;

        lidLowTwoTicksAgo = lastLidLow;
        lastLidLow = lidLow;
        lastLidHigh = lidHigh;
        lidLow = easeLid(lidLow, targetLow);
        lidHigh = easeLid(lidHigh, targetHigh);
        if (!tickingReliably) { // the client may have ticked more than once
            lidLow = Math.min(lidLow, targetLow);
            lidHigh = Math.max(lidHigh, targetHigh);
        }
        if (lidLow != lastLidLow || lidHigh != lastLidHigh) ticksSinceBoxChanged = 0;
    }

    // Shulker#updatePeekAmount
    private static float easeLid(float current, float target) {
        if (current == target) return current;
        return current > target ? Math.max(current - LID_STEP, target) : Math.min(current + LID_STEP, target);
    }

    // The lid a movement saw. Entities here tick after the movement is checked, the same as a shulker that ticks after
    // the player on the client. One that ticks before the player is a step ahead of that, and the step before is kept
    // for a packet that landed a tick apart from where we put it
    private float lowestLid() {
        float lid = Math.min(Math.min(lidLow, lastLidLow), easeLid(lidLow, targetLow));
        return mayHaveSkippedTicks() ? Math.min(lid, targetLow) : lid;
    }

    private float highestLid() {
        float lid = Math.max(Math.max(lidHigh, lastLidHigh), easeLid(lidHigh, targetHigh));
        return mayHaveSkippedTicks() ? Math.max(lid, targetHigh) : lid;
    }

    // A client that doesn't send every tick (no movement under 0.03 before 1.18.2, nothing while still before 1.21.2)
    // has ticked the lid some number of times we didn't see, so it is anywhere between where we have it and its target
    private boolean mayHaveSkippedTicks() {
        return !player.isTickingReliablyFor(3);
    }

    // Shulker#getPhysicalPeek, how far the lid reaches out of the block
    private double lidReach(float lid) {
        return 0.5F - player.trigHandler.sin((0.5F + lid) * (float) Math.PI) * 0.5F;
    }

    private SimpleCollisionBox boxWithLid(double reach) {
        Vector3d pos = trackedServerPosition.getPos();
        double x = Math.floor(pos.x), y = Math.floor(pos.y + 0.5), z = Math.floor(pos.z);
        SimpleCollisionBox box = new SimpleCollisionBox(x, y, z, x + 1, y + 1, z + 1);
        BlockFace open = facing.getOppositeFace();
        if (open.getModX() < 0 || open.getModY() < 0 || open.getModZ() < 0) {
            box.expandMin(open.getModX() * reach, open.getModY() * reach, open.getModZ() * reach);
        } else {
            box.expandMax(open.getModX() * reach, open.getModY() * reach, open.getModZ() * reach);
        }
        return box;
    }

    /** The part of the box that is there wherever the lid is */
    public SimpleCollisionBox getSolidBox() {
        return boxWithLid(lidReach(lowestLid()));
    }

    /** The box with the lid as far out as it can be */
    public SimpleCollisionBox getLargestBox() {
        return boxWithLid(lidReach(highestLid()));
    }

    /** How much of the lid's reach we don't know, 0 unless it is moving */
    public double getLidUncertainty() {
        return lidReach(highestLid()) - lidReach(lowestLid());
    }

    /**
     * The most the lid can have moved a player this tick. An opening lid moves whatever is in its way by the step it
     * took (Shulker#onPeekAmountChange), a closing one moves nothing. Which step that was depends on whether the
     * shulker ticks before or after the player on the client, so it is the largest of the ones it can be.
     */
    public double getLargestLidPush() {
        // Several steps can sit in one movement when the client skipped sending some
        if (mayHaveSkippedTicks()) return Math.max(0, lidReach(highestLid()) - lidReach(Math.min(lowestLid(), lidLowTwoTicksAgo)));

        double push = Math.max(lidReach(easeLid(lidHigh, targetHigh)) - lidReach(lidLow),
                Math.max(lidReach(lidHigh) - lidReach(lastLidLow), lidReach(lastLidHigh) - lidReach(lidLowTwoTicksAgo)));
        return Math.max(0, Math.min(push, LARGEST_LID_PUSH));
    }

    /** The way the lid opens, and the only way it can push a player */
    public BlockFace getOpenDirection() {
        return facing.getOppositeFace();
    }

    /**
     * Whether the shulker's box could be in this one. The client's shulker pushes the player when its box is in
     * theirs (LivingEntity#pushEntities), which is all an entity that can't be walked into has left to do
     */
    public boolean couldBeInside(SimpleCollisionBox box) {
        return getLargestBox().isIntersected(box) || (boxBeforeChange != null && boxBeforeChange.isIntersected(box));
    }

    /**
     * Whether a box the client may have of this shulker could be what a player with this box stands on. Only then
     * is their ground state in doubt, a box over their head can't hold them up.
     */
    public boolean couldBeUnder(SimpleCollisionBox playerBox) {
        return couldBeUnder(getLargestBox(), playerBox) || (boxBeforeChange != null && couldBeUnder(boxBeforeChange, playerBox));
    }

    private boolean couldBeUnder(SimpleCollisionBox box, SimpleCollisionBox playerBox) {
        return box.minX < playerBox.maxX && box.maxX > playerBox.minX && box.minZ < playerBox.maxZ && box.maxZ > playerBox.minZ
                && playerBox.minY <= box.maxY + 0.1 && playerBox.minY >= box.maxY - 0.1 - getLidUncertainty();
    }

    public boolean hasBoxChangedRecently() {
        return ticksSinceBoxChanged < BOX_CHANGED_TICKS;
    }
}
