package ac.grim.grimac.events.packets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.LogUtil;
import ac.grim.grimac.utils.anticheat.MessageUtil;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientClickWindow;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCreativeInventoryAction;

final class PacketValidation {
    private PacketValidation() {
    }

    static boolean rejectUnsolicitedConfigurationAck(PacketReceiveEvent event, boolean preVia) {
        if (event.getPacketType() != PacketType.Play.Client.CONFIGURATION_ACK) return false;

        User user = event.getUser();
        ConnectionState encoderState = preVia ? user.getPreViaEncoderState() : user.getPostViaEncoderState();
        if (encoderState != ConnectionState.CONFIGURATION) {
            // PacketEvents' LOWEST listener has already advanced the decoder, even for a cancelled ACK.
            event.setCancelled(true);
            restorePlayDecoder(user, preVia);
            user.closeConnection();
            return true;
        }

        event.getPostTasks().add(() -> {
            if (event.isCancelled()) restorePlayDecoder(user, preVia);
        });
        return event.isCancelled();
    }

    static void restoreEncoderIfConfigurationStartCancelled(PacketSendEvent event, boolean preVia) {
        if (event.getPacketType() != PacketType.Play.Server.CONFIGURATION_START) return;

        // Only a configuration start forwarded by PacketEvents can authorize an ACK.
        event.getPostTasks().add(() -> {
            if (!event.isCancelled()) return;

            User user = event.getUser();
            if (preVia) {
                user.setPreViaEncoderState(ConnectionState.PLAY);
            } else {
                user.setPostViaEncoderState(ConnectionState.PLAY);
            }
        });
    }

    private static void restorePlayDecoder(User user, boolean preVia) {
        if (preVia) {
            user.setPreViaDecoderState(ConnectionState.PLAY);
        } else {
            user.setPostViaDecoderState(ConnectionState.PLAY);
        }
    }

    static boolean rejectMalformedInventoryPacket(PacketReceiveEvent event, GrimPlayer player) {
        PacketTypeCommon type = event.getPacketType();
        if (type != PacketType.Play.Client.CLICK_WINDOW && type != PacketType.Play.Client.CREATIVE_INVENTORY_ACTION) return false;
        if (event.isCancelled()) return true;

        // PacketEvents caches the parsed wrapper for subsequent checks on this event.
        try {
            if (type == PacketType.Play.Client.CLICK_WINDOW) {
                new WrapperPlayClientClickWindow(event);
            } else {
                new WrapperPlayClientCreativeInventoryAction(event);
            }
            return false;
        } catch (RuntimeException exception) {
            event.setCancelled(true);
            LogUtil.warn("Failed to decode " + type + " for " + player.getName() + " (" + exception.getClass().getSimpleName() + ")");
            String reason = GrimAPI.INSTANCE.getConfigManager().getDisconnectPacketError();
            player.disconnect(MessageUtil.miniMessage(MessageUtil.replacePlaceholders(player, reason)));
            return true;
        }
    }
}
