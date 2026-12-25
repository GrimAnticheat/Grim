package ac.grim.grimac.ml;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.manager.init.start.StartableInitable;
import ac.grim.grimac.manager.init.stop.StoppableInitable;
import ac.grim.grimac.utils.anticheat.LogUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class MlManager implements StartableInitable, StoppableInitable {
    public static final String MODEL_FILE = "model.grimml";
    private static final int MAX_RECENT = 10;
    private static final int MAX_PENDING_SCORES = 128;

    private final Map<String, String> recentPlayers = new LinkedHashMap<>();
    private final AtomicLong droppedScores = new AtomicLong();
    private final ThreadPoolExecutor scorer = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(MAX_PENDING_SCORES), task -> {
        Thread thread = new Thread(task, "Grim ML scorer");
        thread.setDaemon(true);
        return thread;
    }, (task, executor) -> droppedScores.incrementAndGet());
    private volatile @Nullable RecordingStore store;
    private volatile @Nullable CombatModel model;

    @Override
    public void start() {
        reload(GrimAPI.INSTANCE.getConfigManager().getConfig());
    }

    public synchronized void reload(@NotNull ConfigManager config) {
        Path directory = GrimAPI.INSTANCE.getGrimPlugin().getDataFolder().toPath().resolve("ml");
        loadModel(directory.resolve(MODEL_FILE));
        if (!config.getBooleanElse("ml.recorder.enabled", false)) {
            closeStore();
            return;
        }

        RecordingStore.Limits limits = new RecordingStore.Limits(
                Math.max(1, config.getIntElse("ml.recorder.max-active-recordings", 10)),
                Math.max(1, config.getIntElse("ml.recorder.max-total-megabytes", 500)) * 1024L * 1024L,
                TimeUnit.DAYS.toMillis(Math.max(1, config.getIntElse("ml.recorder.retention-days", 30))));
        RecordingStore current = store;
        if (current != null) {
            current.setLimits(limits);
            return;
        }
        try {
            store = new RecordingStore(directory, limits);
        } catch (IOException e) {
            LogUtil.error("Failed to start the combat recorder", e);
        }
    }

    void loadModel(@NotNull Path file) {
        if (!Files.exists(file)) {
            model = null;
            return;
        }
        try {
            CombatModel loaded = CombatModel.load(file);
            model = loaded;
            LogUtil.info("Loaded combat model " + loaded.version());
        } catch (IOException e) {
            model = null;
            LogUtil.error("CombatML stays off because " + file + " was refused: " + e.getMessage());
        }
    }

    public void score(@NotNull CombatModel model, byte @NotNull [] window, @NotNull Consumer<CombatModel.Score> callback) {
        scorer.execute(() -> callback.accept(model.score(CombatFeatures.extract(window))));
    }

    @Override
    public synchronized void stop() {
        model = null;
        scorer.getQueue().clear();
        closeStore();
    }

    private void closeStore() {
        RecordingStore current = store;
        store = null;
        if (current != null) current.shutdown();
    }

    public @Nullable RecordingStore getStore() {
        return store;
    }

    public @Nullable CombatModel getModel() {
        return model;
    }

    public long getDroppedScores() {
        return droppedScores.get();
    }

    public void remember(@NotNull String id, @NotNull String player) {
        synchronized (recentPlayers) {
            recentPlayers.put(id, player);
            if (recentPlayers.size() > MAX_RECENT) {
                recentPlayers.remove(recentPlayers.keySet().iterator().next());
            }
        }
    }

    public @NotNull Map<String, String> getRecentPlayers() {
        synchronized (recentPlayers) {
            return new LinkedHashMap<>(recentPlayers);
        }
    }
}
