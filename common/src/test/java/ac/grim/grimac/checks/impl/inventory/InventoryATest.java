package ac.grim.grimac.checks.impl.inventory;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.manager.SetbackTeleportUtil;
import ac.grim.grimac.manager.config.BaseConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class InventoryATest {
    private static final int TARGET_ID = 42;
    private static PacketEventsAPI<?> previousApi;

    private GrimPlayer player;
    private InventoryA check;

    @BeforeAll
    static void installApi() {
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
    void setUp() throws ReflectiveOperationException {
        player = mock(GrimPlayer.class);
        SetbackTeleportUtil setback = mock(SetbackTeleportUtil.class);
        when(setback.shouldBlockMovement()).thenReturn(false);
        when(player.getSetbackTeleportUtil()).thenReturn(setback);

        check = spy(newCheck(InventoryA::new));
        check.setEnabled(true);
        doReturn(true).when(check).flag();
        doNothing().when(check).closeInventory();
    }

    private <T> T newCheck(Function<GrimPlayer, T> constructor) throws ReflectiveOperationException {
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

    private com.github.retrooper.packetevents.protocol.player.User eventUser() {
        com.github.retrooper.packetevents.protocol.player.User user = mock(com.github.retrooper.packetevents.protocol.player.User.class);
        when(user.getClientVersion()).thenReturn(com.github.retrooper.packetevents.protocol.player.ClientVersion.V_1_21_11);
        return user;
    }

    private PacketReceiveEvent interactAttack() {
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
        return event;
    }

    private PacketReceiveEvent dedicatedAttack() {
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        com.github.retrooper.packetevents.protocol.player.User user = eventUser();
        when(event.getUser()).thenReturn(user);
        when(event.getServerVersion()).thenReturn(ServerVersion.V_26_3);
        when(event.getConnectionState()).thenReturn(com.github.retrooper.packetevents.protocol.ConnectionState.PLAY);
        when(event.getPacketType()).thenReturn(PacketType.Play.Client.ATTACK);
        when(event.getLastUsedWrapper()).thenCallRealMethod();
        doCallRealMethod().when(event).setLastUsedWrapper(any());
        doCallRealMethod().when(event).setCancelled(anyBoolean());
        when(event.isCancelled()).thenCallRealMethod();
        event.setLastUsedWrapper(new WrapperPlayClientAttack(TARGET_ID));
        return event;
    }

    @Test
    void flagsInteractEntityAttackWhileInventoryOpen() {
        player.hasInventoryOpen = true;
        PacketReceiveEvent event = interactAttack();

        check.onPacketReceive(event);

        verify(check, times(1)).flag();
        verify(check, times(1)).closeInventory();
        assertTrue(event.isCancelled());
        verify(player).onPacketCancel();
    }

    @Test
    void flagsDedicatedAttackPacketWhileInventoryOpen() {
        player.hasInventoryOpen = true;
        PacketReceiveEvent event = dedicatedAttack();

        check.onPacketReceive(event);

        verify(check, times(1)).flag();
        verify(check, times(1)).closeInventory();
        assertTrue(event.isCancelled());
    }

    @Test
    void doesNotFlagAttackWithClosedInventory() {
        player.hasInventoryOpen = false;

        check.onPacketReceive(interactAttack());

        verify(check, never()).flag();
        verify(check, never()).closeInventory();
        verify(check, times(1)).reward();
    }

    @Test
    void nonAttackInteractionIsIgnored() {
        player.hasInventoryOpen = true;
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        com.github.retrooper.packetevents.protocol.player.User user = eventUser();
        when(event.getUser()).thenReturn(user);
        when(event.getServerVersion()).thenReturn(ServerVersion.V_26_3);
        when(event.getConnectionState()).thenReturn(com.github.retrooper.packetevents.protocol.ConnectionState.PLAY);
        when(event.getPacketType()).thenReturn(PacketType.Play.Client.INTERACT_ENTITY);
        when(event.getLastUsedWrapper()).thenCallRealMethod();
        doCallRealMethod().when(event).setLastUsedWrapper(any());
        event.setLastUsedWrapper(new WrapperPlayClientInteractEntity(
                TARGET_ID,
                WrapperPlayClientInteractEntity.InteractAction.INTERACT,
                InteractionHand.MAIN_HAND,
                Optional.empty(),
                Optional.empty()
        ));

        check.onPacketReceive(event);

        verify(check, never()).flag();
        assertFalse(event.isCancelled());
    }

    @Test
    void noModifyPermissionKeepsThePacketButStillFlags() {
        player.hasInventoryOpen = true;
        check.setEnabled(false); // shouldModifyPackets() is false
        PacketReceiveEvent event = interactAttack();

        check.onPacketReceive(event);

        verify(check, times(1)).flag();
        verify(check, times(1)).closeInventory();
        assertFalse(event.isCancelled());
    }
}