package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

import static ac.grim.grimac.utils.data.interpolation.stepped.v26_4.InterpolationGeometry.encompassBoxLerp;

/**
 * 1D cumulative-weight segment polyline, lazy iterative monoid segment tree for {@code O(log S)} snap/range
 * queries, and interval sorting/sampling buffers for {@link SteppedEntityInterpolationV26_4}.
 */
final class InterpolationSegmentTrack {

    // Compact segment ring arrays once 64 retired segments accumulate to amortize arraycopy to O(1)
    static final int SEGMENT_COMPACTION_THRESHOLD = 64;
    // Below 8 intervals direct sampling beats sorting; below 16 elements insertion sort beats quicksort
    static final int INTERVAL_SORT_MIN_COUNT = 8;
    static final int INSERTION_SORT_CUTOFF = 16;

    final double lerpEps;

    // Track segment storage (active range [segHead, segTail))
    int segHead;
    int segTail;
    double[] segCumStart = new double[8];
    int[] segWeight = new int[8];
    double[] segFromX = new double[8];
    double[] segFromY = new double[8];
    double[] segFromZ = new double[8];
    double[] segToX = new double[8];
    double[] segToY = new double[8];
    double[] segToZ = new double[8];
    SimpleCollisionBox[] segFromBox = new SimpleCollisionBox[8];
    SimpleCollisionBox[] segToBox = new SimpleCollisionBox[8];

    // Conservative O(1) hull of all active positions/targets so non-snapping positionSyncs skip segment scans
    double trackMinX;
    double trackMinY;
    double trackMinZ;
    double trackMaxX;
    double trackMaxY;
    double trackMaxZ;

    // Reusable interval buffers for steady-state linear/stepped sampling
    double[] ivLo = new double[16];
    double[] ivHi = new double[16];
    int[] ivMinSeg = new int[16];
    int[] ivMaxSeg = new int[16];

    // Lazy flat primitive iterative monoid segment tree for O(log S) range (P, T, R) queries on snaps / mayDup
    boolean snapTreeBuilt;
    int snapTreeCap;
    double[] treePMinX;
    double[] treePMinY;
    double[] treePMinZ;
    double[] treePMaxX;
    double[] treePMaxY;
    double[] treePMaxZ;
    double[] treeTMinX;
    double[] treeTMinY;
    double[] treeTMinZ;
    double[] treeTMaxX;
    double[] treeTMaxY;
    double[] treeTMaxZ;
    double[] treeRMinX;
    double[] treeRMinY;
    double[] treeRMinZ;
    double[] treeRMaxX;
    double[] treeRMaxY;
    double[] treeRMaxZ;

    // Scratch outputs of querySnapTree(l, r) (zero heap allocations)
    double qPMinX;
    double qPMinY;
    double qPMinZ;
    double qPMaxX;
    double qPMaxY;
    double qPMaxZ;
    double qTMinX;
    double qTMinY;
    double qTMinZ;
    double qTMaxX;
    double qTMaxY;
    double qTMaxZ;
    double qRMinX;
    double qRMinY;
    double qRMinZ;
    double qRMaxX;
    double qRMaxY;
    double qRMaxZ;

    InterpolationSegmentTrack(double lerpEps) {
        this.lerpEps = lerpEps;
    }

    void reset(SimpleCollisionBox position, double targetX, double targetY, double targetZ, @Nullable SimpleCollisionBox targetBox) {
        Arrays.fill(segFromBox, segHead, segTail, null);
        Arrays.fill(segToBox, segHead, segTail, null);
        segHead = 0;
        segTail = 0;
        snapTreeBuilt = false;
        trackMinX = position.minX;
        trackMinY = position.minY;
        trackMinZ = position.minZ;
        trackMaxX = position.maxX;
        trackMaxY = position.maxY;
        trackMaxZ = position.maxZ;
        encompassTrackHull(targetX, targetY, targetZ);
        if (targetBox != null) {
            encompassTrackHull(targetBox);
        }
    }

    int pushInterval(int ivCount, double lo, double hi, int minSeg, int maxSeg) {
        if (ivCount == ivLo.length) {
            growIntervals(ivCount * 2);
        }
        ivLo[ivCount] = lo;
        ivHi[ivCount] = hi;
        ivMinSeg[ivCount] = minSeg;
        ivMaxSeg[ivCount] = maxSeg;
        return ivCount + 1;
    }

    SimpleCollisionBox contractStartBox(int seg, SimpleCollisionBox sBox, double fMin, double fMax) {
        SimpleCollisionBox toBox = segToBox[seg];
        double tMinX = toBox == null ? segToX[seg] : toBox.minX;
        double tMinY = toBox == null ? segToY[seg] : toBox.minY;
        double tMinZ = toBox == null ? segToZ[seg] : toBox.minZ;
        double tMaxX = toBox == null ? segToX[seg] : toBox.maxX;
        double tMaxY = toBox == null ? segToY[seg] : toBox.maxY;
        double tMaxZ = toBox == null ? segToZ[seg] : toBox.maxZ;
        SimpleCollisionBox contracted = new SimpleCollisionBox(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, false);
        encompassBoxLerp(contracted, sBox.minX, sBox.minY, sBox.minZ, sBox.maxX, sBox.maxY, sBox.maxZ,
                tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, fMin);
        if (fMax != fMin) {
            encompassBoxLerp(contracted, sBox.minX, sBox.minY, sBox.minZ, sBox.maxX, sBox.maxY, sBox.maxZ,
                    tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, fMax);
        }
        return contracted;
    }


