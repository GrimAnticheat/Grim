package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.data.interpolation.EntityInterpolation;
import ac.grim.grimac.utils.data.interpolation.stepped.SteppedInterpolationUtils;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import com.github.retrooper.packetevents.protocol.vector.positionpath.SteppedPositionPath;
import com.github.retrooper.packetevents.util.Vector3d;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;

import static ac.grim.grimac.utils.data.interpolation.stepped.v26_4.InterpolationBucketTable.*;
import static ac.grim.grimac.utils.data.interpolation.stepped.v26_4.InterpolationGeometry.*;


/**
 * {@code O(P)} 1D track-interval model of vanilla 26.4 {@code SteppedInterpolationHandler}.
 *
 * <p>Between {@code startImmediately} restarts, all arrival histories traverse the same deterministic
 * 1D polyline {@code P(w)} parameterized by cumulative step weight {@code w}. On each tick,
 * {@code advance(ticks)} applies the monotone affine map
 * {@code w' = w + (ticks / remainingTicks) * (W_k - w)}, so reachable progress in each
 * {@code (deliveredThrough = k, remainingTicks = r)} bucket is tracked by scalar intervals
 * {@code [wMin, wMax]} (remaining-weight cursor) and {@code [posMin, posMax]} (track position),
 * widened by peak-weight float32 rounding margins. Active snaps use a shift-invariant relative
 * step-offset hull ({@code (S + delta) - (p + delta) == S - p}) that expires once a subsequent
 * positional move completes.
 */
public final class SteppedEntityInterpolationV26_4 implements EntityInterpolation {

    private static final double SNAP_DISTANCE_SQUARED = 4096.0;

    final int updateInterval;
    final int interpolationTicks;
    // Per-segment float32 lerp margin: covers up to interpolationTicks partial a = adv / weight divisions
    final double lerpEps;
    // Player.tick clamps X and Z after interpolating
    final boolean clampToWorldLimit;

    final InterpolationSegmentTrack track;

    // Pending movements (0..pendingCount-1) and deterministic prefix metadata (0..pendingCount)
    int pendingCount;
    int deliveredPendingCount;
    int pendingPositionSyncCount;
    boolean pendingSnapDeliveryDirty;
    int[] movTransaction = new int[8];
    boolean[] movHasPos = new boolean[8];
    boolean[] movStartImmediately = new boolean[8];
    boolean[] movPositionSync = new boolean[8];
    boolean[] movIsDuplicate = new boolean[8];
    boolean[] movMayBeDuplicate = new boolean[8];
    boolean[] movAmbiguousSteppedOrLinear = new boolean[8];
    double[] movEndX = new double[8];
    double[] movEndY = new double[8];
    double[] movEndZ = new double[8];
    boolean[] movHasYaw = new boolean[8];
    boolean[] movHasPitch = new boolean[8];
    float[] movYaw = new float[8];
    float[] movPitch = new float[8];
    int[] movSegStart = new int[8];
    int[] movSegEnd = new int[8];
    double[] movTotalWeight = new double[8];

    double[] prefixEndW = new double[9];
    int[] prefixEpochSeg = new int[9];
    int[] prefixSegEnd = new int[9];
    double[] prefixPointX = new double[9];
    double[] prefixPointY = new double[9];
    double[] prefixPointZ = new double[9];
    SimpleCollisionBox[] prefixEndBox = new SimpleCollisionBox[9];
    double[] prefixTargetX = new double[9];
    double[] prefixTargetY = new double[9];
    double[] prefixTargetZ = new double[9];
    SimpleCollisionBox[] prefixTargetBox = new SimpleCollisionBox[9];
    SimpleCollisionBox[] prefixPreSnapTargetBox = new SimpleCollisionBox[9];
    float[] prefixYaw = new float[9];
    float[] prefixPitch = new float[9];
    boolean[] prefixRotUncertain = new boolean[9];
    float[] prefixPreSnapYaw = new float[9];
    float[] prefixPreSnapPitch = new float[9];
    boolean[] prefixPreSnapRotUncertain = new boolean[9];
    boolean[] prefixPosUlpDrift = new boolean[9];
    boolean[] prefixHasActiveSnap = new boolean[9];

    InterpolationBucketTable curr = new InterpolationBucketTable();
    InterpolationBucketTable next = new InterpolationBucketTable();

    // Conservative O(1) hull of all active positions/targets so non-snapping positionSyncs skip segment scans
    double trackMinX;
    double trackMinY;
    double trackMinZ;
    double trackMaxX;
    double trackMaxY;
    double trackMaxZ;

    // Reusable scratch buffers for steady-state linear/stepped sampling and ticking

    // Reusable scratch buffers for steady-state linear/stepped sampling and ticking
    int[] destClockSlot = new int[8];
    final SimpleCollisionBox scratchBox = new SimpleCollisionBox(0, 0, 0, 0, 0, 0, false);
    final SimpleCollisionBox scratchBox2 = new SimpleCollisionBox(0, 0, 0, 0, 0, 0, false);
    final SimpleCollisionBox scratchBox3 = new SimpleCollisionBox(0, 0, 0, 0, 0, 0, false);
    final SimpleCollisionBox scratchBox4 = new SimpleCollisionBox(0, 0, 0, 0, 0, 0, false);

    boolean hasOutOfLimitCoords;
    // Maximum peak remaining weight seen since the last guaranteed idle cancel(); bounds 1-ULP float32 leftover steps carried across consecutive moves
    double carryPeakWeight;
    final SimpleCollisionBox cachedPosition = new SimpleCollisionBox(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false);
    boolean positionCacheValid;

    public SteppedEntityInterpolationV26_4(int updateInterval, int interpolationTicks, boolean clampToWorldLimit, SimpleCollisionBox position) {
        if (updateInterval <= 0 || interpolationTicks <= 0) {
            throw new IllegalArgumentException("Interpolation intervals must be positive");
        }

        this.updateInterval = updateInterval;
        this.interpolationTicks = interpolationTicks;
        // Each tick on one step does up to 4 float32 rounding ops (a = adv / w, w -= adv, totalWeight -= adv, plus prior drift),
        // bounded by 0.5 ulp each -> <= 4 * ulp(1f) per tick across interpolationTicks + 4 * ulp(1f) endpoint margin.
        this.lerpEps = (4L * interpolationTicks + 4L) * (double) Math.ulp(1.0F);
        this.clampToWorldLimit = clampToWorldLimit;
        this.track = new InterpolationSegmentTrack(this.lerpEps);
        resetState(position, 0.0, 0.0, 0.0, null, 0.0F, 0.0F);
    }

    @Override

    public void initializeRotation(float yaw, float pitch) {
        for (int k = 0; k <= pendingCount; k++) {
            prefixYaw[k] = yaw;
            prefixPitch[k] = pitch;
        }
    }

    @Override
    public void begin(@Nullable PositionPath path, boolean relative, boolean hasPos, double packetX, double packetY, double packetZ, @Nullable Float yaw, @Nullable Float pitch, boolean positionSync, int transaction) {
        begin(path, relative, hasPos, packetX, packetY, packetZ, yaw, pitch, positionSync, transaction, path instanceof SteppedPositionPath stepped && stepped.isStartImmediately());
    }

