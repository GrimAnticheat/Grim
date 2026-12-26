package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.data.interpolation.stepped.SteppedInterpolationUtils;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;

import static ac.grim.grimac.utils.data.interpolation.stepped.v26_4.InterpolationBucketTable.*;
import static ac.grim.grimac.utils.data.interpolation.stepped.v26_4.InterpolationGeometry.*;

/**
 * Pending movement prefix delivery, duplicate/rotation-only/startImmediately transitions, and start-box
 * merging/spilling for {@link SteppedEntityInterpolationV26_4}.
 */
final class InterpolationDelivery {

    private InterpolationDelivery() {
    }

    static void spillStartBoxToExtra(SteppedEntityInterpolationV26_4 s, InterpolationBucketTable table, int k, int c, int seg, SimpleCollisionBox box) {
        SimpleCollisionBox hull = s.track.contractStartBox(seg, box, 0.0, 1.0);
        double endW = s.track.segCumStart[seg] + s.track.segWeight[seg];
        int slot = k * table.stride + c;
        table.ensureExtraArrays();
        if (table.extraBounds[slot] == null) {
            table.extraBounds[slot] = hull;
            table.extraRelBounds[slot] = null;
            table.extraPendingUnshifted[slot] = null;
            table.extraTerminalBounds[slot] = null;
            table.extraMode[slot] = EXTRA_TO_TARGET_BOUNDED;
            table.extraEndW[slot] = endW;
            table.replaceWithExtra[slot] = false;
        } else {
            table.extraBounds[slot].encompass(hull);
            table.extraTerminalBounds[slot] = null;
            if (isPendingSnap(table.extraMode[slot])) {
                table.extraBounds[slot].encompass(s.prefixPointX[k], s.prefixPointY[k], s.prefixPointZ[k]);
                table.extraMode[slot] = EXTRA_SHIFTED_AND_PENDING;
                if (endW > table.extraEndW[slot]) {
                    table.extraEndW[slot] = endW;
                }
            } else {
                if (endW > table.extraEndW[slot]) {
                    if (table.extraMode[slot] == EXTRA_SHIFTED) {
                        table.extraMode[slot] = EXTRA_TO_TARGET_BOUNDED;
                    }
                    table.extraEndW[slot] = endW;
                }
                if (table.extraMode[slot] == EXTRA_TO_TARGET) {
                    table.extraMode[slot] = EXTRA_TO_TARGET_BOUNDED;
                }
            }
            table.replaceWithExtra[slot] = false;
        }
        s.track.encompassTrackHull(hull);
    }

    static void includeStartBox(SteppedEntityInterpolationV26_4 s, InterpolationBucketTable table, int k, int c, SimpleCollisionBox inStartBox, int inStartSeg, boolean inContracted, boolean takeOwnership) {
        table.ensureStartArrays();
        int slot = k * table.stride + c;
        SimpleCollisionBox existing = table.startBox[slot];
        if (existing == null) {
            table.startBox[slot] = takeOwnership ? inStartBox : inStartBox.copy();
            table.startSeg[slot] = inStartSeg;
            table.startContracted[slot] = inContracted;
        } else if (table.startSeg[slot] == inStartSeg) {
            existing.encompass(inStartBox);
            if (inContracted) {
                table.startContracted[slot] = true;
            }
        } else {
            // Different startImmediately/idleStart segments merged into one slot:
            // an uncontracted box anchored at segCumStart[seg] spills cleanly to segFromBox (zero extraEndW bump,
            // zero segToBox mutation); only already-contracted boxes spill to per-bucket extraBounds.
            if (!inContracted) {
                s.encompassSegmentFromBox(inStartSeg, inStartBox);
            } else if (!table.startContracted[slot]) {
                s.encompassSegmentFromBox(table.startSeg[slot], existing);
                table.startBox[slot] = takeOwnership ? inStartBox : inStartBox.copy();
                table.startSeg[slot] = inStartSeg;
                table.startContracted[slot] = true;
            } else {
                int existingSeg = table.startSeg[slot];
                table.startBox[slot] = null;
                table.startSeg[slot] = -1;
                table.startContracted[slot] = false;
                spillStartBoxToExtra(s, table, k, c, existingSeg, existing);
                spillStartBoxToExtra(s, table, k, c, inStartSeg, inStartBox);
            }
        }
    }

    static void deliverPrefixes(SteppedEntityInterpolationV26_4 s) {
        for (int m = s.deliveredPendingCount; m < s.pendingCount; m++) {
            deliverMovement(s, m);
        }
        s.deliveredPendingCount = s.pendingCount;
    }


