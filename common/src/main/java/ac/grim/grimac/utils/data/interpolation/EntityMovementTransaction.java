package ac.grim.grimac.utils.data.interpolation;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityTrackXRot;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class EntityMovementTransaction implements Runnable {

    private final GrimPlayer player;
    private final int entityId;
    private final PositionPath path;
    private final Float yaw;
    private final Float pitch;
    private final boolean relative;
    private final boolean hasPos;
    private final double x, y, z;
    private final boolean positionSync;
    private final int transaction;
    // when the server sent this update: the client can't have applied it any earlier
    private final long sentNanos;
    private boolean started;
    private PacketEntity receiver;

    @Override
    public void run() {
        if (started) {
            if (receiver != null) receiver.onSecondTransaction(transaction);
            return;
        }

        started = true;
        receiver = player.compensatedEntities.getEntity(entityId);
        if (receiver == null) {
            return;
        }

        if (receiver instanceof PacketEntityTrackXRot rotation && yaw != null) {
            rotation.packetYaw = yaw;
            rotation.steps = receiver.isBoat && player.getClientVersion().isOlderThan(ClientVersion.V_1_21_2) ? 10 : 3;
        }

        receiver.pendingUpdateSentNanos = sentNanos;
        receiver.onFirstTransaction(relative, hasPos, x, y, z, yaw, pitch, player, path, positionSync, transaction);
    }
}
