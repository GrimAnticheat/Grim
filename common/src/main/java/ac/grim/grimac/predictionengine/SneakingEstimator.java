package ac.grim.grimac.predictionengine;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.BlockProperties;
import ac.grim.grimac.utils.nmsutil.Collisions;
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
        final double max = getMaxHiddenSpeed();
        if (resetX) {
            sneakingPotentialHiddenVelocity.minX = Math.max(-max, sneakingPotentialHiddenVelocity.minX);
            sneakingPotentialHiddenVelocity.maxX = Math.min(max, sneakingPotentialHiddenVelocity.maxX);
        }
        if (resetZ) {
            sneakingPotentialHiddenVelocity.minZ = Math.max(-max, sneakingPotentialHiddenVelocity.minZ);
            sneakingPotentialHiddenVelocity.maxZ = Math.min(max, sneakingPotentialHiddenVelocity.maxZ);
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

        // START HACKERY

        // Avoid calling the method if the player isn't sneaking
        if (!player.uncertaintyHandler.stuckOnEdge.hasOccurredSince(0)) {
            sneakingPotentialHiddenVelocity = new SimpleCollisionBox();
            return;
        }

        final SimpleCollisionBox last = sneakingPotentialHiddenVelocity;
        final Vector3dm moved = player.actualMovement;
        sneakingPotentialHiddenVelocity = new SimpleCollisionBox();

        for (VectorData data : possible) {
            // Don't let the player always get jumping bonus, for example
            if (data.isJump() == player.predictedVelocity.isJump() && data.isKnockback() == player.predictedVelocity.isKnockback() && data.isExplosion() == player.predictedVelocity.isExplosion()) {
                if (player.uncertaintyHandler.lastStuckWest.hasOccurredSince(0) || player.uncertaintyHandler.lastStuckNorth.hasOccurredSince(0)) {
                    sneakingPotentialHiddenVelocity.minX = Math.min(sneakingPotentialHiddenVelocity.minX, last.minX + data.vector.getX() - moved.getX());
                    sneakingPotentialHiddenVelocity.minZ = Math.min(sneakingPotentialHiddenVelocity.minZ, last.minZ + data.vector.getZ() - moved.getZ());
                }

                if (player.uncertaintyHandler.lastStuckEast.hasOccurredSince(0) || player.uncertaintyHandler.lastStuckSouth.hasOccurredSince(0)) {
                    sneakingPotentialHiddenVelocity.maxX = Math.max(sneakingPotentialHiddenVelocity.maxX, last.maxX + data.vector.getX() - moved.getX());
                    sneakingPotentialHiddenVelocity.maxZ = Math.max(sneakingPotentialHiddenVelocity.maxZ, last.maxZ + data.vector.getZ() - moved.getZ());
                }
            }
        }
        // END HACKERY


        sneakingPotentialHiddenVelocity.minX *= trueFriction;
        sneakingPotentialHiddenVelocity.minZ *= trueFriction;
        sneakingPotentialHiddenVelocity.maxX *= trueFriction;
        sneakingPotentialHiddenVelocity.maxZ *= trueFriction;

        double heldSpeed = getMaxHiddenSpeed();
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

    // On the ground the edge can hold them back before we see it, the client sends no positions while it does
    private double getMaxHiddenSpeed() {
        final boolean onGround = Collisions.slowCouldPointThreeHitGround(player, player.lastX, player.lastY, player.lastZ)
                || Collisions.slowCouldPointThreeHitGround(player, player.x, player.y, player.z);
        return onGround ? Math.max(0.15, getMaxHeldSpeed()) : 0;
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
