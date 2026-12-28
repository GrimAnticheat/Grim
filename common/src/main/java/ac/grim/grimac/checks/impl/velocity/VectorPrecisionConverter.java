package ac.grim.grimac.checks.impl.velocity;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.util.Vector3d;
import lombok.experimental.UtilityClass;

@UtilityClass
public class VectorPrecisionConverter {

    private static final ServerVersion SERVER_VERSION = PacketEvents.getAPI().getServerManager().getVersion();

    public static Vector3d convert(ClientVersion version, Vector3d vector) {
        if (version.isNewerThanOrEquals(ClientVersion.V_1_21_9) && SERVER_VERSION.isOlderThanOrEquals(ServerVersion.V_1_21_8)) {
            return VectorPrecisionConverter.legacyToLp(vector);
        } else if (version.isOlderThanOrEquals(ClientVersion.V_1_21_7) && SERVER_VERSION.isNewerThanOrEquals(ServerVersion.V_1_21_9)) {
            return VectorPrecisionConverter.lpToLegacy(vector);
        }

        return vector;
    }

    public static Vector3d convertExplosion(ClientVersion version, Vector3d impulse) {
        if (version.isNewerThanOrEquals(ClientVersion.V_26_4) && SERVER_VERSION.isOlderThanOrEquals(ServerVersion.V_26_3)) {
            return VectorPrecisionConverter.legacyToLp(impulse);
        }

        return impulse;
    }

    // Same as writing it with LpVector3d and reading it again, but that needs netty 4.1 and servers up to 1.11.2 have 4.0
    public static Vector3d legacyToLp(Vector3d legacy) {
        double max = Math.max(Math.abs(legacy.getX()), Math.max(Math.abs(legacy.getY()), Math.abs(legacy.getZ())));
        if (max < 3.051944088384301E-5) return Vector3d.zero();

        double scale = Math.ceil(max);
        return new Vector3d(toLp(legacy.getX() / scale) * scale, toLp(legacy.getY() / scale) * scale, toLp(legacy.getZ() / scale) * scale);
    }

    private static double toLp(double value) {
        return Math.round((value * 0.5 + 0.5) * 32766) * 2.0 / 32766 - 1;
    }

    public static Vector3d lpToLegacy(Vector3d lp) {
        short x = toLegacyVelocity(lp.getX());
        short y = toLegacyVelocity(lp.getY());
        short z = toLegacyVelocity(lp.getZ());

        return new Vector3d(x / 8000d, y / 8000d, z / 8000d);
    }

    private static short toLegacyVelocity(double value) {
        long quantized = Math.round(value * 8000d);
        quantized = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, quantized));
        return (short) quantized;
    }

}
