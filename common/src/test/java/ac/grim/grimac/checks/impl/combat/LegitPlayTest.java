package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.impl.packetorder.PostActionSlot;
import ac.grim.grimac.checks.impl.packetorder.PostMovementAttack;
import ac.grim.grimac.checks.impl.packetorder.PostMovementSlot;
import ac.grim.grimac.checks.impl.packetorder.PostMovementUse;
import ac.grim.grimac.testing.CheckHarness;
import ac.grim.grimac.testing.CombatWorld;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class LegitPlayTest {
    private static final List<Class<? extends Check>> CHECKS = List.of(PostActionSlot.class, PostMovementSlot.class,
            PostMovementAttack.class, PostMovementUse.class, IllegalFastSwapBack.class, TriggerBot.class, AutoClicker.class,
            AimAssist.class, AngleRetentionFailure.class, AutoShieldBreaker.class, StunSlam.class, AutoJumpReset.class, CombatML.class);

    private final Random random = new Random(5);
    private CombatWorld world;
    private CheckHarness harness;
    private int ticks;

    private void join(ClientVersion client, ServerVersion server) throws ReflectiveOperationException {
        world = new CombatWorld(client, server);
        harness = world.harness;
        when(world.cooldown.getMinimumProgress(0)).thenReturn(1F);
        for (Class<? extends Check> check : CHECKS) harness.addStubOnly(check);
    }

    @AfterEach
    void close() {
        assertTrue(world.tracker.getCompletedTicks() > 0);
        assertEquals(0, harness.totalFlags());
        harness.close();
    }

    private void swing() {
        harness.receive(PacketType.Play.Client.ANIMATION, null);
    }

    private void hit() {
        harness.attack();
        swing();
    }

    private void tick() {
        harness.move();
        harness.endTick();
        if (++ticks % 50 == 0) harness.forgetCalls();
    }

    private void ticks(int count) {
        for (int i = 0; i < count; i++) tick();
    }

    @ParameterizedTest
    @CsvSource({"V_1_8, V_1_8_8", "V_1_20_3, V_1_20_4", "V_1_21_4, V_1_21_4", "V_1_21_4, V_1_20_4"})
    void swapThenAttackInOneTick(ClientVersion client, ServerVersion server) throws Exception {
        join(client, server);
        for (int i = 0; i < 100; i++) {
            harness.swap();
            hit();
            ticks(5 + random.nextInt(8));
        }
    }

    @ParameterizedTest
    @CsvSource({"V_1_8, V_1_8_8", "V_1_20_3, V_1_20_4", "V_1_21_4, V_1_21_4"})
    void burstsAfterLag(ClientVersion client, ServerVersion server) throws Exception {
        join(client, server);
        for (int i = 0; i < 40; i++) {
            harness.reliable(false);
            for (int late = 0; late < 10; late++) {
                if (random.nextInt(3) == 0) harness.swap();
                if (random.nextInt(2) == 0) hit();
                tick();
                harness.transaction();
            }
            harness.reliable(true);
            ticks(10 + random.nextInt(10));
        }
    }

    @Test
    void standingStillWithoutEndOfTickPackets() throws Exception {
        join(ClientVersion.V_1_20_3, ServerVersion.V_1_20_4);
        harness.reliable(false);
        for (int i = 0; i < 100; i++) {
            harness.swap();
            hit();
            harness.transaction();
            harness.swap();
            harness.use();
            harness.transaction();
            if (i % 5 == 0) tick();
        }
    }

    @ParameterizedTest
    @CsvSource({"V_1_8, V_1_8_8", "V_1_20_3, V_1_20_4", "V_1_21_4, V_1_21_4"})
    void teleportsMidTick(ClientVersion client, ServerVersion server) throws Exception {
        join(client, server);
        for (int i = 0; i < 100; i++) {
            harness.teleportMove();
            harness.swap();
            hit();
            tick();
            hit();
            harness.teleportMove();
            ticks(1 + random.nextInt(10));
        }
    }

    @ParameterizedTest
    @CsvSource({"V_1_8, V_1_8_8", "V_1_20_3, V_1_20_4", "V_1_21_4, V_1_21_4"})
    void rightClicksWhileSwapping(ClientVersion client, ServerVersion server) throws Exception {
        join(client, server);
        for (int i = 0; i < 200; i++) {
            harness.swap();
            harness.use();
            tick();
            if (random.nextInt(3) == 0) hit();
            tick();
        }
    }

    @Test
    void fastManualStunSlams() throws Exception {
        join(ClientVersion.V_1_21_4, ServerVersion.V_1_21_4);
        world.player.fallDistance = 4;
        for (int i = 0; i < 100; i++) {
            when(world.target.isBlockingWithShield()).thenReturn(false);
            ticks(20);
            when(world.target.isBlockingWithShield()).thenReturn(true);
            ticks(1 + random.nextInt(5));
            harness.swap();
            world.hold(ItemTypes.DIAMOND_AXE);
            ticks(random.nextInt(2));
            hit();
            ticks(1 + random.nextInt(3));
            harness.swap();
            world.hold(ItemTypes.MACE);
            ticks(random.nextInt(2));
            hit();
            tick();
        }
    }

    @Test
    void highClickSpeedOnOldVersions() throws Exception {
        join(ClientVersion.V_1_8, ServerVersion.V_1_8_8);
        double next = 0;
        for (int now = 0; now < 2000; now++) {
            while (next < (now + 1) * 50) {
                hit();
                next += Math.max(20, 62 + random.nextGaussian() * 14);
            }
            tick();
        }
    }
}
