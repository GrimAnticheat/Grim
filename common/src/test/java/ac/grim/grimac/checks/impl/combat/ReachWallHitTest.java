package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.manager.CheckManager;
import ac.grim.grimac.manager.SetbackTeleportUtil;
import ac.grim.grimac.manager.config.BaseConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.latency.CompensatedInventory;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Field;
import java.util.Optional;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ReachWallHitTest {
    private static final ClientVersion CLIENT = ClientVersion.V_1_21_11;
    private static final int TARGET_ID = 1;
    private static PacketEventsAPI<?> previousApi;

    private GrimPlayer player;
    private CompensatedEntities entities;
    private CompensatedWorld world;
    private Reach reach;
    private Hitboxes hitboxes;
    private WallHit wallHit;
    private EntityPierce entityPierce;
    private PacketEntity target;
    private SimpleCollisionBox targetBoxA;
    private SimpleCollisionBox targetBoxB;
    private WrappedBlockState obstacleBlock;
    private PacketEntity blocker;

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
        VerboseCodecs.ensureRegistered();

        player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        when(player.getMovementThreshold()).thenReturn(0.03);
        when(player.getPossibleEyeHeights()).thenReturn(new double[]{1.5});
        when(player.getPossibleLookVectors(anyBoolean())).thenReturn(new Vector3dm[]{new Vector3dm(0, 0, 1)});
        when(player.canSkipTicks()).thenReturn(false);
        when(player.inVehicle()).thenReturn(false);
        player.x = 0.5;
        player.y = 0;
        player.z = 0.5;
        player.yaw = 0;
        player.pitch = 0;
        player.boundingBox = new SimpleCollisionBox(0, 0, 0, 0.6, 1.8, 0.6);

        PacketStateData packetStateData = new PacketStateData();
        packetStateData.didLastLastMovementIncludePosition = true;
        packetStateData.didLastMovementIncludePosition = true;
        setField(GrimPlayer.class, player, "packetStateData", packetStateData);
        setField(GrimPlayer.class, player, "lastTransactionSent", new java.util.concurrent.atomic.AtomicInteger(0));

        entities = new CompensatedEntities(player);
        entities.self.setAttribute(Attributes.ENTITY_INTERACTION_RANGE, 3.0);
        entities.self.setAttribute(Attributes.BLOCK_INTERACTION_RANGE, 4.5);
        setField(GrimPlayer.class, player, "compensatedEntities", entities);

        world = mock(CompensatedWorld.class);
        when(world.getBlock(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            int x = call.getArgument(0);
            int y = call.getArgument(1);
            int z = call.getArgument(2);
            if (obstacleBlock != null && x == 0 && y == 1 && z == 1) {
                return obstacleBlock;
            }
            return WrappedBlockState.getDefaultState(CLIENT, StateTypes.AIR);
        });
        when(world.isNearHardEntity(any())).thenReturn(false);
        setField(GrimPlayer.class, player, "compensatedWorld", world);

        CompensatedInventory inventory = mock(CompensatedInventory.class);
        ItemStack empty = ItemStack.EMPTY;
        doReturn(empty).when(inventory).getItemInHand(any());
        doReturn(empty).when(inventory).getStartOfTickStack();
        setField(GrimPlayer.class, player, "inventory", inventory);

        SetbackTeleportUtil setback = mock(SetbackTeleportUtil.class);
        when(setback.shouldBlockMovement()).thenReturn(false);
        when(player.getSetbackTeleportUtil()).thenReturn(setback);

        CheckManager checkManager = mock(CheckManager.class);
        hitboxes = mock(Hitboxes.class);
        wallHit = mock(WallHit.class);
        entityPierce = mock(EntityPierce.class);
        when(checkManager.get(Hitboxes.class)).thenReturn(hitboxes);
        when(checkManager.get(WallHit.class)).thenReturn(wallHit);
        when(checkManager.get(EntityPierce.class)).thenReturn(entityPierce);
        setField(GrimPlayer.class, player, "checkManager", checkManager);

        reach = newCheck(Reach::new);
        reach.setEnabled(true);
        when(checkManager.get(Reach.class)).thenReturn(reach);

        obstacleBlock = null;
        blocker = null;
        targetBoxA = new SimpleCollisionBox(0.25, 0, 2.75, 0.75, 2, 3.25);
        targetBoxB = new SimpleCollisionBox(100.25, 0, 100.75, 100.75, 2, 101.25);
        target = mockEntity(TARGET_ID, targetBoxA);
    }

    private Reach newCheck(java.util.function.Function<GrimPlayer, Reach> constructor) throws ReflectiveOperationException {
        ConfigManager config = mock(ConfigManager.class);
        when(config.getDoubleElse(anyString(), anyDouble())).thenAnswer(call -> call.getArgument(1));
        when(config.getBooleanElse(anyString(), anyBoolean())).thenAnswer(call -> call.getArgument(1));
        when(config.getIntElse(anyString(), anyInt())).thenAnswer(call -> call.getArgument(1));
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

    private static void setField(Class<?> type, Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private PacketEntity mockEntity(int id, SimpleCollisionBox box) {
        PacketEntity entity = mock(PacketEntity.class);
        when(entity.canHit()).thenReturn(true);
        when(entity.getPossibleCollisionBoxes()).thenAnswer(call -> box.copy());
        when(entity.getMinimumPossibleCollisionBoxes()).thenAnswer(call -> box.copy());
        when(entity.getType()).thenReturn(EntityTypes.ZOMBIE);
        try {
            Field living = ac.grim.grimac.utils.data.packetentity.TypedPacketEntity.class.getField("isLivingEntity");
            living.setAccessible(true);
            living.setBoolean(entity, true);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        entities.entityMap.put(id, entity);
        return entity;
    }

    private com.github.retrooper.packetevents.protocol.player.User eventUser() {
        com.github.retrooper.packetevents.protocol.player.User user = mock(com.github.retrooper.packetevents.protocol.player.User.class);
        when(user.getClientVersion()).thenReturn(CLIENT);
        return user;
    }

    private PacketReceiveEvent attack() {
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        com.github.retrooper.packetevents.protocol.player.User user = eventUser();
        when(event.getUser()).thenReturn(user);
        when(event.getServerVersion()).thenReturn(ServerVersion.V_26_3);
        when(event.getConnectionState()).thenReturn(com.github.retrooper.packetevents.protocol.ConnectionState.PLAY);
        when(event.getPacketType()).thenReturn(PacketType.Play.Client.INTERACT_ENTITY);
        when(event.getLastUsedWrapper()).thenCallRealMethod();
        doCallRealMethod().when(event).setLastUsedWrapper(any());
        doCallRealMethod().when(event).setCancelled(anyBoolean());
        when(event.isCancelled()).thenCallRealMethod();
        event.setLastUsedWrapper(new WrapperPlayClientInteractEntity(
                TARGET_ID,
                WrapperPlayClientInteractEntity.InteractAction.ATTACK,
                InteractionHand.MAIN_HAND,
                Optional.empty(),
                Optional.empty()
        ));
        reach.onPacketReceive(event);
        return event;
    }

    private PacketReceiveEvent flying() {
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        when(event.getPacketType()).thenReturn(PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION);
        reach.onPacketReceive(event);
        return event;
    }

    @Test
    void cleanHitDoesNotFlag() {
        attack();
        flying();

        verify(hitboxes, never()).flag(anyString());
        verify(wallHit, never()).flag(anyString());
        verify(entityPierce, never()).flag(anyString());
    }

    @Test
    void stoneWallFlagsWallHit() {
        obstacleBlock = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);

        attack();
        flying();

        verify(wallHit, times(1)).flag(anyString());
        verify(entityPierce, never()).flag(anyString());
        verify(hitboxes, never()).flag(anyString());
    }

    static Stream<StateType> plants() {
        return Stream.of(StateTypes.SHORT_GRASS, StateTypes.TALL_GRASS);
    }

    @ParameterizedTest
    @MethodSource("plants")
    void grassBetweenPlayerAndTargetDoesNotFlagWallHit(StateType plant) {
        obstacleBlock = WrappedBlockState.getDefaultState(CLIENT, plant);

        attack();
        flying();

        verify(wallHit, never()).flag(anyString());
        verify(entityPierce, never()).flag(anyString());
        verify(hitboxes, never()).flag(anyString());
    }

    @Test
    void otherEntityOnLineFlagsEntityPierce() {
        blocker = mockEntity(2, new SimpleCollisionBox(0.25, 0, 1.25, 0.75, 2, 1.75));

        attack();
        flying();

        verify(entityPierce, times(1)).flag(anyString());
        verify(wallHit, never()).flag(anyString());
        verify(hitboxes, never()).flag(anyString());
    }

    @Test
    void reachUsesTheHitboxSnapshotFromTheAttackPacket() {
        attack();

        // The entity teleports away between the attack packet and the next movement packet.
        when(target.getPossibleCollisionBoxes()).thenAnswer(call -> targetBoxB.copy());
        flying();

        verify(hitboxes, never()).flag(anyString());
        verify(wallHit, never()).flag(anyString());
        verify(entityPierce, never()).flag(anyString());
    }

    @Test
    void farTargetStillFlagsHitboxesWithoutASnapshotMatch() {
        when(target.getPossibleCollisionBoxes()).thenAnswer(call -> targetBoxB.copy());

        attack();
        flying();

        verify(hitboxes, times(1)).flag(anyString());
    }
}
