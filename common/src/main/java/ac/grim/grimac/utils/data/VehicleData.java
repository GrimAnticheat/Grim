package ac.grim.grimac.utils.data;

import ac.grim.grimac.utils.data.packetentity.JumpableEntity;
import ac.grim.grimac.utils.enums.BoatEntityStatus;
import com.github.retrooper.packetevents.util.Vector3d;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentLinkedQueue;

public class VehicleData {
    public boolean boatUnderwater = false;
    public double lastYd;
    public double midTickY;
    public float landFriction;
    public BoatEntityStatus status;
    public BoatEntityStatus oldStatus;
    public double waterLevel;
    public float deltaRotation;
    public float nextVehicleHorizontal = 0f;
    public float nextVehicleForward = 0f;
    public float vehicleHorizontal = 0f;
    public float vehicleForward = 0f;
    public boolean lastDummy = false;
    public boolean wasVehicleSwitch = false;
    public boolean wasInterpolated;
    public @Nullable VehicleLerp lerp;
    // The client sends the target until the vehicle is there, what it does in this tick isn't in the packet
    public boolean isMovementHidden;
    // What the client says, 1.21.4+ sends it
    public boolean onGround;
    public float playerPitch = 0f;
    public float playerYaw = 0f;
    public final Deque<IntToObjectPair<JumpableEntity>> pendingJumps = new ArrayDeque<>();

    public void takeNextInput() {
        vehicleForward = (float) Math.min(0.98, Math.max(-0.98, nextVehicleForward));
        vehicleHorizontal = (float) Math.min(0.98, Math.max(-0.98, nextVehicleHorizontal));
    }
    public final ConcurrentLinkedQueue<IntToObjectPair<Vector3d>> vehicleTeleports = new ConcurrentLinkedQueue<>();
    public SprintingState camelSprintingState = SprintingState.STOPPED;
}
