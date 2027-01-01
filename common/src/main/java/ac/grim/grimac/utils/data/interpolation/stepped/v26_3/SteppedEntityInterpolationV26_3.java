package ac.grim.grimac.utils.data.interpolation.stepped.v26_3;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.interpolation.EntityInterpolation;
import ac.grim.grimac.utils.data.interpolation.stepped.SteppedInterpolationUtils;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import com.github.retrooper.packetevents.protocol.vector.positionpath.SteppedPositionPath;
import com.github.retrooper.packetevents.util.Vector3d;

public final class SteppedEntityInterpolationV26_3 implements EntityInterpolation {
    private static final double SNAP_DISTANCE_SQUARED = 4096;

    private final int interpolationInterval;
    private final SteppedInterpolationRange progressRange = new SteppedInterpolationRange();

    private SteppedInterpolationState state;
    private SimpleCollisionBox positionBounds;
    private SimpleCollisionBox segmentStartBounds;

    // Count ticks from the start of the whole path, including optional steps
    // Don't reset these when we remove finished steps
    private double retiredDuration;
    private double confirmedDuration;

    // Don't skip the same optional step twice when advancing the upper bound
    private double upperBoundSkippedThrough;
    private int acknowledgedTransaction = Integer.MIN_VALUE;
    private boolean hasUncertainty;
    private boolean rotationUncertain;

    public SteppedEntityInterpolationV26_3(int interpolationInterval, SimpleCollisionBox position) {
        if (interpolationInterval <= 0) {
            throw new IllegalArgumentException("Interpolation interval must be positive");
        }

        this.interpolationInterval = interpolationInterval;
        reset(position);
    }

    @Override
    public void initializeRotation(float yaw, float pitch) {
        state.yaw = yaw;
        state.pitch = pitch;
    }

    @Override
    public void begin(PositionPath path, boolean relative, boolean hasPos, double packetX, double packetY, double packetZ, Float yaw, Float pitch, boolean positionSync, int transaction) {
        // The spawn or an earlier task may have already confirmed this transaction
        // We still need to wait for the second transaction for this movement
        acknowledgedTransaction = Math.min(acknowledgedTransaction, transaction - 1);

        boolean hasPendingSteps = state.hasSteps();
        Vector3d targetPosition = state.resolveTargetPosition(path);
        float targetYaw = state.resolveTargetYaw(yaw);
        float targetPitch = state.resolveTargetPitch(pitch);

        if (!hasPendingSteps) {
            SteppedInterpolationUtils.copyBounds(positionBounds, segmentStartBounds);
        }

        // Only teleport packets carry an absolute position without being a position sync
        boolean teleport = !relative && !positionSync && path != null;
        if ((positionSync || teleport) && path != null && applyDistantSnap(path, teleport, targetPosition, targetYaw, targetPitch, transaction)) {
            return;
        }

        SimpleCollisionBox previousTargetBounds = hasPendingSteps ? lastStep().positionBounds() : positionBounds;
        // After a snap we may not know the client's target, so it can be anywhere the last step may end
        boolean sameTargetPosition = hasPendingSteps && (state.pathTarget == null ? SteppedInterpolationUtils.minDistanceSquared(previousTargetBounds, targetPosition) == 0 : targetPosition.equals(state.pathTarget));

        if (path instanceof SteppedPositionPath steppedPath && (state.pathTarget == null || hasUncertainty && !SteppedInterpolationUtils.isPoint(previousTargetBounds))) {
            enableProgressBounds();
            appendPathWithUncertainTarget(steppedPath, previousTargetBounds, targetPosition, targetYaw, targetPitch, transaction);
            return;
        }

        if (rotationUncertain && yaw != null) {
            rotationUncertain = false;
            // We can't tell whether this is the rotation the client is already turning to
            if (sameTargetPosition) {
                enableProgressBounds();
            }
        }

        boolean mayIgnoreUpdate = (hasUncertainty && (sameTargetPosition || path == null)) || (sameTargetPosition && state.targetYaw == targetYaw && state.targetPitch == targetPitch);
        if (mayIgnoreUpdate) {
            // The client ignores duplicate targets while interpolating, but starts a new
            // interpolation if it has already finished, so we have to allow both here
            SimpleCollisionBox targetBounds = path == null ? previousTargetBounds.copy() : SteppedInterpolationUtils.pointBounds(targetPosition);
            appendOptionalStep(targetPosition, targetYaw, targetPitch, interpolationInterval, targetBounds, transaction);
        } else {
            state.appendMovement(path, targetPosition, targetYaw, targetPitch, interpolationInterval, transaction);
        }
    }

