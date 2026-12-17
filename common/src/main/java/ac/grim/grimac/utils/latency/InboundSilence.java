package ac.grim.grimac.utils.latency;

/**
 * Arrival times of the packets that show a client is running (tick packets, transaction answers and attacks), and the
 * longest it went quiet over a span. A 1.9-1.21.1 client can run a tick without sending anything; how long it went quiet
 * bounds how late its ticks can have run, which {@link ac.grim.grimac.utils.data.ReachInterpolationData} needs to bound
 * how far an entity's interpolation can have got on it.
 */
public final class InboundSilence {
    private final long[] times;
    private int head, size;

    public InboundSilence() {
        this(128);
    }

    InboundSilence(int capacity) {
        times = new long[capacity];
    }

    public synchronized void mark(long nanos) {
        times[head] = nanos;
        head = (head + 1) % times.length;
        if (size < times.length) size++;
    }

    /**
     * The longest gap between the client's packets from the last one before {@code from} up to {@code now}, counting
     * the gap from its latest packet to {@code now}. A span the ring no longer reaches back over counts as one gap.
     */
    public synchronized long longestSince(long from, long now) {
        long longest = 0, later = now;
        for (int i = 1; i <= size; i++) {
            long t = times[(head - i + times.length) % times.length];
            longest = Math.max(longest, later - t);
            if (t < from) return longest;
            later = t;
        }
        return Math.max(longest, later - from);
    }
}