    static void deliverMovement(SteppedEntityInterpolationV26_4 s, int m) {
        int kPrev = m;
        int k = m + 1;
        int clockCount = s.curr.clockCount;
        int interpSlot = s.curr.findOrAddClockSlot((float) s.interpolationTicks);
        // findOrAddClockSlot may have reallocated curr arrays; read references after
        int stride = s.curr.stride;
        int prevRowBase = kPrev * stride;

        boolean posSync = s.movPositionSync[m] && s.movHasPos[m];
        boolean isDup = s.movIsDuplicate[m];
        boolean mayDup = s.movMayBeDuplicate[m];
        boolean startImm = s.movStartImmediately[m];
        boolean ambiguous = s.movAmbiguousSteppedOrLinear[m];
        double endX = s.movEndX[m];
        double endY = s.movEndY[m];
        double endZ = s.movEndZ[m];
        double prevTargetW = s.prefixEndW[kPrev];
        double targetW = s.prefixEndW[k];
        int firstSeg = s.movSegStart[m];
        boolean hasSegments = firstSeg < s.movSegEnd[m];
        boolean checkSnap = posSync && s.track.maxDistanceSquaredTrackHull(endX, endY, endZ) > SNAP_DISTANCE_SQUARED;
        if (!s.movHasPos[m]) {
            // Refresh pre-snap metadata from kPrev in case an earlier snap was delivered lazily after begin()
            s.prefixPreSnapTargetBox[k] = s.prefixPreSnapTargetBox[kPrev] == null ? null : s.prefixPreSnapTargetBox[kPrev].copy();
            s.prefixPreSnapYaw[k] = s.prefixPreSnapYaw[kPrev];
            s.prefixPreSnapPitch[k] = s.prefixPreSnapPitch[kPrev];
            s.prefixPreSnapRotUncertain[k] = s.prefixPreSnapRotUncertain[kPrev];
        }

        for (int c = 0; c < clockCount; c++) {
            int prevSlot = prevRowBase + c;
            double wMin = s.curr.wMin[prevSlot];
            if (wMin == Double.POSITIVE_INFINITY) {
                continue;
            }
            double wMax = s.curr.wMax[prevSlot];
            double posMin = s.curr.posMin[prevSlot];
            double posMax = s.curr.posMax[prevSlot];
            double nonPauseWMin = s.curr.nonPauseWMin[prevSlot];
            double pauseFloor = s.curr.pauseFloor[prevSlot];
            float mayActiveTicks = c == 0 ? s.curr.mayActiveTicks[prevSlot] : 0.0F;
            boolean mayActive = mayActiveTicks > 0.0F;
            byte decoupledKind = s.curr.decoupledKind[prevSlot];
            boolean decoupled = decoupledKind != DECOUPLED_NONE;
            SimpleCollisionBox extra = s.curr.extraBounds == null ? null : s.curr.extraBounds[prevSlot];
            SimpleCollisionBox rel = s.curr.extraRelBounds == null ? null : s.curr.extraRelBounds[prevSlot];
            SimpleCollisionBox pendingUnshifted = s.curr.extraPendingUnshifted == null ? null : s.curr.extraPendingUnshifted[prevSlot];
            SimpleCollisionBox extraTerminal = s.curr.extraTerminalBounds == null ? null : s.curr.extraTerminalBounds[prevSlot];
            byte extraMode = s.curr.extraMode == null ? EXTRA_NONE : s.curr.extraMode[prevSlot];
            double extraEndW = s.curr.extraEndW == null ? Double.NEGATIVE_INFINITY : s.curr.extraEndW[prevSlot];
            boolean replace = s.curr.replaceWithExtra != null && s.curr.replaceWithExtra[prevSlot];
            SimpleCollisionBox sBox = s.curr.startBox == null ? null : s.curr.startBox[prevSlot];
            int sSeg = s.curr.startSeg == null ? -1 : s.curr.startSeg[prevSlot];
            boolean sContracted = s.curr.startContracted != null && s.curr.startContracted[prevSlot];

            if (checkSnap) {
                s.sampleBucket(kPrev, c, posMin, posMax, sBox, sSeg, extra, extraMode, replace, s.scratchBox);
                // EntityPositionSync measures from entity.position() (scratchBox); TeleportEntity measures from
                // getClientPositionAndRotation() (interpolationData.position() when active, entity.position() when idle).
                boolean posMaySnap = maxDistanceSquared(s.scratchBox, endX, endY, endZ) > SNAP_DISTANCE_SQUARED;
                boolean posMustSnap = mustSnap(s.scratchBox, endX, endY, endZ);
                boolean targetMaySnap = false;
                boolean targetMustSnap = posMustSnap;
                if (c > 0 || mayActive) {
                    // After a snap ticks, adjustInterpolationTargetFromDeltas shifts interpolationData.position()
                    // into extra (shiftedBox). Under world-border clamping, extra holds the clamped position rather
                    // than the unclamped interpolation target, so always check prefixTargetBox when clamping is active.
                    SimpleCollisionBox tBox = (extra != null && extraMode == EXTRA_SHIFTED && replace && extraEndW >= prevTargetW
                            && !(s.clampToWorldLimit && s.hasOutOfLimitCoords))
                            ? (extraTerminal != null ? extraTerminal : extra)
                            : s.prefixTargetBox[kPrev];
                    if (tBox != null) {
                        targetMaySnap = maxDistanceSquared(tBox, endX, endY, endZ) > SNAP_DISTANCE_SQUARED;
                        targetMustSnap = mustSnap(tBox, endX, endY, endZ);
                    } else {
                        double dx = s.prefixTargetX[kPrev] - endX;
                        double dy = s.prefixTargetY[kPrev] - endY;
                        double dz = s.prefixTargetZ[kPrev] - endZ;
                        boolean far = dx * dx + dy * dy + dz * dz > SNAP_DISTANCE_SQUARED;
                        targetMaySnap = far;
                        targetMustSnap = far;
                    }
                }
                if (posMaySnap || targetMaySnap) {
                    InterpolationSnapHandler.handleSnapDelivery(s, m, kPrev, k, c, wMin, wMax, posMin, posMax, decoupledKind, sBox, sSeg, sContracted, extra, rel, pendingUnshifted, extraTerminal, extraMode, extraEndW, replace, mayActiveTicks, s.scratchBox);
                    if (posMustSnap && targetMustSnap) {
                        continue;
                    }
                }
            }

            boolean decoupledSnapBranch = extra != null
                    && (decoupledKind & (DECOUPLED_SNAP | DECOUPLED_DUP)) != 0
                    && (posMin < wMin || posMax < wMax);
            boolean decoupledDupNoExtra = extra == null
                    && (decoupledKind & DECOUPLED_DUP) != 0
                    && (posMin < wMin || posMax < wMax);
            double unshiftedEndW = (decoupledSnapBranch || decoupledDupNoExtra)
                    ? Math.min(prevTargetW, posMax + Math.max(0.0, prevTargetW - wMin))
                    : prevTargetW;

            if ((isDup && !hasSegments) || (mayDup && s.movTotalWeight[m] == 0 && !hasSegments)) {
                byte carryMode = (isPendingSnap(extraMode) && !s.samePrefixPoint(kPrev, k)) ? EXTRA_SHIFTED : extraMode;
                SimpleCollisionBox carryUnshifted = isPendingSnap(carryMode) ? pendingUnshifted : null;
                if (c == 0) {
                    // Idle (r == 0): vanilla accepts duplicate and adds stationary step of weight updateInterval.
                    // If entity stopped 1 ULP short on a rotOnly dup, vanilla retargets to entity.position().
                    if (!decoupledSnapBranch && !s.movHasPos[m] && posMin < prevTargetW) {
                        s.sampleBucket(kPrev, 0, posMin, posMax, sBox, sSeg, extra, extraMode, replace, s.scratchBox);
                        propagateShortStopEndBox(s, k, s.scratchBox);
                    }
                    double pauseW = targetW - s.updateInterval;
                    double nPosMin = decoupledSnapBranch ? pauseW : Math.min(targetW, posMin);
                    double dupEndW = extra != null && extraEndW >= prevTargetW ? targetW : extraEndW;
                    // Idle residual-step snap (c == 0 && !mayActive && extraMode == EXTRA_SNAP_PENDING):
                    // duplicate/rotOnly targets entity.position() == prefixPoint[k], so both residual and clean
                    // branches settle at prefixPoint[k] on finish (contract via EXTRA_TO_TARGET_BOUNDED, never sticky EXTRA_SHIFTED).
                    // Keep accRel from cancelPendingSnapRel so a second same-tick snap still shifts any queued residual step.
                    boolean idleLeftoverDup = !mayActive && extraMode == EXTRA_SNAP_PENDING;
                    byte accMode = idleLeftoverDup ? EXTRA_TO_TARGET_BOUNDED : (isPendingSnap(extraMode) ? EXTRA_SHIFTED : extraMode);
                    SimpleCollisionBox accExtra = extra;
                    SimpleCollisionBox accRel = rel;
                    boolean accOwned = false;
                    boolean accReplace = !idleLeftoverDup && replace && !decoupled;
                    if (extra != null && isPendingSnap(extraMode)) {
                        accExtra = InterpolationSnapHandler.buildCancelledSnapExtra(s, kPrev, posMin, unshiftedEndW, sBox, sSeg, extra, pendingUnshifted, decoupled);
                        accRel = InterpolationSnapHandler.cancelPendingSnapRel(s, rel, accExtra, kPrev);
                        accOwned = accExtra != extra;
                        if (!idleLeftoverDup && decoupledSnapBranch) {
                            accReplace = extraEndW >= prevTargetW && !(s.clampToWorldLimit && s.hasOutOfLimitCoords);
                        }
                    } else if (decoupledSnapBranch) {
                        accExtra = extra.copy();
                        s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, accExtra);
                        accOwned = true;
                        accReplace = extraEndW >= prevTargetW && !(s.clampToWorldLimit && s.hasOutOfLimitCoords);
                    }
                    SimpleCollisionBox accTerminal = null;
                    if (!idleLeftoverDup && !isPendingSnap(extraMode) && accMode == EXTRA_SHIFTED
                            && extraTerminal != null && extraEndW >= prevTargetW) {
                        if (!decoupledSnapBranch) {
                            accTerminal = extraTerminal;
                        } else if (s.prefixPreSnapTargetBox[kPrev] != null) {
                            accTerminal = extraTerminal.copy();
                            accTerminal.encompass(s.prefixPreSnapTargetBox[kPrev]);
                        }
                    }
                    s.curr.include(k, interpSlot, pauseW, pauseW, nPosMin, targetW, 0.0F, DECOUPLED_NONE, accExtra, accRel, null, accTerminal, accMode, dupEndW, accReplace, accOwned);
                    if (sBox != null && sSeg >= s.track.segHead && !decoupledSnapBranch && nPosMin < s.track.segCumStart[sSeg] + s.track.segWeight[sSeg]) {
                        includeStartBox(s, s.curr, k, interpSlot, sBox, sSeg, sContracted, false);
                    }
                    if (mayActive) {
                        SimpleCollisionBox ignExtra = (extra != null && isPendingSnap(extraMode) && !isPendingSnap(carryMode))
                                ? mergePendingUnshifted(extra, pendingUnshifted)
                                : extra;
                        s.curr.includeWithPause(k, 0, wMin, wMax, posMin, posMax, nonPauseWMin, pauseFloor, mayActiveTicks, decoupledKind, ignExtra, rel, carryUnshifted, extraTerminal, carryMode, dupEndW, replace, ignExtra != extra);
                        if (sBox != null && sSeg >= s.track.segHead && posMin < s.track.segCumStart[sSeg] + s.track.segWeight[sSeg]) {
                            includeStartBox(s, s.curr, k, 0, sBox, sSeg, sContracted, false);
                        }
                    }
                } else {
                    // Active (r > 0): vanilla ignores exact duplicate; if mayDup, vanilla may also accept
                    double ignEndW = extra != null && extraEndW >= prevTargetW ? targetW : extraEndW;
                    SimpleCollisionBox ignExtra = (extra != null && isPendingSnap(extraMode) && !isPendingSnap(carryMode))
                            ? mergePendingUnshifted(extra, pendingUnshifted)
                            : extra;
                    s.curr.includeWithPause(k, c, wMin, wMax, posMin, posMax, nonPauseWMin, pauseFloor, 0.0F, decoupledKind, ignExtra, rel, carryUnshifted, extraTerminal, carryMode, ignEndW, replace, ignExtra != extra);
                    if (sBox != null && sSeg >= s.track.segHead && posMin < s.track.segCumStart[sSeg] + s.track.segWeight[sSeg]) {
                        includeStartBox(s, s.curr, k, c, sBox, sSeg, sContracted, false);
                    }
                    if (mayDup) {
                        if (startImm) {
                            s.sampleBucket(kPrev, c, posMin, posMax, sBox, sSeg, extra, extraMode, replace, s.scratchBox);
                            SimpleCollisionBox startPause = s.scratchBox.copy();
                            startPause.encompass(endX, endY, endZ);
                            s.curr.include(k, interpSlot, targetW - s.updateInterval, targetW, targetW, targetW, 0.0F, DECOUPLED_NONE, startPause, null, null, EXTRA_TO_TARGET, targetW, false, true);
                        } else {
                            byte accMode = isPendingSnap(extraMode) ? EXTRA_SHIFTED : extraMode;
                            SimpleCollisionBox accExtra = extra;
                            SimpleCollisionBox accRel = rel;
                            boolean accOwned = false;
                            if (extra != null && isPendingSnap(extraMode)) {
                                accExtra = InterpolationSnapHandler.buildCancelledSnapExtra(s, kPrev, posMin, unshiftedEndW, sBox, sSeg, extra, pendingUnshifted, decoupled);
                                accRel = InterpolationSnapHandler.cancelPendingSnapRel(s, rel, accExtra, kPrev);
                                accOwned = accExtra != extra;
                            } else if (decoupledSnapBranch) {
                                accExtra = extra.copy();
                                s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, accExtra);
                                accOwned = true;
                            } else if (decoupledDupNoExtra) {
                                SteppedInterpolationUtils.clearBounds(s.scratchBox2);
                                s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, s.scratchBox2);
                                accExtra = s.scratchBox2.copy();
                                accMode = EXTRA_TO_TARGET_BOUNDED;
                                ignEndW = targetW;
                                accOwned = true;
                            }
                            boolean foldBehind = decoupledSnapBranch || decoupledDupNoExtra;
                            boolean onlySnapOrDup = (decoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP)) == DECOUPLED_NONE;
                            double accPosMin = (foldBehind && onlySnapOrDup) ? wMin - s.updateInterval : posMin;
                            byte accDecoupledKind = foldBehind ? (byte) (decoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP)) : decoupledKind;
                            double accEndW = (decoupledSnapBranch && ignEndW < prevTargetW) ? prevTargetW : ignEndW;
                            SimpleCollisionBox accTerminal = null;
                            if (!isPendingSnap(extraMode) && accMode == EXTRA_SHIFTED
                                    && extraTerminal != null && extraEndW >= prevTargetW) {
                                if (!decoupledSnapBranch) {
                                    accTerminal = extraTerminal;
                                } else if (s.prefixPreSnapTargetBox[kPrev] != null) {
                                    accTerminal = extraTerminal.copy();
                                    accTerminal.encompass(s.prefixPreSnapTargetBox[kPrev]);
                                }
                            }
                            s.curr.include(k, interpSlot, wMin - s.updateInterval, targetW, accPosMin, targetW, 0.0F, accDecoupledKind, accExtra, accRel, null, accTerminal, accMode, accEndW, replace && !decoupled, accOwned);
                            if (sBox != null && sSeg >= s.track.segHead && !(foldBehind && onlySnapOrDup) && accPosMin < s.track.segCumStart[sSeg] + s.track.segWeight[sSeg]) {
                                includeStartBox(s, s.curr, k, interpSlot, sBox, sSeg, sContracted, false);
                            }
                        }
                    }
                }
                continue;
            }

            boolean bucketMayDup = mayDup;
            if (mayDup && !isDup && (c > 0 || mayActive) && !(s.clampToWorldLimit && s.hasOutOfLimitCoords)) {
                if (extraMode == EXTRA_SNAP_PENDING && !s.prefixPreSnapRotUncertain[kPrev]) {
                    // Pending snap has not run adjustInterpolationTargetFromDeltas yet: interpolationData rotation
                    // is still exactly (prefixPreSnapYaw, prefixPreSnapPitch).
                    if ((s.movHasYaw[m] && s.movYaw[m] != s.prefixPreSnapYaw[kPrev])
                            || (s.movHasPitch[m] && s.movPitch[m] != s.prefixPreSnapPitch[kPrev])) {
                        bucketMayDup = false;
                    }
                }
                if (bucketMayDup && s.movHasPos[m] && s.prefixPreSnapTargetBox[kPrev] != null) {
                    if (extraMode == EXTRA_SNAP_PENDING) {
                        // Pending snap has not run adjustInterpolationTargetFromDeltas yet: interpolationData.position()
                        // is still inside prefixPreSnapTargetBox[kPrev] (never in the 64+ block gap to snapEnd).
                        bucketMayDup = containsPoint(s.prefixPreSnapTargetBox[kPrev], endX, endY, endZ);
                    } else if (extraMode == EXTRA_SHIFTED && extra != null && extraEndW >= prevTargetW && s.prefixHasActiveSnap[kPrev]) {
                        // Post-tick snap: interpolationData.position() is either unshifted (prefixPreSnapTargetBox[kPrev])
                        // or shifted (extra = shiftedBox), never in the empty gap between them.
                        SimpleCollisionBox shiftedTarget = extraTerminal != null ? extraTerminal : extra;
                        bucketMayDup = containsPoint(s.prefixPreSnapTargetBox[kPrev], endX, endY, endZ)
                                || containsPoint(shiftedTarget, endX, endY, endZ);
                    }
                }
            }

            if ((isDup || bucketMayDup) && (c > 0 || mayActive)) {
                double wShift = targetW - prevTargetW;
                if (wShift > 0.0) {
                    if (c > 0 && (isDup || c != interpSlot) && !startImm
                            && extra == null && !isPendingSnap(extraMode) && !(s.clampToWorldLimit && s.hasOutOfLimitCoords)
                            && wMin >= posMin && posMin < prevTargetW
                            && s.prefixTargetBox[kPrev] == null) {
                        // Keep the ignored-duplicate branch on kPrev's 1D track via DECOUPLED_DUP instead of
                        // collapsing into an uncontracted replace=true hull: w shifts by +wShift so remaining
                        // weight matches prevTargetW - w while pos stays on [posMin, prevTargetW].
                        double ignWMin = Math.min(targetW, wMin + wShift);
                        double ignWMax = Math.min(targetW, wMax + wShift);
                        s.curr.include(k, c, ignWMin, ignWMax, posMin, posMax, 0.0F, (byte) (decoupledKind | DECOUPLED_DUP), extra, rel, null, extraTerminal, extraMode, extraEndW, replace, false);
                        if (sBox != null && sSeg >= s.track.segHead && posMin < s.track.segCumStart[sSeg] + s.track.segWeight[sSeg]) {
                            includeStartBox(s, s.curr, k, c, sBox, sSeg, sContracted, false);
                        }
                    } else {
                        // Ignored branch does not append m's segments: shift w by wShift so remaining weight
                        // matches prevTargetW - w, and keep the pre-m remaining path in extra until next move.
                        boolean hasUnshiftedTrack = !replace || (isPendingSnap(extraMode) && decoupled);
                        SteppedInterpolationUtils.clearBounds(s.scratchBox2);
                        if (isPendingSnap(extraMode)) {
                            s.scratchBox2.encompass(s.prefixPointX[kPrev], s.prefixPointY[kPrev], s.prefixPointZ[kPrev]);
                            if (extra != null) {
                                s.scratchBox2.encompass(extra);
                            }
                            if (pendingUnshifted != null) {
                                s.scratchBox2.encompass(pendingUnshifted);
                            }
                        } else if (extra != null) {
                            s.scratchBox2.encompass(extra);
                        }
                        if (hasUnshiftedTrack) {
                            s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, s.scratchBox2);
                        } else if (extraEndW < prevTargetW) {
                            s.samplePrefixRangeWithStartBox(kPrev, extraEndW, prevTargetW, sBox, sSeg, s.scratchBox2);
                        }
                        double ignWMin = Math.min(targetW, wMin + wShift);
                        double ignWMax = Math.min(targetW, wMax + wShift);
                        SimpleCollisionBox ignRel = rel == null ? null : rel.copy();
                        if (ignRel == null && hasUnshiftedTrack) {
                            // Preserve exact pre-retirement (S - p) bounds in case confirm() retires kPrev's segments before a snap
                            ignRel = new SimpleCollisionBox(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false);
                            InterpolationSnapHandler.encompassUnshiftedSnapRel(s, kPrev, posMin, unshiftedEndW, prevTargetW, sBox, sSeg, extra, ignRel);
                        } else if (ignRel != null) {
                            if (hasUnshiftedTrack) {
                                InterpolationSnapHandler.encompassUnshiftedSnapRel(s, kPrev, posMin, unshiftedEndW, prevTargetW, sBox, sSeg, null, ignRel);
                            }
                            if (extraEndW < prevTargetW) {
                                // Include newly appended unshifted targets [extraEndW, prevTargetW] before extraEndW advances to targetW
                                SteppedInterpolationUtils.clearBounds(s.scratchBox3);
                                s.samplePrefixRawTargets(kPrev, Math.max(posMin, extraEndW), prevTargetW, s.scratchBox3);
                                s.encompassPrefixEnd(kPrev, s.scratchBox3);
                                if (s.scratchBox3.minX != Double.POSITIVE_INFINITY) {
                                    ignRel.encompass(s.scratchBox3.minX - s.scratchBox2.maxX, s.scratchBox3.minY - s.scratchBox2.maxY, s.scratchBox3.minZ - s.scratchBox2.maxZ);
                                    ignRel.encompass(s.scratchBox3.maxX - s.scratchBox2.minX, s.scratchBox3.maxY - s.scratchBox2.minY, s.scratchBox3.maxZ - s.scratchBox2.minZ);
                                    double ntdx = s.scratchBox3.maxX - s.scratchBox3.minX;
                                    double ntdy = s.scratchBox3.maxY - s.scratchBox3.minY;
                                    double ntdz = s.scratchBox3.maxZ - s.scratchBox3.minZ;
                                    ignRel.encompass(-ntdx, -ntdy, -ntdz);
                                    ignRel.encompass(ntdx, ntdy, ntdz);
                                }
                            }
                        }
                        // On the ignored-duplicate branch, vanilla guarantees interpolationData.position() == m.endPos at arrival,
                        // so once remainingSteps finishes (r == 0) entity.position() lands at prefixPoint[k] — UNLESS a snap or
                        // world-border clamp shifted the CURRENT endpoint (extraEndW >= prevTargetW) or prefixTargetBox != null.
                        // A prior snap with extraEndW < prevTargetW has already been superseded by a subsequent positional move.
                        boolean endpointShifted = extraMode == EXTRA_SHIFTED && extraEndW >= prevTargetW;
                        boolean dropsOnFinish = s.movHasPos[m] || (!endpointShifted && s.prefixTargetBox[kPrev] == null);
                        byte ignMode = isPendingSnap(extraMode)
                                ? EXTRA_SHIFTED_AND_PENDING
                                : (dropsOnFinish ? EXTRA_TO_TARGET_BOUNDED : EXTRA_SHIFTED);
                        SimpleCollisionBox ignTerminal = null;
                        if (ignMode == EXTRA_SHIFTED && !isPendingSnap(extraMode) && endpointShifted
                                && extraTerminal != null && !(s.clampToWorldLimit && s.hasOutOfLimitCoords)) {
                            if (!hasUnshiftedTrack) {
                                ignTerminal = extraTerminal.copy();
                            } else if (s.prefixPreSnapTargetBox[kPrev] != null) {
                                ignTerminal = extraTerminal.copy();
                                ignTerminal.encompass(s.prefixPreSnapTargetBox[kPrev]);
                            }
                        }
                        s.curr.include(k, c, ignWMin, ignWMax, ignWMin, ignWMax, mayActiveTicks, DECOUPLED_NONE, s.scratchBox2.copy(), ignRel, null, ignTerminal, ignMode, targetW, true, true);
                    }
                } else {
                    byte carryMode = (isPendingSnap(extraMode) && !s.samePrefixPoint(kPrev, k)) ? EXTRA_SHIFTED : extraMode;
                    SimpleCollisionBox carryUnshifted = isPendingSnap(carryMode) ? pendingUnshifted : null;
                    double ignEndW = extra != null && extraEndW >= prevTargetW ? targetW : extraEndW;
                    SimpleCollisionBox ignExtra = (extra != null && isPendingSnap(extraMode) && !isPendingSnap(carryMode))
                            ? mergePendingUnshifted(extra, pendingUnshifted)
                            : extra;
                    s.curr.includeWithPause(k, c, wMin, wMax, posMin, posMax, nonPauseWMin, pauseFloor, mayActiveTicks, decoupledKind, ignExtra, rel, carryUnshifted, extraTerminal, carryMode, ignEndW, replace, ignExtra != extra);
                    if (sBox != null && sSeg >= s.track.segHead && posMin < s.track.segCumStart[sSeg] + s.track.segWeight[sSeg]) {
                        includeStartBox(s, s.curr, k, c, sBox, sSeg, sContracted, false);
                    }
                }
                if (isDup && c > 0) {
                    // Active exact duplicate is strictly ignored in vanilla (only idle c == 0 traverses its segment).
                    continue;
                }
            }

            if (startImm) {
                s.sampleBucket(kPrev, c, posMin, posMax, sBox, sSeg, extra, extraMode, replace, s.scratchBox);
                if (hasSegments) {
                    if (ambiguous) {
                        double swMin = prevTargetW;
                        double swMax = prevTargetW;
                        double spMax = prevTargetW;
                        double weightDiff = s.updateInterval - s.movTotalWeight[m];
                        if (weightDiff > 0.0) {
                            swMin -= weightDiff;
                        } else if (weightDiff < 0.0) {
                            swMax = Math.min(targetW, swMax - weightDiff);
                            spMax = swMax;
                        }
                        SimpleCollisionBox ambBox = s.scratchBox.copy();
                        ambBox.encompass(endX, endY, endZ);
                        s.curr.include(k, interpSlot, swMin, swMax, prevTargetW, spMax, 0.0F, weightDiff != 0.0 ? DECOUPLED_AMBIGUOUS : DECOUPLED_NONE, ambBox, null, null, EXTRA_TO_TARGET, targetW, false, true);
                    } else {
                        s.curr.include(k, interpSlot, prevTargetW, prevTargetW, prevTargetW, prevTargetW, 0.0F, DECOUPLED_NONE, null, null, null, EXTRA_NONE, Double.NEGATIVE_INFINITY, false, false);
                    }
                    // Store startImmediately starting point PER-BUCKET (not on shared segFromBox) so different
                    // arrival ticks / clock slots never pollute each other's step-0 interpolation box.
                    includeStartBox(s, s.curr, k, interpSlot, s.scratchBox, firstSeg, false, false);
                } else {
                    SimpleCollisionBox startPause = s.scratchBox.copy();
                    startPause.encompass(endX, endY, endZ);
                    s.curr.include(k, interpSlot, prevTargetW, prevTargetW, prevTargetW, prevTargetW, 0.0F, DECOUPLED_NONE, startPause, null, null, EXTRA_TO_TARGET, targetW, false, true);
                }
                continue;
            }

            // Normal non-duplicate, non-startImmediately movement
            double nwMin = wMin;
            double nwMax = wMax;
            double nPosMin = posMin;
            double nPosMax = posMax;
            byte newDecoupledKind = decoupledKind;
            SimpleCollisionBox newExtra = null;
            SimpleCollisionBox newRel = null;
            SimpleCollisionBox newTerminal = null;
            byte newExtraMode = EXTRA_NONE;
            double newExtraEndW = Double.NEGATIVE_INFINITY;
            boolean newReplace = false;
            boolean ownedExtra = false;

            SimpleCollisionBox idleStartBox = null;
            if (!decoupledSnapBranch && !s.movHasPos[m] && c == 0 && posMin < prevTargetW) {
                // Idle entity stopped short of prevP due to float32 drift:
                // rotation-only packet targets entity.position(), not interpolationData.position().
                s.sampleBucket(kPrev, 0, posMin, posMax, sBox, sSeg, extra, extraMode, replace, s.scratchBox);
                if (hasSegments) {
                    s.encompassSegmentFromBox(firstSeg, s.scratchBox);
                    s.encompassSegmentToBox(firstSeg, s.scratchBox);
                }
                propagateShortStopEndBox(s, k, s.scratchBox);
                if (wMin >= prevTargetW) {
                    nPosMin = prevTargetW;
                    nPosMax = prevTargetW;
                    newDecoupledKind = DECOUPLED_NONE;
                }
            } else if (!decoupledSnapBranch && s.movHasPos[m] && hasSegments && c == 0 && !mayActive && posMin < prevTargetW) {
                // Idle entity at short-stop endpoint: setStartingPoint(entity.position()) starts step 0 from scratchBox.
                // Plain 1-ULP float32 short-stop (extra == null && !decoupled) writes directly to segFromBox[firstSeg]
                // without allocating a per-bucket startBox; snap/knockback hulls stay per-bucket.
                s.sampleBucket(kPrev, 0, posMin, posMax, sBox, sSeg, extra, extraMode, replace, s.scratchBox);
                if (extra == null && !decoupled) {
                    s.encompassSegmentFromBox(firstSeg, s.scratchBox);
                } else {
                    idleStartBox = s.scratchBox.copy();
                }
                if (wMin >= prevTargetW) {
                    nPosMin = prevTargetW;
                    nPosMax = prevTargetW;
                    newDecoupledKind = DECOUPLED_NONE;
                }
            }

            if (ambiguous) {
                // Target box contained endPos on a stepped path: vanilla may take addStep(endPos, updateInterval)
                // instead of addSteps(steps).
                double weightDiff = s.updateInterval - s.movTotalWeight[m];
                if (weightDiff > 0.0) {
                    nwMin = Math.min(nwMin, wMin - weightDiff);
                    newDecoupledKind = (byte) (newDecoupledKind | DECOUPLED_AMBIGUOUS);
                } else if (weightDiff < 0.0) {
                    nwMax = Math.min(targetW, Math.max(nwMax, wMax - weightDiff));
                    nPosMax = Math.max(nPosMax, nwMax);
                    newDecoupledKind = (byte) (newDecoupledKind | DECOUPLED_AMBIGUOUS);
                }
                if (c > 0) {
                    // Active: if Objects.equals(endPos, interpolationData.position()), the previous step already ends
                    // at endPos, so addStep(endPos, updateInterval) is a stationary pause at endPos (not scratchBox).
                    int segEndM = s.movSegEnd[m];
                    for (int seg = firstSeg; seg < segEndM; seg++) {
                        s.encompassSegmentFromPoint(seg, endX, endY, endZ);
                        s.encompassSegmentToPoint(seg, endX, endY, endZ);
                    }
                } else {
                    // Idle: setStartingPoint(entity.position()) + addStep(endPos, updateInterval) lerps linearly
                    // from scratchBox to endPos.
                    s.sampleBucket(kPrev, 0, posMin, posMax, sBox, sSeg, extra, extraMode, replace, s.scratchBox);
                    if (s.movSegEnd[m] - firstSeg == 1) {
                        if (idleStartBox == null) {
                            idleStartBox = s.scratchBox.copy();
                        } else {
                            idleStartBox.encompass(s.scratchBox);
                        }
                    } else if (!mayActive && !(extra != null && isPendingSnap(extraMode))) {
                        newExtra = s.scratchBox.copy();
                        newExtra.encompass(endX, endY, endZ);
                        newExtraMode = EXTRA_TO_TARGET;
                        newExtraEndW = targetW;
                        newReplace = false;
                        ownedExtra = true;
                    } else {
                        newExtra = s.scratchBox.copy();
                        s.encompassMovementSteps(m, newExtra);
                        newExtraMode = EXTRA_TO_TARGET_BOUNDED;
                        newExtraEndW = targetW;
                        newReplace = false;
                        ownedExtra = true;
                    }
                }
            }

            if (extra != null) {
                SimpleCollisionBox activeExtra = extra;
                boolean activeExtraCopied = false;
                SimpleCollisionBox carriedRel = rel;
                boolean cancelPendingSnap = isPendingSnap(extraMode);
                if (cancelPendingSnap) {
                    // Non-snap startInterpolating on the same tick after snapTo(E) calls setLastPositionAndRotation(E),
                    // canceling adjustInterpolationTargetFromDeltas so remainingSteps stay unshifted.
                    activeExtra = InterpolationSnapHandler.buildCancelledSnapExtra(s, kPrev, posMin, unshiftedEndW, sBox, sSeg, extra, pendingUnshifted, decoupled);
                    activeExtraCopied = activeExtra != extra;
                    carriedRel = InterpolationSnapHandler.cancelPendingSnapRel(s, rel, activeExtra, kPrev);
                }
                if (s.movHasPos[m] && hasSegments) {
                    if (c == 0 && !mayActive && !cancelPendingSnap) {
                        // Idle start: per-bucket startBox covers non-snapping start points -> step 0 without mutating segFromBox.
                        if (decoupledSnapBranch) {
                            SteppedInterpolationUtils.clearBounds(s.scratchBox2);
                            s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, s.scratchBox2);
                            boolean extraCanSkipSnap = !checkSnap || !mustSnap(extra, endX, endY, endZ);
                            boolean unshiftedCanSkipSnap = !checkSnap || !mustSnap(s.scratchBox2, endX, endY, endZ);
                            if (extraCanSkipSnap) {
                                idleStartBox = extra.copy();
                            }
                            if (unshiftedCanSkipSnap) {
                                if (idleStartBox == null) {
                                    idleStartBox = s.scratchBox2.copy();
                                } else {
                                    idleStartBox.encompass(s.scratchBox2);
                                }
                            }
                            if (idleStartBox == null) {
                                idleStartBox = extra.copy();
                                idleStartBox.encompass(s.scratchBox2);
                            }
                        } else if (idleStartBox == null) {
                            idleStartBox = extra.copy();
                            idleStartBox.encompass(s.track.segFromX[firstSeg], s.track.segFromY[firstSeg], s.track.segFromZ[firstSeg]);
                        } else {
                            idleStartBox.encompass(extra);
                        }
                        // Idle start enters m's first segment at prevTargetW from idleStartBox (never behind firstSeg)
                        nPosMin = prevTargetW;
                        nPosMax = prevTargetW;
                        newDecoupledKind = DECOUPLED_NONE;
                        if (newExtra == null) {
                            newExtraMode = EXTRA_NONE;
                            newExtraEndW = Double.NEGATIVE_INFINITY;
                            newReplace = false;
                        }
                    } else {
                        // Attach prior extra box ONLY to this movement's first segment so it dies once step 0 finishes
                        boolean foldedDecoupled = false;
                        if (decoupledSnapBranch) {
                            if (!cancelPendingSnap) {
                                activeExtra = activeExtra.copy();
                                s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, activeExtra);
                                activeExtraCopied = true;
                            }
                            s.encompassSegmentFromBox(firstSeg, activeExtra);
                            if ((decoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP)) == DECOUPLED_NONE) {
                                nPosMin = nwMin;
                                nPosMax = nwMax;
                                newDecoupledKind = (ambiguous && s.updateInterval != s.movTotalWeight[m]) ? DECOUPLED_AMBIGUOUS : DECOUPLED_NONE;
                            } else {
                                nPosMax = Math.max(posMax, nwMax);
                                newDecoupledKind = (byte) (newDecoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP));
                            }
                            foldedDecoupled = true;
                        } else if (!isToTarget(extraMode) && (extraEndW >= prevTargetW || cancelPendingSnap)) {
                            s.encompassSegmentFromBox(firstSeg, activeExtra);
                            if (s.clampToWorldLimit && s.hasOutOfLimitCoords && c > 0 && replace) {
                                SteppedInterpolationUtils.clearBounds(s.scratchBox2);
                                s.samplePrefixRangeWithStartBox(kPrev, posMin, prevTargetW, sBox, sSeg, s.scratchBox2);
                                s.encompassSegmentFromBox(firstSeg, s.scratchBox2);
                            }
                        }
                        // Active: prior extra applies ONLY while w < extraEndW (old pre-m steps), never into m's steps.
                        // If a decoupled branch was folded into activeExtra and nPos reset to nw, activeExtra covers up to prevTargetW.
                        double boundedEndW = foldedDecoupled ? prevTargetW : Math.min(extraEndW, prevTargetW);
                        if (newExtra == null) {
                            newExtra = activeExtra;
                            newRel = carriedRel;
                            newExtraMode = cancelPendingSnap ? EXTRA_SHIFTED : extraMode;
                            newExtraEndW = boundedEndW;
                            newReplace = (replace || foldedDecoupled) && (!(cancelPendingSnap && decoupled) || foldedDecoupled) && nwMax <= boundedEndW && !(s.clampToWorldLimit && s.hasOutOfLimitCoords);
                            ownedExtra = activeExtraCopied;
                        } else {
                            newExtra.encompass(activeExtra);
                            if (carriedRel != null) {
                                SimpleCollisionBox nextRel = carriedRel.copy();
                                SteppedInterpolationUtils.clearBounds(s.scratchBox3);
                                s.encompassMovementSteps(m, s.scratchBox3);
                                nextRel.encompass(s.scratchBox3.minX - activeExtra.maxX, s.scratchBox3.minY - activeExtra.maxY, s.scratchBox3.minZ - activeExtra.maxZ);
                                nextRel.encompass(s.scratchBox3.maxX - activeExtra.minX, s.scratchBox3.maxY - activeExtra.minY, s.scratchBox3.maxZ - activeExtra.minZ);
                                double mtdx = s.scratchBox3.maxX - s.scratchBox3.minX;
                                double mtdy = s.scratchBox3.maxY - s.scratchBox3.minY;
                                double mtdz = s.scratchBox3.maxZ - s.scratchBox3.minZ;
                                nextRel.encompass(-mtdx, -mtdy, -mtdz);
                                nextRel.encompass(mtdx, mtdy, mtdz);
                                newRel = nextRel;
                            } else {
                                newRel = null;
                            }
                            newExtraMode = EXTRA_TO_TARGET_BOUNDED;
                            newExtraEndW = targetW;
                            newReplace = false;
                        }
                    }
                } else if (s.movHasPos[m]) {
                    // Positional move with exactSamePos (0 segments): lerps from extra to endPos over updateInterval
                    SimpleCollisionBox toTarget = newExtra == null ? activeExtra.copy() : newExtra;
                    toTarget.encompass(activeExtra);
                    if (decoupledSnapBranch) {
                        if (!cancelPendingSnap) {
                            s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, toTarget);
                        }
                        if ((decoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP)) == DECOUPLED_NONE) {
                            nPosMin = nwMin;
                            nPosMax = nwMax;
                            newDecoupledKind = (ambiguous && s.updateInterval != s.movTotalWeight[m]) ? DECOUPLED_AMBIGUOUS : DECOUPLED_NONE;
                        } else {
                            nPosMax = Math.max(posMax, nwMax);
                            newDecoupledKind = (byte) (newDecoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP));
                        }
                    }
                    toTarget.encompass(endX, endY, endZ);
                    newExtra = toTarget;
                    if (carriedRel != null) {
                        SimpleCollisionBox nextRel = carriedRel.copy();
                        nextRel.encompass(endX - toTarget.maxX, endY - toTarget.maxY, endZ - toTarget.maxZ);
                        nextRel.encompass(endX - toTarget.minX, endY - toTarget.minY, endZ - toTarget.minZ);
                        newRel = nextRel;
                    } else {
                        newRel = null;
                    }
                    newExtraMode = (c == 0 && !mayActive && !cancelPendingSnap) ? EXTRA_TO_TARGET : EXTRA_TO_TARGET_BOUNDED;
                    newExtraEndW = targetW;
                    newReplace = false;
                    ownedExtra = true;
                } else {
                    // Rotation-only packet: position stays at extra (plus any decoupled unshifted branch) until a positional move arrives.
                    // If a snap left interpolationData.position() at an older target, widen the stationary segment too so
                    // later moves still sample that target after extra expires.
                    boolean foldedDecoupled = false;
                    if (decoupledSnapBranch) {
                        if (!cancelPendingSnap) {
                            activeExtra = activeExtra.copy();
                            s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, activeExtra);
                            activeExtraCopied = true;
                        }
                        if ((decoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP)) == DECOUPLED_NONE) {
                            nPosMin = nwMin;
                            nPosMax = nwMax;
                            newDecoupledKind = DECOUPLED_NONE;
                        } else {
                            nPosMax = Math.max(posMax, nwMax);
                            newDecoupledKind = (byte) (newDecoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP));
                        }
                        foldedDecoupled = true;
                    }
                    if ((c > 0 || mayActive) && cancelPendingSnap && s.prefixTargetBox[kPrev] != null) {
                        // Active pending snap + rotation-only cancels adjustInterpolationTargetFromDeltas and targets
                        // interpolationData.position() (in prefixTargetBox[kPrev]); keep per-bucket so idle buckets stay tight.
                        if (!activeExtraCopied) {
                            activeExtra = activeExtra.copy();
                            activeExtraCopied = true;
                        }
                        activeExtra.encompass(s.prefixTargetBox[kPrev]);
                        if (carriedRel != null) {
                            carriedRel = InterpolationSnapHandler.cancelPendingSnapRel(s, carriedRel, activeExtra, kPrev);
                        }
                    }
                    // Idle residual-step snap (c == 0 && !mayActive && extraMode == EXTRA_SNAP_PENDING):
                    // rotation-only targets entity.position() == prefixPoint[k] (not an active shifted target),
                    // so once interpolation finishes (r == 0), both residual and clean branches settle at prefixPoint[k].
                    // Keep carriedRel from cancelPendingSnapRel so a second same-tick snap still shifts any queued residual step.
                    boolean idleLeftoverRot = c == 0 && !mayActive && extraMode == EXTRA_SNAP_PENDING;
                    byte rotMode = idleLeftoverRot ? EXTRA_TO_TARGET_BOUNDED : (cancelPendingSnap ? EXTRA_SHIFTED : extraMode);
                    double rotEndW = extraEndW >= prevTargetW ? targetW : (foldedDecoupled ? prevTargetW : extraEndW);
                    SimpleCollisionBox rotTerminal = null;
                    if (!idleLeftoverRot && rotMode == EXTRA_SHIFTED && !(s.clampToWorldLimit && s.hasOutOfLimitCoords)) {
                        if (c > 0 && extraMode == EXTRA_SNAP_PENDING && replace && s.prefixPreSnapTargetBox[kPrev] != null) {
                            // Pure active pending snap cancelled by same-tick rotation-only: entity lerps through activeExtra
                            // while in flight, but settles strictly inside prefixPreSnapTargetBox[kPrev] at r == 0.
                            // Requiring replace excludes mixed ambiguous-snap buckets that also carry an unsnapped branch.
                            rotTerminal = s.prefixPreSnapTargetBox[kPrev].copy();
                        } else if (!cancelPendingSnap && extraTerminal != null && extraEndW >= prevTargetW) {
                            if (!foldedDecoupled) {
                                rotTerminal = extraTerminal;
                            } else if (s.prefixPreSnapTargetBox[kPrev] != null) {
                                rotTerminal = extraTerminal.copy();
                                rotTerminal.encompass(s.prefixPreSnapTargetBox[kPrev]);
                            }
                        }
                    }
                    if (newExtra == null) {
                        newExtra = activeExtra;
                        newRel = carriedRel;
                        newTerminal = rotTerminal;
                        newExtraMode = rotMode;
                        newExtraEndW = rotEndW;
                        newReplace = !idleLeftoverRot && (replace || (foldedDecoupled && extraEndW >= prevTargetW)) && (!(cancelPendingSnap && decoupled) || foldedDecoupled) && !(s.clampToWorldLimit && s.hasOutOfLimitCoords);
                        ownedExtra = activeExtraCopied;
                    } else {
                        newExtra.encompass(activeExtra);
                        newRel = carriedRel;
                        newTerminal = null;
                        newExtraMode = rotMode;
                        newExtraEndW = Math.max(newExtraEndW, rotEndW);
                        newReplace = false;
                    }
                }
            } else if (decoupledDupNoExtra && (c > 0 || mayActive)) {
                // Active ignored-duplicate bucket had pos behind w on kPrev's track; fold [posMin, unshiftedEndW]
                // before entering m's segment so subsequent ticks do not traverse the skipped duplicate gap.
                SteppedInterpolationUtils.clearBounds(s.scratchBox2);
                s.samplePrefixRangeWithStartBox(kPrev, posMin, unshiftedEndW, sBox, sSeg, s.scratchBox2);
                SimpleCollisionBox dupBox = s.scratchBox2.copy();
                if (s.movHasPos[m] && hasSegments) {
                    s.encompassSegmentFromBox(firstSeg, dupBox);
                    if (newExtra == null) {
                        newExtra = dupBox;
                        newExtraMode = EXTRA_TO_TARGET_BOUNDED;
                        newExtraEndW = prevTargetW;
                        newReplace = nwMax <= prevTargetW && !(s.clampToWorldLimit && s.hasOutOfLimitCoords);
                        ownedExtra = true;
                    } else {
                        newExtra.encompass(dupBox);
                        newTerminal = null;
                    }
                } else {
                    if (s.movHasPos[m]) {
                        dupBox.encompass(endX, endY, endZ);
                    }
                    if (newExtra == null) {
                        newExtra = dupBox;
                        newExtraMode = EXTRA_TO_TARGET_BOUNDED;
                        newExtraEndW = targetW;
                        newReplace = false;
                        ownedExtra = true;
                    } else {
                        newExtra.encompass(dupBox);
                        newTerminal = null;
                    }
                }
                if ((decoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP)) == DECOUPLED_NONE) {
                    nPosMin = nwMin;
                    nPosMax = nwMax;
                    newDecoupledKind = (ambiguous && s.movHasPos[m] && s.updateInterval != s.movTotalWeight[m]) ? DECOUPLED_AMBIGUOUS : DECOUPLED_NONE;
                } else {
                    nPosMax = Math.max(posMax, nwMax);
                    newDecoupledKind = (byte) (newDecoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP));
                }
            }

            double outNonPauseWMin = (newDecoupledKind == DECOUPLED_NONE && nwMin == wMin && nPosMin == posMin) ? nonPauseWMin : nPosMin;
            double outPauseFloor = (newDecoupledKind == DECOUPLED_NONE && nwMin == wMin && nPosMin == posMin) ? pauseFloor : Double.POSITIVE_INFINITY;
            s.curr.includeWithPause(k, interpSlot, nwMin, nwMax, nPosMin, nPosMax, outNonPauseWMin, outPauseFloor, 0.0F, newDecoupledKind, newExtra, newRel, null, newTerminal, newExtraMode, newExtraEndW, newReplace, ownedExtra);
            if (idleStartBox != null) {
                idleStartBox.encompass(s.track.segFromX[firstSeg], s.track.segFromY[firstSeg], s.track.segFromZ[firstSeg]);
                includeStartBox(s, s.curr, k, interpSlot, idleStartBox, firstSeg, false, true);
            } else if (sBox != null && sSeg >= s.track.segHead && !(c == 0 && !mayActive) && !((decoupledSnapBranch || decoupledDupNoExtra) && (decoupledKind & ~(DECOUPLED_SNAP | DECOUPLED_DUP)) == DECOUPLED_NONE) && nPosMin < s.track.segCumStart[sSeg] + s.track.segWeight[sSeg]) {
                includeStartBox(s, s.curr, k, interpSlot, sBox, sSeg, sContracted, false);
            }
        }
    }


    static void propagateShortStopEndBox(SteppedEntityInterpolationV26_4 s, int k, SimpleCollisionBox shortStopBox) {
        int kk = k;
        for (; kk <= s.pendingCount && (kk == k || !s.movHasPos[kk - 1]); kk++) {
            // Early exit once prefixEndBox[kk] already contains shortStopBox: any prior propagation that
            // widened prefixEndBox[kk] (and any subsequent begin() that inherited it) already covers the tail.
            if (s.prefixEndBox[kk] != null && containsBox(s.prefixEndBox[kk], shortStopBox)) {
                return;
            }
            s.encompassPrefixEndBox(kk, shortStopBox);
            if (kk > k) {
                int sStart = s.movSegStart[kk - 1];
                int sEnd = s.movSegEnd[kk - 1];
                for (int seg = sStart; seg < sEnd; seg++) {
                    s.encompassSegmentFromBox(seg, shortStopBox);
                    s.encompassSegmentToBox(seg, shortStopBox);
                }
            }
        }
        // The first positional move queued after a rotation-only chain starts from the short-stopped endpoint
        if (kk <= s.pendingCount && !s.movStartImmediately[kk - 1] && s.movSegStart[kk - 1] < s.movSegEnd[kk - 1]) {
            s.encompassSegmentFromBox(s.movSegStart[kk - 1], shortStopBox);
        }
    }

}
