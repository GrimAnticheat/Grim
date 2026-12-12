package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.blocks.connecting.DynamicHitboxFence;
import ac.grim.grimac.utils.collisions.blocks.connecting.DynamicHitboxPane;
import ac.grim.grimac.utils.collisions.blocks.connecting.DynamicHitboxWall;
import ac.grim.grimac.utils.collisions.datatypes.CollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.HexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.NoCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.nmsutil.Materials;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.util.Vector3i;
import org.jetbrains.annotations.Nullable;

public final class HitboxData {
    private static final DynamicHitboxFence FENCE = new DynamicHitboxFence();
    private static final DynamicHitboxPane PANE = new DynamicHitboxPane();
    private static final DynamicHitboxWall WALL = new DynamicHitboxWall();

    private HitboxData() {}

    public static CollisionBox getBlockHitbox(GrimPlayer player, StateType heldItem, ClientVersion version, WrappedBlockState block, boolean isTargetBlock, int x, int y, int z) {
        BlockGeometry.Entry entry = BlockGeometry.lookup(version, block);
        VanillaShape outline = entry == null ? null : entry.outline();
        return outline != null ? outline.at(x, y, z) : fallback(player, heldItem, version, block, isTargetBlock, x, y, z, entry);
    }

    public static SimpleCollisionBox getCombinedBox(GrimPlayer player, StateType heldItem, WrappedBlockState block, Vector3i pos) {
        ClientVersion version = player.getClientVersion();
        BlockGeometry.Entry entry = BlockGeometry.lookup(version, block);
        VanillaShape outline = entry == null ? null : entry.outline();
        SimpleCollisionBox bounds = new SimpleCollisionBox(pos.x, pos.y, pos.z);
        if (outline != null) {
            outline.intersectInto(bounds, pos.x, pos.y, pos.z);
            return bounds;
        }

        CollisionBox hitbox = fallback(player, heldItem, version, block, true, pos.x, pos.y, pos.z, entry);
        if (hitbox instanceof SimpleCollisionBox simple) {
            bounds.intersect(simple, 0, 0, 0);
        } else if (hitbox != NoCollisionBox.INSTANCE) {
            SimpleCollisionBox[] parts = new SimpleCollisionBox[ComplexCollisionBox.DEFAULT_MAX_COLLISION_BOX_SIZE];
            int count = hitbox.downCast(parts);
            for (int i = 0; i < count; i++) bounds.intersect(parts[i], 0, 0, 0);
        }
        return bounds;
    }

    private static CollisionBox fallback(GrimPlayer player, StateType heldItem, ClientVersion version, WrappedBlockState block,
                                         boolean isTargetBlock, int x, int y, int z, @Nullable BlockGeometry.Entry entry) {
        if (entry == null) return CollisionData.contextual(player, version, block, x, y, z, null);
        VanillaShape base = entry.outlineBase();
        return switch (entry.outlineHook()) {
            case OFFSET -> base.offsetAt(entry.flags(), x, y, z);
            case LIGHT -> heldItem == StateTypes.LIGHT ? new SimpleCollisionBox(x, y, z) : NoCollisionBox.INSTANCE;
            // Holding scaffolding targets it as a whole block.
            case SCAFFOLDING -> heldItem == StateTypes.SCAFFOLDING ? new SimpleCollisionBox(x, y, z) : base.at(x, y, z);
            // BEWARE OF https://bugs.mojang.com/browse/MC-85109 FOR 1.8 PLAYERS
            // 1.8 Brewing Stand hitbox is a fullblock until it is hit sometimes, can be caused be restarting client and joining server
            case BREWING_STAND -> isTargetBlock && version == ClientVersion.V_1_8
                    ? base.at(x, y, z).union(new SimpleCollisionBox(x, y, z)) : base.at(x, y, z);
            case FENCE -> FENCE.fetch(player, heldItem, version, block, isTargetBlock, x, y, z).offset(x, y, z);
            case PANE -> PANE.fetch(player, heldItem, version, block, isTargetBlock, x, y, z).offset(x, y, z);
            case WALL -> WALL.fetch(player, heldItem, version, block, isTargetBlock, x, y, z).offset(x, y, z);
            case STAIRS, CHEST, DOOR_OR_CHORUS -> CollisionData.connected(entry.outlineHook(), player, version, block, x, y, z);
            case FENCE_GATE -> fenceGate(player, block, x, y, z).offset(x, y, z);
            // Redstone wire is very complex with its collision shapes and has many de-syncs
            case REDSTONE -> NoCollisionBox.INSTANCE;
            case VINE, SHULKER, MOVING_PISTON -> base.at(x, y, z);
            default -> throw new IllegalStateException("Unsupported outline hook " + entry.outlineHook());
        };
    }

    private static CollisionBox fenceGate(GrimPlayer player, WrappedBlockState data, int x, int y, int z) {
        // This technically should be taken from the block data/made multi-version/run block updates... but that's too far even for me
        // This way is so much easier and works unless the magic stick wand is used
        boolean isInWall;
        boolean isXAxis = data.getFacing() == BlockFace.WEST || data.getFacing() == BlockFace.EAST;
        if (isXAxis) {
            boolean zPosWall = Materials.isWall(player.compensatedWorld.getBlockType(x, y, z + 1));
            boolean zNegWall = Materials.isWall(player.compensatedWorld.getBlockType(x, y, z - 1));
            isInWall = zPosWall || zNegWall;
        } else {
            boolean xPosWall = Materials.isWall(player.compensatedWorld.getBlockType(x + 1, y, z));
            boolean xNegWall = Materials.isWall(player.compensatedWorld.getBlockType(x - 1, y, z));
            isInWall = xPosWall || xNegWall;
        }

        if (isInWall) {
            return isXAxis ? new HexCollisionBox(6.0D, 0.0D, 0.0D, 10.0D, 13.0D, 16.0D) : new HexCollisionBox(0.0D, 0.0D, 6.0D, 16.0D, 13.0D, 10.0D);
        }

        return isXAxis ? new HexCollisionBox(6.0D, 0.0D, 0.0D, 10.0D, 16.0D, 16.0D) : new HexCollisionBox(0.0D, 0.0D, 6.0D, 16.0D, 16.0D, 10.0D);
    }
}
