package ac.grim.grimac.checks.impl.badpackets;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "BadPacketsW", stableKey = "grim.badpackets.invalid_flying_flags", description = "Sent invalid flag byte in flying packet")
public class BadPacketsW extends Check implements PreViaPacketReceiveListener {
    private static final Verbose V = Verbose.of("flags={uint}");

    public BadPacketsW(GrimPlayer player) {
        super(player);
    }

    private final boolean onGroundOnly = player.getClientVersion().isOlderThan(ClientVersion.V_1_21_2);
    private final int allowedMask = onGroundOnly ? 0b0000_0001 : 0b0000_0011;

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (WrapperPlayClientPlayerFlying.isFlying(event.getPacketType())) {
            WrapperPlayClientPlayerFlying packet = new WrapperPlayClientPlayerFlying(event);
            final int flags = Byte.toUnsignedInt(packet.getFlags());

            if ((flags & ~allowedMask) != 0) {
                if (flag(V.write(verbose()).uint(flags)) && shouldModifyPackets()) {
                    int newFlags = onGroundOnly ? (flags != 0 ? 1 : 0) : (flags & allowedMask);
                    packet.setFlags((byte) newFlags);
                }
            }
        }
    }
}