    int findFirstSegmentStartingAtOrAfter(int minSeg, int maxSeg, double hi) {
        int left = minSeg;
        int right = maxSeg;
        while (left < right) {
            int mid = (left + right) >>> 1;
            if (segCumStart[mid] < hi) {
                left = mid + 1;
            } else {
                right = mid;
            }
        }
        return left;
    }

    int findFirstSegmentAtOrAfter(int minSeg, int maxSeg, double lo) {
        int left = minSeg;
        int right = maxSeg;
        while (left < right) {
            int mid = (left + right) >>> 1;
            if (segCumStart[mid] + segWeight[mid] < lo) {
                left = mid + 1;
            } else {
                right = mid;
            }
        }
        return left;
    }

    int findLastSegmentAtOrBefore(int minSeg, int maxSeg, double hi) {
        int left = minSeg;
        int right = maxSeg;
        while (left < right) {
            int mid = (left + right) >>> 1;
            if (segCumStart[mid] <= hi) {
                left = mid + 1;
            } else {
                right = mid;
            }
        }
        return left - 1;
    }

    void ensureSnapTreeBuilt() {
        if (snapTreeBuilt) {
            return;
        }
        int cap = 16;
        while (cap < segTail) {
            cap <<= 1;
        }
        if (treePMinX == null || snapTreeCap < cap) {
            int size = cap << 1;
            treePMinX = new double[size];
            treePMinY = new double[size];
            treePMinZ = new double[size];
            treePMaxX = new double[size];
            treePMaxY = new double[size];
            treePMaxZ = new double[size];
            treeTMinX = new double[size];
            treeTMinY = new double[size];
            treeTMinZ = new double[size];
            treeTMaxX = new double[size];
            treeTMaxY = new double[size];
            treeTMaxZ = new double[size];
            treeRMinX = new double[size];
            treeRMinY = new double[size];
            treeRMinZ = new double[size];
            treeRMaxX = new double[size];
            treeRMaxY = new double[size];
            treeRMaxZ = new double[size];
        }
        snapTreeCap = cap;
        int totalNodes = cap << 1;
        Arrays.fill(treePMinX, 0, totalNodes, Double.POSITIVE_INFINITY);
        for (int s = segHead; s < segTail; s++) {
            writeSnapTreeLeaf(cap + s, s);
        }
        for (int node = cap - 1; node >= 1; node--) {
            pullSnapTreeNode(node);
        }
        snapTreeBuilt = true;
    }

    void updateSnapTreeLeaf(int s) {
        if (!snapTreeBuilt) {
            return;
        }
        if (s >= snapTreeCap) {
            snapTreeBuilt = false;
            return;
        }
        int node = snapTreeCap + s;
        writeSnapTreeLeaf(node, s);
        for (node >>>= 1; node >= 1; node >>>= 1) {
            pullSnapTreeNode(node);
        }
    }

    void writeSnapTreeLeaf(int node, int s) {
        SimpleCollisionBox fromBox = segFromBox[s];
        SimpleCollisionBox toBox = segToBox[s];
        double fMinX = fromBox == null ? segFromX[s] : fromBox.minX;
        double fMinY = fromBox == null ? segFromY[s] : fromBox.minY;
        double fMinZ = fromBox == null ? segFromZ[s] : fromBox.minZ;
        double fMaxX = fromBox == null ? segFromX[s] : fromBox.maxX;
        double fMaxY = fromBox == null ? segFromY[s] : fromBox.maxY;
        double fMaxZ = fromBox == null ? segFromZ[s] : fromBox.maxZ;
        double tMinX = toBox == null ? segToX[s] : toBox.minX;
        double tMinY = toBox == null ? segToY[s] : toBox.minY;
        double tMinZ = toBox == null ? segToZ[s] : toBox.minZ;
        double tMaxX = toBox == null ? segToX[s] : toBox.maxX;
        double tMaxY = toBox == null ? segToY[s] : toBox.maxY;
        double tMaxZ = toBox == null ? segToZ[s] : toBox.maxZ;

        double pMinX = Math.min(fMinX, tMinX);
        double pMinY = Math.min(fMinY, tMinY);
        double pMinZ = Math.min(fMinZ, tMinZ);
        double pMaxX = Math.max(fMaxX, tMaxX);
        double pMaxY = Math.max(fMaxY, tMaxY);
        double pMaxZ = Math.max(fMaxZ, tMaxZ);

        treePMinX[node] = pMinX;
        treePMinY[node] = pMinY;
        treePMinZ[node] = pMinZ;
        treePMaxX[node] = pMaxX;
        treePMaxY[node] = pMaxY;
        treePMaxZ[node] = pMaxZ;
        treeTMinX[node] = tMinX;
        treeTMinY[node] = tMinY;
        treeTMinZ[node] = tMinZ;
        treeTMaxX[node] = tMaxX;
        treeTMaxY[node] = tMaxY;
        treeTMaxZ[node] = tMaxZ;
        treeRMinX[node] = tMinX - pMaxX;
        treeRMinY[node] = tMinY - pMaxY;
        treeRMinZ[node] = tMinZ - pMaxZ;
        treeRMaxX[node] = tMaxX - pMinX;
        treeRMaxY[node] = tMaxY - pMinY;
        treeRMaxZ[node] = tMaxZ - pMinZ;
    }

