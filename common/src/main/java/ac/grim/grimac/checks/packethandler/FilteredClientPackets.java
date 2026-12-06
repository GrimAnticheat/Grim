package ac.grim.grimac.checks.packethandler;

import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.ServerBoundPacket;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Predicate;

public final class FilteredClientPackets {

    private static final ServerBoundPacket[] ALL_CLIENT_PACKETS;

    final ServerBoundPacket[] packetTypes;

    public <P extends @NotNull PacketTypeCommon & @NotNull ServerBoundPacket> FilteredClientPackets(@NotNull Predicate<? super P> predicate) {
        Objects.requireNonNull(predicate, "predicate");

        ServerBoundPacket[] packets = new ServerBoundPacket[ALL_CLIENT_PACKETS.length];

        int size = 0;
        for (ServerBoundPacket p : ALL_CLIENT_PACKETS) {
            @SuppressWarnings("unchecked")
            P packet = (P) p; // all relevant packets extend PacketTypeCommon & ServerBoundPacket
            if (predicate.test(packet)) {
                packets[size++] = p;
            }
        }

        this.packetTypes = Arrays.copyOf(packets, size);
    }

    static {
        PacketType.Configuration.Client[] config = PacketType.Configuration.Client.values();
        PacketType.Play.Client[] play = PacketType.Play.Client.values();

        ALL_CLIENT_PACKETS = new ServerBoundPacket[config.length + play.length];
        System.arraycopy(config, 0, ALL_CLIENT_PACKETS, 0, config.length);
        System.arraycopy(play, 0, ALL_CLIENT_PACKETS, config.length, play.length);
    }
}
