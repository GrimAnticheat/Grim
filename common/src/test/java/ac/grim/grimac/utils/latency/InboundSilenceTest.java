package ac.grim.grimac.utils.latency;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InboundSilenceTest {
    private static final long MS = 1_000_000L;

    @Test
    void steadyClientIsQuietForOneGap() {
        InboundSilence s = new InboundSilence();
        for (long t = 0; t <= 200; t += 50) s.mark(t * MS);
        // packets every 50 ms, asked 20 ms after the last one
        assertEquals(50 * MS, s.longestSince(60 * MS, 220 * MS));
    }

    @Test
    void aStallThatBeganBeforeTheSpanCountsInFull() {
        InboundSilence s = new InboundSilence();
        s.mark(0);
        s.mark(50 * MS);
        s.mark(300 * MS);       // 250 ms without a packet, ending inside the span asked about
        assertEquals(250 * MS, s.longestSince(100 * MS, 320 * MS));
    }

    @Test
    void theTimeSinceTheLastPacketCounts() {
        InboundSilence s = new InboundSilence();
        s.mark(0);
        s.mark(50 * MS);
        assertEquals(150 * MS, s.longestSince(40 * MS, 200 * MS));
    }

    @Test
    void aSpanTheRingNoLongerCoversCountsAsOneGap() {
        InboundSilence s = new InboundSilence(4);
        for (long t = 100; t <= 400; t += 10) s.mark(t * MS);     // the ring keeps 370, 380, 390 and 400
        assertEquals(370 * MS, s.longestSince(0, 400 * MS));
    }

    @Test
    void noPacketsAtAll() {
        assertEquals(100 * MS, new InboundSilence().longestSince(0, 100 * MS));
    }
}
