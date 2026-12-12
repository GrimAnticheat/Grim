package ac.grim.grimac.utils.nmsutil;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.BlockGeometry;
import ac.grim.grimac.utils.collisions.CollisionData;
import ac.grim.grimac.utils.collisions.HitboxData;
import ac.grim.grimac.utils.collisions.VanillaShape;
import ac.grim.grimac.utils.collisions.datatypes.CollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.NoCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.HitData;
import ac.grim.grimac.utils.data.Pair;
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
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

@UtilityClass
public class WorldRayTrace {
    public static HitData getNearestBlockHitResult(GrimPlayer player, StateType heldItem, boolean sourcesHaveHitbox, boolean fluidPlacement, boolean itemUsePlacement) {
        Vector3d startingPos = new Vector3d(player.x, player.y + player.getEyeHeight(), player.z);
        boolean legacyItemRay = itemUsePlacement && player.getClientVersion().isOlderThan(ClientVersion.V_1_20_5);
        Vector3dm direction = legacyItemRay
                ? ReachUtils.getLegacyLook(player, player.yaw, player.pitch)
                : ReachUtils.getLook(player, player.yaw, player.pitch);
        Ray trace = new Ray(startingPos.getX(), startingPos.getY(), startingPos.getZ(), direction.getX(), direction.getY(), direction.getZ());
        final double distance = legacyItemRay ? 5.0 : player.compensatedEntities.self.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE);
        Vector3d endPos = trace.getPointAtDistance(distance);
        ClientVersion version = player.getClientVersion();
        BlockGeometry geometry = version.isOlderThan(ClientVersion.V_1_13) ? null : BlockGeometry.forClient(version);

        return traverseBlocks(player, startingPos, endPos, (block, x, y, z) -> {
            if (block.getGlobalId() == 0) return null;
            if (fluidPlacement && version.isOlderThan(ClientVersion.V_1_13) && CollisionData.isEmpty(player, block, x, y, z)) {
                return null;
            }

            BlockGeometry.Entry entry = geometry == null ? null : geometry.entry(block.getGlobalId());
            VanillaShape outline = entry == null ? null : entry.outline();
            Pair<Vector3d, BlockFace> outlineHit;
            if (outline != null) {
                outlineHit = outline.clip(version, startingPos, endPos, x, y, z);
            } else {
                CollisionBox data = HitboxData.getBlockHitbox(player, heldItem, version, block, false, x, y, z);
                outlineHit = closestHit(data, startingPos, endPos);
            }
            if (outlineHit != null) {
                BlockFace face = outlineHit.second();
                VanillaShape interaction = entry == null ? null : entry.interaction();
                if (interaction != null) {
                    // Vanilla keeps the outline hit position when a closer interaction shape changes the face.
                    Pair<Vector3d, BlockFace> override = interaction.clip(version, startingPos, endPos, x, y, z);
                    if (override != null && override.first().distanceSquared(startingPos) < outlineHit.first().distanceSquared(startingPos)) {
                        face = override.second();
                    }
                }
                return new HitData(new Vector3i(x, y, z), Vector3dm.from(outlineHit.first()), face, block);
            }

            if (sourcesHaveHitbox &&
                    (player.compensatedWorld.isWaterSourceBlock(x, y, z)
                            || player.compensatedWorld.getLavaFluidLevelAt(x, y, z) == (8 / 9f))) {
                double waterHeight = player.getClientVersion().isOlderThan(ClientVersion.V_1_13) ? 1
                        : player.compensatedWorld.getFluidLevelAt(x, y, z);
                SimpleCollisionBox box = new SimpleCollisionBox(x, y, z, x + 1, y + waterHeight, z + 1);

                Pair<Vector3d, BlockFace> intercept = ReachUtils.calculateIntercept(box, trace, distance);

                if (intercept.first() != null) {
                    return new HitData(new Vector3i(x, y, z), Vector3dm.from(intercept.first()), intercept.second(), block);
                }
            }

            return null;
        });
    }

    private static @Nullable Pair<Vector3d, BlockFace> closestHit(CollisionBox data, Vector3d start, Vector3d end) {
        if (data == NoCollisionBox.INSTANCE) return null;
        if (data instanceof SimpleCollisionBox box) {
            Pair<Vector3d, BlockFace> hit = ReachUtils.calculateIntercept(box, start, end);
            return hit.first() == null ? null : hit;
        }

        List<SimpleCollisionBox> boxes = new ArrayList<>();
        data.downCast(boxes);
        double maxDistanceSquared = Double.MAX_VALUE;
        Pair<Vector3d, BlockFace> best = null;
        for (SimpleCollisionBox box : boxes) {
            Pair<Vector3d, BlockFace> hit = ReachUtils.calculateIntercept(box, start, end);
            if (hit.first() == null) continue;
            double distanceSquared = hit.first().distanceSquared(start);
            if (distanceSquared < maxDistanceSquared) {
                best = hit;
                maxDistanceSquared = distanceSquared;
            }
        }
        return best;
    }

    // Copied from MCP...
    // Returns null if there isn't anything.
    //
    // I do have to admit that I'm starting to like bifunctions/new java 8 things more than I originally did.
    // although I still don't understand Mojang's obsession with streams in some of the hottest methods... that kills performance
    public static HitData traverseBlocks(GrimPlayer player, Vector3d start, Vector3d end, ObjectAndPositionFunction<WrappedBlockState, HitData> predicate) {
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
        HitData apply = predicate.apply(state, floorStartX, floorStartY, floorStartZ);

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
}
