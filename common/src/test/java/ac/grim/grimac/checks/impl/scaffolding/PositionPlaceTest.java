package ac.grim.grimac.checks.impl.scaffolding;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.manager.config.BaseConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockPlace;
import ac.grim.grimac.utils.change.BlockModification;
import ac.grim.grimac.utils.change.PlayerBlockHistory;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.util.Vector3i;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PositionPlaceTest {
    private static final ClientVersion CLIENT = ClientVersion.V_26_3;
    // Their eyes are above a thin block here, but below the top of a full one
    private static final Vector3i CLICKED = new Vector3i(0, 65, 2);
    private static PacketEventsAPI<?> previousApi;
    private GrimPlayer player;
    private PositionPlace check;

    @BeforeAll
    static void enableBlockMappings() {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getServerManager()).thenReturn(server);
        when(server.getVersion()).thenReturn(ServerVersion.V_26_3);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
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
        when(player.getPossibleEyeHeights()).thenReturn(new double[]{1.62});
        player.x = 0.5;
        player.y = 64;
        player.z = 0.5;
        CompensatedWorld world = mock(CompensatedWorld.class);
        when(world.getBlock(any(Vector3i.class))).thenReturn(state(StateTypes.AIR));
        PacketStateData packetState = new PacketStateData();
        packetState.didLastMovementIncludePosition = true;
        setPlayerField("compensatedWorld", world);
        setPlayerField("packetStateData", packetState);
        setPlayerField("blockHistory", new PlayerBlockHistory());

        Field config = BaseConfigManager.class.getDeclaredField("config");
        config.setAccessible(true);
        BaseConfigManager manager = GrimAPI.INSTANCE.getConfigManager();
        ConfigManager previous = manager.getConfig();
        try {
            config.set(manager, mock(ConfigManager.class));
            check = mock(PositionPlace.class, withSettings().useConstructor(player).defaultAnswer(CALLS_REAL_METHODS));
        } finally {
            config.set(manager, previous);
        }
        doReturn(false).when(check).flag();
    }

    private void setPlayerField(String name, Object value) throws ReflectiveOperationException {
        Field field = GrimPlayer.class.getField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    private static WrappedBlockState state(StateType type) {
        return WrappedBlockState.getDefaultState(CLIENT, type);
    }

    private void breakInstantly(StateType type, int ticksAgo) {
        player.blockHistory.add(new BlockModification(state(type), state(StateTypes.AIR), CLICKED,
                GrimAPI.INSTANCE.getTickManager().currentTick - ticksAgo, BlockModification.Cause.START_DIGGING));
    }

    private void placeAgainst(BlockFace face) {
        BlockPlace place = mock(BlockPlace.class);
        place.position = CLICKED;
        when(place.getFace()).thenReturn(face);
        check.onBlockPlace(place);
    }

    @Test
    void clicksTheBlockTheyJustBroke() {
        breakInstantly(StateTypes.LEAF_LITTER, 0);
        placeAgainst(BlockFace.UP);
        verify(check, never()).flag();
    }

    @Test
    void clicksAHiddenFaceOfTheBlockTheyJustBroke() {
        breakInstantly(StateTypes.LEAF_LITTER, 0);
        placeAgainst(BlockFace.SOUTH);
        verify(check).flag();
    }

    @Test
    void clicksTheLastBlockTheyBroke() {
        breakInstantly(StateTypes.STONE, 1);
        breakInstantly(StateTypes.LEAF_LITTER, 0);
        placeAgainst(BlockFace.UP);
        verify(check, never()).flag();
    }

    @Test
    void clicksWhatTheyPutThereInstead() {
        breakInstantly(StateTypes.STONE, 0);
        when(player.compensatedWorld.getBlock(CLICKED)).thenReturn(state(StateTypes.WHITE_CARPET));
        placeAgainst(BlockFace.UP);
        verify(check, never()).flag();
    }

    @Test
    void forgetsTheBlockAfterwards() {
        breakInstantly(StateTypes.LEAF_LITTER, 2);
        placeAgainst(BlockFace.UP);
        verify(check).flag();
    }
}
