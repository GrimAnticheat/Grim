package ac.grim.grimac.checks.type;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import org.jetbrains.annotations.NotNull;

public interface PreViaPacketReceiveListener {
    void onPreViaPacketReceive(@NotNull PacketReceiveEvent event);
}
