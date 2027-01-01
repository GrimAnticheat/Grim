package ac.grim.grimac.utils.chunks;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v1_16.Chunk_v1_9;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v1_7.Chunk_v1_7;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v1_8.Chunk_v1_8;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.PaletteType;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/**
 * The first block change in a shared section goes into a copy of it
 */
class ChunkSectionCacheTest {
    private static final int STONE = 1 << 4, COBBLESTONE = 4 << 4;
    private PacketEventsAPI<?> previousApi;

    @BeforeEach
    void setUp() {
        previousApi = PacketEvents.getAPI();
        final PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        final ServerManager server = mock(ServerManager.class);
        when(server.getVersion()).thenReturn(ServerVersion.getLatest());
        when(api.getServerManager()).thenReturn(server);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        PacketEvents.setAPI(api);
    }

    @AfterEach
    void tearDown() {
        PacketEvents.setAPI(previousApi);
    }

    private static Stream<Supplier<BaseChunk>> sections() {
        return Stream.of(Chunk_v1_18::new, () -> new Chunk_v1_9(0, PaletteType.CHUNK.create()), () -> new Chunk_v1_8(true), () -> new Chunk_v1_7(true, true));
    }

    private static BaseChunk filled(Supplier<BaseChunk> type, int height) {
        final BaseChunk section = type.get();
        section.set(0, 0, 0, 0);
        for (int i = 0; i < height * 256; i++) section.set(i & 15, i >> 8, i >> 4 & 15, STONE);
        return section;
    }

    private static void assertSame(BaseChunk expected, BaseChunk copy) {
        for (int i = 0; i < 4096; i++) assertEquals(expected.getBlockId(i & 15, i >> 8, i >> 4 & 15), copy.getBlockId(i & 15, i >> 8, i >> 4 & 15), "block " + i);
        assertEquals(expected.isEmpty(), copy.isEmpty(), "empty");
        if (expected instanceof Chunk_v1_18 a) assertEquals(a.getBlockCount(), ((Chunk_v1_18) copy).getBlockCount(), "block count");
    }

    @ParameterizedTest
    @MethodSource("sections")
    void copiesAreLikeTheOriginal(Supplier<BaseChunk> type) {
        for (int height : new int[]{0, 8, 16}) {
            final BaseChunk original = filled(type, height), copy = ChunkSectionCache.copySection(filled(type, height));
            assertSame(original, copy);

            original.set(3, 15, 5, COBBLESTONE);
            copy.set(3, 15, 5, COBBLESTONE);
            assertSame(original, copy);

            original.set(3, 0, 5, 0);
            copy.set(3, 0, 5, 0);
            assertSame(original, copy);
        }
    }
}
