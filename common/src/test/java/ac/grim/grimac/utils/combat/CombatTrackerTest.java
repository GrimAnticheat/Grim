package ac.grim.grimac.utils.combat;

import ac.grim.grimac.checks.impl.aim.processor.AimProcessor;
import ac.grim.grimac.manager.AttackCooldownHandler;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.testing.CheckHarness;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.latency.CompensatedInventory;
import ac.grim.grimac.utils.math.TrigHandler;
import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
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
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CombatTrackerTest {
    private CheckHarness harness;
    private GrimPlayer player;
    private PacketEntity target;
    private CompensatedInventory inventory;
    private CombatTracker tracker;

    @BeforeEach
    void setUp() throws Exception {
        create(ServerVersion.V_1_21_4);
    }

    private void create(ServerVersion version) throws Exception {
        harness = new CheckHarness(ClientVersion.V_1_21_4, version);
        player = harness.player;
        EntityType playerType = EntityTypes.PLAYER;
        ItemStack empty = ItemStack.EMPTY;
        target = mock(PacketEntity.class);
        inventory = mock(CompensatedInventory.class);
        CompensatedEntities entities = mock(CompensatedEntities.class);
        AttackCooldownHandler cooldown = mock(AttackCooldownHandler.class);
        CheckHarness.set(GrimPlayer.class, player, "compensatedEntities", entities);
        CheckHarness.set(CompensatedEntities.class, entities, "player", player);
        CheckHarness.set(GrimPlayer.class, player, "inventory", inventory);
        CheckHarness.set(GrimPlayer.class, player, "attackCooldown", cooldown);
        CheckHarness.set(GrimPlayer.class, player, "trigHandler", new TrigHandler(player));
        player.predictedVelocity = new VectorData(new Vector3dm(), VectorData.VectorType.Normal);
        AimProcessor aim = new AimProcessor(player);
        when(player.checkManager.get(AimProcessor.class)).thenReturn(aim);
        when(player.isExperimentalChecks()).thenReturn(true);
        when(player.getEyeHeight()).thenReturn(1.62);
        when(player.getPossibleEyeHeights()).thenReturn(new double[]{1.62});
        when(inventory.getHeldItem()).thenReturn(empty);
        when(entities.getEntity(7)).thenReturn(target);
        when(target.getType()).thenReturn(playerType);
        when(target.getAttribute(any())).thenReturn(Optional.empty());
        moveTarget(3, 0);
        tracker = CheckHarness.withConfig(() -> new CombatTracker(player));
        harness.add(tracker);
    }

    @AfterEach
    void close() {
        harness.close();
    }

    private void moveTarget(double z, double uncertainty) {
        when(target.getPossibleCollisionBoxes()).thenAnswer(call ->
                new SimpleCollisionBox(-0.3 - uncertainty, 0, z - 0.3 - uncertainty, 0.3 + uncertainty, 1.8, z + 0.3 + uncertainty, false));
    }

    private void hold(ItemType type) {
        ItemStack stack = ItemStack.builder().type(type).amount(1).build();
        when(inventory.getHeldItem()).thenReturn(stack);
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
        moveTarget(3, 0.4);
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
        hold(ItemTypes.DIAMOND_AXE);
        harness.attack();
        CombatTick axe = tick();
        assertTrue(axe.axeHitOnShield);
        assertTrue(axe.targetBlocking);
        assertFalse(axe.maceSmash);

        hold(ItemTypes.MACE);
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
        moveTarget(20, 0);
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
