package ac.grim.grimac.manager;

import java.util.ArrayDeque;

/**
 * The client's own attack charge (Player#attackStrengthTicker) as far as its packets show it, never lower than what the
 * client has. On 1.21.11+ the client adds 1 at the end of every tick and sets it to 0 when it attacks or stabs, and a new
 * LocalPlayer (join, respawn, dimension change) starts at 0 and doesn't tick until it has loaded. It also resets at the
 * end of a tick in which its main hand changed item, after a miss and when it lets go of a half mined block. Those are
 * left out: a packet can't tell a miss from a swing that doesn't reset, and the client's main hand at the end of its tick
 * isn't always the slot it last sent or the item our copy of the inventory has. Leaving a reset out only keeps the
 * count higher than the client's, so a stab this calls early is one the client itself wouldn't have sent.
 * AttackCooldownHandler keeps one per player next to its own count, which runs low.
 */
public final class MaximumAttackCharge {
    // Before the first reset we can see, the client could have any charge
    static final int UNKNOWN = 1 << 20;

    private int ticks = UNKNOWN;
    // Attack speeds the client could be using, each with the transaction that proves it has moved past it. We apply a
    // new attack speed at the transaction before its packet, a little before the client does
    private final ArrayDeque<double[]> speeds = new ArrayDeque<>();

    /** MultiPlayerGameMode#attack resets the charge right after it sends an attack (not as a 1.21.11 spectator). */
    void onAttack() {
        ticks = 0;
    }

    /** MultiPlayerGameMode#piercingAttack resets it right after it sends a stab (Player#onAttack). */
    void onStab() {
        ticks = 0;
    }

    /** The client loaded a new LocalPlayer: its charge is 0, it hasn't ticked yet. */
    void onLoaded() {
        ticks = 0;
    }

    /** Player#tick adds 1. */
    void onTickEnd() {
        ticks = Math.min(ticks + 1, UNKNOWN);
    }

    /**
     * The server sent the client a new attack speed (or a respawn, which puts it back to the base value). Until a
     * transaction sent after it comes back, the client can still be on the one before it or on the one we have now.
     */
    void onSpeedSent(double speed, int transactionAfter, double current) {
        double[] last = speeds.peekLast();
        if (last != null) last[1] = transactionAfter;
        speeds.add(new double[]{current, transactionAfter});
        speeds.add(new double[]{speed, Integer.MAX_VALUE});
    }

    /** Forgets the attack speeds the client is past. */
    void prune(int lastTransactionReceived) {
        speeds.removeIf(speed -> speed[1] <= lastTransactionReceived);
    }

    /** The highest attack speed the client could be using right now. */
    double attackSpeed(double current, int lastTransactionReceived) {
        prune(lastTransactionReceived);
        double speed = current;
        for (double[] sent : speeds) speed = Math.max(speed, sent[0]);
        return speed;
    }

    int ticks() {
        return ticks;
    }

    /** Player#cannotAttackWithItem(stack, 0), which the client checks before it attacks or stabs, in the same float math. */
    public static float charge(int ticks, double attackSpeed) {
        float delay = (float) (1.0 / attackSpeed * 20.0);
        return (float) ticks / delay;
    }

    public static boolean tooEarly(float minimumCharge, int ticks, double attackSpeed) {
        return minimumCharge > 0.0F && charge(ticks, attackSpeed) < minimumCharge;
    }
}
