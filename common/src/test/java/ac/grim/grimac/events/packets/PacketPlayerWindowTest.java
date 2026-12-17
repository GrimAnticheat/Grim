package ac.grim.grimac.events.packets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.PlayerDataManager;
import ac.grim.grimac.utils.inventory.InventoryDesyncStatus;
import ac.grim.grimac.utils.latency.LatencyUtils;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenWindow;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateHealth;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

class PacketPlayerWindowTest {
    private static PacketEventsAPI<?> previousApi;
    private static PacketEventsAPI<?> api;

    private final User user = mock(User.class);
    private final GrimPlayer player = mock(GrimPlayer.class);
    private final LatencyUtils latencyUtils = mock(LatencyUtils.class);
    private Map<User, GrimPlayer> players;
    private PacketPlayerWindow listener;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void installApi() {
        previousApi = PacketEvents.getAPI();
        api = mock(PacketEventsAPI.class);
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
    @SuppressWarnings("unchecked")
    void setUp() throws ReflectiveOperationException {
        when(user.getClientVersion()).thenReturn(ClientVersion.V_1_21_11);
        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_21_11);
        setField(GrimPlayer.class, player, "lastTransactionSent", new AtomicInteger(0));
        setField(GrimPlayer.class, player, "latencyUtils", latencyUtils);
        player.hasInventoryOpen = false;
        player.inventoryDesyncStatus = InventoryDesyncStatus.NOT_DESYNCED;

        Field map = PlayerDataManager.class.getDeclaredField("playerDataMap");
        map.setAccessible(true);
        players = (Map<User, GrimPlayer>) map.get(GrimAPI.INSTANCE.getPlayerDataManager());
        players.put(user, player);
        listener = new PacketPlayerWindow();
    }

    @AfterEach
    void tearDown() {
        if (players != null) players.remove(user);
    }

    private static void setField(Class<?> type, Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private PacketReceiveEvent receive(PacketType.Play.Client type) {
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        when(event.getUser()).thenReturn(user);
        when(event.getPacketType()).thenReturn(type);
        when(event.isCancelled()).thenReturn(false);
        return event;
    }

    private PacketSendEvent send(PacketType.Play.Server type) {
        PacketSendEvent event = mock(PacketSendEvent.class);
        when(event.getUser()).thenReturn(user);
        when(event.getPacketType()).thenReturn(type);
        when(event.getLastUsedWrapper()).thenCallRealMethod();
        doCallRealMethod().when(event).setLastUsedWrapper(any());
        return event;
    }

    private Runnable scheduledTask() {
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(latencyUtils, atLeastOnce()).addRealTimeTask(anyInt(), task.capture());
        return task.getValue();
    }

    @Test
    void clickWindowOpensAndCloseWindowCloses() {
        listener.onPacketReceive(receive(PacketType.Play.Client.CLICK_WINDOW));
        assertTrue(player.hasInventoryOpen);

        listener.onPacketReceive(receive(PacketType.Play.Client.CLOSE_WINDOW));
        assertFalse(player.hasInventoryOpen);
        assertEquals(InventoryDesyncStatus.NOT_DESYNCED, player.inventoryDesyncStatus);
    }

    @Test
    void serverOpenWindowOpensAfterTransaction() {
        PacketSendEvent event = send(PacketType.Play.Server.OPEN_WINDOW);
        event.setLastUsedWrapper(new WrapperPlayServerOpenWindow(1, 0, Component.empty()));

        listener.onPacketSend(event);
        assertFalse(player.hasInventoryOpen);
        scheduledTask().run();

        assertTrue(player.hasInventoryOpen);
    }

    @Test
    void serverCloseWindowClosesAfterTransaction() {
        player.hasInventoryOpen = true;

        listener.onPacketSend(send(PacketType.Play.Server.CLOSE_WINDOW));
        assertTrue(player.hasInventoryOpen);
        scheduledTask().run();

        assertFalse(player.hasInventoryOpen);
    }

    @Test
    void respawnClosesInventoryAfterTransaction() {
        player.hasInventoryOpen = true;

        listener.onPacketSend(send(PacketType.Play.Server.RESPAWN));
        assertTrue(player.hasInventoryOpen);
        scheduledTask().run();

        assertFalse(player.hasInventoryOpen);
    }

    @Test
    void deathClosesInventory() {
        player.hasInventoryOpen = true;
        PacketSendEvent event = send(PacketType.Play.Server.UPDATE_HEALTH);
        event.setLastUsedWrapper(new WrapperPlayServerUpdateHealth(0f, 20, 5f));

        listener.onPacketSend(event);

        assertFalse(player.hasInventoryOpen);
    }
}