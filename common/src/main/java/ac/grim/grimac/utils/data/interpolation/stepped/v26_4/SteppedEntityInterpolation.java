package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.interpolation.EntityInterpolation;
import ac.grim.grimac.utils.data.interpolation.stepped.SteppedInterpolationUtils;
import ac.grim.grimac.utils.data.interpolation.stepped.v26_4.SteppedInterpolationQueue.Step;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import com.github.retrooper.packetevents.protocol.vector.positionpath.SteppedPositionPath;
import com.github.retrooper.packetevents.util.Vector3d;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

public final class SteppedEntityInterpolation implements EntityInterpolation {

    private static final double SNAP_DISTANCE_SQUARED = 4096;

    private final int updateInterval;
    private final int interpolationTicks;
    private final SteppedInterpolationState working = new SteppedInterpolationState();
    private final SimpleCollisionBox translation = new SimpleCollisionBox(0, 0, 0, 0, 0, 0, false);
    private final SimpleCollisionBox snapOrigin = new SimpleCollisionBox(0, 0, 0, 0, 0, 0, false);

    private States states = new States();
    private States next = new States();
    private States received = new States();
    private Movement[] pending = new Movement[4];
    private int pendingCount;
    private long sequence;

    public SteppedEntityInterpolation(int updateInterval, int interpolationTicks, SimpleCollisionBox position) {
        if (updateInterval <= 0 || interpolationTicks <= 0) {
            throw new IllegalArgumentException("Interpolation intervals must be positive");
        }

        this.updateInterval = updateInterval;
        this.interpolationTicks = interpolationTicks;
        reset(position);
    }

    @Override
    public void initializeRotation(float yaw, float pitch) {
        next.clear();
        for (int index = 0; index < states.size; index++) {
            working.set(states.values[index]);
            working.yaw = yaw;
            working.pitch = pitch;
            next.include(working);
        }

        swapNext();
    }

    @Override
    public void begin(@Nullable PositionPath path, boolean relative, boolean hasPos, double packetX, double packetY, double packetZ, @Nullable Float yaw, @Nullable Float pitch, boolean positionSync, int transaction) {
        Vector3d position = path == null ? null : path.getEndPosition();
        Step[] steps = SteppedInterpolationQueue.EMPTY;
        boolean startImmediately = false;
        if (path instanceof SteppedPositionPath stepped) {
            steps = new Step[stepped.getSteps().size()];
            for (int index = 0; index < steps.length; index++) {
                SteppedPositionPath.Step step = stepped.getSteps().get(index);
                Vector3d target = step.position();
                steps[index] = new Step(target, target, step.tickOffset());
            }

            startImmediately = stepped.isStartImmediately();
        }

        if (pendingCount == pending.length) {
            pending = Arrays.copyOf(pending, pending.length * 2);
        }

        // Only teleport packets carry an absolute position without being a position sync
        boolean teleport = !relative && !positionSync && position != null;
        pending[pendingCount++] = new Movement(++sequence, transaction, position, steps, startImmediately, yaw, pitch, positionSync, teleport);
        if ((positionSync || teleport) && position != null) {
            deliverPrefixes();
        }
    }

    @Override
    public void confirm(int transaction) {
        int count = 0;
        while (count < pendingCount && pending[count].transaction <= transaction) {
            Movement movement = pending[count];
            receive(movement, Long.MIN_VALUE);
            for (int index = 0; index < states.size; index++) {
                SteppedInterpolationState state = states.values[index];
                if (state.deliveredThrough >= movement.sequence) {
                    received.include(state);
                }
            }

            States previous = states;
            states = received;
            received = previous;
            received.clear();
            count++;
        }

        if (count > 0) {
            System.arraycopy(pending, count, pending, 0, pendingCount - count);
            Arrays.fill(pending, pendingCount - count, pendingCount, null);
            pendingCount -= count;
            retireCompletedSteps();
        }
    }

    @Override
    public void tick(boolean tickingReliably) {
        if (!tickingReliably) {
            tickUncertain();
            return;
        }

        deliverPrefixes();
        next.clear();
        for (int index = 0; index < states.size; index++) {
            working.set(states.values[index]);
            working.advance();
            next.include(working);
        }

        swapNext();
        retireCompletedSteps();
    }

