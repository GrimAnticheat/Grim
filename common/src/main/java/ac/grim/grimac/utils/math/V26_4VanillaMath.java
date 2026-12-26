package ac.grim.grimac.utils.math;

import lombok.experimental.UtilityClass;
import org.jetbrains.annotations.Contract;

@UtilityClass
public class V26_4VanillaMath { // 26.4+
    private static final double SIN_SCALE = 10430.378350470453;
    private static final double COS_OFFSET = 16384.0;
    private static final float[] SIN = new float[65536];

    static {
        for (int i = 0; i < SIN.length; ++i) {
            SIN[i] = (float) StrictMath.sin(i / SIN_SCALE);
        }

        SIN[0] = 0.0F;
        SIN[16384] = 1.0F;
        SIN[32768] = 0.0F;
        SIN[49152] = -1.0F;
    }

    @Contract(pure = true)
    public static float sin(double value) {
        return value >= 0.0
                ? SIN[(int) ((long) (value * SIN_SCALE + 0.5) & 65535L)]
                : -SIN[(int) ((long) (-value * SIN_SCALE + 0.5) & 65535L)];
    }

    @Contract(pure = true)
    public static float cos(double value) {
        return value >= 0.0
                ? SIN[(int) ((long) (value * SIN_SCALE + COS_OFFSET + 0.5) & 65535L)]
                : SIN[(int) ((long) (-value * SIN_SCALE + COS_OFFSET + 0.5) & 65535L)];
    }
}
