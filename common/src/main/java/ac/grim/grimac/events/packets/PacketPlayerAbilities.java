package ac.grim.grimac.events.packets;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.checks.type.PreViaPacketSendListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerAbilities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerAbilities;
import org.jetbrains.annotations.NotNull;

// The client can send ability packets out of order due to Mojang's excellent netcode design.
// We must delay the second ability packet until the tick after the first is received
// Else the player will fly for a tick, and we won't know about it, which is bad.
public class PacketPlayerAbilities extends GrimProcessor implements PreViaPacketReceiveListener, PreViaPacketSendListener {

    private boolean lastSentPlayerCanFly = false;
    private int maxFlyingPing = 1000;

    public PacketPlayerAbilities(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_ABILITIES) {
            WrapperPlayClientPlayerAbilities abilities = new WrapperPlayClientPlayerAbilities(event);
            player.isFlying = abilities.isFlying() && player.canFly;
        }
    }

    @Override
    public void onPreViaPacketSend(@NotNull PacketSendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.PLAYER_ABILITIES) return;

        WrapperPlayServerPlayerAbilities abilities = new WrapperPlayServerPlayerAbilities(event);
        player.sendTransaction();

        int transaction = player.lastTransactionSent.get();

        if (lastSentPlayerCanFly && !abilities.isFlightAllowed()) {
            if (maxFlyingPing != -1) {
                player.runNettyTaskInMs(() -> {
                    if (player.lastTransactionReceived.get() < transaction) {
                        player.getSetbackTeleportUtil().executeViolationSetback();
                    }
                }, maxFlyingPing);
            }
        }

        lastSentPlayerCanFly = abilities.isFlightAllowed();

        player.latencyUtils.addRealTimeTask(transaction, () -> {
            player.canFly = abilities.isFlightAllowed();
            player.isFlying = abilities.isFlying();
        });
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        maxFlyingPing = config.getIntElse("max-ping-out-of-flying", 1000);
    }

}
