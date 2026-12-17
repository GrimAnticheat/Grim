package ac.grim.grimac.utils.nmsutil;

import ac.grim.grimac.checks.impl.combat.Reach;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.CollisionData;
import ac.grim.grimac.utils.collisions.HitboxData;
import ac.grim.grimac.utils.collisions.datatypes.CollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.NoCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.BlockHitData;
import ac.grim.grimac.utils.data.EntityHitData;
import ac.grim.grimac.utils.data.HitData;
import ac.grim.grimac.utils.data.Pair;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.functions.ObjectAndPositionFunction;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3i;
import lombok.experimental.UtilityClass;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

@UtilityClass
public class WorldRayTrace {
    public static BlockHitData getNearestBlockHitResult(GrimPlayer player, StateType heldItem, boolean sourcesHaveHitbox, boolean fluidPlacement, boolean itemUsePlacement) {
        Vector3d startingPos = new Vector3d(player.x, player.y + player.getEyeHeight(), player.z);
        boolean legacyItemRay = itemUsePlacement && player.getClientVersion().isOlderThan(ClientVersion.V_1_20_5);
        Vector3dm direction = legacyItemRay
                ? ReachUtils.getLegacyLook(player, player.yaw, player.pitch)
                : ReachUtils.getLook(player, player.yaw, player.pitch);
        Ray trace = new Ray(startingPos.getX(), startingPos.getY(), startingPos.getZ(), direction.getX(), direction.getY(), direction.getZ());
        final double distance = legacyItemRay ? 5.0 : player.compensatedEntities.self.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE);
        Vector3d endPos = trace.getPointAtDistance(distance);

