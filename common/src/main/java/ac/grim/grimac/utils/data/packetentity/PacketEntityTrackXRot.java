package ac.grim.grimac.utils.data.packetentity;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.VehicleLerp;
import ac.grim.grimac.utils.math.Location;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;

import java.util.UUID;

// We use simple interpolation here to be "close enough"
public class PacketEntityTrackXRot extends PacketEntity {
    public float packetYaw;
    public float interpYaw;
    public float lastInterpYaw;
    public int steps = 0;

    public PacketEntityTrackXRot(GrimPlayer player, UUID uuid, EntityType type, double x, double y, double z, float xRot) {
        super(player, uuid, type, x, y, z);
        this.packetYaw = xRot;
        this.interpYaw = xRot;
        this.lastInterpYaw = xRot;
    }

    @Override
    public boolean onMovement(boolean highBound) {
        lastInterpYaw = interpYaw;
        if (steps > 0) {
            interpYaw = interpYaw + (Location.normalizeYaw(packetYaw - interpYaw) / steps--);
        }
        return super.onMovement(highBound);
    }

    @Override
    public VehicleLerp takeControl(boolean tickedAlready) {
        final float yaw = tickedAlready ? lastInterpYaw : interpYaw;
        final int yawSteps = tickedAlready && (steps > 0 || interpYaw != lastInterpYaw) ? steps + 1 : steps;
        final VehicleLerp lerp = super.takeControl(tickedAlready);
        lerp.yaw = yaw;
        lerp.yawSteps = yawSteps;
        return lerp;
    }
}
