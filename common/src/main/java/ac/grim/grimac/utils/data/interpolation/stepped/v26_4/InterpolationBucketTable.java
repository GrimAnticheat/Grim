package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/**
 * Flat structure-of-arrays DP bucket table indexed by {@code (deliveredPrefix, clockSlot)}.
 */
final class InterpolationBucketTable {


    static final byte EXTRA_NONE = 0;
    // Contracting single-step linear hull toward prefixPoint[k]; drops on finish
    static final byte EXTRA_TO_TARGET = 1;
    // Non-contracting auxiliary hull for a positional move ending at prefixPoint[k]; drops on finish
    static final byte EXTRA_TO_TARGET_BOUNDED = 2;
    // Active snap before the next tick: entity is at prefixPoint[k] until adjustInterpolationTargetFromDeltas runs
    static final byte EXTRA_SNAP_PENDING = 3;
    // Active snap or world-border clamp hull; expires once w passes extraEndW or a new positional move finishes
    static final byte EXTRA_SHIFTED = 4;
    // Mixed bucket containing both an EXTRA_SHIFTED hull and a same-tick pending active snap
    static final byte EXTRA_SHIFTED_AND_PENDING = 5;

    // Bitmask distinguishing why [posMin, posMax] is decoupled from [wMin, wMax]
    static final byte DECOUPLED_NONE = 0;
    static final byte DECOUPLED_SNAP = 1;
    static final byte DECOUPLED_AMBIGUOUS = 2;
    static final byte DECOUPLED_DUP = 4;

    static boolean isPendingSnap(byte mode) {
        return mode == EXTRA_SNAP_PENDING || mode == EXTRA_SHIFTED_AND_PENDING;
    }

    static boolean isShiftedOrPending(byte mode) {
        return mode >= EXTRA_SNAP_PENDING;
    }

    static boolean isToTarget(byte mode) {
        return mode == EXTRA_TO_TARGET || mode == EXTRA_TO_TARGET_BOUNDED;
    }

    int prefixCount;
    int prefixCap = 4;
    int stride = 4;
    int clockCount = 1;
    float[] clockTicks = new float[4];

    double[] wMin = new double[16];
    double[] wMax = new double[16];
    double[] posMin = new double[16];
    double[] posMax = new double[16];
    double[] nonPauseWMin = new double[16];
    double[] pauseFloor = new double[16];
    float[] mayActiveTicks = new float[16];
    byte[] decoupledKind = new byte[16];

    // Lazily allocated only if a snap, ambiguous path, or world-limit clamp occurs
    SimpleCollisionBox[] extraBounds;
    SimpleCollisionBox[] extraRelBounds;
    SimpleCollisionBox[] extraPendingUnshifted;
    SimpleCollisionBox[] extraTerminalBounds;
    byte[] extraMode;
    double[] extraEndW;
    boolean[] replaceWithExtra;

    // Lazily allocated only while an active startImmediately step 0 is in flight (per-bucket start box)
    SimpleCollisionBox[] startBox;
    int[] startSeg;
    boolean[] startContracted;

    InterpolationBucketTable() {
        clockTicks[0] = 0.0F;
        Arrays.fill(wMin, Double.POSITIVE_INFINITY);
        Arrays.fill(nonPauseWMin, Double.POSITIVE_INFINITY);
        Arrays.fill(pauseFloor, Double.POSITIVE_INFINITY);
    }

    void clear(int prefixes) {
        ensurePrefixCapacity(prefixes);
        int total = prefixCount * stride;
        if (total > 0) {
            Arrays.fill(wMin, 0, total, Double.POSITIVE_INFINITY);
            Arrays.fill(nonPauseWMin, 0, total, Double.POSITIVE_INFINITY);
            Arrays.fill(pauseFloor, 0, total, Double.POSITIVE_INFINITY);
            Arrays.fill(mayActiveTicks, 0, total, 0.0F);
            Arrays.fill(decoupledKind, 0, total, DECOUPLED_NONE);
            if (extraBounds != null) {
                Arrays.fill(extraBounds, 0, total, null);
                Arrays.fill(extraRelBounds, 0, total, null);
                Arrays.fill(extraPendingUnshifted, 0, total, null);
                Arrays.fill(extraTerminalBounds, 0, total, null);
                Arrays.fill(extraMode, 0, total, EXTRA_NONE);
                Arrays.fill(extraEndW, 0, total, Double.NEGATIVE_INFINITY);
                Arrays.fill(replaceWithExtra, 0, total, false);
            }
            if (startBox != null) {
                Arrays.fill(startBox, 0, total, null);
                Arrays.fill(startSeg, 0, total, -1);
                Arrays.fill(startContracted, 0, total, false);
            }
        }
        prefixCount = prefixes;
        clockCount = 1;
        clockTicks[0] = 0.0F;
    }