    void pullSnapTreeNode(int node) {
        int left = node << 1;
        int right = left | 1;
        boolean hasL = treePMinX[left] != Double.POSITIVE_INFINITY;
        boolean hasR = treePMinX[right] != Double.POSITIVE_INFINITY;
        if (!hasL && !hasR) {
            treePMinX[node] = Double.POSITIVE_INFINITY;
            return;
        }
        if (!hasL) {
            copySnapTreeNode(right, node);
            return;
        }
        if (!hasR) {
            copySnapTreeNode(left, node);
            return;
        }
        treePMinX[node] = Math.min(treePMinX[left], treePMinX[right]);
        treePMinY[node] = Math.min(treePMinY[left], treePMinY[right]);
        treePMinZ[node] = Math.min(treePMinZ[left], treePMinZ[right]);
        treePMaxX[node] = Math.max(treePMaxX[left], treePMaxX[right]);
        treePMaxY[node] = Math.max(treePMaxY[left], treePMaxY[right]);
        treePMaxZ[node] = Math.max(treePMaxZ[left], treePMaxZ[right]);

        treeTMinX[node] = Math.min(treeTMinX[left], treeTMinX[right]);
        treeTMinY[node] = Math.min(treeTMinY[left], treeTMinY[right]);
        treeTMinZ[node] = Math.min(treeTMinZ[left], treeTMinZ[right]);
        treeTMaxX[node] = Math.max(treeTMaxX[left], treeTMaxX[right]);
        treeTMaxY[node] = Math.max(treeTMaxY[left], treeTMaxY[right]);
        treeTMaxZ[node] = Math.max(treeTMaxZ[left], treeTMaxZ[right]);

        // Associative monoid merge: R(L ++ R) = R(L) U R(R) U (T(R) - P(L))
        treeRMinX[node] = Math.min(Math.min(treeRMinX[left], treeRMinX[right]), treeTMinX[right] - treePMaxX[left]);
        treeRMinY[node] = Math.min(Math.min(treeRMinY[left], treeRMinY[right]), treeTMinY[right] - treePMaxY[left]);
        treeRMinZ[node] = Math.min(Math.min(treeRMinZ[left], treeRMinZ[right]), treeTMinZ[right] - treePMaxZ[left]);
        treeRMaxX[node] = Math.max(Math.max(treeRMaxX[left], treeRMaxX[right]), treeTMaxX[right] - treePMinX[left]);
        treeRMaxY[node] = Math.max(Math.max(treeRMaxY[left], treeRMaxY[right]), treeTMaxY[right] - treePMinY[left]);
        treeRMaxZ[node] = Math.max(Math.max(treeRMaxZ[left], treeRMaxZ[right]), treeTMaxZ[right] - treePMinZ[left]);
    }

    void copySnapTreeNode(int src, int dst) {
        treePMinX[dst] = treePMinX[src];
        treePMinY[dst] = treePMinY[src];
        treePMinZ[dst] = treePMinZ[src];
        treePMaxX[dst] = treePMaxX[src];
        treePMaxY[dst] = treePMaxY[src];
        treePMaxZ[dst] = treePMaxZ[src];
        treeTMinX[dst] = treeTMinX[src];
        treeTMinY[dst] = treeTMinY[src];
        treeTMinZ[dst] = treeTMinZ[src];
        treeTMaxX[dst] = treeTMaxX[src];
        treeTMaxY[dst] = treeTMaxY[src];
        treeTMaxZ[dst] = treeTMaxZ[src];
        treeRMinX[dst] = treeRMinX[src];
        treeRMinY[dst] = treeRMinY[src];
        treeRMinZ[dst] = treeRMinZ[src];
        treeRMaxX[dst] = treeRMaxX[src];
        treeRMaxY[dst] = treeRMaxY[src];
        treeRMaxZ[dst] = treeRMaxZ[src];
    }

