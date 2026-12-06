package ac.grim.grimac.checks.type;

import com.github.retrooper.packetevents.event.PacketSendEvent;
import org.jetbrains.annotations.NotNull;

public interface PreViaPacketSendListener {
    void onPreViaPacketSend(@NotNull PacketSendEvent event);
}