    void growPrefixes(int newPrefixCount) {
        ensurePrefixCapacity(newPrefixCount);
        if (newPrefixCount > prefixCount) {
            int from = prefixCount * stride;
            int to = newPrefixCount * stride;
            Arrays.fill(wMin, from, to, Double.POSITIVE_INFINITY);
            Arrays.fill(nonPauseWMin, from, to, Double.POSITIVE_INFINITY);
            Arrays.fill(pauseFloor, from, to, Double.POSITIVE_INFINITY);
            Arrays.fill(mayActiveTicks, from, to, 0.0F);
            Arrays.fill(decoupledKind, from, to, DECOUPLED_NONE);
            if (extraBounds != null) {
                Arrays.fill(extraBounds, from, to, null);
                Arrays.fill(extraRelBounds, from, to, null);
                Arrays.fill(extraPendingUnshifted, from, to, null);
                Arrays.fill(extraTerminalBounds, from, to, null);
                Arrays.fill(extraMode, from, to, EXTRA_NONE);
                Arrays.fill(extraEndW, from, to, Double.NEGATIVE_INFINITY);
                Arrays.fill(replaceWithExtra, from, to, false);
            }
            if (startBox != null) {
                Arrays.fill(startBox, from, to, null);
                Arrays.fill(startSeg, from, to, -1);
                Arrays.fill(startContracted, from, to, false);
            }
            prefixCount = newPrefixCount;
        }
    }

    int findOrAddClockSlot(float r) {
        int bits = Float.floatToRawIntBits(r);
        for (int c = 1; c < clockCount; c++) {
            if (Float.floatToRawIntBits(clockTicks[c]) == bits) {
                return c;
            }
        }
        if (clockCount == stride) {
            growClockStride(stride * 2);
        }
        int c = clockCount++;
        clockTicks[c] = r;
        return c;
    }

    void include(int k, int c, double inWMin, double inWMax, double inPosMin, double inPosMax, float inMayActiveTicks, byte inDecoupledKind, @Nullable SimpleCollisionBox inExtra, @Nullable SimpleCollisionBox inRel, @Nullable SimpleCollisionBox inPendingUnshifted, byte inExtraMode, double inExtraEndW, boolean inReplace, boolean takeOwnership) {
        include(k, c, inWMin, inWMax, inPosMin, inPosMax, inMayActiveTicks, inDecoupledKind, inExtra, inRel, inPendingUnshifted, null, inExtraMode, inExtraEndW, inReplace, takeOwnership);
    }

    void include(int k, int c, double inWMin, double inWMax, double inPosMin, double inPosMax, float inMayActiveTicks, byte inDecoupledKind, @Nullable SimpleCollisionBox inExtra, @Nullable SimpleCollisionBox inRel, @Nullable SimpleCollisionBox inPendingUnshifted, @Nullable SimpleCollisionBox inTerminal, byte inExtraMode, double inExtraEndW, boolean inReplace, boolean takeOwnership) {
        boolean purePause = inDecoupledKind == DECOUPLED_NONE && inWMin < inPosMin;
        double inNonPause = purePause ? Double.POSITIVE_INFINITY : inWMin;
        double inPause = purePause ? inPosMin : Double.POSITIVE_INFINITY;
        includeWithPause(k, c, inWMin, inWMax, inPosMin, inPosMax, inNonPause, inPause, inMayActiveTicks, inDecoupledKind, inExtra, inRel, inPendingUnshifted, inTerminal, inExtraMode, inExtraEndW, inReplace, takeOwnership);
    }

