package ac.grim.grimac.checks.packethandler;

import com.github.retrooper.packetevents.protocol.packettype.ClientBoundPacket;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Predicate;

public final class FilteredServerPackets {

    private static final ClientBoundPacket[] ALL_SERVER_PACKETS;

    final ClientBoundPacket[] packetTypes;

    public <P extends @NotNull PacketTypeCommon & @NotNull ClientBoundPacket> FilteredServerPackets(@NotNull Predicate<? super P> predicate) {
        Objects.requireNonNull(predicate, "predicate");

        ClientBoundPacket[] packets = new ClientBoundPacket[ALL_SERVER_PACKETS.length];

        int size = 0;
        for (ClientBoundPacket p : ALL_SERVER_PACKETS) {
            @SuppressWarnings("unchecked")
            P packet = (P) p; // all relevant packets extend PacketTypeCommon & ClientBoundPacket
            if (predicate.test(packet)) {
                packets[size++] = p;
            }
        }

        this.packetTypes = Arrays.copyOf(packets, size);
    }

    static {
        PacketType.Configuration.Server[] config = PacketType.Configuration.Server.values();
        PacketType.Play.Server[] play = PacketType.Play.Server.values();

        ALL_SERVER_PACKETS = new ClientBoundPacket[config.length + play.length];
        System.arraycopy(config, 0, ALL_SERVER_PACKETS, 0, config.length);
        System.arraycopy(play, 0, ALL_SERVER_PACKETS, config.length, play.length);
    }
}
