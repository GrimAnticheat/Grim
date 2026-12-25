package ac.grim.grimac.checks.impl.packetorder;

import ac.grim.grimac.testing.CheckHarness;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class PostActionSlotTest {
    private CheckHarness harness;
    private PacketOrderE upstream;
    private PostActionSlot check;

    private void start(ClientVersion client, ServerVersion server) throws ReflectiveOperationException {
        harness = new CheckHarness(client, server);
        check = harness.add(PostActionSlot.class);
        upstream = harness.add(PacketOrderE.class);
    }

    @AfterEach
    void close() {
        harness.close();
    }

    private void finishTick() {
        harness.move();
        harness.endTick();
        harness.transaction();
    }

    @ParameterizedTest
    @EnumSource(value = ClientVersion.class, names = {"V_1_8", "V_1_21", "V_26_3"})
    void attackThenSwapFlagsOnceAndOnlyHere(ClientVersion client) throws ReflectiveOperationException {
        start(client, ServerVersion.V_26_3);
        harness.attack();
        harness.swap();
        finishTick();
        assertEquals(1, harness.flags(check));
        assertEquals(0, harness.flags(upstream));
    }

    @ParameterizedTest
    @EnumSource(value = ClientVersion.class, names = {"V_1_8", "V_1_21", "V_26_3"})
    void swapThenAttackInOneTickIsLegit(ClientVersion client) throws ReflectiveOperationException {
        start(client, ServerVersion.V_26_3);
        for (int i = 0; i < 20; i++) {
            harness.swap();
            harness.attack();
            finishTick();
        }
        assertEquals(0, harness.totalFlags());
    }

    @Test
    void everyAttackPacketAndItemUseCounts() throws ReflectiveOperationException {
        start(ClientVersion.V_26_3, ServerVersion.V_26_3);
        harness.attackWithInteract();
        harness.swap();
        finishTick();
        harness.stab();
        harness.swap();
        finishTick();
        harness.use();
        harness.swap();
        finishTick();
        assertEquals(3, harness.flags(check));
        assertEquals(0, harness.flags(upstream));
    }

    @Test
    void itemUseKeepsTheUpstreamSetback() throws ReflectiveOperationException {
        start(ClientVersion.V_26_3, ServerVersion.V_26_3);
        harness.attack();
        harness.swap();
        finishTick();
        verify(check, never()).setbackIfAboveSetbackVL();
        harness.use();
        harness.swap();
        finishTick();
        verify(check).setbackIfAboveSetbackVL();
    }

    @Test
    void uncertainTicksAreDiscarded() throws ReflectiveOperationException {
        start(ClientVersion.V_1_21, ServerVersion.V_1_21_1);
        harness.reliable(false);
        harness.attack();
        harness.swap();
        finishTick();
        harness.reliable(true);
        finishTick();
        assertEquals(0, harness.totalFlags());
    }

    @Test
    void disabledCheckLeavesUpstreamCoverage() throws ReflectiveOperationException {
        start(ClientVersion.V_26_3, ServerVersion.V_26_3);
        check.setEnabled(false);
        harness.attack();
        harness.swap();
        finishTick();
        assertEquals(0, harness.flags(check));
        assertEquals(1, harness.flags(upstream));
    }

    @Test
    void exemptCheckLeavesUpstreamCoverage() throws ReflectiveOperationException {
        start(ClientVersion.V_26_3, ServerVersion.V_26_3);
        doReturn(true).when(check).isExemptPermission();
        harness.attack();
        harness.swap();
        finishTick();
        assertEquals(0, harness.flags(check));
        assertEquals(1, harness.flags(upstream));
    }
}