    void begin(@Nullable PositionPath path, boolean relative, boolean hasPos, double packetX, double packetY, double packetZ, @Nullable Float yaw, @Nullable Float pitch, boolean positionSync, int transaction, boolean startImmediately) {
        if (pendingSnapDeliveryDirty) {
            InterpolationDelivery.deliverPrefixes(this);
            pendingSnapDeliveryDirty = false;
        }

        int m = pendingCount;
        int kPrev = m;
        int k = m + 1;
        ensureMovementCapacity(k);

        double prevEndW = prefixEndW[kPrev];
        double prevPX = prefixPointX[kPrev];
        double prevPY = prefixPointY[kPrev];
        double prevPZ = prefixPointZ[kPrev];
        SimpleCollisionBox prevEndBox = prefixEndBox[kPrev];
        double prevTX = prefixTargetX[kPrev];
        double prevTY = prefixTargetY[kPrev];
        double prevTZ = prefixTargetZ[kPrev];
        SimpleCollisionBox prevTargetBox = prefixTargetBox[kPrev];
        float prevYaw = prefixYaw[kPrev];
        float prevPitch = prefixPitch[kPrev];
        boolean prevRotUncertain = prefixRotUncertain[kPrev];
        boolean prevPosUlpDrift = prefixPosUlpDrift[kPrev];

        float newYaw = yaw == null ? prevYaw : yaw;
        float newPitch = pitch == null ? prevPitch : pitch;
        boolean sameRot = newYaw == prevYaw && newPitch == prevPitch;

        movTransaction[m] = transaction;
        movHasPos[m] = path != null;
        movPositionSync[m] = positionSync;
        movAmbiguousSteppedOrLinear[m] = false;
        movHasYaw[m] = yaw != null;
        movHasPitch[m] = pitch != null;
        movYaw[m] = newYaw;
        movPitch[m] = newPitch;

        boolean triggerEagerSnapDelivery = false;
        if (path == null) {
            boolean isDup = sameRot && !prevRotUncertain;
            boolean mayDup = prevRotUncertain;
            movStartImmediately[m] = false;
            movIsDuplicate[m] = isDup;
            movMayBeDuplicate[m] = mayDup;
            movEndX[m] = prevPX;
            movEndY[m] = prevPY;
            movEndZ[m] = prevPZ;

            int segStart = track.segTail;
            int totalW = 0;
            // Rotation-only while idle targets entity.position() (prevP / prevEndBox), NOT prevTargetBox
            // (which after an idle >64-block snap holds hull(E, T_old) only for same-position/target-snap checks).
            // Active pending-snap buckets resolve interpolationData.position() per-bucket in deliverMovement.
            SimpleCollisionBox rotBox = prevEndBox == null ? null : prevEndBox.copy();
            if (rotBox != null) {
                rotBox.encompass(prevPX, prevPY, prevPZ);
            }
            if (!isDup) {
                SimpleCollisionBox fromCopy = rotBox == null ? null : rotBox.copy();
                SimpleCollisionBox toCopy = rotBox == null ? null : rotBox.copy();
                track.appendSegment(prevEndW, updateInterval, prevPX, prevPY, prevPZ, prevPX, prevPY, prevPZ, fromCopy, toCopy);
                totalW = updateInterval;
            }
            movSegStart[m] = segStart;
            movSegEnd[m] = track.segTail;
            movTotalWeight[m] = totalW;

            prefixEndW[k] = prevEndW + totalW;
            prefixEpochSeg[k] = prefixEpochSeg[kPrev];
            prefixSegEnd[k] = track.segTail;
            prefixPointX[k] = prevPX;
            prefixPointY[k] = prevPY;
            prefixPointZ[k] = prevPZ;
            prefixEndBox[k] = rotBox == null ? null : rotBox.copy();
            // Keep prevTargetBox on prefixTargetBox for same-position/target-snap checks only (never into rotBox/prefixEndBox).
            prefixTargetX[k] = prevPX;
            prefixTargetY[k] = prevPY;
            prefixTargetZ[k] = prevPZ;
            SimpleCollisionBox nextTargetBox = prevTargetBox != null ? prevTargetBox.copy() : (rotBox == null ? null : rotBox.copy());
            if (nextTargetBox != null) {
                nextTargetBox.encompass(prevPX, prevPY, prevPZ);
                if (rotBox != null) {
                    nextTargetBox.encompass(rotBox);
                }
            }
            prefixTargetBox[k] = nextTargetBox;
            prefixPreSnapTargetBox[k] = prefixPreSnapTargetBox[kPrev] == null ? null : prefixPreSnapTargetBox[kPrev].copy();
            prefixYaw[k] = newYaw;
            prefixPitch[k] = newPitch;
            // Explicit (yaw, pitch) pins interpolationData rotation on both accepted and ignored-duplicate branches
            // unless an active snap can still shift rotation via addRotation.
            prefixRotUncertain[k] = yaw == null || pitch == null || prefixHasActiveSnap[kPrev];
            prefixPreSnapYaw[k] = prefixPreSnapYaw[kPrev];
            prefixPreSnapPitch[k] = prefixPreSnapPitch[kPrev];
            prefixPreSnapRotUncertain[k] = prefixPreSnapRotUncertain[kPrev];
            prefixPosUlpDrift[k] = true;
            prefixHasActiveSnap[k] = prefixHasActiveSnap[kPrev];
        } else {
            Vector3d end = path.getEndPosition();
            double ex = end.x;
            double ey = end.y;
            double ez = end.z;
            checkWorldLimit(ex, ez);
            if (positionSync && track.maxDistanceSquaredTrackHull(ex, ey, ez) > SNAP_DISTANCE_SQUARED) {
                triggerEagerSnapDelivery = true;
            }
            track.encompassTrackHull(ex, ey, ez);

            boolean exactSamePos;
            boolean maySamePos;
            if (prevTargetBox == null) {
                boolean sameEndPoint = Double.compare(ex, prevTX) == 0
                        && Double.compare(ey, prevTY) == 0
                        && Double.compare(ez, prevTZ) == 0;
                exactSamePos = sameEndPoint && !prevPosUlpDrift;
                maySamePos = sameEndPoint;
            } else {
                exactSamePos = !prevPosUlpDrift
                        && SteppedInterpolationUtils.isPoint(prevTargetBox)
                        && Double.compare(ex, prevTargetBox.minX) == 0
                        && Double.compare(ey, prevTargetBox.minY) == 0
                        && Double.compare(ez, prevTargetBox.minZ) == 0;
                maySamePos = containsPoint(prevTargetBox, ex, ey, ez);
            }
            if (clampToWorldLimit && hasOutOfLimitCoords) {
                // World-border clamping shifts interpolationData.position() at tick time, so a delayed packet
                // with the same raw endpoint may fail vanilla's duplicate/same-pos check at arrival time.
                exactSamePos = false;
            }

            boolean isDup = exactSamePos && sameRot && !prevRotUncertain;
            boolean mayDup = !isDup && maySamePos && (sameRot || prevRotUncertain);
            // Idle (r == 0) always accepts even an exact duplicate against interpolationData.position() and interpolates
            // from entity.position() (prevP / prevEndBox) to endPos — e.g. fresh entity spawned away from (0,0,0) moving to (0,0,0).
            boolean idleDupNeedsSegment = isDup && (prevEndBox != null
                    || Double.compare(prevPX, ex) != 0
                    || Double.compare(prevPY, ey) != 0
                    || Double.compare(prevPZ, ez) != 0);

            movStartImmediately[m] = startImmediately;
            movIsDuplicate[m] = isDup;
            movMayBeDuplicate[m] = mayDup;
            movEndX[m] = ex;
            movEndY[m] = ey;
            movEndZ[m] = ez;

            int segStart = track.segTail;
            double totalW = 0.0;
            if (!isDup || idleDupNeedsSegment) {
                if (path instanceof SteppedPositionPath steppedPath && !exactSamePos) {
                    List<SteppedPositionPath.Step> steps = steppedPath.getSteps();
                    int stepCount = steps.size();
                    double cumW = prevEndW;
                    double fx = prevPX;
                    double fy = prevPY;
                    double fz = prevPZ;
                    for (int i = 0; i < stepCount; i++) {
                        SteppedPositionPath.Step step = steps.get(i);
                        double sx = step.x();
                        double sy = step.y();
                        double sz = step.z();
                        checkWorldLimit(sx, sz);
                        int w = Math.max(1, step.tickOffset());
                        // Leave segFromBox null for startImmediately until deliverMovement fills a finite box
                        SimpleCollisionBox fromBox = (i == 0 && !startImmediately && prevEndBox != null) ? prevEndBox.copy() : null;
                        track.appendSegment(cumW, w, fx, fy, fz, sx, sy, sz, fromBox, null);
                        cumW += w;
                        totalW += w;
                        fx = sx;
                        fy = sy;
                        fz = sz;
                    }
                    if (maySamePos) {
                        movAmbiguousSteppedOrLinear[m] = true;
                    }
                } else {
                    SimpleCollisionBox fromBox = (!startImmediately && prevEndBox != null) ? prevEndBox.copy() : null;
                    track.appendSegment(prevEndW, updateInterval, prevPX, prevPY, prevPZ, ex, ey, ez, fromBox, null);
                    totalW = updateInterval;
                }
            }

            movSegStart[m] = segStart;
            movSegEnd[m] = track.segTail;
            movTotalWeight[m] = totalW;

            prefixEndW[k] = prevEndW + totalW;
            prefixEpochSeg[k] = (!isDup && !mayDup && !positionSync && startImmediately) ? segStart : prefixEpochSeg[kPrev];
            prefixSegEnd[k] = track.segTail;
            prefixPointX[k] = ex;
            prefixPointY[k] = ey;
            prefixPointZ[k] = ez;
            prefixEndBox[k] = null;
            prefixTargetX[k] = ex;
            prefixTargetY[k] = ey;
            prefixTargetZ[k] = ez;
            prefixTargetBox[k] = null;
            prefixPreSnapTargetBox[k] = null;
            prefixYaw[k] = newYaw;
            prefixPitch[k] = newPitch;
            // Position-only packets when idle read entity.getYRot()/getXRot(), which may wrap modulo 360 or clamp.
            // A snapping positionSync shifts interpolationData rotation on the next tick via adjustInterpolationTargetFromDeltas.
            prefixRotUncertain[k] = yaw == null || pitch == null || triggerEagerSnapDelivery || (prevRotUncertain && (isDup || mayDup));
            prefixPreSnapYaw[k] = newYaw;
            prefixPreSnapPitch[k] = newPitch;
            prefixPreSnapRotUncertain[k] = true;
            prefixPosUlpDrift[k] = false;
            prefixHasActiveSnap[k] = false;
            if (positionSync) {
                pendingPositionSyncCount++;
            }
        }

        pendingCount = k;
        curr.growPrefixes(pendingCount + 1);

        if (triggerEagerSnapDelivery) {
            positionCacheValid = false;
            InterpolationDelivery.deliverPrefixes(this);
        }
    }

    @Override
    public void confirm(int transaction) {
        int count = 0;
        while (count < pendingCount && movTransaction[count] <= transaction) {
            count++;
        }
        if (count == 0) {
            return;
        }

        for (int m = deliveredPendingCount; m < count; m++) {
            InterpolationDelivery.deliverMovement(this, m);
        }
        for (int m = 0; m < count; m++) {
            if (movPositionSync[m] && movHasPos[m]) {
                pendingPositionSyncCount--;
            }
        }

        int remaining = pendingCount - count;
        curr.shiftPrefixesDown(count, remaining + 1);
        shiftPendingDown(count, remaining);
        pendingCount = remaining;
        deliveredPendingCount = Math.max(0, deliveredPendingCount - count);
        positionCacheValid = false;
        if (pendingSnapDeliveryDirty) {
            pendingSnapDeliveryDirty = hasPotentialPendingSnap();
        }
        retireCompletedSegments();
    }

