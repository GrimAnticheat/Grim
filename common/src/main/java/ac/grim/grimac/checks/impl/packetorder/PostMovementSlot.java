package ac.grim.grimac.checks.impl.packetorder;

import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "PostMovementSlot", stableKey = "grim.packetorder.post_movement_slot", description = "Changed held item slot after moving in the same tick")
public class PostMovementSlot extends PostMovementCheck {
    public PostMovementSlot(final GrimPlayer player) {
        super(player);
    }

    @Override
    public boolean isApplicable() {
        return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_8);
    }

    @Override
    protected boolean matches(@NotNull PacketReceiveEvent event) {
        return event.getPacketType() == PacketType.Play.Client.HELD_ITEM_CHANGE;
    }
}
