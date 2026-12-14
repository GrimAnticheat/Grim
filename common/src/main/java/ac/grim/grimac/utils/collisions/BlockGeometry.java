package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Java BGEO v2.1. All protocol palettes share one set of immutable shapes. */
public final class BlockGeometry {
    private static final String RESOURCE = "/block-geometry/vanilla-shapes-java.bgeo";
    private static final int LARGE_COLLISION = 1 << 18;
    private static final short UNRESOLVED = -1;
    private static final short UNKNOWN = -2;
    private static final VarHandle TRANSLATED_INDEX = MethodHandles.arrayElementVarHandle(short[].class);

    // BGEO v3 encodes runtime hooks as negative shape IDs, in this wire order.
    enum Hook {
        STATIC, SCAFFOLDING, POWDER_SNOW, LAVA, OFFSET, SHULKER, MOVING_PISTON, LILY_PAD, FARMLAND,
        BREWING_STAND, FENCE, PANE, WALL, STAIRS, CHEST, DOOR_OR_CHORUS, REDSTONE, FENCE_GATE, VINE, LIGHT;

        private static final Hook[] BY_ID = values();

        static Hook decode(int id) throws IOException {
            require(id > -BY_ID.length, "Unknown geometry hook");
            return id < 0 ? BY_ID[-id] : STATIC;
        }
    }

    public record Entry(@Nullable VanillaShape collision, @Nullable VanillaShape outline, @Nullable VanillaShape interaction,
                        Hook movementHook, Hook outlineHook, VanillaShape movementBase, VanillaShape outlineBase, int flags) {
        public boolean exceedsCube() {
            return (flags & LARGE_COLLISION) != 0;
        }

        boolean needsNeighbors() {
            return switch (movementHook) {
                case FENCE, PANE, WALL, STAIRS, CHEST, DOOR_OR_CHORUS -> true;
                default -> false;
            };
        }
    }

    private record Archive(Entry[] entries, int[] protocols, short[][] palettes) {
        private short[] palette(int protocol) {
            if (protocol > protocols[protocols.length - 1]) return null;
            int index = Arrays.binarySearch(protocols, protocol);
            if (index < 0) index = -index - 2;
            return index < 0 ? null : palettes[index];
        }

        BlockGeometry view(ClientVersion server, ClientVersion client) {
            short[] source = palette(server.getProtocolVersion());
            short[] target = palette(client.getProtocolVersion());
            if (target == null || source == null) return null;
            BlockStateTranslation translation = source == target ? null : new BlockStateTranslation(server, client, source.length);
            short[] legacy = server.isOlderThan(ClientVersion.V_1_13) && client.isNewerThanOrEquals(ClientVersion.V_1_13) ? source : null;
            return new BlockGeometry(entries, target, translation, legacy);
        }
    }

    private final Entry[] entries;
    private final short[] stateIds;
    private final @Nullable BlockStateTranslation translation;
    private final short @Nullable [] translated;

    private BlockGeometry(Entry[] entries, short[] stateIds, @Nullable BlockStateTranslation translation, short @Nullable [] legacy) {
        this.entries = entries;
        this.stateIds = stateIds;
        this.translation = translation;
        if (translation == null) {
            this.translated = null;
        } else {
            this.translated = new short[translation.size()];
            Arrays.fill(translated, UNRESOLVED);
            // Older worlds do not store the connection properties of fences, doors, stairs, etc.
            if (legacy != null) {
                for (int id = 0; id < legacy.length; id++) {
                    if (entries[legacy[id]].needsNeighbors()) translated[id] = legacy[id];
                }
            }
        }
    }

    private static final class Tables {
        static final Archive ARCHIVE = load();
        static final ClientVersion SERVER = CompensatedWorld.blockVersion;
        static final BlockGeometry MISSING = new BlockGeometry(ARCHIVE.entries, new short[0], null, null);
        static final BlockGeometry NATIVE = ARCHIVE.view(SERVER, SERVER);
        static final AtomicReferenceArray<BlockGeometry> CLIENTS = new AtomicReferenceArray<>(ClientVersion.values().length);
    }

    public static @Nullable BlockGeometry forClient(ClientVersion client) {
        if (client == Tables.SERVER) return Tables.NATIVE;
        int index = client.ordinal();
        while (true) {
            BlockGeometry geometry = Tables.CLIENTS.get(index);
            if (geometry == Tables.MISSING) return null;
            if (geometry != null && (geometry.translation == null || !geometry.translation.needsRefresh())) return geometry;
            // Do not keep provisional mappings if a client arrives before Via finishes loading.
            BlockGeometry ready = Tables.ARCHIVE.view(Tables.SERVER, client);
            if (Tables.CLIENTS.compareAndSet(index, geometry, ready == null ? Tables.MISSING : ready)) return ready;
        }
    }

    static @Nullable Entry lookup(ClientVersion client, WrappedBlockState block) {
        BlockGeometry table = forClient(client);
        return table == null ? null : table.entry(block.getGlobalId());
    }