    @Override
    public boolean tick(boolean tickingReliably) {
        if (!tickingReliably) {
            return tickUncertain();
        }

        if (isCompletelyIdle()) {
            carryPeakWeight = 0.0;
            return false;
        }

        InterpolationDelivery.deliverPrefixes(this);
        pendingSnapDeliveryDirty = false;
        positionCacheValid = false;

        final float ticks = 1.0F;
        int prefixes = pendingCount + 1;
        int clockCount = curr.clockCount;

        next.clear(prefixes);
        if (destClockSlot.length < clockCount) {
            destClockSlot = new int[Math.max(clockCount, destClockSlot.length * 2)];
        }
        destClockSlot[0] = 0;
        for (int c = 1; c < clockCount; c++) {
            float r = curr.clockTicks[c];
            float nextR = r - ticks;
            destClockSlot[c] = nextR <= 0.0F ? 0 : next.findOrAddClockSlot(nextR);
        }

        int currStride = curr.stride;
        double[] cWMin = curr.wMin;
        double[] cWMax = curr.wMax;
        double[] cPosMin = curr.posMin;
        double[] cPosMax = curr.posMax;
        double[] cNonPauseWMin = curr.nonPauseWMin;
        double[] cPauseFloor = curr.pauseFloor;
        float[] cMayActiveTicks = curr.mayActiveTicks;
        byte[] cDecoupledKind = curr.decoupledKind;
        SimpleCollisionBox[] cExtra = curr.extraBounds;
        SimpleCollisionBox[] cRel = curr.extraRelBounds;
        SimpleCollisionBox[] cTerminal = curr.extraTerminalBounds;
        byte[] cExtraMode = curr.extraMode;
        double[] cExtraEndW = curr.extraEndW;
        boolean[] cReplace = curr.replaceWithExtra;
        SimpleCollisionBox[] cStartBox = curr.startBox;
        int[] cStartSeg = curr.startSeg;
        boolean[] cStartContracted = curr.startContracted;

        boolean anyActiveBucket = false;
        double maxActivePeakW = 0.0;

        for (int k = 0; k < prefixes; k++) {
            double targetW = prefixEndW[k];
            int minSeg = Math.max(track.segHead, prefixEpochSeg[k]);
            int epochSegs = Math.max(0, prefixSegEnd[k] - minSeg);
            double epochStartW = minSeg < track.segTail ? track.segCumStart[minSeg] : targetW;
            double epochPeakW = Math.max(0.0, targetW - epochStartW);
            int rowBase = k * currStride;
            for (int c = 0; c < clockCount; c++) {
                int slot = rowBase + c;
                double wMin = cWMin[slot];
                if (wMin == Double.POSITIVE_INFINITY) {
                    continue;
                }
                double wMax = cWMax[slot];
                double posMin = cPosMin[slot];
                double posMax = cPosMax[slot];
                double nonPauseWMin = cNonPauseWMin[slot];
                double pauseFloor = cPauseFloor[slot];
                float mayActiveTicks = c == 0 ? cMayActiveTicks[slot] : 0.0F;
                byte decoupledKind = cDecoupledKind[slot];
                boolean decoupled = decoupledKind != DECOUPLED_NONE;
                SimpleCollisionBox extra = cExtra == null ? null : cExtra[slot];
                SimpleCollisionBox rel = cRel == null ? null : cRel[slot];
                SimpleCollisionBox extraTerminal = cTerminal == null ? null : cTerminal[slot];
                byte extraMode = cExtraMode == null ? EXTRA_NONE : cExtraMode[slot];
                double extraEndW = cExtraEndW == null ? Double.NEGATIVE_INFINITY : cExtraEndW[slot];
                boolean replace = cReplace != null && cReplace[slot];
                SimpleCollisionBox sBox = cStartBox == null ? null : cStartBox[slot];
                int sSeg = cStartSeg == null ? -1 : cStartSeg[slot];
                boolean sContracted = cStartContracted != null && cStartContracted[slot];

                if (c == 0) {
                    if (mayActiveTicks <= 0.0F) {
                        // Idle tick calls cancel() in vanilla, clearing any 1-ULP leftover step in remainingSteps
                        if (extraMode == EXTRA_SNAP_PENDING) {
                            next.include(k, 0, targetW, targetW, targetW, targetW, 0.0F, DECOUPLED_NONE, null, null, null, EXTRA_NONE, Double.NEGATIVE_INFINITY, false, false);
                        } else {
                            byte idleMode = extraMode == EXTRA_SHIFTED_AND_PENDING ? EXTRA_SHIFTED : extraMode;
                            next.include(k, 0, targetW, targetW, posMin, posMax, 0.0F, posMin < targetW ? decoupledKind : DECOUPLED_NONE, extra, rel, null, extraTerminal, idleMode, extraEndW, replace, true);
                            if (sBox != null && sSeg >= track.segHead && posMin < track.segCumStart[sSeg] + track.segWeight[sSeg]) {
                                InterpolationDelivery.includeStartBox(this, next, k, 0, sBox, sSeg, sContracted, true);
                            }
                        }
                    } else {
                        anyActiveBucket = true;
                        float nextActiveTicks = mayActiveTicks - ticks;
                        if (nextActiveTicks <= 0.0F) {
                            nextActiveTicks = 0.0F;
                        }
                        byte nextMode = isPendingSnap(extraMode) ? EXTRA_SHIFTED : extraMode;
                        next.includeWithPause(k, 0, wMin, wMax, posMin, posMax, nonPauseWMin, pauseFloor, nextActiveTicks, decoupledKind, extra, rel, null, extraTerminal, nextMode, extraEndW, replace, true);
                        if (sBox != null && sSeg >= track.segHead && posMin < track.segCumStart[sSeg] + track.segWeight[sSeg]) {
                            InterpolationDelivery.includeStartBox(this, next, k, 0, sBox, sSeg, sContracted, true);
                        }
                    }
                    if (clampToWorldLimit && hasOutOfLimitCoords) {
                        InterpolationSnapHandler.clampBucketReliable(this, next, k, 0);
                    }
                    continue;
                }

                anyActiveBucket = true;

                // On tick, any pending active snap runs adjustInterpolationTargetFromDeltas -> EXTRA_SHIFTED.
                // Branch A (noCollision == true) is in extra (shiftedBox = end + rel);
                // Branch B (noCollision == false) stays on the unshifted track [posMin, posMax] (if decoupled),
                // or in pendingUnshifted (if the pre-snap bucket was already replaced by an earlier extra).
                if (isPendingSnap(extraMode)) {
                    extraMode = EXTRA_SHIFTED;
                    SimpleCollisionBox pendUnshifted = curr.extraPendingUnshifted == null ? null : curr.extraPendingUnshifted[slot];
                    if (pendUnshifted != null) {
                        extra = mergePendingUnshifted(extra, pendUnshifted);
                    }
                    if (decoupled) {
                        replace = false;
                    }
                }

                float r = curr.clockTicks[c];
                int destC = destClockSlot[c];
                double remMax = targetW - wMin;
                double remMin = targetW - wMax;
                double peakW = Math.max(Math.max(remMax, epochPeakW), carryPeakWeight);
                if (peakW > maxActivePeakW) {
                    maxActivePeakW = peakW;
                }
                boolean shiftedSnapReplace = extra != null && extraMode == EXTRA_SHIFTED && replace && extraEndW >= targetW;

                if (remMax <= 0.0 && !shiftedSnapReplace) {
                    double finPosMin = decoupled ? Math.min(targetW, posMin) : targetW;
                    double finPosMax = decoupled ? Math.min(targetW, posMax) : targetW;
                    includeFinishedBucket(next, k, targetW, targetW, finPosMin, finPosMax, 0.0, decoupledKind, null, -1, false, extra, rel, extraTerminal, extraMode, extraEndW, replace, true);
                    if (clampToWorldLimit && hasOutOfLimitCoords) {
                        InterpolationSnapHandler.clampBucketReliable(this, next, k, 0);
                    }
                } else if (ticks >= r) {
                    double err = computeAdvanceError(remMax, peakW, ticks, r, epochSegs);
                    boolean strictOvershoot = ticks > r && (double) (ticks - r) * Math.max(0.0, remMax) > (double) r * err;
                    if (strictOvershoot) {
                        double finPosMin = decoupled ? Math.min(targetW, posMin + Math.max(0.0, remMin)) : targetW;
                        double finPosMax = decoupled ? Math.min(targetW, posMax + Math.max(0.0, remMax)) : targetW;
                        includeFinishedBucket(next, k, targetW, targetW, finPosMin, finPosMax, 0.0, decoupledKind, null, -1, false, extra, rel, extraTerminal, extraMode, extraEndW, replace, true);
                    } else {
                        double nwMin = Math.max(wMin, targetW - err);
                        double nPosMin;
                        double nPosMax;
                        if (!decoupled) {
                            nPosMin = Math.max(posMin, nwMin);
                            nPosMax = targetW;
                        } else {
                            double advMin = Math.max(0.0, Math.max(0.0, remMin) - err);
                            nPosMin = Math.max(posMin, Math.min(targetW, Math.min(nwMin, posMin + advMin)));
                            nPosMax = Math.min(targetW, Math.max(posMax, posMax + Math.max(0.0, remMax)));
                        }
                        SimpleCollisionBox keepSBox = null;
                        int keepSSeg = -1;
                        if (sBox != null && sSeg >= track.segHead && nPosMin < track.segCumStart[sSeg] + track.segWeight[sSeg]) {
                            keepSSeg = sSeg;
                            double segStart = track.segCumStart[sSeg];
                            double segEnd = segStart + track.segWeight[sSeg];
                            double fMin;
                            if (!(clampToWorldLimit && hasOutOfLimitCoords)) {
                                if (!decoupled) {
                                    double margin = 4.0 * Math.ulp(1.0F) + lerpEps + err / track.segWeight[sSeg];
                                    if (wMin < segStart) {
                                        fMin = nwMin <= segStart
                                                ? 0.0
                                                : Math.max(0.0, Math.min(1.0, (nwMin - segStart) / track.segWeight[sSeg] - margin));
                                    } else {
                                        fMin = Math.max(0.0, 1.0 - margin);
                                    }
                                } else if (nPosMin > posMin && posMin >= segStart) {
                                    // Decoupled bucket advancing within sSeg: any p in [posMin, segEnd] has remaining weight
                                    // (segEnd - p) <= (segEnd - posMin), so advance >= (nPosMin - posMin) contracts sBox by
                                    // at least (nPosMin - posMin) / (segEnd - posMin) minus float32 rounding/drift margin.
                                    double remSeg = segEnd - posMin;
                                    double margin = remSeg <= 0.0 ? 0.0 : (4.0 * Math.ulp(1.0F) + lerpEps + err / remSeg);
                                    fMin = remSeg <= 0.0
                                            ? 1.0
                                            : Math.max(0.0, Math.min(1.0, (nPosMin - posMin) / remSeg - margin));
                                } else {
                                    fMin = 0.0;
                                }
                            } else {
                                fMin = 0.0;
                            }
                            keepSBox = track.contractStartBox(sSeg, sBox, fMin, 1.0);
                        }
                        includeFinishedBucket(next, k, nwMin, targetW, nPosMin, nPosMax, err, decoupledKind, keepSBox, keepSSeg, keepSBox != null, extra, rel, extraTerminal, extraMode, extraEndW, replace, true);
                    }
                    if (clampToWorldLimit && hasOutOfLimitCoords) {
                        InterpolationSnapHandler.clampBucketReliable(this, next, k, 0);
                    }
                } else {
                    double alpha = (double) ticks / (double) r;
                    double err = computeAdvanceError(remMax, peakW, ticks, r, epochSegs);
                    double nwMin = Math.max(wMin, Math.min(targetW, wMin + alpha * remMax - err));
                    double nwMax = Math.min(targetW, wMax + alpha * remMin + err);
                    double nPosMin;
                    double nPosMax;
                    double nextNonPauseWMin;
                    double nextPauseFloor;
                    if (!decoupled) {
                        // Coupled 1D bucket: separate normal (w == pos) and stationary-pause (w < pauseFloor) sub-ranges
                        // so a stationary pause behind w never pulls a normal trajectory backwards on the track.
                        nPosMax = Math.max(posMax, nwMax);
                        if (pauseFloor == Double.POSITIVE_INFINITY) {
                            nPosMin = Math.max(posMin, nwMin);
                            nextNonPauseWMin = nPosMin;
                            nextPauseFloor = Double.POSITIVE_INFINITY;
                        } else {
                            double normalPosMin = nonPauseWMin == Double.POSITIVE_INFINITY
                                    ? Double.POSITIVE_INFINITY
                                    : Math.max(nonPauseWMin, Math.min(targetW, nonPauseWMin + alpha * Math.max(0.0, targetW - nonPauseWMin) - err));
                            double pausedPosMin = Math.max(pauseFloor, nwMin);
                            nPosMin = Math.max(posMin, Math.min(normalPosMin, pausedPosMin));
                            if (nwMin >= pauseFloor) {
                                nextNonPauseWMin = nPosMin;
                                nextPauseFloor = Double.POSITIVE_INFINITY;
                            } else {
                                nextPauseFloor = pauseFloor;
                                nextNonPauseWMin = nwMax >= pauseFloor ? Math.min(normalPosMin, pauseFloor) : normalPosMin;
                            }
                        }
                    } else {
                        // Decoupled bucket (ambiguous stepped/linear weight shift or unshifted active-snap branch):
                        // advance pos independently by the minimum and maximum possible advanceByWeight.
                        double advMin = Math.max(0.0, alpha * Math.max(0.0, remMin) - err);
                        double advMax = alpha * Math.max(0.0, remMax) + err;
                        nPosMin = Math.max(posMin, Math.min(targetW, Math.min(nwMin, posMin + advMin)));
                        nPosMax = Math.min(targetW, Math.max(posMax, posMax + advMax));
                        nextNonPauseWMin = nwMin;
                        nextPauseFloor = Double.POSITIVE_INFINITY;
                    }

                    boolean willAlsoFinish = nwMax >= targetW && !shiftedSnapReplace;
                    SimpleCollisionBox advExtra = extra;
                    SimpleCollisionBox advRel = rel;
                    SimpleCollisionBox advTerminal = extraTerminal;
                    byte advMode = extraMode;
                    double advEndW = extraEndW;
                    boolean advReplace = replace;
                    byte advDecoupledKind = decoupledKind;
                    boolean advOwned = !willAlsoFinish;
                    if (advExtra != null && Math.min(nwMin, nPosMin) >= advEndW && !(advMode == EXTRA_SHIFTED && advEndW >= targetW)) {
                        advExtra = null;
                        advRel = null;
                        advTerminal = null;
                        advMode = EXTRA_NONE;
                        advEndW = Double.NEGATIVE_INFINITY;
                        advReplace = false;
                        if (advDecoupledKind == DECOUPLED_SNAP && posMin < wMin) {
                            nPosMin = nwMin;
                            nPosMax = Math.max(nPosMin, nwMax);
                            advDecoupledKind = DECOUPLED_NONE;
                            nextNonPauseWMin = nPosMin;
                            nextPauseFloor = Double.POSITIVE_INFINITY;
                        } else if ((advDecoupledKind & DECOUPLED_SNAP) != 0) {
                            nPosMax = Math.max(nPosMax, nwMax);
                            advDecoupledKind = (byte) (advDecoupledKind & ~DECOUPLED_SNAP);
                        }
                    } else if (advExtra != null && advMode == EXTRA_TO_TARGET && advEndW == targetW && !(clampToWorldLimit && hasOutOfLimitCoords)) {
                        // Single-step linear hull toward prefixPoint[k]: contracts toward E by a = (ticks * w / r) / w.
                        // Lower-bound a by subtracting float32 rounding on mul/div/div (4 * ulp(alpha)) plus float32 weight drift (lerpEps).
                        double aMin = Math.max(0.0, alpha - 4.0 * Math.ulp((float) alpha) - lerpEps);
                        double remain = 1.0 - aMin;
                        double ex = prefixPointX[k];
                        double ey = prefixPointY[k];
                        double ez = prefixPointZ[k];
                        SimpleCollisionBox contracted = new SimpleCollisionBox(
                                ex + remain * (advExtra.minX - ex),
                                ey + remain * (advExtra.minY - ey),
                                ez + remain * (advExtra.minZ - ez),
                                ex + remain * (advExtra.maxX - ex),
                                ey + remain * (advExtra.maxY - ey),
                                ez + remain * (advExtra.maxZ - ez),
                                false
                        );
                        contracted.encompass(ex, ey, ez);
                        expandDoubleUlp(contracted);
                        advExtra = contracted;
                        advOwned = true;
                        if (advReplace && nwMax > advEndW) {
                            advReplace = false;
                        }
                    } else if (advExtra != null && advReplace && nwMax > advEndW) {
                        advReplace = false;
                    }

                    next.includeWithPause(k, destC, nwMin, nwMax, nPosMin, nPosMax, nextNonPauseWMin, nextPauseFloor, 0.0F, advDecoupledKind, advExtra, advRel, null, advTerminal, advMode, advEndW, advReplace, advOwned);
                    if (sBox != null && sSeg >= track.segHead && nPosMin < track.segCumStart[sSeg] + track.segWeight[sSeg]) {
                        SimpleCollisionBox nextSBox;
                        if (!decoupled && !(clampToWorldLimit && hasOutOfLimitCoords)) {
                            double segStart = track.segCumStart[sSeg];
                            double segEnd = segStart + track.segWeight[sSeg];
                            double w0 = Math.max(segStart, posMin);
                            double remStepLo = segEnd - w0;
                            double fMin;
                            if (wMin < segStart) {
                                // A stationary pause or earlier segment precedes sSeg: trajectories may spend part or all
                                // of this tick before entering sSeg, so only contract by guaranteed overshoot past segStart.
                                double marginLo = 4.0 * Math.ulp((float) alpha) + lerpEps + err / track.segWeight[sSeg];
                                fMin = nwMin <= segStart
                                        ? 0.0
                                        : Math.max(0.0, Math.min(1.0, (nwMin - segStart) / track.segWeight[sSeg] - marginLo));
                            } else {
                                double marginLo = remStepLo <= 0.0 ? 0.0 : (4.0 * Math.ulp((float) alpha) + lerpEps + err / remStepLo);
                                fMin = remStepLo <= 0.0
                                        ? 1.0
                                        : Math.max(0.0, Math.min(1.0, alpha * ((targetW - w0) / remStepLo) - marginLo));
                            }
                            double fMax;
                            if (posMax >= segEnd || nPosMax >= segEnd) {
                                fMax = 1.0;
                            } else {
                                double w1 = Math.max(w0, posMax);
                                double remStepHi = segEnd - w1;
                                double marginHi = remStepHi <= 0.0 ? 0.0 : (4.0 * Math.ulp((float) alpha) + lerpEps + err / remStepHi);
                                double numMax = pauseFloor == Double.POSITIVE_INFINITY
                                        ? (targetW - w1)
                                        : (targetW - Math.min(wMin, w1));
                                fMax = remStepHi <= 0.0
                                        ? 1.0
                                        : Math.min(1.0, alpha * (numMax / remStepHi) + marginHi);
                            }
                            nextSBox = track.contractStartBox(sSeg, sBox, fMin, fMax);
                        } else {
                            nextSBox = track.contractStartBox(sSeg, sBox, 0.0, 1.0);
                        }
                        InterpolationDelivery.includeStartBox(this, next, k, destC, nextSBox, sSeg, true, true);
                    }
                    if (clampToWorldLimit && hasOutOfLimitCoords) {
                        InterpolationSnapHandler.clampBucketReliable(this, next, k, destC);
                    }
                    if (willAlsoFinish) {
                        double finPosMin = decoupled ? Math.min(targetW, posMin + Math.max(0.0, remMin)) : targetW;
                        double finPosMax = decoupled ? Math.min(targetW, posMax + Math.max(0.0, remMax)) : targetW;
                        includeFinishedBucket(next, k, targetW, targetW, finPosMin, finPosMax, 0.0, decoupledKind, null, -1, false, extra, rel, extraTerminal, extraMode, extraEndW, replace, false);
                        if (clampToWorldLimit && hasOutOfLimitCoords) {
                            InterpolationSnapHandler.clampBucketReliable(this, next, k, 0);
                        }
                    }
                }
            }
        }

        carryPeakWeight = anyActiveBucket ? Math.max(carryPeakWeight, maxActivePeakW) : 0.0;
        swapNext();
        deliveredPendingCount = 0;
        pendingSnapDeliveryDirty = hasPotentialPendingSnap();
        positionCacheValid = false;
        retireCompletedSegments();
        return true;
    }

