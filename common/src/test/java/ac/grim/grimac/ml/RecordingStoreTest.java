package ac.grim.grimac.ml;

import ac.grim.grimac.testing.LoggerStub;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

class RecordingStoreTest {
    private static final RecordingStore.Limits LIMITS = new RecordingStore.Limits(2, 1 << 20, TimeUnit.DAYS.toMillis(30));

    @TempDir
    private Path root;
    private RecordingStore store;
    private LoggerStub logger;

    @BeforeEach
    void setUp() throws Exception {
        logger = new LoggerStub();
    }

    @AfterEach
    void close() throws Exception {
        if (store != null) store.shutdown();
        logger.close();
    }

    private static byte[] window(int ticks, int seed) {
        byte[] bytes = new byte[ticks * CombatSchema.TICK_BYTES];
        new Random(seed).nextBytes(bytes);
        return bytes;
    }

    private RecordingInfo info(UUID player) {
        return new RecordingInfo("session", store.hash(player), 769, "1.21.4", "manual");
    }

    private Path file(String name) {
        return root.resolve("recordings").resolve(name);
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile).toList();
        }
    }

    private Map<String, Object> read(String id) throws IOException {
        return new Yaml().load(Files.readString(file(id + ".json")));
    }

    @Test
    void writesReadableVersionedWindows() throws Exception {
        store = new RecordingStore(root, LIMITS);
        String id = store.open(info(UUID.randomUUID()));
        byte[] first = window(200, 1);
        byte[] second = window(7, 2);
        store.append(id, first, 45);
        store.append(id, second, 50);
        store.close(id);
        store.shutdown();

        try (DataInputStream input = new DataInputStream(new GZIPInputStream(Files.newInputStream(file(id + ".gmr"))))) {
            assertEquals(RecordingStore.MAGIC, input.readInt());
            assertEquals(RecordingStore.FORMAT_VERSION, input.readShort());
            assertEquals(CombatSchema.VERSION, input.readShort());
            assertEquals(45, input.readInt());
            assertEquals(200, input.readInt());
            assertArrayEquals(first, input.readNBytes(first.length));
            assertEquals(50, input.readInt());
            assertEquals(7, input.readInt());
            assertArrayEquals(second, input.readNBytes(second.length));
            assertEquals(-1, input.read());
        }
        Map<String, Object> saved = read(id);
        assertEquals(2, saved.get("windows"));
        assertEquals("UNREVIEWED", saved.get("label"));
        assertEquals(769, saved.get("clientProtocol"));
    }

    @Test
    void neverStoresTheUuid() throws Exception {
        UUID player = UUID.randomUUID();
        store = new RecordingStore(root, LIMITS);
        String hash = store.hash(player);
        String id = store.open(info(player));
        store.append(id, window(1, 1), 0);
        store.close(id);
        store.shutdown();

        for (Path file : files()) {
            String content = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
            assertFalse(content.contains(player.toString()), file.toString());
            assertFalse(content.contains(player.toString().replace("-", "")), file.toString());
        }
        store = new RecordingStore(root, LIMITS);
        assertEquals(hash, store.hash(player));
        assertNotEquals(hash, new RecordingStore(root.resolve("other"), LIMITS).hash(player));
    }

    @Test
    void labelsOnlyKnownRecordings() throws Exception {
        store = new RecordingStore(root, LIMITS);
        String id = store.open(info(UUID.randomUUID()));
        store.append(id, window(1, 1), 0);
        store.close(id);
        assertTrue(store.label(id, RecordingLabel.CHEAT, "aim").get(5, TimeUnit.SECONDS));
        assertEquals("CHEAT", read(id).get("label"));
        assertEquals("aim", read(id).get("cheatType"));
        assertFalse(store.label("0123456789ab", RecordingLabel.CHEAT, null).get(5, TimeUnit.SECONDS));
        assertFalse(store.label("../../salt", RecordingLabel.CHEAT, null).get(5, TimeUnit.SECONDS));
    }

    @Test
    void limitsActiveRecordings() throws Exception {
        store = new RecordingStore(root, LIMITS);
        assertNotNull(store.open(info(UUID.randomUUID())));
        assertNotNull(store.open(info(UUID.randomUUID())));
        assertNull(store.open(info(UUID.randomUUID())));
    }

    @Test
    void emptyRecordingsAreRemoved() throws Exception {
        store = new RecordingStore(root, LIMITS);
        String id = store.open(info(UUID.randomUUID()));
        store.close(id);
        store.shutdown();
        assertFalse(Files.exists(file(id + ".gmr")));
        assertFalse(Files.exists(file(id + ".json")));
        assertEquals(0, store.activeCount());
    }

    @Test
    void fullQueueDropsAndCounts() throws Exception {
        store = new RecordingStore(root, new RecordingStore.Limits(2, 1L << 30, TimeUnit.DAYS.toMillis(30)));
        String id = store.open(info(UUID.randomUUID()));
        int total = 20_000;
        byte[] window = window(200, 1);
        for (int i = 0; i < total; i++) store.append(id, window, 0);
        store.close(id);
        store.shutdown();
        Map<String, Object> saved = read(id);
        assertTrue(store.droppedWindows() > 0);
        assertEquals((int) store.droppedWindows(), saved.get("droppedWindows"));
        assertEquals(total, (int) saved.get("windows") + (int) saved.get("droppedWindows"));
    }

    private String save(RecordingLabel label, long ageDays) throws Exception {
        String id = store.open(info(UUID.randomUUID()));
        store.append(id, window(200, 3), 0);
        store.close(id);
        assertTrue(store.label(id, label, null).get(5, TimeUnit.SECONDS));
        Files.setLastModifiedTime(file(id + ".gmr"), FileTime.fromMillis(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(ageDays)));
        return id;
    }

    @Test
    void retentionAndSizeLimitsDeleteTheRightFiles() throws Exception {
        store = new RecordingStore(root, LIMITS);
        String expired = save(RecordingLabel.LEGIT, 40);
        String labelled = save(RecordingLabel.CHEAT, 20);
        String unreviewed = save(RecordingLabel.UNREVIEWED, 10);
        String newest = save(RecordingLabel.UNREVIEWED, 1);
        Path unrelated = file("notes.gmr");
        Files.writeString(unrelated, "keep");

        store.setLimits(new RecordingStore.Limits(2, Files.size(file(labelled + ".gmr")) * 5 / 2, TimeUnit.DAYS.toMillis(30)));
        store.shutdown();

        assertFalse(Files.exists(file(expired + ".gmr")));
        assertTrue(Files.exists(file(labelled + ".gmr")));
        assertFalse(Files.exists(file(unreviewed + ".gmr")));
        assertFalse(Files.exists(file(unreviewed + ".json")));
        assertTrue(Files.exists(file(newest + ".gmr")));
        assertTrue(Files.exists(unrelated));
    }

    @Test
    void stopsWhenLabelledDataFillsTheLimit() throws Exception {
        store = new RecordingStore(root, LIMITS);
        String labelled = save(RecordingLabel.CHEAT, 1);
        store.setLimits(new RecordingStore.Limits(2, 100, TimeUnit.DAYS.toMillis(30)));
        String id = store.open(info(UUID.randomUUID()));
        store.append(id, window(200, 1), 0);
        store.shutdown();
        assertTrue(Files.exists(file(labelled + ".gmr")));
        assertFalse(Files.exists(file(id + ".gmr")));
        assertEquals(0, store.activeCount());
    }
}
