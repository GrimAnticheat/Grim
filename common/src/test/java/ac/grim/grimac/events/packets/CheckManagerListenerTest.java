package ac.grim.grimac.events.packets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.api.storage.verbose.VerboseBuf;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.impl.badpackets.BadPacketsD;
import ac.grim.grimac.checks.impl.packetorder.PacketOrderProcessor;
import ac.grim.grimac.checks.impl.timer.Timer;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PrePredictionPacketReceiveListener;
import ac.grim.grimac.manager.CheckManager;
import ac.grim.grimac.manager.LastInstanceManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.UncertaintyHandler;
import ac.grim.grimac.utils.anticheat.PlayerDataManager;
import ac.grim.grimac.utils.anticheat.update.BlockBreak;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.data.RotationData;
import ac.grim.grimac.utils.data.VehicleData;
import ac.grim.grimac.utils.latency.CompensatedCameraEntity;
import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.Location;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEntityAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CheckManagerListenerTest {
    private final User user = mock(User.class);
    private final GrimPlayer player = mock(GrimPlayer.class);
    private final CheckManager manager = mock(CheckManager.class, RETURNS_DEEP_STUBS);
    private PacketEventsAPI<?> previousApi;
    private Map<User, GrimPlayer> players;
    private BadPacketsD check;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws ReflectiveOperationException {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class, RETURNS_DEEP_STUBS);
        when(api.getServerManager().getVersion()).thenReturn(ServerVersion.V_26_3);
        PacketEvents.setAPI(api);
        Field map = PlayerDataManager.class.getDeclaredField("playerDataMap");
        map.setAccessible(true);
        players = (Map<User, GrimPlayer>) map.get(GrimAPI.INSTANCE.getPlayerDataManager());
        players.put(user, player);
        when(user.getClientVersion()).thenReturn(ClientVersion.V_1_20_3);
        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_20_3);
        when(player.getMovementThreshold()).thenReturn(0.03);
        when(player.getPendingRotation(any())).thenCallRealMethod();
        player.pitch = 15;
        player.yaw = 30;
        set(GrimPlayer.class, player, "checkManager", manager);
        set(GrimPlayer.class, player, "packetStateData", new PacketStateData());
        set(GrimPlayer.class, player, "lastTransactionReceived", new AtomicInteger());
        set(GrimPlayer.class, player, "filterMojangStupidityOnMojangStupidity", new Vector3dm());
        set(GrimPlayer.class, player, "lastInstanceManager", mock(LastInstanceManager.class));
        set(GrimPlayer.class, player, "uncertaintyHandler", new UncertaintyHandler(player));
        set(GrimPlayer.class, player, "vehicleData", new VehicleData());
        set(GrimPlayer.class, player, "placeUseItemPackets", new LinkedBlockingQueue<>());
        set(GrimPlayer.class, player, "queuedBreaks", new LinkedBlockingQueue<>());
        set(GrimPlayer.class, player, "pendingRotations", new ArrayDeque<>());

        check = mock(BadPacketsD.class, CALLS_REAL_METHODS);
        set(GrimProcessor.class, check, "player", player);
        set(Check.class, check, "verbose", new VerboseBuf());
        doReturn(true).when(check).flag(any(Verbose.Writer.class));
        doReturn(true).when(check).shouldModifyPackets();
        // Keep only the rotation check in the two dispatch lists.
        set(CheckManager.class, manager, "prePredictionPacketReceiveListeners", check instanceof PrePredictionPacketReceiveListener
                ? new PrePredictionPacketReceiveListener[]{(PrePredictionPacketReceiveListener) check} : new PrePredictionPacketReceiveListener[0]);
        set(CheckManager.class, manager, "packetReceiveListeners", check instanceof PacketReceiveListener
                ? new PacketReceiveListener[]{(PacketReceiveListener) check} : new PacketReceiveListener[0]);
        doCallRealMethod().when(manager).onPrePredictionReceivePacket(any());
        doCallRealMethod().when(manager).onPacketReceive(any());
    }

    @AfterEach
    void tearDown() {
        PacketEvents.setAPI(previousApi);
        if (players != null) players.remove(user);
    }

    private static void set(Class<?> type, Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private PacketReceiveEvent move(boolean hasPosition, double x, float pitch) {
        return receive(hasPosition ? PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION : PacketType.Play.Client.PLAYER_ROTATION,
                new WrapperPlayClientPlayerFlying(hasPosition, true, false, new Location(x, 0, 0, 60, pitch)));
    }

    private PacketReceiveEvent receive(PacketTypeCommon type, PacketWrapper<?> wrapper) {
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        when(event.getUser()).thenReturn(user);
        when(event.getConnectionState()).thenReturn(ConnectionState.PLAY);
        when(event.getServerVersion()).thenReturn(ServerVersion.V_26_3);
        when(event.getPacketType()).thenReturn(type);
        when(event.getLastUsedWrapper()).thenCallRealMethod();
        doCallRealMethod().when(event).setLastUsedWrapper(any());
        event.setLastUsedWrapper(wrapper);
        doCallRealMethod().when(event).setCancelled(anyBoolean());
        when(event.isCancelled()).thenCallRealMethod();
        new CheckManagerListener().onPacketReceive(event);
        return event;
    }

    @ParameterizedTest
    @CsvSource({"true,1,91", "true,0,-91", "false,0,91"})
    void rejectedRotationLeavesThePreviousMovementIntact(boolean hasPosition, double x, float pitch) {
        assertTrue(move(hasPosition, x, pitch).isCancelled());
        verify(player).onPacketCancel();
        verify(manager, never()).onRotationUpdate(any());
        verify(manager, never()).onPositionUpdate(any());
        assertEquals(0, player.x);
        assertEquals(15, player.pitch);
        assertEquals(30, player.yaw);
        assertFalse(player.packetStateData.lastPacketWasOnePointSeventeenDuplicate);
    }

    @ParameterizedTest
    @ValueSource(floats = {-90, 90})
    void boundaryRotationReachesPositionListeners(float pitch) {
        assertFalse(move(true, 1, pitch).isCancelled());
        verify(manager).onPositionUpdate(any());
        assertEquals(pitch, player.pitch);
        assertEquals(60, player.yaw);
    }

    @Test
    void duplicateUpdatesLookWithoutMoving() {
        assertFalse(move(true, 0, 45).isCancelled());
        assertEquals(15, player.lastPitch);
        assertEquals(45, player.pitch);
        verify(manager, never()).onPositionUpdate(any());
    }

    @Test
    void observeOnlyKeepsPacketAndBoundsStoredLook() {
        doReturn(false).when(check).shouldModifyPackets();
        PacketReceiveEvent event = move(true, 1, -91);
        assertFalse(event.isCancelled());
        verify(manager).onPositionUpdate(any());
        assertEquals(-90, player.pitch);
        assertEquals(-91, new WrapperPlayClientPlayerFlying(event).getLocation().getPitch());
    }

    @ParameterizedTest
    @CsvSource({"-90,-91", "90,91"})
    void observeOnlyDuplicatePreservesHistoryWhenTheLookIsUnchanged(float pitch, float rawPitch) {
        doReturn(false).when(check).shouldModifyPackets();
        assertFalse(move(true, 1, pitch).isCancelled());
        PacketReceiveEvent duplicate = move(true, 1, rawPitch);

        assertFalse(duplicate.isCancelled());
        assertEquals(rawPitch, new WrapperPlayClientPlayerFlying(duplicate).getLocation().getPitch());
        assertEquals(pitch, player.pitch);
        assertEquals(15, player.lastPitch);
        assertEquals(30, player.lastYaw);
        verify(manager, times(2)).onRotationUpdate(new RotationUpdate(30, 15, 60, pitch));
        verify(manager).onPositionUpdate(any());
    }

    @Test
    void earlierCancellationIsRespected() {
        doAnswer(call -> {
            call.<PacketReceiveEvent>getArgument(0).setCancelled(true);
            return call.callRealMethod();
        }).when(manager).onPrePredictionReceivePacket(any());
        assertTrue(move(true, 1, 91).isCancelled());
        verify(check, never()).flag(any(Verbose.Writer.class));
        verify(player, never()).onPacketCancel();
    }

    // Since 1.21.2 a tick is their movement or, without one, the tick end. Timer counts a movement it cancels, everything
    // that comes after it only gets the tick end
    @Test
    void cancelledMovementAndItsTickEndAreOneTick() throws ReflectiveOperationException {
        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_21_4);
        CompensatedCameraEntity camera = mock(CompensatedCameraEntity.class);
        when(camera.isSelf()).thenReturn(true);
        set(GrimPlayer.class, player, "cameraEntity", camera);

        Timer timer = mock(Timer.class, CALLS_REAL_METHODS);
        set(GrimProcessor.class, timer, "player", player);
        doAnswer(call -> {
            call.<PacketReceiveEvent>getArgument(0).setCancelled(true);
            return null;
        }).when(timer).doCheck(any());
        PacketOrderProcessor order = new PacketOrderProcessor(player);
        set(CheckManager.class, manager, "prePredictionPacketReceiveListeners", new PrePredictionPacketReceiveListener[]{timer});
        set(CheckManager.class, manager, "packetReceiveListeners", new PacketReceiveListener[]{order});

        receive(PacketType.Play.Client.ENTITY_ACTION, new WrapperPlayClientEntityAction(0, WrapperPlayClientEntityAction.Action.START_SPRINTING, 0));
        assertTrue(order.isSprinting());
        assertTrue(move(true, 1, 0).isCancelled());
        receive(PacketType.Play.Client.CLIENT_TICK_END, null);
        verify(timer).doCheck(any());
        assertFalse(order.isSprinting());

        // Standing still is a tick of its own
        receive(PacketType.Play.Client.CLIENT_TICK_END, null);
        verify(timer, times(2)).doCheck(any());
    }

    // The two packets of one tick can get here any time apart
    @Test
    void lateMovementPacketStillGivesTheDigItsLook() {
        List<Float> looks = new ArrayList<>();
        doAnswer(call -> {
            Collections.addAll(looks, player.lastYaw, player.yaw);
            return null;
        }).when(manager).onPostFlyingBlockBreak(any());
        player.queuedBreaks.add(mock(BlockBreak.class));

        move(false, 0, 10);
        assertEquals(List.of(30f, 60f), looks);
    }

    @Test
    void rotationAcknowledgementRemainsExempt() {
        player.pendingRotations.add(new RotationData(60, 0, false, true, 0));
        assertFalse(move(false, 0, 91).isCancelled());
        verify(check, never()).flag(any(Verbose.Writer.class));
    }
}
