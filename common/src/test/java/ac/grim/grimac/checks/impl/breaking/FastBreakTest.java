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
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.latency.CompensatedInventory;
import ac.grim.grimac.utils.nmsutil.BlockBreakSpeed;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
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
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;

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
        VerboseCodecs.ensureRegistered();
        ConfigManager config = mock(ConfigManager.class);
        when(config.getDoubleElse(anyString(), anyDouble())).thenAnswer(call -> call.getArgument(1));
        Field field = BaseConfigManager.class.getDeclaredField("config");
        field.setAccessible(true);
        BaseConfigManager manager = GrimAPI.INSTANCE.getConfigManager();
        ConfigManager previous = manager.getConfig();
        try {
            field.set(manager, config);
            return new FastBreak(player);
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
        assertTrue(check.maximumBlockDamage >= 1);
        BlockBreak nextFinish = event(torch, DiggingAction.FINISHED_DIGGING);
        check.onBlockBreak(nextFinish);
        assertFalse(nextFinish.isCancelled());
        assertTrue(Double.isFinite(check.blockBreakBalance));
    }

    private BlockBreak event(WrappedBlockState state, DiggingAction action) {
        return new BlockBreak(player, new Vector3i(4, 8, 2), BlockFace.UP, 1, action, 0, state);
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
        WrappedBlockState clientDirt = WrappedBlockState.getDefaultState(client, StateTypes.DIRT);
        when(player.getViaTranslatedClientBlockID(serverDirt.getGlobalId())).thenReturn(clientDirt.getGlobalId());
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
