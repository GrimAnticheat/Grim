package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;

/** Java BGEO v2.1. Retain the state palette for the server and share its shapes across players. */
public final class BlockGeometry {
    private static final String RESOURCE = "/block-geometry/vanilla-shapes-java.bgeo";
    private static final int LARGE_COLLISION = 1 << 18;
    private static final int OFFSET_COLLISION = 1 << 20;
    private static final int OFFSET_OUTLINE = 1 << 21;

    private record Entry(@Nullable VanillaShape collision, @Nullable VanillaShape outline, @Nullable VanillaShape interaction, boolean exceedsCube) {}

    private final Entry[] entries;
    private final short[] stateIds;

    private BlockGeometry(Entry[] entries, short[] stateIds) {
        this.entries = entries;
        this.stateIds = stateIds;
    }

    private static class ServerTable {
        private static final BlockGeometry INSTANCE = load(CompensatedWorld.blockVersion.getProtocolVersion());
    }

    public static @Nullable BlockGeometry forClient(ClientVersion client) {
        // CompensatedWorld's state IDs precede ViaVersion's per-client transformations.
        return client == CompensatedWorld.blockVersion ? ServerTable.INSTANCE : null;
    }

    static @Nullable VanillaShape movement(ClientVersion client, WrappedBlockState block) {
        BlockGeometry table = forClient(client);
        return table == null ? null : table.collision(client, block);
    }

    public @Nullable VanillaShape collision(ClientVersion client, WrappedBlockState block) {
        // These two Grim predictions depend on player state even for a static vanilla shape.
        if (client.isOlderThanOrEquals(ClientVersion.V_1_12_2)
                && (block.getType() == StateTypes.LILY_PAD
                || (client == ClientVersion.V_1_10 && block.getType() == StateTypes.FARMLAND))) return null;
        int id = block.getGlobalId();
        return id >= 0 && id < stateIds.length ? entries[stateIds[id]].collision : null;
    }

    public boolean exceedsCube(WrappedBlockState block) {
        int id = block.getGlobalId();
        return id >= 0 && id < stateIds.length && entries[stateIds[id]].exceedsCube;
    }

    @Nullable VanillaShape outline(WrappedBlockState block) {
        int id = block.getGlobalId();
        return id >= 0 && id < stateIds.length ? entries[stateIds[id]].outline : null;
    }

    public @Nullable VanillaShape interaction(WrappedBlockState block) {
        int id = block.getGlobalId();
        return id >= 0 && id < stateIds.length ? entries[stateIds[id]].interaction : null;
    }

    private static @Nullable BlockGeometry load(int protocol) {
        try (InputStream resource = BlockGeometry.class.getResourceAsStream(RESOURCE)) {
            if (resource == null) throw new IOException("Missing " + RESOURCE);
            return read(new DataInputStream(new BufferedInputStream(resource)), protocol);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read bundled Java block geometry", e);
        }
    }

    static @Nullable BlockGeometry read(DataInputStream in, int protocol) throws IOException {
        require(in.readInt() == 0x42474532 && in.readUnsignedShort() == 3, "Unsupported Java block geometry");
        int count = in.readUnsignedShort();
        require(count > 0 && count <= 127, "Invalid era count");
        in.skipNBytes(32); // generation manifest digest
        VanillaShape[] shapes = readShapes(in);
        int[] flags = new int[in.readUnsignedShort()];
        for (int i = 0; i < flags.length; i++) flags[i] = in.readInt();
        Entry[] entries = new Entry[in.readUnsignedShort()];
        require(entries.length > 0 && entries.length <= Short.MAX_VALUE, "Invalid tuple count");
        for (int i = 0; i < entries.length; i++) {
            int present = in.readUnsignedByte();
            require(present <= 15, "Unknown tuple fields");
            int collision = in.readShort();
            int flagsIndex = varInt(in);
            require(flagsIndex < flags.length, "Invalid geometry flags index");
            int outline = (present & 1) == 0 ? collision : in.readShort();
            int interaction = (present & 2) == 0 ? 0 : in.readShort();
            // The two remaining optional IDs are the base shapes for contextual hooks.
            in.skipNBytes(2L * Integer.bitCount(present >>> 2));
            require(collision < shapes.length && outline < shapes.length && interaction >= 0 && interaction < shapes.length,
                    "Invalid shape index");
            int flag = flags[flagsIndex];
            entries[i] = new Entry(collision < 0 || (flag & OFFSET_COLLISION) != 0 ? null : shapes[collision],
                    outline < 0 || (flag & OFFSET_OUTLINE) != 0 ? null : shapes[outline],
                    interaction == 0 ? null : shapes[interaction], (flag & LARGE_COLLISION) != 0);
        }

        short[][] eras = new short[count][];
        int previous = -1;
        int total = 0;
        short[] selected = null;
        for (int i = 0; i < count; i++) {
            int firstProtocol = in.readInt();
            int states = in.readInt();
            int base = in.readByte();
            require(firstProtocol > previous && states > 0 && states <= 131072 && base >= -1 && base < i, "Invalid era");
            total += states;
            require(total <= 2_000_000, "Too many block states");
            eras[i] = readStates(in, states, base < 0 ? null : eras[base], entries.length);
            if (firstProtocol <= protocol) selected = eras[i];
            previous = firstProtocol;
        }
        require(in.read() == -1, "Trailing geometry data");
        return selected == null || protocol > previous ? null : new BlockGeometry(entries, selected);
    }

