package ac.grim.grimac.utils.data;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import lombok.Data;

@Data
public class TrackerData {
    private double x, y, z;
    private float xRot, yRot;
    private final EntityType entityType;
    private int lastTransactionHung;
    private int legacyPointEightMountedUpon;
    /**
     * Wall-clock time of the entity's last movement packet, in milliseconds, or -1 if it has not
     * moved yet. Used to estimate the interpolation duration Via writes when translating movement
     * packets for 26.3 clients on older servers.
     */
    private long lastMovementTime = -1L;

    public TrackerData(double x, double y, double z, float xRot, float yRot, EntityType entityType, int lastTransactionHung) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.xRot = xRot;
        this.yRot = yRot;
        this.entityType = entityType;
        this.lastTransactionHung = lastTransactionHung;
    }
}
