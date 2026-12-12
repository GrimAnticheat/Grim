package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.movementtick.MovementTickerStrider;
import ac.grim.grimac.utils.collisions.blocks.DoorHandler;
import ac.grim.grimac.utils.collisions.blocks.DynamicChest;
import ac.grim.grimac.utils.collisions.blocks.DynamicChorusPlant;
import ac.grim.grimac.utils.collisions.blocks.DynamicStair;
import ac.grim.grimac.utils.collisions.blocks.connecting.DynamicCollisionFence;
import ac.grim.grimac.utils.collisions.blocks.connecting.DynamicCollisionPane;
import ac.grim.grimac.utils.collisions.blocks.connecting.DynamicCollisionWall;
import ac.grim.grimac.utils.collisions.datatypes.CollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.HexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.NoCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.packetentity.PacketEntityStrider;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import org.jetbrains.annotations.Nullable;

/** Static shapes come from the client palette. Only contextual shapes need a world or entity lookup. */
public final class CollisionData {
    private static final DynamicCollisionFence FENCE = new DynamicCollisionFence();
    private static final DynamicCollisionPane PANE = new DynamicCollisionPane();
    private static final DynamicCollisionWall WALL = new DynamicCollisionWall();
    private static final DynamicStair STAIRS = new DynamicStair();
    private static final DynamicChest CHEST = new DynamicChest();
    private static final DynamicChorusPlant CHORUS = new DynamicChorusPlant();
    public static final DoorHandler DOOR = new DoorHandler();

    private CollisionData() {}

    public static boolean isFullBlock(GrimPlayer player, WrappedBlockState block) {
        return isFullBlock(player, block, 0, 0, 0);
    }

    public static boolean isFullBlock(GrimPlayer player, WrappedBlockState block, int x, int y, int z) {
        ClientVersion version = player.getClientVersion();
        BlockGeometry.Entry entry = BlockGeometry.lookup(version, block);
        VanillaShape shape = entry == null ? null : entry.collision();
        return shape != null ? shape.isFullBlock() : contextual(player, version, block, x, y, z, entry).isFullBlock();
    }

    public static boolean isEmpty(GrimPlayer player, WrappedBlockState block, int x, int y, int z) {
        ClientVersion version = player.getClientVersion();
        BlockGeometry.Entry entry = BlockGeometry.lookup(version, block);
        VanillaShape shape = entry == null ? null : entry.collision();
        return shape != null ? shape.isEmpty() : contextual(player, version, block, x, y, z, entry).isNull();
    }

    public static boolean intersects(GrimPlayer player, WrappedBlockState block, int x, int y, int z, SimpleCollisionBox query) {
        ClientVersion version = player.getClientVersion();
        BlockGeometry.Entry entry = BlockGeometry.lookup(version, block);
        VanillaShape shape = entry == null ? null : entry.collision();
        return shape != null ? shape.isIntersected(query, x, y, z) : contextual(player, version, block, x, y, z, entry).isIntersected(query);
    }

    public static boolean isSideFullBlock(GrimPlayer player, WrappedBlockState block, BlockFace direction) {
        ClientVersion version = player.getClientVersion();
        BlockGeometry.Entry entry = BlockGeometry.lookup(version, block);
        VanillaShape shape = entry == null ? null : entry.collision();
        return shape != null ? shape.covers(direction.getOppositeFace())
                : contextual(player, version, block, 0, 0, 0, entry).isSideFullBlock(direction);
    }

    public static CollisionBox getMovementCollisionBox(GrimPlayer player, ClientVersion version, WrappedBlockState block, int x, int y, int z) {
        BlockGeometry.Entry entry = BlockGeometry.lookup(version, block);
        VanillaShape shape = entry == null ? null : entry.collision();
        return shape != null ? shape.at(x, y, z) : contextual(player, version, block, x, y, z, entry);
    }

    public static int writeMovementBoxes(GrimPlayer player, ClientVersion version, WrappedBlockState block, SimpleCollisionBox[] output) {
        BlockGeometry.Entry entry = BlockGeometry.lookup(version, block);
        VanillaShape shape = entry == null ? null : entry.collision();
        return shape != null ? shape.writeBoxes(output) : contextual(player, version, block, 0, 0, 0, entry).downCast(output);
    }

