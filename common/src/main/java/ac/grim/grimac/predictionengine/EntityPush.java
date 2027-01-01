package ac.grim.grimac.predictionengine;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.math.VectorUtils;

/** Horizontal impulses from one snapshot of the client's nearby entities. */
public final class EntityPush {
    private static final double PUSH_QUERY_EXPANSION = 0.2;
    private double minX, maxX, minZ, maxZ;
    private double minSum, maxSum, minDifference, maxDifference;

    public boolean isEmpty() {
        return minX == maxX && minZ == maxZ;
    }

    public void add(SimpleCollisionBox player, SimpleCollisionBox entity, double halfWidth, double margin) {
        if (!player.copy().expand(PUSH_QUERY_EXPANSION).isCollided(entity)) return;

        // Undo hitbox expansion, retaining interpolation and packet rounding. Only overlapping centers qualify.
        double x = (player.minX + player.maxX) * 0.5;
        double z = (player.minZ + player.maxZ) * 0.5;
        double reach = (player.maxX - player.minX) * 0.5 + halfWidth + PUSH_QUERY_EXPANSION;
        add(Math.max(-reach, x - entity.maxX + halfWidth - margin),
                Math.min(reach, x - entity.minX - halfWidth + margin),
                Math.max(-reach, z - entity.maxZ + halfWidth - margin),
                Math.min(reach, z - entity.minZ - halfWidth + margin));
    }

    // Entity.push uses the largest absolute displacement, not Euclidean distance or facing.
    void add(double x0, double x1, double z0, double z1) {
        double far = Math.max(Math.max(-x0, x1), Math.max(-z0, z1));
        if (far < 0.01F) return;
        double near = Math.max(0.01F, Math.max(Math.max(x0, -x1), Math.max(z0, -z1)));
        double high = scale(near);
        double cap = far * scale(far);
        minX -= component(-x0, near);
        maxX += component(x1, near);
        minZ -= component(-z0, near);
        maxZ += component(z1, near);

        // A contact may be absent, but its two components share one multiplier.
        minSum += lower(x0 + z0, high, cap);
        maxSum -= lower(-x1 - z1, high, cap);
        minDifference += lower(x0 - z1, high, cap);
        maxDifference -= lower(z0 - x1, high, cap);
    }

    // The component grows until its own displacement dominates, then saturates at one block.
    private static double component(double delta, double near) {
        return delta <= 0 ? 0 : delta * scale(Math.max(delta, near));
    }

    private static double lower(double delta, double high, double cap) {
        return Math.max(-2 * cap, Math.min(0, delta * high));
    }

    private static double scale(double distance) {
        double inverse = 1 / Math.sqrt(distance);
        return 0.05F * inverse * Math.min(1, inverse);
    }

    public Vector3dm closest(Vector3dm target, Vector3dm min, Vector3dm max) {
        Vector3dm result = VectorUtils.cutBoxToVector(target, min, max);
        if (isEmpty()) return result;
        double left = min.getX() + minX, right = max.getX() + maxX;
        double back = min.getZ() + minZ, front = max.getZ() + maxZ;
        double x = GrimMath.clamp(target.getX(), left, right);
        double z = GrimMath.clamp(target.getZ(), back, front);
        // Clip the corners of the ordinary uncertainty box along the two diagonal axes.
        double sum = GrimMath.clamp(x + z, min.getX() + min.getZ() + minSum, max.getX() + max.getZ() + maxSum);
        double diff = GrimMath.clamp(x - z, min.getX() - max.getZ() + minDifference, max.getX() - min.getZ() + maxDifference);
        if (sum != x + z) {
            x = GrimMath.clamp((target.getX() - target.getZ() + sum) / 2, Math.max(left, sum - front), Math.min(right, sum - back));
            z = sum - x;
        } else if (diff != x - z) {
            x = GrimMath.clamp((target.getX() + target.getZ() + diff) / 2, Math.max(left, diff + back), Math.min(right, diff + front));
            z = x - diff;
        }
        return result.setX(x).setZ(z);
    }
}
