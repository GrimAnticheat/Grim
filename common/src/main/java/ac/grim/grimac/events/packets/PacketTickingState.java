package ac.grim.grimac.events.packets;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PacketSendListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTickingState;
import org.jetbrains.annotations.NotNull;

public class PacketTickingState extends GrimProcessor implements PacketSendListener {

    public PacketTickingState(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPacketSend(final @NotNull PacketSendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.TICKING_STATE) return;
        // Tick rates came in 1.20.3, an older client doesn't get this and keeps ticking at 20 a second
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_20_3)) return;

        WrapperPlayServerTickingState packet = new WrapperPlayServerTickingState(event);
        final boolean normal = !packet.isFrozen() && packet.getTickRate() >= 20f;
        final int state = player.clientTickRate.sent(normal, System.nanoTime());

        player.sendTransaction();
        player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(),
                () -> player.clientTickRate.confirmed(state, normal, System.nanoTime()));
    }
}
