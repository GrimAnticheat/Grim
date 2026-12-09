package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.interpolation.stepped.SteppedInterpolationUtils;
import com.github.retrooper.packetevents.util.Vector3d;

public final class SteppedInterpolationState {

    public final SimpleCollisionBox position = new SimpleCollisionBox(0, 0, 0, 0, 0, 0, false);
    public final SimpleCollisionBox start = new SimpleCollisionBox(0, 0, 0, 0, 0, 0, false);

    public SteppedInterpolationQueue queue;
    public long deliveredThrough;
    public float yaw;
    public float pitch;
    public int remainingTicks;
    public boolean rotationUncertain;
    public boolean rotationShiftPending;
    public boolean residualStep;
    public double minimumProgress;
    public double maximumProgress;

    public void set(SteppedInterpolationState source) {
        SteppedInterpolationUtils.copyBounds(source.position, position);
        SteppedInterpolationUtils.copyBounds(source.start, start);
        queue = source.queue;
        deliveredThrough = source.deliveredThrough;
        yaw = source.yaw;
        pitch = source.pitch;
        remainingTicks = source.remainingTicks;
        rotationUncertain = source.rotationUncertain;
        rotationShiftPending = source.rotationShiftPending;
        residualStep = source.residualStep;
        minimumProgress = source.minimumProgress;
        maximumProgress = source.maximumProgress;
    }

    public void restart() {
        SteppedInterpolationUtils.copyBounds(position, start);
        minimumProgress = maximumProgress = 0;
    }

    public void advance() {
        if (remainingTicks == 0) {
            rotationShiftPending = false;
            residualStep = false;
            return;
        }

        // The tick after a snap adds the entity's rotation change to the target rotation
        if (rotationShiftPending) {
            rotationShiftPending = false;
            rotationUncertain = true;
        }

        double error = 32 * Math.ulp((float) (queue.remainingWeight(minimumProgress) + 1));
        minimumProgress = Math.max(0, minimumProgress + (queue.totalWeight - minimumProgress) / remainingTicks - error);
        maximumProgress = Math.min(queue.totalWeight, maximumProgress + (queue.totalWeight - maximumProgress) / remainingTicks + error);
        queue.sample(start, minimumProgress, maximumProgress, position);
        remainingTicks--;

        if (remainingTicks == 0) {
            queue.encompassTarget(position);
            queue = queue.finished();
            restart();
            // Float rounding can leave the last step queued until the client's next tick
            residualStep = true;
        }
    }

    public boolean sameClock(SteppedInterpolationState other) {
        return deliveredThrough == other.deliveredThrough && remainingTicks == other.remainingTicks && rotationUncertain == other.rotationUncertain && rotationShiftPending == other.rotationShiftPending && residualStep == other.residualStep
                && Float.floatToIntBits(yaw) == Float.floatToIntBits(other.yaw)
                && Float.floatToIntBits(pitch) == Float.floatToIntBits(other.pitch)
                && queue.equals(other.queue);
    }

    public void encompass(SteppedInterpolationState other) {
        position.encompass(other.position);
        start.encompass(other.start);
        minimumProgress = Math.min(minimumProgress, other.minimumProgress);
        maximumProgress = Math.max(maximumProgress, other.maximumProgress);
    }

    public void retire(int count, double weight) {
        queue.copyStepPosition(count - 1, start);
        queue = queue.retire(count);
        minimumProgress -= weight;
        maximumProgress -= weight;
    }

    public void translationTo(Vector3d destination, SimpleCollisionBox translation) {
        translation.minX = Math.min(0, destination.getX() - position.maxX);
        translation.minY = Math.min(0, destination.getY() - position.maxY);
        translation.minZ = Math.min(0, destination.getZ() - position.maxZ);
        translation.maxX = Math.max(0, destination.getX() - position.minX);
        translation.maxY = Math.max(0, destination.getY() - position.minY);
        translation.maxZ = Math.max(0, destination.getZ() - position.minZ);
    }

    public void snap(Vector3d destination, SimpleCollisionBox translation) {
        SteppedInterpolationUtils.setPointBounds(position, destination.getX(), destination.getY(), destination.getZ());
        // Only an active interpolation is moved along with the entity, an idle one keeps its old target
        if (remainingTicks > 0) {
            SteppedInterpolationUtils.expandByTranslation(start, translation);
            queue = queue.translated(translation);
        }
    }

}
