package ac.grim.grimac.utils.viaversion;

import com.github.retrooper.packetevents.protocol.vector.positionpath.LinearPositionPath;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import com.github.retrooper.packetevents.protocol.vector.positionpath.SteppedPositionPath;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.LinearVecDelta;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.SteppedVecDelta;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.VecDelta;
import com.github.retrooper.packetevents.util.Vector3d;
import lombok.experimental.UtilityClass;

import java.util.List;

@UtilityClass
public final class ViaMovementTranslator {

    private static final int MAX_TICK_OFFSET = 5;

    /**
     * Estimates the step duration Via writes when translating a pre-26.3 move packet for a 26.3+
     * client, see EntityPacketRewriter26_3#tickOffset in ViaVersion. Via writes a single step and
     * sizes it from the time between the entity's move packets, so the duration tracks the server's
     * update interval (2 ticks for players, 3 for most other living entities). Errors cancel out
     * over consecutive packets because the timestamps telescope.
     *
     * @param elapsedMillis time since the entity's previous move packet, negative if unknown
     * @return the step duration in ticks, 1 to 5
     */
    public static int estimateTickOffset(long elapsedMillis) {
        if (elapsedMillis < 0) {
            return 1; // Unknown entity or first move
        }

        if (elapsedMillis > MAX_TICK_OFFSET * 50L) {
            return 1; // No recent movement, don't stretch the first step of a new movement burst
        }

        return (int) Math.max(1, (elapsedMillis + 25) / 50); // Round to the nearest tick count
    }

    public static SteppedVecDelta legacyToModern(LinearVecDelta delta, int tickOffset) {
        return new SteppedVecDelta(List.of(new SteppedVecDelta.DeltaStep(tickOffset, delta.dxRaw(), delta.dyRaw(), delta.dzRaw())));
    }

    public static LinearVecDelta modernToLegacy(VecDelta delta) {
        if (delta instanceof LinearVecDelta linear) {
            return linear;
        }

        int deltaX = 0;
        int deltaY = 0;
        int deltaZ = 0;
        for (SteppedVecDelta.DeltaStep step : ((SteppedVecDelta) delta).steps()) {
            deltaX += step.dxRaw();
            deltaY += step.dyRaw();
            deltaZ += step.dzRaw();
        }

        return new LinearVecDelta((short) deltaX, (short) deltaY, (short) deltaZ);
    }

    public static PositionPath modernToLegacy(PositionPath path) {
        if (path instanceof SteppedPositionPath stepped) {
            Vector3d position = stepped.getSteps().isEmpty() ? Vector3d.zero() : stepped.getEndPosition();
            return new LinearPositionPath(position);
        }

        return path;
    }

}
