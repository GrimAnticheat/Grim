package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.api.storage.verbose.VerboseBuf;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.GrimProcessor;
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
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity.InteractAction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Optional;

import static org.mockito.Mockito.*;

class MultiInteractTargetTest {
    private PacketEventsAPI<?> previousApi;
    private MultiInteractTarget check;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class, RETURNS_DEEP_STUBS);
        when(api.getServerManager().getVersion()).thenReturn(ServerVersion.V_26_3);
        PacketEvents.setAPI(api);
        GrimPlayer player = mock(GrimPlayer.class);
        CompensatedCameraEntity camera = mock(CompensatedCameraEntity.class);
        when(camera.isSelf()).thenReturn(true);
        when(player.getClientVersion()).thenReturn(ClientVersion.V_26_3);
        set(GrimPlayer.class, player, "cameraEntity", camera);
        set(GrimPlayer.class, player, "packetStateData", new PacketStateData());
        check = mock(MultiInteractTarget.class, CALLS_REAL_METHODS);
        set(GrimProcessor.class, check, "player", player);
        set(Check.class, check, "verbose", new VerboseBuf());
        set(MultiInteractTarget.class, check, "flags", new ArrayList<>());
        doReturn(true).when(check).flag(any(Verbose.Writer.class));
        doReturn(false).when(check).shouldModifyPackets();
    }

    @AfterEach
    void tearDown() {
        PacketEvents.setAPI(previousApi);
    }

    private static void set(Class<?> type, Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private void receive(PacketTypeCommon type, PacketWrapper<?> wrapper) {
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        when(event.getUser()).thenReturn(mock(User.class));
        when(event.getServerVersion()).thenReturn(ServerVersion.V_26_3);
        when(event.getPacketType()).thenReturn(type);
        when(event.getLastUsedWrapper()).thenCallRealMethod();
        doCallRealMethod().when(event).setLastUsedWrapper(any());
        event.setLastUsedWrapper(wrapper);
        check.onPacketReceive(event);
    }

    private void attack(int entity) {
        receive(PacketType.Play.Client.ATTACK, new WrapperPlayClientAttack(entity));
    }

    private void interact(int entity, boolean sneaking) {
        receive(PacketType.Play.Client.INTERACT_ENTITY, new WrapperPlayClientInteractEntity(entity, InteractAction.INTERACT,
                InteractionHand.MAIN_HAND, Optional.empty(), Optional.of(sneaking)));
    }

    private void tickEnd() {
        receive(PacketType.Play.Client.CLIENT_TICK_END, null);
    }

    @Test
    void attackingAndUsingOneEntityAfterSneakingChanged() {
        interact(7, false);
        tickEnd();
        // sneaks in between, then hits and right clicks it on one tick. The attack doesn't say it sneaks
        attack(7);
        interact(7, true);
        attack(7);
        verify(check, never()).flag(any(Verbose.Writer.class));
    }

    @Test
    void twoEntitiesOnOneTick() {
        attack(7);
        interact(8, false);
        verify(check).flag(any(Verbose.Writer.class));
    }

    @Test
    void sneakingChangesBetweenTwoInteractionsOfOneTick() {
        interact(7, false);
        attack(7);
        interact(7, true);
        verify(check).flag(any(Verbose.Writer.class));
    }
}
