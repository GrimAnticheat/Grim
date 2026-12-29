package ac.grim.grimac.checks.impl.packetorder;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.latency.CompensatedCameraEntity;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class PacketOrderProcessorTest {
    private PacketEventsAPI<?> previousApi;
    private GrimPlayer player;
    private PacketOrderProcessor processor;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class, RETURNS_DEEP_STUBS);
        when(api.getServerManager().getVersion()).thenReturn(ServerVersion.V_26_3);
        PacketEvents.setAPI(api);
        player = mock(GrimPlayer.class);
        CompensatedCameraEntity camera = mock(CompensatedCameraEntity.class);
        when(camera.isSelf()).thenReturn(true);
        set("cameraEntity", camera);
        set("packetStateData", new PacketStateData());
        when(player.getClientVersion()).thenReturn(ClientVersion.V_26_3);
        processor = new PacketOrderProcessor(player);
    }

    @AfterEach
    void tearDown() {
        PacketEvents.setAPI(previousApi);
    }

    private void set(String name, Object value) throws ReflectiveOperationException {
        Field field = GrimPlayer.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    private void receive(PacketTypeCommon type, PacketWrapper<?> wrapper) {
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        when(event.getUser()).thenReturn(mock(User.class));
        when(event.getServerVersion()).thenReturn(ServerVersion.V_26_3);
        when(event.getPacketType()).thenReturn(type);
        when(event.getLastUsedWrapper()).thenCallRealMethod();
        doCallRealMethod().when(event).setLastUsedWrapper(any());
        event.setLastUsedWrapper(wrapper);
        processor.onPacketReceive(event);
    }

    private void teleport(PacketTypeCommon answer) {
        player.packetStateData.lastPacketWasTeleport = true;
        receive(answer, null);
        player.packetStateData.lastPacketWasTeleport = false;
    }

    private void dig(DiggingAction action) {
        receive(PacketType.Play.Client.PLAYER_DIGGING, new WrapperPlayClientPlayerDigging(action, new Vector3i(0, 64, 0), BlockFace.UP, 0));
    }

    @Test
    void aTeleportStopsDiggingByItself() {
        teleport(PacketType.Play.Client.TELEPORT_CONFIRM);
        dig(DiggingAction.CANCELLED_DIGGING);
        assertFalse(processor.isDigging());
        // digging on is a key press again
        dig(DiggingAction.START_DIGGING);
        assertTrue(processor.isDigging());
    }

    @Test
    void serversBefore26_3SeeThePositionInstead() {
        teleport(PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION);
        dig(DiggingAction.CANCELLED_DIGGING);
        assertFalse(processor.isDigging());
    }

    @Test
    void switchingBlocksAfterATeleportCounts() {
        teleport(PacketType.Play.Client.TELEPORT_CONFIRM);
        dig(DiggingAction.START_DIGGING);
        dig(DiggingAction.CANCELLED_DIGGING);
        assertTrue(processor.isDigging());
    }

    @Test
    void nothingChangesWithoutATeleportOrBefore26_3() {
        dig(DiggingAction.CANCELLED_DIGGING);
        assertTrue(processor.isDigging());

        receive(PacketType.Play.Client.CLIENT_TICK_END, null);
        assertFalse(processor.isDigging());
        // turning the player isn't a teleport
        teleport(PacketType.Play.Client.PLAYER_ROTATION);
        dig(DiggingAction.CANCELLED_DIGGING);
        assertTrue(processor.isDigging());

        receive(PacketType.Play.Client.CLIENT_TICK_END, null);
        when(player.getClientVersion()).thenReturn(ClientVersion.V_26_2);
        teleport(PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION);
        dig(DiggingAction.CANCELLED_DIGGING);
        assertTrue(processor.isDigging());
    }

    @Test
    void theTeleportOnlyCountsForItsOwnTick() {
        teleport(PacketType.Play.Client.TELEPORT_CONFIRM);
        receive(PacketType.Play.Client.CLIENT_TICK_END, null);
        dig(DiggingAction.CANCELLED_DIGGING);
        assertTrue(processor.isDigging());
    }
}
