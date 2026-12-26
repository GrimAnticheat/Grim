package ac.grim.grimac.predictionengine.predictions.rideable;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.blockeffects.PotentSulfurGeyser;
import ac.grim.grimac.predictionengine.predictions.PredictionEngine;
import ac.grim.grimac.utils.collisions.CollisionData;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.IndexedVector3d;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.VehicleLerp;
import ac.grim.grimac.utils.enums.BoatEntityStatus;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.BlockProperties;
import ac.grim.grimac.utils.nmsutil.Collisions;
import ac.grim.grimac.utils.nmsutil.GetBoundingBox;
import ac.grim.grimac.utils.nmsutil.StuckSpeed;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class PredictionEngineBoat extends PredictionEngine {
    public PredictionEngineBoat(GrimPlayer player) {
        player.uncertaintyHandler.collidingEntities.add(0); // We don't do collisions like living entities
        player.vehicleData.midTickY = 0;

        // This does stuff like getting the boat's movement on the water
        player.vehicleData.oldStatus = player.vehicleData.status;
        player.vehicleData.status = getStatus(player);
    }

    /**
     * Up to 26.2 the client looks for water before it interpolates the boat, so it's one more step behind
     */
    public static void initStatus(GrimPlayer player, VehicleLerp lerp) {
        final Vector3dm position = lerp.position.clone();
        if (lerp.steps > 0 && lerp.steps < 3 && player.getClientVersion().isOlderThan(ClientVersion.V_26_3)) {
            position.subtract(lerp.target.clone().subtract(lerp.position).multiply(1D / lerp.steps));
        }
        final SimpleCollisionBox box = player.boundingBox;
        player.boundingBox = GetBoundingBox.getCollisionBoxForPlayer(player, position.getX(), position.getY(), position.getZ());
        player.vehicleData.status = getStatus(player);
        player.boundingBox = box;
    }

    private static BoatEntityStatus getStatus(GrimPlayer player) {
        BoatEntityStatus status = isUnderwater(player);
        if (status != null) {
            player.vehicleData.waterLevel = player.boundingBox.maxY;
            return status;
        } else if (checkInWater(player)) {
            return BoatEntityStatus.IN_WATER;
        } else {
            float friction = getGroundFriction(player);
            if (friction > 0.0F) {
                player.vehicleData.landFriction = friction;
                return BoatEntityStatus.ON_LAND;
            } else {
                return BoatEntityStatus.IN_AIR;
            }
        }
    }

    private static @Nullable BoatEntityStatus isUnderwater(@NotNull GrimPlayer player) {
        SimpleCollisionBox box = player.boundingBox;
        double maxBoxY = box.maxY + 0.001D;
        int minX = GrimMath.floor(box.minX);
        int maxX = GrimMath.ceil(box.maxX);
        int minY = GrimMath.floor(box.maxY);
        int maxY = GrimMath.ceil(maxBoxY);
        int minZ = GrimMath.floor(box.minZ);
        int maxZ = GrimMath.ceil(box.maxZ);
        boolean underWater = false;

        for (int x = minX; x < maxX; ++x) {
            for (int y = minY; y < maxY; ++y) {
                for (int z = minZ; z < maxZ; ++z) {
                    double level = player.compensatedWorld.getWaterFluidLevelAt(x, y, z);
                    if (maxBoxY < y + level) {
                        if (!player.compensatedWorld.isWaterSourceBlock(x, y, z)) {
                            return BoatEntityStatus.UNDER_FLOWING_WATER;
                        }

                        underWater = true;
                    }
                }
            }
        }

        return underWater ? BoatEntityStatus.UNDER_WATER : null;
    }

    private static boolean checkInWater(GrimPlayer grimPlayer) {
        SimpleCollisionBox box = grimPlayer.boundingBox;
        int minX = GrimMath.floor(box.minX);
        int maxX = GrimMath.ceil(box.maxX);
        int minY = GrimMath.floor(box.minY);
        int maxY = GrimMath.ceil(box.minY + 0.001D);
        int minZ = GrimMath.floor(box.minZ);
        int maxZ = GrimMath.ceil(box.maxZ);
        boolean inWater = false;
        grimPlayer.vehicleData.waterLevel = -Double.MAX_VALUE;

        for (int x = minX; x < maxX; ++x) {
            for (int y = minY; y < maxY; ++y) {
                for (int z = minZ; z < maxZ; ++z) {
                    double level = grimPlayer.compensatedWorld.getWaterFluidLevelAt(x, y, z);
                    if (level > 0) {
                        float f = (float) ((float) y + level);
                        grimPlayer.vehicleData.waterLevel = Math.max(f, grimPlayer.vehicleData.waterLevel);
                        inWater |= box.minY < (double) f;
                    }
                }
            }
        }

        return inWater;
    }

    public static float getGroundFriction(GrimPlayer player) {
        SimpleCollisionBox playerBox = player.boundingBox;
        SimpleCollisionBox box = new SimpleCollisionBox(playerBox.minX, playerBox.minY - 0.001D, playerBox.minZ, playerBox.maxX, playerBox.minY, playerBox.maxZ, false);
        int minX = (int) (Math.floor(box.minX) - 1);
        int maxX = (int) (Math.ceil(box.maxX) + 1);
        int minY = (int) (Math.floor(box.minY) - 1);
        int maxY = (int) (Math.ceil(box.maxY) + 1);
        int minZ = (int) (Math.floor(box.minZ) - 1);
        int maxZ = (int) (Math.ceil(box.maxZ) + 1);

        float friction = 0;
        int blocks = 0;

        for (int x = minX; x < maxX; ++x) {
            for (int z = minZ; z < maxZ; ++z) {
                // can be 0, 1, or 2
                int j2 = (x != minX && x != maxX - 1 ? 0 : 1) + (z != minZ && z != maxZ - 1 ? 0 : 1);
                if (j2 == 2) continue;
                for (int y = minY; y < maxY; ++y) {
                    if (j2 == 1 && (y == minY || y == maxY - 1)) continue;

                    WrappedBlockState blockData = player.compensatedWorld.getBlock(x, y, z);
                    StateType blockMaterial = blockData.getType();

                    if (blockMaterial != StateTypes.LILY_PAD && CollisionData.getData(blockMaterial).getMovementCollisionBox(player, player.getClientVersion(), blockData, x, y, z).isIntersected(box)) {
                        friction += BlockProperties.getMaterialFriction(player, blockMaterial);
                        blocks++;
                    }
                }
            }
        }

        return friction / (float) blocks;
    }

    @Override
    public List<VectorData> applyInputsToVelocityPossibilities(GrimPlayer player, Set<VectorData> possibleVectors, float speed) {
        List<VectorData> vectors = new ArrayList<>();

        for (VectorData data : possibleVectors) {
            // TODO: is this correct?
            data.input = new Vector3dm(player.vehicleData.vehicleForward, 0, player.vehicleData.vehicleHorizontal);

            // Boats ignore forward steering, using raw inputs instead,
            // so if a player tries to move in both directions, a packet will
            // show that the player is staying, but the boat will move anyway
            if (player.vehicleData.vehicleForward == 0 && !player.vehicleData.isMovementHidden) {
                Vector3dm vector = data.vector.clone();
                controlBoat(player, vector, true);
                VectorData result = data.returnNewModified(vector, VectorData.VectorType.InputResult);
                result.input = data.input;
                addStuckSpeedResults(player, vectors, result);
            }

            Vector3dm vector = data.vector.clone();
            controlBoat(player, vector, false);
            VectorData result = data.returnNewModified(vector, VectorData.VectorType.InputResult);
            result.input = data.input;
            addStuckSpeedResults(player, vectors, result);
        }

        return vectors;
    }

    private void addStuckSpeedResults(GrimPlayer player, List<VectorData> vectors, VectorData result) {
        if (player.uncertaintyHandler.shouldSimulateStuckSpeed) {
            // only simulate no stuck speed if player is leaving
            if (player.uncertaintyHandler.minimumStuckSpeedMultiplierMask == 0 || !player.isForceStuckSpeed())
                addStuckSpeedResult(vectors, result, null);
            addStuckSpeedResult(vectors, result, player.stuckSpeedMultiplier);
            addPossibleStuckSpeedResults(player, vectors, result);
        } else {
            for (int applyStuckSpeed = 1; applyStuckSpeed >= 0; applyStuckSpeed--) {
                if (applyStuckSpeed == 0 && player.isForceStuckSpeed()) break;

                addStuckSpeedResult(vectors, result, applyStuckSpeed != 0 ? player.stuckSpeedMultiplier : null);
            }
        }
    }

    private void addPossibleStuckSpeedResults(GrimPlayer player, List<VectorData> vectors, VectorData result) {
        int possibleStuckSpeedMultipliers = player.uncertaintyHandler.stuckSpeedMultiplierMask;
        for (IndexedVector3d stuckSpeedMultiplier : StuckSpeed.POSSIBILITIES) {
            if ((possibleStuckSpeedMultipliers & stuckSpeedMultiplier.getIndex()) != 0 && stuckSpeedMultiplier.getIndex() != player.stuckSpeedMultiplier.getIndex()) {
                addStuckSpeedResult(vectors, result, stuckSpeedMultiplier);
            }
        }
    }

    private void addStuckSpeedResult(List<VectorData> vectors, VectorData result, IndexedVector3d stuckSpeedMultiplier) {
        if (stuckSpeedMultiplier != null) {
            result = result.returnNewModified(result.vector.clone().multiply(stuckSpeedMultiplier), VectorData.VectorType.StuckMultiplier);
        }
        result.stuckSpeedMultiplier = stuckSpeedMultiplier == null ? StuckSpeed.NONE : stuckSpeedMultiplier;
        vectors.add(result);
    }

    @Override
    public Set<VectorData> fetchPossibleStartTickVectors(GrimPlayer player) {
        Set<VectorData> vectors = player.getPossibleVelocities();
        addFluidPushingToStartingVectors(player, vectors);

        for (VectorData data : vectors) {
            floatBoat(player, data.vector);
        }

        return vectors;
    }

    @Override
    public void endOfTick(GrimPlayer player, double d) {
        super.endOfTick(player, d);
        Collisions.handleInsideBlocks(player);

        // yes, this is how mojank does it, only the first one counts the fall
        Collisions.applyEffectsFromBlocks(player);
        Collisions.applyEffectsFromBlocks(player, false);
        PotentSulfurGeyser.launchEntityTicker(player, player.clientVelocity, true);
    }

    @Override
    public boolean canSwimHop(GrimPlayer player) {
        return false;
    }

    private void floatBoat(GrimPlayer player, Vector3dm vector) {
        double gravity = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_20_5) ? 0.04 : 0.04F;
        double d1 = player.hasGravity ? -gravity : 0;
        double d2 = 0.0D;
        float invFriction = 0.05F;

        if (player.vehicleData.oldStatus == BoatEntityStatus.IN_AIR && player.vehicleData.status != BoatEntityStatus.IN_AIR && player.vehicleData.status != BoatEntityStatus.ON_LAND) {
            player.vehicleData.waterLevel = player.lastY + player.boundingBox.maxY - player.boundingBox.minY;

            player.lastY = getWaterLevelAbove(player) - 0.5625F + 0.101D;
            player.boundingBox = GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ);
            player.actualMovement = new Vector3dm(player.x - player.lastX, player.y - player.lastY, player.z - player.lastZ);
            vector.setY(0);

            player.vehicleData.lastYd = 0.0D;
            player.vehicleData.status = BoatEntityStatus.IN_WATER;
        } else {
            if (player.vehicleData.status == BoatEntityStatus.IN_WATER) {
                d2 = (player.vehicleData.waterLevel - player.lastY) / (player.boundingBox.maxY - player.boundingBox.minY);
                invFriction = 0.9F;
            } else if (player.vehicleData.status == BoatEntityStatus.UNDER_FLOWING_WATER) {
                d1 = -7.0E-4D;
                invFriction = 0.9F;
            } else if (player.vehicleData.status == BoatEntityStatus.UNDER_WATER) {
                d2 = 0.01F;
                invFriction = 0.45F;
            } else if (player.vehicleData.status == BoatEntityStatus.IN_AIR) {
                invFriction = 0.9F;
            } else if (player.vehicleData.status == BoatEntityStatus.ON_LAND) {
                invFriction = player.vehicleData.landFriction;
                player.vehicleData.landFriction /= 2.0F;
            }

            vector.setX(vector.getX() * invFriction);
            vector.setY(vector.getY() + d1);
            vector.setZ(vector.getZ() * invFriction);

            if (d2 > 0.0D) {
                double yVel = vector.getY();
                vector.setY((yVel + d2 * 0.06153846016296973D) * 0.75D);
            }
        }
    }

    public float getWaterLevelAbove(GrimPlayer player) {
        SimpleCollisionBox axisalignedbb = player.boundingBox;
        int i = (int) Math.floor(axisalignedbb.minX);
        int j = (int) Math.ceil(axisalignedbb.maxX);
        int k = (int) Math.floor(axisalignedbb.maxY);
        int l = (int) Math.ceil(axisalignedbb.maxY - player.vehicleData.lastYd);
        int i1 = (int) Math.floor(axisalignedbb.minZ);
        int j1 = (int) Math.ceil(axisalignedbb.maxZ);

        label39:
        for (int k1 = k; k1 < l; ++k1) {
            float f = 0.0F;

            for (int l1 = i; l1 < j; ++l1) {
                for (int i2 = i1; i2 < j1; ++i2) {
                    double level = player.compensatedWorld.getWaterFluidLevelAt(l1, k1, i2);

                    f = (float) Math.max(f, level);

                    if (f >= 1.0F) {
                        continue label39;
                    }
                }
            }

            if (f < 1.0F) {
                return (float) k1 + f;
            }
        }

        return (float) (l + 1);
    }

    private void controlBoat(GrimPlayer player, Vector3dm vector, boolean intermediate) {
        float f = 0.0F;
        if (player.vehicleData.vehicleHorizontal != 0 && (!intermediate && player.vehicleData.vehicleForward == 0)) {
            f += 0.005F;
        }

        //player.boatData.yRot += player.boatData.deltaRotation;
        if (intermediate || player.vehicleData.vehicleForward > 0.1) {
            f += 0.04F;
        }

        if (intermediate || player.vehicleData.vehicleForward < -0.01) {
            f -= 0.005F;
        }

        vector.add(player.trigHandler.sin(GrimMath.radians(-player.yaw)) * f, 0, player.trigHandler.cos(GrimMath.radians(player.yaw)) * f);
    }
}
