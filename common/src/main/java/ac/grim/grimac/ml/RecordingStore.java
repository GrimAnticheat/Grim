package ac.grim.grimac.ml;

import ac.grim.grimac.utils.anticheat.LogUtil;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

public final class RecordingStore {
    public static final int FORMAT_VERSION = 1;
    static final int MAGIC = 0x47524D4C;
    static final int MAX_PENDING_WINDOWS = 256;
    private static final int SALT_BYTES = 32;
    private static final long CLEANUP_INTERVAL = TimeUnit.HOURS.toMillis(1);
    private static final Pattern ID = Pattern.compile("[0-9a-f]{12}");
    private static final String DATA_SUFFIX = ".gmr";
    private static final String INFO_SUFFIX = ".json";
    private static final Gson GSON = new Gson();

    public record Limits(int maxActive, long maxBytes, long maxAgeMillis) {}

    public record Status(int saved, int unreviewed, long bytes) {}

    @FunctionalInterface
    private interface Task {
        void run() throws IOException;
    }

    private static final class OpenRecording {
        final RecordingInfo info;
        final DataOutputStream output;

        OpenRecording(RecordingInfo info, DataOutputStream output) {
            this.info = info;
            this.output = output;
        }
    }

    private final Path directory;
    private final byte[] salt;
    private final SecureRandom random = new SecureRandom();
    private final LinkedBlockingQueue<Task> tasks = new LinkedBlockingQueue<>();
    private final AtomicInteger pendingWindows = new AtomicInteger();
    private final AtomicLong droppedWindows = new AtomicLong();
    private final Set<String> active = ConcurrentHashMap.newKeySet();
    private final Map<String, AtomicInteger> droppedByRecording = new ConcurrentHashMap<>();
    private final Map<String, OpenRecording> open = new HashMap<>();
    private final Thread writer;
    private volatile Limits limits;
    private volatile Status status = new Status(0, 0, 0);
    private volatile boolean running = true;
    private long lastCleanup;

    public RecordingStore(@NotNull Path root, @NotNull Limits limits) throws IOException {
        this.directory = root.resolve("recordings");
        this.limits = limits;
        Files.createDirectories(directory);
        this.salt = loadSalt(root.resolve("salt"));
        this.writer = new Thread(this::runWriter, "Grim ML recorder");
        writer.setDaemon(true);
        tasks.add(this::cleanUp);
        writer.start();
    }

    private byte[] loadSalt(Path file) throws IOException {
        if (Files.exists(file)) {
            byte[] existing = Files.readAllBytes(file);
            if (existing.length == SALT_BYTES) return existing;
            throw new IOException("Invalid salt file " + file);
        }
        byte[] created = new byte[SALT_BYTES];
        random.nextBytes(created);
        Files.write(file, created, StandardOpenOption.CREATE_NEW);
        return created;
    }

    public void setLimits(@NotNull Limits limits) {
        this.limits = limits;
        tasks.add(this::cleanUp);
    }

