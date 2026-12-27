package ac.grim.grimac.checks.impl.badpackets;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "BadPacketsL", stableKey = "grim.badpackets.invalid_dig", description = "Sent impossible dig packet")
public class BadPacketsL extends Check implements PreViaPacketReceiveListener {
    private static final Verbose V =
            Verbose.of("pos={mcpos}, face={sint}, sequence={sint}, action={digging_lower}");

    public BadPacketsL(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.PLAYER_DIGGING) return;
        final WrapperPlayClientPlayerDigging packet = new WrapperPlayClientPlayerDigging(event);

        DiggingAction action = packet.getAction();

        if (action == DiggingAction.START_DIGGING
                || action == DiggingAction.FINISHED_DIGGING
                || action == DiggingAction.CANCELLED_DIGGING)
            return;

        int face = packet.getBlockFaceId();
        final Vector3i pos = packet.getBlockPosition();
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        int sequence = packet.getSequence();

        if (!isValidFace(action, packet.getBlockFaceId())
                || action != DiggingAction.CHANGE_DESTROY_DIRECTION && (x != 0 || y != 0 || z != 0)
                || sequence != 0
        ) {
            var buf = V.write(verbose())
                    .mcPos(x, y, z)
                    .sint(face)
                    .sint(sequence)
                    .uint(VerboseCodecs.enumId(action));
            if (flag(buf) && shouldModifyPackets() && canCancel(action)) {
                event.setCancelled(true);
                player.onPacketCancel();
            }
        }
    }

    @Contract(pure = true)
    private boolean isValidFace(@NotNull DiggingAction action, int face) {
        // CHANGE_DESTROY_DIRECTION can use any valid face
        if (action == DiggingAction.CHANGE_DESTROY_DIRECTION) {
            return face >= 0 && face <= 5;
        }

        // 1.8 and above clients always send digging packets that aren't used for digging at 0, 0, 0, face 0
        // 1.7 and below clients do the same, except use face 255 for RELEASE_USE_ITEM.
        final boolean useLegacyFace = player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_7_10)
                && action == DiggingAction.RELEASE_USE_ITEM;
        return face == (useLegacyFace ? 255 : 0);
    }
}