    private void tickUncertain() {
        advanceAnyNumber();
        long previousSequence = Long.MIN_VALUE;
        for (int index = 0; index < pendingCount; index++) {
            Movement movement = pending[index];
            receive(movement, previousSequence);
            states.includeAll(received);
            received.clear();
            advanceAnyNumber();
            previousSequence = movement.sequence;
        }

        retireCompletedSteps();
    }

    @Override
    public void reset(SimpleCollisionBox position) {
        float yaw = states.size == 0 ? 0 : states.values[0].yaw;
        float pitch = states.size == 0 ? 0 : states.values[0].pitch;
        Arrays.fill(pending, 0, pendingCount, null);
        pendingCount = 0;
        states.clear();
        next.clear();
        received.clear();

        SteppedInterpolationUtils.copyBounds(position, working.position);
        working.restart();
        working.queue = new SteppedInterpolationQueue(SteppedInterpolationQueue.EMPTY, minimum(position), maximum(position));
        working.deliveredThrough = sequence;
        working.yaw = yaw;
        working.pitch = pitch;
        working.remainingTicks = 0;
        working.rotationUncertain = false;
        working.rotationShiftPending = false;
        working.residualStep = false;
        states.include(working);
    }

    @Override
    public SimpleCollisionBox position() {
        if (states.size == 0) {
            throw new IllegalStateException("Interpolation has no possible position");
        }

        SimpleCollisionBox position = states.values[0].position.copy();
        for (int index = 1; index < states.size; index++) {
            position.encompass(states.values[index].position);
        }

        return position;
    }

    private void deliverPrefixes() {
        long previousSequence = Long.MIN_VALUE;
        for (int index = 0; index < pendingCount; index++) {
            Movement movement = pending[index];
            receive(movement, previousSequence);
            states.includeAll(received);
            received.clear();
            previousSequence = movement.sequence;
        }
    }

    private void receive(Movement movement, long previousSequence) {
        received.clear();
        for (int index = 0; index < states.size; index++) {
            SteppedInterpolationState state = states.values[index];
            if (state.deliveredThrough < previousSequence || state.deliveredThrough >= movement.sequence) {
                continue;
            }

            if ((movement.positionSync || movement.teleport) && movement.position != null) {
                // A position sync measures from the entity, a teleport from where it is interpolating to
                if (movement.teleport && state.remainingTicks > 0) {
                    state.queue.copyTarget(snapOrigin);
                } else {
                    SteppedInterpolationUtils.copyBounds(state.position, snapOrigin);
                }

                if (SteppedInterpolationUtils.maxDistanceSquared(snapOrigin, movement.position) > SNAP_DISTANCE_SQUARED) {
                    working.set(state);
                    working.translationTo(movement.position, translation);
                    working.snap(movement.position, translation);
                    working.deliveredThrough = movement.sequence;
                    // The snap sets the entity's rotation, and the next tick of an active interpolation
                    // adds the difference to its target rotation
                    if (state.remainingTicks > 0) {
                        working.rotationShiftPending = true;
                    } else if (movement.yaw != null) {
                        working.yaw = movement.yaw;
                        working.pitch = movement.pitch;
                        working.rotationUncertain = false;
                    }

                    received.include(working);
                    if (mustSnap(snapOrigin, movement.position)) {
                        continue;
                    }
                }
            }

            float yaw = movement.yaw == null ? state.yaw : movement.yaw;
            float pitch = movement.pitch == null ? state.pitch : movement.pitch;
            boolean samePosition = movement.position == null || state.queue.targetEquals(movement.position);
            boolean sameRotation = yaw == state.yaw && pitch == state.pitch;
            // An idle entity's rotation is not exactly the last target rotation (float residue, rotLerp wrap),
            // and a packet without rotation makes that the new target rotation
            boolean rotationUncertain = movement.yaw == null ? state.remainingTicks == 0 || state.rotationUncertain : false;
            boolean rotationKnown = movement.yaw == null || !state.rotationUncertain;
            boolean mayBeSameRotation = !rotationKnown || sameRotation;
            boolean mayDifferRotation = !rotationKnown || !sameRotation;
            working.set(state);
            working.deliveredThrough = movement.sequence;
            working.yaw = yaw;
            working.pitch = pitch;
            working.rotationUncertain = rotationUncertain;

            if (state.remainingTicks > 0 && samePosition && mayBeSameRotation) {
                received.include(working);
                if (!mayDifferRotation) {
                    continue;
                }
            }

            boolean mayBeSamePosition = !samePosition && movement.position != null && state.queue.targetContains(movement.position);
            if (state.remainingTicks > 0 && mayBeSameRotation && mayBeSamePosition) {
                received.include(working);
            }

            includeInterpolation(state, movement, yaw, pitch, samePosition, rotationUncertain);
            // The target is uncertain, so the path may also have ended where vanilla's target already was
            if (mayBeSamePosition && movement.steps.length > 0) {
                includeInterpolation(state, movement, yaw, pitch, true, rotationUncertain);
            }
        }
    }