    void includeWithPause(int k, int c, double inWMin, double inWMax, double inPosMin, double inPosMax, double inNonPauseWMin, double inPauseFloor, float inMayActiveTicks, byte inDecoupledKind, @Nullable SimpleCollisionBox inExtra, @Nullable SimpleCollisionBox inRel, @Nullable SimpleCollisionBox inPendingUnshifted, byte inExtraMode, double inExtraEndW, boolean inReplace, boolean takeOwnership) {
        includeWithPause(k, c, inWMin, inWMax, inPosMin, inPosMax, inNonPauseWMin, inPauseFloor, inMayActiveTicks, inDecoupledKind, inExtra, inRel, inPendingUnshifted, null, inExtraMode, inExtraEndW, inReplace, takeOwnership);
    }

    void includeWithPause(int k, int c, double inWMin, double inWMax, double inPosMin, double inPosMax, double inNonPauseWMin, double inPauseFloor, float inMayActiveTicks, byte inDecoupledKind, @Nullable SimpleCollisionBox inExtra, @Nullable SimpleCollisionBox inRel, @Nullable SimpleCollisionBox inPendingUnshifted, @Nullable SimpleCollisionBox inTerminal, byte inExtraMode, double inExtraEndW, boolean inReplace, boolean takeOwnership) {
        int slot = k * stride + c;
        if (wMin[slot] == Double.POSITIVE_INFINITY) {
            wMin[slot] = inWMin;
            wMax[slot] = inWMax;
            posMin[slot] = inPosMin;
            posMax[slot] = inPosMax;
            nonPauseWMin[slot] = inNonPauseWMin;
            pauseFloor[slot] = inPauseFloor;
            mayActiveTicks[slot] = inMayActiveTicks;
            decoupledKind[slot] = inDecoupledKind;
            if (inExtra != null) {
                ensureExtraArrays();
                extraBounds[slot] = takeOwnership ? inExtra : inExtra.copy();
                extraRelBounds[slot] = inRel == null ? null : (takeOwnership ? inRel : inRel.copy());
                extraPendingUnshifted[slot] = inPendingUnshifted == null ? null : (takeOwnership ? inPendingUnshifted : inPendingUnshifted.copy());
                extraTerminalBounds[slot] = inTerminal == null ? null : (takeOwnership ? inTerminal : inTerminal.copy());
                extraMode[slot] = inExtraMode;
                extraEndW[slot] = inExtraEndW;
                replaceWithExtra[slot] = inReplace;
            }
            return;
        }

        if (inWMin < wMin[slot]) {
            wMin[slot] = inWMin;
        }
        if (inWMax > wMax[slot]) {
            wMax[slot] = inWMax;
        }
        if (inPosMin < posMin[slot]) {
            posMin[slot] = inPosMin;
        }
        if (inPosMax > posMax[slot]) {
            posMax[slot] = inPosMax;
        }
        if (inNonPauseWMin < nonPauseWMin[slot]) {
            nonPauseWMin[slot] = inNonPauseWMin;
        }
        if (inPauseFloor < pauseFloor[slot]) {
            pauseFloor[slot] = inPauseFloor;
        }
        if (inMayActiveTicks > mayActiveTicks[slot]) {
            mayActiveTicks[slot] = inMayActiveTicks;
        }
        if (inDecoupledKind != DECOUPLED_NONE) {
            decoupledKind[slot] = (byte) (decoupledKind[slot] | inDecoupledKind);
        }
        if (inExtra != null) {
            ensureExtraArrays();
            if (extraBounds[slot] == null) {
                extraBounds[slot] = takeOwnership ? inExtra : inExtra.copy();
                extraRelBounds[slot] = inRel == null ? null : (takeOwnership ? inRel : inRel.copy());
                extraPendingUnshifted[slot] = inPendingUnshifted == null ? null : (takeOwnership ? inPendingUnshifted : inPendingUnshifted.copy());
                // Existing non-extra 1D-track branch settles at prefixPoint[k], not inside inTerminal.
                extraTerminalBounds[slot] = null;
                extraMode[slot] = inExtraMode;
                extraEndW[slot] = inExtraEndW;
                replaceWithExtra[slot] = false;
            } else {
                if (inRel != null) {
                    if (extraRelBounds[slot] == null) {
                        extraRelBounds[slot] = takeOwnership ? inRel : inRel.copy();
                    } else {
                        extraRelBounds[slot].encompass(inRel);
                    }
                }
                if (inPendingUnshifted != null) {
                    if (extraPendingUnshifted[slot] == null) {
                        extraPendingUnshifted[slot] = takeOwnership ? inPendingUnshifted : inPendingUnshifted.copy();
                    } else {
                        extraPendingUnshifted[slot].encompass(inPendingUnshifted);
                    }
                }
                double existingEndW = extraEndW[slot];
                boolean sameEndW = inExtraEndW == existingEndW;
                if (extraTerminalBounds[slot] != null && inTerminal != null && sameEndW) {
                    extraTerminalBounds[slot].encompass(inTerminal);
                } else {
                    extraTerminalBounds[slot] = null;
                }
                extraBounds[slot].encompass(inExtra);
                byte existingMode = extraMode[slot];
                if (existingMode != inExtraMode) {
                    if (isPendingSnap(existingMode) || isPendingSnap(inExtraMode)) {
                        // Combining pending snap with another active extra hull -> keep pending-snap flag so
                        // same-tick non-snap moves still cancel adjustInterpolationTargetFromDeltas.
                        extraMode[slot] = EXTRA_SHIFTED_AND_PENDING;
                    } else if (existingMode == EXTRA_SHIFTED && isToTarget(inExtraMode)) {
                        // If EXTRA_SHIFTED already expires before the TO_TARGET move ends, the merged hull drops on finish.
                        extraMode[slot] = inExtraEndW > existingEndW ? EXTRA_TO_TARGET_BOUNDED : EXTRA_SHIFTED;
                    } else if (inExtraMode == EXTRA_SHIFTED && isToTarget(existingMode)) {
                        extraMode[slot] = existingEndW > inExtraEndW ? EXTRA_TO_TARGET_BOUNDED : EXTRA_SHIFTED;
                    } else if (inExtraMode > existingMode) {
                        extraMode[slot] = inExtraMode;
                    }
                }
                if (inExtraEndW > existingEndW) {
                    extraEndW[slot] = inExtraEndW;
                }
                replaceWithExtra[slot] = replaceWithExtra[slot] && inReplace && sameEndW;
            }
        } else if (replaceWithExtra != null) {
            replaceWithExtra[slot] = false;
            if (extraTerminalBounds != null) {
                extraTerminalBounds[slot] = null;
            }
        }
    }

