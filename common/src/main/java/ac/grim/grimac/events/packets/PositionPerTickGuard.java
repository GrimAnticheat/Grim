package ac.grim.grimac.events.packets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.data.SetBackData;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientClientTickEnd;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerPosition;
import io.netty.channel.Channel;
import org.jetbrains.annotations.NotNull;

/**
 * 26.3+ servers disconnect a player with "invalid_player_movement" when a second move packet with a position
 * arrives before the client's next CLIENT_TICK_END.
 * <p>
 * 26.3 clients no longer send a position after accepting a teleport, so every setback injects one (see
 * {@link ac.grim.grimac.manager.SetbackTeleportUtil}). If the player's own position already reached the server
 * in the same client tick, that injected position is the second one and the player gets kicked.
 * <p>
 * This listener runs post-Via at HIGHEST priority, after every other Grim listener, and mirrors the server's
 * per-tick flag from the packets that actually reach the server:
 * <ul>
 *     <li>the setback position is injected right away if the server has no position this tick yet; otherwise it
 *     is held and injected directly after the next CLIENT_TICK_END;</li>
 *     <li>a client position that would be the second one in a tick is cancelled instead of letting the server
 *     disconnect the player.</li>
 * </ul>
 * No extra CLIENT_TICK_END is ever sent, so the server never runs an extra client tick.
 * All state is only touched on the player's netty event loop.
 */
public class PositionPerTickGuard extends PacketListenerAbstract {

    // A client that never sends CLIENT_TICK_END would otherwise never get a position through;
    // after this many cancelled positions in one tick we leave it to the server, as before.
    private static final int MAX_CANCELLED_PER_TICK = 20;

    private static volatile boolean enabled = false;

    public PositionPerTickGuard() {
        super(PacketListenerPriority.HIGHEST);
    }

    public static void registerIfNeeded() {
        if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_26_3)) return;
        PacketEvents.getAPI().getEventManager().registerListener(new PositionPerTickGuard());
        enabled = true;
    }

    /**
     * Sends the position of a setback to the server without making it the second position of a client tick.
     */
    public static void sendSetbackPosition(@NotNull GrimPlayer player, @NotNull WrapperPlayClientPlayerPosition position, int teleportId) {
        final Object channel = player.user.getChannel();
        if (!enabled) {
            PacketEvents.getAPI().getProtocolManager().receivePacketSilently(channel, position);
            return;
        }

        final Runnable task = () -> {
            final PacketStateData data = player.packetStateData;
            // A play packet injected while the connection is in configuration can't be decoded
            if (player.user.getDecoderState() != ConnectionState.PLAY) return;

            if (data.serverReceivedPositionThisTick) {
                // Sending it now would get the player kicked; the newest setback wins
                data.pendingSetbackPosition = position;
                data.pendingSetbackTeleportId = teleportId;
            } else {
                data.serverReceivedPositionThisTick = true;
                PacketEvents.getAPI().getProtocolManager().receivePacketSilently(channel, position);
            }
        };

        // Keep the order relative to the packet being handled right now
        final Channel nettyChannel = (Channel) channel;
        if (nettyChannel.eventLoop().inEventLoop()) {
            task.run();
        } else {
            nettyChannel.eventLoop().execute(task);
        }
    }

    @Override
    public void onPacketReceive(@NotNull PacketReceiveEvent event) {
        final PacketTypeCommon type = event.getPacketType();
        final boolean tickEnd = type == PacketType.Play.Client.CLIENT_TICK_END;
        final boolean position = type == PacketType.Play.Client.PLAYER_POSITION
                || type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION;
        final boolean configurationAck = type == PacketType.Play.Client.CONFIGURATION_ACK;
        if (!tickEnd && !position && !configurationAck) return;
        if (event.isCancelled()) return; // never reaches the server

        final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
        if (player == null) return;
        final PacketStateData data = player.packetStateData;

        if (configurationAck) {
            // The server starts a new game listener (with a fresh flag) when the player comes back from configuration
            data.serverReceivedPositionThisTick = false;
            data.pendingSetbackPosition = null;
            data.positionsCancelledThisTick = 0;
            return;
        }

        if (tickEnd) {
            data.positionsCancelledThisTick = 0;
            final WrapperPlayClientPlayerPosition pending = data.pendingSetbackPosition;
            if (pending == null) {
                data.serverReceivedPositionThisTick = false;
                return;
            }
            data.pendingSetbackPosition = null;

            // Only send it if that setback is still the current one; a plugin teleport or a newer setback
            // may have replaced it, and then it would move the player back on the server
            final SetBackData head = player.getSetbackTeleportUtil().getRequiredSetBack();
            if (head == null || head.isPlugin() || head.getTeleportData().getTeleportId() != data.pendingSetbackTeleportId) {
                data.serverReceivedPositionThisTick = false;
                return;
            }

            // Forward this tick end first, then the held setback position, in exactly this order
            event.setCancelled(true);
            final Object channel = event.getUser().getChannel();
            PacketEvents.getAPI().getProtocolManager().receivePacketSilently(channel, new WrapperPlayClientClientTickEnd());
            PacketEvents.getAPI().getProtocolManager().receivePacketSilently(channel, pending);
            data.serverReceivedPositionThisTick = true;
            return;
        }

        if (!data.serverReceivedPositionThisTick) {
            data.serverReceivedPositionThisTick = true;
            return;
        }

        if (data.positionsCancelledThisTick >= MAX_CANCELLED_PER_TICK) return;

        // The server would disconnect the player for this packet
        event.setCancelled(true);
        data.positionsCancelledThisTick++;
    }
}
