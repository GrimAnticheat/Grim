package ac.grim.grimac.events.packets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import org.jetbrains.annotations.NotNull;

public class PreViaCheckManagerListener extends PacketListenerAbstract {

    public PreViaCheckManagerListener() {
        super(PacketListenerPriority.LOW);
    }

    static boolean isSpeedFromVia(WrapperPlayServerUpdateAttributes.Property property) {
        return property.getAttribute() == Attributes.MOVEMENT_SPEED && property.getValue() == 0.1; // 0.1F if it's from the server
    }

    @Override
    public boolean isPreVia() {
        return true;
    }

    @Override
    public void onPacketReceive(final @NotNull PacketReceiveEvent event) {
        // Allow checks to listen to configuration packets
        if (event.getConnectionState() == ConnectionState.CONFIGURATION) {
            final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;

            if (CheckManagerListener.isNonVanillaPluginMessage(event)) return; // we don't care about this packet

            player.checkManager.onPreViaPacketReceive(event);
        }

        if (event.getConnectionState() != ConnectionState.PLAY) return;
        final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
        if (player == null) return;

        if (CheckManagerListener.isNonVanillaPluginMessage(event)) return; // we don't care about this packet

        player.checkManager.onPreViaPacketReceive(event);
    }

    @Override
    public void onPacketSend(final @NotNull PacketSendEvent event) {
        // Allow checks to listen to configuration packets
        if (event.getConnectionState() == ConnectionState.CONFIGURATION) {
            final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;
            player.checkManager.onPreViaPacketSend(event);
        }

        if (event.getConnectionState() != ConnectionState.PLAY) return;
        final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
        if (player == null) return;

        final PacketTypeCommon packetType = event.getPacketType();
        if (packetType == PacketType.Play.Server.OPEN_WINDOW || packetType == PacketType.Play.Server.OPEN_HORSE_WINDOW) {
            player.sendTransaction();
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> player.serverOpenedInventoryThisTick = true);
        }

        // ViaVersion sends 1.21+ clients on older servers their movement speed after a respawn, and when their Soul Speed changes.
        // There's no sprinting and no effect in that one
        if (packetType == PacketType.Play.Server.UPDATE_ATTRIBUTES && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21)
                && PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_21)) {
            final WrapperPlayServerUpdateAttributes attributes = new WrapperPlayServerUpdateAttributes(event);
            if (attributes.getEntityId() == player.entityID && attributes.getProperties().stream().anyMatch(PreViaCheckManagerListener::isSpeedFromVia)) {
                player.sendTransaction();
                player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> player.compensatedEntities.updateAttributes(player.entityID, attributes.getProperties()));
            }
        }

        if (packetType == PacketType.Play.Server.BUNDLE) {
            player.packetStateData.sendingBundlePacket = !player.packetStateData.sendingBundlePacket;
        }

        player.checkManager.onPreViaPacketSend(event);
    }
}