    void querySnapTree(int l, int r) {
        ensureSnapTreeBuilt();
        boolean hasL = false;
        double lPMinX = 0.0, lPMinY = 0.0, lPMinZ = 0.0, lPMaxX = 0.0, lPMaxY = 0.0, lPMaxZ = 0.0;
        double lTMinX = 0.0, lTMinY = 0.0, lTMinZ = 0.0, lTMaxX = 0.0, lTMaxY = 0.0, lTMaxZ = 0.0;
        double lRMinX = 0.0, lRMinY = 0.0, lRMinZ = 0.0, lRMaxX = 0.0, lRMaxY = 0.0, lRMaxZ = 0.0;

        boolean hasR = false;
        double rPMinX = 0.0, rPMinY = 0.0, rPMinZ = 0.0, rPMaxX = 0.0, rPMaxY = 0.0, rPMaxZ = 0.0;
        double rTMinX = 0.0, rTMinY = 0.0, rTMinZ = 0.0, rTMaxX = 0.0, rTMaxY = 0.0, rTMaxZ = 0.0;
        double rRMinX = 0.0, rRMinY = 0.0, rRMinZ = 0.0, rRMaxX = 0.0, rRMaxY = 0.0, rRMaxZ = 0.0;

        int li = l + snapTreeCap;
        int ri = r + snapTreeCap;
        while (li < ri) {
            if ((li & 1) != 0) {
                int n = li++;
                if (treePMinX[n] != Double.POSITIVE_INFINITY) {
                    if (!hasL) {
                        hasL = true;
                        lPMinX = treePMinX[n]; lPMinY = treePMinY[n]; lPMinZ = treePMinZ[n];
                        lPMaxX = treePMaxX[n]; lPMaxY = treePMaxY[n]; lPMaxZ = treePMaxZ[n];
                        lTMinX = treeTMinX[n]; lTMinY = treeTMinY[n]; lTMinZ = treeTMinZ[n];
                        lTMaxX = treeTMaxX[n]; lTMaxY = treeTMaxY[n]; lTMaxZ = treeTMaxZ[n];
                        lRMinX = treeRMinX[n]; lRMinY = treeRMinY[n]; lRMinZ = treeRMinZ[n];
                        lRMaxX = treeRMaxX[n]; lRMaxY = treeRMaxY[n]; lRMaxZ = treeRMaxZ[n];
                    } else {
                        lRMinX = Math.min(Math.min(lRMinX, treeRMinX[n]), treeTMinX[n] - lPMaxX);
                        lRMinY = Math.min(Math.min(lRMinY, treeRMinY[n]), treeTMinY[n] - lPMaxY);
                        lRMinZ = Math.min(Math.min(lRMinZ, treeRMinZ[n]), treeTMinZ[n] - lPMaxZ);
                        lRMaxX = Math.max(Math.max(lRMaxX, treeRMaxX[n]), treeTMaxX[n] - lPMinX);
                        lRMaxY = Math.max(Math.max(lRMaxY, treeRMaxY[n]), treeTMaxY[n] - lPMinY);
                        lRMaxZ = Math.max(Math.max(lRMaxZ, treeRMaxZ[n]), treeTMaxZ[n] - lPMinZ);
                        lPMinX = Math.min(lPMinX, treePMinX[n]); lPMinY = Math.min(lPMinY, treePMinY[n]); lPMinZ = Math.min(lPMinZ, treePMinZ[n]);
                        lPMaxX = Math.max(lPMaxX, treePMaxX[n]); lPMaxY = Math.max(lPMaxY, treePMaxY[n]); lPMaxZ = Math.max(lPMaxZ, treePMaxZ[n]);
                        lTMinX = Math.min(lTMinX, treeTMinX[n]); lTMinY = Math.min(lTMinY, treeTMinY[n]); lTMinZ = Math.min(lTMinZ, treeTMinZ[n]);
                        lTMaxX = Math.max(lTMaxX, treeTMaxX[n]); lTMaxY = Math.max(lTMaxY, treeTMaxY[n]); lTMaxZ = Math.max(lTMaxZ, treeTMaxZ[n]);
                    }
                }
            }
            if ((ri & 1) != 0) {
                int n = --ri;
                if (treePMinX[n] != Double.POSITIVE_INFINITY) {
                    if (!hasR) {
                        hasR = true;
                        rPMinX = treePMinX[n]; rPMinY = treePMinY[n]; rPMinZ = treePMinZ[n];
                        rPMaxX = treePMaxX[n]; rPMaxY = treePMaxY[n]; rPMaxZ = treePMaxZ[n];
                        rTMinX = treeTMinX[n]; rTMinY = treeTMinY[n]; rTMinZ = treeTMinZ[n];
                        rTMaxX = treeTMaxX[n]; rTMaxY = treeTMaxY[n]; rTMaxZ = treeTMaxZ[n];
                        rRMinX = treeRMinX[n]; rRMinY = treeRMinY[n]; rRMinZ = treeRMinZ[n];
                        rRMaxX = treeRMaxX[n]; rRMaxY = treeRMaxY[n]; rRMaxZ = treeRMaxZ[n];
                    } else {
                        rRMinX = Math.min(Math.min(treeRMinX[n], rRMinX), rTMinX - treePMaxX[n]);
                        rRMinY = Math.min(Math.min(treeRMinY[n], rRMinY), rTMinY - treePMaxY[n]);
                        rRMinZ = Math.min(Math.min(treeRMinZ[n], rRMinZ), rTMinZ - treePMaxZ[n]);
                        rRMaxX = Math.max(Math.max(treeRMaxX[n], rRMaxX), rTMaxX - treePMinX[n]);
                        rRMaxY = Math.max(Math.max(treeRMaxY[n], rRMaxY), rTMaxY - treePMinY[n]);
                        rRMaxZ = Math.max(Math.max(treeRMaxZ[n], rRMaxZ), rTMaxZ - treePMinZ[n]);
                        rPMinX = Math.min(treePMinX[n], rPMinX); rPMinY = Math.min(treePMinY[n], rPMinY); rPMinZ = Math.min(treePMinZ[n], rPMinZ);
                        rPMaxX = Math.max(treePMaxX[n], rPMaxX); rPMaxY = Math.max(treePMaxY[n], rPMaxY); rPMaxZ = Math.max(treePMaxZ[n], rPMaxZ);
                        rTMinX = Math.min(treeTMinX[n], rTMinX); rTMinY = Math.min(treeTMinY[n], rTMinY); rTMinZ = Math.min(treeTMinZ[n], rTMinZ);
                        rTMaxX = Math.max(treeTMaxX[n], rTMaxX); rTMaxY = Math.max(treeTMaxY[n], rTMaxY); rTMaxZ = Math.max(treeTMaxZ[n], rTMaxZ);
                    }
                }
            }
            li >>>= 1;
            ri >>>= 1;
        }

        if (hasL && hasR) {
            qPMinX = Math.min(lPMinX, rPMinX); qPMinY = Math.min(lPMinY, rPMinY); qPMinZ = Math.min(lPMinZ, rPMinZ);
            qPMaxX = Math.max(lPMaxX, rPMaxX); qPMaxY = Math.max(lPMaxY, rPMaxY); qPMaxZ = Math.max(lPMaxZ, rPMaxZ);
            qTMinX = Math.min(lTMinX, rTMinX); qTMinY = Math.min(lTMinY, rTMinY); qTMinZ = Math.min(lTMinZ, rTMinZ);
            qTMaxX = Math.max(lTMaxX, rTMaxX); qTMaxY = Math.max(lTMaxY, rTMaxY); qTMaxZ = Math.max(lTMaxZ, rTMaxZ);
            qRMinX = Math.min(Math.min(lRMinX, rRMinX), rTMinX - lPMaxX);
            qRMinY = Math.min(Math.min(lRMinY, rRMinY), rTMinY - lPMaxY);
            qRMinZ = Math.min(Math.min(lRMinZ, rRMinZ), rTMinZ - lPMaxZ);
            qRMaxX = Math.max(Math.max(lRMaxX, rRMaxX), rTMaxX - lPMinX);
            qRMaxY = Math.max(Math.max(lRMaxY, rRMaxY), rTMaxY - lPMinY);
            qRMaxZ = Math.max(Math.max(lRMaxZ, rRMaxZ), rTMaxZ - lPMinZ);
        } else if (hasL) {
            qPMinX = lPMinX; qPMinY = lPMinY; qPMinZ = lPMinZ; qPMaxX = lPMaxX; qPMaxY = lPMaxY; qPMaxZ = lPMaxZ;
            qTMinX = lTMinX; qTMinY = lTMinY; qTMinZ = lTMinZ; qTMaxX = lTMaxX; qTMaxY = lTMaxY; qTMaxZ = lTMaxZ;
            qRMinX = lRMinX; qRMinY = lRMinY; qRMinZ = lRMinZ; qRMaxX = lRMaxX; qRMaxY = lRMaxY; qRMaxZ = lRMaxZ;
        } else if (hasR) {
            qPMinX = rPMinX; qPMinY = rPMinY; qPMinZ = rPMinZ; qPMaxX = rPMaxX; qPMaxY = rPMaxY; qPMaxZ = rPMaxZ;
            qTMinX = rTMinX; qTMinY = rTMinY; qTMinZ = rTMinZ; qTMaxX = rTMaxX; qTMaxY = rTMaxY; qTMaxZ = rTMaxZ;
            qRMinX = rRMinX; qRMinY = rRMinY; qRMinZ = rRMinZ; qRMaxX = rRMaxX; qRMaxY = rRMaxY; qRMaxZ = rRMaxZ;
        } else {
            qPMinX = Double.POSITIVE_INFINITY;
        }
    }


