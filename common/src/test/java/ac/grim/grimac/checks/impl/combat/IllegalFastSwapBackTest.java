package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.testing.CheckHarness;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity.InteractAction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class IllegalFastSwapBackTest {
    private static final long MS = 1_000_000L;

    private CheckHarness harness;
    private IllegalFastSwapBack check;
    private long now;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        harness = new CheckHarness(ClientVersion.V_1_21, ServerVersion.V_1_21_1);
        check = harness.add(IllegalFastSwapBack.class);
        harness.reliable(false);
        now = 0;
    }

    @AfterEach
    void close() {
        harness.close();
    }

    private void attack() {
        check.onPacket(harness.event(PacketType.Play.Client.INTERACT_ENTITY, new WrapperPlayClientInteractEntity(7,
                InteractAction.ATTACK, InteractionHand.MAIN_HAND, Optional.empty(), Optional.of(false))), now);
    }

    private void swap() {
        check.onPacket(harness.event(PacketType.Play.Client.HELD_ITEM_CHANGE, null), now);
    }

    private void transaction() {
        harness.player.packetStateData.lastTransactionPacketWasValid = true;
        PacketReceiveEvent event = harness.event(PacketType.Play.Client.PONG, null);
        check.onPacket(event, now);
        harness.player.packetStateData.lastTransactionPacketWasValid = false;
    }

    private void normalTicks(int count) {
        for (int i = 0; i < count; i++) {
            now += 50 * MS;
            transaction();
        }
    }

    private void fastSwapBack() {
        normalTicks(8);
        now += 10 * MS;
        attack();
        now += MS;
        swap();
        now += 39 * MS;
        transaction();
        harness.predict();
    }

    @Test
    void repeatedInstantSwapBackFlags() {
        for (int i = 0; i < 5; i++) fastSwapBack();
        assertEquals(0, harness.flags(check));
        fastSwapBack();
        assertEquals(1, harness.flags(check));
    }

    @Test
    void swapThenAttackAtTheSameInstantIsLegit() {
        for (int i = 0; i < 50; i++) {
            normalTicks(8);
            swap();
            attack();
            normalTicks(1);
            harness.predict();
        }
        assertEquals(0, harness.flags(check));
    }

    @Test
    void swapBackOnTheNextTickIsLegit() {
        for (int i = 0; i < 50; i++) {
            normalTicks(8);
            attack();
            normalTicks(1);
            swap();
            normalTicks(1);
            harness.predict();
        }
        assertEquals(0, harness.flags(check));
    }

    @Test
    void ticksCaughtUpAfterAFreezeAreLegit() {
        for (int i = 0; i < 50; i++) {
            normalTicks(8);
            now += 150 * MS;
            transaction();
            attack();
            swap();
            now += 50 * MS;
            transaction();
            harness.predict();
        }
        assertEquals(0, harness.flags(check));
    }

    @Test
    void packetsReleasedTogetherAfterNetworkLagAreLegit() {
        for (int i = 0; i < 50; i++) {
            normalTicks(8);
            now += 200 * MS;
            attack();
            swap();
            transaction();
            normalTicks(1);
            harness.predict();
        }
        assertEquals(0, harness.flags(check));
    }

    @Test
    void occasionalFastSwapsAmongNormalOnesAreLegit() {
        for (int i = 0; i < 50; i++) {
            fastSwapBack();
            normalTicks(8);
            attack();
            normalTicks(1);
            swap();
            normalTicks(1);
            harness.predict();
        }
        assertEquals(0, harness.flags(check));
    }

    @Test
    void reliableTicksAreLeftToPostActionSlot() {
        harness.reliable(true);
        for (int i = 0; i < 20; i++) fastSwapBack();
        assertEquals(0, harness.flags(check));
    }

    @Test
    void onlyAppliesWhereTicksCanBeSkipped() throws ReflectiveOperationException {
        assertTrue(check.isApplicable());
        harness.close();
        harness = new CheckHarness(ClientVersion.V_26_3, ServerVersion.V_26_3);
        assertFalse(harness.add(IllegalFastSwapBack.class).isApplicable());
        harness.close();
        harness = new CheckHarness(ClientVersion.V_1_8, ServerVersion.V_1_8_8);
        assertFalse(harness.add(IllegalFastSwapBack.class).isApplicable());
    }
}