    void setExtraReplace(int slot, SimpleCollisionBox box, @Nullable SimpleCollisionBox rel, byte mode, double endW, boolean replace) {
        ensureExtraArrays();
        extraBounds[slot] = box;
        extraRelBounds[slot] = rel;
        extraPendingUnshifted[slot] = null;
        extraTerminalBounds[slot] = null;
        extraMode[slot] = mode;
        extraEndW[slot] = endW;
        replaceWithExtra[slot] = replace;
    }

    void clearSlot(int slot) {
        wMin[slot] = Double.POSITIVE_INFINITY;
        nonPauseWMin[slot] = Double.POSITIVE_INFINITY;
        pauseFloor[slot] = Double.POSITIVE_INFINITY;
        mayActiveTicks[slot] = 0.0F;
        decoupledKind[slot] = DECOUPLED_NONE;
        if (extraBounds != null) {
            extraBounds[slot] = null;
            extraRelBounds[slot] = null;
            extraPendingUnshifted[slot] = null;
            extraTerminalBounds[slot] = null;
            extraMode[slot] = EXTRA_NONE;
            extraEndW[slot] = Double.NEGATIVE_INFINITY;
            replaceWithExtra[slot] = false;
        }
        if (startBox != null) {
            startBox[slot] = null;
            startSeg[slot] = -1;
            startContracted[slot] = false;
        }
    }

    void compactToIdleClockOnly() {
        clockCount = 1;
        clockTicks[0] = 0.0F;
    }