    void encompassSegmentFromBox(int seg, SimpleCollisionBox box) {
        SimpleCollisionBox fromBox = segFromBox[seg];
        if (fromBox == null) {
            if (box.minX == segFromX[seg] && box.maxX == segFromX[seg]
                    && box.minY == segFromY[seg] && box.maxY == segFromY[seg]
                    && box.minZ == segFromZ[seg] && box.maxZ == segFromZ[seg]) {
                return;
            }
            fromBox = new SimpleCollisionBox(segFromX[seg], segFromY[seg], segFromZ[seg],
                    segFromX[seg], segFromY[seg], segFromZ[seg], false);
            segFromBox[seg] = fromBox;
        }
        fromBox.encompass(box);
        updateSnapTreeLeaf(seg);
        encompassTrackHull(box);
    }

    void encompassSegmentToBox(int seg, SimpleCollisionBox box) {
        SimpleCollisionBox toBox = segToBox[seg];
        if (toBox == null) {
            toBox = new SimpleCollisionBox(segToX[seg], segToY[seg], segToZ[seg],
                    segToX[seg], segToY[seg], segToZ[seg], false);
            segToBox[seg] = toBox;
        }
        toBox.encompass(box);
        updateSnapTreeLeaf(seg);
        encompassTrackHull(box);
    }

    void encompassSegmentFromPoint(int seg, double x, double y, double z) {
        SimpleCollisionBox fromBox = segFromBox[seg];
        if (fromBox == null) {
            if (x == segFromX[seg] && y == segFromY[seg] && z == segFromZ[seg]) {
                return;
            }
            fromBox = new SimpleCollisionBox(segFromX[seg], segFromY[seg], segFromZ[seg],
                    segFromX[seg], segFromY[seg], segFromZ[seg], false);
            segFromBox[seg] = fromBox;
        }
        fromBox.encompass(x, y, z);
        updateSnapTreeLeaf(seg);
        encompassTrackHull(x, y, z);
    }

