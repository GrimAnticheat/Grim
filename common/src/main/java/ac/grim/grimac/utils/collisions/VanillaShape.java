package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.utils.collisions.datatypes.CollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.NoCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.Pair;
import ac.grim.grimac.utils.math.GrimMath;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.util.Vector3d;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Block-local boxes are shared between states. Only translated copies leave this class. */
public final class VanillaShape {
    private final SimpleCollisionBox[] boxes;
    private final double height;
    private final int faceMask;

    VanillaShape(SimpleCollisionBox[] boxes, int faceMask) {
        this.boxes = boxes;
        this.faceMask = faceMask;
        double maxY = 0;
        for (SimpleCollisionBox box : boxes) maxY = Math.max(maxY, box.maxY);
        this.height = maxY;
    }

    public double height() {
        return height;
    }

    public boolean hasFullBottom() {
        return (faceMask & 1) != 0; // BGEO stores DOWN in bit zero.
    }

    public boolean isFullBlock() {
        return boxes.length == 1 && boxes[0].isFullBlock();
    }

    public boolean isEmpty() {
        return boxes.length == 0;
    }

    boolean covers(BlockFace face) {
        return (faceMask & (1 << face.ordinal())) != 0;
    }

    CollisionBox offsetAt(int flags, int x, int y, int z) {
        int profile = (flags >>> 22) & 3;
        double limit = profile == 2 ? .125 : .25;
        long seed = GrimMath.hashCode(x, 0, z);
        double dx = GrimMath.clamp(((seed & 15) / 15.0F - .5) * .5, -limit, limit);
        double dz = GrimMath.clamp(((seed >> 8 & 15) / 15.0F - .5) * .5, -limit, limit);
        double dy = 0;
        if (profile == 3) {
            double scale = switch (flags >>> 24 & 3) {
                case 1 -> .1F;
                case 2 -> .2D;
                default -> .2F;
            };
            dy = ((seed >> 4 & 15) / 15.0F - 1.0) * scale;
        }
        // Vanilla offsets the local shape before moving it into world space.
        return at(dx, dy, dz).offset(x, y, z);
    }

    CollisionBox at(double x, double y, double z) {
        if (boxes.length == 0) return NoCollisionBox.INSTANCE;
        if (boxes.length == 1) return boxes[0].copy().offset(x, y, z);
        ComplexCollisionBox result = new ComplexCollisionBox(boxes.length);
        for (SimpleCollisionBox box : boxes) result.add(box.copy().offset(x, y, z));
        return result;
    }

    /** Clip a modern client ray against the shared, block-local boxes. */
    public @Nullable Pair<Vector3d, BlockFace> clip(ClientVersion version, Vector3d start, Vector3d end, int x, int y, int z) {
        double dx = end.x - start.x, dy = end.y - start.y, dz = end.z - start.z;
        if (boxes.length == 0 || dx * dx + dy * dy + dz * dz < SimpleCollisionBox.COLLISION_EPSILON) return null;

        // VoxelShape.clip samples just ahead of the eye. Cell minima are inclusive, maxima exclusive.
        double probeX = start.x + .001 * dx, probeY = start.y + .001 * dy, probeZ = start.z + .001 * dz;
        double localX = probeX - x, localY = probeY - y, localZ = probeZ - z;
        double best = 1;
        BlockFace face = null;
        for (SimpleCollisionBox box : boxes) {
            if (localX >= box.minX && localX < box.maxX && localY >= box.minY && localY < box.maxY
                    && localZ >= box.minZ && localZ < box.maxZ) {
                BlockFace travel = nearestDirection((float) dx, (float) dy, (float) dz);
                return new Pair<>(new Vector3d(probeX, probeY, probeZ),
                        version.isOlderThan(ClientVersion.V_1_14) ? travel : travel.getOppositeFace());
            }

            // Test entry faces in X, Y, Z order. Equal times keep the first face and the ray end is excluded.
            double tx = entryTime(x + (dx > 0 ? box.minX : box.maxX), start.x, dx,
                    y + box.minY, y + box.maxY, start.y, dy, z + box.minZ, z + box.maxZ, start.z, dz, best);
            if (tx < best) {
                best = tx;
                face = dx > 0 ? BlockFace.WEST : BlockFace.EAST;
            }
            double ty = entryTime(y + (dy > 0 ? box.minY : box.maxY), start.y, dy,
                    z + box.minZ, z + box.maxZ, start.z, dz, x + box.minX, x + box.maxX, start.x, dx, best);
            if (ty < best) {
                best = ty;
                face = dy > 0 ? BlockFace.DOWN : BlockFace.UP;
            }
            double tz = entryTime(z + (dz > 0 ? box.minZ : box.maxZ), start.z, dz,
                    x + box.minX, x + box.maxX, start.x, dx, y + box.minY, y + box.maxY, start.y, dy, best);
            if (tz < best) {
                best = tz;
                face = dz > 0 ? BlockFace.NORTH : BlockFace.SOUTH;
            }
        }
        return face == null ? null : new Pair<>(new Vector3d(start.x + dx * best, start.y + dy * best, start.z + dz * best), face);
    }

    private static double entryTime(double plane, double start, double delta,
                                    double minU, double maxU, double startU, double deltaU,
                                    double minV, double maxV, double startV, double deltaV, double best) {
        double epsilon = SimpleCollisionBox.COLLISION_EPSILON;
        if (Math.abs(delta) <= epsilon) return best;
        double time = (plane - start) / delta;
        if (time <= 0 || time >= best) return best;
        double u = startU + time * deltaU, v = startV + time * deltaV;
        return u > minU - epsilon && u < maxU + epsilon && v > minV - epsilon && v < maxV + epsilon ? time : best;
    }

    private static BlockFace nearestDirection(float x, float y, float z) {
        // Vanilla compares float dot products in DOWN, UP, NORTH, SOUTH, WEST, EAST order.
        if (Math.abs(y) >= Math.abs(z) && Math.abs(y) >= Math.abs(x)) return y < 0 ? BlockFace.DOWN : BlockFace.UP;
        if (Math.abs(z) >= Math.abs(x)) return z < 0 ? BlockFace.NORTH : BlockFace.SOUTH;
        return x < 0 ? BlockFace.WEST : BlockFace.EAST;
    }

    void intersectInto(SimpleCollisionBox bounds, int x, int y, int z) {
        for (SimpleCollisionBox box : boxes) bounds.intersect(box, x, y, z);
    }

    public void appendBoxes(List<SimpleCollisionBox> result, int x, int y, int z) {
        if (result instanceof MovementCollisions sweep) {
            sweep.add(boxes, x, y, z);
        } else {
            for (SimpleCollisionBox box : boxes) result.add(box.copy().offset(x, y, z));
        }
    }

    int writeBoxes(SimpleCollisionBox[] result) {
        for (int i = 0; i < boxes.length; i++) result[i] = boxes[i].copy();
        return boxes.length;
    }

    public boolean isCollided(SimpleCollisionBox query, int x, int y, int z) {
        for (SimpleCollisionBox box : boxes) {
            if (box.isCollided(query, x, y, z)) return true;
        }
        return false;
    }

    public boolean isIntersected(SimpleCollisionBox query, int x, int y, int z) {
        for (SimpleCollisionBox box : boxes) {
            if (box.isIntersected(query, x, y, z)) return true;
        }
        return false;
    }
}
