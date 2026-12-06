package ac.grim.grimac.checks.type;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.packethandler.FilteredClientPackets;
import ac.grim.grimac.checks.packethandler.PacketHandlerRegistryBuilder;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import org.jetbrains.annotations.NotNull;

public interface PacketListener {
    FilteredClientPackets TICK_PACKET_CANDIDATES = new FilteredClientPackets(p -> p == PacketType.Play.Client.CLIENT_TICK_END || WrapperPlayClientPlayerFlying.isFlying(p));

    FilteredClientPackets FLYING_PACKETS = new FilteredClientPackets(WrapperPlayClientPlayerFlying::isFlying);

    FilteredClientPackets ANIMATION_PACKETS = new FilteredClientPackets(GrimProcessor::isAnimation);

    FilteredClientPackets TRANSACTION_PACKETS = new FilteredClientPackets(GrimProcessor::isTransaction);

    void registerPacketHandlers(@NotNull PacketHandlerRegistryBuilder registry);
}