    @Override
    public void confirm(int transaction) {
        acknowledgedTransaction = Math.max(acknowledgedTransaction, transaction);
        confirmedDuration = retiredDuration;

        for (int stepIndex = state.currentStepIndex; stepIndex < state.steps.size(); stepIndex++) {
            SteppedInterpolationState.Step step = state.steps.get(stepIndex);
            if (step.transaction() > acknowledgedTransaction) {
                break;
            }

            // No tick between the transactions, so we know the client ignored this duplicate
            if (!hasUncertainty && step.optionalDurationTicks() != 0) {
                state.availableDuration -= step.optionalDurationTicks();

                step = new SteppedInterpolationState.Step(step.position(), step.yaw(), step.pitch(), 0, step.transaction());
                state.steps.set(stepIndex, step);
            }

            confirmedDuration += step.maximumDurationTicks();
        }
    }

    @Override
    public boolean tick(boolean tickingReliably) {
        if (!state.hasSteps()) {
            return false;
        }

        // Even a step with no duration needs its packet to reach the client first
        boolean allMovementsDelivered = lastStep().transaction() <= acknowledgedTransaction;
        if (!allMovementsDelivered || !tickingReliably) {
            enableProgressBounds();
        }

        if (!hasUncertainty) {
            tickExactSampler();
            return true;
        }

        double optionalDuration = skipOptionalStepsForUpperBound();
        if (!tickingReliably) {
            progressRange.skipTicks(state.availableDuration, retiredDuration, interpolationInterval);
            samplePositionBounds(retiredDuration, state.availableDuration);
            return true;
        }

        progressRange.tick(confirmedDuration, state.availableDuration, retiredDuration, interpolationInterval, optionalDuration);

        double minimumProgress = Math.max(retiredDuration, progressRange.sampledMinimumProgress - progressRange.roundingError);
        double maximumProgress = Math.min(state.availableDuration, progressRange.sampledMaximumProgress + progressRange.roundingError);
        samplePositionBounds(minimumProgress, maximumProgress);

        if (allMovementsDelivered && progressRange.sampledMinimumProgress >= state.availableDuration) {
            finishInterpolation();
        } else {
            retireCompletedSteps(minimumProgress);
        }
        return true;
    }

    @Override
    public boolean hasStepsLeft() {
        return state.hasSteps();
    }

    @Override
    public boolean tickUncertain() {
        // Skipped ticks already keep the lower bound in place, which allows for no ticks at all
        return tick(false);
    }

    @Override
    public void reset(SimpleCollisionBox position) {
        float previousYaw = state == null ? 0 : state.yaw;
        float previousPitch = state == null ? 0 : state.pitch;
        state = SteppedInterpolationState.initial(position, previousYaw, previousPitch);
        positionBounds = position.copy();
        segmentStartBounds = position.copy();

        clearPath();
        hasUncertainty = !SteppedInterpolationUtils.isPoint(position);
        rotationUncertain = false;
        acknowledgedTransaction = Integer.MIN_VALUE;
    }

    @Override
    public SimpleCollisionBox position() {
        return positionBounds.copy();
    }