    boolean isCompletelyIdle() {
        if (pendingCount != 0 || curr.clockCount != 1 || curr.mayActiveTicks[0] > 0.0F) {
            return false;
        }
        if (curr.extraMode != null && curr.extraMode[0] != EXTRA_NONE) {
            return false;
        }
        if (curr.startBox != null && curr.startBox[0] != null) {
            return false;
        }
        if (clampToWorldLimit && hasOutOfLimitCoords) {
            return false;
        }
        double targetW = prefixEndW[0];
        return curr.wMin[0] == targetW && curr.wMax[0] == targetW;
    }

    @Override
    public boolean hasStepsLeft() {
        return pendingCount != 0 || curr.clockCount != 1 || curr.mayActiveTicks[0] > 0.0F;
    }

    @Override
    public boolean tickUncertain() {
        if (isCompletelyIdle()) {
            carryPeakWeight = 0.0;
            return false;
        }
        pendingSnapDeliveryDirty = false;
        positionCacheValid = false;
        collapseRowUncertain(0);
        for (int m = 0; m < pendingCount; m++) {
            InterpolationDelivery.deliverMovement(this, m);
            collapseRowUncertain(m + 1);
        }
        curr.compactToIdleClockOnly();
        deliveredPendingCount = 0;
        pendingSnapDeliveryDirty = hasPotentialPendingSnap();
        retireCompletedSegments();
        return true;
    }

