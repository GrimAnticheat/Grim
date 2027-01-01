package ac.grim.grimac.utils.latency;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientTickRateTest {
    private static final long MS = 1_000_000L;

    @Test
    void twentyASecondNeverSlows() {
        ClientTickRate rate = new ClientTickRate();
        rate.confirmed(rate.sent(true, 0), true, 50 * MS);
        assertFalse(rate.maySlowBetween(0, 60_000 * MS));
    }

    @Test
    void slowFromTheSendUntilATickAfterTheNormalStateIsAnswered() {
        ClientTickRate rate = new ClientTickRate();
        rate.sent(false, 100 * MS);
        assertFalse(rate.maySlowBetween(0, 99 * MS));
        assertTrue(rate.maySlowBetween(0, 100 * MS));

        int normal = rate.sent(true, 2_000 * MS);
        assertTrue(rate.maySlowBetween(5_000 * MS, 9_000 * MS));
        rate.confirmed(normal, true, 2_100 * MS);
        assertTrue(rate.maySlowBetween(3_000 * MS, 9_000 * MS));
        assertFalse(rate.maySlowBetween(3_101 * MS, 9_000 * MS));
    }

    @Test
    void aSlowStateSentAfterTheNormalOneKeepsItSlow() {
        ClientTickRate rate = new ClientTickRate();
        rate.sent(false, 0);
        int normal = rate.sent(true, 1_000 * MS);
        rate.sent(false, 1_200 * MS);
        rate.confirmed(normal, true, 1_300 * MS);
        assertTrue(rate.maySlowBetween(10_000 * MS, 20_000 * MS));
    }

    @Test
    void aLaterSlowStretchStartsWhenItIsSent() {
        ClientTickRate rate = new ClientTickRate();
        rate.sent(false, 0);
        rate.confirmed(rate.sent(true, 1_000 * MS), true, 1_100 * MS);
        rate.sent(false, 10_000 * MS);
        assertFalse(rate.maySlowBetween(3_000 * MS, 9_999 * MS));
        assertTrue(rate.maySlowBetween(3_000 * MS, 10_000 * MS));
    }
}