    private boolean applyDistantSnap(PositionPath path, boolean teleport, Vector3d targetPosition, float targetYaw, float targetPitch, int transaction) {
        SimpleCollisionBox previousBounds = positionBounds.copy();
        for (int stepIndex = state.currentStepIndex; stepIndex < state.steps.size(); stepIndex++) {
            previousBounds.encompass(state.steps.get(stepIndex).positionBounds());
        }

        // A position sync measures from the entity, a teleport from where it is interpolating to
        SimpleCollisionBox snapOrigin = teleport && state.hasSteps() ? lastStep().positionBounds() : previousBounds;
        if (SteppedInterpolationUtils.maxDistanceSquared(snapOrigin, targetPosition) <= SNAP_DISTANCE_SQUARED) {
            return false;
        }

        boolean mustSnap = SteppedInterpolationUtils.minDistanceSquared(snapOrigin, targetPosition) > SNAP_DISTANCE_SQUARED;

        enableProgressBounds();

        // Teleporting far away doesn't clear the client's interpolation queue
        // The client moves the queued positions too, but only if there is no collision
        // We don't know which happened, so include both the old and shifted positions
        SimpleCollisionBox translationBounds = new SimpleCollisionBox(
                Math.min(0, targetPosition.x - previousBounds.maxX),
                Math.min(0, targetPosition.y - previousBounds.maxY),
                Math.min(0, targetPosition.z - previousBounds.maxZ),
                Math.max(0, targetPosition.x - previousBounds.minX),
                Math.max(0, targetPosition.y - previousBounds.minY),
                Math.max(0, targetPosition.z - previousBounds.minZ),
                false
        );

        SteppedInterpolationUtils.expandByTranslation(segmentStartBounds, translationBounds);
        for (int stepIndex = state.currentStepIndex; stepIndex < state.steps.size(); stepIndex++) {
            SteppedInterpolationState.Step step = state.steps.get(stepIndex);

            SimpleCollisionBox translatedBounds = step.positionBounds().copy();
            SteppedInterpolationUtils.expandByTranslation(translatedBounds, translationBounds);

            state.steps.set(stepIndex, step.withPositionBounds(translatedBounds));
        }

        SimpleCollisionBox targetBounds = state.hasSteps() ? lastStep().positionBounds().copy() : SteppedInterpolationUtils.pointBounds(targetPosition);
        targetBounds.encompass(targetPosition.x, targetPosition.y, targetPosition.z);

        boolean idle = !state.hasSteps();
        Vector3d previousPathTarget = state.pathTarget;
        if (mustSnap && idle) {
            // An idle entity is simply placed at the new position
            appendOptionalStep(targetPosition, targetYaw, targetPitch, 0, targetBounds, transaction);
        } else if (!mustSnap && path instanceof SteppedPositionPath steppedPath) {
            // The entity may still be close enough to follow the path instead of snapping
            SimpleCollisionBox pathBounds = targetBounds.copy();
            int pathDuration = 0;
            for (SteppedPositionPath.Step step : steppedPath.getSteps()) {
                pathBounds.encompass(step.x(), step.y(), step.z());
                pathDuration += step.tickOffset();
            }

            appendOptionalStep(targetPosition, targetYaw, targetPitch, Math.max(interpolationInterval, pathDuration), pathBounds, transaction);
            appendOptionalStep(targetPosition, targetYaw, targetPitch, 0, targetBounds, transaction);
        } else {
            appendOptionalStep(targetPosition, targetYaw, targetPitch, interpolationInterval, targetBounds, transaction);
        }

        // A snap leaves an idle client's old target in place, and may or may not move an active one
        state.pathTarget = mustSnap && idle ? previousPathTarget : null;
        // The snap also turns the entity, and an active interpolation adds that turn to its target rotation
        rotationUncertain = !idle;

        positionBounds.encompass(targetPosition.x, targetPosition.y, targetPosition.z);
        return true;
    }