    void shiftPrefixesDown(int count, int newPrefixCount) {
        int moveCells = newPrefixCount * stride;
        int srcOffset = count * stride;
        int oldCells = prefixCount * stride;
        System.arraycopy(wMin, srcOffset, wMin, 0, moveCells);
        System.arraycopy(wMax, srcOffset, wMax, 0, moveCells);
        System.arraycopy(posMin, srcOffset, posMin, 0, moveCells);
        System.arraycopy(posMax, srcOffset, posMax, 0, moveCells);
        System.arraycopy(nonPauseWMin, srcOffset, nonPauseWMin, 0, moveCells);
        System.arraycopy(pauseFloor, srcOffset, pauseFloor, 0, moveCells);
        System.arraycopy(mayActiveTicks, srcOffset, mayActiveTicks, 0, moveCells);
        System.arraycopy(decoupledKind, srcOffset, decoupledKind, 0, moveCells);
        Arrays.fill(wMin, moveCells, oldCells, Double.POSITIVE_INFINITY);
        Arrays.fill(nonPauseWMin, moveCells, oldCells, Double.POSITIVE_INFINITY);
        Arrays.fill(pauseFloor, moveCells, oldCells, Double.POSITIVE_INFINITY);
        Arrays.fill(mayActiveTicks, moveCells, oldCells, 0.0F);
        Arrays.fill(decoupledKind, moveCells, oldCells, DECOUPLED_NONE);
        if (extraBounds != null) {
            System.arraycopy(extraBounds, srcOffset, extraBounds, 0, moveCells);
            System.arraycopy(extraRelBounds, srcOffset, extraRelBounds, 0, moveCells);
            System.arraycopy(extraPendingUnshifted, srcOffset, extraPendingUnshifted, 0, moveCells);
            System.arraycopy(extraTerminalBounds, srcOffset, extraTerminalBounds, 0, moveCells);
            System.arraycopy(extraMode, srcOffset, extraMode, 0, moveCells);
            System.arraycopy(extraEndW, srcOffset, extraEndW, 0, moveCells);
            System.arraycopy(replaceWithExtra, srcOffset, replaceWithExtra, 0, moveCells);
            Arrays.fill(extraBounds, moveCells, oldCells, null);
            Arrays.fill(extraRelBounds, moveCells, oldCells, null);
            Arrays.fill(extraPendingUnshifted, moveCells, oldCells, null);
            Arrays.fill(extraTerminalBounds, moveCells, oldCells, null);
            Arrays.fill(extraMode, moveCells, oldCells, EXTRA_NONE);
            Arrays.fill(extraEndW, moveCells, oldCells, Double.NEGATIVE_INFINITY);
            Arrays.fill(replaceWithExtra, moveCells, oldCells, false);
        }
        if (startBox != null) {
            System.arraycopy(startBox, srcOffset, startBox, 0, moveCells);
            System.arraycopy(startSeg, srcOffset, startSeg, 0, moveCells);
            System.arraycopy(startContracted, srcOffset, startContracted, 0, moveCells);
            Arrays.fill(startBox, moveCells, oldCells, null);
            Arrays.fill(startSeg, moveCells, oldCells, -1);
            Arrays.fill(startContracted, moveCells, oldCells, false);
        }
        prefixCount = newPrefixCount;
    }

    void subtractWeight(double baseW, int prefixes) {
        for (int k = 0; k < prefixes; k++) {
            int rowBase = k * stride;
            for (int c = 0; c < clockCount; c++) {
                int slot = rowBase + c;
                if (wMin[slot] != Double.POSITIVE_INFINITY) {
                    wMin[slot] -= baseW;
                    wMax[slot] -= baseW;
                    posMin[slot] -= baseW;
                    posMax[slot] -= baseW;
                    if (nonPauseWMin[slot] != Double.POSITIVE_INFINITY) {
                        nonPauseWMin[slot] -= baseW;
                    }
                    if (pauseFloor[slot] != Double.POSITIVE_INFINITY) {
                        pauseFloor[slot] -= baseW;
                    }
                    if (extraBounds != null && extraBounds[slot] != null) {
                        extraEndW[slot] -= baseW;
                    }
                }
            }
        }
    }

