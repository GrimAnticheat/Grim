package ac.grim.grimac.predictionengine;

import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluid;
import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluids;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

public record FluidProperties(Fluid fluid, float drag, float fallDistanceMultiplier, double flowScale, double fastFlowScale) {

    public static final FluidProperties WATER = new FluidProperties(Fluids.WATER, 0.8F, 0.0F, 0.014, 0.014);
    public static final FluidProperties LAVA = new FluidProperties(Fluids.LAVA, 0.5F, 0.5F, 0.0023333333333333335, 0.007);

    private static final Map<Fluid, FluidProperties> BY_FLUID = Map.of(
            WATER.fluid, WATER,
            LAVA.fluid, LAVA
    );

    public static @Nullable FluidProperties of(Fluid fluid) {
        return BY_FLUID.get(fluid);
    }

    public double flowScale(boolean fastFlow) {
        return fastFlow ? this.fastFlowScale : this.flowScale;
    }
}