    private void appendPathWithUncertainTarget(SteppedPositionPath path, SimpleCollisionBox previousTargetBounds, Vector3d targetPosition, float targetYaw, float targetPitch, int transaction) {
        // After a teleport, we may not know the client's previous target
        // If this path ends at that target, the client moves straight towards it and ignores
        // the other points, otherwise it follows the full path
        // Allow both until it finishes
        SimpleCollisionBox pathBounds = previousTargetBounds.copy();
        int pathDuration = 0;

        for (SteppedPositionPath.Step step : path.getSteps()) {
            pathBounds.encompass(step.x(), step.y(), step.z());
            pathDuration += step.tickOffset();
        }

        appendOptionalStep(targetPosition, targetYaw, targetPitch, Math.max(interpolationInterval, pathDuration), pathBounds, transaction);
        appendOptionalStep(targetPosition, targetYaw, targetPitch, 0, SteppedInterpolationUtils.pointBounds(targetPosition), transaction);
    }

    private void appendOptionalStep(Vector3d targetPosition, float targetYaw, float targetPitch, int optionalDuration, SimpleCollisionBox targetBounds, int transaction) {
        if (optionalDuration == interpolationInterval && state.hasSteps() && SteppedInterpolationUtils.isPoint(targetBounds)
                && mergeDuplicateTail(targetPosition, targetYaw, targetPitch, targetBounds, transaction)) {
            return;
        }

        state.appendOptionalStep(targetPosition, targetYaw, targetPitch, optionalDuration, targetBounds, transaction);
    }

    private boolean mergeDuplicateTail(Vector3d targetPosition, float targetYaw, float targetPitch, SimpleCollisionBox targetBounds, int transaction) {
        SteppedInterpolationState.Step tail = lastStep();
        if (tail.optionalDurationTicks() != interpolationInterval || !SteppedInterpolationUtils.isPoint(tail.positionBounds()) || !tail.position().equals(targetPosition) || tail.yaw() != targetYaw || tail.pitch() != targetPitch) {
            return false;
        }

        // The client won't queue the same target again until it finishes interpolating
        // Keep one optional step and wait for the latest duplicate's transaction
        state.steps.set(state.steps.size() - 1, new SteppedInterpolationState.Step(targetPosition, targetYaw, targetPitch, 0, transaction, interpolationInterval, targetBounds));
        confirmedDuration = Math.min(confirmedDuration, state.availableDuration - interpolationInterval);

        if (hasUncertainty) {
            progressRange.minimumProgress = Math.min(progressRange.minimumProgress, state.availableDuration - interpolationInterval + 1);
            progressRange.minimumSpeed = 1;
        }

        return true;
    }

    private void tickExactSampler() {
        int previousStepIndex = state.currentStepIndex;
        state.advance(interpolationInterval);
        SteppedInterpolationUtils.setPointBounds(positionBounds, state.currentX, state.currentY, state.currentZ);

        if (!state.hasSteps()) {
            clearPath();
        } else {
            for (int stepIndex = previousStepIndex; stepIndex < state.currentStepIndex; stepIndex++) {
                retiredDuration += state.steps.get(stepIndex).maximumDurationTicks();
            }
        }
    }

    private double skipOptionalStepsForUpperBound() {
        double optionalDuration = 0;
        double segmentStartProgress = retiredDuration;

        for (int stepIndex = state.currentStepIndex; stepIndex < state.steps.size(); stepIndex++) {
            SteppedInterpolationState.Step step = state.steps.get(stepIndex);
            optionalDuration += step.optionalDurationTicks();

            // For the upper bound, assume the client ignored this duplicate and skip it
            // The lower bound still allows it to take the full interpolation interval
            if (step.optionalDurationTicks() != 0 && segmentStartProgress >= upperBoundSkippedThrough && progressRange.maximumProgress >= segmentStartProgress) {
                progressRange.maximumProgress += step.optionalDurationTicks();
                upperBoundSkippedThrough = segmentStartProgress + step.maximumDurationTicks();
            }

            segmentStartProgress += step.maximumDurationTicks();
        }

        return optionalDuration;
    }

