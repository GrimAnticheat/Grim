package ac.grim.grimac.utils.data;

import ac.grim.grimac.utils.math.Location;
import ac.grim.grimac.utils.math.Vector3dm;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Since 1.21.2 the client finishes interpolating a vehicle to its last position from the server after it took control
 * of it. These are the client's own values for that.
 */
public final class VehicleLerp {
    public Vector3dm position;
    public Vector3dm target;
    // Where the last step put it, before it moved by itself
    public @Nullable Vector3dm lastPosition;
    public boolean wasHit;
    public int steps;
    public int hiddenTicksLeft;
    // How far the target can be off, we can't tell for sure in which tick this started
    public double uncertainty;
    // Only for vehicles that turn slowly
    public float yaw;
    public int yawSteps;
    public final boolean onGround;
    // 26.3+ living entities go through every point they got from the server, these are relative to the target
    private final @Nullable List<Vector3dm> path;

    public VehicleLerp(Vector3dm position, Vector3dm target, int steps, int hiddenTicksLeft, boolean onGround, @Nullable List<Vector3dm> path) {
        this.position = position;
        this.target = target;
        this.steps = steps;
        this.hiddenTicksLeft = hiddenTicksLeft;
        this.onGround = onGround;
        this.path = path;
    }

    public void step() {
        if (steps <= 0) return;
        position = path != null && steps <= path.size()
                ? target.clone().add(path.get(path.size() - steps))
                : position.clone().add(target.clone().subtract(position).multiply(1D / steps));
        steps--;
    }

    public void turn(float targetYaw, float playerYaw, float speed) {
        if (yawSteps > 0) yaw += Location.normalizeYaw(targetYaw - yaw) / yawSteps--;
        yaw = (yaw + Location.normalizeYaw(playerYaw - yaw) * speed) % 360;
    }
}
