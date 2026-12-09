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

import java.lang.reflect.Field;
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

    @Test
    void zeroMiningProgressDoesNotCarryIntoTheNextBreak() throws ReflectiveOperationException {
        VerboseCodecs.ensureRegistered();
        ConfigManager config = mock(ConfigManager.class);
        when(config.getDoubleElse(anyString(), anyDouble())).thenAnswer(call -> call.getArgument(1));
        Field field = BaseConfigManager.class.getDeclaredField("config");
        field.setAccessible(true);
        BaseConfigManager manager = GrimAPI.INSTANCE.getConfigManager();
        ConfigManager previous = manager.getConfig();
        FastBreak check;
        try {
            field.set(manager, config);
            check = spy(new FastBreak(player));
        } finally {
            field.set(manager, previous);
        }
        check.setEnabled(true);
        doReturn(true).when(check).flag(any(Verbose.Writer.class));
        entities.self.setAttribute(Attributes.BLOCK_BREAK_SPEED, 0.0);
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

    @Test
    void miningFatigueUsesClientAmplifierBounds() {
        entities.self.addPotionEffect(PotionTypes.MINING_FATIGUE, -1);
        assertEquals(0.3f / StateTypes.DIRT.getHardness() / 30f, BlockBreakSpeed.getBlockDamage(player, tool, StateTypes.DIRT));
        entities.self.addPotionEffect(PotionTypes.MINING_FATIGUE, Integer.MAX_VALUE);
        assertEquals(255, entities.getPotionLevelForSelfPlayer(PotionTypes.MINING_FATIGUE).orElseThrow());
        assertEquals(0.0, BlockBreakSpeed.getBlockDamage(player, tool, StateTypes.TORCH));
    }

    @Test
    void olderClientsKeepTheTieredFatigueMultiplier() {
        when(player.getClientVersion()).thenReturn(ClientVersion.V_26_2);
        entities.self.addPotionEffect(PotionTypes.MINING_FATIGUE, 2);
        assertEquals(0.0027f / StateTypes.DIRT.getHardness() / 30f, BlockBreakSpeed.getBlockDamage(player, tool, StateTypes.DIRT));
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
