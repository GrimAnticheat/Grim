package ac.grim.grimac.utils.viaversion;

import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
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

    // ViaVersion uses 3 step ticks for everything, except allays and mannequins which use 2
    // https://github.com/ViaVersion/ViaVersion/pull/5058
    private static final int INTERPOLATION_STEP_TICKS = 3;
    private static final int SHORT_INTERPOLATION_STEP_TICKS = 2;

    public static int interpolationStepTicks(EntityType type) {
        return type == EntityTypes.MANNEQUIN || type == EntityTypes.ALLAY ? SHORT_INTERPOLATION_STEP_TICKS : INTERPOLATION_STEP_TICKS;
    }

    public static VecDelta convert(ClientVersion clientVersion, ServerVersion serverVersion, EntityType type, VecDelta delta) {
        if (clientVersion.isNewerThanOrEquals(ClientVersion.V_26_3) && serverVersion.isOlderThan(ServerVersion.V_26_3)) {
            return legacyToModern(clientVersion, (LinearVecDelta) delta, type);
        } else if (clientVersion.isOlderThan(ClientVersion.V_26_3) && serverVersion.isNewerThanOrEquals(ServerVersion.V_26_3)) {
            return modernToLegacy(delta);
        }

        if (clientVersion.isOlderThan(ClientVersion.V_26_4) && delta instanceof SteppedVecDelta stepped && stepped.isStartImmediately()) {
            return new SteppedVecDelta(stepped.steps(), false);
        }

        return delta;
    }

    public static PositionPath convert(ClientVersion clientVersion, ServerVersion serverVersion, EntityType type, PositionPath path) {
        if (clientVersion.isNewerThanOrEquals(ClientVersion.V_26_3) && serverVersion.isOlderThan(ServerVersion.V_26_3)) {
            return legacyToModern(clientVersion, path, type);
        } else if (clientVersion.isOlderThan(ClientVersion.V_26_3) && serverVersion.isNewerThanOrEquals(ServerVersion.V_26_3)) {
            return modernToLegacy(path);
        }

        if (clientVersion.isOlderThan(ClientVersion.V_26_4) && path instanceof SteppedPositionPath stepped && stepped.isStartImmediately()) {
            return new SteppedPositionPath(stepped.getSteps(), false);
        }

        return path;
    }

    private static boolean startsImmediately(ClientVersion clientVersion) {
        // ViaVersion starts stepped interpolation from servers older than 26.3 immediately, like the old linear handler
        // https://github.com/ViaVersion/ViaVersion/pull/5195
        return clientVersion.isNewerThanOrEquals(ClientVersion.V_26_4);
    }

    public static SteppedVecDelta legacyToModern(ClientVersion clientVersion, LinearVecDelta delta, EntityType type) {
        return new SteppedVecDelta(List.of(new SteppedVecDelta.DeltaStep(interpolationStepTicks(type), delta.dxRaw(), delta.dyRaw(), delta.dzRaw())), startsImmediately(clientVersion));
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

    public static SteppedPositionPath legacyToModern(ClientVersion clientVersion, PositionPath path, EntityType type) {
        return new SteppedPositionPath(List.of(new SteppedPositionPath.Step(path.getEndPosition(), interpolationStepTicks(type))), startsImmediately(clientVersion));
    }

    public static PositionPath modernToLegacy(PositionPath path) {
        if (path instanceof SteppedPositionPath stepped) {
            Vector3d position = stepped.getSteps().isEmpty() ? Vector3d.zero() : stepped.getEndPosition();
            return new LinearPositionPath(position);
        }

        return path;
    }

}
