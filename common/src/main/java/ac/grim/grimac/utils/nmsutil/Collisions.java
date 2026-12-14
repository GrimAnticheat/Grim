package ac.grim.grimac.utils.nmsutil;

import ac.grim.grimac.events.packets.PacketWorldBorder;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.blockeffects.BlockEffectsResolver;
import ac.grim.grimac.predictionengine.blockeffects.impl.BlockEffectsResolverV1_21_10;
import ac.grim.grimac.predictionengine.blockeffects.impl.BlockEffectsResolverV1_21_2;
import ac.grim.grimac.predictionengine.blockeffects.impl.BlockEffectsResolverV1_21_4;
import ac.grim.grimac.predictionengine.blockeffects.impl.BlockEffectsResolverV1_21_5;
import ac.grim.grimac.predictionengine.blockeffects.impl.BlockEffectsResolverV1_21_6;
import ac.grim.grimac.utils.chunks.Column;
import ac.grim.grimac.utils.collisions.BlockGeometry;
import ac.grim.grimac.utils.collisions.CollisionData;
import ac.grim.grimac.utils.collisions.MovementCollisions;
import ac.grim.grimac.utils.collisions.VanillaShape;
import ac.grim.grimac.utils.collisions.datatypes.CollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.tags.SyncedTags;
import ac.grim.grimac.utils.functions.BlockAndPositionConsumer;
import ac.grim.grimac.utils.functions.BlockAndPositionPredicate;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.potion.PotionTypes;
import com.github.retrooper.packetevents.protocol.world.Direction;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.defaulttags.BlockTags;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3i;
import lombok.experimental.UtilityClass;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

@UtilityClass
public final class Collisions {
    public static final double COLLISION_EPSILON = 1.0E-7;