    private void includeInterpolation(SteppedInterpolationState state, Movement movement, float yaw, float pitch, boolean samePosition, boolean rotationUncertain) {
        working.set(state);
        working.deliveredThrough = movement.sequence;

        boolean restart = state.remainingTicks == 0 || movement.startImmediately;
        if (restart) {
            working.restart();
            // A step left over from float rounding makes the client start from its old target instead
            if (state.residualStep && !movement.startImmediately) {
                state.queue.encompassTarget(working.start);
            }

            working.queue = restartQueue(movement, state.position, samePosition);
        } else {
            working.queue = append(state.queue, movement, samePosition);
        }

        working.yaw = yaw;
        working.pitch = pitch;
        working.rotationUncertain = rotationUncertain;
        working.remainingTicks = interpolationTicks;
        received.include(working);
    }

    private SteppedInterpolationQueue restartQueue(Movement movement, SimpleCollisionBox position, boolean samePosition) {
        if (movement.position == null) {
            Vector3d minimum = minimum(position);
            Vector3d maximum = maximum(position);
            return new SteppedInterpolationQueue(new Step[]{new Step(minimum, maximum, updateInterval)}, minimum, maximum);
        }

        if (movement.steps.length > 0 && !samePosition) {
            if (movement.restartedPath == null) {
                movement.restartedPath = new SteppedInterpolationQueue(movement.steps, movement.position, movement.position);
            }

            return movement.restartedPath;
        }

        if (movement.restartedLinear == null) {
            movement.restartedLinear = new SteppedInterpolationQueue(linearSteps(movement), movement.position, movement.position);
        }

        return movement.restartedLinear;
    }

    private SteppedInterpolationQueue append(SteppedInterpolationQueue queue, Movement movement, boolean samePosition) {
        SteppedInterpolationQueue appended = queue.appended(movement.sequence, samePosition);
        if (appended != null) {
            return appended;
        }

        Vector3d minimum = movement.position == null ? queue.targetMinimum : movement.position;
        Vector3d maximum = movement.position == null ? queue.targetMaximum : movement.position;
        Step[] steps = movement.steps;
        if (steps.length == 0 || samePosition) {
            steps = movement.position == null ? new Step[]{new Step(minimum, maximum, updateInterval)} : linearSteps(movement);
        }

        return queue.append(movement.sequence, samePosition, steps, minimum, maximum);
    }

    private Step[] linearSteps(Movement movement) {
        if (movement.linearSteps == null) {
            movement.linearSteps = new Step[]{new Step(movement.position, movement.position, updateInterval)};
        }

        return movement.linearSteps;
    }

    private void advanceAnyNumber() {
        next.clear();
        for (int index = 0; index < states.size; index++) {
            working.set(states.values[index]);
            next.include(working);
            while (working.remainingTicks > 0) {
                working.advance();
                next.include(working);
            }
        }

        swapNext();
    }