    void rebaseStartSegs(int segShift, boolean empty, int prefixes) {
        if (startBox == null) {
            return;
        }
        for (int k = 0; k < prefixes; k++) {
            int rowBase = k * stride;
            for (int c = 0; c < clockCount; c++) {
                int slot = rowBase + c;
                if (startBox[slot] != null) {
                    int shifted = empty ? -1 : startSeg[slot] - segShift;
                    if (shifted < 0) {
                        startBox[slot] = null;
                        startSeg[slot] = -1;
                        startContracted[slot] = false;
                    } else {
                        startSeg[slot] = shifted;
                    }
                }
            }
        }
    }

    void ensurePrefixCapacity(int required) {
        if (required <= prefixCap) {
            return;
        }
        int newCap = Math.max(required, prefixCap * 2);
        int oldSize = prefixCap * stride;
        int newSize = newCap * stride;
        wMin = Arrays.copyOf(wMin, newSize);
        Arrays.fill(wMin, oldSize, newSize, Double.POSITIVE_INFINITY);
        wMax = Arrays.copyOf(wMax, newSize);
        posMin = Arrays.copyOf(posMin, newSize);
        posMax = Arrays.copyOf(posMax, newSize);
        nonPauseWMin = Arrays.copyOf(nonPauseWMin, newSize);
        Arrays.fill(nonPauseWMin, oldSize, newSize, Double.POSITIVE_INFINITY);
        pauseFloor = Arrays.copyOf(pauseFloor, newSize);
        Arrays.fill(pauseFloor, oldSize, newSize, Double.POSITIVE_INFINITY);
        mayActiveTicks = Arrays.copyOf(mayActiveTicks, newSize);
        decoupledKind = Arrays.copyOf(decoupledKind, newSize);
        if (extraBounds != null) {
            extraBounds = Arrays.copyOf(extraBounds, newSize);
            extraRelBounds = Arrays.copyOf(extraRelBounds, newSize);
            extraPendingUnshifted = Arrays.copyOf(extraPendingUnshifted, newSize);
            extraTerminalBounds = Arrays.copyOf(extraTerminalBounds, newSize);
            extraMode = Arrays.copyOf(extraMode, newSize);
            extraEndW = Arrays.copyOf(extraEndW, newSize);
            Arrays.fill(extraEndW, oldSize, newSize, Double.NEGATIVE_INFINITY);
            replaceWithExtra = Arrays.copyOf(replaceWithExtra, newSize);
        }
        if (startBox != null) {
            startBox = Arrays.copyOf(startBox, newSize);
            startSeg = Arrays.copyOf(startSeg, newSize);
            Arrays.fill(startSeg, oldSize, newSize, -1);
            startContracted = Arrays.copyOf(startContracted, newSize);
        }
        prefixCap = newCap;
    }

