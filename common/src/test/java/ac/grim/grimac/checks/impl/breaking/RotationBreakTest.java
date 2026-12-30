package ac.grim.grimac.checks.impl.breaking;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.api.storage.verbose.VerboseBuf;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockBreak;
import ac.grim.grimac.utils.data.packetentity.PacketEntitySelf;
import ac.grim.grimac.utils.latency.CompensatedCameraEntity;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.math.TrigHandler;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.util.Vector3i;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.mockito.Mockito.*;

class RotationBreakTest {
    private static PacketEventsAPI<?> previousApi;

    @BeforeAll
    static void enableMappings() {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
        when(api.getServerManager()).thenReturn(server);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        when(server.getVersion()).thenReturn(ServerVersion.V_26_3);
        PacketEvents.setAPI(api);
        VerboseCodecs.ensureRegistered();
    }

    @AfterAll
    static void restoreApi() {
        PacketEvents.setAPI(previousApi);
    }

    private static void set(Class<?> type, Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    // Digs a block two in front while looking straight ahead, this far next to it by the last movement they sent
    private static RotationBreak dig(ClientVersion version, double nextToIt) throws ReflectiveOperationException {
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(version);
        when(player.isPointThree()).thenCallRealMethod();
        when(player.getMovementThreshold()).thenCallRealMethod();
        when(player.getPossibleEyeHeights()).thenReturn(new double[]{1.62, 1.27, 0.4});
        CompensatedCameraEntity camera = mock(CompensatedCameraEntity.class);
        when(camera.isSelf()).thenReturn(true);
        CompensatedEntities entities = mock(CompensatedEntities.class);
        entities.self = mock(PacketEntitySelf.class);
        when(entities.self.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE)).thenReturn(4.5);
        set(GrimPlayer.class, player, "cameraEntity", camera);
        set(GrimPlayer.class, player, "compensatedEntities", entities);
        set(GrimPlayer.class, player, "trigHandler", new TrigHandler(player));
        player.x = -nextToIt;

        RotationBreak check = mock(RotationBreak.class, CALLS_REAL_METHODS);
        set(GrimProcessor.class, check, "player", player);
        set(Check.class, check, "verbose", new VerboseBuf());
        doReturn(true).when(check).flag(any(Verbose.Writer.class));
        check.onPostFlyingBlockBreak(new BlockBreak(player, new Vector3i(0, 1, 2), BlockFace.NORTH, 2, DiggingAction.START_DIGGING, 0, mock(WrappedBlockState.class)));
        return check;
    }

    @Test
    void oldClientsCanBeCloserThanTheySent() throws ReflectiveOperationException {
        verify(dig(ClientVersion.V_1_18, 0.02), never()).flag(any(Verbose.Writer.class));
        verify(dig(ClientVersion.V_1_18, 0.04)).flag(any(Verbose.Writer.class));
    }

    @Test
    void newClientsSendEveryMovement() throws ReflectiveOperationException {
        verify(dig(ClientVersion.V_1_18_2, 0.02)).flag(any(Verbose.Writer.class));
    }
}
