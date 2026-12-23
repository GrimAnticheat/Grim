package ac.grim.grimac.predictionengine;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.enums.FluidTag;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.math.VectorUtils;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

// 26.4: every fluid type also tracks its own current, the impulses of all fluids are applied together
public class EntityFluidInteractionV26_4 extends EntityFluidInteractionV26_3 {

    public EntityFluidInteractionV26_4(final GrimPlayer player, final FluidTag... fluids) {
        super(player, fluids);
    }

    @Override
    protected Tracker getCurrentTracker(final Tracker tracker) {
        return tracker;
    }

    // The minimum push is applied once, to the sum of all fluid impulses
    @Override
    public void applyCurrents(final GrimPlayer entity, final boolean fastFlow) {
        Vector3dm impulse = new Vector3dm();
        boolean hasCurrent = false;
        for (Tracker tracker : this.fluidTrackers.values()) {
            CurrentAccumulator accumulator = tracker.getCurrent();
            FluidProperties properties = FluidProperties.of(tracker.getFluidType());
            if (accumulator == null || properties == null) continue;

            Vector3dm current = accumulator.getImpulse(entity, properties.flowScale(fastFlow));
            if (current != null) {
                impulse = impulse.add(current);
                hasCurrent = true;
            }
        }

        if (!hasCurrent) return;

        // Store the vector before handling the minimum push, so knockback can use it
        entity.baseTickAddWaterPushing(impulse);
        double movedX = entity.clientVelocity.getX() + impulse.getX();
        double movedZ = entity.clientVelocity.getZ() + impulse.getZ();
        double length = impulse.length();
        if (movedX * movedX + movedZ * movedZ < 9.0E-6 && length > 1.0E-5F && length < 0.0045000000000000005) {
            impulse = PlayerBaseTick.raiseWeakCurrent(entity, impulse, VectorUtils.normalize(ClientVersion.V_26_1, impulse).multiply(0.0045000000000000005));
        }

        entity.baseTickAddVector(impulse);
    }

}