    @Override
    public void reset(SimpleCollisionBox position) {
        SimpleCollisionBox targetBox = SteppedInterpolationUtils.isPoint(position) ? null : position.copy();
        resetState(position, position.minX, position.minY, position.minZ, targetBox, prefixYaw[0], prefixPitch[0]);
    }

    float yaw() {
        return prefixYaw[0];
    }

    float pitch() {
        return prefixPitch[0];
    }

    void resetState(SimpleCollisionBox position, double targetX, double targetY, double targetZ, @Nullable SimpleCollisionBox targetBox, float yaw, float pitch) {
        Arrays.fill(track.segFromBox, 0, track.segTail, null);
        Arrays.fill(track.segToBox, 0, track.segTail, null);
        track.segHead = 0;
        track.segTail = 0;
        Arrays.fill(prefixEndBox, 0, pendingCount + 1, null);
        Arrays.fill(prefixTargetBox, 0, pendingCount + 1, null);
        Arrays.fill(prefixPreSnapTargetBox, 0, pendingCount + 1, null);
        pendingCount = 0;
        deliveredPendingCount = 0;
        pendingPositionSyncCount = 0;
        pendingSnapDeliveryDirty = false;
        track.snapTreeBuilt = false;

        hasOutOfLimitCoords = false;
        checkWorldLimit(position.minX, position.minZ);
        checkWorldLimit(position.maxX, position.maxZ);

        track.trackMinX = position.minX;
        track.trackMinY = position.minY;
        track.trackMinZ = position.minZ;
        track.trackMaxX = position.maxX;
        track.trackMaxY = position.maxY;
        track.trackMaxZ = position.maxZ;

        prefixEndW[0] = 0.0;
        prefixEpochSeg[0] = 0;
        prefixSegEnd[0] = 0;
        prefixPointX[0] = position.minX;
        prefixPointY[0] = position.minY;
        prefixPointZ[0] = position.minZ;
        prefixEndBox[0] = SteppedInterpolationUtils.isPoint(position) ? null : position.copy();
        prefixTargetX[0] = targetX;
        prefixTargetY[0] = targetY;
        prefixTargetZ[0] = targetZ;
        prefixTargetBox[0] = targetBox;
        prefixPreSnapTargetBox[0] = null;
        prefixYaw[0] = yaw;
        prefixPitch[0] = pitch;
        prefixRotUncertain[0] = false;
        prefixPreSnapYaw[0] = yaw;
        prefixPreSnapPitch[0] = pitch;
        prefixPreSnapRotUncertain[0] = true;
        prefixPosUlpDrift[0] = false;
        prefixHasActiveSnap[0] = false;

        curr.clear(1);
        curr.include(0, 0, 0.0, 0.0, 0.0, 0.0, 0.0F, DECOUPLED_NONE, null, null, null, EXTRA_NONE, Double.NEGATIVE_INFINITY, false, false);
        next.clear(1);
        carryPeakWeight = 0.0;
        positionCacheValid = false;
    }

    @Override
    public SimpleCollisionBox position() {
        if (pendingSnapDeliveryDirty) {
            InterpolationDelivery.deliverPrefixes(this);
            pendingSnapDeliveryDirty = false;
            positionCacheValid = false;
        }

        if (positionCacheValid && deliveredPendingCount == pendingCount) {
            return cachedPosition.copy();
        }

        if (positionCacheValid && deliveredPendingCount < pendingCount) {
            int firstNewK = deliveredPendingCount + 1;
            InterpolationDelivery.deliverPrefixes(this);
            if (positionCacheValid) {
                accumulateRowsIntoPosition(firstNewK, pendingCount + 1, cachedPosition);
                return cachedPosition.copy();
            }
        }

        SteppedInterpolationUtils.clearBounds(cachedPosition);
        accumulateRowsIntoPosition(0, pendingCount + 1, cachedPosition);
        positionCacheValid = true;
        return cachedPosition.copy();
    }

    void accumulateRowsIntoPosition(int startK, int endK, SimpleCollisionBox result) {
        int clockCount = curr.clockCount;
        int stride = curr.stride;
        double[] cWMin = curr.wMin;
        double[] cPosMin = curr.posMin;
        double[] cPosMax = curr.posMax;
        SimpleCollisionBox[] cExtra = curr.extraBounds;
        byte[] cExtraMode = curr.extraMode;
        boolean[] cReplace = curr.replaceWithExtra;
        SimpleCollisionBox[] cStartBox = curr.startBox;
        int[] cStartSeg = curr.startSeg;

        int ivCount = 0;

        for (int k = startK; k < endK; k++) {
            double targetW = prefixEndW[k];
            int epochSeg = prefixEpochSeg[k];
            int segEnd = prefixSegEnd[k];
            int rowBase = k * stride;
            for (int c = 0; c < clockCount; c++) {
                int slot = rowBase + c;
                if (cWMin[slot] == Double.POSITIVE_INFINITY) {
                    continue;
                }
                SimpleCollisionBox extra = cExtra == null ? null : cExtra[slot];
                byte extraMode = cExtraMode == null ? EXTRA_NONE : cExtraMode[slot];
                boolean replace = cReplace != null && cReplace[slot];
                if (extraMode == EXTRA_SNAP_PENDING) {
                    result.encompass(prefixPointX[k], prefixPointY[k], prefixPointZ[k]);
                    if (replace) {
                        continue;
                    }
                } else if (extra != null) {
                    result.encompass(extra);
                    if (replace) {
                        continue;
                    }
                }

                double pMin = cPosMin[slot];
                double pMax = cPosMax[slot];
                int minSeg = Math.max(track.segHead, epochSeg);
                if ((c == 0 && pMin >= targetW && pMax >= targetW) || minSeg >= segEnd) {
                    encompassPrefixEnd(k, result);
                } else {
                    SimpleCollisionBox sBox = cStartBox == null ? null : cStartBox[slot];
                    int sSeg = cStartSeg == null ? -1 : cStartSeg[slot];
                    if (sBox != null && sSeg >= minSeg && sSeg < segEnd) {
                        double sStart = track.segCumStart[sSeg];
                        double sEnd = sStart + track.segWeight[sSeg];
                        if (pMin <= sEnd && pMax >= sStart) {
                            track.sampleSingleSegmentWithFromBox(sSeg, pMin, pMax, sBox, sSeg > minSeg, result);
                        }
                        if (sSeg > minSeg && pMin <= sStart) {
                            ivCount = track.pushInterval(ivCount, pMin, Math.min(pMax, sStart), minSeg, sSeg);
                        }
                        if (sSeg + 1 < segEnd && pMax >= sEnd) {
                            ivCount = track.pushInterval(ivCount, Math.max(pMin, sEnd), pMax, sSeg + 1, segEnd);
                        }
                    } else {
                        ivCount = track.pushInterval(ivCount, pMin, pMax, minSeg, segEnd);
                    }
                }
            }
        }

        if (ivCount > 0) {
            track.sampleIntervals(ivCount, result);
        }
    }


    boolean hasPotentialPendingSnap() {
        if (pendingPositionSyncCount == 0) {
            return false;
        }
        for (int m = 0; m < pendingCount; m++) {
            if (movPositionSync[m] && movHasPos[m]
                    && (track.maxDistanceSquaredTrackHull(movEndX[m], movEndY[m], movEndZ[m]) > SNAP_DISTANCE_SQUARED
                    || (clampToWorldLimit && hasOutOfLimitCoords && (Math.abs(movEndX[m]) > MAX_PLAYER_POSITION || Math.abs(movEndZ[m]) > MAX_PLAYER_POSITION)))) {
                return true;
            }
        }
        return false;
    }


