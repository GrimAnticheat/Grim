package ac.grim.grimac.utils.math;

import lombok.experimental.UtilityClass;
import org.jetbrains.annotations.Contract;

@UtilityClass
public class V1_21_11OptifineFastMath { // 1.21.11+
    private static final float[] SIN = new float[4096];

    static {
        for (int i = 0; i < SIN.length; i++) {
            SIN[i] = OptifineFastMath.roundToFloat(StrictMath.sin(i * Math.PI * 2d / 4096d));
        }
    }

    @Contract(pure = true)
    public static float sin(double value) {
        return SIN[(int) (value * 651.8986f) & 4095];
    }

    @Contract(pure = true)
    public static float cos(double value) {
        return SIN[(int) (value * 651.8986f + 1024.0) & 4095];
    }
}
