package ac.grim.grimac.checks.impl.breaking;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.manager.config.BaseConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.PointThreeEstimator;
import ac.grim.grimac.utils.anticheat.update.BlockBreak;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.enums.FluidTag;
import ac.grim.grimac.utils.inventory.Inventory;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.latency.CompensatedInventory;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import ac.grim.grimac.utils.nmsutil.BlockBreakSpeed;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.potion.PotionTypes;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.util.Vector3i;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FastBreakTest {
    private static PacketEventsAPI<?> previousApi;
    private static final ClientVersion CLIENT = ClientVersion.V_26_3;
    private GrimPlayer player;
    private CompensatedEntities entities;
    private ItemStack tool;

    @BeforeAll
    static void enableBlockMappings() {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
        when(api.getServerManager()).thenReturn(server);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        when(server.getVersion()).thenReturn(ServerVersion.V_26_3);
        PacketEvents.setAPI(api);
    }

    @AfterAll
    static void restoreApi() {
        PacketEvents.setAPI(previousApi);
    }

    @BeforeEach
    void preparePlayer() throws ReflectiveOperationException {
        player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        doCallRealMethod().when(player).getClientMiningBlockType(any());
        setPlayerField("lastTransactionSent", new AtomicInteger());
        setPlayerField("pointThreeEstimator", new PointThreeEstimator(player));
        entities = new CompensatedEntities(player);
        tool = ItemStack.EMPTY;
        CompensatedInventory inventory = mock(CompensatedInventory.class);
        when(inventory.getHeldItem()).thenReturn(tool);
        PacketStateData packetState = new PacketStateData();
        packetState.packetPlayerOnGround = true;
        setPlayerField("inventory", inventory);
        setPlayerField("compensatedEntities", entities);
        setPlayerField("packetStateData", packetState);
    }

    private void setPlayerField(String name, Object value) throws ReflectiveOperationException {
        Field field = GrimPlayer.class.getField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    private FastBreak newCheck() throws ReflectiveOperationException {
        return newCheck(FastBreak::new);
    }

    private <T> T newCheck(Function<GrimPlayer, T> constructor) throws ReflectiveOperationException {
        VerboseCodecs.ensureRegistered();
        ConfigManager config = mock(ConfigManager.class);
        when(config.getDoubleElse(anyString(), anyDouble())).thenAnswer(call -> call.getArgument(1));
        Field field = BaseConfigManager.class.getDeclaredField("config");
        field.setAccessible(true);
        BaseConfigManager manager = GrimAPI.INSTANCE.getConfigManager();
        ConfigManager previous = manager.getConfig();
        try {
            field.set(manager, config);
            return constructor.apply(player);
        } finally {
            field.set(manager, previous);
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.0, Double.NaN})
    void stoppedOrUndefinedMiningProgressDoesNotCarryIntoTheNextBreak(double speed) throws ReflectiveOperationException {
        FastBreak check = spy(newCheck());
        check.setEnabled(true);
        doReturn(true).when(check).flag(any(Verbose.Writer.class));
        entities.self.setAttribute(Attributes.BLOCK_BREAK_SPEED, speed);
        WrappedBlockState torch = WrappedBlockState.getDefaultState(CLIENT, StateTypes.TORCH);
        assertEquals(0f, torch.getType().getHardness());
        check.onBlockBreak(event(torch, DiggingAction.START_DIGGING));
        assertEquals(0.0, check.maximumBlockDamage);
        BlockBreak finish = event(torch, DiggingAction.FINISHED_DIGGING);
        check.onBlockBreak(finish);
        assertTrue(finish.isCancelled());
        verify(check).flag(any(Verbose.Writer.class));

        entities.self.setAttribute(Attributes.BLOCK_BREAK_SPEED, 1.0);
        check.onBlockBreak(event(torch, DiggingAction.START_DIGGING));
        assertTrue(BlockBreakSpeed.getBlockDamage(player, torch) >= 1);
        assertEquals(0.0, check.maximumBlockDamage);
        BlockBreak nextFinish = event(torch, DiggingAction.FINISHED_DIGGING);
        check.onBlockBreak(nextFinish);
        assertFalse(nextFinish.isCancelled());
        assertTrue(Double.isFinite(check.blockBreakBalance));
    }

    private BlockBreak event(WrappedBlockState state, DiggingAction action) {
        return new BlockBreak(player, new Vector3i(4, 8, 2), BlockFace.UP, 1, action, 0, state);
    }

    private PacketReceiveEvent movementTick() {
        PacketReceiveEvent tick = mock(PacketReceiveEvent.class);
        when(tick.getPacketType()).thenReturn(PacketType.Play.Client.PLAYER_POSITION);
        return tick;
    }

    @Test
    void restoredBlockStartsANewDamageWindowWithoutAnotherStart() throws ReflectiveOperationException {
        FastBreak check = newCheck();
        CompensatedWorld world = mock(CompensatedWorld.class);
        setPlayerField("compensatedWorld", world);
        WrappedBlockState dirt = WrappedBlockState.getDefaultState(CLIENT, StateTypes.DIRT);
        BlockBreak start = event(dirt, DiggingAction.START_DIGGING);
        PacketReceiveEvent tick = movementTick();

        entities.self.setAttribute(Attributes.BLOCK_BREAK_SPEED, 2.0);
        check.onBlockBreak(start);
        assertEquals(BlockBreakSpeed.getBlockDamage(player, dirt), check.maximumBlockDamage);
        check.startBreak -= 5000;
        check.onBlockBreak(event(dirt, DiggingAction.FINISHED_DIGGING));

        // The compensated world predicts air until the server restores the protected block.
        when(world.getBlock(start.position)).thenReturn(WrappedBlockState.getDefaultState(CLIENT, StateTypes.AIR));
        check.onPacketReceive(tick);
        assertEquals(0.0, check.maximumBlockDamage);
        when(world.getBlock(start.position)).thenReturn(dirt);
        entities.self.setAttribute(Attributes.BLOCK_BREAK_SPEED, 1.0);
        check.onPacketReceive(tick);
        assertEquals(BlockBreakSpeed.getBlockDamage(player, dirt), check.maximumBlockDamage);
        check.startBreak -= 5000;
        check.lastFinishBreak = 0;
        BlockBreak retry = event(dirt, DiggingAction.FINISHED_DIGGING);
        check.onBlockBreak(retry);
        assertFalse(retry.isCancelled());
        assertTrue(check.lastFinishBreak > 0);
    }

    @Test
    void cancelAndFinishOnlyApplyToTheTrackedPosition() throws ReflectiveOperationException {
        FastBreak check = newCheck();
        CompensatedWorld world = mock(CompensatedWorld.class);
        setPlayerField("compensatedWorld", world);
        WrappedBlockState stone = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);
        BlockBreak start = event(stone, DiggingAction.START_DIGGING);
        check.onBlockBreak(start);
        double initialDamage = check.maximumBlockDamage;
        Vector3i previousPosition = start.position.add(1, 0, 0);
        check.onBlockBreak(new BlockBreak(player, previousPosition, BlockFace.UP, 1, DiggingAction.FINISHED_DIGGING, 0, stone));
        assertEquals(0, check.lastFinishBreak);
        assertEquals(initialDamage, check.maximumBlockDamage);

        when(world.getBlock(start.position)).thenReturn(WrappedBlockState.getDefaultState(CLIENT, StateTypes.DIRT));
        check.onPacketReceive(movementTick());
        assertEquals(initialDamage, check.maximumBlockDamage);
        check.onBlockBreak(event(stone, DiggingAction.CANCELLED_DIGGING));
        assertEquals(0, check.maximumBlockDamage);
        clearInvocations(world);
        check.onPacketReceive(movementTick());
        verifyNoInteractions(world);
    }

    @Test
    void authoritativeReplacementAtTheSamePositionCanBeRetried() throws ReflectiveOperationException {
        FastBreak check = newCheck();
        CompensatedWorld world = mock(CompensatedWorld.class);
        setPlayerField("compensatedWorld", world);
        WrappedBlockState dirt = WrappedBlockState.getDefaultState(CLIENT, StateTypes.DIRT);
        WrappedBlockState stone = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);
        BlockBreak start = event(dirt, DiggingAction.START_DIGGING);
        check.onBlockBreak(start);
        BlockBreak replaced = event(stone, DiggingAction.FINISHED_DIGGING);
        check.onBlockBreak(replaced);
        assertFalse(replaced.isCancelled());
        when(world.getBlock(start.position)).thenReturn(stone);
        check.onPacketReceive(movementTick());
        assertEquals(BlockBreakSpeed.getBlockDamage(player, stone), check.maximumBlockDamage);
    }

    private void populateHotbar() throws ReflectiveOperationException {
        Inventory hotbar = mock(Inventory.class);
        when(hotbar.getHotbar(anyInt())).thenReturn(tool);
        Field field = CompensatedInventory.class.getField("inventory");
        field.setAccessible(true);
        field.set(player.inventory, hotbar);
    }

    @Test
    void airIsNeverAnInstantlyMineableBlock() throws ReflectiveOperationException {
        populateHotbar();
        for (var air : List.of(StateTypes.AIR, StateTypes.CAVE_AIR, StateTypes.VOID_AIR)) {
            assertFalse(BlockBreakSpeed.couldInstantlyBreakBlock(player, air));
        }
        assertTrue(BlockBreakSpeed.couldInstantlyBreakBlock(player, StateTypes.TORCH));
    }

    @ParameterizedTest
    @EnumSource(value = PacketType.Play.Client.class, names = {"ANIMATION", "PUNCH"})
    void firstResumedSwingStartsTheTimingWindow(PacketType.Play.Client packetType) throws ReflectiveOperationException {
        FastBreak check = newCheck();
        CompensatedWorld world = mock(CompensatedWorld.class);
        setPlayerField("compensatedWorld", world);
        WrappedBlockState stone = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);
        BlockBreak start = event(stone, DiggingAction.START_DIGGING);
        when(world.getBlock(start.position)).thenReturn(stone);
        check.onBlockBreak(start);
        check.onBlockBreak(event(stone, DiggingAction.CANCELLED_DIGGING));
        check.startBreak -= 5000;
        long cancelledAt = check.startBreak;
        check.onPacketReceive(movementTick());
        assertEquals(cancelledAt, check.startBreak);

        PacketReceiveEvent swing = mock(PacketReceiveEvent.class);
        when(swing.getPacketType()).thenReturn(packetType);
        long before = System.currentTimeMillis();
        check.onPacketReceive(swing);
        long after = System.currentTimeMillis();
        assertTrue(check.startBreak >= before - 50 && check.startBreak <= after - 50);
        assertEquals(BlockBreakSpeed.getBlockDamage(player, stone), check.maximumBlockDamage);

        check.startBreak -= 2000;
        long alreadyResumed = check.startBreak;
        check.onPacketReceive(swing);
        assertEquals(alreadyResumed, check.startBreak);
    }

    @ParameterizedTest
    @CsvSource({"V_1_14_3,false", "V_1_14_4,true"})
    void instantBreakRetainsPriorTargetOnlyOnModernClients(ClientVersion version, boolean shouldRetain)
            throws ReflectiveOperationException {
        when(player.getClientVersion()).thenReturn(version);
        FastBreak check = newCheck();
        WrappedBlockState stone = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);
        WrappedBlockState torch = WrappedBlockState.getDefaultState(CLIENT, StateTypes.TORCH);
        BlockBreak start = event(stone, DiggingAction.START_DIGGING);
        check.onBlockBreak(start);
        double initialDamage = check.maximumBlockDamage;
        assertTrue(initialDamage > 0 && initialDamage < 1);

        BlockBreak instant = new BlockBreak(player, start.position.add(1, 0, 0), BlockFace.UP, 1,
                DiggingAction.START_DIGGING, 0, torch);
        check.onBlockBreak(instant);
        assertEquals(shouldRetain ? initialDamage : 0.0, check.maximumBlockDamage);
    }

    @ParameterizedTest
    @CsvSource({"V_1_14_3,false", "V_1_14_4,true"})
    void initialRememberedPositionFollowsClientVersion(ClientVersion version, boolean shouldRemember)
            throws ReflectiveOperationException {
        when(player.getClientVersion()).thenReturn(version);
        WrongBreak check = spy(newCheck(WrongBreak::new));
        doReturn(true).when(check).flag(any(Verbose.Writer.class));
        WrappedBlockState stone = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);
        BlockBreak finish = new BlockBreak(player, new Vector3i(-1, -1, -1), BlockFace.UP, 1,
                DiggingAction.FINISHED_DIGGING, 0, stone);
        check.onBlockBreak(finish);
        verify(check, times(shouldRemember ? 0 : 1)).flag(any(Verbose.Writer.class));
    }

    @Test
    void instantBreakPreservesOnlyTheRememberedMiningPosition() throws ReflectiveOperationException {
        populateHotbar();
        FastBreak timing = newCheck();
        WrongBreak position = spy(newCheck(WrongBreak::new));
        position.setEnabled(true);
        doReturn(true).when(position).flag(any(Verbose.Writer.class));
        WrappedBlockState stone = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);
        WrappedBlockState torch = WrappedBlockState.getDefaultState(CLIENT, StateTypes.TORCH);
        BlockBreak start = event(stone, DiggingAction.START_DIGGING);
        BlockBreak cancel = event(stone, DiggingAction.CANCELLED_DIGGING);
        BlockBreak instant = new BlockBreak(player, start.position.add(1, 0, 0), BlockFace.UP, 1, DiggingAction.START_DIGGING, 0, torch);
        for (BlockBreak update : List.of(start, cancel, instant)) {
            timing.onBlockBreak(update);
            position.onBlockBreak(update);
            assertFalse(update.isCancelled());
        }
        timing.startBreak -= (long) Math.ceil(1 / BlockBreakSpeed.getBlockDamage(player, stone)) * 50 + 50;
        BlockBreak resumed = event(stone, DiggingAction.FINISHED_DIGGING);
        timing.onBlockBreak(resumed);
        position.onBlockBreak(resumed);
        assertFalse(resumed.isCancelled());
        assertTrue(timing.lastFinishBreak > 0);
        verify(position, never()).flag(any(Verbose.Writer.class));

        // Once the resumed target has finished, the intermediate click cannot complete it again.
        BlockBreak stale = new BlockBreak(player, instant.position, BlockFace.UP, 1, DiggingAction.FINISHED_DIGGING, 0, torch);
        long finishedAt = timing.lastFinishBreak;
        timing.onBlockBreak(stale);
        position.onBlockBreak(stale);
        assertTrue(stale.isCancelled());
        assertEquals(finishedAt, timing.lastFinishBreak);
        verify(position).flag(any(Verbose.Writer.class));
    }

    @Test
    void tickSamplesUseClientMiningHardness() throws ReflectiveOperationException {
        ClientVersion version = ClientVersion.V_1_20_3;
        when(player.getClientVersion()).thenReturn(version);
        CompensatedWorld world = mock(CompensatedWorld.class);
        setPlayerField("compensatedWorld", world);
        WrappedBlockState source = WrappedBlockState.getDefaultState(CLIENT, StateTypes.DIRT);
        WrappedBlockState replacement = WrappedBlockState.getDefaultState(version, StateTypes.STONE);
        doReturn(replacement.getType()).when(player).getClientMiningBlockType(source);
        FastBreak check = newCheck();
        BlockBreak start = event(source, DiggingAction.START_DIGGING);
        check.onBlockBreak(start);
        assertEquals(BlockBreakSpeed.getBlockDamage(player, replacement), check.maximumBlockDamage);
        when(world.getBlock(start.position)).thenReturn(source);
        check.onPacketReceive(movementTick());
        assertEquals(BlockBreakSpeed.getBlockDamage(player, replacement), check.maximumBlockDamage);
    }

    @ParameterizedTest
    @CsvSource({
            // PacketEvents calls protocol 765 (1.20.3/4) V_1_20_3.
            "V_1_20_3,-1,-1,0.00081",
            "V_1_20_5,-1,0,0.3",
            "V_26_2,2,2,0.0027",
            "V_26_3,2,2,0.027",
            "V_26_3,2147483647,255,0"
    })
    void fatigueUsesClientAmplifierAndFormula(ClientVersion client, int received, int stored, float factor)
            throws ReflectiveOperationException {
        when(player.getClientVersion()).thenReturn(client);
        entities.self.addPotionEffect(PotionTypes.MINING_FATIGUE, received);
        assertEquals(OptionalInt.of(stored), entities.getPotionLevelForSelfPlayer(PotionTypes.MINING_FATIGUE));
        WrappedBlockState serverDirt = WrappedBlockState.getDefaultState(CLIENT, StateTypes.DIRT);
        FastBreak check = newCheck();
        check.onBlockBreak(event(serverDirt, DiggingAction.START_DIGGING));
        assertEquals(factor / StateTypes.DIRT.getHardness() / 30f, check.maximumBlockDamage);
        entities.self.removePotionEffect(PotionTypes.MINING_FATIGUE);
        assertTrue(entities.getPotionLevelForSelfPlayer(PotionTypes.MINING_FATIGUE).isEmpty());
        assertDirtDamage(1);
    }

    @ParameterizedTest
    @CsvSource({
            "V_1_12_2,-1,-1,-1", // haste only, regardless of conduit
            "V_1_13,-1,0,-1",   // absent conduit contributes zero to the maximum
            "V_1_20_3,-1,0,-1",
            "V_1_20_5,0,0,0",
            "V_26_3,0,0,0"
    })
    void hasteAndConduitUseClientAmplifiers(ClientVersion client, int stored, int hasteOnly, int bothNegative) {
        when(player.getClientVersion()).thenReturn(client);
        entities.self.addPotionEffect(PotionTypes.HASTE, -1);
        assertEquals(OptionalInt.of(stored), entities.getPotionLevelForSelfPlayer(PotionTypes.HASTE));
        assertDirtDamage(1f + (hasteOnly + 1) * 0.2f);
        entities.self.addPotionEffect(PotionTypes.CONDUIT_POWER, -1);
        assertEquals(OptionalInt.of(stored), entities.getPotionLevelForSelfPlayer(PotionTypes.CONDUIT_POWER));
        assertDirtDamage(1f + (bothNegative + 1) * 0.2f);
        entities.self.addPotionEffect(PotionTypes.HASTE, 8);
        entities.self.addPotionEffect(PotionTypes.CONDUIT_POWER, 3);
        assertDirtDamage(1f + 9 * 0.2f);

        entities.self.removePotionEffect(PotionTypes.HASTE);
        assertDirtDamage(client.isOlderThan(ClientVersion.V_1_13) ? 1f : 1f + 4 * 0.2f);
    }

    @ParameterizedTest
    @CsvSource({"V_1_20_3,127", "V_1_20_5,255", "V_26_3,255"})
    void highHasteAndConduitStayInClientRange(ClientVersion client, int limit) {
        when(player.getClientVersion()).thenReturn(client);
        for (var effect : List.of(PotionTypes.HASTE, PotionTypes.CONDUIT_POWER)) {
            entities.self.addPotionEffect(effect, Integer.MAX_VALUE);
            assertEquals(OptionalInt.of(limit), entities.getPotionLevelForSelfPlayer(effect));
            assertDirtDamage(1f + (limit + 1) * 0.2f);
            entities.self.removePotionEffect(effect);
        }
    }

    private void assertDirtDamage(float speed) {
        assertEquals(speed / StateTypes.DIRT.getHardness() / 30f, BlockBreakSpeed.getBlockDamage(player, tool, StateTypes.DIRT));
    }

    @Test
    void submergedSpeedAndFatigueCanBothStopMining() {
        entities.self.addPotionEffect(PotionTypes.MINING_FATIGUE, 100);
        assertEquals(0.0, BlockBreakSpeed.getBlockDamage(player, tool, StateTypes.TORCH));
        entities.self.removePotionEffect(PotionTypes.MINING_FATIGUE);
        when(player.isEyeInFluid(FluidTag.WATER)).thenReturn(true);
        entities.self.setAttribute(Attributes.SUBMERGED_MINING_SPEED, 0.0);
        assertEquals(0.0, BlockBreakSpeed.getBlockDamage(player, tool, StateTypes.TORCH));
    }
}