    void includeFinishedBucket(InterpolationBucketTable table, int k, double wMin, double wMax, double posMin, double posMax, double err, byte decoupledKind, @Nullable SimpleCollisionBox sBox, int sSeg, boolean sContracted, @Nullable SimpleCollisionBox extra, @Nullable SimpleCollisionBox rel, @Nullable SimpleCollisionBox extraTerminal, byte extraMode, double extraEndW, boolean replace, boolean takeOwnership) {
        double targetW = prefixEndW[k];
        if (extra != null && extraMode == EXTRA_SHIFTED && (extraEndW >= targetW || wMin < extraEndW)) {
            SimpleCollisionBox finExtra = extra;
            SimpleCollisionBox finTerminal = extraTerminal;
            boolean finOwned = takeOwnership;
            if (extraEndW >= targetW && extraTerminal != null) {
                // Shifted/cancelled step weights may be as small as 1 (smaller than lastStepWeight(k)), and
                // float32 lerp a = adv / w on the final tick can stop up to lerpEps short of extraTerminal.
                double frac = Math.min(1.0, Math.max(lerpEps, err));
                SimpleCollisionBox shrunk = new SimpleCollisionBox(
                        extraTerminal.minX + frac * (extra.minX - extraTerminal.minX),
                        extraTerminal.minY + frac * (extra.minY - extraTerminal.minY),
                        extraTerminal.minZ + frac * (extra.minZ - extraTerminal.minZ),
                        extraTerminal.maxX + frac * (extra.maxX - extraTerminal.maxX),
                        extraTerminal.maxY + frac * (extra.maxY - extraTerminal.maxY),
                        extraTerminal.maxZ + frac * (extra.maxZ - extraTerminal.maxZ),
                        false
                );
                shrunk.encompass(extraTerminal);
                expandDoubleUlp(shrunk);
                finExtra = shrunk;
                finTerminal = null;
                finOwned = true;
            }
            table.include(k, 0, wMin, wMax, posMin, posMax, 0.0F, decoupledKind, finExtra, rel, null, finTerminal, EXTRA_SHIFTED, extraEndW, replace && extraEndW >= targetW, finOwned);
        } else if (extra != null && isToTarget(extraMode) && err > 0.0 && wMin < extraEndW && extraEndW >= targetW) {
            // Float32 drift on the final tick can stop ~1 ULP short of endPos: shrink extra toward endPos
            // instead of keeping the full historical hull.
            double lastStepW = lastStepWeight(k);
            double frac = Math.min(1.0, err / lastStepW);
            double ex = prefixPointX[k];
            double ey = prefixPointY[k];
            double ez = prefixPointZ[k];
            SimpleCollisionBox shrunk = new SimpleCollisionBox(
                    ex + frac * (extra.minX - ex),
                    ey + frac * (extra.minY - ey),
                    ez + frac * (extra.minZ - ez),
                    ex + frac * (extra.maxX - ex),
                    ey + frac * (extra.maxY - ey),
                    ez + frac * (extra.maxZ - ez),
                    false
            );
            shrunk.encompass(ex, ey, ez);
            table.include(k, 0, wMin, wMax, wMin, targetW, 0.0F, DECOUPLED_NONE, shrunk, null, null, EXTRA_TO_TARGET_BOUNDED, targetW, false, true);
        } else if (decoupledKind == DECOUPLED_DUP && err > 0.0 && posMin < targetW) {
            // posMin..posMax already holds the ~1-ULP short-stop interval on kPrev's track; sample it directly
            // without re-multiplying by err/lastStepW (which would square err and drop the 1-ULP offset).
            SteppedInterpolationUtils.clearBounds(scratchBox);
            samplePrefixRangeWithStartBox(k, posMin, posMax, sBox, sSeg, scratchBox);
            scratchBox.encompass(prefixPointX[k], prefixPointY[k], prefixPointZ[k]);
            table.include(k, 0, wMin, wMax, wMin, targetW, 0.0F, DECOUPLED_NONE, scratchBox.copy(), null, null, EXTRA_TO_TARGET_BOUNDED, targetW, false, true);
        } else {
            table.include(k, 0, wMin, wMax, wMin, targetW, 0.0F, DECOUPLED_NONE, null, null, null, EXTRA_NONE, Double.NEGATIVE_INFINITY, false, false);
        }
        if (sBox != null) {
            InterpolationDelivery.includeStartBox(this, table, k, 0, sBox, sSeg, sContracted, takeOwnership);
        }
    }

    double lastStepWeight(int k) {
        int segEnd = prefixSegEnd[k];
        if (segEnd > Math.max(track.segHead, prefixEpochSeg[k])) {
            return track.segWeight[segEnd - 1];
        }
        return updateInterval;
    }

    void collapseRowUncertain(int k) {
        int clockCount = curr.clockCount;
        int stride = curr.stride;
        int rowBase = k * stride;
        double targetW = prefixEndW[k];

        double wMin = Double.POSITIVE_INFINITY;
        double wMax = Double.NEGATIVE_INFINITY;
        double posMin = Double.POSITIVE_INFINITY;
        double posMax = Double.NEGATIVE_INFINITY;
        float maxActiveR = 0.0F;
        boolean anyPendingSnap = false;
        byte mergedDecoupledKind = DECOUPLED_NONE;
        boolean hasExtra = false;
        boolean hasRel = false;
        byte mergedMode = EXTRA_NONE;
        double mergedEndW = Double.NEGATIVE_INFINITY;
        boolean allReplace = true;
        SimpleCollisionBox mergedStartBox = null;
        int mergedStartSeg = -1;
        SteppedInterpolationUtils.clearBounds(scratchBox);
        SteppedInterpolationUtils.clearBounds(scratchBox3);

        for (int c = 0; c < clockCount; c++) {
            int slot = rowBase + c;
            double swMin = curr.wMin[slot];
            if (swMin == Double.POSITIVE_INFINITY) {
                continue;
            }
            double swMax = curr.wMax[slot];
            double spMin = curr.posMin[slot];
            double spMax = curr.posMax[slot];
            SimpleCollisionBox extra = curr.extraBounds == null ? null : curr.extraBounds[slot];
            SimpleCollisionBox rel = curr.extraRelBounds == null ? null : curr.extraRelBounds[slot];
            SimpleCollisionBox pendingUnshifted = curr.extraPendingUnshifted == null ? null : curr.extraPendingUnshifted[slot];
            byte mode = curr.extraMode == null ? EXTRA_NONE : curr.extraMode[slot];
            double endW = curr.extraEndW == null ? Double.NEGATIVE_INFINITY : curr.extraEndW[slot];
            boolean replace = curr.replaceWithExtra != null && curr.replaceWithExtra[slot];
            SimpleCollisionBox sBox = curr.startBox == null ? null : curr.startBox[slot];
            int sSeg = curr.startSeg == null ? -1 : curr.startSeg[slot];

            float slotR = c > 0 ? curr.clockTicks[c] : curr.mayActiveTicks[slot];
            if (slotR > 0.0F) {
                if (slotR > maxActiveR) {
                    maxActiveR = slotR;
                }
                swMax = Math.max(swMax, targetW);
                spMax = Math.max(spMax, targetW);
            }
            mergedDecoupledKind = (byte) (mergedDecoupledKind | curr.decoupledKind[slot]);

            wMin = Math.min(wMin, swMin);
            wMax = Math.max(wMax, swMax);
            posMin = Math.min(posMin, spMin);
            posMax = Math.max(posMax, spMax);

            if (extra != null) {
                scratchBox.encompass(extra);
                if (pendingUnshifted != null) {
                    scratchBox.encompass(pendingUnshifted);
                }
                if (isPendingSnap(mode)) {
                    anyPendingSnap = true;
                    scratchBox.encompass(prefixPointX[k], prefixPointY[k], prefixPointZ[k]);
                }
                hasExtra = true;
                byte effectiveMode = isPendingSnap(mode) ? EXTRA_SHIFTED : mode;
                if (effectiveMode > mergedMode) {
                    mergedMode = effectiveMode;
                }
                if (endW > mergedEndW) {
                    mergedEndW = endW;
                }
                if (!replace || endW < targetW || (isPendingSnap(mode) && curr.decoupledKind[slot] != DECOUPLED_NONE)) {
                    allReplace = false;
                }
            } else {
                allReplace = false;
            }

            if (rel != null) {
                scratchBox3.encompass(rel);
                hasRel = true;
            }

            if (sBox != null && sSeg >= track.segHead && spMin < track.segCumStart[sSeg] + track.segWeight[sSeg]) {
                if (mergedStartBox == null) {
                    mergedStartBox = sBox;
                    mergedStartSeg = sSeg;
                } else if (mergedStartSeg == sSeg) {
                    mergedStartBox.encompass(sBox);
                } else {
                    scratchBox.encompass(track.contractStartBox(mergedStartSeg, mergedStartBox, 0.0, 1.0));
                    scratchBox.encompass(track.contractStartBox(sSeg, sBox, 0.0, 1.0));
                    hasExtra = true;
                    if (EXTRA_TO_TARGET_BOUNDED > mergedMode) {
                        mergedMode = EXTRA_TO_TARGET_BOUNDED;
                    }
                    double maxEnd = Math.max(track.segCumStart[mergedStartSeg] + track.segWeight[mergedStartSeg], track.segCumStart[sSeg] + track.segWeight[sSeg]);
                    if (maxEnd > mergedEndW) {
                        mergedEndW = maxEnd;
                    }
                    allReplace = false;
                    mergedStartBox = null;
                    mergedStartSeg = -1;
                }
            }

            curr.clearSlot(slot);
        }

        if (wMin == Double.POSITIVE_INFINITY) {
            return;
        }

        if (mergedStartBox != null && maxActiveR > 0.0F) {
            mergedStartBox = track.contractStartBox(mergedStartSeg, mergedStartBox, 0.0, 1.0);
        }

        SimpleCollisionBox mergedExtra = hasExtra ? scratchBox.copy() : null;
        SimpleCollisionBox mergedRel = hasRel ? scratchBox3.copy() : null;
        if (anyPendingSnap) {
            // 0 client ticks may elapse during tickUncertain(): keep the pending-snap flag so a subsequent
            // non-snap move still cancels adjustInterpolationTargetFromDeltas.
            mergedMode = EXTRA_SHIFTED_AND_PENDING;
        } else if (hasExtra && isToTarget(mergedMode)) {
            // An uncertain tick could have stopped mid-interpolation where EXTRA_TO_TARGET applies;
            // keep bounded by mergedEndW so it expires as soon as the next positional movement completes.
            mergedMode = EXTRA_SHIFTED;
        }

        curr.include(k, 0, wMin, wMax, posMin, posMax, maxActiveR, mergedDecoupledKind, mergedExtra, mergedRel, null, mergedMode, mergedEndW, hasExtra && allReplace, true);
        if (mergedStartBox != null) {
            InterpolationDelivery.includeStartBox(this, curr, k, 0, mergedStartBox, mergedStartSeg, true, true);
        }

        if (clampToWorldLimit && hasOutOfLimitCoords) {
            InterpolationSnapHandler.clampBucketUncertain(this, curr, k, 0);
        }
    }


    void encompassSegmentFromBox(int seg, SimpleCollisionBox box) {
        track.encompassSegmentFromBox(seg, box);
        positionCacheValid = false;
    }

    void encompassSegmentToBox(int seg, SimpleCollisionBox box) {
        track.encompassSegmentToBox(seg, box);
        positionCacheValid = false;
    }

    void encompassSegmentFromPoint(int seg, double x, double y, double z) {
        track.encompassSegmentFromPoint(seg, x, y, z);
        positionCacheValid = false;
    }

    void encompassSegmentToPoint(int seg, double x, double y, double z) {
        track.encompassSegmentToPoint(seg, x, y, z);
        positionCacheValid = false;
    }

