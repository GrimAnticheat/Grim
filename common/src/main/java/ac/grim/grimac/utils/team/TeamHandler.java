package ac.grim.grimac.utils.team;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PreViaPacketSendListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;

// Reminder: Entities use UUIDs, players use name, for setting teams.
public class TeamHandler extends GrimProcessor implements PreViaPacketSendListener {

    private final Map<String, EntityTeam> entityTeams = new Object2ObjectOpenHashMap<>();
    private final Map<String, EntityTeam> entityToTeam = new Object2ObjectOpenHashMap<>();

    public TeamHandler(GrimPlayer player) {
        super(player);
    }

    public void addEntityToTeam(String entityTeamRepresentation, EntityTeam team) {
        entityToTeam.put(entityTeamRepresentation, team);
    }

    // They might be in another team already
    public void removeEntityFromTeam(String entityTeamRepresentation, EntityTeam team) {
        entityToTeam.remove(entityTeamRepresentation, team);
    }

    public void removeAllEntitiesFromTeam(EntityTeam team) {
        entityToTeam.values().removeIf(team::equals);
    }

    public @Nullable EntityTeam getPlayerTeam() {
        return entityToTeam.get(player.user.getName());
    }

    public @Nullable EntityTeam getEntityTeam(PacketEntity entity) {
        if (entity.profileName != null) return entityToTeam.get(entity.profileName);

        // TODO in what cases is UUID null in 1.9+?
        final UUID uuid = entity.getUuid();
        return uuid == null ? null : entityToTeam.get(uuid.toString());
    }

    @Override
    public void onPreViaPacketSend(@NotNull PacketSendEvent event) {
        if (event.getPacketType() == PacketType.Play.Server.TEAMS) {
            WrapperPlayServerTeams teams = new WrapperPlayServerTeams(event);
            final String teamName = teams.getTeamName();
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
                EntityTeam entityTeam = switch (teams.getTeamMode()) {
                    // The client keeps the team and its members if it already exists
                    case CREATE -> entityTeams.computeIfAbsent(teamName, name -> new EntityTeam(player, name));
                    case REMOVE -> entityTeams.remove(teamName);
                    default -> entityTeams.get(teamName);
                };

                if (entityTeam != null) {
                    entityTeam.update(teams);
                }
            });
        }
    }
}
