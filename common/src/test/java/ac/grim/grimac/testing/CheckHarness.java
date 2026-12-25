package ac.grim.grimac.testing;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.impl.packetorder.PacketOrderProcessor;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.manager.CheckManager;
import ac.grim.grimac.manager.config.BaseConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.latency.CompensatedCameraEntity;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import org.mockito.MockSettings;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public final class CheckHarness implements AutoCloseable {
    public final GrimPlayer player = mock(GrimPlayer.class);
    private final PacketEventsAPI<?> previousApi = PacketEvents.getAPI();
    private final CheckManager checkManager = mock(CheckManager.class, withSettings().stubOnly());
    private final ServerVersion serverVersion;
    private final List<GrimProcessor> processors = new ArrayList<>();
    private final Map<Check, Integer> flags = new IdentityHashMap<>();
    private final Map<PacketTypeCommon, PacketReceiveEvent> events = new IdentityHashMap<>();
    private boolean reliable = true;

    public CheckHarness(ClientVersion client, ServerVersion server) throws ReflectiveOperationException {
        serverVersion = server;
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager serverManager = mock(ServerManager.class);
        when(api.getServerManager()).thenReturn(serverManager);
        when(serverManager.getVersion()).thenReturn(server);
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        PacketEvents.setAPI(api);
        VerboseCodecs.ensureRegistered();

        CompensatedCameraEntity camera = mock(CompensatedCameraEntity.class, withSettings().stubOnly());
        when(camera.isSelf()).thenReturn(true);
        CompensatedWorld world = mock(CompensatedWorld.class, withSettings().stubOnly());
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        set(GrimPlayer.class, player, "cameraEntity", camera);
        set(GrimPlayer.class, player, "compensatedWorld", world);
        set(GrimPlayer.class, player, "packetStateData", new PacketStateData());
        set(GrimPlayer.class, player, "checkManager", checkManager);
        set(GrimPlayer.class, player, "lastTransactionSent", new AtomicInteger());
        set(GrimPlayer.class, player, "lastTransactionReceived", new AtomicInteger());
        when(player.getClientVersion()).thenReturn(client);
        when(player.supportsEndTickPreVia()).thenCallRealMethod();
        when(player.supportsEndTick()).thenCallRealMethod();
        when(player.canSkipTicks()).thenCallRealMethod();
        when(player.canSkipTicksPreVia()).thenCallRealMethod();
        when(player.isTickingReliablyFor(3)).thenAnswer(call -> !player.canSkipTicks() || reliable);

        PacketOrderProcessor order = withConfig(() -> new PacketOrderProcessor(player));
        set(GrimPlayer.class, player, "packetOrderProcessor", order);
        processors.add(order);
    }

    public interface Factory<T> {
        T create() throws ReflectiveOperationException;
    }

    public static <T> T withConfig(Factory<T> factory) throws ReflectiveOperationException {
        Field field = BaseConfigManager.class.getDeclaredField("config");
        field.setAccessible(true);
        BaseConfigManager manager = GrimAPI.INSTANCE.getConfigManager();
        ConfigManager previous = manager.getConfig();
        ConfigManager config = mock(ConfigManager.class, call ->
                call.getMethod().getName().endsWith("Else") ? call.getArgument(1) : RETURNS_DEFAULTS.answer(call));
        try {
            field.set(manager, config);
            return factory.create();
        } finally {
            field.set(manager, previous);
        }
    }

    public <T extends Check> T add(Class<T> type) throws ReflectiveOperationException {
        return add(type, withSettings());
    }

    public <T extends Check> T addStubOnly(Class<T> type) throws ReflectiveOperationException {
        return add(type, withSettings().stubOnly());
    }

    private <T extends Check> T add(Class<T> type, MockSettings settings) throws ReflectiveOperationException {
        T check = withConfig(() -> mock(type, settings.useConstructor(player).defaultAnswer(CALLS_REAL_METHODS)));
        check.setEnabled(true);
        doAnswer(call -> {
            Verbose.Writer writer = call.getArgument(0);
            writer.end();
            flags.merge(check, 1, Integer::sum);
            return true;
        }).when(check).flag(any(Verbose.Writer.class));
        doReturn(false).when(check).setbackIfAboveSetbackVL();
        when(checkManager.get(type)).thenReturn(check);
        processors.add(check);
        return check;
    }

    public void add(GrimProcessor processor) {
        processors.add(processor);
    }

    public void forgetCalls() {
        clearInvocations(player);
    }

    public int flags(Check check) {
        return flags.getOrDefault(check, 0);
    }

    public int totalFlags() {
        return flags.values().stream().mapToInt(Integer::intValue).sum();
    }

    public void reliable(boolean value) {
        reliable = value;
    }

    public PacketReceiveEvent event(PacketTypeCommon type, PacketWrapper<?> wrapper) {
        PacketReceiveEvent event = events.computeIfAbsent(type, this::createEvent);
        event.setLastUsedWrapper(wrapper);
        return event;
    }

    private PacketReceiveEvent createEvent(PacketTypeCommon type) {
        User user = mock(User.class, withSettings().stubOnly());
        PacketReceiveEvent event = mock(PacketReceiveEvent.class, withSettings().stubOnly());
        when(event.getUser()).thenReturn(user);
        when(event.getServerVersion()).thenReturn(serverVersion);
        when(event.getPacketType()).thenReturn(type);
        when(event.getLastUsedWrapper()).thenCallRealMethod();
        doCallRealMethod().when(event).setLastUsedWrapper(any());
        return event;
    }

    public void receive(PacketTypeCommon type, PacketWrapper<?> wrapper) {
        PacketReceiveEvent event = event(type, wrapper);
        for (GrimProcessor processor : processors) {
            if (applicable(processor) && processor instanceof PreViaPacketReceiveListener listener) listener.onPreViaPacketReceive(event);
        }
        for (GrimProcessor processor : processors) {
            if (applicable(processor) && processor instanceof PacketReceiveListener listener) listener.onPacketReceive(event);
        }
    }

    private static boolean applicable(GrimProcessor processor) {
        return !(processor instanceof Check check) || check.isApplicable();
    }

    public void predict() {
        for (GrimProcessor processor : processors) {
            if (applicable(processor) && processor instanceof PostPredictionListener listener) {
                listener.onPredictionComplete(new PredictionComplete(0.0, null, true));
            }
        }
    }

    public void attack() {
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_1)) {
            receive(PacketType.Play.Client.ATTACK, new WrapperPlayClientAttack(7));
        } else {
            attackWithInteract();
        }
    }

    public void attackWithInteract() {
        receive(PacketType.Play.Client.INTERACT_ENTITY, new WrapperPlayClientInteractEntity(7,
                WrapperPlayClientInteractEntity.InteractAction.ATTACK, InteractionHand.MAIN_HAND, Optional.empty(), Optional.of(false)));
    }

    public void interact() {
        receive(PacketType.Play.Client.INTERACT_ENTITY, new WrapperPlayClientInteractEntity(7,
                WrapperPlayClientInteractEntity.InteractAction.INTERACT, InteractionHand.MAIN_HAND, Optional.empty(), Optional.of(false)));
    }

    public void stab() {
        receive(PacketType.Play.Client.PLAYER_DIGGING, new WrapperPlayClientPlayerDigging(DiggingAction.STAB, new Vector3i(0, 0, 0), BlockFace.DOWN, 0));
    }

    public void swap() {
        receive(PacketType.Play.Client.HELD_ITEM_CHANGE, null);
    }

    public void use() {
        receive(PacketType.Play.Client.USE_ITEM, null);
    }

    public void move() {
        receive(PacketType.Play.Client.PLAYER_POSITION, null);
        player.packetStateData.didSendMovementBeforeTickEnd = true;
        predict();
    }

    public void teleportMove() {
        player.packetStateData.lastPacketWasTeleport = true;
        receive(PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION, null);
        player.packetStateData.lastPacketWasTeleport = false;
    }

    public void duplicateMove() {
        player.packetStateData.lastPacketWasOnePointSeventeenDuplicate = true;
        receive(PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION, null);
        player.packetStateData.lastPacketWasOnePointSeventeenDuplicate = false;
    }

    public void endTick() {
        if (player.supportsEndTickPreVia()) {
            receive(PacketType.Play.Client.CLIENT_TICK_END, null);
            player.packetStateData.didSendMovementBeforeTickEnd = false;
        }
    }

    public void transaction() {
        player.packetStateData.lastTransactionPacketWasValid = true;
        receive(PacketType.Play.Client.PONG, null);
        player.packetStateData.lastTransactionPacketWasValid = false;
    }

    public static void set(Class<?> type, Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    @Override
    public void close() {
        PacketEvents.setAPI(previousApi);
    }
}