    void growClockStride(int newStride) {
        int oldStride = stride;
        int newSize = prefixCap * newStride;
        double[] nWMin = new double[newSize];
        Arrays.fill(nWMin, Double.POSITIVE_INFINITY);
        double[] nWMax = new double[newSize];
        double[] nPosMin = new double[newSize];
        double[] nPosMax = new double[newSize];
        double[] nNonPauseWMin = new double[newSize];
        Arrays.fill(nNonPauseWMin, Double.POSITIVE_INFINITY);
        double[] nPauseFloor = new double[newSize];
        Arrays.fill(nPauseFloor, Double.POSITIVE_INFINITY);
        float[] nMayActiveTicks = new float[newSize];
        byte[] nDecoupledKind = new byte[newSize];
        SimpleCollisionBox[] nExtra = extraBounds == null ? null : new SimpleCollisionBox[newSize];
        SimpleCollisionBox[] nRel = extraRelBounds == null ? null : new SimpleCollisionBox[newSize];
        SimpleCollisionBox[] nPendingUnshifted = extraPendingUnshifted == null ? null : new SimpleCollisionBox[newSize];
        SimpleCollisionBox[] nTerminal = extraTerminalBounds == null ? null : new SimpleCollisionBox[newSize];
        byte[] nMode = extraMode == null ? null : new byte[newSize];
        double[] nEndW = extraEndW == null ? null : new double[newSize];
        if (nEndW != null) {
            Arrays.fill(nEndW, Double.NEGATIVE_INFINITY);
        }
        boolean[] nReplace = replaceWithExtra == null ? null : new boolean[newSize];
        SimpleCollisionBox[] nStartBox = startBox == null ? null : new SimpleCollisionBox[newSize];
        int[] nStartSeg = startSeg == null ? null : new int[newSize];
        if (nStartSeg != null) {
            Arrays.fill(nStartSeg, -1);
        }
        boolean[] nStartContracted = startContracted == null ? null : new boolean[newSize];

        for (int k = 0; k < prefixCount; k++) {
            int oldBase = k * oldStride;
            int newBase = k * newStride;
            System.arraycopy(wMin, oldBase, nWMin, newBase, clockCount);
            System.arraycopy(wMax, oldBase, nWMax, newBase, clockCount);
            System.arraycopy(posMin, oldBase, nPosMin, newBase, clockCount);
            System.arraycopy(posMax, oldBase, nPosMax, newBase, clockCount);
            System.arraycopy(nonPauseWMin, oldBase, nNonPauseWMin, newBase, clockCount);
            System.arraycopy(pauseFloor, oldBase, nPauseFloor, newBase, clockCount);
            System.arraycopy(mayActiveTicks, oldBase, nMayActiveTicks, newBase, clockCount);
            System.arraycopy(decoupledKind, oldBase, nDecoupledKind, newBase, clockCount);
            if (extraBounds != null) {
                System.arraycopy(extraBounds, oldBase, nExtra, newBase, clockCount);
                System.arraycopy(extraRelBounds, oldBase, nRel, newBase, clockCount);
                System.arraycopy(extraPendingUnshifted, oldBase, nPendingUnshifted, newBase, clockCount);
                System.arraycopy(extraTerminalBounds, oldBase, nTerminal, newBase, clockCount);
                System.arraycopy(extraMode, oldBase, nMode, newBase, clockCount);
                System.arraycopy(extraEndW, oldBase, nEndW, newBase, clockCount);
                System.arraycopy(replaceWithExtra, oldBase, nReplace, newBase, clockCount);
            }
            if (startBox != null) {
                System.arraycopy(startBox, oldBase, nStartBox, newBase, clockCount);
                System.arraycopy(startSeg, oldBase, nStartSeg, newBase, clockCount);
                System.arraycopy(startContracted, oldBase, nStartContracted, newBase, clockCount);
            }
        }

        clockTicks = Arrays.copyOf(clockTicks, newStride);
        stride = newStride;
        wMin = nWMin;
        wMax = nWMax;
        posMin = nPosMin;
        posMax = nPosMax;
        nonPauseWMin = nNonPauseWMin;
        pauseFloor = nPauseFloor;
        mayActiveTicks = nMayActiveTicks;
        decoupledKind = nDecoupledKind;
        extraBounds = nExtra;
        extraRelBounds = nRel;
        extraPendingUnshifted = nPendingUnshifted;
        extraTerminalBounds = nTerminal;
        extraMode = nMode;
        extraEndW = nEndW;
        replaceWithExtra = nReplace;
        startBox = nStartBox;
        startSeg = nStartSeg;
        startContracted = nStartContracted;
    }

    void ensureExtraArrays() {
        if (extraBounds == null) {
            int size = prefixCap * stride;
            extraBounds = new SimpleCollisionBox[size];
            extraRelBounds = new SimpleCollisionBox[size];
            extraPendingUnshifted = new SimpleCollisionBox[size];
            extraTerminalBounds = new SimpleCollisionBox[size];
            extraMode = new byte[size];
            extraEndW = new double[size];
            Arrays.fill(extraEndW, Double.NEGATIVE_INFINITY);
            replaceWithExtra = new boolean[size];
        }
    }

    void ensureStartArrays() {
        if (startBox == null) {
            int size = prefixCap * stride;
            startBox = new SimpleCollisionBox[size];
            startSeg = new int[size];
            Arrays.fill(startSeg, -1);
            startContracted = new boolean[size];
        }
    }
}
