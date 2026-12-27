package ac.grim.grimac.utils.data;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.predictions.input.InputTransformer;
import ac.grim.grimac.utils.data.packetentity.JumpableEntity;
import ac.grim.grimac.utils.enums.BoatEntityStatus;
import ac.grim.grimac.utils.math.Vec2;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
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

    public void takeNextInput(GrimPlayer player) {
        Vec2 input = new Vec2(nextVehicleForward, nextVehicleHorizontal);
        // They only send their keys when one changes, sneaking and items slow them down until they ride
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_5)) {
            input = InputTransformer.MODERN_INPUT_TRANSFORMER.modifyInput(player, input);
        }

        vehicleForward = (float) Math.min(0.98, Math.max(-0.98, input.x()));
        vehicleHorizontal = (float) Math.min(0.98, Math.max(-0.98, input.y()));
    }
    public final ConcurrentLinkedQueue<IntToObjectPair<Vector3d>> vehicleTeleports = new ConcurrentLinkedQueue<>();
    public SprintingState camelSprintingState = SprintingState.STOPPED;
}
