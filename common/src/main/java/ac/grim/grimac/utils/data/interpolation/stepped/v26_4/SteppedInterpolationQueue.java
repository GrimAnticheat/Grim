package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.interpolation.stepped.SteppedInterpolationUtils;
import com.github.retrooper.packetevents.util.Vector3d;

public final class SteppedInterpolationQueue {

    public static final Step[] EMPTY = new Step[0];

    public static final class Step {
        public final Vector3d minimum;
        public final Vector3d maximum;
        public final int weight;

        private final SimpleCollisionBox position;

        public Step(Vector3d minimum, Vector3d maximum, int weight) {
            this.minimum = minimum;
            this.maximum = maximum;
            this.weight = weight;
            position = new SimpleCollisionBox(minimum.getX(), minimum.getY(), minimum.getZ(), maximum.getX(), maximum.getY(), maximum.getZ(), false);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * minimum.hashCode() + maximum.hashCode()) + weight;
        }

        @Override
        public boolean equals(Object other) {
            return this == other || other instanceof Step step && weight == step.weight && minimum.equals(step.minimum) && maximum.equals(step.maximum);
        }
    }

    public final Vector3d targetMinimum;
    public final Vector3d targetMaximum;
    public final double totalWeight;

    private final Step[] steps;
    private final int first;
    private final int hash;

    private long appendedSequence = Long.MIN_VALUE;
    private SteppedInterpolationQueue appended;
    private long appendedLinearSequence = Long.MIN_VALUE;
    private SteppedInterpolationQueue appendedLinear;
    private SteppedInterpolationQueue finished;
    private int retiredCount;
    private SteppedInterpolationQueue retired;

    public SteppedInterpolationQueue(Step[] steps, Vector3d targetMinimum, Vector3d targetMaximum) {
        this(steps, 0, targetMinimum, targetMaximum);
    }

    private SteppedInterpolationQueue(Step[] steps, int first, Vector3d targetMinimum, Vector3d targetMaximum) {
        this.steps = steps;
        this.first = first;
        this.targetMinimum = targetMinimum;
        this.targetMaximum = targetMaximum;

        double weight = 0;
        int stepHash = 1;
        for (int index = first; index < steps.length; index++) {
            weight += steps[index].weight;
            stepHash = 31 * stepHash + steps[index].hashCode();
        }

        totalWeight = weight;
        hash = 31 * (31 * stepHash + targetMinimum.hashCode()) + targetMaximum.hashCode();
    }

    public int stepCount() {
        return steps.length - first;
    }

    public int stepWeight(int index) {
        return steps[first + index].weight;
    }

    public void copyStepPosition(int index, SimpleCollisionBox destination) {
        SteppedInterpolationUtils.copyBounds(steps[first + index].position, destination);
    }

    public SteppedInterpolationQueue appended(long sequence, boolean linear) {
        if (linear) {
            return appendedLinearSequence == sequence ? appendedLinear : null;
        }

        return appendedSequence == sequence ? appended : null;
    }

    public SteppedInterpolationQueue append(long sequence, boolean linear, Step[] additional, Vector3d minimum, Vector3d maximum) {
        Step[] combined = new Step[stepCount() + additional.length];
        System.arraycopy(steps, first, combined, 0, stepCount());
        System.arraycopy(additional, 0, combined, stepCount(), additional.length);
        SteppedInterpolationQueue result = new SteppedInterpolationQueue(combined, minimum, maximum);
        if (linear) {
            appendedLinearSequence = sequence;
            appendedLinear = result;
        } else {
            appendedSequence = sequence;
            appended = result;
        }

        return result;
    }

    public SteppedInterpolationQueue finished() {
        if (stepCount() == 0) {
            return this;
        }

        if (finished == null) {
            finished = new SteppedInterpolationQueue(EMPTY, targetMinimum, targetMaximum);
        }

        return finished;
    }

    public SteppedInterpolationQueue retire(int count) {
        if (count == stepCount()) {
            return finished();
        }

        if (retired == null || retiredCount != count) {
            retiredCount = count;
            retired = new SteppedInterpolationQueue(steps, first + count, targetMinimum, targetMaximum);
        }

        return retired;
    }

    public double remainingWeight(double progress) {
        double consumed = 0;
        for (int index = first; index < steps.length; index++) {
            if (consumed + steps[index].weight > progress) {
                break;
            }

            consumed += steps[index].weight;
        }

        return totalWeight - consumed;
    }

    public boolean targetEquals(Vector3d position) {
        return targetMinimum.getX() == position.getX() && targetMinimum.getY() == position.getY() && targetMinimum.getZ() == position.getZ()
                && targetMaximum.getX() == position.getX() && targetMaximum.getY() == position.getY() && targetMaximum.getZ() == position.getZ();
    }

    public boolean targetContains(Vector3d position) {
        return position.getX() >= targetMinimum.getX() && position.getX() <= targetMaximum.getX()
                && position.getY() >= targetMinimum.getY() && position.getY() <= targetMaximum.getY()
                && position.getZ() >= targetMinimum.getZ() && position.getZ() <= targetMaximum.getZ();
    }

    public void copyTarget(SimpleCollisionBox destination) {
        destination.minX = targetMinimum.getX();
        destination.minY = targetMinimum.getY();
        destination.minZ = targetMinimum.getZ();
        destination.maxX = targetMaximum.getX();
        destination.maxY = targetMaximum.getY();
        destination.maxZ = targetMaximum.getZ();
    }

    public void encompassTarget(SimpleCollisionBox position) {
        position.encompass(targetMinimum.getX(), targetMinimum.getY(), targetMinimum.getZ());
        position.encompass(targetMaximum.getX(), targetMaximum.getY(), targetMaximum.getZ());
    }

    public SteppedInterpolationQueue translated(SimpleCollisionBox translation) {
        Step[] translated = new Step[stepCount()];
        for (int index = 0; index < translated.length; index++) {
            Step step = steps[first + index];
            translated[index] = new Step(translateMinimum(step.minimum, translation), translateMaximum(step.maximum, translation), step.weight);
        }

        return new SteppedInterpolationQueue(translated, translateMinimum(targetMinimum, translation), translateMaximum(targetMaximum, translation));
    }

    public void sample(SimpleCollisionBox start, double minimumProgress, double maximumProgress, SimpleCollisionBox result) {
        SteppedInterpolationUtils.clearBounds(result);
        if (minimumProgress == 0) {
            result.encompass(start);
        }

        SimpleCollisionBox from = start;
        double offset = 0;
        for (int index = first; index < steps.length; index++) {
            Step step = steps[index];
            if (offset + step.weight >= minimumProgress && offset <= maximumProgress) {
                SteppedInterpolationUtils.encompassInterpolatedBounds(result, from, step.position, SteppedInterpolationUtils.segmentProgress(minimumProgress, offset, step.weight));
                SteppedInterpolationUtils.encompassInterpolatedBounds(result, from, step.position, SteppedInterpolationUtils.segmentProgress(maximumProgress, offset, step.weight));
            }

            offset += step.weight;
            from = step.position;
            if (offset > maximumProgress) {
                break;
            }
        }
    }

    private static Vector3d translateMinimum(Vector3d position, SimpleCollisionBox translation) {
        return new Vector3d(position.getX() + translation.minX, position.getY() + translation.minY, position.getZ() + translation.minZ);
    }

    private static Vector3d translateMaximum(Vector3d position, SimpleCollisionBox translation) {
        return new Vector3d(position.getX() + translation.maxX, position.getY() + translation.maxY, position.getZ() + translation.maxZ);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }

        if (!(other instanceof SteppedInterpolationQueue queue) || hash != queue.hash || stepCount() != queue.stepCount() || !targetMinimum.equals(queue.targetMinimum) || !targetMaximum.equals(queue.targetMaximum)) {
            return false;
        }

        for (int index = 0; index < stepCount(); index++) {
            if (!steps[first + index].equals(queue.steps[queue.first + index])) {
                return false;
            }
        }

        return true;
    }

}