    public @NotNull String hash(@NotNull UUID player) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt, "HmacSHA256"));
            byte[] digest = mac.doFinal(player.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public @NotNull String randomId() {
        byte[] bytes = new byte[6];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    public @Nullable String open(@NotNull RecordingInfo info) {
        synchronized (active) {
            if (!running || active.size() >= limits.maxActive()) return null;
            info.id = randomId();
            active.add(info.id);
        }
        info.startedAt = TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis());
        droppedByRecording.put(info.id, new AtomicInteger());
        tasks.add(() -> openFile(info));
        return info.id;
    }

    public void append(@NotNull String id, byte @NotNull [] ticks, int ping) {
        if (!running || pendingWindows.incrementAndGet() > MAX_PENDING_WINDOWS) {
            if (running) pendingWindows.decrementAndGet();
            droppedWindows.incrementAndGet();
            AtomicInteger dropped = droppedByRecording.get(id);
            if (dropped != null) dropped.incrementAndGet();
            return;
        }
        tasks.add(() -> {
            pendingWindows.decrementAndGet();
            writeWindow(id, ticks, ping);
        });
    }

    public void close(@NotNull String id) {
        tasks.add(() -> closeFile(id));
    }

    public @NotNull CompletableFuture<Boolean> label(@NotNull String id, @NotNull RecordingLabel label, @Nullable String cheatType) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        if (!running || !ID.matcher(id).matches()) {
            result.complete(false);
            return result;
        }
        tasks.add(() -> {
            try {
                result.complete(writeLabel(id, label, cheatType));
            } finally {
                result.complete(false);
            }
        });
        return result;
    }

    public boolean isActive(@NotNull String id) {
        return active.contains(id);
    }

    public int activeCount() {
        return active.size();
    }

    public long droppedWindows() {
        return droppedWindows.get();
    }

    public @NotNull Status status() {
        return status;
    }

    public void shutdown() {
        synchronized (active) {
            if (!running) return;
            running = false;
        }
        tasks.add(() -> {});
        try {
            writer.join(TimeUnit.SECONDS.toMillis(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void runWriter() {
        while (running || !tasks.isEmpty()) {
            try {
                Task task = tasks.poll(1, TimeUnit.MINUTES);
                if (task != null) task.run();
                if (System.currentTimeMillis() - lastCleanup > CLEANUP_INTERVAL) cleanUp();
            } catch (InterruptedException e) {
                break;
            } catch (IOException | RuntimeException e) {
                LogUtil.error("Failed to write a combat recording", e);
            }
        }
        for (String id : new ArrayList<>(open.keySet())) {
            try {
                closeFile(id);
            } catch (IOException | RuntimeException e) {
                LogUtil.error("Failed to finish a combat recording", e);
            }
        }
    }

    private void openFile(RecordingInfo info) throws IOException {
        boolean opened = false;
        try {
            cleanUp();
            if (status.bytes() >= limits.maxBytes()) {
                LogUtil.warn("Combat recordings reached ml.recorder.max-total-megabytes, so nothing new is recorded");
                return;
            }
            writeInfo(info);
            DataOutputStream output = new DataOutputStream(new GZIPOutputStream(
                    new BufferedOutputStream(Files.newOutputStream(data(info.id), StandardOpenOption.CREATE_NEW)), 8192, true));
            open.put(info.id, new OpenRecording(info, output));
            output.writeInt(MAGIC);
            output.writeShort(FORMAT_VERSION);
            output.writeShort(CombatSchema.VERSION);
            opened = true;
        } finally {
            if (!opened) release(info.id);
        }
    }

    private void writeWindow(String id, byte[] ticks, int ping) throws IOException {
        OpenRecording recording = open.get(id);
        if (recording == null) return;
        try {
            recording.output.writeInt(ping);
            recording.output.writeInt(ticks.length / CombatSchema.TICK_BYTES);
            recording.output.write(ticks);
            recording.output.flush();
            recording.info.windows++;
        } catch (IOException e) {
            closeFile(id);
            throw e;
        }
        if (usedBytes() > limits.maxBytes()) {
            cleanUp();
            if (status.bytes() > limits.maxBytes()) closeFile(id);
        }
    }

    private void closeFile(String id) throws IOException {
        OpenRecording recording = open.remove(id);
        try {
            if (recording == null) return;
            AtomicInteger dropped = droppedByRecording.get(id);
            recording.info.droppedWindows = dropped == null ? 0 : dropped.get();
            try {
                recording.output.close();
            } finally {
                if (recording.info.windows == 0) {
                    delete(id);
                } else {
                    writeInfo(recording.info);
                }
            }
        } finally {
            release(id);
            cleanUp();
        }
    }

    private void release(String id) {
        droppedByRecording.remove(id);
        active.remove(id);
    }

    private boolean writeLabel(String id, RecordingLabel label, @Nullable String cheatType) throws IOException {
        OpenRecording recording = open.get(id);
        RecordingInfo info = recording == null ? readInfo(id) : recording.info;
        if (info == null) return false;
        info.label = label;
        info.cheatType = cheatType;
        writeInfo(info);
        cleanUp();
        return true;
    }

    private @Nullable RecordingInfo readInfo(String id) throws IOException {
        Path file = info(id);
        if (!Files.exists(file)) return null;
        try {
            RecordingInfo info = GSON.fromJson(Files.readString(file), RecordingInfo.class);
            if (info != null) info.id = id;
            return info;
        } catch (JsonParseException e) {
            return null;
        }
    }

    private void writeInfo(RecordingInfo info) throws IOException {
        Path temporary = directory.resolve(info.id + ".tmp");
        Files.writeString(temporary, GSON.toJson(info));
        Files.move(temporary, info(info.id), StandardCopyOption.REPLACE_EXISTING);
    }

    private record Saved(String id, long modified, long bytes, boolean unreviewed) {}

    private void cleanUp() throws IOException {
        lastCleanup = System.currentTimeMillis();
        long oldest = lastCleanup - limits.maxAgeMillis();
        List<Saved> saved = listSaved();
        long bytes = 0;
        for (Saved recording : saved) bytes += recording.bytes();

        for (boolean expired : new boolean[]{true, false}) {
            for (Saved recording : new ArrayList<>(saved)) {
                if (open.containsKey(recording.id())) continue;
                if (expired ? recording.modified() < oldest : bytes > limits.maxBytes() && recording.unreviewed()) {
                    delete(recording.id());
                    saved.remove(recording);
                    bytes -= recording.bytes();
                }
            }
        }
        status = new Status(saved.size(), (int) saved.stream().filter(Saved::unreviewed).count(), bytes);
    }

    private List<Saved> listSaved() throws IOException {
        List<Saved> saved = new ArrayList<>();
        for (Path file : dataFiles()) {
            String name = file.getFileName().toString();
            String id = name.substring(0, name.length() - DATA_SUFFIX.length());
            RecordingInfo info = readInfo(id);
            saved.add(new Saved(id, Files.getLastModifiedTime(file).toMillis(), Files.size(file),
                    info == null || info.label == null || info.label == RecordingLabel.UNREVIEWED));
        }
        saved.sort(Comparator.comparingLong(Saved::modified));
        return saved;
    }

    private long usedBytes() throws IOException {
        long bytes = 0;
        for (Path file : dataFiles()) bytes += Files.size(file);
        return bytes;
    }

    private List<Path> dataFiles() throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> {
                String name = file.getFileName().toString();
                return name.endsWith(DATA_SUFFIX) && ID.matcher(name.substring(0, name.length() - DATA_SUFFIX.length())).matches();
            }).toList();
        }
    }

    private void delete(String id) throws IOException {
        Files.deleteIfExists(data(id));
        Files.deleteIfExists(info(id));
    }

    private Path data(String id) {
        return directory.resolve(id + DATA_SUFFIX);
    }

    private Path info(String id) {
        return directory.resolve(id + INFO_SUFFIX);
    }
}
