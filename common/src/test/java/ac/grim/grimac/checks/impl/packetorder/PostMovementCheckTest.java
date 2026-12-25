package ac.grim.grimac.checks.impl.packetorder;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.impl.misc.Post;
import ac.grim.grimac.testing.CheckHarness;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PostMovementCheckTest {
    private enum Action {
        SLOT, ATTACK, INTERACT_ATTACK, STAB, USE;

        void send(CheckHarness harness) {
            switch (this) {
                case SLOT -> harness.swap();
                case ATTACK -> harness.attack();
                case INTERACT_ATTACK -> harness.attackWithInteract();
                case STAB -> harness.stab();
                case USE -> harness.use();
            }
        }
    }

    private CheckHarness harness;
    private Check slot, attack, use, post, tickEnd;

    private void start(ClientVersion client) throws ReflectiveOperationException {
        harness = new CheckHarness(client, ServerVersion.V_26_3);
        post = harness.add(Post.class);
        slot = harness.add(PostMovementSlot.class);
        attack = harness.add(PostMovementAttack.class);
        use = harness.add(PostMovementUse.class);
        tickEnd = harness.add(PacketOrderO.class);
    }

    @AfterEach
    void close() {
        harness.close();
    }

    private Check owner(Action action) {
        return switch (action) {
            case SLOT -> slot;
            case ATTACK, INTERACT_ATTACK, STAB -> attack;
            case USE -> use;
        };
    }

    private void tick() {
        harness.move();
        harness.endTick();
        harness.transaction();
    }

    private void lateTick(Action action) {
        harness.move();
        action.send(harness);
        harness.endTick();
        harness.transaction();
        tick();
    }

    @ParameterizedTest
    @EnumSource(Action.class)
    void modernClientFlagsOnceInTheOwningCheck(Action action) throws ReflectiveOperationException {
        start(ClientVersion.V_26_3);
        tick();
        lateTick(action);
        assertEquals(1, harness.flags(owner(action)));
        assertEquals(1, harness.totalFlags());
    }

    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"SLOT", "ATTACK", "USE"})
    void olderClientsFlagOnceAfterConfirmation(Action action) throws ReflectiveOperationException {
        for (ClientVersion client : new ClientVersion[]{ClientVersion.V_1_8, ClientVersion.V_1_16_4, ClientVersion.V_1_21}) {
            start(client);
            tick();
            lateTick(action);
            assertEquals(1, harness.flags(owner(action)), client.name());
            assertEquals(1, harness.totalFlags(), client.name());
            harness.close();
        }
    }

    @ParameterizedTest
    @EnumSource(value = ClientVersion.class, names = {"V_1_8", "V_1_16_4", "V_1_21", "V_26_3"})
    void vanillaOrderIsLegit(ClientVersion client) throws ReflectiveOperationException {
        start(client);
        for (int i = 0; i < 20; i++) {
            harness.swap();
            harness.attack();
            harness.use();
            tick();
        }
        assertEquals(0, harness.totalFlags());
    }

    @ParameterizedTest
    @EnumSource(value = ClientVersion.class, names = {"V_1_8", "V_1_21", "V_26_3"})
    void ticksArrivingInOneBurstAreLegit(ClientVersion client) throws ReflectiveOperationException {
        start(client);
        tick();
        for (int i = 0; i < 5; i++) {
            harness.swap();
            harness.attack();
            harness.move();
            harness.endTick();
        }
        harness.transaction();
        harness.transaction();
        tick();
        assertEquals(0, harness.totalFlags());
    }

    @ParameterizedTest
    @EnumSource(value = ClientVersion.class, names = {"V_1_8", "V_1_21", "V_26_3"})
    void teleportInsideATickIsNotAMovement(ClientVersion client) throws ReflectiveOperationException {
        start(client);
        tick();
        harness.teleportMove();
        harness.swap();
        harness.attack();
        harness.use();
        tick();
        assertEquals(0, harness.totalFlags());
    }

    @Test
    void itemUseMovementOfOneSeventeenIsLegit() throws ReflectiveOperationException {
        start(ClientVersion.V_1_20_5);
        tick();
        harness.duplicateMove();
        harness.use();
        tick();
        assertEquals(0, harness.totalFlags());
    }

    @Test
    void oneSeventeenItemUseStaysWithUpstream() throws ReflectiveOperationException {
        start(ClientVersion.V_1_20_5);
        tick();
        lateTick(Action.USE);
        assertEquals(0, harness.flags(use));
        assertEquals(1, harness.flags(post));
    }

    @Test
    void uncertainTicksAreDiscarded() throws ReflectiveOperationException {
        start(ClientVersion.V_1_21);
        tick();
        harness.reliable(false);
        lateTick(Action.ATTACK);
        harness.reliable(true);
        tick();
        assertEquals(0, harness.totalFlags());
    }

    @Test
    void disabledChecksLeaveUpstreamCoverage() throws ReflectiveOperationException {
        start(ClientVersion.V_26_3);
        slot.setEnabled(false);
        tick();
        lateTick(Action.SLOT);
        assertEquals(0, harness.flags(slot));
        assertEquals(1, harness.flags(tickEnd));
        assertEquals(1, harness.flags(post));
    }

    @Test
    void otherPacketsStayWithUpstream() throws ReflectiveOperationException {
        start(ClientVersion.V_26_3);
        tick();
        harness.move();
        harness.interact();
        harness.endTick();
        harness.transaction();
        tick();
        assertEquals(1, harness.flags(tickEnd));
        assertEquals(1, harness.flags(post));
        assertEquals(2, harness.totalFlags());
    }
}
