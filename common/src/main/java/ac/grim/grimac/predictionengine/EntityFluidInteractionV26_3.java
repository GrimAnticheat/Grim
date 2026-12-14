package ac.grim.grimac.predictionengine;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.BlockGeometry;
import ac.grim.grimac.utils.collisions.CollisionData;
import ac.grim.grimac.utils.collisions.VanillaShape;
import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.ShulkerData;
import ac.grim.grimac.utils.data.tags.SyncedTag;
import ac.grim.grimac.utils.data.tags.SyncedTags;
import ac.grim.grimac.utils.enums.FluidTag;
import ac.grim.grimac.utils.nmsutil.Materials;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluid;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.defaulttags.BlockTags;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalDouble;

// 26.3: height and eyes are tracked per fluid type, the current is still accumulated per fluid tag
public class EntityFluidInteractionV26_3 extends EntityFluidInteraction {

    protected final Map<Fluid, Tracker> fluidTrackers = new LinkedHashMap<>();

    public EntityFluidInteractionV26_3(final GrimPlayer player, final FluidTag... fluids) {
        super(player, fluids);
    }

    @Override
    protected void resetTrackers() {
        super.resetTrackers();
        this.fluidTrackers.values().removeIf(Tracker::reset);
    }

    @Override
    protected Tracker getTracker(final FluidTag tag, final int x, final int y, final int z) {
        Fluid fluidType = this.player.compensatedWorld.getFluidAt(x, y, z);
        return this.fluidTrackers.computeIfAbsent(fluidType, Tracker::new);
    }

    @Override
    protected Tracker getCurrentTracker(final Tracker tracker) {
        for (Map.Entry<FluidTag, Tracker> entry : this.tagTrackers.entrySet()) {
            if (this.getTag(entry.getKey()).contains(tracker.getFluidType())) {
                return entry.getValue();
            }
        }
        return null;
    }

    @Override
    protected double getFluidTopForCamera(final WrappedBlockState block, final FluidTag fluid, final int x, final int y, final int z, final double fluidTop) {
        boolean source = fluid == FluidTag.WATER ? Materials.isWaterSource(this.player.getClientVersion(), block) : block.getLevel() == 0;
        if (source && this.hasSolidBottom(x, y + 1, z)) {
            return y + 1.0;
        }

        return fluidTop;
    }

    private boolean hasSolidBottom(final int x, final int y, final int z) {
        WrappedBlockState state = this.player.compensatedWorld.getBlock(x, y, z);
        StateType type = state.getType();

        if (BlockTags.LEAVES.contains(type) || type == StateTypes.CHORUS_FLOWER || type == StateTypes.SCAFFOLDING) return false;
        if (type == StateTypes.SNOW) return true;
        if (type == StateTypes.HONEY_BLOCK) return this.player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_4);

        if (Materials.isShulker(type)) {
            for (ShulkerData shulker : this.player.compensatedWorld.openShulkerBoxes) {
                if (shulker.blockPos != null && shulker.blockPos.x == x && shulker.blockPos.y == y && shulker.blockPos.z == z) {
                    return state.getFacing() == BlockFace.UP;
                }
            }
            return true;
        }

        ClientVersion version = this.player.getClientVersion();
        VanillaShape shape = BlockGeometry.movement(version, state);
        if (shape != null) return shape.hasFullBottom();

        SimpleCollisionBox[] boxes = new SimpleCollisionBox[ComplexCollisionBox.DEFAULT_MAX_COLLISION_BOX_SIZE];
        int count = CollisionData.getMovementCollisionBox(this.player, version, state, 0, 0, 0).downCast(boxes);
        for (int i = 0; i < count; i++) {
            SimpleCollisionBox box = boxes[i];
            if (box.minY == 0.0 && box.minX == 0.0 && box.minZ == 0.0 && box.maxX == 1.0 && box.maxZ == 1.0) {
                return true;
            }
        }

        return false;
    }

    @Override
    public double getFluidHeight(final FluidTag fluid) {
        return this.getFluidHeight(this.getTag(fluid));
    }

    @Override
    public boolean isEyeInFluid(final FluidTag fluid) {
        return this.isEyeInFluid(this.getTag(fluid));
    }

    @Override
    public double getFluidHeight(final SyncedTag<Fluid> tag) {
        double height = 0.0;
        for (Tracker tracker : this.fluidTrackers.values()) {
            if (tag.contains(tracker.getFluidType())) height = Math.max(height, tracker.getHeight());
        }
        return height;
    }

    @Override
    public boolean isEyeInFluid(final SyncedTag<Fluid> tag) {
        for (Tracker tracker : this.fluidTrackers.values()) {
            if (tracker.isEyesInside() && tag.contains(tracker.getFluidType())) return true;
        }
        return false;
    }

    @Override
    public double getMaxFluidHeight() {
        double height = 0.0;
        for (Tracker tracker : this.fluidTrackers.values()) {
            height = Math.max(height, tracker.getHeight());
        }
        return height;
    }

    @Override
    public OptionalDouble getDrag() {
        double drag = Double.POSITIVE_INFINITY;
        for (Tracker tracker : this.fluidTrackers.values()) {
            FluidProperties properties = FluidProperties.of(tracker.getFluidType());
            if (properties != null && tracker.getHeight() > 0.0) {
                drag = Math.min(drag, properties.drag());
            }
        }

        return drag == Double.POSITIVE_INFINITY ? OptionalDouble.empty() : OptionalDouble.of(drag);
    }

    @Override
    public float getFallDistanceMultiplier() {
        float multiplier = 1.0F;
        for (Tracker tracker : this.fluidTrackers.values()) {
            FluidProperties properties = FluidProperties.of(tracker.getFluidType());
            if (properties != null && tracker.getHeight() > 0.0) {
                multiplier = Math.min(multiplier, properties.fallDistanceMultiplier());
            }
        }
        return multiplier;
    }

    protected SyncedTag<Fluid> getTag(final FluidTag fluid) {
        return this.player.tagManager.fluid(fluid == FluidTag.WATER ? SyncedTags.WATER : SyncedTags.LAVA);
    }

}
