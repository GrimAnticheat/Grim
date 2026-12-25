package ac.grim.grimac.utils.combat;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.testing.CheckHarness;
import ac.grim.grimac.testing.CombatWorld;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CombatTrackerTest {
    private CombatWorld world;
    private CheckHarness harness;
    private GrimPlayer player;
    private PacketEntity target;
    private CombatTracker tracker;

    @BeforeEach
    void setUp() throws Exception {
        create(ServerVersion.V_1_21_4);
    }

    private void create(ServerVersion version) throws Exception {
        world = new CombatWorld(ClientVersion.V_1_21_4, version);
        harness = world.harness;
        player = world.player;
        target = world.target;
        tracker = world.tracker;
    }

    @AfterEach
    void close() {
        harness.close();
    }

    private CombatTick tick() {
        harness.move();
        harness.endTick();
        return tracker.getHistory().get(0);
    }

    @Test
    void crosshairStateFollowsTheTarget() {
        harness.attack();
        assertEquals(RayState.INSIDE, tick().ray);
        player.yaw = 60;
        assertEquals(RayState.OUTSIDE, tick().ray);
        player.yaw = 7;
        assertEquals(RayState.UNCERTAIN, tick().ray);
        player.yaw = 0;
        world.moveTarget(3, 0.4);
        assertEquals(RayState.UNCERTAIN, tick().ray);
    }

    @Test
    void recordsAttacksAndSwaps() {
        harness.swap();
        harness.attack();
        CombatTick tick = tick();
        assertEquals(1, tick.targetAttacks);
        assertTrue(tick.swappedBeforeAttack);
        assertTrue(tick.reliable);
        assertEquals(1, tracker.getSwapAttacks());
        assertEquals(0, tick().targetAttacks);
    }

    @Test
    void recordsShieldBreaksAndSmashes() {
        when(target.isBlockingWithShield()).thenReturn(true);
        world.hold(ItemTypes.DIAMOND_AXE);
        harness.attack();
        CombatTick axe = tick();
        assertTrue(axe.axeHitOnShield);
        assertTrue(axe.targetBlocking);
        assertFalse(axe.maceSmash);

        world.hold(ItemTypes.MACE);
        player.fallDistance = 3;
        harness.attack();
        CombatTick mace = tick();
        assertTrue(mace.maceSmash);
        assertFalse(mace.axeHitOnShield);
    }

    @Test
    void ignoresAttacksOnOtherEntities() {
        when(target.getType()).thenReturn(EntityTypes.ZOMBIE);
        harness.attack();
        assertFalse(tick().hasTarget);
        assertEquals(0, tracker.getNormalAttacks());
    }

    @Test
    void teleportsAndLostTargetsReset() {
        harness.attack();
        tick();
        harness.teleportMove();
        assertEquals(0, tracker.getHistory().size());
        harness.endTick();

        harness.attack();
        assertTrue(tick().hasTarget);
        world.moveTarget(20, 0);
        harness.move();
        harness.endTick();
        assertEquals(0, tracker.getHistory().size());
        assertFalse(tick().hasTarget);
    }

    @Test
    void staysIdleWithoutExperimentalChecks() {
        when(player.isExperimentalChecks()).thenReturn(false);
        for (int i = 0; i < 10; i++) {
            harness.attack();
            harness.move();
            harness.endTick();
        }
        assertEquals(0, tracker.getCompletedTicks());
    }

    @Test
    void diggingIsClickNoiseUntilItStops() {
        harness.receive(PacketType.Play.Client.PLAYER_DIGGING, digging(DiggingAction.START_DIGGING));
        assertTrue(tick().clickNoise);
        assertTrue(tick().clickNoise);
        harness.receive(PacketType.Play.Client.PLAYER_DIGGING, digging(DiggingAction.CANCELLED_DIGGING));
        assertTrue(tick().clickNoise);
        assertFalse(tick().clickNoise);
    }

    private static WrapperPlayClientPlayerDigging digging(DiggingAction action) {
        return new WrapperPlayClientPlayerDigging(action,
                new Vector3i(0, 0, 0), BlockFace.DOWN, 0);
    }

    @ParameterizedTest
    @CsvSource({"V_1_9, 5", "V_1_12_2, 6", "V_1_13_2, 6", "V_1_16_5, 7", "V_1_17, 8", "V_1_21_4, 8"})
    void shieldStateComesFromMetadataAndEquipment(ServerVersion version, int index) throws Exception {
        harness.close();
        create(version);
        PacketEntity entity = mock(PacketEntity.class, CALLS_REAL_METHODS);
        doReturn(EntityTypes.PLAYER).when(entity).getType();
        entity.trackEntityEquipment = true;
        when(player.compensatedEntities.getEntity(7)).thenReturn(entity);
        doCallRealMethod().when(player.compensatedEntities).updateEntityMetadata(anyInt(), any());
        doCallRealMethod().when(player.compensatedEntities).updateEntityEquipment(anyInt(), any());

        ItemStack shield = ItemStack.builder().type(ItemTypes.SHIELD).amount(1).build();
        player.compensatedEntities.updateEntityEquipment(7, List.of(new Equipment(EquipmentSlot.OFF_HAND, shield)));
        assertFalse(entity.isBlockingWithShield());
        player.compensatedEntities.updateEntityMetadata(7, List.of(new EntityData<>(index, EntityDataTypes.BYTE, (byte) 1)));
        assertFalse(entity.isBlockingWithShield());
        player.compensatedEntities.updateEntityMetadata(7, List.of(new EntityData<>(index, EntityDataTypes.BYTE, (byte) 3)));
        assertTrue(entity.isBlockingWithShield());
        player.compensatedEntities.updateEntityMetadata(7, List.of(new EntityData<>(index, EntityDataTypes.BYTE, (byte) 0)));
        assertFalse(entity.isBlockingWithShield());
    }
}
