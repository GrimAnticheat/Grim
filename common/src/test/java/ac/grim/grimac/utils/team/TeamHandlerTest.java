package ac.grim.grimac.utils.team;

import ac.grim.grimac.manager.CheckManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.latency.LatencyUtils;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.CollisionRule;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.NameTagVisibility;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.OptionData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.ScoreBoardTeamInfo;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.TeamMode;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TeamHandlerTest {
    private static final String SELF = "Self";
    private static final String OTHER = "Other";
    private static final UUID OTHER_UUID = new UUID(0, 1);

    private PacketEventsAPI<?> previousApi;
    private GrimPlayer player;
    private TeamHandler teams;
    private int nextEntityId = 1;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
        when(api.getServerManager()).thenReturn(server);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        when(server.getVersion()).thenReturn(ServerVersion.V_1_21_4);
        PacketEvents.setAPI(api);

        User user = mock(User.class);
        when(user.getName()).thenReturn(SELF);
        when(user.getClientVersion()).thenReturn(ClientVersion.V_1_21_4);
        CheckManager checkManager = mock(CheckManager.class);

        player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_21_4);
        set("user", user);
        set("checkManager", checkManager);
        set("lastTransactionSent", new AtomicInteger());
        set("lastTransactionReceived", new AtomicInteger());
        set("latencyUtils", new LatencyUtils(player));
        set("compensatedEntities", new CompensatedEntities(player));

        teams = new TeamHandler(player);
        when(checkManager.get(TeamHandler.class)).thenReturn(teams);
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

    private void send(String team, TeamMode mode, CollisionRule rule, String... members) {
        ScoreBoardTeamInfo info = rule == null ? null : new ScoreBoardTeamInfo(Component.empty(), Component.empty(), Component.empty(),
                NameTagVisibility.ALWAYS, rule, NamedTextColor.WHITE, OptionData.NONE);
        PacketWrapper<?> wrapper = new WrapperPlayServerTeams(team, mode, info, List.of(members));
        PacketSendEvent event = mock(PacketSendEvent.class);
        when(event.getUser()).thenReturn(player.user);
        when(event.getServerVersion()).thenReturn(ServerVersion.V_1_21_4);
        when(event.getPacketType()).thenReturn(PacketType.Play.Server.TEAMS);
        doReturn(wrapper).when(event).getLastUsedWrapper();
        teams.onPreViaPacketSend(event);
    }

    private void create(String team, CollisionRule rule, String... members) {
        send(team, TeamMode.CREATE, rule, members);
    }

    private void remove(String team) {
        send(team, TeamMode.REMOVE, null);
    }

    private void list(String name, UUID uuid) {
        player.compensatedEntities.profiles.put(uuid, new UserProfile(uuid, name));
    }

    private PacketEntity spawn(EntityType type, UUID uuid) {
        return player.compensatedEntities.addEntity(nextEntityId++, uuid, type, new Vector3d(0, 0, 0), 0, 0);
    }

    private PacketEntity listAndSpawnOther() {
        list(OTHER, OTHER_UUID);
        return spawn(EntityTypes.PLAYER, OTHER_UUID);
    }

    private boolean canPush(PacketEntity entity) {
        return EntityPredicates.canBePushedBy(teams.getEntityTeam(entity), teams.getPlayerTeam());
    }

    @Test
    void removingATeamFreesItsPlayers() {
        PacketEntity other = listAndSpawnOther();
        assertTrue(canPush(other));

        create("a", CollisionRule.NEVER, OTHER);
        assertFalse(canPush(other));

        remove("a");
        assertTrue(canPush(other));
    }

    @Test
    void removingATeamFreesItsEntities() {
        UUID uuid = new UUID(0, 2);
        PacketEntity cow = spawn(EntityTypes.COW, uuid);
        create("a", CollisionRule.NEVER, uuid.toString());
        assertFalse(canPush(cow));

        remove("a");
        assertTrue(canPush(cow));
    }

    @Test
    void removingATeamFreesThePlayerThemself() {
        PacketEntity other = listAndSpawnOther();
        create("a", CollisionRule.NEVER, SELF);
        assertFalse(canPush(other));

        remove("a");
        assertTrue(canPush(other));
        assertNull(teams.getPlayerTeam());
    }

    @Test
    void leavingATeam() {
        PacketEntity other = listAndSpawnOther();
        create("a", CollisionRule.NEVER, OTHER, SELF);

        send("a", TeamMode.REMOVE_ENTITIES, null, SELF);
        assertNull(teams.getPlayerTeam());
        assertFalse(canPush(other));

        send("a", TeamMode.REMOVE_ENTITIES, null, OTHER);
        assertTrue(canPush(other));
    }

    @Test
    void theOldTeamDoesNotMatterAfterSwitching() {
        PacketEntity other = listAndSpawnOther();
        create("a", CollisionRule.ALWAYS, OTHER, SELF);
        create("b", CollisionRule.NEVER);
        send("b", TeamMode.ADD_ENTITIES, null, OTHER, SELF);
        assertFalse(canPush(other));

        send("a", TeamMode.REMOVE_ENTITIES, null, OTHER, SELF);
        assertFalse(canPush(other));
        assertEquals("b", teams.getPlayerTeam().name);

        remove("a");
        assertFalse(canPush(other));
        assertEquals("b", teams.getPlayerTeam().name);

        remove("b");
        assertTrue(canPush(other));
    }

    @Test
    void addingATeamAgainAfterRemovingIt() {
        PacketEntity other = listAndSpawnOther();
        create("a", CollisionRule.NEVER, OTHER);
        remove("a");
        create("a", CollisionRule.NEVER);
        assertTrue(canPush(other));

        send("a", TeamMode.ADD_ENTITIES, null, OTHER);
        assertFalse(canPush(other));
    }

    @Test
    void addingATeamThatExistsKeepsItsPlayers() {
        PacketEntity other = listAndSpawnOther();
        create("a", CollisionRule.ALWAYS, OTHER);
        create("a", CollisionRule.NEVER);
        assertFalse(canPush(other));

        remove("a");
        assertTrue(canPush(other));
    }

    @Test
    void updatingTheCollisionRule() {
        PacketEntity other = listAndSpawnOther();
        create("a", CollisionRule.NEVER, OTHER);
        send("a", TeamMode.UPDATE, CollisionRule.ALWAYS);
        assertTrue(canPush(other));
    }

    @Test
    void teamSentBeforeThePlayerIsListed() {
        create("a", CollisionRule.NEVER, OTHER);
        PacketEntity other = listAndSpawnOther();
        assertFalse(canPush(other));

        remove("a");
        assertTrue(canPush(other));
    }

    @Test
    void unlistingASpawnedPlayerKeepsTheirTeam() {
        PacketEntity other = listAndSpawnOther();
        player.compensatedEntities.profiles.remove(OTHER_UUID);
        create("a", CollisionRule.NEVER, OTHER);
        assertFalse(canPush(other));

        remove("a");
        assertTrue(canPush(other));
    }

    @Test
    void rejoiningKeepsTheTeamOfThatName() {
        listAndSpawnOther();
        create("a", CollisionRule.NEVER, OTHER);
        player.compensatedEntities.profiles.remove(OTHER_UUID);
        player.compensatedEntities.removeEntity(1);

        assertFalse(canPush(listAndSpawnOther()));

        // The same account with another name isn't in the team
        list("Renamed", OTHER_UUID);
        assertTrue(canPush(spawn(EntityTypes.PLAYER, OTHER_UUID)));

        remove("a");
        assertTrue(canPush(listAndSpawnOther()));
    }

    @Test
    void ownTeamRules() {
        PacketEntity other = listAndSpawnOther();
        create("a", CollisionRule.PUSH_OWN_TEAM, OTHER, SELF);
        assertFalse(canPush(other));

        send("a", TeamMode.REMOVE_ENTITIES, null, SELF);
        assertTrue(canPush(other));
    }
}