    void encompassSegmentToPoint(int seg, double x, double y, double z) {
        SimpleCollisionBox toBox = segToBox[seg];
        if (toBox == null) {
            if (x == segToX[seg] && y == segToY[seg] && z == segToZ[seg]) {
                return;
            }
            toBox = new SimpleCollisionBox(segToX[seg], segToY[seg], segToZ[seg],
                    segToX[seg], segToY[seg], segToZ[seg], false);
            segToBox[seg] = toBox;
        }
        toBox.encompass(x, y, z);
        updateSnapTreeLeaf(seg);
        encompassTrackHull(x, y, z);
    }


    void encompassTrackHull(double x, double y, double z) {
        if (x < trackMinX) trackMinX = x;
        if (y < trackMinY) trackMinY = y;
        if (z < trackMinZ) trackMinZ = z;
        if (x > trackMaxX) trackMaxX = x;
        if (y > trackMaxY) trackMaxY = y;
        if (z > trackMaxZ) trackMaxZ = z;
    }

    void encompassTrackHull(SimpleCollisionBox box) {
        if (box.minX < trackMinX) trackMinX = box.minX;
        if (box.minY < trackMinY) trackMinY = box.minY;
        if (box.minZ < trackMinZ) trackMinZ = box.minZ;
        if (box.maxX > trackMaxX) trackMaxX = box.maxX;
        if (box.maxY > trackMaxY) trackMaxY = box.maxY;
        if (box.maxZ > trackMaxZ) trackMaxZ = box.maxZ;
    }

    double maxDistanceSquaredTrackHull(double x, double y, double z) {
        double dx = Math.max(Math.abs(trackMinX - x), Math.abs(trackMaxX - x));
        double dy = Math.max(Math.abs(trackMinY - y), Math.abs(trackMaxY - y));
        double dz = Math.max(Math.abs(trackMinZ - z), Math.abs(trackMaxZ - z));
        return dx * dx + dy * dy + dz * dz;
    }


    void sampleRangeWithTree(double lo, double hi, int minSeg, int maxSeg, SimpleCollisionBox out) {
        int firstSeg = findFirstSegmentAtOrAfter(minSeg, maxSeg, lo);
        if (firstSeg >= maxSeg) {
            return;
        }
        int lastSeg = findLastSegmentAtOrBefore(firstSeg, maxSeg, hi);
        if (lastSeg < firstSeg) {
            return;
        }
        if (lastSeg - firstSeg >= 3) {
            sampleSegmentRange(lo, hi, firstSeg, firstSeg + 1, out);
            querySnapTree(firstSeg + 1, lastSeg);
            if (qPMinX != Double.POSITIVE_INFINITY) {
                out.encompass(qPMinX, qPMinY, qPMinZ);
                out.encompass(qPMaxX, qPMaxY, qPMaxZ);
            }
            sampleSegmentRange(lo, hi, lastSeg, lastSeg + 1, out);
        } else {
            sampleSegmentRange(lo, hi, firstSeg, lastSeg + 1, out);
        }
    }

    void sampleSingleSegmentWithFromBox(int s, double lo, double hi, SimpleCollisionBox customFromBox, boolean includeNominalTrack, SimpleCollisionBox out) {
        double segStart = segCumStart[s];
        int w = segWeight[s];
        double segEnd = segStart + w;
        if (segStart > hi || segEnd < lo) {
            return;
        }
        SimpleCollisionBox toBox = segToBox[s];
        double tMinX = toBox == null ? segToX[s] : toBox.minX;
        double tMinY = toBox == null ? segToY[s] : toBox.minY;
        double tMinZ = toBox == null ? segToZ[s] : toBox.minZ;
        double tMaxX = toBox == null ? segToX[s] : toBox.maxX;
        double tMaxY = toBox == null ? segToY[s] : toBox.maxY;
        double tMaxZ = toBox == null ? segToZ[s] : toBox.maxZ;

        // customFromBox already holds the contracted current position box for all trajectories on segment s
        out.encompass(customFromBox);
        if (hi >= segEnd) {
            out.encompass(tMinX, tMinY, tMinZ);
            out.encompass(tMaxX, tMaxY, tMaxZ);
        }

        SimpleCollisionBox existingFrom = segFromBox[s];
        if (existingFrom != null || includeNominalTrack) {
            double t0 = lo <= segStart ? 0.0 : (lo - segStart) / w;
            double t1 = hi >= segEnd ? 1.0 : (hi - segStart) / w;
            if (t0 > 0.0 && t0 < 1.0) {
                t0 = Math.max(0.0, t0 - lerpEps);
            }
            if (t1 > 0.0 && t1 < 1.0) {
                t1 = Math.min(1.0, t1 + lerpEps);
            }
            double fMinX = existingFrom == null ? segFromX[s] : existingFrom.minX;
            double fMinY = existingFrom == null ? segFromY[s] : existingFrom.minY;
            double fMinZ = existingFrom == null ? segFromZ[s] : existingFrom.minZ;
            double fMaxX = existingFrom == null ? segFromX[s] : existingFrom.maxX;
            double fMaxY = existingFrom == null ? segFromY[s] : existingFrom.maxY;
            double fMaxZ = existingFrom == null ? segFromZ[s] : existingFrom.maxZ;
            encompassBoxLerp(out, fMinX, fMinY, fMinZ, fMaxX, fMaxY, fMaxZ,
                    tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, t0);
            if (t1 != t0) {
                encompassBoxLerp(out, fMinX, fMinY, fMinZ, fMaxX, fMaxY, fMaxZ,
                        tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, t1);
            }
        }
    }


