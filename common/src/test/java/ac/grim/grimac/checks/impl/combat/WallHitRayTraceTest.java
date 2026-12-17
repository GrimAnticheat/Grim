package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.manager.CheckManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.BlockHitData;
import ac.grim.grimac.utils.data.EntityHitData;
import ac.grim.grimac.utils.data.HitData;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.data.Pair;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.WorldRayTrace;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Field;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WallHitRayTraceTest {
    private static final ClientVersion CLIENT = ClientVersion.V_1_21_11;
    private static PacketEventsAPI<?> previousApi;

    private GrimPlayer player;
    private CompensatedEntities entities;
    private WrappedBlockState obstacleBlock;
    private PacketEntity target;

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
    void setUp() throws ReflectiveOperationException {
        player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        when(player.getMovementThreshold()).thenReturn(0.03);
        PacketStateData packetStateData = new PacketStateData();
        packetStateData.didLastLastMovementIncludePosition = true;
        packetStateData.didLastMovementIncludePosition = true;
        setField(GrimPlayer.class, player, "packetStateData", packetStateData);
        setField(GrimPlayer.class, player, "lastTransactionSent", new java.util.concurrent.atomic.AtomicInteger(0));

        entities = new CompensatedEntities(player);
        entities.self.setAttribute(Attributes.ENTITY_INTERACTION_RANGE, 3.0);
        entities.self.setAttribute(Attributes.BLOCK_INTERACTION_RANGE, 4.5);
        setField(GrimPlayer.class, player, "compensatedEntities", entities);

        CompensatedWorld world = mock(CompensatedWorld.class);
        when(world.getBlock(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            int x = call.getArgument(0);
            int y = call.getArgument(1);
            int z = call.getArgument(2);
            if (obstacleBlock != null && x == 0 && y == 1 && z == 1) {
                return obstacleBlock;
            }
            return WrappedBlockState.getDefaultState(CLIENT, StateTypes.AIR);
        });
        setField(GrimPlayer.class, player, "compensatedWorld", world);

        CheckManager checkManager = mock(CheckManager.class);
        Reach reach = mock(Reach.class);
        reach.threshold = 0.0005;
        when(checkManager.get(Reach.class)).thenReturn(reach);
        setField(GrimPlayer.class, player, "checkManager", checkManager);

        obstacleBlock = null;
        target = entityAt(1, new SimpleCollisionBox(0.25, 0, 2.75, 0.75, 2, 3.25));
    }

    private static void setField(Class<?> type, Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private PacketEntity entityAt(int id, SimpleCollisionBox box) {
        PacketEntity entity = mock(PacketEntity.class);
        when(entity.canHit()).thenReturn(true);
        when(entity.getPossibleCollisionBoxes()).thenAnswer(call -> box.copy());
        when(entity.getMinimumPossibleCollisionBoxes()).thenAnswer(call -> box.copy());
        when(entity.getType()).thenReturn(EntityTypes.ZOMBIE);
        entities.entityMap.put(id, entity);
        return entity;
    }

    private HitData trace() {
        return WorldRayTrace.getNearestHitResult(player, target,
                new Vector3dm(0.5, 1.5, 0.5), new Vector3dm(0, 0, 1));
    }

    @Test
    void solidBlockBetweenPlayerAndTargetIsHit() {
        obstacleBlock = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);

        HitData hit = trace();

        assertInstanceOf(BlockHitData.class, hit);
        BlockHitData blockHit = (BlockHitData) hit;
        assertEquals(StateTypes.STONE, blockHit.state().getType());
        assertEquals(0, blockHit.position().getX());
        assertEquals(1, blockHit.position().getY());
        assertEquals(1, blockHit.position().getZ());
    }

    static Stream<StateType> plants() {
        return Stream.of(StateTypes.SHORT_GRASS, StateTypes.TALL_GRASS);
    }

    @ParameterizedTest
    @MethodSource("plants")
    void plantsDoNotBlockEntityHits(StateType plant) {
        obstacleBlock = WrappedBlockState.getDefaultState(CLIENT, plant);

        HitData hit = trace();

        assertInstanceOf(EntityHitData.class, hit, "plants must not be treated as collision walls");
        assertSame(target, ((EntityHitData) hit).getEntity());
    }

    @Test
    void entityOnTheLineIsHitBeforeTheTarget() {
        PacketEntity blocker = entityAt(2, new SimpleCollisionBox(0.25, 0, 1.25, 0.75, 2, 1.75));

        HitData hit = trace();

        assertInstanceOf(EntityHitData.class, hit);
        assertSame(blocker, ((EntityHitData) hit).getEntity());
    }

    @Test
    void didRayTraceHitReportsTargetOnClearPath() {
        Pair<Double, HitData> result = WorldRayTrace.didRayTraceHit(player, target,
                List.of(new Pair<>(new Vector3dm(0, 0, 1), 1.5)), 0.5, 0, 0.5);

        assertInstanceOf(EntityHitData.class, result.second());
        assertSame(target, ((EntityHitData) result.second()).getEntity());
    }

    @Test
    void didRayTraceHitReportsBlockObstruction() {
        obstacleBlock = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);

        Pair<Double, HitData> result = WorldRayTrace.didRayTraceHit(player, target,
                List.of(new Pair<>(new Vector3dm(0, 0, 1), 1.5)), 0.5, 0, 0.5);

        assertInstanceOf(BlockHitData.class, result.second());
        assertEquals(StateTypes.STONE, ((BlockHitData) result.second()).state().getType());
    }
}
