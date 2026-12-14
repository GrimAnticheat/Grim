package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.utils.viaversion.ViaVersionUtil;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.data.MappingData;
import com.viaversion.viaversion.api.data.Mappings;
import com.viaversion.viaversion.api.protocol.ProtocolPathEntry;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.IntUnaryOperator;

/** One server palette, one client protocol. Only the state ID is cacheable for contextual blocks. */
final class BlockStateTranslation {
    private final ClientVersion server;
    private final ClientVersion client;
    private final AtomicIntegerArray ids;
    private final @Nullable IntUnaryOperator map;
    private final boolean waitingForVia;

    BlockStateTranslation(ClientVersion server, ClientVersion client, int size) {
        this.server = server;
        this.client = client;
        this.ids = new AtomicIntegerArray(size);
        this.waitingForVia = ViaVersionUtil.isAvailable && !ViaPath.ready();
        this.map = ViaVersionUtil.isAvailable && !waitingForVia ? ViaPath.create(server, client) : null;
    }

    boolean needsRefresh() {
        return waitingForVia && ViaPath.ready();
    }

    int size() {
        return ids.length();
    }

    int translate(int id) {
        if (id == 0) return 0;
        if (id < 0 || id >= ids.length()) return -1;
        int cached = ids.get(id);
        if (cached == 0) {
            int mapped = map == null ? -1 : map.applyAsInt(id);
            if (mapped < 0) mapped = matchState(id);
            // Zero is uninitialized. Cache explicit air replacements separately from missing mappings.
            cached = mapped < 0 ? -1 : mapped + 1;
            ids.set(id, cached);
        }
        return cached < 0 ? -1 : cached - 1;
    }

    private int matchState(int id) {
        WrappedBlockState state = WrappedBlockState.getByGlobalId(server, id, false);
        if (state.getType() == StateTypes.AIR) return -1;
        WrappedBlockState exact = WrappedBlockState.getByString(client, state.toString(), false);
        if (exact.getType() == state.getType()) return exact.getGlobalId();
        WrappedBlockState base = WrappedBlockState.getDefaultState(client, state.getType(), false);
        if (base.getType() != state.getType()) return -1;

        // A property may have been added or dropped between the two palettes, e.g. waterlogged.
        // Match common properties in the target's order rather than losing slab half or stair facing.
        String target = base.toString();
        int open = target.indexOf('[');
        if (open < 0) return base.getGlobalId();
        String source = state.toString().replace('[', ',');
        StringBuilder key = new StringBuilder(target.substring(0, open + 1));
        for (String property : target.substring(open + 1, target.length() - 1).split(",")) {
            if (key.length() != open + 1) key.append(',');
            String prefix = property.substring(0, property.indexOf('=') + 1);
            int start = source.indexOf("," + prefix);
            if (start == -1) {
                key.append(property);
            } else {
                int end = source.indexOf(',', start + 1);
                key.append(source, start + 1, end == -1 ? source.length() - 1 : end);
            }
        }
        WrappedBlockState projected = WrappedBlockState.getByString(client, key.append(']').toString(), false);
        return projected.getType() == state.getType() ? projected.getGlobalId() : base.getGlobalId();
    }

    // Keep optional Via classes out of the linkage path on standalone servers.
    private static final class ViaPath {
        static boolean ready() {
            return Via.isLoaded() && Via.getManager().getProtocolManager().hasLoadedMappings();
        }

        static @Nullable IntUnaryOperator create(ClientVersion server, ClientVersion client) {
            List<ProtocolPathEntry> path = Via.getManager().getProtocolManager().getProtocolPath(
                    ProtocolVersion.getProtocol(client.getProtocolVersion()), ProtocolVersion.getProtocol(server.getProtocolVersion()));
            if (path == null) return null;
            List<IntUnaryOperator> steps = new ArrayList<>();
            // Via returns the path in client-to-server order. Blocks travel in the other direction.
            for (int i = path.size() - 1; i >= 0; i--) {
                ProtocolPathEntry step = path.get(i);
                MappingData data = step.protocol().getMappingData();
                if (data == null) continue;
                if (data.getBlockStateMappings() != null) {
                    steps.add(data::getNewBlockStateId);
                } else if (step.outputProtocolVersion().equals(ProtocolVersion.v1_12_2)
                        && client.isNewerThanOrEquals(ClientVersion.V_1_13) && data.getBlockMappings() != null) {
                    // The flattening step takes (block ID << 4) | metadata.
                    Mappings blocks = data.getBlockMappings();
                    steps.add(id -> {
                        int mapped = blocks.getNewId(id);
                        return mapped == -1 ? blocks.getNewId(id & ~15) : mapped;
                    });
                }
            }
            if (steps.isEmpty()) return null;
            IntUnaryOperator[] mappings = steps.toArray(IntUnaryOperator[]::new);
            return id -> {
                for (IntUnaryOperator step : mappings) {
                    id = step.applyAsInt(id);
                    if (id < 0) break;
                }
                return id;
            };
        }
    }
}
