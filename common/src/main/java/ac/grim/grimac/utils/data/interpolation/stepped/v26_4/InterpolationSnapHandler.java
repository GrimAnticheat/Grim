package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.data.interpolation.stepped.SteppedInterpolationUtils;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import org.jetbrains.annotations.Nullable;

import static ac.grim.grimac.utils.data.interpolation.stepped.v26_4.InterpolationBucketTable.*;
import static ac.grim.grimac.utils.data.interpolation.stepped.v26_4.InterpolationGeometry.*;

/**
 * Active/idle {@code >64}-block snap delivery, shift-invariant relative step-offset bounds, and
 * {@code Player#tick()} world-border clamping for {@link SteppedEntityInterpolationV26_4}.
 */
final class InterpolationSnapHandler {

    private InterpolationSnapHandler() {
    }

    static SimpleCollisionBox buildCancelledSnapExtra(SteppedEntityInterpolationV26_4 s, int kPrev, double posMin, double prevTargetW, @Nullable SimpleCollisionBox sBox, int sSeg, SimpleCollisionBox shifted, @Nullable SimpleCollisionBox pendingUnshifted, boolean decoupled) {
        SimpleCollisionBox merged = shifted.copy();
        if (pendingUnshifted != null) {
            merged.encompass(pendingUnshifted);
        }
        if (decoupled) {
            s.samplePrefixRangeWithStartBox(kPrev, posMin, prevTargetW, sBox, sSeg, merged);
        }
        return merged;
    }


