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
import org.jetbrains.annotations.Nullable;

import java.util.List;

@UtilityClass
public final class ViaMovementTranslator {

    /**
     * How ViaVersion sets the 26.4+ {@code startImmediately} flag on stepped paths translated from {@code < 26.3} servers.
     * ViaVersion 5.13.1 (commit 3d4857fabf / #5195) changed {@code EntityPacketRewriter26_4} from {@code false} to {@code true}.
     */
    public enum StartImmediatelyMode {
        FALSE,
        TRUE,
        AMBIGUOUS
    }

    // ViaVersion uses 3 step ticks for everything, except allays and mannequins which use 2
    // https://github.com/ViaVersion/ViaVersion/pull/5058
    private static final int INTERPOLATION_STEP_TICKS = 3;
    private static final int SHORT_INTERPOLATION_STEP_TICKS = 2;

    public static int interpolationStepTicks(EntityType type) {
        return type == EntityTypes.MANNEQUIN || type == EntityTypes.ALLAY ? SHORT_INTERPOLATION_STEP_TICKS : INTERPOLATION_STEP_TICKS;
    }

    public static VecDelta convert(ClientVersion clientVersion, ServerVersion serverVersion, EntityType type, VecDelta delta) {
        if (clientVersion.isNewerThanOrEquals(ClientVersion.V_26_3) && serverVersion.isOlderThan(ServerVersion.V_26_3)) {
            return legacyToModern(startsImmediately(clientVersion, serverVersion), (LinearVecDelta) delta, type);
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
            return legacyToModern(startsImmediately(clientVersion, serverVersion), path, type);
        } else if (clientVersion.isOlderThan(ClientVersion.V_26_3) && serverVersion.isNewerThanOrEquals(ServerVersion.V_26_3)) {
            return modernToLegacy(path);
        }

        if (clientVersion.isOlderThan(ClientVersion.V_26_4) && path instanceof SteppedPositionPath stepped && stepped.isStartImmediately()) {
            return new SteppedPositionPath(stepped.getSteps(), false);
        }

        return path;
    }

    /**
     * Parses a strict SemVer 2.0.0 ViaVersion string (also accepting abbreviated {@code major.minor} with implicit
     * patch 0) into the 26.4+ {@code startImmediately} mode for {@code < 26.3} servers. Releases {@code >= 5.13.1}
     * return {@link StartImmediatelyMode#TRUE}; versions {@code < 5.13.1} return {@link StartImmediatelyMode#FALSE};
     * {@code 5.13.1} pre-releases (e.g. {@code 5.13.1-SNAPSHOT}, which existed before and after #5195) and
     * null/malformed strings return {@link StartImmediatelyMode#AMBIGUOUS}.
     */
    public static StartImmediatelyMode parseStartImmediatelyMode(@Nullable String viaVersion) {
        if (viaVersion == null || viaVersion.isEmpty()) return StartImmediatelyMode.AMBIGUOUS;

        int plus = viaVersion.indexOf('+');
        if (plus >= 0 && !isValidDotIdentifiers(viaVersion, plus + 1, viaVersion.length(), false)) {
            return StartImmediatelyMode.AMBIGUOUS;
        }
        int endWithoutBuild = plus >= 0 ? plus : viaVersion.length();

        int hyphen = viaVersion.indexOf('-');
        boolean hasPrerelease = hyphen >= 0 && hyphen < endWithoutBuild;
        if (hasPrerelease && !isValidDotIdentifiers(viaVersion, hyphen + 1, endWithoutBuild, true)) {
            return StartImmediatelyMode.AMBIGUOUS;
        }
        int coreEnd = hasPrerelease ? hyphen : endWithoutBuild;

        int dot1 = viaVersion.indexOf('.');
        if (dot1 <= 0 || dot1 >= coreEnd) return StartImmediatelyMode.AMBIGUOUS;
        int dot2 = viaVersion.indexOf('.', dot1 + 1);
        int minorEnd = (dot2 >= 0 && dot2 < coreEnd) ? dot2 : coreEnd;
        if (dot2 >= 0 && dot2 < coreEnd && viaVersion.indexOf('.', dot2 + 1) >= 0 && viaVersion.indexOf('.', dot2 + 1) < coreEnd) {
            return StartImmediatelyMode.AMBIGUOUS;
        }

        String major = viaVersion.substring(0, dot1);
        String minor = viaVersion.substring(dot1 + 1, minorEnd);
        String patch = (dot2 >= 0 && dot2 < coreEnd) ? viaVersion.substring(dot2 + 1, coreEnd) : "0";
        if (!isValidNumericId(major) || !isValidNumericId(minor) || !isValidNumericId(patch)) {
            return StartImmediatelyMode.AMBIGUOUS;
        }

        int majorCmp = compareDecimal(major, "5");
        if (majorCmp != 0) return majorCmp > 0 ? StartImmediatelyMode.TRUE : StartImmediatelyMode.FALSE;
        int minorCmp = compareDecimal(minor, "13");
        if (minorCmp != 0) return minorCmp > 0 ? StartImmediatelyMode.TRUE : StartImmediatelyMode.FALSE;
        int patchCmp = compareDecimal(patch, "1");
        if (patchCmp != 0) return patchCmp > 0 ? StartImmediatelyMode.TRUE : StartImmediatelyMode.FALSE;
        return hasPrerelease ? StartImmediatelyMode.AMBIGUOUS : StartImmediatelyMode.TRUE;
    }

