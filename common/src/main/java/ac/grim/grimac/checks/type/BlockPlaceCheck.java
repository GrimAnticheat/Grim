package ac.grim.grimac.checks.type;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockPlace;
import ac.grim.grimac.utils.change.BlockModification;
import ac.grim.grimac.utils.collisions.HitboxData;
import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.nmsutil.Materials;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.defaulttags.BlockTags;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.util.Vector3i;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

public class BlockPlaceCheck extends Check {
    private static final List<StateType> weirdBoxes = new ArrayList<>();
    private static final List<StateType> buggyBoxes = new ArrayList<>();

    static {
        // Fences and walls aren't worth checking.
        weirdBoxes.addAll(new ArrayList<>(BlockTags.FENCES.getStates()));
        weirdBoxes.addAll(new ArrayList<>(BlockTags.WALLS.getStates()));
        weirdBoxes.add(StateTypes.LECTERN);

        buggyBoxes.addAll(new ArrayList<>(BlockTags.DOORS.getStates()));
        buggyBoxes.addAll(new ArrayList<>(BlockTags.STAIRS.getStates()));
        buggyBoxes.add(StateTypes.CHEST);
        buggyBoxes.add(StateTypes.TRAPPED_CHEST);
        buggyBoxes.add(StateTypes.CHORUS_PLANT);

        // The client changes these block states around when placing blocks, temporary desync
        buggyBoxes.add(StateTypes.KELP);
        buggyBoxes.add(StateTypes.KELP_PLANT);
        buggyBoxes.add(StateTypes.TWISTING_VINES);
        buggyBoxes.add(StateTypes.TWISTING_VINES_PLANT);
        buggyBoxes.add(StateTypes.WEEPING_VINES);
        buggyBoxes.add(StateTypes.WEEPING_VINES_PLANT);
        buggyBoxes.add(StateTypes.REDSTONE_WIRE);
    }

    private final SimpleCollisionBox[] boxes = new SimpleCollisionBox[ComplexCollisionBox.DEFAULT_MAX_COLLISION_BOX_SIZE];
    protected int cancelVL;

    public BlockPlaceCheck(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        // config.yml spells it cancelvl and lookups are case-sensitive, cancelVL still read for configs written the old way
        this.cancelVL = config.getIntElse(getConfigName() + ".cancelvl", config.getIntElse(getConfigName() + ".cancelVL", getDefaultCancelVL()));
    }

    @Contract(pure = true)
    protected int getDefaultCancelVL() {
        return 5;
    }

    protected boolean shouldCancel() {
        return cancelVL >= 0 && violations >= cancelVL;
    }

    protected SimpleCollisionBox getCombinedBox(final BlockPlace place) {
        // Alright, instead of skidding AACAdditionsPro, let's just use bounding boxes
        Vector3i clicked = place.position;
        WrappedBlockState block = getClickedBlock(clicked);

        if (weirdBoxes.contains(block.getType()) || buggyBoxes.contains(block.getType())) {
            // Invert the box to give lenience
            return new SimpleCollisionBox(clicked.getX() + 1, clicked.getY() + 1, clicked.getZ() + 1, clicked.getX(), clicked.getY(), clicked.getZ());
        }

        int size = HitboxData.getBlockHitbox(
                player,
                place.material,
                player.getClientVersion(),
                block,
                true,
                clicked.getX(),
                clicked.getY(),
                clicked.getZ()
        ).downCast(boxes);

        SimpleCollisionBox combined = new SimpleCollisionBox(clicked.getX(), clicked.getY(), clicked.getZ());
        for (int i = 0; i < size; i++) {
            SimpleCollisionBox box = boxes[i];
            combined = new SimpleCollisionBox(
                    Math.max(box.minX, combined.minX),
                    Math.max(box.minY, combined.minY),
                    Math.max(box.minZ, combined.minZ),
                    Math.min(box.maxX, combined.maxX),
                    Math.min(box.maxY, combined.maxY),
                    Math.min(box.maxZ, combined.maxZ)
            );
        }

        return combined;
    }

    // A block they broke in the same tick is already gone, but it's still the one they clicked
    private WrappedBlockState getClickedBlock(Vector3i position) {
        WrappedBlockState block = player.compensatedWorld.getBlock(position);
        if (!block.getType().isAir() && !Materials.isNoPlaceLiquid(block.getType())) return block;

        int currentTick = GrimAPI.INSTANCE.getTickManager().currentTick;
        for (BlockModification broken : player.blockHistory.getRecentModifications(modification -> currentTick - modification.tick() < 2
                && modification.cause() == BlockModification.Cause.START_DIGGING && position.equals(modification.location()))) {
            block = broken.oldBlockContents();
        }
        return block;
    }
}
