package ac.grim.grimac.predictionengine;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.chunks.Column;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.tags.SyncedTag;
import ac.grim.grimac.utils.enums.FluidTag;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.math.VectorUtils;
import ac.grim.grimac.utils.nmsutil.FluidTypeFlowing;
import ac.grim.grimac.utils.nmsutil.Materials;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluid;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import lombok.Getter;

import java.util.EnumMap;
import java.util.OptionalDouble;

// < 26.3: height, eyes and current are tracked per fluid tag
public class EntityFluidInteraction {

    private static final boolean HAS_FLUID_COUNT = PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_26_1);

    protected final GrimPlayer player;
    protected final EnumMap<FluidTag, Tracker> tagTrackers = new EnumMap<>(FluidTag.class);

    public EntityFluidInteraction(final GrimPlayer player, final FluidTag... fluids) {
        this.player = player;
        for (FluidTag tagKey : fluids) {
            this.tagTrackers.put(tagKey, new Tracker(null));
        }
    }

    public static EntityFluidInteraction create(final GrimPlayer player) {
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_4)) {
            return new EntityFluidInteractionV26_4(player, FluidTag.WATER, FluidTag.LAVA);
        }

        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3)) {
            return new EntityFluidInteractionV26_3(player, FluidTag.WATER, FluidTag.LAVA);
        }

        return new EntityFluidInteraction(player, FluidTag.WATER, FluidTag.LAVA);
    }

    public void update(final GrimPlayer player, final boolean ignoreCurrent) {
        this.resetTrackers();

        SimpleCollisionBox aabb = player.boundingBox.copy().expand(-0.001);

        int minX = GrimMath.floor(aabb.minX);
        int minY = GrimMath.floor(aabb.minY);
        int minZ = GrimMath.floor(aabb.minZ);
        int maxX = GrimMath.ceil(aabb.maxX) - 1;
        int maxY = GrimMath.ceil(aabb.maxY) - 1;
        int maxZ = GrimMath.ceil(aabb.maxZ) - 1;

        if (!hasFluidAndLoaded(player.compensatedWorld, minX - 1, minY, minZ - 1, maxX + 1, maxY, maxZ + 1)) {
            return;
        }

        double aabbMinY = player.boundingBox.minY;

        int playerX = GrimMath.floor(player.lastX);
        double playerEyeY = player.lastY + player.getEyeHeight();
        int playerZ = GrimMath.floor(player.lastZ);

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    float fluidHeight = player.compensatedWorld.getFluidLevelAt(x, y, z);
                    if (fluidHeight == 0) {
                        continue;
                    }

                    double fluidHeightToWorld = (double) y + fluidHeight;
                    if (fluidHeightToWorld < aabb.minY) {
                        continue;
                    }

                    WrappedBlockState block = player.compensatedWorld.getBlock(x, y, z);
                    FluidTag newFluid = Materials.isWater(player.getClientVersion(), block) ? FluidTag.WATER : FluidTag.LAVA;

                    Tracker tracker = this.getTracker(newFluid, x, y, z);
                    if (tracker == null) continue;

                    if (x == playerX && z == playerZ && playerEyeY >= (double) y) {
                        tracker.eyesInside |= playerEyeY <= this.getFluidTopForCamera(block, newFluid, x, y, z, fluidHeightToWorld);
                    }

                    tracker.height = Math.max(fluidHeightToWorld - aabbMinY, tracker.height);
                    if (ignoreCurrent) continue;

                    Tracker currentTracker = this.getCurrentTracker(tracker);
                    if (currentTracker == null) continue;

                    CurrentAccumulator accumulator = currentTracker.getOrCreateCurrent();
                    Vector3dm current = FluidTypeFlowing.getFlow(player, x, y, z);
                    accumulator.height = Math.max(tracker.height, accumulator.height);
                    if (accumulator.height < 0.4) {
                        current = current.multiply(accumulator.height);
                    }

                    accumulator.accumulateCurrent(current);
                }
            }
        }
    }

    protected void resetTrackers() {
        this.tagTrackers.values().forEach(Tracker::reset);
    }

    protected Tracker getTracker(final FluidTag tag, final int x, final int y, final int z) {
        return this.tagTrackers.get(tag);
    }

    protected Tracker getCurrentTracker(final Tracker tracker) {
        return tracker;
    }

    protected double getFluidTopForCamera(final WrappedBlockState block, final FluidTag fluid, final int x, final int y, final int z, final double fluidTop) {
        return fluidTop;
    }

    private static boolean hasFluidAndLoaded(final CompensatedWorld level, final int x0, final int y0, final int z0, final int x1, final int y1, final int z1) {
        int minX = x0 >> 4;
        int minY = y0 >> 4;
        int minZ = z0 >> 4;
        int maxX = x1 >> 4;
        int maxY = y1 >> 4;
        int maxZ = z1 >> 4;
        boolean hasFluidAndLoaded = false;

        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                Column chunk = level.getChunk(x, z);
                if (chunk == null) {
                    return false;
                }

                BaseChunk[] sections = chunk.chunks();

                for (int y = minY; y <= maxY; y++) {
                    int sectionY = y - (level.getMinHeight() >> 4);
                    if (sectionY >= 0 && sectionY < sections.length) {
                        if (HAS_FLUID_COUNT && sections[sectionY] instanceof Chunk_v1_18 target) {
                            hasFluidAndLoaded |= target.getFluidCount() != 0;
                        } else {
                            hasFluidAndLoaded = true;
                        }
                    }
                }
            }
        }

        return hasFluidAndLoaded;
    }

    public void applyCurrents(final GrimPlayer entity, final boolean fastFlow) {
        if (this.isInFluid(FluidTag.WATER)) {
            this.applyCurrentTo(FluidTag.WATER, entity, FluidProperties.WATER.flowScale(fastFlow));
        }

        if (this.isInFluid(FluidTag.LAVA)) {
            this.applyCurrentTo(FluidTag.LAVA, entity, FluidProperties.LAVA.flowScale(fastFlow));
        }
    }

    private void applyCurrentTo(final FluidTag fluid, final GrimPlayer entity, final double scale) {
        Tracker tracker = this.tagTrackers.get(fluid);
        if (tracker != null && tracker.current != null) {
            tracker.current.applyCurrentTo(entity, scale);
        }
    }

    public double getFluidHeight(final FluidTag fluid) {
        Tracker tracker = this.tagTrackers.get(fluid);
        return tracker != null ? tracker.height : 0.0;
    }

    public boolean isInFluid(final FluidTag fluid) {
        return this.getFluidHeight(fluid) > 0.0;
    }

    public boolean isEyeInFluid(final FluidTag fluid) {
        Tracker tracker = this.tagTrackers.get(fluid);
        return tracker != null && tracker.eyesInside;
    }

    public double getFluidHeight(final SyncedTag<Fluid> tag) {
        return 0.0;
    }

    public boolean isEyeInFluid(final SyncedTag<Fluid> tag) {
        return false;
    }

    public double getMaxFluidHeight() {
        return 0.0;
    }

    public float getFallDistanceMultiplier() {
        return 1.0F;
    }

    public OptionalDouble getDrag() {
        return OptionalDouble.empty();
    }

    @Getter
    protected static class Tracker {
        private final Fluid fluidType;
        private double height;
        private boolean eyesInside;
        private CurrentAccumulator current;

        public Tracker(final Fluid fluidType) {
            this.fluidType = fluidType;
        }

        public boolean reset() {
            boolean inactive = this.height == 0.0 && !this.eyesInside;
            this.height = 0.0;
            this.eyesInside = false;
            if (this.current != null) {
                this.current.reset();
            }
            return inactive;
        }

        public CurrentAccumulator getOrCreateCurrent() {
            if (this.current == null) {
                this.current = new CurrentAccumulator();
            }
            return this.current;
        }
    }

    protected static class CurrentAccumulator {
        private double height;
        private Vector3dm accumulatedCurrent = new Vector3dm();
        private int currentCount;

        public void reset() {
            this.height = 0.0;
            this.accumulatedCurrent.zero();
            this.currentCount = 0;
        }

        public void accumulateCurrent(final Vector3dm flow) {
            this.accumulatedCurrent = this.accumulatedCurrent.add(flow);
            this.currentCount++;
        }

        public Vector3dm getImpulse(final GrimPlayer player, final double scale) {
            if (this.currentCount == 0 || this.accumulatedCurrent.lengthSquared() < 1.0E-5F) return null;

            Vector3dm current = player.inVehicle()
                    ? VectorUtils.normalize(ClientVersion.V_26_1, this.accumulatedCurrent)
                    : this.accumulatedCurrent.clone().multiply(1.0 / this.currentCount);
            return current.multiply(scale);
        }

        public void applyCurrentTo(final GrimPlayer player, final double scale) {
            Vector3dm current = this.getImpulse(player, scale);
            if (current == null) return;

            // Store the vector before handling 0.003, so knockback can use it
            // However, do this after the multiplier, so that we don't have to recompute it
            player.baseTickAddWaterPushing(current);
            if (Math.abs(player.clientVelocity.getX()) < 0.003 && Math.abs(player.clientVelocity.getZ()) < 0.003 && current.length() < 0.0045000000000000005) {
                current = PlayerBaseTick.raiseWeakCurrent(player, current, VectorUtils.normalize(ClientVersion.V_26_1, current).multiply(0.0045000000000000005));
            }

            player.baseTickAddVector(current);
        }
    }
}