    private static boolean isValidNumericId(String s) {
        int len = s.length();
        if (len == 0 || (len > 1 && s.charAt(0) == '0')) return false;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private static boolean isValidDotIdentifiers(String s, int start, int end, boolean prerelease) {
        if (start >= end) return false;
        int segStart = start;
        boolean allDigits = true;
        for (int i = start; i <= end; i++) {
            if (i == end || s.charAt(i) == '.') {
                int segLen = i - segStart;
                if (segLen == 0) return false;
                if (prerelease && allDigits && segLen > 1 && s.charAt(segStart) == '0') return false;
                segStart = i + 1;
                allDigits = true;
            } else {
                char c = s.charAt(i);
                boolean digit = c >= '0' && c <= '9';
                if (!digit && !(c >= 'A' && c <= 'Z') && !(c >= 'a' && c <= 'z') && c != '-') return false;
                if (!digit) allDigits = false;
            }
        }
        return true;
    }

    private static int compareDecimal(String a, String b) {
        return a.length() != b.length() ? Integer.compare(a.length(), b.length()) : a.compareTo(b);
    }

    public static boolean usesImmediateSteppedInterpolation(ClientVersion clientVersion, ServerVersion serverVersion, StartImmediatelyMode mode) {
        return clientVersion.isNewerThanOrEquals(ClientVersion.V_26_4)
                && serverVersion.isOlderThan(ServerVersion.V_26_3)
                && mode == StartImmediatelyMode.TRUE;
    }

    public static boolean isStartImmediatelyAmbiguous(ClientVersion clientVersion, ServerVersion serverVersion, StartImmediatelyMode mode) {
        return clientVersion.isNewerThanOrEquals(ClientVersion.V_26_4)
                && serverVersion.isOlderThan(ServerVersion.V_26_3)
                && mode == StartImmediatelyMode.AMBIGUOUS;
    }

    private static boolean startsImmediately(ClientVersion clientVersion, ServerVersion serverVersion) {
        // ViaVersion 5.13.1+ starts stepped interpolation from servers older than 26.3 immediately, like the old linear handler
        // https://github.com/ViaVersion/ViaVersion/pull/5195
        return usesImmediateSteppedInterpolation(clientVersion, serverVersion, ViaVersionUtil.getStartImmediatelyMode());
    }

    public static SteppedVecDelta legacyToModern(boolean startImmediately, LinearVecDelta delta, EntityType type) {
        return new SteppedVecDelta(List.of(new SteppedVecDelta.DeltaStep(interpolationStepTicks(type), delta.dxRaw(), delta.dyRaw(), delta.dzRaw())), startImmediately);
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

    public static SteppedPositionPath legacyToModern(boolean startImmediately, PositionPath path, EntityType type) {
        return new SteppedPositionPath(List.of(new SteppedPositionPath.Step(path.getEndPosition(), interpolationStepTicks(type))), startImmediately);
    }

    public static PositionPath modernToLegacy(PositionPath path) {
        if (path instanceof SteppedPositionPath stepped) {
            Vector3d position = stepped.getSteps().isEmpty() ? Vector3d.zero() : stepped.getEndPosition();
            return new LinearPositionPath(position);
        }

        return path;
    }

}