    private void enableProgressBounds() {
        if (hasUncertainty) {
            return;
        }

        hasUncertainty = true;
        progressRange.reset();
        if (!state.hasSteps()) {
            return;
        }

        // We were tracking ticks within the current step, but the bounds count from the start
        // of the whole path, so add the finished steps and keep any float rounding error
        double initialProgress = retiredDuration + state.nextSampleTicks;
        progressRange.minimumProgress = initialProgress;
        progressRange.maximumProgress = initialProgress;
        progressRange.minimumSpeed = state.interpolationSpeed;
        progressRange.maximumSpeed = state.interpolationSpeed;

        double optionalDuration = 0;
        for (int stepIndex = state.currentStepIndex; stepIndex < state.steps.size(); stepIndex++) {
            optionalDuration += state.steps.get(stepIndex).optionalDurationTicks();
        }

        progressRange.roundingError = Math.abs(state.availableDuration - progressRange.minimumProgress + 1 - optionalDuration - state.remainingTicks);
        SteppedInterpolationUtils.setPointBounds(segmentStartBounds, state.segmentStartX, state.segmentStartY, state.segmentStartZ);
    }

    private void samplePositionBounds(double minimumProgress, double maximumProgress) {
        SteppedInterpolationUtils.clearBounds(positionBounds);
        double segmentStartProgress = retiredDuration;
        SimpleCollisionBox startBounds = segmentStartBounds;

        if (minimumProgress <= retiredDuration) {
            positionBounds.encompass(startBounds);
        }

        // The entity can change direction between the lowest and highest possible progress
        // Check each step in that range, otherwise we'd miss positions around those turns
        for (int stepIndex = state.currentStepIndex; stepIndex < state.steps.size(); stepIndex++) {
            SteppedInterpolationState.Step step = state.steps.get(stepIndex);
            SimpleCollisionBox endBounds = step.positionBounds();
            int durationTicks = step.maximumDurationTicks();

            if (segmentStartProgress + durationTicks >= minimumProgress && segmentStartProgress <= maximumProgress) {
                float minimumSegmentProgress = SteppedInterpolationUtils.segmentProgress(minimumProgress, segmentStartProgress, durationTicks);
                float maximumSegmentProgress = SteppedInterpolationUtils.segmentProgress(maximumProgress, segmentStartProgress, durationTicks);

                SteppedInterpolationUtils.encompassInterpolatedBounds(positionBounds, startBounds, endBounds, minimumSegmentProgress);
                SteppedInterpolationUtils.encompassInterpolatedBounds(positionBounds, startBounds, endBounds, maximumSegmentProgress);
            }

            segmentStartProgress += durationTicks;
            startBounds = endBounds;
            if (segmentStartProgress > maximumProgress) {
                break;
            }
        }
    }

    private void retireCompletedSteps(double minimumProgress) {
        while (state.hasSteps()) {
            SteppedInterpolationState.Step step = state.steps.get(state.currentStepIndex);
            if (step.transaction() > acknowledgedTransaction || retiredDuration + step.maximumDurationTicks() > minimumProgress) {
                break;
            }

            retiredDuration += step.maximumDurationTicks();
            SteppedInterpolationUtils.copyBounds(step.positionBounds(), segmentStartBounds);
            state.currentStepIndex++;
        }
    }

    private void finishInterpolation() {
        SteppedInterpolationUtils.copyBounds(lastStep().positionBounds(), positionBounds);

        state.snap(state.targetPosition, state.targetYaw, state.targetPitch);
        state.remainingTicks = 0;
        state.interpolationSpeed = 1;

        clearPath();
        hasUncertainty = !SteppedInterpolationUtils.isPoint(positionBounds);
    }

    private SteppedInterpolationState.Step lastStep() {
        return state.steps.get(state.steps.size() - 1);
    }

    private void clearPath() {
        state.steps.clear();
        state.currentStepIndex = 0;
        retiredDuration = 0;
        state.availableDuration = 0;
        confirmedDuration = 0;
        upperBoundSkippedThrough = 0;
        progressRange.reset();
    }

}
