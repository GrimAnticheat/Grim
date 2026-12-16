package ac.grim.grimac.utils.data;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A 26.3 client's own rules for using an item (Minecraft#handleKeybinds and #startUseItem, MultiPlayerGameMode#useItem
 * and #releaseUsingItem, LivingEntity#updatingUsingItem and #releaseUsingItem, LocalPlayer#onSyncedDataUpdated,
 * TridentItem#use and #releaseUsing), played at random against LastUseItem with a server that answers late. Slots get
 * scrolled between ticks, stacks get swapped in the hotbar, and the server's word that the player is using an item
 * can come long after the item was put away. Every riptide this client launches passed its own checks, so LastUseItem
 * must never rule one out.
 */
class LastUseItemTest {
    private static final String TRIDENT = "trident", SPYGLASS = "spyglass", SWORD = "iron_sword", AIR = "air";
    private static final String[] ITEMS = {TRIDENT, SPYGLASS, SWORD, AIR, TRIDENT, SPYGLASS};
    // the hands, as LastUseItem takes them: in the main hand or not
    private static final boolean MAIN = true, OFF = false;
    private static final boolean[] HANDS = {MAIN, OFF};
    private static final int SLOTS = 4;
    private static final int HOLD = 10;

    private static final class Game {
        final Random random;
        final LastUseItem<String> grim = new LastUseItem<>();
        final int lag;
        // the hotbar as the client has it, which is how our copy has it, and as the server has it
        final String[] hotbar = new String[SLOTS], serverHotbar = new String[SLOTS];
        final String offhand;
        int slot, sentSlot, serverSlot;
        boolean keyDown, clicked, inWater;
        int rightClickDelay;
        // LocalPlayer's startedUsingItem and usingItemHand, LivingEntity's useItem and the ticks of it gone by
        boolean using;
        boolean useHand = MAIN;
        String useItem = AIR;
        int useTicks;
        boolean serverUsing;
        boolean serverUseHand = MAIN;
        // packets on their way: {tick it lands, kind, a, b}. To the server: 0 use item (hand), 1 release, 2 slot,
        // 3 two hotbar stacks swapped. To the client: 0 you are using an item (hand), 1 you aren't
        final ArrayDeque<int[]> toServer = new ArrayDeque<>(), toClient = new ArrayDeque<>();
        int tick, lastLanding, launches, ruledOut, unproven, otherItem, tooShort;

        Game(long seed) {
            random = new Random(seed);
            lag = random.nextInt(8);
            for (int s = 0; s < SLOTS; s++) hotbar[s] = serverHotbar[s] = ITEMS[random.nextInt(ITEMS.length)];
            offhand = ITEMS[random.nextInt(ITEMS.length)];
        }

        String held(boolean hand) {
            return hand == MAIN ? hotbar[slot] : offhand;
        }

        /** What our copy of the inventory has in the hand: the slot is the last one the client sent. */
        String copyHeld(boolean hand) {
            return hand == MAIN ? hotbar[sentSlot] : offhand;
        }

        void toServer(int kind, int a, int b) {
            toServer.add(new int[]{tick + lag, kind, a, b});
        }

        /** The server's answers come in order, now and then held up for longer than a trident takes to charge. */
        void toClient(int kind, int a) {
            lastLanding = Math.max(lastLanding, tick + lag + (random.nextInt(6) == 0 ? random.nextInt(25) : 0));
            toClient.add(new int[]{lastLanding, kind, a});
        }

        /** MultiPlayerGameMode#ensureHasSentCarriedItem */
        void sendSlot() {
            if (slot == sentSlot) return;
            sentSlot = slot;
            toServer(2, slot, 0);
        }

        void startUsing(boolean hand) {
            if (using || held(hand) == AIR) return;
            using = true;
            useHand = hand;
            useItem = held(hand);
            useTicks = 0;
        }

        /** Minecraft#startUseItem: the main hand, then the other one if that didn't start a use. */
        void startUseItem() {
            rightClickDelay = 4;
            for (boolean hand : HANDS) {
                String item = held(hand);
                if (item == AIR) continue;
                sendSlot();
                toServer(0, hand ? 0 : 1, 0);
                grim.onUseItem(hand, copyHeld(hand));
                // TridentItem#use fails out of the water, a spyglass always starts, a sword passes
                if (item == SPYGLASS || item == TRIDENT && inWater) {
                    startUsing(hand);
                    return;
                }
            }
        }