    public @Nullable Entry entry(int id) {
        if (translated == null) return id >= 0 && id < stateIds.length ? entries[stateIds[id]] : null;
        if (id < 0 || id >= translated.length) return null;
        // Only a scalar index is published here. The immutable entries already belong to this view.
        short index = (short) TRANSLATED_INDEX.getOpaque(translated, id);
        if (index == UNRESOLVED) {
            int mapped = translation.translate(id);
            index = mapped >= 0 && mapped < stateIds.length ? stateIds[mapped] : UNKNOWN;
            TRANSLATED_INDEX.setOpaque(translated, id, index);
        }
        return index == UNKNOWN ? null : entries[index];
    }

    static WrappedBlockState clientState(ClientVersion version, WrappedBlockState block) {
        BlockGeometry table = forClient(version);
        if (table == null || table.translation == null) return block;
        int id = table.translation.translate(block.getGlobalId());
        return id < 0 ? block : WrappedBlockState.getByGlobalId(version, id, false);
    }

    public static @Nullable VanillaShape movement(ClientVersion client, WrappedBlockState block) {
        Entry entry = lookup(client, block);
        return entry == null ? null : entry.collision;
    }

    public @Nullable VanillaShape collision(int id) {
        Entry entry = entry(id);
        return entry == null ? null : entry.collision;
    }

    public @Nullable VanillaShape collision(WrappedBlockState block) {
        return collision(block.getGlobalId());
    }

    public @Nullable VanillaShape outline(WrappedBlockState block) {
        Entry entry = entry(block.getGlobalId());
        return entry == null ? null : entry.outline;
    }

    public @Nullable VanillaShape interaction(WrappedBlockState block) {
        Entry entry = entry(block.getGlobalId());
        return entry == null ? null : entry.interaction;
    }

    private static Archive load() {
        try (InputStream resource = BlockGeometry.class.getResourceAsStream(RESOURCE)) {
            if (resource == null) throw new IOException("Missing " + RESOURCE);
            return readArchive(new DataInputStream(new BufferedInputStream(resource)));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read bundled Java block geometry", e);
        }
    }

    static @Nullable BlockGeometry read(DataInputStream in, int protocol) throws IOException {
        Archive archive = readArchive(in);
        short[] palette = archive.palette(protocol);
        return palette == null ? null : new BlockGeometry(archive.entries, palette, null, null);
    }

    private static Archive readArchive(DataInputStream in) throws IOException {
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
            int movementBase = (present & 4) == 0 ? 0 : in.readUnsignedShort();
            int outlineBase = (present & 8) == 0 ? 0 : in.readUnsignedShort();
            require(collision < shapes.length && outline < shapes.length
                    && interaction >= 0 && interaction < shapes.length && movementBase < shapes.length
                    && outlineBase < shapes.length, "Invalid shape index");
            entries[i] = new Entry(collision < 0 ? null : shapes[collision], outline < 0 ? null : shapes[outline],
                    interaction == 0 ? null : shapes[interaction], Hook.decode(collision), Hook.decode(outline),
                    shapes[movementBase], shapes[outlineBase], flags[flagsIndex]);
        }

        int[] protocols = new int[count];
        short[][] eras = new short[count][];
        int previous = -1;
        int total = 0;
        for (int i = 0; i < count; i++) {
            int firstProtocol = in.readInt();
            int states = in.readInt();
            int base = in.readByte();
            require(firstProtocol > previous && states > 0 && states <= 131072 && base >= -1 && base < i, "Invalid era");
            total += states;
            require(total <= 2_000_000, "Too many block states");
            eras[i] = readStates(in, states, base < 0 ? null : eras[base], entries.length);
            protocols[i] = firstProtocol;
            previous = firstProtocol;
        }
        require(in.read() == -1, "Trailing geometry data");
        return new Archive(entries, protocols, eras);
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
        int singles = 2 + in.readUnsignedShort();
        SimpleCollisionBox[][] parts = new SimpleCollisionBox[singles][];
        parts[0] = new SimpleCollisionBox[0];
        parts[1] = new SimpleCollisionBox[]{new SimpleCollisionBox(0, 0, 0)};
        for (int i = 2; i < singles; i++) parts[i] = new SimpleCollisionBox[]{readBox(in, boxes)};
        parts = Arrays.copyOf(parts, singles + in.readUnsignedShort());
        for (int i = singles; i < parts.length; i++) {
            int size = in.readUnsignedByte();
            require(size >= 2 && size <= ComplexCollisionBox.DEFAULT_MAX_COLLISION_BOX_SIZE, "Invalid compound box count");
            parts[i] = new SimpleCollisionBox[size];
            for (int j = 0; j < size; j++) parts[i][j] = readBox(in, boxes);
        }

        VanillaShape[] shapes = new VanillaShape[parts.length];
        for (int i = 0; i < shapes.length; i++) {
            int faceMask = in.readUnsignedByte();
            require(faceMask <= 0x3F, "Invalid full face mask");
            shapes[i] = new VanillaShape(parts[i], faceMask);
        }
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
