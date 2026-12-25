package ac.grim.grimac.ml;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTick;
import ac.grim.grimac.utils.combat.CombatTracker;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class CombatRecorder extends GrimProcessor implements PacketReceiveListener {
    private static final int TICKS_PER_SECOND = 20;
    private static final int MAX_AUTO_TICKS = 10 * 60 * TICKS_PER_SECOND;
    private static final int MAX_MANUAL_TICKS = 60 * 60 * TICKS_PER_SECOND;
    private static final List<String> DEFAULT_TRIGGERS = List.of("TriggerBot", "AutoClicker", "AimAssist", "AngleRetentionFailure",
            "AutoShieldBreaker", "StunSlam", "AutoJumpReset", "IllegalFastSwapBack", "Reach", "Hitboxes");

    private final String session = UUID.randomUUID().toString();

    private boolean enabled;
    private boolean autoRecord;
    private int autoTicks;
    private double randomFightChance;
    private Set<String> triggers;

    private long lastCompleted;
    private boolean hadTarget;
    private @Nullable RecordingStore store;
    private @Nullable String recordingId;
    private boolean manual;
    private int remainingTicks;
    private int recordedTicks;
    private long firstIndex;
    private ByteBuffer window;

    public CombatRecorder(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (!enabled) return;
        CombatTracker tracker = player.checkManager.get(CombatTracker.class);
        if (tracker.getCompletedTicks() == lastCompleted) return;
        lastCompleted = tracker.getCompletedTicks();
        CombatHistory history = tracker.getHistory();
        if (history.size() == 0) {
            hadTarget = false;
            return;
        }

        CombatTick tick = history.get(0);
        if (recordingId != null) {
            record(tick);
            if (--remainingTicks <= 0) stop();
        }

        boolean newFight = tick.hasTarget && !hadTarget;
        hadTarget = tick.hasTarget;
        if (newFight && recordingId == null && autoRecord && ThreadLocalRandom.current().nextDouble() < randomFightChance) {
            start("random", null, RecordingLabel.UNREVIEWED, null, autoTicks);
        }
    }

    public void onFlag(@NotNull Check check) {
        if (!enabled || !autoRecord || !triggers.contains(check.getCheckName().toLowerCase(Locale.ROOT))) return;
        if (recordingId == null) {
            start("suspicious", check.getCheckName(), RecordingLabel.UNREVIEWED, null, autoTicks);
        } else if (!manual) {
            remainingTicks = Math.max(remainingTicks, Math.min(autoTicks, MAX_AUTO_TICKS - recordedTicks));
        }
    }

    public @Nullable String startManual(@NotNull RecordingLabel label, @Nullable String cheatType) {
        if (!enabled) return null;
        stop();
        if (!start("manual", null, label, cheatType, MAX_MANUAL_TICKS)) return null;
        manual = true;
        return recordingId;
    }

    private boolean start(String trigger, @Nullable String triggerCheck, RecordingLabel label, @Nullable String cheatType, int ticks) {
        RecordingStore target = GrimAPI.INSTANCE.getMlManager().getStore();
        if (target == null || player.getUniqueId() == null) return false;

        RecordingInfo info = new RecordingInfo(session, target.hash(player.getUniqueId()), player.getClientVersion().getProtocolVersion(),
                PacketEvents.getAPI().getServerManager().getVersion().getReleaseName(), trigger);
        info.triggerCheck = triggerCheck;
        info.label = label;
        info.cheatType = cheatType;
        String id = target.open(info);
        if (id == null) return false;

        store = target;
        recordingId = id;
        manual = false;
        remainingTicks = ticks;
        recordedTicks = 0;
        window = ByteBuffer.allocate(CombatSchema.WINDOW_TICKS * CombatSchema.TICK_BYTES);
        GrimAPI.INSTANCE.getMlManager().remember(id, player.getName());

        CombatHistory history = player.checkManager.get(CombatTracker.class).getHistory();
        firstIndex = history.current().index - history.size();
        for (int ago = history.size() - 1; ago >= 0; ago--) {
            record(history.get(ago));
        }
        return true;
    }

    private void record(CombatTick tick) {
        if (!tick.hasTarget) return;
        CombatSchema.write(window, tick, firstIndex);
        recordedTicks++;
        if (!window.hasRemaining()) submitWindow();
    }

    private void submitWindow() {
        if (window.position() == 0) return;
        store.append(recordingId, Arrays.copyOf(window.array(), window.position()), player.getTransactionPing());
        window.clear();
    }

    public boolean stop() {
        if (recordingId == null) return false;
        submitWindow();
        store.close(recordingId);
        recordingId = null;
        store = null;
        window = null;
        return true;
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        enabled = config.getBooleanElse("ml.recorder.enabled", false);
        autoRecord = config.getBooleanElse("ml.recorder.record-suspicious-players", true);
        autoTicks = Math.min(MAX_AUTO_TICKS, Math.max(10, config.getIntElse("ml.recorder.seconds-per-recording", 60)) * TICKS_PER_SECOND);
        randomFightChance = config.getDoubleElse("ml.recorder.random-fight-percent", 2.0) / 100;
        Set<String> names = new HashSet<>();
        for (String name : config.getStringListElse("ml.recorder.suspicious-checks", DEFAULT_TRIGGERS)) {
            names.add(name.toLowerCase(Locale.ROOT));
        }
        triggers = names;
        if (!enabled) stop();
    }
}