    void sampleIntervals(int count, SimpleCollisionBox result) {
        if (count <= INTERVAL_SORT_MIN_COUNT) {
            for (int i = 0; i < count; i++) {
                sampleSegmentRange(ivLo[i], ivHi[i], ivMinSeg[i], ivMaxSeg[i], result);
            }
            return;
        }

        // Large-P fast path: sort by (minSeg, lo), merge overlapping intervals with same minSeg, then sample once
        sortIntervals(0, count - 1);
        int merged = 0;
        for (int i = 1; i < count; i++) {
            if (ivMinSeg[i] == ivMinSeg[merged] && ivLo[i] <= ivHi[merged]) {
                if (ivHi[i] > ivHi[merged]) {
                    ivHi[merged] = ivHi[i];
                }
                if (ivMaxSeg[i] > ivMaxSeg[merged]) {
                    ivMaxSeg[merged] = ivMaxSeg[i];
                }
            } else {
                merged++;
                ivLo[merged] = ivLo[i];
                ivHi[merged] = ivHi[i];
                ivMinSeg[merged] = ivMinSeg[i];
                ivMaxSeg[merged] = ivMaxSeg[i];
            }
        }
        int total = merged + 1;
        for (int i = 0; i < total; i++) {
            sampleSegmentRange(ivLo[i], ivHi[i], ivMinSeg[i], ivMaxSeg[i], result);
        }
    }

    void sortIntervals(int low, int high) {
        // Quicksort with insertion sort cutoff on primitive arrays (zero allocation)
        if (high - low <= INSERTION_SORT_CUTOFF) {
            for (int i = low + 1; i <= high; i++) {
                double lo = ivLo[i];
                double hi = ivHi[i];
                int minSeg = ivMinSeg[i];
                int maxSeg = ivMaxSeg[i];
                int j = i - 1;
                while (j >= low && (ivMinSeg[j] > minSeg || (ivMinSeg[j] == minSeg && ivLo[j] > lo))) {
                    ivLo[j + 1] = ivLo[j];
                    ivHi[j + 1] = ivHi[j];
                    ivMinSeg[j + 1] = ivMinSeg[j];
                    ivMaxSeg[j + 1] = ivMaxSeg[j];
                    j--;
                }
                ivLo[j + 1] = lo;
                ivHi[j + 1] = hi;
                ivMinSeg[j + 1] = minSeg;
                ivMaxSeg[j + 1] = maxSeg;
            }
            return;
        }

        int mid = (low + high) >>> 1;
        int pivotMinSeg = ivMinSeg[mid];
        double pivotLo = ivLo[mid];
        int i = low;
        int j = high;
        while (i <= j) {
            while (ivMinSeg[i] < pivotMinSeg || (ivMinSeg[i] == pivotMinSeg && ivLo[i] < pivotLo)) {
                i++;
            }
            while (ivMinSeg[j] > pivotMinSeg || (ivMinSeg[j] == pivotMinSeg && ivLo[j] > pivotLo)) {
                j--;
            }
            if (i <= j) {
                double tLo = ivLo[i];
                double tHi = ivHi[i];
                int tMin = ivMinSeg[i];
                int tMax = ivMaxSeg[i];
                ivLo[i] = ivLo[j];
                ivHi[i] = ivHi[j];
                ivMinSeg[i] = ivMinSeg[j];
                ivMaxSeg[i] = ivMaxSeg[j];
                ivLo[j] = tLo;
                ivHi[j] = tHi;
                ivMinSeg[j] = tMin;
                ivMaxSeg[j] = tMax;
                i++;
                j--;
            }
        }
        if (low < j) {
            sortIntervals(low, j);
        }
        if (i < high) {
            sortIntervals(i, high);
        }
    }

