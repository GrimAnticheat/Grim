package ac.grim.grimac.utils.latency;

import ac.grim.grimac.manager.AttackCooldownHandler;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.PacketStateData;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class CompensatedInventoryTest {
    private PacketEventsAPI<?> previousApi;
    private GrimPlayer player;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
        when(api.getServerManager()).thenReturn(server);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        when(server.getVersion()).thenReturn(ServerVersion.V_26_3);
        PacketEvents.setAPI(api);

        player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(ClientVersion.V_26_3);
        set("lastTransactionSent", new AtomicInteger());
        set("lastTransactionReceived", new AtomicInteger());
        set("packetStateData", new PacketStateData());
        set("attackCooldown", mock(AttackCooldownHandler.class));
        set("latencyUtils", new LatencyUtils(player));
        set("inventory", new CompensatedInventory(player));
    }

    @AfterEach
    void tearDown() {
        PacketEvents.setAPI(previousApi);
    }

    private void set(String name, Object value) throws ReflectiveOperationException {
        Field field = GrimPlayer.class.getField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    private static ItemStack item(ItemType type) {
        return ItemStack.builder().type(type).amount(1).build();
    }

    // The whole player inventory, with whatever a mod put behind the 46 vanilla slots
    private void sendInventory(ItemStack... modSlots) {
        List<ItemStack> items = new ArrayList<>(Collections.nCopies(46, ItemStack.EMPTY));
        items.set(5, item(ItemTypes.DIAMOND_HELMET));
        items.set(36, item(ItemTypes.DIAMOND_PICKAXE));
        items.set(45, item(ItemTypes.SHIELD));
        Collections.addAll(items, modSlots);

        PacketSendEvent event = mock(PacketSendEvent.class);
        when(event.getUser()).thenReturn(mock(User.class));
        when(event.getConnectionState()).thenReturn(ConnectionState.PLAY);
        when(event.getServerVersion()).thenReturn(ServerVersion.V_26_3);
        when(event.getPacketType()).thenReturn(PacketType.Play.Server.WINDOW_ITEMS);
        when(event.getLastUsedWrapper()).thenCallRealMethod();
        doCallRealMethod().when(event).setLastUsedWrapper(any());
        event.setLastUsedWrapper(new WrapperPlayServerWindowItems(0, 1, items, null));
        player.inventory.onPacketSend(event);
    }

    private void assertVanillaSlotsTracked() {
        assertEquals(ItemTypes.DIAMOND_HELMET, player.inventory.getHelmet().getType());
        assertEquals(ItemTypes.DIAMOND_PICKAXE, player.inventory.getHeldItem().getType());
        assertEquals(ItemTypes.SHIELD, player.inventory.getOffHand().getType());
    }

    @Test
    void vanillaInventory() {
        sendInventory();
        assertVanillaSlotsTracked();
    }

    @Test
    void slotsAModAddedAreLeftAlone() {
        // Trinkets with its cape slot on, holding an elytra
        sendInventory(item(ItemTypes.ELYTRA));
        assertVanillaSlotsTracked();
    }
}
