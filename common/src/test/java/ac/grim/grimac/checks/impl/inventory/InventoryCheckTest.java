package ac.grim.grimac.checks.impl.inventory;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.type.InventoryCheck;
import ac.grim.grimac.manager.config.BaseConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.latency.CompensatedInventory;
import ac.grim.grimac.utils.latency.LatencyUtils;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCloseWindow;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class InventoryCheckTest {
    private static PacketEventsAPI<?> previousApi;

    private GrimPlayer player;
    private User user;
    private CompensatedInventory inventory;
    private LatencyUtils latencyUtils;
    private AtomicInteger lastTransactionSent;

    @BeforeAll
    static void installApi() {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getServerManager()).thenReturn(server);
        when(server.getVersion()).thenReturn(ServerVersion.V_26_3);
        when(api.getProtocolManager()).thenReturn(mock(ProtocolManager.class));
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
        user = mock(User.class);
        inventory = mock(CompensatedInventory.class);
        inventory.openWindowID = 3;
        latencyUtils = mock(LatencyUtils.class);
        lastTransactionSent = new AtomicInteger(7);
        setField("user", user);
        setField("inventory", inventory);
        setField("latencyUtils", latencyUtils);
        setField("lastTransactionSent", lastTransactionSent);
    }

    private void setField(String name, Object value) throws ReflectiveOperationException {
        Field field = GrimPlayer.class.getField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    private InventoryA newCheck() throws ReflectiveOperationException {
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
            return new InventoryA(player);
        } finally {
            field.set(manager, previous);
        }
    }

    private static long closeTransaction(InventoryCheck check) throws ReflectiveOperationException {
        Field field = InventoryCheck.class.getDeclaredField("closeTransaction");
        field.setAccessible(true);
        return field.getLong(check);
    }

    @Test
    void closeInventorySendsCloseAndClearsOnTransactionAck() throws ReflectiveOperationException {
        InventoryA check = newCheck();
        check.setEnabled(true);

        check.closeInventory();

        verify(user).writePacket(any(WrapperPlayServerCloseWindow.class));
        verify(user).flushPackets();
        verify(player).sendTransaction();
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(latencyUtils).addRealTimeTask(eq(7), task.capture());
        assertEquals(7, closeTransaction(check));

        task.getValue().run();

        assertEquals(Long.MAX_VALUE, closeTransaction(check));
    }

    @Test
    void closeInventoryDoesNothingWithoutPacketModifyPermission() throws ReflectiveOperationException {
        InventoryA check = newCheck();
        check.setEnabled(false);

        check.closeInventory();

        verify(user, never()).writePacket(any(WrapperPlayServerCloseWindow.class));
        verify(user, never()).flushPackets();
        verify(player, never()).sendTransaction();
        verify(latencyUtils, never()).addRealTimeTask(anyInt(), any());
    }

    @Test
    void clickWindowIsCancelledWhileInventoryCloseIsPending() throws ReflectiveOperationException {
        InventoryA check = newCheck();
        check.setEnabled(true);
        Field field = InventoryCheck.class.getDeclaredField("closeTransaction");
        field.setAccessible(true);
        field.setLong(check, 5);

        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        when(event.getPacketType()).thenReturn(PacketType.Play.Client.CLICK_WINDOW);
        doCallRealMethod().when(event).setCancelled(anyBoolean());
        when(event.isCancelled()).thenCallRealMethod();

        check.onPacketReceive(event);

        assertTrue(event.isCancelled());
        verify(player).onPacketCancel();
        assertTrue(inventory.needResend);
    }

    @Test
    void clickWindowIsAllowedWhenNothingIsClosing() throws ReflectiveOperationException {
        InventoryA check = newCheck();
        check.setEnabled(true);

        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        when(event.getPacketType()).thenReturn(PacketType.Play.Client.CLICK_WINDOW);
        doCallRealMethod().when(event).setCancelled(anyBoolean());
        when(event.isCancelled()).thenCallRealMethod();

        check.onPacketReceive(event);

        assertFalse(event.isCancelled());
        assertFalse(inventory.needResend);
    }
}