    static void handleSnapDelivery(SteppedEntityInterpolationV26_4 s, int m, int kPrev, int k, int c, double wMin, double wMax, double posMin, double posMax, byte decoupledKind, @Nullable SimpleCollisionBox sBox, int sSeg, boolean sContracted, @Nullable SimpleCollisionBox extra, @Nullable SimpleCollisionBox existingRel, @Nullable SimpleCollisionBox existingPendingUnshifted, @Nullable SimpleCollisionBox existingTerminal, byte extraMode, double extraEndW, boolean replace, float mayActiveTicks, SimpleCollisionBox preSnapBox) {
        s.positionCacheValid = false;
        boolean decoupled = decoupledKind != DECOUPLED_NONE;
        double endX = s.movEndX[m];
        double endY = s.movEndY[m];
        double endZ = s.movEndZ[m];
        double prevTargetW = s.prefixEndW[kPrev];
        double targetW = s.prefixEndW[k];

        // Track pre-snap interpolationData.position() and rotation separately from snapEnd so a follow-up move
        // does not falsely match the 64+ block gap or shifted rotation before the snap actually ticks.
        s.prefixPreSnapYaw[k] = s.prefixYaw[kPrev];
        s.prefixPreSnapPitch[k] = s.prefixPitch[kPrev];
        s.prefixPreSnapRotUncertain[k] = s.prefixRotUncertain[kPrev];
        SimpleCollisionBox preSnapTarget = s.prefixPreSnapTargetBox[k];
        SimpleCollisionBox preSnapShifted = (extra != null && extraMode == EXTRA_SHIFTED && extraEndW >= prevTargetW)
                ? (existingTerminal != null ? existingTerminal : extra)
                : null;
        if (preSnapTarget == null) {
            if (s.prefixTargetBox[kPrev] != null) {
                preSnapTarget = s.prefixTargetBox[kPrev].copy();
            } else {
                double ptx = s.prefixTargetX[kPrev];
                double pty = s.prefixTargetY[kPrev];
                double ptz = s.prefixTargetZ[kPrev];
                preSnapTarget = new SimpleCollisionBox(ptx, pty, ptz, ptx, pty, ptz, false);
            }
            if (preSnapShifted != null) {
                preSnapTarget.encompass(preSnapShifted);
            }
            s.prefixPreSnapTargetBox[k] = preSnapTarget;
        } else {
            if (s.prefixTargetBox[kPrev] != null) {
                preSnapTarget.encompass(s.prefixTargetBox[kPrev]);
            } else {
                preSnapTarget.encompass(s.prefixTargetX[kPrev], s.prefixTargetY[kPrev], s.prefixTargetZ[kPrev]);
            }
            if (preSnapShifted != null) {
                preSnapTarget.encompass(preSnapShifted);
            }
        }

        // Widen prefixTargetBox[k] so subsequent packets account for snapTo leaving interpolationData.position() unchanged
        if (s.prefixTargetBox[k] == null || s.prefixTargetBox[k] == s.prefixEndBox[k]) {
            SimpleCollisionBox targetBox = new SimpleCollisionBox(endX, endY, endZ, endX, endY, endZ, false);
            if (s.prefixTargetBox[kPrev] != null) {
                targetBox.encompass(s.prefixTargetBox[kPrev]);
            } else {
                targetBox.encompass(s.prefixTargetX[kPrev], s.prefixTargetY[kPrev], s.prefixTargetZ[kPrev]);
            }
            s.prefixTargetBox[k] = targetBox;
        }

        if (c == 0 && mayActiveTicks <= 0.0F) {
            if (wMin < prevTargetW || isPendingSnap(extraMode)) {
                // Previous tick ended at ticks == r with a possible 1-ULP leftover step in remainingSteps
                // (not yet cleared by an idle tick). If another move arrives before an idle tick, vanilla
                // pops that leftover step at preSnapBox before starting the new move's step 0.
                SimpleCollisionBox leftover = (isPendingSnap(extraMode) && extra != null) ? extra.copy() : preSnapBox.copy();
                leftover.encompass(preSnapBox);
                leftover.encompass(endX, endY, endZ);
                s.track.encompassTrackHull(leftover);
                s.curr.include(k, 0, targetW, targetW, targetW, targetW, 0.0F, DECOUPLED_NONE, leftover, null, null, EXTRA_SNAP_PENDING, targetW, true, true);
            } else {
                // Idle snap: entity.snapTo sets exact position immediately, remainingTicks stays 0
                s.curr.include(k, 0, targetW, targetW, targetW, targetW, 0.0F, DECOUPLED_NONE, null, null, null, EXTRA_NONE, Double.NEGATIVE_INFINITY, false, false);
            }
            return;
        }

        // Active snap (r > 0): snapTo moves entity immediately to endPos (EXTRA_SNAP_PENDING until next tick).
        // Under adjustInterpolationTargetFromDeltas(), shifting both S and p by delta = end - p preserves
        // their relative offset: (S + delta) - (p + delta) == S - p. Storing shiftedBox = (end + relBounds)
        // in extraBounds and keeping pre-snap scratchBox2 strictly in extraPendingUnshifted guarantees:
        //  1) After tick(), the hitbox is tight around endPos (never spanning oldPos..newPos), and
        //  2) Subsequent positionSyncs never see oldPos and never trigger exponential re-snapping.
        boolean hasUnshiftedTrack = !replace || (isPendingSnap(extraMode) && decoupled);
        double unshiftedEndW = (decoupled && posMin < wMin)
                ? Math.min(prevTargetW, posMax + Math.max(0.0, prevTargetW - wMin))
                : prevTargetW;
        s.prefixRotUncertain[k] = true;
        s.prefixHasActiveSnap[k] = true;
        SteppedInterpolationUtils.clearBounds(s.scratchBox2);
        SteppedInterpolationUtils.clearBounds(s.scratchBox3);
        if (extra != null) {
            s.scratchBox2.encompass(extra);
        }
        if (existingPendingUnshifted != null) {
            s.scratchBox2.encompass(existingPendingUnshifted);
        }
        if (existingRel != null) {
            if (hasUnshiftedTrack) {
                s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, s.scratchBox2);
            }
            if (extraEndW < prevTargetW) {
                // Only newly appended unshifted step targets after the prior snap (never segFromBox)
                s.samplePrefixRawTargets(kPrev, Math.max(posMin, extraEndW), prevTargetW, s.scratchBox3);
                s.encompassPrefixEnd(kPrev, s.scratchBox3);
                s.scratchBox2.encompass(s.scratchBox3);
            }
        } else if (hasUnshiftedTrack) {
            s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, s.scratchBox2);
        } else if (extraEndW < prevTargetW) {
            s.samplePrefixRawTargets(kPrev, extraEndW, prevTargetW, s.scratchBox3);
            s.encompassPrefixEnd(kPrev, s.scratchBox3);
            s.scratchBox2.encompass(s.scratchBox3);
        }
        s.scratchBox2.encompass(preSnapBox);

        SimpleCollisionBox relBounds;
        if (existingRel != null) {
            relBounds = existingRel.copy();
            if (hasUnshiftedTrack) {
                // Cover any unshifted branch merged into this bucket without mixing old targets with extra
                encompassUnshiftedSnapRel(s, kPrev, posMin, unshiftedEndW, prevTargetW, sBox, sSeg, null, relBounds);
            }
            if (s.scratchBox3.minX != Double.POSITIVE_INFINITY) {
                // New unshifted step targets appended after the prior snap come AFTER any p in scratchBox2,
                // so S - p is bounded by (T_new - scratchBox2) and (T_new - T_new), never (scratchBox2 - T_new).
                relBounds.encompass(s.scratchBox3.minX - s.scratchBox2.maxX, s.scratchBox3.minY - s.scratchBox2.maxY, s.scratchBox3.minZ - s.scratchBox2.maxZ);
                relBounds.encompass(s.scratchBox3.maxX - s.scratchBox2.minX, s.scratchBox3.maxY - s.scratchBox2.minY, s.scratchBox3.maxZ - s.scratchBox2.minZ);
                double ntdx = s.scratchBox3.maxX - s.scratchBox3.minX;
                double ntdy = s.scratchBox3.maxY - s.scratchBox3.minY;
                double ntdz = s.scratchBox3.maxZ - s.scratchBox3.minZ;
                relBounds.encompass(-ntdx, -ntdy, -ntdz);
                relBounds.encompass(ntdx, ntdy, ntdz);
            }
        } else {
            relBounds = new SimpleCollisionBox(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false);
            if (hasUnshiftedTrack) {
                encompassUnshiftedSnapRel(s, kPrev, posMin, unshiftedEndW, prevTargetW, sBox, sSeg, extra, relBounds);
                if (extra != null && isToTarget(extraMode)) {
                    double px = s.prefixPointX[kPrev];
                    double py = s.prefixPointY[kPrev];
                    double pz = s.prefixPointZ[kPrev];
                    relBounds.encompass(px - preSnapBox.maxX, py - preSnapBox.maxY, pz - preSnapBox.maxZ);
                    relBounds.encompass(px - preSnapBox.minX, py - preSnapBox.minY, pz - preSnapBox.minZ);
                }
                if (s.clampToWorldLimit && s.hasOutOfLimitCoords) {
                    // Clamping modifies entity.position() after interpolate(), leaving currentStepPosRot unclamped
                    SteppedInterpolationUtils.clearBounds(s.scratchBox3);
                    s.samplePrefixRawTargets(kPrev, posMin, unshiftedEndW, s.scratchBox3);
                    if (unshiftedEndW >= prevTargetW) {
                        s.encompassPrefixEnd(kPrev, s.scratchBox3);
                    }
                    if (extra != null) {
                        s.scratchBox3.encompass(extra);
                    }
                    if (s.scratchBox3.minX != Double.POSITIVE_INFINITY) {
                        relBounds.encompass(s.scratchBox3.minX - preSnapBox.maxX, s.scratchBox3.minY - preSnapBox.maxY, s.scratchBox3.minZ - preSnapBox.maxZ);
                        relBounds.encompass(s.scratchBox3.maxX - preSnapBox.minX, s.scratchBox3.maxY - preSnapBox.minY, s.scratchBox3.maxZ - preSnapBox.minZ);
                    }
                }
            } else {
                if (s.scratchBox3.minX != Double.POSITIVE_INFINITY) {
                    double ntdx = s.scratchBox3.maxX - s.scratchBox3.minX;
                    double ntdy = s.scratchBox3.maxY - s.scratchBox3.minY;
                    double ntdz = s.scratchBox3.maxZ - s.scratchBox3.minZ;
                    relBounds.encompass(-ntdx, -ntdy, -ntdz);
                    relBounds.encompass(ntdx, ntdy, ntdz);
                }
                if (extra != null) {
                    s.scratchBox3.encompass(extra);
                }
                if (s.scratchBox3.minX != Double.POSITIVE_INFINITY) {
                    relBounds.encompass(s.scratchBox3.minX - preSnapBox.maxX, s.scratchBox3.minY - preSnapBox.maxY, s.scratchBox3.minZ - preSnapBox.maxZ);
                    relBounds.encompass(s.scratchBox3.maxX - preSnapBox.minX, s.scratchBox3.maxY - preSnapBox.minY, s.scratchBox3.maxZ - preSnapBox.minZ);
                }
            }
        }

        // Shifted branch lands strictly in (end + relBounds) U {end}
        SimpleCollisionBox shiftedBox = new SimpleCollisionBox(
                endX + relBounds.minX, endY + relBounds.minY, endZ + relBounds.minZ,
                endX + relBounds.maxX, endY + relBounds.maxY, endZ + relBounds.maxZ,
                false
        );
        shiftedBox.encompass(endX, endY, endZ);
        expandDoubleUlp(shiftedBox);
        s.track.encompassTrackHull(shiftedBox);

        // Shifted target also satisfies target' = end + (target - p) in end + relBounds
        s.prefixTargetBox[k].encompass(endX + relBounds.minX, endY + relBounds.minY, endZ + relBounds.minZ);
        s.prefixTargetBox[k].encompass(endX + relBounds.maxX, endY + relBounds.maxY, endZ + relBounds.maxZ);
        s.track.encompassTrackHull(s.prefixTargetBox[k]);

        double wShift = targetW - prevTargetW;
        double nwMin = Math.min(targetW, wMin + wShift);
        double nwMax = Math.min(targetW, wMax + wShift);
        if (c == 0) {
            // Uncertain tick (mayActiveTicks > 0): 0 ticks may elapse before next move, so keep unshifted hull
            // and keep the pending-snap flag so a same-tick non-snap move cancels adjustInterpolationTargetFromDeltas.
            shiftedBox.encompass(s.scratchBox2);
            s.track.encompassTrackHull(shiftedBox);
            s.curr.include(k, 0, nwMin, nwMax, nwMin, nwMax, mayActiveTicks, DECOUPLED_NONE, shiftedBox, relBounds, null, EXTRA_SHIFTED_AND_PENDING, targetW, true, true);
        } else if (hasUnshiftedTrack && (extra == null || isToTarget(extraMode)) && wMin >= posMin && posMin < prevTargetW) {
            // Pre-snap bucket had unshifted 1D track segments (plus optional EXTRA_TO_TARGET):
            // Branch B (noCollision == false) stays on [posMin, posMax] (decoupled from shifted w) while
            // Branch A (noCollision == true) stays tight in shiftedBox.
            SimpleCollisionBox carriedUnshifted = existingPendingUnshifted != null ? existingPendingUnshifted.copy() : null;
            if (extra != null) {
                if (carriedUnshifted == null) {
                    carriedUnshifted = extra.copy();
                } else {
                    carriedUnshifted.encompass(extra);
                }
            }
            if (carriedUnshifted != null) {
                s.track.encompassTrackHull(carriedUnshifted);
            }
            SimpleCollisionBox shiftedTerminal = null;
            if (existingRel == null && extra == null && s.prefixTargetBox[kPrev] == null && !(s.clampToWorldLimit && s.hasOutOfLimitCoords)) {
                // Clean active snap: adjustInterpolationTargetFromDeltas shifts the final step E (prefixEnd[kPrev])
                // by delta = end - oldPos (oldPos in preSnapBox), so Branch A's terminal target is end + (E - preSnapBox).
                SimpleCollisionBox endBox = s.prefixEndBox[kPrev];
                double eMinX = endBox == null ? s.prefixPointX[kPrev] : endBox.minX;
                double eMinY = endBox == null ? s.prefixPointY[kPrev] : endBox.minY;
                double eMinZ = endBox == null ? s.prefixPointZ[kPrev] : endBox.minZ;
                double eMaxX = endBox == null ? s.prefixPointX[kPrev] : endBox.maxX;
                double eMaxY = endBox == null ? s.prefixPointY[kPrev] : endBox.maxY;
                double eMaxZ = endBox == null ? s.prefixPointZ[kPrev] : endBox.maxZ;
                shiftedTerminal = new SimpleCollisionBox(
                        endX + eMinX - preSnapBox.maxX, endY + eMinY - preSnapBox.maxY, endZ + eMinZ - preSnapBox.maxZ,
                        endX + eMaxX - preSnapBox.minX, endY + eMaxY - preSnapBox.minY, endZ + eMaxZ - preSnapBox.minZ,
                        false
                );
                expandDoubleUlp(shiftedTerminal);
            }
            s.curr.include(k, c, nwMin, nwMax, posMin, posMax, mayActiveTicks, (byte) (decoupledKind | DECOUPLED_SNAP), shiftedBox, relBounds, carriedUnshifted, shiftedTerminal, EXTRA_SNAP_PENDING, targetW, true, true);
            if (sBox != null && sSeg >= s.track.segHead && posMin < s.track.segCumStart[sSeg] + s.track.segWeight[sSeg]) {
                InterpolationDelivery.includeStartBox(s, s.curr, k, c, sBox, sSeg, sContracted, false);
            }
        } else {
            // Pre-snap bucket was already replaced by an earlier extra (e.g. chained snap or to-target hull):
            // keep old extra in pendingUnshifted for in-flight positions, and track terminal bounds separately
            // when the unshifted branch's endpoint is tighter than its full in-flight hull.
            SimpleCollisionBox unshiftedCopy = s.scratchBox2.copy();
            s.track.encompassTrackHull(unshiftedCopy);
            SimpleCollisionBox termBox = null;
            if (isToTarget(extraMode)) {
                termBox = shiftedBox.copy();
                s.encompassPrefixEnd(kPrev, termBox);
            } else if (!hasUnshiftedTrack && extraMode == EXTRA_SHIFTED && extraEndW >= prevTargetW && existingTerminal != null) {
                termBox = shiftedBox.copy();
                termBox.encompass(existingTerminal);
            }
            s.curr.include(k, c, nwMin, nwMax, nwMin, nwMax, mayActiveTicks, DECOUPLED_NONE, shiftedBox, relBounds, unshiftedCopy, termBox, EXTRA_SNAP_PENDING, targetW, true, true);
        }
    }

    static void encompassUnshiftedSnapRel(SteppedEntityInterpolationV26_4 s, int k, double posMin, double unshiftedEndW, double prevTargetW, @Nullable SimpleCollisionBox sBox, int sSeg, @Nullable SimpleCollisionBox extraTargets, SimpleCollisionBox relBounds) {
        boolean includePrefixEnd = unshiftedEndW >= prevTargetW;
        double eMinX = Double.POSITIVE_INFINITY;
        double eMinY = Double.POSITIVE_INFINITY;
        double eMinZ = Double.POSITIVE_INFINITY;
        double eMaxX = Double.NEGATIVE_INFINITY;
        double eMaxY = Double.NEGATIVE_INFINITY;
        double eMaxZ = Double.NEGATIVE_INFINITY;
        if (includePrefixEnd) {
            SimpleCollisionBox endBox = s.prefixEndBox[k];
            eMinX = endBox == null ? s.prefixPointX[k] : endBox.minX;
            eMinY = endBox == null ? s.prefixPointY[k] : endBox.minY;
            eMinZ = endBox == null ? s.prefixPointZ[k] : endBox.minZ;
            eMaxX = endBox == null ? s.prefixPointX[k] : endBox.maxX;
            eMaxY = endBox == null ? s.prefixPointY[k] : endBox.maxY;
            eMaxZ = endBox == null ? s.prefixPointZ[k] : endBox.maxZ;
        }
        boolean hasExtraEnd = eMinX != Double.POSITIVE_INFINITY;

        double tMinX = eMinX;
        double tMinY = eMinY;
        double tMinZ = eMinZ;
        double tMaxX = eMaxX;
        double tMaxY = eMaxY;
        double tMaxZ = eMaxZ;

        int minSeg = Math.max(s.track.segHead, s.prefixEpochSeg[k]);
        int maxSeg = includePrefixEnd
                ? s.prefixSegEnd[k]
                : s.track.findFirstSegmentStartingAtOrAfter(minSeg, s.prefixSegEnd[k], unshiftedEndW);
        int firstSeg = s.track.findFirstSegmentAtOrAfter(minSeg, maxSeg, posMin);
        if (firstSeg < maxSeg) {
            double firstStart = s.track.segCumStart[firstSeg];
            double firstEnd = firstStart + s.track.segWeight[firstSeg];
            if (posMin > firstStart || (sBox != null && sSeg == firstSeg)) {
                double hiFirst = Math.max(posMin, Math.min(unshiftedEndW, firstEnd));
                SteppedInterpolationUtils.clearBounds(s.scratchBox4);
                if (sBox != null && sSeg == firstSeg) {
                    s.track.sampleSingleSegmentWithFromBox(firstSeg, posMin, hiFirst, sBox, firstSeg > minSeg, s.scratchBox4);
                } else {
                    s.track.sampleSegmentRange(posMin, hiFirst, firstSeg, firstSeg + 1, s.scratchBox4);
                }
                SimpleCollisionBox firstTo = s.track.segToBox[firstSeg];
                double ftMinX = firstTo == null ? s.track.segToX[firstSeg] : firstTo.minX;
                double ftMinY = firstTo == null ? s.track.segToY[firstSeg] : firstTo.minY;
                double ftMinZ = firstTo == null ? s.track.segToZ[firstSeg] : firstTo.minZ;
                double ftMaxX = firstTo == null ? s.track.segToX[firstSeg] : firstTo.maxX;
                double ftMaxY = firstTo == null ? s.track.segToY[firstSeg] : firstTo.maxY;
                double ftMaxZ = firstTo == null ? s.track.segToZ[firstSeg] : firstTo.maxZ;
                if (ftMinX < tMinX) tMinX = ftMinX;
                if (ftMinY < tMinY) tMinY = ftMinY;
                if (ftMinZ < tMinZ) tMinZ = ftMinZ;
                if (ftMaxX > tMaxX) tMaxX = ftMaxX;
                if (ftMaxY > tMaxY) tMaxY = ftMaxY;
                if (ftMaxZ > tMaxZ) tMaxZ = ftMaxZ;

                if (firstSeg + 1 < maxSeg) {
                    s.track.querySnapTree(firstSeg + 1, maxSeg);
                    relBounds.encompass(s.track.qRMinX, s.track.qRMinY, s.track.qRMinZ);
                    relBounds.encompass(s.track.qRMaxX, s.track.qRMaxY, s.track.qRMaxZ);
                    if (hasExtraEnd) {
                        relBounds.encompass(eMinX - s.track.qPMaxX, eMinY - s.track.qPMaxY, eMinZ - s.track.qPMaxZ);
                        relBounds.encompass(eMaxX - s.track.qPMinX, eMaxY - s.track.qPMinY, eMaxZ - s.track.qPMinZ);
                    }
                    if (s.track.qTMinX < tMinX) tMinX = s.track.qTMinX;
                    if (s.track.qTMinY < tMinY) tMinY = s.track.qTMinY;
                    if (s.track.qTMinZ < tMinZ) tMinZ = s.track.qTMinZ;
                    if (s.track.qTMaxX > tMaxX) tMaxX = s.track.qTMaxX;
                    if (s.track.qTMaxY > tMaxY) tMaxY = s.track.qTMaxY;
                    if (s.track.qTMaxZ > tMaxZ) tMaxZ = s.track.qTMaxZ;
                }

                if (s.scratchBox4.minX != Double.POSITIVE_INFINITY && tMinX != Double.POSITIVE_INFINITY) {
                    relBounds.encompass(tMinX - s.scratchBox4.maxX, tMinY - s.scratchBox4.maxY, tMinZ - s.scratchBox4.maxZ);
                    relBounds.encompass(tMaxX - s.scratchBox4.minX, tMaxY - s.scratchBox4.minY, tMaxZ - s.scratchBox4.minZ);
                }

                if (sBox != null && sSeg > firstSeg && sSeg < maxSeg) {
                    double stMinX = eMinX;
                    double stMinY = eMinY;
                    double stMinZ = eMinZ;
                    double stMaxX = eMaxX;
                    double stMaxY = eMaxY;
                    double stMaxZ = eMaxZ;
                    s.track.querySnapTree(sSeg, maxSeg);
                    if (s.track.qTMinX < stMinX) stMinX = s.track.qTMinX;
                    if (s.track.qTMinY < stMinY) stMinY = s.track.qTMinY;
                    if (s.track.qTMinZ < stMinZ) stMinZ = s.track.qTMinZ;
                    if (s.track.qTMaxX > stMaxX) stMaxX = s.track.qTMaxX;
                    if (s.track.qTMaxY > stMaxY) stMaxY = s.track.qTMaxY;
                    if (s.track.qTMaxZ > stMaxZ) stMaxZ = s.track.qTMaxZ;
                    relBounds.encompass(stMinX - sBox.maxX, stMinY - sBox.maxY, stMinZ - sBox.maxZ);
                    relBounds.encompass(stMaxX - sBox.minX, stMaxY - sBox.minY, stMaxZ - sBox.minZ);
                }
            } else {
                s.track.querySnapTree(firstSeg, maxSeg);
                // U_{firstSeg <= s <= s' < maxSeg} (segTo[s'] - segP[s])
                relBounds.encompass(s.track.qRMinX, s.track.qRMinY, s.track.qRMinZ);
                relBounds.encompass(s.track.qRMaxX, s.track.qRMaxY, s.track.qRMaxZ);
                if (hasExtraEnd) {
                    // Final target relative to any p in [firstSeg, maxSeg)
                    relBounds.encompass(eMinX - s.track.qPMaxX, eMinY - s.track.qPMaxY, eMinZ - s.track.qPMaxZ);
                    relBounds.encompass(eMaxX - s.track.qPMinX, eMaxY - s.track.qPMinY, eMaxZ - s.track.qPMinZ);
                }
                if (s.track.qTMinX < tMinX) tMinX = s.track.qTMinX;
                if (s.track.qTMinY < tMinY) tMinY = s.track.qTMinY;
                if (s.track.qTMinZ < tMinZ) tMinZ = s.track.qTMinZ;
                if (s.track.qTMaxX > tMaxX) tMaxX = s.track.qTMaxX;
                if (s.track.qTMaxY > tMaxY) tMaxY = s.track.qTMaxY;
                if (s.track.qTMaxZ > tMaxZ) tMaxZ = s.track.qTMaxZ;

                // Per-bucket startImmediately startBox is a starting position p on sSeg: cover T[sSeg..maxSeg) - sBox
                if (sBox != null && sSeg > firstSeg && sSeg < maxSeg) {
                    double stMinX = eMinX;
                    double stMinY = eMinY;
                    double stMinZ = eMinZ;
                    double stMaxX = eMaxX;
                    double stMaxY = eMaxY;
                    double stMaxZ = eMaxZ;
                    s.track.querySnapTree(sSeg, maxSeg);
                    if (s.track.qTMinX < stMinX) stMinX = s.track.qTMinX;
                    if (s.track.qTMinY < stMinY) stMinY = s.track.qTMinY;
                    if (s.track.qTMinZ < stMinZ) stMinZ = s.track.qTMinZ;
                    if (s.track.qTMaxX > stMaxX) stMaxX = s.track.qTMaxX;
                    if (s.track.qTMaxY > stMaxY) stMaxY = s.track.qTMaxY;
                    if (s.track.qTMaxZ > stMaxZ) stMaxZ = s.track.qTMaxZ;
                    relBounds.encompass(stMinX - sBox.maxX, stMinY - sBox.maxY, stMinZ - sBox.maxZ);
                    relBounds.encompass(stMaxX - sBox.minX, stMaxY - sBox.minY, stMaxZ - sBox.minZ);
                }
            }
        }

        if (extraTargets != null) {
            // extraTargets (e.g. EXTRA_TO_TARGET with existingRel == null) bounds possible starting positions p
            // heading toward step targets T (never unordered extraTargets - extraTargets).
            if (tMinX != Double.POSITIVE_INFINITY) {
                relBounds.encompass(tMinX - extraTargets.maxX, tMinY - extraTargets.maxY, tMinZ - extraTargets.maxZ);
                relBounds.encompass(tMaxX - extraTargets.minX, tMaxY - extraTargets.minY, tMaxZ - extraTargets.minZ);
            }
        } else if (firstSeg >= maxSeg && includePrefixEnd && s.prefixEndBox[k] != null) {
            SimpleCollisionBox endBox = s.prefixEndBox[k];
            double edx = endBox.maxX - endBox.minX;
            double edy = endBox.maxY - endBox.minY;
            double edz = endBox.maxZ - endBox.minZ;
            relBounds.encompass(-edx, -edy, -edz);
            relBounds.encompass(edx, edy, edz);
        }
    }


    static SimpleCollisionBox cancelPendingSnapRel(SteppedEntityInterpolationV26_4 s, @Nullable SimpleCollisionBox rel, SimpleCollisionBox extra, int kPrev) {
        // When a non-snap startInterpolating arrives on the same tick after snapTo(E), vanilla overwrites
        // currentStepPosRot with E without shifting remainingSteps (still inside extra). Subsequent snaps
        // will shift remainingSteps relative to E, giving offsets in (extra - E) and (E - extra).
        SimpleCollisionBox nextRel = rel == null ? new SimpleCollisionBox(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false) : rel.copy();
        double px = s.prefixPointX[kPrev];
        double py = s.prefixPointY[kPrev];
        double pz = s.prefixPointZ[kPrev];
        nextRel.encompass(extra.minX - px, extra.minY - py, extra.minZ - pz);
        nextRel.encompass(extra.maxX - px, extra.maxY - py, extra.maxZ - pz);
        nextRel.encompass(px - extra.maxX, py - extra.maxY, pz - extra.maxZ);
        nextRel.encompass(px - extra.minX, py - extra.minY, pz - extra.minZ);
        return nextRel;
    }


    static void clampBucketReliable(SteppedEntityInterpolationV26_4 s, InterpolationBucketTable table, int k, int c) {
        int slot = k * table.stride + c;
        double wMin = table.wMin[slot];
        if (wMin == Double.POSITIVE_INFINITY) {
            return;
        }
        double posMin = table.posMin[slot];
        double posMax = table.posMax[slot];
        SimpleCollisionBox extra = table.extraBounds == null ? null : table.extraBounds[slot];
        SimpleCollisionBox rel = table.extraRelBounds == null ? null : table.extraRelBounds[slot];
        byte extraMode = table.extraMode == null ? EXTRA_NONE : table.extraMode[slot];
        boolean replace = table.replaceWithExtra != null && table.replaceWithExtra[slot];
        SimpleCollisionBox sBox = table.startBox == null ? null : table.startBox[slot];
        int sSeg = table.startSeg == null ? -1 : table.startSeg[slot];

        // Compute raw unclamped bounds from raw segment coordinates ONLY (never prior clamp extra or segFromBox)
        // so repeated border clamping never feeds back into itself across ticks or consecutive moves.
        SteppedInterpolationUtils.clearBounds(s.scratchBox2);
        s.samplePrefixRawSegmentCoords(k, posMin, s.prefixEndW[k], s.scratchBox2);
        if (rel != null && extra != null) {
            s.scratchBox2.encompass(extra);
        }

        s.sampleBucket(k, c, posMin, posMax, sBox, sSeg, extra, extraMode, replace, s.scratchBox);
        if (withinWorldLimit(s.scratchBox) && (c == 0 || withinWorldLimit(s.scratchBox2))) {
            return;
        }

        SimpleCollisionBox clamped = new SimpleCollisionBox(
                clampCoordinate(s.scratchBox.minX),
                s.scratchBox.minY,
                clampCoordinate(s.scratchBox.minZ),
                clampCoordinate(s.scratchBox.maxX),
                s.scratchBox.maxY,
                clampCoordinate(s.scratchBox.maxZ),
                false
        );

        if (c > 0) {
            // Monotone clamp-shift invariant: each clamp shifts remaining steps strictly inward toward +-MAX,
            // so total cumulative shift is bounded by [MAX - rawMax, -MAX - rawMin] (at most 2x if an older
            // step lingers behind a newer out-of-bounds move for <= 1 tick before being popped).
            double shiftMinX = Math.min(0.0, MAX_PLAYER_POSITION - s.scratchBox2.maxX);
            double shiftMaxX = Math.max(0.0, -MAX_PLAYER_POSITION - s.scratchBox2.minX);
            double shiftMinZ = Math.min(0.0, MAX_PLAYER_POSITION - s.scratchBox2.maxZ);
            double shiftMaxZ = Math.max(0.0, -MAX_PLAYER_POSITION - s.scratchBox2.minZ);

            clamped.encompass(
                    clampCoordinate(s.scratchBox2.minX + 2.0 * shiftMinX),
                    s.scratchBox2.minY,
                    clampCoordinate(s.scratchBox2.minZ + 2.0 * shiftMinZ)
            );
            clamped.encompass(
                    clampCoordinate(s.scratchBox2.maxX + 2.0 * shiftMaxX),
                    s.scratchBox2.maxY,
                    clampCoordinate(s.scratchBox2.maxZ + 2.0 * shiftMaxZ)
            );
            widenTargetBoxByClamp(s, k, 2.0 * shiftMinX, 2.0 * shiftMaxX, 2.0 * shiftMinZ, 2.0 * shiftMaxZ);
        }

        s.track.encompassTrackHull(clamped);
        table.setExtraReplace(slot, clamped, rel, EXTRA_SHIFTED, s.prefixEndW[k], true);
    }

    static void clampBucketUncertain(SteppedEntityInterpolationV26_4 s, InterpolationBucketTable table, int k, int c) {
        int slot = k * table.stride + c;
        double wMin = table.wMin[slot];
        if (wMin == Double.POSITIVE_INFINITY) {
            return;
        }
        double posMin = table.posMin[slot];
        double posMax = table.posMax[slot];
        SimpleCollisionBox extra = table.extraBounds == null ? null : table.extraBounds[slot];
        SimpleCollisionBox rel = table.extraRelBounds == null ? null : table.extraRelBounds[slot];
        byte extraMode = table.extraMode == null ? EXTRA_NONE : table.extraMode[slot];
        boolean replace = table.replaceWithExtra != null && table.replaceWithExtra[slot];
        SimpleCollisionBox sBox = table.startBox == null ? null : table.startBox[slot];
        int sSeg = table.startSeg == null ? -1 : table.startSeg[slot];

        SteppedInterpolationUtils.clearBounds(s.scratchBox2);
        s.samplePrefixRawSegmentCoords(k, posMin, s.prefixEndW[k], s.scratchBox2);
        if (rel != null && extra != null) {
            s.scratchBox2.encompass(extra);
        }

        s.sampleBucket(k, c, posMin, posMax, sBox, sSeg, extra, extraMode, replace, s.scratchBox);
        if (withinWorldLimit(s.scratchBox) && withinWorldLimit(s.scratchBox2)) {
            return;
        }

        // Uncertain tick: may have ticked 0 times (unclamped) or >= 1 times (clamped, plus shifted only if active)
        SimpleCollisionBox merged = s.scratchBox.copy();
        merged.encompass(
                clampCoordinate(s.scratchBox.minX),
                s.scratchBox.minY,
                clampCoordinate(s.scratchBox.minZ)
        );
        merged.encompass(
                clampCoordinate(s.scratchBox.maxX),
                s.scratchBox.maxY,
                clampCoordinate(s.scratchBox.maxZ)
        );
        if (table.mayActiveTicks[slot] > 0.0F) {
            double shiftMinX = 2.0 * Math.min(0.0, MAX_PLAYER_POSITION - s.scratchBox2.maxX);
            double shiftMaxX = 2.0 * Math.max(0.0, -MAX_PLAYER_POSITION - s.scratchBox2.minX);
            double shiftMinZ = 2.0 * Math.min(0.0, MAX_PLAYER_POSITION - s.scratchBox2.maxZ);
            double shiftMaxZ = 2.0 * Math.max(0.0, -MAX_PLAYER_POSITION - s.scratchBox2.minZ);
            merged.encompass(
                    clampCoordinate(s.scratchBox2.minX + shiftMinX),
                    s.scratchBox2.minY,
                    clampCoordinate(s.scratchBox2.minZ + shiftMinZ)
            );
            merged.encompass(
                    clampCoordinate(s.scratchBox2.maxX + shiftMaxX),
                    s.scratchBox2.maxY,
                    clampCoordinate(s.scratchBox2.maxZ + shiftMaxZ)
            );
            widenTargetBoxByClamp(s, k, shiftMinX, shiftMaxX, shiftMinZ, shiftMaxZ);
        }
        s.track.encompassTrackHull(merged);
        table.setExtraReplace(slot, merged, rel, EXTRA_SHIFTED, s.prefixEndW[k], true);
    }

    static void widenTargetBoxByClamp(SteppedEntityInterpolationV26_4 s, int k, double shiftMinX, double shiftMaxX, double shiftMinZ, double shiftMaxZ) {
        SimpleCollisionBox targetBox = s.prefixTargetBox[k];
        if (targetBox == null) {
            targetBox = new SimpleCollisionBox(
                    s.prefixTargetX[k], s.prefixTargetY[k], s.prefixTargetZ[k],
                    s.prefixTargetX[k], s.prefixTargetY[k], s.prefixTargetZ[k],
                    false
            );
            s.prefixTargetBox[k] = targetBox;
        } else if (targetBox == s.prefixEndBox[k]) {
            targetBox = targetBox.copy();
            s.prefixTargetBox[k] = targetBox;
        }
        // Idempotent widening relative to base target so repeated ticks never compound shifts
        targetBox.encompass(s.prefixTargetX[k] + shiftMinX, s.prefixTargetY[k], s.prefixTargetZ[k] + shiftMinZ);
        targetBox.encompass(s.prefixTargetX[k] + shiftMaxX, s.prefixTargetY[k], s.prefixTargetZ[k] + shiftMaxZ);
        s.track.encompassTrackHull(targetBox);
    }

}
