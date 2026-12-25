package ac.grim.grimac.ml;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.impl.combat.TriggerBot;
import ac.grim.grimac.testing.CheckHarness;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTracker;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CombatRecorderTest {
    @TempDir
    private Path root;
    private CheckHarness harness;
    private CombatRecorder recorder;
    private Check trigger;
    private final CombatHistory history = new CombatHistory();
    private final RecordingStore store = mock(RecordingStore.class);
    private final List<byte[]> windows = new ArrayList<>();
    private final List<RecordingInfo> opened = new ArrayList<>();
    private long completed;

    @BeforeEach
    void setUp() throws Exception {
        harness = new CheckHarness(ClientVersion.V_1_21_4, ServerVersion.V_1_21_4);
        trigger = harness.add(TriggerBot.class);
        CombatTracker tracker = mock(CombatTracker.class);
        when(tracker.getHistory()).thenReturn(history);
        when(tracker.getCompletedTicks()).thenAnswer(call -> completed);
        when(harness.player.checkManager.get(CombatTracker.class)).thenReturn(tracker);
        when(harness.player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(harness.player.getName()).thenReturn("Tester");
        when(store.hash(any())).thenReturn("hash");
        when(store.open(any())).thenAnswer(call -> {
            opened.add(call.getArgument(0));
            return "0123456789ab";
        });
        doAnswer(call -> windows.add(call.getArgument(1))).when(store).append(any(), any(), anyInt());
        CheckHarness.set(MlManager.class, GrimAPI.INSTANCE.getMlManager(), "store", store);
        recorder = CheckHarness.withConfig(() -> new CombatRecorder(harness.player));
    }

    @AfterEach
    void close() throws Exception {
        CheckHarness.set(MlManager.class, GrimAPI.INSTANCE.getMlManager(), "store", null);
        harness.close();
    }

    private void configure(boolean enabled, boolean auto, double randomPercent) {
        ConfigManager config = mock(ConfigManager.class, call ->
                call.getMethod().getName().endsWith("Else") ? call.getArgument(1) : RETURNS_DEFAULTS.answer(call));
        doReturn(enabled).when(config).getBooleanElse(eq("ml.recorder.enabled"), anyBoolean());
        doReturn(auto).when(config).getBooleanElse(eq("ml.recorder.record-suspicious-players"), anyBoolean());
        doReturn(randomPercent).when(config).getDoubleElse(eq("ml.recorder.random-fight-percent"), anyDouble());
        recorder.onReload(config);
    }

    private void ticks(int count, boolean target) {
        for (int i = 0; i < count; i++) {
            history.current().hasTarget = target;
            history.current().yaw = completed;
            history.complete();
            completed++;
            recorder.onPacketReceive(null);
        }
    }

    private List<Float> recordedYaws() {
        List<Float> yaws = new ArrayList<>();
        for (byte[] window : windows) {
            for (int offset = 0; offset < window.length; offset += CombatSchema.TICK_BYTES) {
                yaws.add(ByteBuffer.wrap(window).getFloat(offset + 10));
            }
        }
        return yaws;
    }

    @Test
    void doesNothingWhenDisabled() {
        configure(false, true, 100);
        ticks(50, true);
        recorder.onFlag(trigger);
        assertNull(recorder.startManual(RecordingLabel.LEGIT, null));
        assertTrue(opened.isEmpty());
    }

    @Test
    void suspiciousPlayerIsRecordedWithTheTicksBefore() {
        configure(true, true, 0);
        ticks(50, true);
        assertTrue(opened.isEmpty());
        recorder.onFlag(trigger);
        ticks(1300, true);

        assertEquals(1, opened.size());
        assertEquals("suspicious", opened.get(0).trigger);
        assertEquals("TriggerBot", opened.get(0).triggerCheck);
        assertEquals(RecordingLabel.UNREVIEWED, opened.get(0).label);
        List<Float> yaws = recordedYaws();
        assertEquals(50 + 60 * 20, yaws.size());
        for (int i = 0; i < yaws.size(); i++) assertEquals(i, yaws.get(i));
        verify(store).close("0123456789ab");
    }

    @Test
    void autoRecordingCanBeTurnedOff() {
        configure(true, false, 100);
        ticks(50, true);
        recorder.onFlag(trigger);
        assertTrue(opened.isEmpty());
    }

    @Test
    void randomFightsAreRecordedOncePerFight() {
        configure(true, true, 100);
        ticks(5, false);
        assertTrue(opened.isEmpty());
        ticks(10, true);
        assertEquals(1, opened.size());
        assertEquals("random", opened.get(0).trigger);
        recorder.stop();
        List<Float> yaws = recordedYaws();
        assertEquals(10, yaws.size());
        assertEquals(5, yaws.get(0));
    }

    @Test
    void manualRecordingKeepsItsLabelAndStops() {
        configure(true, true, 0);
        assertEquals("0123456789ab", recorder.startManual(RecordingLabel.CHEAT, "aim"));
        ticks(3000, true);
        recorder.onFlag(trigger);
        assertEquals(1, opened.size());
        assertEquals(RecordingLabel.CHEAT, opened.get(0).label);
        assertTrue(recorder.stop());
        assertFalse(recorder.stop());
        assertEquals(3000, recordedYaws().size());
    }
}