        return traverseBlocks(player, startingPos, endPos, (block, x, y, z) -> {
            if (fluidPlacement && player.getClientVersion().isOlderThan(ClientVersion.V_1_13) && CollisionData.getData(block.getType())
                    .getMovementCollisionBox(player, player.getClientVersion(), block, x, y, z).isNull()) {
                return null;
            }

            CollisionBox data = HitboxData.getBlockHitbox(player, heldItem, player.getClientVersion(), block, false, x, y, z);
            List<SimpleCollisionBox> boxes = new ArrayList<>();
            data.downCast(boxes);

            double bestHitResult = Double.MAX_VALUE;
            Vector3dm bestHitLoc = null;
            BlockFace bestFace = null;

            for (SimpleCollisionBox box : boxes) {
                Pair<Vector3d, BlockFace> intercept = ReachUtils.calculateIntercept(box, trace, distance);
                if (intercept.first() == null) continue; // No intercept

                double d = intercept.first().distanceSquared(startingPos);
                if (d < bestHitResult) {
                    bestHitResult = d;
                    bestHitLoc = Vector3dm.from(intercept.first());
                    bestFace = intercept.second();
                }
            }

            if (bestHitLoc != null) {
                return new BlockHitData(new Vector3i(x, y, z), bestHitLoc, bestFace, block);
            }

            if (sourcesHaveHitbox &&
                    (player.compensatedWorld.isWaterSourceBlock(x, y, z)
                            || player.compensatedWorld.getLavaFluidLevelAt(x, y, z) == (8 / 9f))) {
                double waterHeight = player.getClientVersion().isOlderThan(ClientVersion.V_1_13) ? 1
                        : player.compensatedWorld.getFluidLevelAt(x, y, z);
                SimpleCollisionBox box = new SimpleCollisionBox(x, y, z, x + 1, y + waterHeight, z + 1);

                Pair<Vector3d, BlockFace> intercept = ReachUtils.calculateIntercept(box, trace, distance);

                if (intercept.first() != null) {
                    return new BlockHitData(new Vector3i(x, y, z), Vector3dm.from(intercept.first()), intercept.second(), block);
                }
            }

            return null;
        });
    }

    // Copied from MCP...
    // Returns null if there isn't anything.
    //
    // I do have to admit that I'm starting to like bifunctions/new java 8 things more than I originally did.
    // although I still don't understand Mojang's obsession with streams in some of the hottest methods... that kills performance
    public static BlockHitData traverseBlocks(GrimPlayer player, Vector3d start, Vector3d end, ObjectAndPositionFunction<WrappedBlockState, BlockHitData> predicate) {
        // I guess go back by the collision epsilon?
        double endX = GrimMath.lerp(-1.0E-7D, end.x, start.x);
        double endY = GrimMath.lerp(-1.0E-7D, end.y, start.y);
        double endZ = GrimMath.lerp(-1.0E-7D, end.z, start.z);
        double startX = GrimMath.lerp(-1.0E-7D, start.x, end.x);
        double startY = GrimMath.lerp(-1.0E-7D, start.y, end.y);
        double startZ = GrimMath.lerp(-1.0E-7D, start.z, end.z);
        int floorStartX = GrimMath.floor(startX);
        int floorStartY = GrimMath.floor(startY);
        int floorStartZ = GrimMath.floor(startZ);

        if (start.equals(end)) return null;

        WrappedBlockState state = player.compensatedWorld.getBlock(floorStartX, floorStartY, floorStartZ);
        BlockHitData apply = predicate.apply(state, floorStartX, floorStartY, floorStartZ);

        if (apply != null) {
            return apply;
        }

        double xDiff = endX - startX;
        double yDiff = endY - startY;
        double zDiff = endZ - startZ;
        double xSign = Math.signum(xDiff);
        double ySign = Math.signum(yDiff);
        double zSign = Math.signum(zDiff);

        double posXInverse = xSign == 0 ? Double.MAX_VALUE : xSign / xDiff;
        double posYInverse = ySign == 0 ? Double.MAX_VALUE : ySign / yDiff;
        double posZInverse = zSign == 0 ? Double.MAX_VALUE : zSign / zDiff;

        double d12 = posXInverse * (xSign > 0 ? 1.0D - GrimMath.frac(startX) : GrimMath.frac(startX));
        double d13 = posYInverse * (ySign > 0 ? 1.0D - GrimMath.frac(startY) : GrimMath.frac(startY));
        double d14 = posZInverse * (zSign > 0 ? 1.0D - GrimMath.frac(startZ) : GrimMath.frac(startZ));

        // Can't figure out what this code does currently
        while (d12 <= 1.0D || d13 <= 1.0D || d14 <= 1.0D) {
            if (d12 < d13) {
                if (d12 < d14) {
                    floorStartX += xSign;
                    d12 += posXInverse;
                } else {
                    floorStartZ += zSign;
                    d14 += posZInverse;
                }
            } else if (d13 < d14) {
                floorStartY += ySign;
                d13 += posYInverse;
            } else {
                floorStartZ += zSign;
                d14 += posZInverse;
            }

            state = player.compensatedWorld.getBlock(floorStartX, floorStartY, floorStartZ);
            apply = predicate.apply(state, floorStartX, floorStartY, floorStartZ);

            if (apply != null) {
                return apply;
            }
        }

        return null;
    }

    @Nullable
    public static HitData getNearestHitResult(GrimPlayer player, PacketEntity targetEntity, Vector3dm eyePos, Vector3dm lookVec) {
        double maxAttackDistance = player.compensatedEntities.self.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE);
        double maxBlockDistance = player.compensatedEntities.self.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE);

        Vector3d startingPos = new Vector3d(eyePos.getX(), eyePos.getY(), eyePos.getZ());
        Vector3dm startingVec = new Vector3dm(startingPos.getX(), startingPos.getY(), startingPos.getZ());
        Ray trace = new Ray(eyePos, lookVec);
        Vector3d endVec = trace.getPointAtDistance(maxBlockDistance);
        Vector3d endPos = new Vector3d(endVec.getX(), endVec.getY(), endVec.getZ());

        // Get block hit
        BlockHitData blockHitData = getTraverseResult(player, startingPos, startingVec, trace, endPos, false, true, maxBlockDistance, true);
        Vector3dm closestHitVec = null;
        PacketEntity closestEntity = null;
        double closestDistanceSquared = blockHitData != null ? blockHitData.getBlockHitLocation().distanceSquared(startingVec) : maxAttackDistance * maxAttackDistance;

        for (PacketEntity entity : player.compensatedEntities.entityMap.values().stream().filter(PacketEntity::canHit).toList()) {
            SimpleCollisionBox box;
            // 1.7 and 1.8 players get a bit of extra hitbox (this is why you should use 1.8 on cross version servers)
            // Yes, this is vanilla and not uncertainty.  All reach checks have this or they are wrong.

            if (entity.equals(targetEntity)) {
                box = entity.getPossibleCollisionBoxes();
                box.expand(player.checkManager.get(Reach.class).threshold);
                // This is better than adding to the reach, as 0.03 can cause a player to miss their target
                // Adds some more than 0.03 uncertainty in some cases, but a good trade off for simplicity
                //
                // Just give the uncertainty on 1.9+ clients as we have no way of knowing whether they had 0.03 movement
                if (!player.packetStateData.didLastLastMovementIncludePosition || player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9))
                    box.expand(player.getMovementThreshold());
                if (ReachUtils.isVecInside(box, startingPos)) {
                    return new EntityHitData(entity, eyePos);
                }
            } else {
                CollisionBox b = entity.getMinimumPossibleCollisionBoxes();
                if (b instanceof NoCollisionBox) {
                    continue;
                }
                box = (SimpleCollisionBox) b;
                box.expand(-player.checkManager.get(Reach.class).threshold);
                // todo, shrink by reachThreshold as well for non-target entities?
                if (!player.packetStateData.didLastLastMovementIncludePosition || player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9))
                    box.expand(-player.getMovementThreshold());
            }
            if (player.getClientVersion().isOlderThan(ClientVersion.V_1_9)) {
                box.expand(0.1f);
            }

            Pair<Vector3d, BlockFace> intercept = ReachUtils.calculateIntercept(box, trace, Math.sqrt(closestDistanceSquared));

            if (intercept.first() != null) {
                Vector3dm hitLoc = Vector3dm.from(intercept.first());
                double distSquared = hitLoc.distanceSquared(startingVec);
                if (distSquared < closestDistanceSquared) {
                    closestDistanceSquared = distSquared;
                    closestHitVec = hitLoc;
                    closestEntity = entity;
                }
            }
        }

        return closestEntity == null ? blockHitData : new EntityHitData(closestEntity, closestHitVec);
    }

    // Checks if it was possible to hit a target entity
    // TODO refactor to return list of rays and why each of them didn't hit instead of closest obstruction
    // The returned pair may contain a null hit when none of the supplied rays hit anything at all.
    public static @NotNull Pair<@NotNull Double, @Nullable HitData> didRayTraceHit(GrimPlayer player, PacketEntity targetEntity,
                                                                                    List<Pair<Vector3dm, Double>> possibleLookVecsAndEyeHeights,
                                                                                    double x, double y, double z) {
        HitData firstObstruction = null;
        double firstObstructionDistanceSq = 0;

        // Check every possible look direction and every possible eye height
        for (Pair<Vector3dm, Double> vectorDoublePair : possibleLookVecsAndEyeHeights) {
            Vector3dm lookVec = vectorDoublePair.first();
            double eye = vectorDoublePair.second();

            Vector3dm eyes = new Vector3dm(x, y + eye, z);
            // this function is completely 0.03 aware
            final HitData hitResult = getNearestHitResult(player, targetEntity, eyes, lookVec);

            // If we hit the target entity, it's a valid hit
            if (hitResult instanceof EntityHitData && ((EntityHitData) hitResult).getEntity().equals(targetEntity)) {
                double distanceSquared = eyes.distanceSquared(hitResult.getBlockHitLocation());
                return new Pair<>(distanceSquared, hitResult); // Legitimate hit
            } else if (hitResult != null && firstObstruction == null) {
                // Store the first obstruction only
                firstObstruction = hitResult;
                firstObstructionDistanceSq = eyes.distanceSquared(hitResult.getBlockHitLocation());
            }
        }

        // Return the first obstruction if no valid hit found
        // Since we sort eye heights by likeniness, we should in effect return the most likely (first) obstruction
        return new Pair<>(firstObstructionDistanceSq, firstObstruction);
    }

    // TODO replace shrinkBlocks boolean with a data structure/better way to represent
    // 1. We have a target block. Shrink everything by movementThreshold except expand target block (we are checking to see if it matches the target block)
    // 2. We do not have a target block. Shrink everything by movementThreshold()
    // 3. Do not expand or shrink everything, we do not expect 0.03/0.002 or we legacy example where we want to keep old behaviour
    private static BlockHitData getTraverseResult(GrimPlayer player, Vector3d startingPos, Vector3dm startingVec, Ray trace, Vector3d endPos, boolean sourcesHaveHitbox, boolean checkInside, double knownDistance, boolean shrinkBlocks) {
        return traverseBlocks(player, startingPos, endPos, (block, x, y, z) -> {
            // Vanilla clips entity attacks against Block.COLLIDER (collision shapes). HitboxData
            // holds the outline/selection shape, which includes plants (short grass, tall grass,
            // flowers, ...) that have no collision at all. Using the selection shape made
            // WallHit/EntityPierce treat plants as obstructions and false flag hits through them.
            CollisionBox data = CollisionData.getData(block.getType()).getMovementCollisionBox(player, player.getClientVersion(), block, x, y, z);
            SimpleCollisionBox[] boxes = new SimpleCollisionBox[ComplexCollisionBox.DEFAULT_MAX_COLLISION_BOX_SIZE];
            int size = data.downCast(boxes);

            double bestHitResult = Double.MAX_VALUE;
            Vector3dm bestHitLoc = null;
            BlockFace bestFace = null;

            for (int i = 0; i < size; i++) {
                if (shrinkBlocks) boxes[i].expand(-player.getMovementThreshold());
                Pair<Vector3d, BlockFace> intercept = ReachUtils.calculateIntercept(boxes[i], trace, knownDistance);
                if (intercept.first() == null) continue; // No intercept

                Vector3dm hitLoc = Vector3dm.from(intercept.first());

                // If inside a block, return empty result for reach check (don't bother checking this?)
                if (checkInside && ReachUtils.isVecInside(boxes[i], trace.originX(), trace.originY(), trace.originZ())) {
                    return null;
                }

                if (hitLoc.distanceSquared(startingVec) < bestHitResult) {
                    bestHitResult = hitLoc.distanceSquared(startingVec);
                    bestHitLoc = hitLoc;
                    bestFace = intercept.second();
                }
            }

            if (bestHitLoc != null) {
                return new BlockHitData(new Vector3i(x, y, z), bestHitLoc, bestFace, block);
            }

            if (sourcesHaveHitbox &&
                    (player.compensatedWorld.isWaterSourceBlock(x, y, z)
                            || player.compensatedWorld.getLavaFluidLevelAt(x, y, z) == (8 / 9f))) {
                double waterHeight = player.compensatedWorld.getFluidLevelAt(x, y, z);
                SimpleCollisionBox box = new SimpleCollisionBox(x, y, z, x + 1, y + waterHeight, z + 1);

                Pair<Vector3d, BlockFace> intercept = ReachUtils.calculateIntercept(box, trace, knownDistance);

                if (intercept.first() != null) {
                    return new BlockHitData(new Vector3i(x, y, z), Vector3dm.from(intercept.first()), intercept.second(), block);
                }
            }

            return null;
        });
    }
}