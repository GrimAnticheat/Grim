package ac.grim.grimac.checks.impl.badpackets;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.RotationData;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "BadPacketsE", stableKey = "grim.badpackets.invalid_position", description = "Sent too many movement packets without updating position")
public class BadPacketsE extends Check implements PreViaPacketReceiveListener {
    private static final Verbose V = Verbose.of("ticks={uint}");

    private int noReminderTicks;
    private final byte maxNoReminderTicks = (byte) (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_8) ? 20 : 19);

    public BadPacketsE(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION ||
                event.getPacketType() == PacketType.Play.Client.PLAYER_POSITION) {
            noReminderTicks = 0;
        } else if (WrapperPlayClientPlayerFlying.isFlying(event.getPacketType()) && !isRotationResponse(event)) {
            if (++noReminderTicks > maxNoReminderTicks) {
                flag(V.write(verbose()).uint(noReminderTicks));
            }
        } else if (event.getPacketType() == PacketType.Play.Client.STEER_VEHICLE
                // 1.21.2+ clients only send their input when it changes
                || (player.supportsEndTickPreVia() && (player.inVehicle() || player.compensatedEntities.untrackedVehicle != null))) {
            noReminderTicks = 0; // Exempt vehicles
        }
    }

    // can't use lastPacketWasTeleport because it is set post-via
    private boolean isRotationResponse(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.PLAYER_ROTATION || player.pendingRotations.isEmpty()) {
            return false;
        }

        WrapperPlayClientPlayerFlying flying = new WrapperPlayClientPlayerFlying(event);
        RotationData data = player.getPendingRotation(flying);
        return data != null && data.allowRotation(flying.getLocation().getYaw(), flying.getLocation().getPitch());
    }

    public void handleRespawn() {
        noReminderTicks = 0;
    }
}