        /** MultiPlayerGameMode#releaseUsingItem, then LivingEntity#releaseUsingItem and TridentItem#releaseUsing. */
        void release() {
            sendSlot();
            toServer(1, 0, 0);
            boolean started = grim.clientStarted(useHand, TRIDENT, HOLD);
            boolean ours = started || grim.serverMayHaveStarted(useHand, TRIDENT, HOLD);
            if (held(useHand) != useItem) otherItem++;
            else if (useItem == TRIDENT && useTicks < HOLD) tooShort++;
            else if (useItem == TRIDENT && inWater) {
                launches++;
                if (!ours) ruledOut++;
                else if (!started) unproven++;
            }
            using = false;
        }

        void betweenTicks() {
            // a scroll before the server's packets are handled or after
            boolean scrollFirst = random.nextBoolean();
            if (scrollFirst && random.nextInt(10) == 0) slot = random.nextInt(SLOTS);
            while (!toClient.isEmpty() && toClient.peek()[0] <= tick) {
                int[] packet = toClient.poll();
                if (packet[1] == 0) {
                    boolean hand = packet[2] == 0;
                    grim.onServerStartedUse(hand, copyHeld(hand));
                    startUsing(hand);        // LocalPlayer#onSyncedDataUpdated, only if it isn't using one
                } else {
                    using = false;
                }
            }
            if (!scrollFirst && random.nextInt(10) == 0) slot = random.nextInt(SLOTS);
            if (random.nextInt(25) == 0) inWater = !inWater;
            if (random.nextInt(keyDown ? 14 : 5) == 0) {
                keyDown = !keyDown;
                clicked |= keyDown;
            }
            // two hotbar stacks swapped with a click, which the client and our copy have at once
            if (random.nextInt(40) == 0) {
                int a = random.nextInt(SLOTS), b = random.nextInt(SLOTS);
                String moved = hotbar[a];
                hotbar[a] = hotbar[b];
                hotbar[b] = moved;
                toServer(3, a, b);
            }
        }

        void clientTick() {
            betweenTicks();
            if (rightClickDelay > 0) rightClickDelay--;
            sendSlot();                                                 // MultiPlayerGameMode#tick
            // Minecraft#handleKeybinds: the number keys, then the use key
            if (random.nextInt(10) == 0) slot = random.nextInt(SLOTS);
            if (using) {
                if (!keyDown) release();
            } else if (clicked) {
                startUseItem();
            }
            clicked = false;
            if (keyDown && rightClickDelay == 0 && !using) startUseItem();
            // LivingEntity#updatingUsingItem
            if (using) {
                if (held(useHand) == useItem) useTicks++;
                else using = false;
            }
            grim.onTick(copyHeld(MAIN));
            serverTick();
            tick++;
        }

        void serverTick() {
            while (!toServer.isEmpty() && toServer.peek()[0] <= tick) {
                int[] packet = toServer.poll();
                switch (packet[1]) {
                    case 0 -> {
                        boolean hand = packet[2] == 0;
                        String item = hand == MAIN ? serverHotbar[serverSlot] : offhand;
                        // the server's water is the client's give or take a tick, so not always the same answer
                        boolean wet = inWater != (random.nextInt(8) == 0);
                        if (!serverUsing && (item == SPYGLASS || item == TRIDENT && wet)) {
                            serverUsing = true;
                            serverUseHand = hand;
                            toClient(0, hand ? 0 : 1);
                        }
                    }
                    case 1 -> stopServerUse();
                    case 2 -> {
                        if (serverSlot != packet[2] && serverUseHand == MAIN) stopServerUse();
                        serverSlot = packet[2];
                    }
                    default -> {
                        String before = serverHotbar[serverSlot];
                        String moved = serverHotbar[packet[2]];
                        serverHotbar[packet[2]] = serverHotbar[packet[3]];
                        serverHotbar[packet[3]] = moved;
                        if (serverHotbar[serverSlot] != before && serverUseHand == MAIN) stopServerUse();
                    }
                }
            }
        }

        void stopServerUse() {
            if (!serverUsing) return;
            serverUsing = false;
            toClient(1, 0);
        }
    }

    private static boolean can(LastUseItem<String> use, boolean hand, String item, int ticks) {
        return use.clientStarted(hand, item, ticks) || use.serverMayHaveStarted(hand, item, ticks);
    }

    @Test
    void aUseOnlyTheServerCanHaveStartedIsKeptApart() {
        LastUseItem<String> use = new LastUseItem<>();
        // the client's own use of the trident, whatever the server says after
        use.onUseItem(MAIN, TRIDENT);
        use.onServerStartedUse(MAIN, TRIDENT);
        for (int i = 0; i < HOLD; i++) use.onTick(TRIDENT);
        assertTrue(use.clientStarted(MAIN, TRIDENT, HOLD));
        // a spyglass, then the server's word with the trident in hand
        use.onUseItem(MAIN, SPYGLASS);
        use.onServerStartedUse(MAIN, TRIDENT);
        for (int i = 0; i < HOLD - 1; i++) use.onTick(TRIDENT);
        assertFalse(use.serverMayHaveStarted(MAIN, TRIDENT, HOLD));
        use.onTick(TRIDENT);
        assertFalse(use.clientStarted(MAIN, TRIDENT, HOLD));
        assertTrue(use.serverMayHaveStarted(MAIN, TRIDENT, HOLD));
    }

