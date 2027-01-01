package ac.grim.grimac.predictionengine;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.predictions.PredictionEngine;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.BlockProperties;
import com.github.retrooper.packetevents.util.Vector3d;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;

/**
 * ┌──────────────► 1.14 players leave sneaking two ticks
 * │                after they jump off the ground
 * │
 * │
 * ├──────────────► 1.8 players leave sneaking the tick after
 * │                when they jump off of the ground
 * │
 * <p>
 * Additionally, sneaking does NOT reset the amount of velocity a player gets from moving
 * This means that they accumulate velocity when sneaking against the edge
 * <p>
 * 1.14 players have sneaking slowdown delayed by 2 (!)(?) ticks fucking up any uncertainty quite badly
 * 1.8 players have sneaking slowdown applied immediately
 * <p>
 * Now 1.14 players having this delay isn't a big deal, although it makes god bridging painfully annoying
 * But without the idle packet, this kills predictions.  Thanks for this stupidity, Mojang.
 * <p>
 * So, this is a value patch like 0.03 because it can be "close enough" that it's better just to not skip ticks
 **/
public class SneakingEstimator extends GrimProcessor implements PostPredictionListener {
    @Getter
    private SimpleCollisionBox sneakingPotentialHiddenVelocity = new SimpleCollisionBox();
    @Getter
    private SimpleCollisionBox speedHeldByEntity = new SimpleCollisionBox();
    private float speed;
    private List<VectorData> possible = new ArrayList<>();

    public SneakingEstimator(GrimPlayer player) {
        super(player);
    }

    public void storePossibleVelocities(List<VectorData> possible, float speed) {
        this.possible = possible;
        this.speed = speed;
    }

    public void onVelocityReset(boolean resetX, boolean resetZ) {
        if (resetX && resetZ) speedHeldByEntity = getMaxSpeedHeldByEntity();
        if (resetX) {
            sneakingPotentialHiddenVelocity.minX = 0;
            sneakingPotentialHiddenVelocity.maxX = 0;
        }
        if (resetZ) {
            sneakingPotentialHiddenVelocity.minZ = 0;
            sneakingPotentialHiddenVelocity.maxZ = 0;
        }
    }

    @Override
    public void onPredictionComplete(final PredictionComplete predictionComplete) {
        if (!predictionComplete.isChecked()) return;

        // player.friction already includes air drag
        double trueFriction = player.friction;
        if (player.wasTouchingLava) trueFriction = 0.5;
        if (player.wasTouchingWater) trueFriction = 0.96;
        // Gliding takes its drag before the move, so the speed the edge held back carries over as it is
        if (player.isGliding) trueFriction = 1;
        trueFriction *= getBlockSpeedFactor();

        speedHeldByEntity = calculateSpeedHeldByEntity(trueFriction);

        // START HACKERY

        // Avoid calling the method if the player isn't sneaking
        if (!player.uncertaintyHandler.stuckOnEdge.hasOccurredSince(0)) {
            sneakingPotentialHiddenVelocity = new SimpleCollisionBox();
            return;
        }

        for (VectorData data : possible) {
            // Don't let the player always get jumping bonus, for example
            if (data.isJump() == player.predictedVelocity.isJump() && data.isKnockback() == player.predictedVelocity.isKnockback() && data.isExplosion() == player.predictedVelocity.isExplosion()) {
                // Fuck, we are compounding this which is very dangerous. After light testing seems fine... can we do better?
                if (player.uncertaintyHandler.lastStuckWest.hasOccurredSince(0) || player.uncertaintyHandler.lastStuckNorth.hasOccurredSince(0)) {
                    sneakingPotentialHiddenVelocity.minX = Math.min(sneakingPotentialHiddenVelocity.minX, data.vector.getX());
                    sneakingPotentialHiddenVelocity.minZ = Math.min(sneakingPotentialHiddenVelocity.minZ, data.vector.getZ());
                }

                if (player.uncertaintyHandler.lastStuckEast.hasOccurredSince(0) || player.uncertaintyHandler.lastStuckSouth.hasOccurredSince(0)) {
                    sneakingPotentialHiddenVelocity.maxX = Math.max(sneakingPotentialHiddenVelocity.maxX, data.vector.getX());
                    sneakingPotentialHiddenVelocity.maxZ = Math.max(sneakingPotentialHiddenVelocity.maxZ, data.vector.getZ());
                }
            }
        }
        // END HACKERY


        sneakingPotentialHiddenVelocity.minX *= trueFriction;
        sneakingPotentialHiddenVelocity.minZ *= trueFriction;
        sneakingPotentialHiddenVelocity.maxX *= trueFriction;
        sneakingPotentialHiddenVelocity.maxZ *= trueFriction;

        double heldSpeed = Math.max(0.15, getMaxHeldSpeed());
        sneakingPotentialHiddenVelocity.minX = Math.min(-heldSpeed, sneakingPotentialHiddenVelocity.minX);
        sneakingPotentialHiddenVelocity.minZ = Math.min(-heldSpeed, sneakingPotentialHiddenVelocity.minZ);
        sneakingPotentialHiddenVelocity.maxX = Math.max(heldSpeed, sneakingPotentialHiddenVelocity.maxX);
        sneakingPotentialHiddenVelocity.maxZ = Math.max(heldSpeed, sneakingPotentialHiddenVelocity.maxZ);

        // Now we just have to handle reducing this velocity over ticks so we know when it's being abused
        if (!player.uncertaintyHandler.lastStuckEast.hasOccurredSince(0)) {
            sneakingPotentialHiddenVelocity.maxX = 0;
        }
        if (!player.uncertaintyHandler.lastStuckWest.hasOccurredSince(0)) {
            sneakingPotentialHiddenVelocity.minX = 0;
        }
        if (!player.uncertaintyHandler.lastStuckNorth.hasOccurredSince(0)) {
            sneakingPotentialHiddenVelocity.minZ = 0;
        }
        if (!player.uncertaintyHandler.lastStuckSouth.hasOccurredSince(0)) {
            sneakingPotentialHiddenVelocity.maxZ = 0;
        }
    }

