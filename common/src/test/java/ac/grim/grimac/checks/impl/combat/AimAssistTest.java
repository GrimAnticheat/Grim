package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.checks.impl.aim.processor.AimProcessor;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class AimAssistTest {
    private static final class Mouse implements AutoCloseable {
        final CombatScenario<AimAssist> scenario;
        final AimProcessor processor;
        double sensitivity;
        float yaw;
        float targetYaw;

        Mouse(double sensitivity, long seed) throws ReflectiveOperationException {
            scenario = new CombatScenario<>(AimAssist.class, seed);
            processor = new AimProcessor(scenario.harness.player);
            this.sensitivity = sensitivity;
        }

        void turn(double degrees, double assist, boolean fighting) {
            float last = yaw;
            double scale = sensitivity * 0.6F + 0.2F;
            double step = scale * scale * scale * 8;
            int frames = 1 + scenario.random.nextInt(4);
            long counts = Math.round(degrees / (step * 0.15));
            for (int frame = 0; frame < frames; frame++) {
                long part = frame == frames - 1 ? counts : counts / 2;
                counts -= part;
                yaw += (float) (part * step) * 0.15F;
            }
            yaw += (float) assist;
            processor.process(new RotationUpdate(last, 0, yaw, 0));
            scenario.tick(tick -> {
                tick.yaw = yaw;
                tick.yawStep = processor.modeYaw;
                tick.hasTarget = fighting;
                tick.targetYaw = targetYaw;
                tick.targetAttacks = fighting ? 1 : 0;
            });
        }

        void explore(int ticks) {
            for (int i = 0; i < ticks; i++) turn(scenario.random.nextGaussian() * 3, 0, false);
        }

        void fight(int ticks, boolean assisted) {
            targetYaw = yaw;
            for (int i = 0; i < ticks; i++) {
                targetYaw += (float) (Math.sin(i / 15.0) * 5);
                double error = targetYaw - yaw;
                turn(error * 0.4 + scenario.random.nextGaussian(), assisted ? error * 0.2137 : 0, true);
            }
        }

        @Override
        public void close() {
            scenario.close();
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.25, 0.5, 0.73, 1})
    void assistanceNearTargetFlags(double sensitivity) throws Exception {
        try (Mouse mouse = new Mouse(sensitivity, 1)) {
            mouse.explore(1000);
            mouse.fight(3000, true);
            assertTrue(mouse.scenario.flags() > 0);
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 0.1, 0.25, 0.37, 0.5, 0.62, 0.73, 0.88, 1})
    void normalMouseDoesNotFlag(double sensitivity) throws Exception {
        for (int seed = 0; seed < 10; seed++) {
            try (Mouse mouse = new Mouse(sensitivity, seed)) {
                for (int i = 0; i < 6; i++) {
                    mouse.explore(200);
                    mouse.fight(400, false);
                }
                assertEquals(0, mouse.scenario.flags(), "seed " + seed);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.2, 0.45, 0.9})
    void changingSensitivityDoesNotFlag(double sensitivity) throws Exception {
        for (int seed = 0; seed < 10; seed++) {
            try (Mouse mouse = new Mouse(0.5, seed)) {
                mouse.explore(300);
                mouse.sensitivity = sensitivity;
                mouse.fight(400, false);
                assertEquals(0, mouse.scenario.flags(), "seed " + seed);
            }
        }
    }

    @Test
    void smoothCameraDoesNotFlag() throws Exception {
        try (Mouse mouse = new Mouse(0.5, 1)) {
            for (int round = 0; round < 5; round++) {
                for (int i = 0; i < 300; i++) mouse.turn(0, mouse.scenario.random.nextGaussian() * 3, false);
                mouse.fight(300, true);
            }
            assertEquals(0, mouse.scenario.flags());
        }
    }

    private static int track(double lag, double noise, long seed) throws ReflectiveOperationException {
        try (CombatScenario<AimAssist> s = new CombatScenario<>(AimAssist.class, seed)) {
            float target = 0;
            float yaw = 0;
            for (int i = 0; i < 1000; i++) {
                float previous = target;
                target += (float) (4 + Math.sin(i / 10.0));
                float aim = lag == 1 ? previous : target;
                yaw = lag <= 1 ? aim : (float) (yaw + (target - yaw) / lag);
                float look = (float) (yaw + s.random.nextGaussian() * noise);
                float now = target;
                s.tick(tick -> {
                    tick.yaw = look;
                    tick.targetYaw = now;
                    tick.targetAttacks = 1;
                });
            }
            return s.flags();
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 1})
    void lockedTrackingFlags(double lag) throws Exception {
        assertTrue(track(lag, 0.05, 1) > 0);
    }

    @Test
    void humanTrackingDoesNotFlag() throws Exception {
        for (int seed = 0; seed < 20; seed++) {
            assertEquals(0, track(3, 2, seed), "seed " + seed);
        }
    }
}
