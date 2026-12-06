package ac.grim.grimac.manager;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A 26.3 client's own attack charge rules (Player#tick, Minecraft#startAttack, MultiPlayerGameMode#attack, #piercingAttack,
 * #stopDestroyBlock and #ensureHasSentCarriedItem, LocalPlayer#tick waiting for the client to load), played at random
 * against MaximumAttackCharge. The server's packets reach the client late, our copy of the inventory applies each one up
 * to a tick before the client does, the server changes held items on its own, slots get flicked away and back inside one
 * tick, and players respawn. The attack speed is the client's own, when a new one applies is the attribute tracking's
 * job. Every stab this client sends passed its own charge check, so MaximumAttackCharge must never call one early.
 */
class MaximumAttackChargeTest {
    // items with their attack speed (the 26.3 values: a spear's is 1.0F / its swing time) and minimum attack charge
    private static final String[] ITEM = {"netherite_sword", "iron_spear", "air", "netherite_pickaxe", "copper_spear",
            "wooden_spear", "diamond_spear", "netherite_spear"};
    private static final double[] SPEED = {1.6, 1.0F / 0.95F, 4.0, 1.2, 1.0F / 0.85F, 1.0F / 0.65F, 1.0F / 1.05F, 1.0F / 1.15F};
    private static final float[] MINIMUM = {0.0F, 1.0F, 0.0F, 0.0F, 1.0F, 1.0F, 1.0F, 1.0F};
    private static final double BASE = 4.0;
    private static final int SLOTS = 6;

    private static final class Game {
        final Random random;
        final MaximumAttackCharge grim = new MaximumAttackCharge();
        final boolean skipCheck;
        final int lag;
        // what the server, the client and our copy have in each slot
        final int[] server = new int[SLOTS], client = new int[SLOTS], copy = new int[SLOTS];
        int ticker, clientSlot, sentSlot, lastHand, loading;
        boolean mining;
        double clientSpeed;
        // packets on their way: {tick it lands, kind, a, b}; kind 0 = attack speed, 1 = slot contents, 2 = respawn
        final ArrayDeque<double[]> forClient = new ArrayDeque<>(), forCopy = new ArrayDeque<>();
        int tick, stabs, early, firstTick;

        Game(long seed, boolean skipCheck) {
            random = new Random(seed);
            this.skipCheck = skipCheck;
            lag = random.nextInt(16);
            for (int s = 0; s < SLOTS; s++) server[s] = client[s] = copy[s] = random.nextInt(ITEM.length);
            lastHand = client[0];
            clientSpeed = SPEED[client[0]];
        }

        /** The server sends a packet; our copy applies it up to a tick before the client does. */
        void send(double kind, double a, double b) {
            int clientAt = tick + lag;
            forClient.add(new double[]{clientAt, kind, a, b});
            forCopy.add(new double[]{Math.max(tick, clientAt - random.nextInt(2)), kind, a, b});
        }

        void apply(double[] packet, boolean onClient) {
            int kind = (int) packet[1];
            if (kind == 1) {
                (onClient ? client : copy)[(int) packet[2]] = (int) packet[3];
            } else if (!onClient) {
                return;      // only the inventory has a copy here
            } else if (kind == 0) {
                clientSpeed = packet[2];
            } else {         // a respawn: a new LocalPlayer at 0 that waits to load, on the base attack speed
                ticker = 0;
                clientSpeed = BASE;
                lastHand = client[clientSlot];
                loading = 1 + random.nextInt(10);
                mining = false;
            }
        }

        void packets() {
            while (!forClient.isEmpty() && forClient.peek()[0] <= tick) apply(forClient.poll(), true);
            while (!forCopy.isEmpty() && forCopy.peek()[0] <= tick) apply(forCopy.poll(), false);
        }

        /** MultiPlayerGameMode#ensureHasSentCarriedItem: sends the slot only if it isn't the last one sent. */
        void sendSlot() {
            if (clientSlot == sentSlot) return;
            sentSlot = clientSlot;
            send(0, SPEED[server[sentSlot]], 0);     // the server swaps the item's attributes in
        }

        void stab() {
            stabs++;
            if ((float) (ticker - 1) / (float) (1.0 / clientSpeed * 20.0) < MINIMUM[client[clientSlot]]) firstTick++;
            if (MaximumAttackCharge.tooEarly(MINIMUM[copy[sentSlot]], grim.ticks(), clientSpeed)) early++;
            grim.onStab();
            ticker = 0;      // Player#onAttack
        }