    private static final boolean IS_FOURTEEN = PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_14); // Optimization for chunks with empty block count
    private static final Axis[][] ORDERS = {
            {Axis.Y, Axis.X, Axis.Z}, {Axis.Y, Axis.Z, Axis.X},
            {Axis.X, Axis.Y, Axis.Z}, {Axis.X, Axis.Z, Axis.Y},
            {Axis.Z, Axis.X, Axis.Y}, {Axis.Z, Axis.Y, Axis.X}
    };

    private static final ThreadLocal<Sweep> SWEEP = ThreadLocal.withInitial(Sweep::new);

    private static final class Sweep {
        final MovementCollisions movement = new MovementCollisions();
        final MovementCollisions steps = new MovementCollisions();
        final SimpleCollisionBox search = new SimpleCollisionBox();
        final SimpleCollisionBox work = new SimpleCollisionBox();
        final SimpleCollisionBox stepStart = new SimpleCollisionBox();
        final Vector3dm movementResult = new Vector3dm();
        final Vector3dm stepResult = new Vector3dm();
        boolean inUse;
    }

    public static boolean slowCouldPointThreeHitGround(GrimPlayer player, double x, double y, double z) {
        SimpleCollisionBox oldBB = player.boundingBox;
        player.boundingBox = GetBoundingBox.getBoundingBoxFromPosAndSize(player, x, y, z, 0.6f, 0.06f);

        double movementThreshold = player.getMovementThreshold();
        double posXZ = collide(player, movementThreshold, -movementThreshold, movementThreshold).getY();
        double negXNegZ = collide(player, -movementThreshold, -movementThreshold, -movementThreshold).getY();
        double posXNegZ = collide(player, movementThreshold, -movementThreshold, -movementThreshold).getY();
        double posZNegX = collide(player, -movementThreshold, -movementThreshold, movementThreshold).getY();

        player.boundingBox = oldBB;
        return negXNegZ != -movementThreshold || posXNegZ != -movementThreshold || posXZ != -movementThreshold || posZNegX != -movementThreshold;
    }

    // Call this when there isn't uncertainty on the Y axis
    public static Vector3dm collide(GrimPlayer player, double desiredX, double desiredY, double desiredZ) {
        return collide(player, desiredX, desiredY, desiredZ, desiredY, null);
    }

    public static Vector3dm collide(GrimPlayer player, double desiredX, double desiredY, double desiredZ, double clientVelY, VectorData data) {
        if (desiredX == 0 && desiredY == 0 && desiredZ == 0) return new Vector3dm();

        // A 0.03 ground check can enter collide again while its caller still needs the first sweep.
        Sweep sweep = SWEEP.get();
        if (sweep.inUse) sweep = new Sweep();
        sweep.inUse = true;
        try {
            return collide(player, desiredX, desiredY, desiredZ, clientVelY, data, sweep);
        } finally {
            sweep.movement.reset();
            sweep.steps.reset();
            sweep.inUse = false;
        }
    }

    private static Vector3dm collide(GrimPlayer player, double desiredX, double desiredY, double desiredZ,
                                    double clientVelY, VectorData data, Sweep sweep) {
        final SimpleCollisionBox grabBoxesBB = sweep.search.setFrom(player.boundingBox);
        MovementCollisions desiredMovementCollisionBoxes = sweep.movement;
        if (desiredX == 0 && desiredZ == 0) {
            grabBoxesBB.expandToCoordinate(0, desiredY, 0);
            // The border extends infinitely in Y, so it cannot change a vertical displacement.
            scanBlocks(player, grabBoxesBB, desiredMovementCollisionBoxes, null);
            return new Vector3dm(desiredX, desiredMovementCollisionBoxes.collide(Axis.Y, player.boundingBox, desiredY), desiredZ);
        }

        final double stepUpHeight = player.getMaxUpStep();
        // don't bother getting the collisions if we don't need them.
        if (stepUpHeight > 0.0 && (player.lastOnGround || desiredY < 0 || clientVelY < 0)) {
            if (desiredY <= 0.0) {
                grabBoxesBB.expandToCoordinate(desiredX, desiredY, desiredZ);
                grabBoxesBB.maxY += stepUpHeight;
            } else {
                grabBoxesBB.expandToCoordinate(desiredX, Math.max(stepUpHeight, desiredY), desiredZ);
            }
        } else {
            grabBoxesBB.expandToCoordinate(desiredX, desiredY, desiredZ);
        }
        getCollisionBoxes(player, grabBoxesBB, desiredMovementCollisionBoxes, false);

        double bestInput = Double.MAX_VALUE;
        Vector3dm bestOrderResult = new Vector3dm();
        double targetX = GrimMath.clamp(player.actualMovement.getX(), Math.min(0, desiredX), Math.max(0, desiredX));
        double targetY = GrimMath.clamp(player.actualMovement.getY(), Math.min(0, desiredY), Math.max(stepUpHeight, desiredY));
        double targetZ = GrimMath.clamp(player.actualMovement.getZ(), Math.min(0, desiredZ), Math.max(0, desiredZ));

        // With only one horizontal component the two Y-first orders are identical.
        boolean singleHorizontal = desiredX == 0 || desiredZ == 0;
        int orders = singleHorizontal ? 1 : 2;
        if (data != null && data.isZeroPointZeroThree() && !(singleHorizontal && desiredY == 0)) {
            orders = ORDERS.length;
        }
        int heightCount = -1;
        double previousY = 0;
        boolean previousGround = false;
        for (int i = 0; i < orders; i++) {
            Axis[] order = ORDERS[i];
            Vector3dm collisionResult = clip(sweep.movementResult, desiredX, desiredY, desiredZ,
                    sweep.work.setFrom(player.boundingBox), desiredMovementCollisionBoxes, order);

            // While running up stairs and holding space, the player activates the "lastOnGround" part without otherwise being able to step
            // 0.03 movement must compensate for stepping elsewhere.  Too much of a hack to include in this method.
            boolean movingIntoGroundReal = player.pointThreeEstimator.closeEnoughToGroundToStepWithPointThree(data, clientVelY) || collisionResult.getY() != desiredY && (desiredY < 0 || clientVelY < 0);
            boolean movingIntoGround = player.lastOnGround || movingIntoGroundReal;

            // If the player has x or z collision, is going in the downwards direction in the last or this tick, and can step up
            // If not, just return the collisions without stepping up that we calculated earlier

            // At high ping, if you get setback, then you can reach the ground in time. When you are teleported back up by the setback, the game allows you to step up legitimately. By disallowing stepping we prevent a step exploit.
            final boolean disallowStepping = player.getSetbackTeleportUtil().getRequiredSetBack() != null && player.getSetbackTeleportUtil().getRequiredSetBack().getTicksComplete() == 1;
            if (!disallowStepping && stepUpHeight > 0.0F && movingIntoGround && (collisionResult.getX() != desiredX || collisionResult.getZ() != desiredZ)) {
                player.uncertaintyHandler.isStepMovement = true;
                // 1.21 significantly refactored this
                if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21)) {
                    SimpleCollisionBox startingOffsetBox = sweep.stepStart;
                    MovementCollisions stepCollisions = sweep.steps;
                    if (heightCount < 0 || previousGround != movingIntoGroundReal || previousY != collisionResult.getY()) {
                        previousGround = movingIntoGroundReal;
                        previousY = collisionResult.getY();
                        startingOffsetBox.setFrom(player.boundingBox);
                        if (movingIntoGroundReal) startingOffsetBox.offset(0.0, previousY, 0.0);
                        SimpleCollisionBox stepSearch = sweep.search.setFrom(startingOffsetBox).expandToCoordinate(desiredX, stepUpHeight, desiredZ);
                        if (!movingIntoGroundReal) stepSearch.expandToCoordinate(0.0, -1.0E-5F, 0.0);

                        stepCollisions.reset();
                        getCollisionBoxes(player, stepSearch, stepCollisions, false);
                        heightCount = stepCollisions.collectStepHeights(startingOffsetBox.minY, (float) stepUpHeight, (float) previousY);
                    }
                    for (int j = 0; j < heightCount; j++) {
                        Vector3dm vec3d2 = clip(sweep.stepResult, desiredX, stepCollisions.stepHeight(j), desiredZ,
                                sweep.work.setFrom(startingOffsetBox), stepCollisions, order);
                        if (getHorizontalDistanceSqr(vec3d2) > getHorizontalDistanceSqr(collisionResult)) {
                            final double d = player.boundingBox.minY - startingOffsetBox.minY;
                            collisionResult = vec3d2.add(0.0, -d, 0.0);
                            break;
                        }
                    }
                } else {
                    Vector3dm regularStepUp = collideBoundingBoxLegacy(new Vector3dm(desiredX, stepUpHeight, desiredZ), player.boundingBox, desiredMovementCollisionBoxes, order);

                    // 1.7 clients do not have this stepping bug fix
                    if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_8)) {
                        Vector3dm stepUpBugFix = collideBoundingBoxLegacy(new Vector3dm(0, stepUpHeight, 0), player.boundingBox.copy().expandToCoordinate(desiredX, 0, desiredZ), desiredMovementCollisionBoxes, order);
                        if (stepUpBugFix.getY() < stepUpHeight) {
                            Vector3dm stepUpBugFixResult = collideBoundingBoxLegacy(new Vector3dm(desiredX, 0, desiredZ), player.boundingBox.copy().offset(0, stepUpBugFix.getY(), 0), desiredMovementCollisionBoxes, order).add(stepUpBugFix);
                            if (getHorizontalDistanceSqr(stepUpBugFixResult) > getHorizontalDistanceSqr(regularStepUp)) {
                                regularStepUp = stepUpBugFixResult;
                            }
                        }
                    }

                    if (getHorizontalDistanceSqr(regularStepUp) > getHorizontalDistanceSqr(collisionResult)) {
                        collisionResult = regularStepUp.add(collideBoundingBoxLegacy(new Vector3dm(0, -regularStepUp.getY() + (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14) ? desiredY : 0), 0), player.boundingBox.copy().offset(regularStepUp.getX(), regularStepUp.getY(), regularStepUp.getZ()), desiredMovementCollisionBoxes, order));
                    }
                }
            }

            double resultAccuracy = collisionResult.distanceSquared(targetX, targetY, targetZ);

            // Step movement doesn't care about ground (due to 0.03)
            if (player.wouldCollisionResultFlagGroundSpoof(desiredY, collisionResult.getY())) {
                resultAccuracy += 1;
            }

            if (resultAccuracy < bestInput) {
                bestOrderResult.copy(collisionResult);
                bestInput = resultAccuracy;
                if (resultAccuracy < 0.00001 * 0.00001) break;
            }

        }
        return bestOrderResult;
    }

    public static boolean addWorldBorder(GrimPlayer player, SimpleCollisionBox wantedBB, List<SimpleCollisionBox> listOfBlocks, boolean onlyCheckCollide) {
        // Worldborders were added in 1.8
        // Don't add to border unless the player is colliding with it and is near it
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_8)) {
            PacketWorldBorder border = player.checkManager.get(PacketWorldBorder.class);

            double minX = Math.floor(border.getMinX());
            double minZ = Math.floor(border.getMinZ());
            double maxX = Math.ceil(border.getMaxX());
            double maxZ = Math.ceil(border.getMaxZ());

            // If the player is fully within the worldborder
            double toMinX = player.lastX - minX;
            double toMaxX = maxX - player.lastX;
            double minimumInXDirection = Math.min(toMinX, toMaxX);

            double toMinZ = player.lastZ - minZ;
            double toMaxZ = maxZ - player.lastZ;
            double minimumInZDirection = Math.min(toMinZ, toMaxZ);

            double distanceToBorder = Math.min(minimumInXDirection, minimumInZDirection);

            // If the player's is within 16 blocks of the worldborder, add the worldborder to the collisions (optimization)
            if (distanceToBorder < 16 && player.lastX > minX && player.lastX < maxX && player.lastZ > minZ && player.lastZ < maxZ) {
                if (listOfBlocks == null) listOfBlocks = new ArrayList<>();

                // South border
                listOfBlocks.add(new SimpleCollisionBox(minX - 10, Double.NEGATIVE_INFINITY, maxZ, maxX + 10, Double.POSITIVE_INFINITY, maxZ, false));
                // North border
                listOfBlocks.add(new SimpleCollisionBox(minX - 10, Double.NEGATIVE_INFINITY, minZ, maxX + 10, Double.POSITIVE_INFINITY, minZ, false));
                // East border
                listOfBlocks.add(new SimpleCollisionBox(maxX, Double.NEGATIVE_INFINITY, minZ - 10, maxX, Double.POSITIVE_INFINITY, maxZ + 10, false));
                // West border
                listOfBlocks.add(new SimpleCollisionBox(minX, Double.NEGATIVE_INFINITY, minZ - 10, minX, Double.POSITIVE_INFINITY, maxZ + 10, false));

                if (onlyCheckCollide) {
                    for (SimpleCollisionBox box : listOfBlocks) {
                        if (box.isIntersected(wantedBB)) return true;
                    }
                }
            }
        }
        return false;
    }

    // This is mostly taken from Tuinity collisions
    public static boolean getCollisionBoxes(GrimPlayer player, SimpleCollisionBox wantedBB, List<SimpleCollisionBox> listOfBlocks, boolean onlyCheckCollide) {
        if (addWorldBorder(player, wantedBB, listOfBlocks, onlyCheckCollide) && onlyCheckCollide) return true;
        return scanBlocks(player, wantedBB, onlyCheckCollide ? null : listOfBlocks, null);
    }

    // Consumers require strict intersection. The boolean collision query also counts touching faces.
    private static boolean scanBlocks(GrimPlayer player, SimpleCollisionBox wantedBB,
                                      List<SimpleCollisionBox> output, BlockAndPositionConsumer consumer) {
        final ClientVersion client = player.getClientVersion();
        final BlockGeometry geometry = BlockGeometry.forClient(client);
        int minBlockX = (int) Math.floor(wantedBB.minX - COLLISION_EPSILON) - 1;
        int maxBlockX = (int) Math.floor(wantedBB.maxX + COLLISION_EPSILON) + 1;
        int minBlockY = (int) Math.floor(wantedBB.minY - COLLISION_EPSILON) - 1;
        int maxBlockY = (int) Math.floor(wantedBB.maxY + COLLISION_EPSILON) + 1;
        int minBlockZ = (int) Math.floor(wantedBB.minZ - COLLISION_EPSILON) - 1;
        int maxBlockZ = (int) Math.floor(wantedBB.maxZ + COLLISION_EPSILON) + 1;

        final int minSection = player.compensatedWorld.getMinHeight() >> 4;
        final int minBlock = minSection << 4;
        final int maxBlock = player.compensatedWorld.getMaxHeight() - 1;

        int minChunkX = minBlockX >> 4;
        int maxChunkX = maxBlockX >> 4;

        int minChunkZ = minBlockZ >> 4;
        int maxChunkZ = maxBlockZ >> 4;

        int minYIterate = Math.max(minBlock, minBlockY);
        int maxYIterate = Math.min(maxBlock, maxBlockY);

        for (int currChunkZ = minChunkZ; currChunkZ <= maxChunkZ; ++currChunkZ) {
            int minZ = currChunkZ == minChunkZ ? minBlockZ & 15 : 0; // coordinate in chunk
            int maxZ = currChunkZ == maxChunkZ ? maxBlockZ & 15 : 15; // coordinate in chunk

            for (int currChunkX = minChunkX; currChunkX <= maxChunkX; ++currChunkX) {
                int minX = currChunkX == minChunkX ? minBlockX & 15 : 0; // coordinate in chunk
                int maxX = currChunkX == maxChunkX ? maxBlockX & 15 : 15; // coordinate in chunk

                int chunkXGlobalPos = currChunkX << 4;
                int chunkZGlobalPos = currChunkZ << 4;

                Column chunk = player.compensatedWorld.getChunk(currChunkX, currChunkZ);
                if (chunk == null) continue;

                BaseChunk[] sections = chunk.chunks();

                for (int y = minYIterate; y <= maxYIterate; ++y) {
                    int sectionIndex = (y >> 4) - minSection;

                    BaseChunk section = sections[sectionIndex];

                    if (section == null || (IS_FOURTEEN && section.isEmpty())) { // Check for empty on 1.13+ servers
                        // empty
                        // skip to next section
                        y = (y & ~15) + 15; // increment by 15: iterator loop increments by the extra one
                        continue;
                    }

                    for (int currZ = minZ; currZ <= maxZ; ++currZ) {
                        int z = currZ | chunkZGlobalPos;
                        // Thanks SpottedLeaf for this optimization, I took edgeCount from Tuinity
                        int yzEdges = ((y == minBlockY || y == maxBlockY) ? 1 : 0)
                                + ((z == minBlockZ || z == maxBlockZ) ? 1 : 0);
                        for (int currX = minX; currX <= maxX; ++currX) {
                            int x = currX | chunkXGlobalPos;
                            int edgeCount = yzEdges + ((x == minBlockX || x == maxBlockX) ? 1 : 0);
                            if (edgeCount == 3) continue;

                            int id = section.getBlockId(currX, y & 15, currZ);
                            // Works on both legacy and modern!  Faster than checking for material types, most common case
                            if (id == 0) continue;

                            BlockGeometry.Entry entry = geometry == null ? null : geometry.entry(id);
                            VanillaShape shape = entry == null ? null : entry.collision();
                            if (shape != null) {
                                if (shape.isEmpty() || (edgeCount > 0 && !entry.exceedsCube())) continue;
                                if (edgeCount == 2 && WrappedBlockState.getByGlobalId(CompensatedWorld.blockVersion, id, false).getType() != StateTypes.PISTON_HEAD) continue;
                                if (output != null) shape.appendBoxes(output, x, y, z);
                                else if (consumer != null) {
                                    if (shape.isIntersected(wantedBB, x, y, z)) {
                                        consumer.accept(WrappedBlockState.getByGlobalId(CompensatedWorld.blockVersion, id, false), x, y, z);
                                    }
                                } else if (shape.isCollided(wantedBB, x, y, z)) return true;
                                continue;
                            }

                            WrappedBlockState data = WrappedBlockState.getByGlobalId(CompensatedWorld.blockVersion, id, false);
                            StateType type = data.getType();
                            if (edgeCount == 1 && !Materials.isShapeExceedsCube(type) && (entry == null || !entry.exceedsCube())) continue;
                            if (edgeCount == 2 && type != StateTypes.PISTON_HEAD) continue;
                            CollisionBox box = CollisionData.contextual(player, client, data, x, y, z, entry);
                            if (output != null) box.downCast(output);
                            else if (consumer != null) {
                                if (box.isIntersected(wantedBB)) consumer.accept(data, x, y, z);
                            } else if (box.isCollided(wantedBB)) return true;
                        }
                    }
                }
            }
        }

        return false;
    }

    private static Vector3dm collideBoundingBoxLegacy(Vector3dm toCollide, SimpleCollisionBox box,
                                                      MovementCollisions collisions, Axis[] order) {
        return clip(toCollide, toCollide.getX(), toCollide.getY(), toCollide.getZ(), box.copy(), collisions, order);
    }

    private static Vector3dm clip(Vector3dm result, double x, double y, double z, SimpleCollisionBox setBB,
                                 MovementCollisions collisions, Axis[] order) {
        for (Axis axis : order) {
            if (axis == Axis.X) {
                x = collisions.collide(axis, setBB, x);
                setBB.offset(x, 0.0D, 0.0D);
            } else if (axis == Axis.Y) {
                y = collisions.collide(axis, setBB, y);
                setBB.offset(0.0D, y, 0.0D);
            } else if (axis == Axis.Z) {
                z = collisions.collide(axis, setBB, z);
                setBB.offset(0.0D, 0.0D, z);
            }
        }

        return result.set(x, y, z);
    }

    public static boolean isEmpty(GrimPlayer player, SimpleCollisionBox playerBB) {
        return !getCollisionBoxes(player, playerBB, null, true);
    }

    public static double getHorizontalDistanceSqr(Vector3dm vector) {
        return vector.getX() * vector.getX() + vector.getZ() * vector.getZ();
    }

    public static Vector3dm maybeBackOffFromEdge(Vector3dm vec3, GrimPlayer player, boolean overrideVersion) {
        if (!player.isFlying && player.isSneaking && isAboveGround(player)) {
            double x = vec3.getX();
            double z = vec3.getZ();

            double maxStepDown = overrideVersion || player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_11) ? -player.getMaxUpStep() : -1 + COLLISION_EPSILON;

            while (x != 0.0 && canFallAtLeast(player, x, 0.0, -maxStepDown)) {
                if (x < 0.05D && x >= -0.05D) {
                    x = 0.0D;
                } else if (x > 0.0D) {
                    x -= 0.05D;
                } else {
                    x += 0.05D;
                }
            }
            while (z != 0.0 && canFallAtLeast(player, 0.0, z, -maxStepDown)) {
                if (z < 0.05D && z >= -0.05D) {
                    z = 0.0D;
                } else if (z > 0.0D) {
                    z -= 0.05D;
                } else {
                    z += 0.05D;
                }
            }
            while (x != 0.0 && z != 0.0 && canFallAtLeast(player, x, z, -maxStepDown)) {
                if (x < 0.05D && x >= -0.05D) {
                    x = 0.0D;
                } else if (x > 0.0D) {
                    x -= 0.05D;
                } else {
                    x += 0.05D;
                }

                if (z < 0.05D && z >= -0.05D) {
                    z = 0.0D;
                } else if (z > 0.0D) {
                    z -= 0.05D;
                } else {
                    z += 0.05D;
                }
            }
            vec3 = new Vector3dm(x, vec3.getY(), z);
        }

        return vec3;
    }

    public static boolean isAboveGround(GrimPlayer player) {
        // https://bugs.mojang.com/browse/MC-2404
        return player.lastOnGround || (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_16_2) && (player.fallDistance < player.getMaxUpStep() &&
                !canFallAtLeast(player, 0.0, 0.0, player.getMaxUpStep() - player.fallDistance)));
    }

    // Whether a sneaking player has nothing to stand on within this height, this far from where it is
    private static boolean canFallAtLeast(GrimPlayer player, double x, double z, double height) {
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_20_5)) {
            // 1.20.5+ only looks at the space under the feet (Player#canFallAtLeast), so a wall next to the
            // player is not ground. In from the sides and the top because isEmpty counts touching as colliding
            // (1.21.5+ moves the sides in by the same 1.0E-7 itself)
            SimpleCollisionBox box = player.boundingBox;
            double below = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_5) ? COLLISION_EPSILON : (double) 1.0E-5F;
            return isEmpty(player, new SimpleCollisionBox(
                    box.minX + COLLISION_EPSILON + x, box.minY - height - below, box.minZ + COLLISION_EPSILON + z,
                    box.maxX - COLLISION_EPSILON + x, box.minY - COLLISION_EPSILON, box.maxZ - COLLISION_EPSILON + z, false));
        }

        return isEmpty(player, player.boundingBox.copy().offset(x, -height, z));
    }

    public static void handleInsideBlocks(GrimPlayer player) {
        // Mojang rewrote this whole logic in 1.21.2 (see Collisions#applyEffectsFromBlocks)
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2)) return;
        // Use the bounding box for after the player's movement is applied
        double expandAmount = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_19_4) ? 1e-5 : 0.001;
        SimpleCollisionBox box = (player.inVehicle()
                ? GetBoundingBox.getCollisionBoxForPlayer(player, player.x, player.y, player.z)
                : player.boundingBox.copy()).expand(-expandAmount);

        int minX = GrimMath.mojangFloor(box.minX);
        int minY = GrimMath.mojangFloor(box.minY);
        int minZ = GrimMath.mojangFloor(box.minZ);
        int maxX = GrimMath.mojangFloor(box.maxX);
        int maxY = GrimMath.mojangFloor(box.maxY);
        int maxZ = GrimMath.mojangFloor(box.maxZ);

        if (player.compensatedWorld.areChunksUnloadedAt(minX, minY, minZ, maxX, maxY, maxZ))
            return;

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    WrappedBlockState block = player.compensatedWorld.getBlock(x, y, z);
                    StateType blockType = block.getType();

                    if (blockType.isAir()) {
                        continue;
                    }

                    onInsideBlock(player, player.clientVelocity, false, blockType, block, x, y, z, true);
                }
            }
        }
    }

    public static void onInsideBlock(GrimPlayer player, Vector3dm clientVelocity, boolean onlyApplyVelocity, StateType blockType, WrappedBlockState block, int blockX, int blockY, int blockZ, boolean magic) {
        PacketEntity riding = player.compensatedEntities.self.getRiding();
        boolean stuckEntityIsLiving = riding == null || riding.isLivingEntity;

        if (blockType == StateTypes.NETHER_PORTAL) {
            player.intersectedWithNetherPortal = true;
        }

        if (!onlyApplyVelocity && blockType == StateTypes.COBWEB) {
            if (stuckEntityIsLiving && player.compensatedEntities.hasPotionEffect(PotionTypes.WEAVING)) {
                player.stuckSpeedMultiplier = StuckSpeed.COBWEB_WEAVING;
            } else {
                player.stuckSpeedMultiplier = StuckSpeed.COBWEB;
            }
        }

        if (!onlyApplyVelocity && stuckEntityIsLiving && blockType == StateTypes.SWEET_BERRY_BUSH
                && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14)) {
            player.stuckSpeedMultiplier = StuckSpeed.SWEET_BERRY_BUSH;
        }

        if (!onlyApplyVelocity && blockType == StateTypes.POWDER_SNOW && blockX == Math.floor(player.x) && blockY == Math.floor(player.y) && blockZ == Math.floor(player.z)
                && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_17)) {
            player.stuckSpeedMultiplier = StuckSpeed.POWDER_SNOW;
        }

        if (blockType == StateTypes.SOUL_SAND && player.getClientVersion().isOlderThan(ClientVersion.V_1_15)) {
            clientVelocity.setX(clientVelocity.getX() * 0.4D);
            clientVelocity.setZ(clientVelocity.getZ() * 0.4D);
        }

        if (!onlyApplyVelocity && blockType == StateTypes.LAVA && player.getClientVersion().isOlderThan(ClientVersion.V_1_16) && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14)) {
            player.wasTouchingLava = true;
        }

        if (blockType == StateTypes.BUBBLE_COLUMN && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_13) && magic) {
            WrappedBlockState blockAbove = player.compensatedWorld.getBlock(blockX, blockY + 1, blockZ);

            if (player.inVehicle() && player.compensatedEntities.self.getRiding().isBoat) {
                if (!blockAbove.getType().isAir()) {
                    if (block.isDrag()) {
                        clientVelocity.setY(Math.max(-0.3D, clientVelocity.getY() - 0.03D));
                    } else {
                        clientVelocity.setY(Math.min(0.7D, clientVelocity.getY() + 0.06D));
                    }
                }
            } else {
                if (blockAbove.getType().isAir()) {
                    if (block.isDrag()) {
                        clientVelocity.setY(Math.max(-0.9D, clientVelocity.getY() - 0.03D));
                    } else {
                        clientVelocity.setY(Math.min(1.8D, clientVelocity.getY() + 0.1D));
                    }
                } else {
                    if (block.isDrag()) {
                        clientVelocity.setY(Math.max(-0.3D, clientVelocity.getY() - 0.03D));
                    } else {
                        clientVelocity.setY(Math.min(0.7D, clientVelocity.getY() + 0.06D));
                    }
                }
            }

            // Reset fall distance inside bubble column
            if (!onlyApplyVelocity) player.fallDistance = 0;
        }

        if (blockType == StateTypes.HONEY_BLOCK && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_15)) {
            if (isSlidingDown(clientVelocity, player, blockX, blockY, blockZ)) {
                if (getOldDeltaY(player, clientVelocity.getY()) < -0.13D) {
                    double d0 = -0.05 / getOldDeltaY(player, clientVelocity.getY());
                    clientVelocity.setX(clientVelocity.getX() * d0);
                    clientVelocity.setY(getNewDeltaY(player, -0.05D));
                    clientVelocity.setZ(clientVelocity.getZ() * d0);
                } else {
                    clientVelocity.setY(getNewDeltaY(player, -0.05D));
                }
            }

            // If honey sliding, fall distance is 0
            if (!onlyApplyVelocity) player.fallDistance = 0;
        }
    }

    // Implementation of Collisions#handleInsideBlocks for >= 1.21.2
    public static void applyEffectsFromBlocks(GrimPlayer player) {
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_21_2)) {
            return;
        }

        // Reset stuck speed so it can update
        if (player.stuckSpeedMultiplier.getX() < 0.99) {
            player.uncertaintyHandler.lastStuckSpeedMultiplier.reset();
        }

        player.resetStuckSpeedMultiplier();
        player.finalMovementsThisTick.clear();

        Vector3d from = new Vector3d(player.lastX, player.lastY, player.lastZ);
        Vector3d to = new Vector3d(player.x, player.y, player.z);

        ClientVersion clientVersion = player.getClientVersion();
        if (clientVersion.isOlderThan(ClientVersion.V_1_21_5)) {
            player.finalMovementsThisTick.add(new GrimPlayer.Movement(from, to));
        } else if (clientVersion.isNewerThanOrEquals(ClientVersion.V_1_21_5)) {
            player.finalMovementsThisTick.addAll(player.movementThisTick);
            player.movementThisTick.clear();

            if (player.finalMovementsThisTick.isEmpty()) {
                player.finalMovementsThisTick.add(new GrimPlayer.Movement(from, to));
            } else if (player.finalMovementsThisTick.get(player.finalMovementsThisTick.size() - 1).to().distanceSquared(to) > 9.9999994E-11F) {
                player.finalMovementsThisTick.add(new GrimPlayer.Movement(player.finalMovementsThisTick.get(player.finalMovementsThisTick.size() - 1).to(), to));
            }
        }

        player.touchedWaterWhileMoving = false;
        Collisions.resolveBlockEffects(player, player.finalMovementsThisTick);

        // 26.4 scales the fall distance by the fluids it is in, and clears it if it moved through water
        if (clientVersion.isNewerThanOrEquals(ClientVersion.V_26_4)) {
            player.fallDistance *= player.touchedWaterWhileMoving ? 0.0F : player.fluidInteraction.getFallDistanceMultiplier();
        }

        if (player.stuckSpeedMultiplier.getX() < 0.9) {
            // Reset fall distance if stuck in block
            player.fallDistance = 0;
        }

        // Flying players are not affected by cobwebs/sweet berry bushes
        if (player.isFlying) {
            player.stuckSpeedMultiplier = StuckSpeed.NONE;
        }
    }

    public static void resolveBlockEffects(GrimPlayer player, Vector3d from, Vector3d to) {
        Collisions.resolveBlockEffects(player, List.of(new GrimPlayer.Movement(from, to)));
    }

    public static void resolveBlockEffects(GrimPlayer player, List<GrimPlayer.Movement> movements) {
        resolveBlockEffects(player, player.clientVelocity, false, movements);
    }

    public static void resolveBlockEffects(GrimPlayer player, Vector3dm clientVelocity, boolean onlyApplyVelocity, List<GrimPlayer.Movement> movements) {
        ClientVersion version = player.getClientVersion();
        BlockEffectsResolver resolver;

        if (version == ClientVersion.V_1_21_2) {
            resolver = BlockEffectsResolverV1_21_2.INSTANCE; // 1.21.2-1.21.3
        } else if (version == ClientVersion.V_1_21_4) {
            resolver = BlockEffectsResolverV1_21_4.INSTANCE; // 1.21.4
        } else if (version == ClientVersion.V_1_21_5) {
            resolver = BlockEffectsResolverV1_21_5.INSTANCE; // 1.21.5
        } else if (version.isNewerThanOrEquals(ClientVersion.V_1_21_6) && version.isOlderThanOrEquals(ClientVersion.V_1_21_7)) {
            resolver = BlockEffectsResolverV1_21_6.INSTANCE; // 1.21.6-1.21.8
        } else {
            resolver = BlockEffectsResolverV1_21_10.INSTANCE; // 1.21.10
        }

        resolver.applyEffectsFromBlocks(player, clientVelocity, onlyApplyVelocity, movements);
    }

    private static double getOldDeltaY(GrimPlayer player, double value) {
        return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2) ? value / 0.98F + 0.08 : value;
    }

    private static double getNewDeltaY(GrimPlayer player, double value) {
        return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2) ? (value - 0.08) * 0.98F : value;
    }

    private static boolean isSlidingDown(Vector3dm vector, GrimPlayer player, int locationX, int locationY,
                                         int locationZ) {
        if (player.onGround) {
            return false;
        } else if (player.y > (double) locationY + 0.9375D - COLLISION_EPSILON) {
            return false;
        } else if (getOldDeltaY(player, vector.getY()) >= -0.08D) {
            return false;
        } else {
            // Vanilla reads x/y/z from the same (post-move) position, so this has to match the y check above
            double d0 = Math.abs(locationX + 0.5D - player.x);
            double d1 = Math.abs(locationZ + 0.5D - player.z);
            // Calculate player width using bounding box, which will change while swimming or gliding
            double d2 = 0.4375D + ((player.pose.width) / 2.0F);
            return d0 + COLLISION_EPSILON > d2 || d1 + COLLISION_EPSILON > d2;
        }
    }

    public static boolean suffocatesAt(GrimPlayer player, SimpleCollisionBox playerBB) {
        // Blocks are stored in YZX order
        for (int y = (int) Math.floor(playerBB.minY); y < Math.ceil(playerBB.maxY); y++) {
            for (int z = (int) Math.floor(playerBB.minZ); z < Math.ceil(playerBB.maxZ); z++) {
                for (int x = (int) Math.floor(playerBB.minX); x < Math.ceil(playerBB.maxX); x++) {
                    WrappedBlockState data = player.compensatedWorld.getBlock(x, y, z);
                    if (doesBlockSuffocate(player, data, x, y, z)) {
                        // Mojang re-added soul sand pushing by checking if the player is actually in the block
                        // (This is why from 1.14-1.15 soul sand didn't push)
                        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_16)) {
                            if (!CollisionData.intersects(player, data, x, y, z, playerBB)) continue;
                        }

                        return true;
                    }
                }
            }
        }

        return false;
    }

    public static boolean doesBlockSuffocate(GrimPlayer player, int x, int y, int z) {
        return doesBlockSuffocate(player, player.compensatedWorld.getBlock(x, y, z), x, y, z);
    }

    private static boolean doesBlockSuffocate(GrimPlayer player, WrappedBlockState data, int x, int y, int z) {
        StateType mat = data.getType();

        // Optimization - all blocks that can suffocate must have a hitbox
        if (!mat.isSolid()) return false;

        // 1.13- players can not be pushed by blocks that can emit power, for some reason, while 1.14+ players can
        if (mat == StateTypes.OBSERVER || mat == StateTypes.REDSTONE_BLOCK)
            return player.getClientVersion().isNewerThan(ClientVersion.V_1_13_2);
        // Tnt only pushes on 1.14+ clients
        if (mat == StateTypes.TNT)
            return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14);
        // Farmland only pushes on 1.16+ clients
        if (mat == StateTypes.FARMLAND)
            return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_16);
        // 1.14-1.15 doesn't push with soul sand, the rest of the versions do
        if (mat == StateTypes.SOUL_SAND)
            return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_16) || player.getClientVersion().isOlderThan(ClientVersion.V_1_14);
        // 1.13 and below exempt piston bases, while 1.14+ look to see if they are a full block or not
        if ((mat == StateTypes.PISTON || mat == StateTypes.STICKY_PISTON) && player.getClientVersion().isOlderThan(ClientVersion.V_1_14))
            return false;
        // 1.13 and below exempt ICE and FROSTED_ICE, 1.14 have them push
        if (mat == StateTypes.ICE || mat == StateTypes.FROSTED_ICE)
            return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14);
        // I believe leaves and glass are consistently exempted across all versions
        if (BlockTags.LEAVES.contains(mat) || BlockTags.GLASS_BLOCKS.contains(mat)) return false;
        // 1.16 players are pushed by dirt paths, 1.8 players don't have this block, so it gets converted to a full block
        if (mat == StateTypes.DIRT_PATH)
            return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_16) || player.getClientVersion().isOlderThan(ClientVersion.V_1_9);
        // Only 1.14+ players are pushed by beacons
        if (mat == StateTypes.BEACON)
            return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14);

        // Thank god I already have the solid blocking blacklist written, but all these are exempt
        if (Materials.isSolidBlockingBlacklist(mat, player.getClientVersion())) return false;

        return CollisionData.isFullBlock(player, data, x, y, z);
    }

    // Thanks Tuinity
    public static boolean hasMaterial(GrimPlayer player, SimpleCollisionBox checkBox, @NotNull BlockAndPositionPredicate searchingFor) {
        int minBlockX = (int) Math.floor(checkBox.minX);
        int maxBlockX = (int) Math.floor(checkBox.maxX);
        int minBlockY = (int) Math.floor(checkBox.minY);
        int maxBlockY = (int) Math.floor(checkBox.maxY);
        int minBlockZ = (int) Math.floor(checkBox.minZ);
        int maxBlockZ = (int) Math.floor(checkBox.maxZ);

        final int minSection = player.compensatedWorld.getMinHeight() >> 4;
        final int minBlock = minSection << 4;
        final int maxBlock = player.compensatedWorld.getMaxHeight() - 1;

        int minChunkX = minBlockX >> 4;
        int maxChunkX = maxBlockX >> 4;

        int minChunkZ = minBlockZ >> 4;
        int maxChunkZ = maxBlockZ >> 4;

        int minYIterate = Math.max(minBlock, minBlockY);
        int maxYIterate = Math.min(maxBlock, maxBlockY);

        for (int currChunkZ = minChunkZ; currChunkZ <= maxChunkZ; ++currChunkZ) {
            int minZ = currChunkZ == minChunkZ ? minBlockZ & 15 : 0; // coordinate in chunk
            int maxZ = currChunkZ == maxChunkZ ? maxBlockZ & 15 : 15; // coordinate in chunk

            for (int currChunkX = minChunkX; currChunkX <= maxChunkX; ++currChunkX) {
                int minX = currChunkX == minChunkX ? minBlockX & 15 : 0; // coordinate in chunk
                int maxX = currChunkX == maxChunkX ? maxBlockX & 15 : 15; // coordinate in chunk

                int chunkXGlobalPos = currChunkX << 4;
                int chunkZGlobalPos = currChunkZ << 4;

                Column chunk = player.compensatedWorld.getChunk(currChunkX, currChunkZ);

                if (chunk == null) continue;
                BaseChunk[] sections = chunk.chunks();

                for (int y = minYIterate; y <= maxYIterate; ++y) {
                    BaseChunk section = sections[(y >> 4) - minSection];

                    if (section == null || (IS_FOURTEEN && section.isEmpty())) { // Check for empty on 1.13+ servers
                        // empty
                        // skip to next section
                        y = (y & ~(15)) + 15; // increment by 15: iterator loop increments by the extra one
                        continue;
                    }

                    for (int currZ = minZ; currZ <= maxZ; ++currZ) {
                        for (int currX = minX; currX <= maxX; ++currX) {
                            int x = currX | chunkXGlobalPos;
                            int z = currZ | chunkZGlobalPos;

                            WrappedBlockState data = section.get(CompensatedWorld.blockVersion, x & 0xF, y & 0xF, z & 0xF, false);

                            if (searchingFor.test(data, x, y, z))
                                return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    // Thanks Tuinity
    public static void forEachCollisionBox(@NotNull GrimPlayer player, @NotNull SimpleCollisionBox checkBox, @NotNull BlockAndPositionConsumer searchingFor) {
        scanBlocks(player, checkBox, null, searchingFor);
    }

    public static boolean onClimbable(GrimPlayer player, double x, double y, double z) {
        WrappedBlockState blockState = player.compensatedWorld.getBlock(x, y, z);
        StateType blockMaterial = blockState.getType();

        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_11) &&
                player.isGliding && BlockTags.CAN_GLIDE_THROUGH.contains(blockMaterial)) {
            return false;
        }

        // ViaVersion replacement block -> glow berry vines (cave vines) -> fern
        if (blockMaterial == StateTypes.CAVE_VINES || blockMaterial == StateTypes.CAVE_VINES_PLANT) {
            return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_17);
        }

        if (player.tagManager.block(SyncedTags.CLIMBABLE).contains(blockMaterial)) {
            return true;
        }

        // ViaVersion replacement block -> sweet berry bush to vines
        if (blockMaterial == StateTypes.SWEET_BERRY_BUSH && player.getClientVersion().isOlderThan(ClientVersion.V_1_14)) {
            return true;
        }

        return trapdoorUsableAsLadder(player, x, y, z, blockState);
    }

    public static boolean trapdoorUsableAsLadder(GrimPlayer player, double x, double y, double z, WrappedBlockState blockData) {
        if (!BlockTags.TRAPDOORS.contains(blockData.getType())) return false;
        // Feature implemented in 1.9
        if (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_8)) return false;

        if (blockData.isOpen()) {
            WrappedBlockState blockBelow = player.compensatedWorld.getBlock(x, y - 1, z);

            if (blockBelow.getType() == StateTypes.LADDER) {
                return blockData.getFacing() == blockBelow.getFacing();
            }
        }

        return false;
    }

    public enum Axis {
        X {
            @Override
            public double get(Vector3d vector) {
                return vector.getX();
            }

            @Override
            public int get(Vector3i vector) {
                return vector.getX();
            }

            @Override
            public double choose(double x, double y, double z) {
                return x;
            }

            @Override
            public int choose(int x, int y, int z) {
                return x;
            }

            @Override
            public Direction getPositive() {
                return Direction.EAST;
            }

            @Override
            public Direction getNegative() {
                return Direction.WEST;
            }
        },
        Y {
            @Override
            public double get(Vector3d vector) {
                return vector.getY();
            }

            @Override
            public int get(Vector3i vector) {
                return vector.getY();
            }

            @Override
            public double choose(double x, double y, double z) {
                return y;
            }

            @Override
            public int choose(int x, int y, int z) {
                return y;
            }

            @Override
            public Direction getPositive() {
                return Direction.UP;
            }

            @Override
            public Direction getNegative() {
                return Direction.DOWN;
            }
        },
        Z {
            @Override
            public double get(Vector3d vector) {
                return vector.getZ();
            }

            @Override
            public int get(Vector3i vector) {
                return vector.getZ();
            }

            @Override
            public double choose(double x, double y, double z) {
                return z;
            }

            @Override
            public int choose(int x, int y, int z) {
                return z;
            }

            @Override
            public Direction getPositive() {
                return Direction.SOUTH;
            }

            @Override
            public Direction getNegative() {
                return Direction.NORTH;
            }
        };

        public abstract double get(Vector3d vector);

        public abstract int get(Vector3i vector);

        public abstract double choose(double x, double y, double z);

        public abstract int choose(int x, int y, int z);

        public abstract Direction getPositive();

        public abstract Direction getNegative();

    }
}
