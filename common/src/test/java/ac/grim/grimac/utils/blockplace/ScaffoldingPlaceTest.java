package ac.grim.grimac.utils.blockplace;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockPlace;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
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
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

class ScaffoldingPlaceTest {
    private static final Vector3i CLICKED = new Vector3i(0, 64, 0);
    private static final Vector3i ABOVE = new Vector3i(0, 65, 0);
    private static PacketEventsAPI<?> previousApi;
    private final Map<Vector3i, WrappedBlockState> blocks = new HashMap<>();
    private GrimPlayer player;

    @BeforeAll
    static void enableBlockMappings() {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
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
        when(player.getClientVersion()).thenReturn(ClientVersion.V_26_3);
        CompensatedWorld world = mock(CompensatedWorld.class);
        when(world.getBlock(any(Vector3i.class))).thenAnswer(call -> at(call.getArgument(0)));
        when(world.getBlock(anyInt(), anyInt(), anyInt())).thenAnswer(call -> at(new Vector3i(call.getArgument(0), call.getArgument(1), call.getArgument(2))));
        Field field = GrimPlayer.class.getField("compensatedWorld");
        field.setAccessible(true);
        field.set(player, world);
    }

    private WrappedBlockState at(Vector3i position) {
        return blocks.getOrDefault(position, state(StateTypes.AIR));
    }

    private static WrappedBlockState state(StateType type) {
        return WrappedBlockState.getDefaultState(ClientVersion.V_26_3, type);
    }

    private static WrappedBlockState scaffolding(int distance) {
        WrappedBlockState state = state(StateTypes.SCAFFOLDING);
        state.setDistance(distance);
        return state;
    }

    // What ends up on top of the block they click, null if nothing gets placed
    private WrappedBlockState placeOnTopOf(StateType clicked) {
        blocks.put(CLICKED, state(clicked));
        BlockPlace place = mock(BlockPlace.class, withSettings().defaultAnswer(CALLS_REAL_METHODS).useConstructor(player, InteractionHand.MAIN_HAND,
                CLICKED, (int) BlockFace.UP.getFaceValue(), BlockFace.UP, ItemStack.builder().type(ItemTypes.SCAFFOLDING).amount(1).build(), null, 0));
        WrappedBlockState[] placed = new WrappedBlockState[1];
        doAnswer(call -> {
            assertEquals(ABOVE, call.getArgument(0));
            placed[0] = call.getArgument(1);
            return null;
        }).when(place).set(any(Vector3i.class), any(WrappedBlockState.class));
        BlockPlaceResult.getMaterialData(ItemTypes.SCAFFOLDING).applyBlockPlaceToWorld(player, place);
        return placed[0];
    }

    @Test
    void nothingHoldsItOnBlocksThatArentFull() {
        assertNull(placeOnTopOf(StateTypes.COMPOSTER));
        assertNull(placeOnTopOf(StateTypes.END_PORTAL_FRAME));
        assertNull(placeOnTopOf(StateTypes.SMOOTH_STONE_SLAB));
        assertNull(placeOnTopOf(StateTypes.WHITE_CARPET));
        assertNull(placeOnTopOf(StateTypes.DIRT_PATH));
    }

    @Test
    void sturdyBlocksHoldIt() {
        for (StateType type : new StateType[]{StateTypes.STONE, StateTypes.SOUL_SAND, StateTypes.MUD}) {
            WrappedBlockState placed = placeOnTopOf(type);
            assertNotNull(placed, type.getName());
            assertEquals(0, placed.getDistance());
            assertEquals(false, placed.isBottom());
        }
    }

    @Test
    void leavesOnlyHoldItOn114And115() {
        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_14_4);
        assertEquals(0, placeOnTopOf(StateTypes.OAK_LEAVES).getDistance());
        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_15_2);
        assertEquals(0, placeOnTopOf(StateTypes.OAK_LEAVES).getDistance());
        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_16);
        assertNull(placeOnTopOf(StateTypes.OAK_LEAVES));
    }

    @Test
    void scaffoldingNextToItHoldsItUpToSixBlocksAway() {
        blocks.put(ABOVE.add(1, 0, 0), scaffolding(5));
        WrappedBlockState placed = placeOnTopOf(StateTypes.COMPOSTER);
        assertNotNull(placed);
        assertEquals(6, placed.getDistance());
        assertEquals(true, placed.isBottom());

        blocks.put(ABOVE.add(1, 0, 0), scaffolding(6));
        assertNull(placeOnTopOf(StateTypes.COMPOSTER));
    }
}
