package ac.grim.grimac.checks.impl.packetorder;

import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "PostMovementAttack", stableKey = "grim.packetorder.post_movement_attack", description = "Attacked after moving in the same tick")
public class PostMovementAttack extends PostMovementCheck {
    public PostMovementAttack(final GrimPlayer player) {
        super(player);
    }

    @Override
    protected boolean matches(@NotNull PacketReceiveEvent event) {
        return AttackPackets.isAttack(event);
    }
}
