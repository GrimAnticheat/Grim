package ac.grim.grimac.checks.impl.packetorder;

import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "PostMovementUse", stableKey = "grim.packetorder.post_movement_use", description = "Used an item after moving in the same tick")
public class PostMovementUse extends PostMovementCheck {
    public PostMovementUse(final GrimPlayer player) {
        super(player);
    }

    @Override
    public boolean isApplicable() {
        return player.getClientVersion().isOlderThan(ClientVersion.V_1_17)
                || player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21);
    }

    @Override
    protected boolean matches(@NotNull PacketReceiveEvent event) {
        return event.getPacketType() == PacketType.Play.Client.USE_ITEM
                || event.getPacketType() == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT;
    }
}
