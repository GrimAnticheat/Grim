package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import org.jetbrains.annotations.Nullable;

/**
 * Pure geometry, world-limit, and IEEE-754 float32 rounding helpers for {@link SteppedEntityInterpolationV26_4}.
 */
final class InterpolationGeometry {

    static final double SNAP_DISTANCE_SQUARED = 4096.0;
    static final double MAX_PLAYER_POSITION = 29_999_999.0;

    private InterpolationGeometry() {
    }

    static double computeAdvanceError(double remainingWeight, double peakWeight, float ticks, float remainingTicks, int activeSegments) {
        // IEEE-754 float32 rounding bound for vanilla SteppedInterpolationHandler.InterpolationData#advance:
        //   1. ticks * totalWeight: <= 0.5 ulp(ticks * peakF), divided by remainingTicks (4x covers carried drift + double->float cast).
        //   2. (ticks * totalWeight) / remainingTicks: <= 0.5 ulp(advF) + step.weight -= adv (4x covers both endpoints).
        //   3. totalWeight += w / -= adv vs sum(step.weight) across activeSegments + any carried leftover step:
        //      <= (8 + activeSegments) * ulp(peakF), where peakWeight includes carryPeakWeight from prior moves.
        double rem = Math.max(0.0, remainingWeight);
        double peak = Math.max(rem, peakWeight);
        float peakF = (float) (peak + 1.0);
        float advF = (float) ((double) ticks * rem / (double) remainingTicks);
        double prodUlp = Math.ulp(ticks * peakF) / (double) remainingTicks;
        return 4.0 * prodUlp + 4.0 * Math.ulp(advF) + (8.0 + activeSegments) * Math.ulp(peakF);
    }

    static boolean withinWorldLimit(SimpleCollisionBox box) {
        return box.minX >= -MAX_PLAYER_POSITION && box.maxX <= MAX_PLAYER_POSITION
                && box.minZ >= -MAX_PLAYER_POSITION && box.maxZ <= MAX_PLAYER_POSITION;
    }

    static double clampCoordinate(double coordinate) {
        return Math.max(-MAX_PLAYER_POSITION, Math.min(MAX_PLAYER_POSITION, coordinate));
    }

    static boolean containsPoint(SimpleCollisionBox box, double x, double y, double z) {
        return x >= box.minX && x <= box.maxX && y >= box.minY && y <= box.maxY && z >= box.minZ && z <= box.maxZ;
    }

    static double maxDistanceSquared(SimpleCollisionBox box, double x, double y, double z) {
        double dx = Math.max(Math.abs(box.minX - x), Math.abs(box.maxX - x));
        double dy = Math.max(Math.abs(box.minY - y), Math.abs(box.maxY - y));
        double dz = Math.max(Math.abs(box.minZ - z), Math.abs(box.maxZ - z));
        return dx * dx + dy * dy + dz * dz;
    }

    static boolean mustSnap(SimpleCollisionBox box, double x, double y, double z) {
        double dx = Math.max(box.minX - x, Math.max(0.0, x - box.maxX));
        double dy = Math.max(box.minY - y, Math.max(0.0, y - box.maxY));
        double dz = Math.max(box.minZ - z, Math.max(0.0, z - box.maxZ));
        return dx * dx + dy * dy + dz * dz > SNAP_DISTANCE_SQUARED;
    }

    static void encompassBoxLerp(SimpleCollisionBox out, double fMinX, double fMinY, double fMinZ, double fMaxX, double fMaxY, double fMaxZ, double tMinX, double tMinY, double tMinZ, double tMaxX, double tMaxY, double tMaxZ, double t) {
        if (t == 0.0) {
            out.encompass(fMinX, fMinY, fMinZ);
            out.encompass(fMaxX, fMaxY, fMaxZ);
            return;
        }
        if (t == 1.0) {
            out.encompass(tMinX, tMinY, tMinZ);
            out.encompass(tMaxX, tMaxY, tMaxZ);
            return;
        }
        double minX = fMinX + t * (tMinX - fMinX);
        double minY = fMinY + t * (tMinY - fMinY);
        double minZ = fMinZ + t * (tMinZ - fMinZ);
        double maxX = fMaxX + t * (tMaxX - fMaxX);
        double maxY = fMaxY + t * (tMaxY - fMaxY);
        double maxZ = fMaxZ + t * (tMaxZ - fMaxZ);
        double ux = 2.0 * Math.ulp(Math.max(Math.max(Math.abs(fMinX), Math.abs(fMaxX)), Math.max(Math.abs(tMinX), Math.abs(tMaxX))));
        double uy = 2.0 * Math.ulp(Math.max(Math.max(Math.abs(fMinY), Math.abs(fMaxY)), Math.max(Math.abs(tMinY), Math.abs(tMaxY))));
        double uz = 2.0 * Math.ulp(Math.max(Math.max(Math.abs(fMinZ), Math.abs(fMaxZ)), Math.max(Math.abs(tMinZ), Math.abs(tMaxZ))));
        out.encompass(minX - ux, minY - uy, minZ - uz);
        out.encompass(maxX + ux, maxY + uy, maxZ + uz);
    }


    static void expandDoubleUlp(SimpleCollisionBox box) {
        // 4 ULP covers double addition/subtraction cancellation in shifted hull arithmetic
        double ux = 4.0 * Math.ulp(Math.max(Math.abs(box.minX), Math.abs(box.maxX)));
        double uy = 4.0 * Math.ulp(Math.max(Math.abs(box.minY), Math.abs(box.maxY)));
        double uz = 4.0 * Math.ulp(Math.max(Math.abs(box.minZ), Math.abs(box.maxZ)));
        box.minX -= ux;
        box.maxX += ux;
        box.minY -= uy;
        box.maxY += uy;
        box.minZ -= uz;
        box.maxZ += uz;
    }


    static boolean containsBox(SimpleCollisionBox outer, SimpleCollisionBox inner) {
        return outer.minX <= inner.minX && outer.maxX >= inner.maxX
                && outer.minY <= inner.minY && outer.maxY >= inner.maxY
                && outer.minZ <= inner.minZ && outer.maxZ >= inner.maxZ;
    }


    static SimpleCollisionBox mergePendingUnshifted(SimpleCollisionBox shifted, @Nullable SimpleCollisionBox pendingUnshifted) {
        if (pendingUnshifted == null) {
            return shifted;
        }
        SimpleCollisionBox merged = shifted.copy();
        merged.encompass(pendingUnshifted);
        return merged;
    }

}
