package ac.grim.grimac.ml;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.manager.init.start.StartableInitable;
import ac.grim.grimac.manager.init.stop.StoppableInitable;
import ac.grim.grimac.utils.anticheat.LogUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class MlManager implements StartableInitable, StoppableInitable {
    private static final int MAX_RECENT = 10;

    private final Map<String, String> recentPlayers = new LinkedHashMap<>();
    private volatile @Nullable RecordingStore store;

    @Override
    public void start() {
        reload(GrimAPI.INSTANCE.getConfigManager().getConfig());
    }

    public synchronized void reload(@NotNull ConfigManager config) {
        if (!config.getBooleanElse("ml.recorder.enabled", false)) {
            stop();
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
            store = new RecordingStore(GrimAPI.INSTANCE.getGrimPlugin().getDataFolder().toPath().resolve("ml"), limits);
        } catch (IOException e) {
            LogUtil.error("Failed to start the combat recorder", e);
        }
    }

    @Override
    public synchronized void stop() {
        RecordingStore current = store;
        store = null;
        if (current != null) current.shutdown();
    }

    public @Nullable RecordingStore getStore() {
        return store;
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