    void encompassPrefixEndBox(int k, SimpleCollisionBox box) {
        SimpleCollisionBox endBox = prefixEndBox[k];
        if (endBox == null) {
            endBox = new SimpleCollisionBox(prefixPointX[k], prefixPointY[k], prefixPointZ[k],
                    prefixPointX[k], prefixPointY[k], prefixPointZ[k], false);
            prefixEndBox[k] = endBox;
        } else if (k > 0 && endBox == prefixEndBox[k - 1]) {
            endBox = endBox.copy();
            prefixEndBox[k] = endBox;
        }
        endBox.encompass(box);
        track.encompassTrackHull(box);
        positionCacheValid = false;
    }

    boolean samePrefixPoint(int kPrev, int k) {
        return Double.compare(prefixPointX[kPrev], prefixPointX[k]) == 0
                && Double.compare(prefixPointY[kPrev], prefixPointY[k]) == 0
                && Double.compare(prefixPointZ[kPrev], prefixPointZ[k]) == 0;
    }


    void recomputeTrackHull() {
        track.trackMinX = Double.POSITIVE_INFINITY;
        track.trackMinY = Double.POSITIVE_INFINITY;
        track.trackMinZ = Double.POSITIVE_INFINITY;
        track.trackMaxX = Double.NEGATIVE_INFINITY;
        track.trackMaxY = Double.NEGATIVE_INFINITY;
        track.trackMaxZ = Double.NEGATIVE_INFINITY;

        for (int s = track.segHead; s < track.segTail; s++) {
            track.encompassTrackHull(track.segFromX[s], track.segFromY[s], track.segFromZ[s]);
            track.encompassTrackHull(track.segToX[s], track.segToY[s], track.segToZ[s]);
            if (track.segFromBox[s] != null) track.encompassTrackHull(track.segFromBox[s]);
            if (track.segToBox[s] != null) track.encompassTrackHull(track.segToBox[s]);
        }

        int prefixes = pendingCount + 1;
        for (int k = 0; k < prefixes; k++) {
            track.encompassTrackHull(prefixPointX[k], prefixPointY[k], prefixPointZ[k]);
            track.encompassTrackHull(prefixTargetX[k], prefixTargetY[k], prefixTargetZ[k]);
            if (prefixEndBox[k] != null) track.encompassTrackHull(prefixEndBox[k]);
            if (prefixTargetBox[k] != null) track.encompassTrackHull(prefixTargetBox[k]);
        }

        SimpleCollisionBox[] cExtra = curr.extraBounds;
        SimpleCollisionBox[] cPendingUnshifted = curr.extraPendingUnshifted;
        SimpleCollisionBox[] cStartBox = curr.startBox;
        if (cExtra != null || cStartBox != null) {
            int stride = curr.stride;
            int clockCount = curr.clockCount;
            double[] cWMin = curr.wMin;
            for (int k = 0; k < prefixes; k++) {
                int rowBase = k * stride;
                for (int c = 0; c < clockCount; c++) {
                    int slot = rowBase + c;
                    if (cWMin[slot] != Double.POSITIVE_INFINITY) {
                        if (cExtra != null) {
                            if (cExtra[slot] != null) {
                                track.encompassTrackHull(cExtra[slot]);
                            }
                            if (cPendingUnshifted[slot] != null) {
                                track.encompassTrackHull(cPendingUnshifted[slot]);
                            }
                        }
                        if (cStartBox != null && cStartBox[slot] != null) {
                            track.encompassTrackHull(cStartBox[slot]);
                        }
                    }
                }
            }
        }

        if (clampToWorldLimit && hasOutOfLimitCoords) {
            hasOutOfLimitCoords = track.trackMinX < -MAX_PLAYER_POSITION || track.trackMaxX > MAX_PLAYER_POSITION
                    || track.trackMinZ < -MAX_PLAYER_POSITION || track.trackMaxZ > MAX_PLAYER_POSITION;
        }
    }


    void sampleBucket(int k, int c, double posMin, double posMax, @Nullable SimpleCollisionBox sBox, int sSeg, @Nullable SimpleCollisionBox extra, byte extraMode, boolean replace, SimpleCollisionBox out) {
        SteppedInterpolationUtils.clearBounds(out);
        if (extraMode == EXTRA_SNAP_PENDING) {
            out.encompass(prefixPointX[k], prefixPointY[k], prefixPointZ[k]);
            if (replace) {
                return;
            }
        } else if (extra != null) {
            out.encompass(extra);
            if (replace) {
                return;
            }
        }
        if (c == 0 && posMin >= prefixEndW[k] && posMax >= prefixEndW[k]) {
            encompassPrefixEnd(k, out);
            return;
        }
        samplePrefixRangeWithStartBox(k, posMin, posMax, sBox, sSeg, out);
    }

    void samplePrefixRangeWithStartBox(int k, double lo, double hi, @Nullable SimpleCollisionBox sBox, int sSeg, SimpleCollisionBox out) {
        int minSeg = Math.max(track.segHead, prefixEpochSeg[k]);
        int maxSeg = prefixSegEnd[k];
        if (minSeg >= maxSeg) {
            encompassPrefixEnd(k, out);
            return;
        }
        if (sBox != null && sSeg >= minSeg && sSeg < maxSeg) {
            double sStart = track.segCumStart[sSeg];
            double sEnd = sStart + track.segWeight[sSeg];
            if (lo <= sEnd && hi >= sStart) {
                track.sampleSingleSegmentWithFromBox(sSeg, lo, hi, sBox, sSeg > minSeg, out);
            }
            if (sSeg > minSeg && lo <= sStart) {
                track.sampleRangeWithTree(lo, Math.min(hi, sStart), minSeg, sSeg, out);
            }
            if (sSeg + 1 < maxSeg && hi >= sEnd) {
                track.sampleRangeWithTree(Math.max(lo, sEnd), hi, sSeg + 1, maxSeg, out);
            }
        } else {
            track.sampleRangeWithTree(lo, hi, minSeg, maxSeg, out);
        }
        if (out.minX == Double.POSITIVE_INFINITY) {
            encompassPrefixEnd(k, out);
        }
    }


    void samplePrefixRawTargets(int k, double lo, double hi, SimpleCollisionBox out) {
        int minSeg = Math.max(track.segHead, prefixEpochSeg[k]);
        int maxSeg = prefixSegEnd[k];
        int firstSeg = track.findFirstSegmentAtOrAfter(minSeg, maxSeg, lo);
        if (firstSeg >= maxSeg) {
            return;
        }
        int lastSeg = track.findLastSegmentAtOrBefore(firstSeg, maxSeg, hi);
        if (lastSeg < firstSeg) {
            return;
        }
        track.querySnapTree(firstSeg, lastSeg + 1);
        if (track.qPMinX != Double.POSITIVE_INFINITY) {
            out.encompass(track.qTMinX, track.qTMinY, track.qTMinZ);
            out.encompass(track.qTMaxX, track.qTMaxY, track.qTMaxZ);
        }
    }

    void samplePrefixRawSegmentCoords(int k, double lo, double hi, SimpleCollisionBox out) {
        int minSeg = Math.max(track.segHead, prefixEpochSeg[k]);
        int maxSeg = prefixSegEnd[k];
        for (int s = minSeg; s < maxSeg; s++) {
            double segStart = track.segCumStart[s];
            if (segStart > hi) {
                break;
            }
            if (segStart + track.segWeight[s] < lo) {
                continue;
            }
            out.encompass(track.segFromX[s], track.segFromY[s], track.segFromZ[s]);
            out.encompass(track.segToX[s], track.segToY[s], track.segToZ[s]);
        }
        if (out.minX == Double.POSITIVE_INFINITY) {
            out.encompass(prefixPointX[k], prefixPointY[k], prefixPointZ[k]);
        }
    }


    void encompassPrefixEnd(int k, SimpleCollisionBox out) {
        SimpleCollisionBox endBox = prefixEndBox[k];
        if (endBox != null) {
            out.encompass(endBox);
        } else {
            out.encompass(prefixPointX[k], prefixPointY[k], prefixPointZ[k]);
        }
    }

    void encompassMovementSteps(int m, SimpleCollisionBox out) {
        int start = movSegStart[m];
        int end = movSegEnd[m];
        for (int s = start; s < end; s++) {
            SimpleCollisionBox toBox = track.segToBox[s];
            if (toBox != null) {
                out.encompass(toBox);
            } else {
                out.encompass(track.segToX[s], track.segToY[s], track.segToZ[s]);
            }
        }
        out.encompass(movEndX[m], movEndY[m], movEndZ[m]);
    }

    void retireCompletedSegments() {
        if (track.segHead >= track.segTail) {
            return;
        }

        double minActivePos = Double.POSITIVE_INFINITY;
        boolean anyNonIdle = false;

        int prefixes = pendingCount + 1;
        int clockCount = curr.clockCount;
        int stride = curr.stride;
        double[] cWMin = curr.wMin;
        double[] cPosMin = curr.posMin;

        for (int k = 0; k < prefixes; k++) {
            double targetW = prefixEndW[k];
            int rowBase = k * stride;
            for (int c = 0; c < clockCount; c++) {
                int slot = rowBase + c;
                if (cWMin[slot] == Double.POSITIVE_INFINITY) {
                    continue;
                }
                double pMin = cPosMin[slot];
                if (c > 0 || pMin < targetW) {
                    anyNonIdle = true;
                    if (pMin < minActivePos) {
                        minActivePos = pMin;
                    }
                }
            }
        }

        // Never retire segments owned by pending movements (they may still be delivered to)
        int maxRetirable = pendingCount > 0 ? movSegStart[0] : track.segTail;
        int newHead;
        if (!anyNonIdle) {
            newHead = maxRetirable;
        } else {
            newHead = track.segHead;
            while (newHead < maxRetirable) {
                double segEnd = track.segCumStart[newHead] + track.segWeight[newHead];
                if (segEnd > minActivePos) {
                    break;
                }
                newHead++;
            }
        }

        boolean retired = newHead > track.segHead;
        if (retired) {
            Arrays.fill(track.segFromBox, track.segHead, newHead, null);
            Arrays.fill(track.segToBox, track.segHead, newHead, null);
            track.segHead = newHead;
        }

        if (track.segHead == track.segTail) {
            double baseW = prefixEndW[0];
            track.segHead = 0;
            track.segTail = 0;
            track.snapTreeBuilt = false;
            rebaseIndicesAndWeights(0, baseW, true);
        } else if (track.segHead >= InterpolationSegmentTrack.SEGMENT_COMPACTION_THRESHOLD) {
            int shift = track.segHead;
            int remaining = track.segTail - shift;
            double baseW = track.segCumStart[shift];
            System.arraycopy(track.segCumStart, shift, track.segCumStart, 0, remaining);
            System.arraycopy(track.segWeight, shift, track.segWeight, 0, remaining);
            System.arraycopy(track.segFromX, shift, track.segFromX, 0, remaining);
            System.arraycopy(track.segFromY, shift, track.segFromY, 0, remaining);
            System.arraycopy(track.segFromZ, shift, track.segFromZ, 0, remaining);
            System.arraycopy(track.segToX, shift, track.segToX, 0, remaining);
            System.arraycopy(track.segToY, shift, track.segToY, 0, remaining);
            System.arraycopy(track.segToZ, shift, track.segToZ, 0, remaining);
            System.arraycopy(track.segFromBox, shift, track.segFromBox, 0, remaining);
            System.arraycopy(track.segToBox, shift, track.segToBox, 0, remaining);
            Arrays.fill(track.segFromBox, remaining, track.segTail, null);
            Arrays.fill(track.segToBox, remaining, track.segTail, null);
            track.segHead = 0;
            track.segTail = remaining;
            for (int s = 0; s < remaining; s++) {
                track.segCumStart[s] -= baseW;
            }
            track.snapTreeBuilt = false;
            rebaseIndicesAndWeights(shift, baseW, false);
        }

        if (retired) {
            recomputeTrackHull();
        }
    }

