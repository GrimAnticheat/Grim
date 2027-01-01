package ac.grim.grimac.utils.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The clock bounds on a 1.9-1.21.1 client's interpolation. A client can't apply an update before the server sent it nor
 * run ticks faster than one every 50 ms (at most), and a client that keeps answering runs the ticks that come due (at
 * least). Measured on real 1.14.4 clients against their own interpolation step, these held on every hit.
 */
class ReachInterpolationClockTest {
    private static final long MS = 1_000_000L;

    @Test
    void atMostOneTickPer50MsPlusHowLateOneMayRun() {
        assertEquals(1, ReachInterpolationData.maxTicksSince(0, 20 * MS, 50 * MS));
        assertEquals(2, ReachInterpolationData.maxTicksSince(0, 99 * MS, 50 * MS));
        assertEquals(3, ReachInterpolationData.maxTicksSince(0, 100 * MS, 50 * MS));
    }

    @Test
    void aStallAllowsTheTicksItOwes() {
        // 250 ms stopped, then the client runs what it owes back to back
        assertEquals(5, ReachInterpolationData.maxTicksSince(0, 20 * MS, 250 * MS));
    }

    @Test
    void atLeastTheTicksThatCameDueWhileItWasAnswering() {
        assertEquals(0, ReachInterpolationData.minTicksSince(0, 60 * MS, 50 * MS));
        assertEquals(1, ReachInterpolationData.minTicksSince(0, 100 * MS, 50 * MS));
        assertEquals(2, ReachInterpolationData.minTicksSince(0, 160 * MS, 50 * MS));
    }

    @Test
    void goingQuietGivesUpTheLowerBound() {
        assertEquals(0, ReachInterpolationData.minTicksSince(0, 160 * MS, 200 * MS));
    }
}
