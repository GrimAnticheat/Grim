package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.ml.CombatModel;
import ac.grim.grimac.ml.MlManager;
import ac.grim.grimac.testing.CheckHarness;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CombatMLTest {
    private final CombatModel model = mock(CombatModel.class);
    private CombatScenario<CombatML> scenario;

    @BeforeEach
    void setUp() throws Exception {
        scenario = new CombatScenario<>(CombatML.class, 1);
        when(model.threshold()).thenReturn(0.9);
        when(model.version()).thenReturn("a");
    }

    @AfterEach
    void close() throws Exception {
        CheckHarness.set(MlManager.class, GrimAPI.INSTANCE.getMlManager(), "model", null);
        scenario.close();
    }

    private void scores(double... probabilities) {
        for (double probability : probabilities) {
            scenario.check.onScore(model, new CombatModel.Score(probability, "click_rate"));
        }
    }

    @Test
    void oneSuspiciousWindowDoesNotFlag() {
        for (int i = 0; i < 20; i++) scores(0.99, 0.2, 0.3, 0.1);
        assertEquals(0, scenario.flags());
    }

    @Test
    void severalSuspiciousWindowsFlag() {
        scores(0.95, 0.95, 0.2, 0.95, 0.95);
        assertEquals(0, scenario.flags());
        scores(0.95);
        assertEquals(1, scenario.flags());
    }

    @Test
    void newModelStartsOver() {
        scores(0.95, 0.95, 0.95, 0.95);
        when(model.version()).thenReturn("b");
        scores(0.95);
        assertEquals(0, scenario.flags());
    }

    @Test
    void staysInactiveWithoutAModel() {
        scenario.idle(1000);
        assertEquals(0, scenario.flags());
        verify(scenario.harness.player, never()).runSafely(any());
    }

    @Test
    void fullWindowsAreScoredOffThread() throws Exception {
        CountDownLatch done = new CountDownLatch(2);
        Thread test = Thread.currentThread();
        when(model.score(any())).thenAnswer(call -> {
            assertNotSame(test, Thread.currentThread());
            return new CombatModel.Score(0.95, "click_rate");
        });
        doAnswer(call -> {
            done.countDown();
            return null;
        }).when(scenario.harness.player).runSafely(any());
        CheckHarness.set(MlManager.class, GrimAPI.INSTANCE.getMlManager(), "model", model);
        scenario.idle(399);
        assertFalse(done.await(300, TimeUnit.MILLISECONDS));
        scenario.idle(1);
        assertTrue(done.await(5, TimeUnit.SECONDS));
    }
}