    private void retireCompletedSteps() {
        next.clear();
        boolean changed = false;
        for (int index = 0; index < states.size; index++) {
            SteppedInterpolationState state = states.values[index];
            SteppedInterpolationQueue queue = state.queue;
            int count = 0;
            double weight = 0;
            if (queue.stepCount() > 0 && state.minimumProgress >= queue.stepWeight(0)) {
                double minimumProgress = state.minimumProgress;
                for (int otherIndex = 0; otherIndex < states.size; otherIndex++) {
                    SteppedInterpolationState other = states.values[otherIndex];
                    if (queue.equals(other.queue)) {
                        minimumProgress = Math.min(minimumProgress, other.minimumProgress);
                        if (minimumProgress < queue.stepWeight(0)) {
                            break;
                        }
                    }
                }

                while (count < queue.stepCount() && weight + queue.stepWeight(count) <= minimumProgress) {
                    weight += queue.stepWeight(count);
                    count++;
                }
            }

            if (count > 0 && !changed) {
                for (int previous = 0; previous < index; previous++) {
                    next.include(states.values[previous]);
                }

                changed = true;
            }

            if (changed) {
                working.set(state);
                if (count > 0) {
                    working.retire(count, weight);
                }

                next.include(working);
            }
        }

        if (changed) {
            swapNext();
        } else {
            next.clear();
        }
    }

    private void swapNext() {
        States previous = states;
        states = next;
        next = previous;
        next.clear();
    }

    private static Vector3d minimum(SimpleCollisionBox box) {
        return new Vector3d(box.minX, box.minY, box.minZ);
    }

    private static Vector3d maximum(SimpleCollisionBox box) {
        return new Vector3d(box.maxX, box.maxY, box.maxZ);
    }

    private static boolean mustSnap(SimpleCollisionBox position, Vector3d destination) {
        double x = Math.max(position.minX - destination.getX(), Math.max(0, destination.getX() - position.maxX));
        double y = Math.max(position.minY - destination.getY(), Math.max(0, destination.getY() - position.maxY));
        double z = Math.max(position.minZ - destination.getZ(), Math.max(0, destination.getZ() - position.maxZ));
        return x * x + y * y + z * z > SNAP_DISTANCE_SQUARED;
    }

    private static final class States {
        private SteppedInterpolationState[] values = new SteppedInterpolationState[4];
        private int size;

        private void include(SteppedInterpolationState source) {
            SteppedInterpolationQueue queue = source.queue;
            for (int index = 0; index < size; index++) {
                SteppedInterpolationState state = values[index];
                if (state.sameClock(source)) {
                    state.encompass(source);
                    return;
                }

                if (queue != state.queue && queue.equals(state.queue)) {
                    queue = state.queue;
                }
            }

            if (size == values.length) {
                values = Arrays.copyOf(values, values.length * 2);
            }

            SteppedInterpolationState state = values[size];
            if (state == null) {
                state = new SteppedInterpolationState();
                values[size] = state;
            }

            state.set(source);
            state.queue = queue;
            size++;
        }

        private void includeAll(States source) {
            for (int index = 0; index < source.size; index++) {
                include(source.values[index]);
            }
        }

        private void clear() {
            for (int index = 0; index < size; index++) {
                values[index].queue = null;
            }

            size = 0;
        }
    }

    private static final class Movement {
        private final long sequence;
        private final int transaction;
        private final Vector3d position;
        private final Step[] steps;
        private final boolean startImmediately;
        private final Float yaw;
        private final Float pitch;
        private final boolean positionSync;
        private final boolean teleport;

        private Step[] linearSteps;
        private SteppedInterpolationQueue restartedPath;
        private SteppedInterpolationQueue restartedLinear;

        private Movement(long sequence, int transaction, Vector3d position, Step[] steps, boolean startImmediately, Float yaw, Float pitch, boolean positionSync, boolean teleport) {
            this.sequence = sequence;
            this.transaction = transaction;
            this.position = position;
            this.steps = steps;
            this.startImmediately = startImmediately;
            this.yaw = yaw;
            this.pitch = pitch;
            this.positionSync = positionSync;
            this.teleport = teleport;
        }
    }

}