        void clientTick() {
            packets();

            // the server changes an item on its own now and then, or respawns the player
            if (random.nextInt(50) == 0) {
                int slot = random.nextInt(SLOTS), item = random.nextInt(ITEM.length);
                server[slot] = item;
                send(1, slot, item);
                if (slot == sentSlot) send(0, SPEED[item], 0);
            }
            if (random.nextInt(400) == 0) {
                send(2, 0, 0);
                send(0, SPEED[server[sentSlot]], 0);
            }

            if (loading > 0) {           // LocalPlayer#tick does nothing until the client has loaded
                if (--loading == 0) grim.onLoaded();
                grim.onTickEnd();
                tick++;
                return;
            }

            if (random.nextInt(12) == 0) clientSlot = random.nextInt(SLOTS);   // a scroll between frames
            sendSlot();                                                        // MultiPlayerGameMode#tick
            // handleKeybinds: hotbar keys first, then the attack key. A key can put the slot right back
            if (random.nextInt(6) == 0) clientSlot = random.nextInt(SLOTS);
            float minimum = MINIMUM[client[clientSlot]];
            if (random.nextInt(minimum > 0.0F ? 2 : 3) == 0) {
                boolean charged = !(minimum > 0.0F && (float) ticker / (float) (1.0 / clientSpeed * 20.0) < minimum);
                if (minimum > 0.0F) {
                    if (charged || skipCheck) {
                        sendSlot();
                        stab();
                    }
                    mining = false;
                } else {
                    switch (random.nextInt(4)) {
                        case 0 -> {      // hit an entity
                            sendSlot();
                            grim.onAttack();
                            ticker = 0;
                            mining = false;
                        }
                        case 1 -> {      // a miss resets, but nothing tells us
                            ticker = 0;
                            mining = false;
                        }
                        default -> mining = true;   // swinging at a block doesn't reset
                    }
                }
            } else if (mining && random.nextInt(8) == 0) {
                ticker = 0;      // let go of a half mined block
                mining = false;
            }

            // Player#tick: +1, then reset if the main hand is a different item than last tick
            ticker++;
            if (!ITEM[client[clientSlot]].equals(ITEM[lastHand])) ticker = 0;
            lastHand = client[clientSlot];

            grim.onTickEnd();
            tick++;
        }
    }

    @Test
    void neverCallsAVanillaStabEarly() {
        int stabs = 0, firstTick = 0;
        for (long seed = 0; seed < 4000; seed++) {
            Game game = new Game(seed, false);
            for (int i = 0; i < 600; i++) game.clientTick();
            assertEquals(0, game.early, "seed " + seed + ", packets " + game.lag + " ticks late");
            stabs += game.stabs;
            firstTick += game.firstTick;
        }
        assertTrue(stabs > 15_000 && firstTick > 4_000, stabs + " stabs, " + firstTick + " on the first tick they could");
    }

    @Test
    void stabsThatSkipTheChargeCheckAreCaught() {
        int stabs = 0, early = 0;
        for (long seed = 0; seed < 500; seed++) {
            Game game = new Game(seed, true);
            for (int i = 0; i < 600; i++) game.clientTick();
            stabs += game.stabs;
            early += game.early;
        }
        assertTrue(early > stabs / 4, early + " of " + stabs);
    }

    @Test
    void fullChargeIsEnoughAndOneTickShortIsNot() {
        MaximumAttackCharge charge = new MaximumAttackCharge();
        charge.onStab();
        for (int i = 0; i < 18; i++) charge.onTickEnd();
        assertTrue(MaximumAttackCharge.tooEarly(1.0F, charge.ticks(), 1.0F / 0.95F));    // an iron spear takes 19 ticks
        charge.onTickEnd();
        assertFalse(MaximumAttackCharge.tooEarly(1.0F, charge.ticks(), 1.0F / 0.95F));
        // a copper spear's swing time comes out at 17.000002 ticks in float, so 17 isn't enough
        int[] copper = {0, 0};
        for (int ticks = 0; ticks < 40; ticks++) {
            if (!MaximumAttackCharge.tooEarly(1.0F, ticks, 1.0F / 0.85F)) {
                copper[0] = ticks;
                break;
            }
        }
        assertEquals(18, copper[0], Arrays.toString(copper));
    }

    @Test
    void aLoadedPlayerStartsAtZero() {
        MaximumAttackCharge charge = new MaximumAttackCharge();
        assertFalse(MaximumAttackCharge.tooEarly(1.0F, charge.ticks(), 1.0));        // unknown before the first reset
        for (int i = 0; i < 30; i++) charge.onTickEnd();
        assertEquals(MaximumAttackCharge.UNKNOWN, charge.ticks());                  // and it stays unknown, no overflow
        charge.onLoaded();
        for (int i = 0; i < 4; i++) charge.onTickEnd();
        assertTrue(MaximumAttackCharge.tooEarly(1.0F, charge.ticks(), BASE));        // 4 of the 5 ticks an empty hand needs
    }
}