    private SimpleCollisionBox getMaxSpeedHeldByEntity() {
        final boolean canBeHeld = (player.isSneaking || player.wasSneaking) && player.uncertaintyHandler.isStoppedByEntity(true);
        final double max = canBeHeld ? getMaxHeldSpeed() : 0;
        return new SimpleCollisionBox(-max, 0, -max, max, 0, max);
    }

    private SimpleCollisionBox calculateSpeedHeldByEntity(double friction) {
        SimpleCollisionBox held = getMaxSpeedHeldByEntity();
        if (!player.isSneaking && !player.wasSneaking || !player.uncertaintyHandler.lastHardCollidingLerpingEntity.hasOccurredSince(0)) return held;

        for (VectorData data : possible) {
            if (data.isKnockback() != player.predictedVelocity.isKnockback() || data.isExplosion() != player.predictedVelocity.isExplosion()) continue;
            Vector3dm carried = PredictionEngine.carriedVelocity(data);
            if (carried == null) continue;

            double inputX = data.vector.getX() - carried.getX();
            double inputZ = data.vector.getZ() - carried.getZ();
            held.minX = Math.min(held.minX, (Math.min(carried.getX(), speedHeldByEntity.minX) + inputX) * friction);
            held.maxX = Math.max(held.maxX, (Math.max(carried.getX(), speedHeldByEntity.maxX) + inputX) * friction);
            held.minZ = Math.min(held.minZ, (Math.min(carried.getZ(), speedHeldByEntity.minZ) + inputZ) * friction);
            held.maxZ = Math.max(held.maxZ, (Math.max(carried.getZ(), speedHeldByEntity.maxZ) + inputZ) * friction);
        }

        return held;
    }

    // Pressing into an edge builds up speed until friction takes as much as the keys add.
    // It takes swift sneak, speed or ice to get that above 0.15
    private double getMaxHeldSpeed() {
        if (!player.lastOnGround || player.wasTouchingWater || player.wasTouchingLava || player.isGliding) return 0;

        // Both keys of a diagonal count in full, up to a length of 1
        double input = Math.min(1, 0.98 * Math.sqrt(2) * player.sneakingSpeedMultiplier);
        // Blue ice is at 0.9, attributes could take friction away completely
        double friction = Math.min(0.91, player.friction) * getBlockSpeedFactor();
        return speed * input * friction / (1 - friction);
    }

    // Soul sand and honey slow down the speed an edge holds back too
    private float getBlockSpeedFactor() {
        return BlockProperties.getBlockSpeedFactor(player, player.mainSupportingBlockData, new Vector3d(player.x, player.y, player.z));
    }
}