    public static CollisionBox contextual(GrimPlayer player, ClientVersion version, WrappedBlockState block,
                                          int x, int y, int z, @Nullable BlockGeometry.Entry entry) {
        if (entry == null) return block.getType().isSolid() ? new SimpleCollisionBox(x, y, z) : NoCollisionBox.INSTANCE;
        VanillaShape base = entry.movementBase();
        switch (entry.movementHook()) {
            case OFFSET:
                return base.offsetAt(entry.flags(), x, y, z);
            case SHULKER, MOVING_PISTON:
                return base.at(x, y, z);
            case SCAFFOLDING:
                if (player.lastY > y + 1 - 1e-5 && !player.isSneaking) return base.at(x, y, z);
                WrappedBlockState scaffolding = BlockGeometry.clientState(version, block);
                return scaffolding.getDistance() != 0 && scaffolding.isBottom() && player.lastY > y - 1e-5
                        ? new HexCollisionBox(0, 0, 0, 16, 2, 16).offset(x, y, z) : NoCollisionBox.INSTANCE;
            case POWDER_SNOW:
                return powderSnow(player, version, y).offset(x, y, z);
            case LAVA:
                if (MovementTickerStrider.isAbove(player) && player.compensatedEntities.self.getRiding() instanceof PacketEntityStrider
                        && BlockGeometry.clientState(version, block).getLevel() == 0) {
                    return new HexCollisionBox(0, 0, 0, 16, 8, 16).offset(x, y, z);
                }
                return NoCollisionBox.INSTANCE;
            case LILY_PAD:
                // Boats break lilypads client sided on 1.12- clients.
                return player.inVehicle() && player.compensatedEntities.self.getRiding().isBoat
                        ? NoCollisionBox.INSTANCE : base.at(x, y, z);
            case FARMLAND:
                // Thanks Mojang for changing block collisions without changing protocol version!
                // Anyways, let a 1.10/1.10.1/1.10.2 client decide what farmland collision box it uses
                return Math.abs(player.y % 1.0) < .001 ? new SimpleCollisionBox(x, y, z) : base.at(x, y, z);
            default:
                return connected(entry.movementHook(), player, version, block, x, y, z);
        }
    }

    static CollisionBox connected(BlockGeometry.Hook hook, GrimPlayer player, ClientVersion version, WrappedBlockState block, int x, int y, int z) {
        // The neighboring blocks and multi-block halves are still in the world's palette.
        CollisionBox box = switch (hook) {
            case FENCE -> FENCE.fetch(player, version, block, x, y, z);
            case PANE -> PANE.fetch(player, version, block, x, y, z);
            case WALL -> WALL.fetch(player, version, block, x, y, z);
            case STAIRS -> STAIRS.fetch(player, version, block, x, y, z);
            case CHEST -> CHEST.fetch(player, version, block, x, y, z);
            case DOOR_OR_CHORUS -> block.getType() == StateTypes.CHORUS_PLANT
                    ? CHORUS.fetch(player, version, block, x, y, z) : DOOR.fetch(player, version, block, x, y, z);
            default -> throw new IllegalStateException("Unsupported movement hook " + hook);
        };
        return box.offset(x, y, z);
    }

    private static CollisionBox powderSnow(GrimPlayer player, ClientVersion version, int y) {
        // If fall distance greater than 2.5, 0.899999 box
        if (player.fallDistance > 2.5) {
            // TODO: this is technically incorrect (1.21.4)
            return version == ClientVersion.V_1_21_4 ?
                    new SimpleCollisionBox(0, 0, 0, 1, 1, 1, true)
                    : new SimpleCollisionBox(0.0, 0.0, 0.0, 1.0, 0.9, 1.0, false);
        }

        ItemStack boots = player.inventory.getBoots();
        if (player.lastY > y + 1 - 1e-5 && boots != null && boots.getType() == ItemTypes.LEATHER_BOOTS && !player.isSneaking && !player.inVehicle())
            return new SimpleCollisionBox(0, 0, 0, 1, 1, 1, true);

        return NoCollisionBox.INSTANCE;
    }
}