    void rebaseIndicesAndWeights(int segShift, double baseW, boolean empty) {
        int prefixes = pendingCount + 1;
        for (int k = 0; k < prefixes; k++) {
            prefixEndW[k] -= baseW;
            prefixEpochSeg[k] = empty ? 0 : Math.max(0, prefixEpochSeg[k] - segShift);
            prefixSegEnd[k] = empty ? 0 : Math.max(0, prefixSegEnd[k] - segShift);
        }
        for (int m = 0; m < pendingCount; m++) {
            movSegStart[m] = empty ? 0 : Math.max(0, movSegStart[m] - segShift);
            movSegEnd[m] = empty ? 0 : Math.max(0, movSegEnd[m] - segShift);
        }
        if (baseW != 0.0) {
            curr.subtractWeight(baseW, prefixes);
        }
        curr.rebaseStartSegs(segShift, empty, prefixes);
    }


    void ensureMovementCapacity(int requiredMovements) {
        if (requiredMovements > movTransaction.length) {
            int newCap = Math.max(requiredMovements, movTransaction.length * 2);
            movTransaction = Arrays.copyOf(movTransaction, newCap);
            movHasPos = Arrays.copyOf(movHasPos, newCap);
            movStartImmediately = Arrays.copyOf(movStartImmediately, newCap);
            movPositionSync = Arrays.copyOf(movPositionSync, newCap);
            movIsDuplicate = Arrays.copyOf(movIsDuplicate, newCap);
            movMayBeDuplicate = Arrays.copyOf(movMayBeDuplicate, newCap);
            movAmbiguousSteppedOrLinear = Arrays.copyOf(movAmbiguousSteppedOrLinear, newCap);
            movEndX = Arrays.copyOf(movEndX, newCap);
            movEndY = Arrays.copyOf(movEndY, newCap);
            movEndZ = Arrays.copyOf(movEndZ, newCap);
            movHasYaw = Arrays.copyOf(movHasYaw, newCap);
            movHasPitch = Arrays.copyOf(movHasPitch, newCap);
            movYaw = Arrays.copyOf(movYaw, newCap);
            movPitch = Arrays.copyOf(movPitch, newCap);
            movSegStart = Arrays.copyOf(movSegStart, newCap);
            movSegEnd = Arrays.copyOf(movSegEnd, newCap);
            movTotalWeight = Arrays.copyOf(movTotalWeight, newCap);
        }

        int prefixSlots = requiredMovements + 1;
        if (prefixSlots > prefixEndW.length) {
            int newCap = Math.max(prefixSlots, prefixEndW.length * 2);
            prefixEndW = Arrays.copyOf(prefixEndW, newCap);
            prefixEpochSeg = Arrays.copyOf(prefixEpochSeg, newCap);
            prefixSegEnd = Arrays.copyOf(prefixSegEnd, newCap);
            prefixPointX = Arrays.copyOf(prefixPointX, newCap);
            prefixPointY = Arrays.copyOf(prefixPointY, newCap);
            prefixPointZ = Arrays.copyOf(prefixPointZ, newCap);
            prefixEndBox = Arrays.copyOf(prefixEndBox, newCap);
            prefixTargetX = Arrays.copyOf(prefixTargetX, newCap);
            prefixTargetY = Arrays.copyOf(prefixTargetY, newCap);
            prefixTargetZ = Arrays.copyOf(prefixTargetZ, newCap);
            prefixTargetBox = Arrays.copyOf(prefixTargetBox, newCap);
            prefixPreSnapTargetBox = Arrays.copyOf(prefixPreSnapTargetBox, newCap);
            prefixYaw = Arrays.copyOf(prefixYaw, newCap);
            prefixPitch = Arrays.copyOf(prefixPitch, newCap);
            prefixRotUncertain = Arrays.copyOf(prefixRotUncertain, newCap);
            prefixPreSnapYaw = Arrays.copyOf(prefixPreSnapYaw, newCap);
            prefixPreSnapPitch = Arrays.copyOf(prefixPreSnapPitch, newCap);
            prefixPreSnapRotUncertain = Arrays.copyOf(prefixPreSnapRotUncertain, newCap);
            prefixPosUlpDrift = Arrays.copyOf(prefixPosUlpDrift, newCap);
            prefixHasActiveSnap = Arrays.copyOf(prefixHasActiveSnap, newCap);
        }
    }

    void shiftPendingDown(int count, int remaining) {
        if (remaining > 0) {
            System.arraycopy(movTransaction, count, movTransaction, 0, remaining);
            System.arraycopy(movHasPos, count, movHasPos, 0, remaining);
            System.arraycopy(movStartImmediately, count, movStartImmediately, 0, remaining);
            System.arraycopy(movPositionSync, count, movPositionSync, 0, remaining);
            System.arraycopy(movIsDuplicate, count, movIsDuplicate, 0, remaining);
            System.arraycopy(movMayBeDuplicate, count, movMayBeDuplicate, 0, remaining);
            System.arraycopy(movAmbiguousSteppedOrLinear, count, movAmbiguousSteppedOrLinear, 0, remaining);
            System.arraycopy(movEndX, count, movEndX, 0, remaining);
            System.arraycopy(movEndY, count, movEndY, 0, remaining);
            System.arraycopy(movEndZ, count, movEndZ, 0, remaining);
            System.arraycopy(movHasYaw, count, movHasYaw, 0, remaining);
            System.arraycopy(movHasPitch, count, movHasPitch, 0, remaining);
            System.arraycopy(movYaw, count, movYaw, 0, remaining);
            System.arraycopy(movPitch, count, movPitch, 0, remaining);
            System.arraycopy(movSegStart, count, movSegStart, 0, remaining);
            System.arraycopy(movSegEnd, count, movSegEnd, 0, remaining);
            System.arraycopy(movTotalWeight, count, movTotalWeight, 0, remaining);
        }

        int newPrefixes = remaining + 1;
        int oldPrefixes = pendingCount + 1;
        System.arraycopy(prefixEndW, count, prefixEndW, 0, newPrefixes);
        System.arraycopy(prefixEpochSeg, count, prefixEpochSeg, 0, newPrefixes);
        System.arraycopy(prefixSegEnd, count, prefixSegEnd, 0, newPrefixes);
        System.arraycopy(prefixPointX, count, prefixPointX, 0, newPrefixes);
        System.arraycopy(prefixPointY, count, prefixPointY, 0, newPrefixes);
        System.arraycopy(prefixPointZ, count, prefixPointZ, 0, newPrefixes);
        System.arraycopy(prefixEndBox, count, prefixEndBox, 0, newPrefixes);
        System.arraycopy(prefixTargetX, count, prefixTargetX, 0, newPrefixes);
        System.arraycopy(prefixTargetY, count, prefixTargetY, 0, newPrefixes);
        System.arraycopy(prefixTargetZ, count, prefixTargetZ, 0, newPrefixes);
        System.arraycopy(prefixTargetBox, count, prefixTargetBox, 0, newPrefixes);
        System.arraycopy(prefixPreSnapTargetBox, count, prefixPreSnapTargetBox, 0, newPrefixes);
        System.arraycopy(prefixYaw, count, prefixYaw, 0, newPrefixes);
        System.arraycopy(prefixPitch, count, prefixPitch, 0, newPrefixes);
        System.arraycopy(prefixRotUncertain, count, prefixRotUncertain, 0, newPrefixes);
        System.arraycopy(prefixPreSnapYaw, count, prefixPreSnapYaw, 0, newPrefixes);
        System.arraycopy(prefixPreSnapPitch, count, prefixPreSnapPitch, 0, newPrefixes);
        System.arraycopy(prefixPreSnapRotUncertain, count, prefixPreSnapRotUncertain, 0, newPrefixes);
        System.arraycopy(prefixPosUlpDrift, count, prefixPosUlpDrift, 0, newPrefixes);
        System.arraycopy(prefixHasActiveSnap, count, prefixHasActiveSnap, 0, newPrefixes);

        Arrays.fill(prefixEndBox, newPrefixes, oldPrefixes, null);
        Arrays.fill(prefixTargetBox, newPrefixes, oldPrefixes, null);
        Arrays.fill(prefixPreSnapTargetBox, newPrefixes, oldPrefixes, null);
    }


    void swapNext() {
        InterpolationBucketTable previous = curr;
        curr = next;
        next = previous;
    }

    void checkWorldLimit(double x, double z) {
        if (clampToWorldLimit && (x < -MAX_PLAYER_POSITION || x > MAX_PLAYER_POSITION || z < -MAX_PLAYER_POSITION || z > MAX_PLAYER_POSITION)) {
            hasOutOfLimitCoords = true;
        }
    }

}