    private static VanillaShape[] readShapes(DataInputStream in) throws IOException {
        double[] coordinates = new double[in.readUnsignedShort()];
        require(coordinates.length <= 256, "Invalid coordinate count");
        for (int i = 0; i < coordinates.length; i++) coordinates[i] = in.readDouble();
        SimpleCollisionBox[] boxes = new SimpleCollisionBox[in.readUnsignedShort()];
        double[] v = new double[6];
        for (int i = 0; i < boxes.length; i++) {
            for (int j = 0; j < v.length; j++) {
                int index = in.readUnsignedByte();
                require(index < coordinates.length, "Invalid coordinate index");
                v[j] = coordinates[index];
            }
            boxes[i] = new SimpleCollisionBox(v[0], v[1], v[2], v[3], v[4], v[5]);
        }
        VanillaShape[] singles = new VanillaShape[2 + in.readUnsignedShort()];
        singles[0] = new VanillaShape();
        singles[1] = new VanillaShape(new SimpleCollisionBox(0, 0, 0));
        for (int i = 2; i < singles.length; i++) singles[i] = new VanillaShape(readBox(in, boxes));
        VanillaShape[] shapes = Arrays.copyOf(singles, singles.length + in.readUnsignedShort());
        for (int i = singles.length; i < shapes.length; i++) {
            int size = in.readUnsignedByte();
            require(size >= 2 && size <= ComplexCollisionBox.DEFAULT_MAX_COLLISION_BOX_SIZE, "Invalid compound box count");
            SimpleCollisionBox[] parts = new SimpleCollisionBox[size];
            for (int j = 0; j < size; j++) parts[j] = readBox(in, boxes);
            shapes[i] = new VanillaShape(parts);
        }
        in.skipNBytes(shapes.length); // precomputed face masks
        return shapes;
    }

    private static SimpleCollisionBox readBox(DataInputStream in, SimpleCollisionBox[] boxes) throws IOException {
        int index = in.readUnsignedShort();
        require(index < boxes.length, "Invalid box index");
        return boxes[index];
    }

    private static short[] readStates(DataInputStream in, int size, short[] base, int tuples) throws IOException {
        short[] result = new short[size];
        int pos = 0;
        int ops = varInt(in);
        require(ops <= size, "Too many state runs");
        for (int i = 0; i < ops; i++) {
            int op = in.readUnsignedByte();
            int arg = varInt(in);
            int length = op == 3 ? 1 : varInt(in);
            require(length > 0 && length <= size - pos, "Invalid state run length");
            switch (op) {
                case 0 -> {
                    int shift = (arg >>> 1) ^ -(arg & 1);
                    int start = pos + shift;
                    require(base != null && start >= 0 && start <= base.length - length, "Invalid base copy");
                    System.arraycopy(base, start, result, pos, length);
                }
                case 1 -> {
                    require(arg > 0 && arg <= pos, "Invalid repeating state run");
                    for (int j = pos; j < pos + length; j++) result[j] = result[j - arg];
                }
                case 2, 3 -> {
                    require(arg < tuples, "Invalid state tuple");
                    Arrays.fill(result, pos, pos + length, (short) arg);
                }
                default -> throw new IOException("Unknown state run " + op);
            }
            pos += length;
        }
        require(pos == size, "Incomplete state palette");
        return result;
    }

    private static int varInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift <= 28; shift += 7) {
            int b = in.readUnsignedByte();
            require(shift < 28 || b <= 7, "Oversized geometry integer");
            value |= (b & 127) << shift;
            if (b < 128) return value;
        }
        throw new IOException("Unterminated geometry integer");
    }

    private static void require(boolean valid, String message) throws IOException {
        if (!valid) throw new IOException(message);
    }
}
