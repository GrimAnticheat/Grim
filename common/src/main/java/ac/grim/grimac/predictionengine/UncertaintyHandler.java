package ac.grim.grimac.predictionengine;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.LastInstance;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityRideable;
import ac.grim.grimac.utils.data.packetentity.PacketEntityShulker;
import ac.grim.grimac.utils.data.packetentity.PacketEntityStrider;
import ac.grim.grimac.utils.lists.EvictingQueue;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.BoundingBoxSize;
import ac.grim.grimac.utils.nmsutil.GetBoundingBox;
import ac.grim.grimac.utils.nmsutil.ReachUtils;
import ac.grim.grimac.utils.nmsutil.StuckSpeed;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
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
    // How far the opening lid of a shulker we collide with as a box could have moved the player, by axis
    public double lidPushX, lidPushY, lidPushZ;
    private double shulkerLidX, shulkerLidY, shulkerLidZ;
    public boolean isNearGlitchyBlock = false;
    public boolean isOrWasNearGlitchyBlock = false;
    // Give horizontal lenience if the previous movement was 0.03 because their velocity is unknown
    public boolean lastMovementWasZeroPointZeroThree = false;
    public boolean couldHaveHiddenStuckReset = false;
    // Give horizontal lenience if the last movement reset velocity because 0.03 becomes unknown then
    public boolean lastMovementWasUnknown003VectorReset = false;
    // Handles 0.03 vertical false where actual velocity is greater than predicted because of previous lenience
    public boolean wasZeroPointThreeVertically = false;
    // How many entities are within 0.5 blocks of the player's bounding box that are pushable?
    public final EvictingQueue<Integer> collidingEntities = new EvictingQueue<>(3);
    // How many entities are within 0.5 blocks of the player's bounding box? Should only exclude entities in spectator
    public final EvictingQueue<Integer> riptideEntities = new EvictingQueue<>(3);
    // Fishing rod pulling is another method of adding to a player's velocity
    public final List<Integer> fishingRodPulls = new ArrayList<>();
    public SimpleCollisionBox fireworksBox = null;
    public SimpleCollisionBox fishingRodPullBox = null;
    public boolean shouldSimulateStuckSpeed = false;
    public int stuckSpeedMultiplierMask = StuckSpeed.NONE.getIndex();
    public int minimumStuckSpeedMultiplierMask = StuckSpeed.NONE.getIndex();

    public final LastInstance lastFlyingTicks;
    public final LastInstance lastFlyingStatusChange;
    public final LastInstance lastUnderwaterFlyingHack;
    public final LastInstance lastStuckSpeedMultiplier;
    public final LastInstance lastHardCollidingLerpingEntity;
    // A shulker box the client may or may not have, or the stretch of a moving lid, was in the player's reach
    public final LastInstance lastUncertainShulkerBox;
    // And it was where it could be what they stand on
    public final LastInstance lastUncertainShulkerBoxUnderfoot;
    // Such a box was all that kept the player in a smaller pose, so they may be in the taller one already
    public final LastInstance lastPoseHeldByShulkerBox;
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
        this.lastFlyingTicks = new LastInstance(player);
        this.lastFlyingStatusChange = new LastInstance(player);
        this.lastUnderwaterFlyingHack = new LastInstance(player);
        this.lastStuckSpeedMultiplier = new LastInstance(player);
        this.lastHardCollidingLerpingEntity = new LastInstance(player);
        this.lastUncertainShulkerBox = new LastInstance(player);
        this.lastUncertainShulkerBoxUnderfoot = new LastInstance(player);
        this.lastPoseHeldByShulkerBox = new LastInstance(player);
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
        this.collidingEntities.add(0);
    }

    public void tick() {
        pistonX.add(0d);
        pistonY.add(0d);
        pistonZ.add(0d);
        isStepMovement = false;

        isSteppingNearShulker = false;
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
        fireworksBox = null;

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

        int maxFireworks = player.fireworks.getMaxFireworksAppliedPossible() * 2;
        if (maxFireworks <= 0 || (!player.isGliding && !player.wasGliding)) {
            return;
        }

        fireworksBox = new SimpleCollisionBox();

        Vector3dm currentLook = ReachUtils.getLook(player, player.yaw, player.pitch);
        Vector3dm lastLook = ReachUtils.getLook(player, player.lastYaw, player.lastPitch);

        double antiTickSkipping = player.isPointThree() ? 0 : 0.05; // With 0.03, let that handle tick skipping

        double minX = Math.min(-antiTickSkipping, currentLook.getX()) + Math.min(-antiTickSkipping, lastLook.getX());
        double minY = Math.min(-antiTickSkipping, currentLook.getY()) + Math.min(-antiTickSkipping, lastLook.getY());
        double minZ = Math.min(-antiTickSkipping, currentLook.getZ()) + Math.min(-antiTickSkipping, lastLook.getZ());
        double maxX = Math.max(antiTickSkipping, currentLook.getX()) + Math.max(antiTickSkipping, lastLook.getX());
        double maxY = Math.max(antiTickSkipping, currentLook.getY()) + Math.max(antiTickSkipping, lastLook.getY());
        double maxZ = Math.max(antiTickSkipping, currentLook.getZ()) + Math.max(antiTickSkipping, lastLook.getZ());

        minX *= 1.7;
        minY *= 1.7;
        minZ *= 1.7;
        maxX *= 1.7;
        maxY *= 1.7;
        maxZ *= 1.7;

        minX = Math.max(-1.7, minX);
        minY = Math.max(-1.7, minY);
        minZ = Math.max(-1.7, minZ);
        maxX = Math.min(1.7, maxX);
        maxY = Math.min(1.7, maxY);
        maxZ = Math.min(1.7, maxZ);

        // The maximum movement impact a firework can have is 1.7 blocks/tick
        // This scales with the look vector linearly
        fireworksBox = new SimpleCollisionBox(minX, minY, minZ, maxX, maxY, maxZ);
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
        // Boats are too glitchy to check.
        // Yes, they have caused an insane amount of uncertainty!
        // Even 1 block offset reduction isn't enough... damn it mojang
        if (player.uncertaintyHandler.lastHardCollidingLerpingEntity.hasOccurredSince(3)) {
            offset -= 1.2;
        }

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

    public void checkForHardCollision() {
        // Look for boats the player could collide with
        if (hasHardCollision()) player.uncertaintyHandler.lastHardCollidingLerpingEntity.reset();
        checkForUncertainShulkerBoxes();
    }

    // A shulker we collide with as a box isn't one of the unknowns above. What we don't know about it is bounded: around
    // a packet that adds, moves, turns or removes it the client has the box or doesn't, and a moving lid is somewhere
    // between two steps. Such a box is in no collision here, so all it can do to a player in reach is stop them short
    // (the same expand to zero the hard entities get, without their offset reduction), and an opening lid can move them
    // by the step it took. Their ground state is only in doubt when the box could be under their feet.
    private void checkForUncertainShulkerBoxes() {
        double lastLidX = shulkerLidX, lastLidY = shulkerLidY, lastLidZ = shulkerLidZ;
        shulkerLidX = shulkerLidY = shulkerLidZ = 0;
        if (!player.compensatedEntities.shulkers.isEmpty()) {
            // Where the player was and where they got to this tick, and what touches that
            SimpleCollisionBox reach = player.boundingBox.copy();
            reach.encompass(GetBoundingBox.getCollisionBoxForPlayer(player, player.x, player.y, player.z));
            reach.expand(player.getMovementThreshold() + 0.01);

            for (PacketEntityShulker shulker : player.compensatedEntities.shulkers) {
                if (!shulker.isBox() || !shulker.isUncertain() || !shulker.couldBeInside(reach)) continue;
                lastUncertainShulkerBox.reset();
                if (shulker.couldBeUnder(reach)) lastUncertainShulkerBoxUnderfoot.reset();

                double push = shulker.getLargestLidPush();
                BlockFace open = shulker.getOpenDirection();
                shulkerLidX = Math.max(shulkerLidX, Math.abs(open.getModX()) * push);
                shulkerLidY = Math.max(shulkerLidY, Math.abs(open.getModY()) * push);
                shulkerLidZ = Math.max(shulkerLidZ, Math.abs(open.getModZ()) * push);
            }
        }
        // A push moves the player without being their speed, so the tick after is off by as much the other way
        lidPushX = Math.max(shulkerLidX, lastLidX);
        lidPushY = Math.max(shulkerLidY, lastLidY);
        lidPushZ = Math.max(shulkerLidZ, lastLidZ);
    }

    public boolean couldUncertainShulkerBoxBeIn(SimpleCollisionBox box) {
        for (PacketEntityShulker shulker : player.compensatedEntities.shulkers) {
            if (shulker.isBox() && shulker.isUncertain() && shulker.couldBeInside(box)) return true;
        }
        return false;
    }

    private boolean hasHardCollision() {
        // This bounding box can be infinitely large without crashing the server.
        // This works by the proof that if you collide with an object, you will stop near the object
        SimpleCollisionBox expandedBB = player.boundingBox.copy().expand(1);
        // Entities in our own vehicle stack move with us and can't be collided with (vanilla's isPassengerOfSameVehicle)
        PacketEntity root = player.compensatedEntities.self.getRootVehicle();
        return isSteppingNearShulker || regularHardCollision(expandedBB, root) || striderCollision(expandedBB, root) || boatCollision(expandedBB, root);
    }

    private boolean regularHardCollision(SimpleCollisionBox expandedBB, PacketEntity root) {
        for (PacketEntity entity : player.compensatedEntities.entityMap.values()) {
            // A shulker we collide with exactly isn't an unknown
            if (entity instanceof PacketEntityShulker shulker && shulker.isBox()) continue;
            if ((entity.isBoat || entity.getType() == EntityTypes.SHULKER || entity.isHappyGhast) && entity.getRootVehicle() != root
                    && entity.getPossibleCollisionBoxes().isIntersected(expandedBB)) {
                return true;
            }
        }

        return false;
    }

    private boolean striderCollision(SimpleCollisionBox expandedBB, PacketEntity root) {
        // Stiders can walk on top of other striders
        if (!(player.compensatedEntities.self.getRiding() instanceof PacketEntityStrider)) return false;

        for (PacketEntity entity : player.compensatedEntities.entityMap.values()) {
            if (entity.getType() == EntityTypes.STRIDER && entity.getRootVehicle() != root
                    && entity.getPossibleCollisionBoxes().isIntersected(expandedBB)) {
                return true;
            }
        }

        return false;
    }

    private boolean boatCollision(SimpleCollisionBox expandedBB, PacketEntity root) {
        // Boats can collide with quite literally anything
        final PacketEntity riding = player.compensatedEntities.self.getRiding();
        if (riding == null || !riding.isBoat) return false;

        for (PacketEntity entity : player.compensatedEntities.entityMap.values()) {
            if (entity.isPushable() && entity.getRootVehicle() != root
                    && entity.getPossibleCollisionBoxes().isIntersected(expandedBB)) {
                return true;
            }
        }
        return false;
    }
}
