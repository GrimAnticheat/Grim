package ac.grim.grimac.checks.impl.badpackets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.api.storage.verbose.VerboseBuf;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.events.packets.PacketPlayerRespawn;
import ac.grim.grimac.manager.CheckManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.PlayerDataManager;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.Difficulty;
import com.github.retrooper.packetevents.protocol.world.dimension.DimensionTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerJoinGame;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BadPacketsHTest {
    private final User user = mock(User.class);
    private final GrimPlayer player = mock(GrimPlayer.class);
    private PacketEventsAPI<?> previousApi;
    private Map<User, GrimPlayer> players;
    private BadPacketsH check;

    @BeforeEach
    @SuppressWarnings("unchecked")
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
        Field map = PlayerDataManager.class.getDeclaredField("playerDataMap");
        map.setAccessible(true);
        players = (Map<User, GrimPlayer>) map.get(GrimAPI.INSTANCE.getPlayerDataManager());
        players.put(user, player);

        check = mock(BadPacketsH.class, CALLS_REAL_METHODS);
        set(Check.class, check, "verbose", new VerboseBuf());
        doReturn(true).when(check).flag(any(Verbose.Writer.class));
        doReturn(true).when(check).shouldModifyPackets();
        CheckManager manager = mock(CheckManager.class);
        when(manager.get(BadPacketsH.class)).thenReturn(check);
        set(GrimPlayer.class, player, "checkManager", manager);
        set(GrimPlayer.class, player, "packetStateData", new PacketStateData());
        set(GrimPlayer.class, player, "compensatedWorld", mock(CompensatedWorld.class));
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

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void login(ClientVersion client) {
        when(player.getClientVersion()).thenReturn(client);
        PacketWrapper joinGame = new WrapperPlayServerJoinGame(
                1, false, GameMode.SURVIVAL, null, List.of("minecraft:overworld"), null, DimensionTypes.OVERWORLD,
                Difficulty.NORMAL, "minecraft:overworld", 0, 20, 10, 10, false, true, false, false, null, null);
        PacketSendEvent event = mock(PacketSendEvent.class);
        when(event.getUser()).thenReturn(user);
        when(event.getServerVersion()).thenReturn(ServerVersion.V_26_3);
        when(event.getPacketType()).thenReturn(PacketType.Play.Server.JOIN_GAME);
        when(event.getLastUsedWrapper()).thenReturn(joinGame);
        new PacketPlayerRespawn().onPacketSend(event);
    }

    @ParameterizedTest
    @EnumSource(value = ClientVersion.class, names = {"V_1_19", "V_1_20_2", "V_1_21_4", "V_26_3"})
    void everyLoginRestartsTheSequence(ClientVersion client) {
        login(client);
        for (int sequence = 1; sequence <= 6; sequence++) assertFalse(check.shouldCancel(sequence));

        login(client);
        assertFalse(check.shouldCancel(1));
        assertFalse(check.shouldCancel(2));
        assertTrue(check.shouldCancel(7), "a skipped sequence must still flag after a login");
    }
}