    void sampleSegmentRange(double lo, double hi, int minSeg, int maxSeg, SimpleCollisionBox out) {
        // Binary search for first segment s in [minSeg, maxSeg) with segCumStart[s] + segWeight[s] >= lo
        int left = minSeg;
        int right = maxSeg;
        while (left < right) {
            int mid = (left + right) >>> 1;
            if (segCumStart[mid] + segWeight[mid] < lo) {
                left = mid + 1;
            } else {
                right = mid;
            }
        }

        for (int s = left; s < maxSeg; s++) {
            double segStart = segCumStart[s];
            if (segStart > hi) {
                break;
            }
            int w = segWeight[s];
            double segEnd = segStart + w;
            if (segEnd < lo) {
                continue;
            }

            SimpleCollisionBox fromBox = segFromBox[s];
            SimpleCollisionBox toBox = segToBox[s];

            double t0 = lo <= segStart ? 0.0 : (lo - segStart) / w;
            double t1 = hi >= segEnd ? 1.0 : (hi - segStart) / w;
            boolean t0Interior = t0 > 0.0 && t0 < 1.0;
            boolean t1Interior = t1 > 0.0 && t1 < 1.0;
            if (t0Interior) {
                t0 = Math.max(0.0, t0 - lerpEps);
            }
            if (t1Interior) {
                t1 = Math.min(1.0, t1 + lerpEps);
            }

            if (fromBox == null && toBox == null) {
                double fx = segFromX[s];
                double fy = segFromY[s];
                double fz = segFromZ[s];
                double tx = segToX[s];
                double ty = segToY[s];
                double tz = segToZ[s];
                double dx = tx - fx;
                double dy = ty - fy;
                double dz = tz - fz;
                if (t0Interior || t1Interior) {
                    // 2 ULP covers double rounding between sequential lerp(lerp(a, b, t1), b, t2) and single-step lerp
                    double ux = 2.0 * Math.ulp(Math.max(Math.abs(fx), Math.abs(tx)));
                    double uy = 2.0 * Math.ulp(Math.max(Math.abs(fy), Math.abs(ty)));
                    double uz = 2.0 * Math.ulp(Math.max(Math.abs(fz), Math.abs(tz)));
                    double x0 = fx + t0 * dx;
                    double y0 = fy + t0 * dy;
                    double z0 = fz + t0 * dz;
                    out.encompass(x0 - ux, y0 - uy, z0 - uz);
                    out.encompass(x0 + ux, y0 + uy, z0 + uz);
                    if (t1 != t0) {
                        double x1 = fx + t1 * dx;
                        double y1 = fy + t1 * dy;
                        double z1 = fz + t1 * dz;
                        out.encompass(x1 - ux, y1 - uy, z1 - uz);
                        out.encompass(x1 + ux, y1 + uy, z1 + uz);
                    }
                } else {
                    out.encompass(
                            t0 == 0.0 ? fx : (t0 == 1.0 ? tx : fx + t0 * dx),
                            t0 == 0.0 ? fy : (t0 == 1.0 ? ty : fy + t0 * dy),
                            t0 == 0.0 ? fz : (t0 == 1.0 ? tz : fz + t0 * dz)
                    );
                    if (t1 != t0) {
                        out.encompass(
                                t1 == 0.0 ? fx : (t1 == 1.0 ? tx : fx + t1 * dx),
                                t1 == 0.0 ? fy : (t1 == 1.0 ? ty : fy + t1 * dy),
                                t1 == 0.0 ? fz : (t1 == 1.0 ? tz : fz + t1 * dz)
                        );
                    }
                }
            } else {
                double fMinX = fromBox == null ? segFromX[s] : fromBox.minX;
                double fMinY = fromBox == null ? segFromY[s] : fromBox.minY;
                double fMinZ = fromBox == null ? segFromZ[s] : fromBox.minZ;
                double fMaxX = fromBox == null ? segFromX[s] : fromBox.maxX;
                double fMaxY = fromBox == null ? segFromY[s] : fromBox.maxY;
                double fMaxZ = fromBox == null ? segFromZ[s] : fromBox.maxZ;
                double tMinX = toBox == null ? segToX[s] : toBox.minX;
                double tMinY = toBox == null ? segToY[s] : toBox.minY;
                double tMinZ = toBox == null ? segToZ[s] : toBox.minZ;
                double tMaxX = toBox == null ? segToX[s] : toBox.maxX;
                double tMaxY = toBox == null ? segToY[s] : toBox.maxY;
                double tMaxZ = toBox == null ? segToZ[s] : toBox.maxZ;
                encompassBoxLerp(out, fMinX, fMinY, fMinZ, fMaxX, fMaxY, fMaxZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, t0);
                if (t1 != t0) {
                    encompassBoxLerp(out, fMinX, fMinY, fMinZ, fMaxX, fMaxY, fMaxZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, t1);
                }
            }
        }
    }


    void appendSegment(double cumStart, int weight, double fx, double fy, double fz, double tx, double ty, double tz, @Nullable SimpleCollisionBox fromBox, @Nullable SimpleCollisionBox toBox) {
        if (segTail == segCumStart.length) {
            int newCap = segCumStart.length * 2;
            segCumStart = Arrays.copyOf(segCumStart, newCap);
            segWeight = Arrays.copyOf(segWeight, newCap);
            segFromX = Arrays.copyOf(segFromX, newCap);
            segFromY = Arrays.copyOf(segFromY, newCap);
            segFromZ = Arrays.copyOf(segFromZ, newCap);
            segToX = Arrays.copyOf(segToX, newCap);
            segToY = Arrays.copyOf(segToY, newCap);
            segToZ = Arrays.copyOf(segToZ, newCap);
            segFromBox = Arrays.copyOf(segFromBox, newCap);
            segToBox = Arrays.copyOf(segToBox, newCap);
        }
        int s = segTail++;
        segCumStart[s] = cumStart;
        segWeight[s] = weight;
        segFromX[s] = fx;
        segFromY[s] = fy;
        segFromZ[s] = fz;
        segToX[s] = tx;
        segToY[s] = ty;
        segToZ[s] = tz;
        segFromBox[s] = fromBox;
        segToBox[s] = toBox;
        updateSnapTreeLeaf(s);
        encompassTrackHull(fx, fy, fz);
        encompassTrackHull(tx, ty, tz);
        if (fromBox != null) encompassTrackHull(fromBox);
        if (toBox != null) encompassTrackHull(toBox);
    }


    void growIntervals(int newCap) {
        ivLo = Arrays.copyOf(ivLo, newCap);
        ivHi = Arrays.copyOf(ivHi, newCap);
        ivMinSeg = Arrays.copyOf(ivMinSeg, newCap);
        ivMaxSeg = Arrays.copyOf(ivMaxSeg, newCap);
    }

}
