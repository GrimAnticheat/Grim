package ac.grim.grimac.utils.latency;

/**
 * When a 1.20.3+ client could have been ticking slower than 20 a second, or with every entity but players frozen,
 * because the server sent it a tick rate below 20 ({@code /tick rate}) or froze it ({@code /tick freeze}). A rate
 * above 20 doesn't shorten the client's ticks, it keeps them at 50 ms at least. The client may be on such a state
 * from when the server sends it, and is off it again a tick after it answered the transaction after the state that
 * ends it. A tick is a second at most, the client takes the rate as 1 at least.
 */
public final class ClientTickRate {
    static final long LONGEST_TICK_NANOS = 1_000_000_000L;

    private int sent;
    private long slowFrom = Long.MAX_VALUE;
    private long slowUntil = Long.MIN_VALUE;

    /**
     * The server sent a tick state at {@code nanos}, {@code normal} when it ticks the client at 20 a second with
     * nothing frozen. Returns the number {@link #confirmed} takes once the client answered the transaction after it.
     */
    public synchronized int sent(boolean normal, long nanos) {
        if (!normal && slowUntil != Long.MAX_VALUE) {
            // a new slow stretch, or the last one again if it hadn't ended yet
            if (slowUntil < nanos) slowFrom = nanos;
            slowUntil = Long.MAX_VALUE;
        }
        return ++sent;
    }

    public synchronized void confirmed(int state, boolean normal, long nanos) {
        // only the latest state ends a slow stretch, a slow one sent after it keeps it going
        if (normal && state == sent && slowUntil == Long.MAX_VALUE) slowUntil = nanos + LONGEST_TICK_NANOS;
    }

    /**
     * Whether the client could have been ticking slower than 20 a second, or with entities frozen, at any point from
     * {@code from} to {@code now}.
     */
    public synchronized boolean maySlowBetween(long from, long now) {
        return slowFrom <= now && slowUntil >= from;
    }
}
