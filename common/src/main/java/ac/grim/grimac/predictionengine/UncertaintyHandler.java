package ac.grim.grimac.predictionengine;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.EntityPush;
import ac.grim.grimac.utils.data.LastInstance;
import ac.grim.grimac.utils.data.ShulkerData;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityRideable;
import ac.grim.grimac.utils.data.packetentity.PacketEntityShulker;
import ac.grim.grimac.utils.data.packetentity.PacketEntityStrider;
import ac.grim.grimac.utils.lists.EvictingQueue;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.BoundingBoxSize;
import ac.grim.grimac.utils.nmsutil.Collisions;
import ac.grim.grimac.utils.nmsutil.GetBoundingBox;
import ac.grim.grimac.utils.nmsutil.StuckSpeed;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public class UncertaintyHandler {
    private final GrimPlayer player;
    // Handles uncertainty when a piston could have pushed a player in a direction
    // Only the required amount of uncertainty is given
    public final EvictingQueue<Double> pistonX = new EvictingQueue<>(5);
    public final EvictingQueue<Double> pistonY = new EvictingQueue<>(5);
    public final EvictingQueue<Double> pistonZ = new EvictingQueue<>(5);
    // Did the player step onto a block?
    // This is needed because we don't know if a player jumped onto the step block or not
    // Jumping would set onGround to false while not would set it to true
    // Meaning no matter what, just trust the player's onGround status
    public boolean isStepMovement;
    // What directions could slime block pistons be pushing the player from
    public HashSet<BlockFace> slimePistonBounces;
    // Handles general uncertainty such as entity pushing and the 1.14+ X Z collision bug where X momentum is maintained
    public double xNegativeUncertainty = 0;
    public double xPositiveUncertainty = 0;
    public double zNegativeUncertainty = 0;
    public double zPositiveUncertainty = 0;
    public double yNegativeUncertainty = 0;
    public double yPositiveUncertainty = 0;
    // Slime block bouncing
    public double thisTickSlimeBlockUncertainty = 0;
    public double nextTickSlimeBlockUncertainty = 0;
    // The player landed while jumping but without new position information because of 0.03
    public boolean onGroundUncertain = false;
    // Marks previous didGroundStatusChangeWithoutPositionPacket from last tick
    public boolean lastPacketWasGroundPacket = false;
    // Slime sucks in terms of bouncing and stuff.  Trust client onGround when on slime
    public boolean wasSteppingOnSlime = false;
    public boolean isSteppingOnSlime = false;
    public boolean isSteppingOnIce = false;
    public boolean isSteppingOnHoney = false;
    public boolean wasSteppingOnBouncyBlock = false;
    public boolean isSteppingOnBouncyBlock = false;
    public boolean isSteppingNearBubbleColumn = false;
    public boolean isSteppingNearScaffolding = false;
    public boolean isSteppingNearShulker = false;
    public final ShulkerPushHandler shulkerPushes;
    public boolean isNearGlitchyBlock = false;
    public boolean isOrWasNearGlitchyBlock = false;
    // Give horizontal lenience if the previous movement was 0.03 because their velocity is unknown
    public boolean lastMovementWasZeroPointZeroThree = false;
    public boolean couldHaveHiddenStuckReset = false;
    // Give horizontal lenience if the last movement reset velocity because 0.03 becomes unknown then
    public boolean lastMovementWasUnknown003VectorReset = false;
    // Handles 0.03 vertical false where actual velocity is greater than predicted because of previous lenience
    public boolean wasZeroPointThreeVertically = false;
    public boolean isPoseUncertain;
    public boolean isSlowMovementUncertain;
    public boolean wasStoppedByEntity;
    public EntityPush entityPush = EntityPush.NONE;
    public EntityPush carriedEntityPush = EntityPush.NONE;
    // How many entities are within 0.5 blocks of the player's bounding box? Should only exclude entities in spectator
    public final EvictingQueue<Integer> riptideEntities = new EvictingQueue<>(3);
    // Fishing rod pulling is another method of adding to a player's velocity
    public final List<Integer> fishingRodPulls = new ArrayList<>();
    public SimpleCollisionBox fishingRodPullBox = null;
    public boolean shouldSimulateStuckSpeed = false;
    public int stuckSpeedMultiplierMask = StuckSpeed.NONE.getIndex();
    public int minimumStuckSpeedMultiplierMask = StuckSpeed.NONE.getIndex();

    public final LastInstance lastFlyingTicks;
    public final LastInstance lastFlyingStatusChange;
    public final LastInstance lastUnderwaterFlyingHack;
    public final LastInstance lastStuckSpeedMultiplier;
    public final LastInstance lastHardCollidingLerpingEntity;
    public final LastInstance lastThirtyMillionHardBorder;
    public final LastInstance lastTeleportTicks;
    public final LastInstance lastPointThree;
    public final LastInstance stuckOnEdge;
    public final LastInstance lastStuckNorth;
    public final LastInstance lastStuckSouth;
    public final LastInstance lastStuckWest;
    public final LastInstance lastStuckEast;
    public final LastInstance lastVehicleSwitch;
    public double lastHorizontalOffset = 0;
    public double lastVerticalOffset = 0;

    public UncertaintyHandler(GrimPlayer player) {
        this.player = player;
        this.shulkerPushes = new ShulkerPushHandler(player);
        this.lastFlyingTicks = new LastInstance(player);
        this.lastFlyingStatusChange = new LastInstance(player);
        this.lastUnderwaterFlyingHack = new LastInstance(player);
        this.lastStuckSpeedMultiplier = new LastInstance(player);
        this.lastHardCollidingLerpingEntity = new LastInstance(player);
        this.lastThirtyMillionHardBorder = new LastInstance(player);
        this.lastTeleportTicks = new LastInstance(player);
        this.lastPointThree = new LastInstance(player);
        this.stuckOnEdge = new LastInstance(player);
        this.lastStuckNorth = new LastInstance(player);
        this.lastStuckSouth = new LastInstance(player);
        this.lastStuckWest = new LastInstance(player);
        this.lastStuckEast = new LastInstance(player);
        this.lastVehicleSwitch = new LastInstance(player);
        tick();

        this.riptideEntities.add(0);
    }

    public void tick() {
        pistonX.add(0d);
        pistonY.add(0d);
        pistonZ.add(0d);
        isStepMovement = false;

        isSteppingNearShulker = false;
        shulkerPushes.tick();
        wasSteppingOnSlime = isSteppingOnSlime;
        wasSteppingOnBouncyBlock = isSteppingOnBouncyBlock;
        isSteppingOnSlime = false;
        isSteppingOnBouncyBlock = false;
        isSteppingOnIce = false;
        isSteppingOnHoney = false;
        isSteppingNearBubbleColumn = false;
        isSteppingNearScaffolding = false;

        slimePistonBounces = new HashSet<>();
        tickFireworksBox();
    }

    public boolean wasAffectedByStuckSpeed() {
        return lastStuckSpeedMultiplier.hasOccurredSince(5);
    }

    public void tickFireworksBox() {
        fishingRodPullBox = fishingRodPulls.isEmpty() ? null : new SimpleCollisionBox();

        for (int owner : fishingRodPulls) {
            PacketEntity entity = player.compensatedEntities.getEntity(owner);
            if (entity == null) continue;

            SimpleCollisionBox entityBox = entity.getPossibleCollisionBoxes();
            final float scale = (float) entity.getAttributeValue(Attributes.SCALE);
            float width = BoundingBoxSize.getWidth(player, entity) * scale;
            float height = BoundingBoxSize.getHeight(player, entity) * scale;

            // Convert back to coordinates instead of hitbox
            entityBox.maxY -= height;
            entityBox.expand(-width / 2, 0, -width / 2);

            double minX = (entityBox.minX - player.lastX) * 0.1;
            double minY = (entityBox.minY - (player.lastY + 0.8 * 1.8)) * 0.1;
            double minZ = (entityBox.minZ - player.lastZ) * 0.1;
            fishingRodPullBox.minX = Math.min(0, minX);
            fishingRodPullBox.minY = Math.min(0, minY);
            fishingRodPullBox.minZ = Math.min(0, minZ);

            double maxX = (entityBox.maxX - player.lastX) * 0.1;
            double maxY = (entityBox.maxY - (player.lastY + 0.8 * 1.8)) * 0.1;
            double maxZ = (entityBox.maxZ - player.lastZ) * 0.1;
            fishingRodPullBox.maxX = Math.max(0, maxX);
            fishingRodPullBox.maxY = Math.max(0, maxY);
            fishingRodPullBox.maxZ = Math.max(0, maxZ);
        }

        fishingRodPulls.clear();
    }

    public boolean isCertainlyStuck(VectorData data) {
        return player.isForceStuckSpeed() && !player.inVehicle() && minimumStuckSpeedMultiplierMask != StuckSpeed.NONE.getIndex() && data.stuckSpeedMultiplier != StuckSpeed.NONE;
    }

    public boolean isCertainlyStuckVertically(VectorData data) {
        return isCertainlyStuck(data) && data.stuckSpeedMultiplier.getY() < 1 && !player.pointThreeEstimator.controlsVerticalMovement() && player.pointThreeEstimator.canPredictNextVerticalMovement();
    }

    public double getOffsetHorizontal(VectorData data) {
        double threshold = player.getMovementThreshold();

        boolean newVectorPointThree = player.couldSkipTick && data.isKnockback() && !data.isSetbackKb(player);
        boolean explicit003 = data.isZeroPointZeroThree() || lastMovementWasZeroPointZeroThree;
        boolean either003 = newVectorPointThree || explicit003;

        double pointThree = newVectorPointThree || lastMovementWasUnknown003VectorReset ? threshold : 0;

        // 0.91 * 0.6 * (offset * 2) = 0.03276 + 0.03 offset
        if (explicit003) {
            pointThree = 0.91 * 0.6 * (threshold * 2) + threshold;
        }

        // (offset * 2) * 0.91 * 0.8 = max + 0.03 offset
        if (either003 && (influencedByBouncyBlock() || isSteppingOnHoney))
            pointThree = 0.91 * 0.8 * (threshold * 2) + threshold;

        // (offset * 2) * 0.91 * 0.989 = max + 0.03 offset
        if (either003 && isSteppingOnIce)
            pointThree = 0.91 * 0.989 * (threshold * 2) + threshold;

        // Reduce second tick uncertainty by minimum friction amount (if not velocity uncertainty)
        if (pointThree > threshold)
            pointThree *= 0.91 * 0.989;

        // 0.06 * 0.91 = max + 0.03 offset
        if (either003 && (player.lastOnGround || player.isFlying))
            pointThree = 0.91 * (threshold * 2) + threshold;

        // Friction while gliding is 0.99 horizontally
        if (either003 && (player.isGliding || player.wasGliding)) {
            pointThree = (0.99 * (threshold * 2)) + threshold;
        }

        // Stuck speed resets velocity every tick, so only the hidden position change is unknown
        if (explicit003 && isCertainlyStuck(data)) {
            pointThree = Math.min(pointThree, threshold);
        }

        return pointThree;
    }

    public boolean influencedByBouncyBlock() {
        return isSteppingOnBouncyBlock || wasSteppingOnBouncyBlock;
    }

    public boolean influencedBySlime() {
        return isSteppingOnSlime || wasSteppingOnSlime;
    }

    public double getVerticalOffset(VectorData data) {
        // We don't know if the player was pressing jump or not
        // In water and lava the jump key adds 0.04 even in the air. On the tick the player lands on a bouncy block both
        // movements end on the block, but the bounce carries the difference into the next tick. That tick starts on the
        // block (isSteppingOnBouncyBlock), however far above it the landing tick started.
        if (influencedByBouncyBlock() && (player.wasTouchingWater || player.wasTouchingLava))
            return 0.06;

        // Not worth my time to fix this because checking flying generally sucks - if player was flying in last 2 ticks
        if ((lastFlyingTicks.hasOccurredSince(5)) && Math.abs(data.vector.getY()) < (4.5 * player.flySpeed - 0.25))
            return 0.06;

        double pointThree = player.getMovementThreshold();
        // This swim hop could be 0.03-influenced movement
        if (data.isTrident())
            return pointThree * 2;

        // Velocity resets velocity, so we only have to give 0.03 uncertainty rather than 0.06
        if (player.couldSkipTick && (data.isKnockback() || player.isClimbing) && !data.isZeroPointZeroThree())
            return pointThree;

        if (player.pointThreeEstimator.controlsVerticalMovement()) {
            // 0.03 from last tick into 0.03 now = 0.06 (could reduce by friction in the future, only 0.91 at most though)
            if (data.isZeroPointZeroThree() || lastMovementWasZeroPointZeroThree)
                return pointThree * 2;
        }

        // Handle the player landing on this tick or the next tick
        if (wasZeroPointThreeVertically || player.uncertaintyHandler.onGroundUncertain || player.uncertaintyHandler.lastPacketWasGroundPacket)
            return pointThree;

        return 0;
    }

    public double reduceOffset(double offset) {
        if (player.uncertaintyHandler.isOrWasNearGlitchyBlock) {
            offset -= 0.25;
        }

        // This is a section where I hack around current issues with Grim itself...
        if (player.uncertaintyHandler.influencedByBouncyBlock() && (!player.isPointThree() || player.inVehicle())) {
            offset -= 0.03;
        }
        // This is the end of that section.

        // I can't figure out how the client exactly tracks boost time
        if (player.compensatedEntities.self.getRiding() instanceof PacketEntityRideable vehicle) {
            if (vehicle.currentBoostTime < vehicle.boostTimeMax + 20)
                offset -= 0.01;
        }

        return Math.max(0, offset);
    }

    public double getOffset(Vector3dm predicted) {
        final double x = player.actualMovement.getX() - predicted.getX();
        final double y = wasKeptFromStepping(predicted.getY()) ? 0 : shulkerPushes.reduceHeightOffset(player.actualMovement.getY() - predicted.getY(), predicted.getY());
        final double z = player.actualMovement.getZ() - predicted.getZ();
        return Math.sqrt(x * x + (y > 0 && canStepOntoEntity() ? 0 : y * y) + z * z);
    }

    private boolean wasKeptFromStepping(double predictedY) {
        final Vector3dm movement = player.actualMovement;
        if (predictedY - movement.getY() < SimpleCollisionBox.COLLISION_EPSILON || !lastHardCollidingLerpingEntity.hasOccurredSince(0)) return false;

        final SimpleCollisionBox box = GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ);
        final double stepY = player.lastY + predictedY;
        final List<SimpleCollisionBox> steps = new ArrayList<>();
        Collisions.getCollisionBoxes(player, box.copy().offset(movement.getX(), predictedY, movement.getZ()).expand(0.01, 0, 0.01), steps, false);
        if (steps.stream().noneMatch(step -> Math.abs(step.maxY - stepY) < SimpleCollisionBox.COLLISION_EPSILON)) return false;

        final Vector3dm moved = Collisions.collideWithoutStepping(player, box, movement.getX(), player.startTickClientVel.getY(), movement.getZ());
        return moved.distanceSquared(movement) < SimpleCollisionBox.COLLISION_EPSILON * SimpleCollisionBox.COLLISION_EPSILON;
    }

    private boolean canStepOntoEntity() {
        return lastHardCollidingLerpingEntity.hasOccurredSince(3) && player.actualMovement.getY() <= player.getMaxUpStep() + shulkerPushes.getMaxLift() && isStoppedByEntity(true);
    }

    public boolean wasStoppedVerticallyByEntity() {
        final VectorData start = player.predictedVelocity.preUncertainty;
        final double stopped = start == null ? 0 : player.actualMovement.getY() - start.vector.getY();
        return Math.abs(stopped) > SimpleCollisionBox.COLLISION_EPSILON && isStoppedByEntity(stopped > 0);
    }

    public boolean isTouchingCeiling() {
        if (player.actualMovement.getY() <= 0) return false;

        final SimpleCollisionBox box = GetBoundingBox.getCollisionBoxForPlayer(player, player.x, player.y, player.z).expand(-SimpleCollisionBox.COLLISION_EPSILON);
        return Collisions.isEmpty(player, box) && !Collisions.isEmpty(player, box.expandMax(0, SimpleCollisionBox.COLLISION_EPSILON * 3, 0));
    }

    public boolean isStoppedByEntity(boolean below) {
        return isStoppedByEntity(below, 0);
    }

    /**
     * @param up how far they wanted to go up. If a jump would end at the side of a boat, 1.21+ clients stay on the ground but keep the speed of it
     */
    public boolean isStoppedByEntity(boolean below, double up) {
        if (!player.lastOnGround || player.getClientVersion().isOlderThan(ClientVersion.V_1_21)) up = 0;
        final SimpleCollisionBox pushAfterMoving = shulkerPushes.getPushAfterMoving();
        final SimpleCollisionBox box = GetBoundingBox.getCollisionBoxForPlayer(player, player.x, player.y, player.z);
        box.expandMin(-pushAfterMoving.maxX, 0, -pushAfterMoving.maxZ).expandMax(-pushAfterMoving.minX, 0, -pushAfterMoving.minZ);
        final SimpleCollisionBox pushBeforeMoving = shulkerPushes.getPushBeforeMoving();
        box.encompass(GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.y, player.lastZ)
                .expandMin(pushBeforeMoving.minX, 0, pushBeforeMoving.minZ).expandMax(pushBeforeMoving.maxX, 0, pushBeforeMoving.maxZ));
        return isStoppedByEntity(box, below, up + (below ? pushAfterMoving.maxY : -pushAfterMoving.minY));
    }

    public boolean isStoppedByEntity(SimpleCollisionBox box, boolean below, double reach) {
        if (!lastHardCollidingLerpingEntity.hasOccurredSince(3)) return false;

        final double height = box.maxY - box.minY;
        for (PacketEntity entity : player.compensatedEntities.entityMap.values()) {
            if (!isSolid(entity)) continue;

            final double[] size = GetBoundingBox.getEntityDimensions(player, entity);
            final SimpleCollisionBox possible = entity.getPossibleCollisionBoxes();
            if (entity instanceof PacketEntityShulker shulker) {
                possible.maxY -= size[1] - size[0];
                // In a boat the first one sits .2 ahead and the second .6 behind, we have both in the middle
                if (entity.getRiding() != null && entity.getRiding().isBoat && entity.getRiding().passengers.size() > 1) possible.expand(0.6, 0, 0.6);
                if (isStoppedBy(box, height, possible, size[0], shulker.facing.getOppositeFace(), getLidLength(shulker, size[0]), below, reach)) return true;
            } else if (isStoppedBy(box, height, possible, size[1], BlockFace.OTHER, 0, below, reach)) {
                return true;
            }
        }

        for (ShulkerData data : player.compensatedWorld.openShulkerBoxes) {
            if (data.blockPos == null) continue;
            if (isStoppedBy(box, height, new SimpleCollisionBox(data.blockPos), 1, player.compensatedWorld.getShulkerBoxFacing(data.blockPos), 0.5, below, reach)) return true;
        }

        return false;
    }

    public double getLidLength(PacketEntityShulker shulker, double size) {
        return player.compensatedWorld.openShulkerBoxes.contains(new ShulkerData(shulker, 0, false)) ? size : 0;
    }

    private boolean isStoppedBy(SimpleCollisionBox box, double height, SimpleCollisionBox side, double sideHeight, BlockFace lid, double lidLength, boolean below, double reach) {
        if (below) side.minY += sideHeight;
        else side.maxY -= sideHeight;
        if (lid != (below ? BlockFace.DOWN : BlockFace.UP)) side.expandToward(lid, lidLength);

        side.expand(player.getClientVersion().isOlderThan(ClientVersion.V_1_9) ? 0.3 : Math.max(player.getMovementThreshold(), SimpleCollisionBox.COLLISION_EPSILON));
        if (box.maxX <= side.minX || box.minX >= side.maxX || box.maxZ <= side.minZ || box.minZ >= side.maxZ) return false;
        if (below) return box.minY >= side.minY && box.minY - reach <= side.maxY;

        for (double playerHeight : player.inVehicle() ? new double[]{height} : new double[]{height, 1.8, 1.5, 0.6}) {
            if (box.minY + playerHeight + reach >= side.minY && box.minY + playerHeight <= side.maxY) return true;
        }
        return false;
    }

    public void checkForHardCollision() {
        // Look for boats the player could collide with
        if (hasHardCollision()) player.uncertaintyHandler.lastHardCollidingLerpingEntity.reset();
    }

    private boolean hasHardCollision() {
        // This bounding box can be infinitely large without crashing the server.
        // This works by the proof that if you collide with an object, you will stop near the object
        SimpleCollisionBox expandedBB = GetBoundingBox.getCollisionBoxForPlayer(player, player.x, player.y, player.z);
        expandedBB.encompass(player.boundingBox);
        expandedBB.expand(1);
        if (isSteppingNearShulker) return true;

        for (PacketEntity entity : player.compensatedEntities.entityMap.values()) {
            if (isSolid(entity) && entity.getPossibleCollisionBoxes().isIntersected(expandedBB)) return true;
        }
        return false;
    }

    public boolean isSolid(PacketEntity entity) {
        // Entities in our own vehicle stack move with us and can't be collided with (vanilla's isPassengerOfSameVehicle)
        if (entity.getRootVehicle() == player.compensatedEntities.self.getRootVehicle()) return false;
        if (entity.isBoat || entity.getType() == EntityTypes.SHULKER || entity.isHappyGhast) return true;

        // Boats can collide with quite literally anything, and so could striders until 1.16.2
        final PacketEntity riding = player.compensatedEntities.self.getRiding();
        return riding != null && entity.isPushable()
                && (riding.isBoat || riding instanceof PacketEntityStrider && player.getClientVersion().isOlderThan(ClientVersion.V_1_16_2));
    }
}
