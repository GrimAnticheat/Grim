package ac.grim.grimac.utils.viaversion;

import ac.grim.grimac.utils.anticheat.LogUtil;
import ac.grim.grimac.utils.reflection.ReflectionUtils;
import ac.grim.grimac.utils.viaversion.ViaMovementTranslator.StartImmediatelyMode;
import com.viaversion.viaversion.api.Via;
import lombok.experimental.UtilityClass;

@UtilityClass
public class ViaVersionUtil {
    public static final boolean isAvailable = ReflectionUtils.hasClass("com.viaversion.viaversion.api.Via");

    private static volatile StartImmediatelyMode startImmediatelyMode;

    static {
        if (!isAvailable && ReflectionUtils.hasClass("us.myles.ViaVersion.api.Via")) {
            LogUtil.error("Using unsupported ViaVersion 4.0 API, update ViaVersion to 5.0");
        }
    }

    // How the installed ViaVersion sets startImmediately on stepped paths it translates for 26.4+ clients
    public static StartImmediatelyMode getStartImmediatelyMode() {
        StartImmediatelyMode mode = startImmediatelyMode;
        if (mode == null) {
            mode = isAvailable ? ViaMovementTranslator.parseStartImmediatelyMode(Via.getAPI().getVersion()) : StartImmediatelyMode.FALSE;
            startImmediatelyMode = mode;
        }
        return mode;
    }
}