    @Test
    void neverRulesOutAVanillaRiptide() {
        int launches = 0, unproven = 0, otherItem = 0, tooShort = 0;
        for (long seed = 0; seed < 4000; seed++) {
            Game game = new Game(seed);
            for (int i = 0; i < 1500; i++) game.clientTick();
            assertEquals(0, game.ruledOut, "seed " + seed + ", packets " + game.lag + " ticks each way");
            launches += game.launches;
            unproven += game.unproven;
            otherItem += game.otherItem;
            tooShort += game.tooShort;
        }
        assertTrue(launches > 5_000 && otherItem > 5_000 && tooShort > 20_000,
                launches + " riptides, " + otherItem + " releases of another item, " + tooShort + " tridents let go of early");
        // the ones only the server's word can have started need its stop to be ticks late: few even with this model's lag
        assertTrue(unproven > 0 && unproven * 20 < launches, unproven + " of " + launches + " riptides only the server can have started");
    }

    @Test
    void aTridentHeldForTenTicksAndNoFewer() {
        LastUseItem<String> use = new LastUseItem<>();
        use.onUseItem(MAIN, TRIDENT);
        for (int i = 0; i < HOLD - 1; i++) use.onTick(TRIDENT);
        assertFalse(can(use, MAIN, TRIDENT, HOLD));
        use.onTick(TRIDENT);
        assertTrue(can(use, MAIN, TRIDENT, HOLD));
    }

    @Test
    void aUseStartedWithAnotherItemIsntTheTridents() {
        LastUseItem<String> use = new LastUseItem<>();
        // a spyglass held up for a second, then the trident's slot and the release in one tick: the client sends the
        // release, and lets go of nothing (LivingEntity#releaseUsingItem)
        use.onUseItem(MAIN, SPYGLASS);
        for (int i = 0; i < 20; i++) use.onTick(SPYGLASS);
        assertFalse(can(use, MAIN, TRIDENT, HOLD));
        // for a client with no tick end the item is all there is to go by
        assertFalse(can(use, MAIN, TRIDENT, 0));
        assertTrue(can(use, MAIN, SPYGLASS, HOLD));
        // the other hand's use item says nothing about this one
        use.onUseItem(OFF, TRIDENT);
        assertFalse(can(use, MAIN, TRIDENT, 0));
    }

    @Test
    void theServersWordStartsAUseOfWhatIsHeld() {
        LastUseItem<String> use = new LastUseItem<>();
        use.onUseItem(MAIN, SPYGLASS);
        for (int i = 0; i < 20; i++) use.onTick(SPYGLASS);
        // the client is on the trident's slot by the time the server's answer to the spyglass reaches it
        use.onServerStartedUse(MAIN, TRIDENT);
        assertTrue(can(use, MAIN, TRIDENT, HOLD));
        // or scrolled to it just before, and tells us of the slot in the tick after
        use.onUseItem(MAIN, SPYGLASS);
        use.onServerStartedUse(MAIN, SPYGLASS);
        assertFalse(can(use, MAIN, TRIDENT, 0));
        use.onTick(TRIDENT);
        assertTrue(can(use, MAIN, TRIDENT, 0));
        use.onTick(SWORD);
        assertFalse(can(use, MAIN, SWORD, 0));
    }

    @Test
    void aClientWithNoTicksIsHeardWhenItLetsGo() {
        LastUseItem<String> use = new LastUseItem<>();
        // the server's word reaches a client that has scrolled to the trident, and it then stands still: its new slot
        // comes with no movement packet after it, so no tick of ours
        use.onUseItem(MAIN, SPYGLASS);
        use.onServerStartedUse(MAIN, SPYGLASS);
        use.onRelease(TRIDENT);
        assertTrue(can(use, MAIN, TRIDENT, 0));
        // without the server's word since, the slot it lets go on is only that
        use.onUseItem(MAIN, SPYGLASS);
        use.onTick(SPYGLASS);
        use.onRelease(TRIDENT);
        assertFalse(can(use, MAIN, TRIDENT, 0));
    }

    @Test
    void unknownBeforeTheFirstUseItem() {
        LastUseItem<String> use = new LastUseItem<>();
        use.onServerStartedUse(MAIN, SPYGLASS);
        use.onTick(SPYGLASS);
        assertTrue(can(use, MAIN, TRIDENT, HOLD));
        assertTrue(can(use, OFF, TRIDENT, HOLD));
    }
}
