package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.utils.combat.RayState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class CombatAutomationTest {
    private static final int SEEDS = 20;

    private static void enterAndAttack(CombatScenario<TriggerBot> s, int delay, boolean early) {
        for (int i = 0; i < 8; i++) {
            boolean click = early && i == 6;
            s.tick(tick -> {
                tick.ray = RayState.OUTSIDE;
                tick.clicks = click ? 1 : 0;
            });
        }
        for (int i = 0; i <= delay; i++) {
            boolean attack = i == delay;
            s.tick(tick -> {
                tick.ray = RayState.INSIDE;
                tick.targetAttacks = attack ? 1 : 0;
                tick.clicks = attack ? 1 : 0;
            });
        }
    }

    @Test
    void triggerBotFlags() throws Exception {
        try (CombatScenario<TriggerBot> s = new CombatScenario<>(TriggerBot.class, 1)) {
            for (int i = 0; i < 19; i++) enterAndAttack(s, s.random.nextInt(2), false);
            assertEquals(0, s.flags());
            enterAndAttack(s, 0, false);
            assertEquals(1, s.flags());
        }
    }

    @Test
    void humanReactionsDoNotFlagTriggerBot() throws Exception {
        for (int seed = 0; seed < SEEDS; seed++) {
            try (CombatScenario<TriggerBot> s = new CombatScenario<>(TriggerBot.class, seed)) {
                for (int i = 0; i < 300; i++) enterAndAttack(s, s.gaussian(2.5, 1.5, 0), s.random.nextInt(4) == 0);
                assertEquals(0, s.flags(), "seed " + seed);
            }
        }
    }

    @Test
    void clickSpamDoesNotFlagTriggerBot() throws Exception {
        try (CombatScenario<TriggerBot> s = new CombatScenario<>(TriggerBot.class, 1)) {
            for (int i = 0; i < 200; i++) enterAndAttack(s, 0, true);
            assertEquals(0, s.flags());
        }
    }

    private static void click(CombatScenario<AutoClicker> s, double cps, double deviationMs, int clicks) {
        double next = s.random.nextDouble() * 50;
        int done = 0;
        for (int tick = 0; done < clicks; tick++) {
            int count = 0;
            while (next < (tick + 1) * 50) {
                count++;
                next += Math.max(20, 1000 / cps + s.random.nextGaussian() * deviationMs);
            }
            done += count;
            int clicksNow = count;
            s.tick(t -> t.clicks = clicksNow);
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {7, 9, 10, 11.5, 13, 16, 20})
    void fixedDelayClickerFlags(double cps) throws Exception {
        try (CombatScenario<AutoClicker> s = new CombatScenario<>(AutoClicker.class, 1)) {
            click(s, cps, 0, 195);
            assertEquals(0, s.flags());
            click(s, cps, 0, 500);
            assertTrue(s.flags() > 0);
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {6, 7, 9, 10, 11.5, 13, 16, 20})
    void humanClicksDoNotFlagAutoClicker(double cps) throws Exception {
        for (int seed = 0; seed < SEEDS; seed++) {
            try (CombatScenario<AutoClicker> s = new CombatScenario<>(AutoClicker.class, seed)) {
                click(s, cps, 10 + s.random.nextDouble() * 15, 4000);
                assertEquals(0, s.flags(), "seed " + seed);
            }
        }
    }

    @Test
    void breakingBlocksDoesNotFlagAutoClicker() throws Exception {
        try (CombatScenario<AutoClicker> s = new CombatScenario<>(AutoClicker.class, 1)) {
            for (int i = 0; i < 1000; i++) {
                s.tick(tick -> {
                    tick.clicks = 1;
                    tick.clickNoise = true;
                });
            }
            assertEquals(0, s.flags());
        }
    }

    private static void silentAim(CombatScenario<AngleRetentionFailure> s, double snap, double error, int idle) {
        look(s, 0, 0, idle);
        look(s, (float) snap, 1, 1);
        look(s, (float) (s.random.nextGaussian() * error), 0, 3);
    }

    private static void look(CombatScenario<AngleRetentionFailure> s, float yaw, int attacks, int ticks) {
        for (int i = 0; i < ticks; i++) {
            s.tick(tick -> {
                tick.yaw = yaw;
                tick.targetAttacks = attacks;
                tick.ray = attacks > 0 ? RayState.INSIDE : RayState.OUTSIDE;
            });
        }
    }

    @Test
    void snappingBackFlagsAngleRetention() throws Exception {
        try (CombatScenario<AngleRetentionFailure> s = new CombatScenario<>(AngleRetentionFailure.class, 1)) {
            for (int i = 0; i < 7; i++) silentAim(s, 60, 0.5, 8);
            assertEquals(0, s.flags());
            silentAim(s, 60, 0.5, 8);
            assertEquals(1, s.flags());
        }
    }

    @Test
    void flicksDoNotFlagAngleRetention() throws Exception {
        for (int seed = 0; seed < SEEDS; seed++) {
            try (CombatScenario<AngleRetentionFailure> s = new CombatScenario<>(AngleRetentionFailure.class, seed)) {
                for (int i = 0; i < 300; i++) silentAim(s, 60, s.random.nextInt(3) == 0 ? 10 : 40, 8);
                assertEquals(0, s.flags(), "seed " + seed);
            }
        }
    }

    @Test
    void smallCorrectionsDoNotFlagAngleRetention() throws Exception {
        try (CombatScenario<AngleRetentionFailure> s = new CombatScenario<>(AngleRetentionFailure.class, 1)) {
            for (int i = 0; i < 100; i++) silentAim(s, 15, 0.5, 8);
            assertEquals(0, s.flags());
        }
    }

    private static void breakShield(CombatScenario<AutoShieldBreaker> s, int lowered, int reaction, int hitDelay, int swapBack) {
        s.idle(lowered);
        for (int i = 0; i <= reaction + hitDelay + swapBack; i++) {
            int now = i;
            s.tick(tick -> {
                tick.targetBlocking = now <= reaction + hitDelay;
                tick.swapped = now == reaction || now == reaction + hitDelay + swapBack;
                tick.axeHitOnShield = now == reaction + hitDelay;
            });
        }
    }

    @Test
    void instantShieldBreaksFlag() throws Exception {
        try (CombatScenario<AutoShieldBreaker> s = new CombatScenario<>(AutoShieldBreaker.class, 1)) {
            for (int i = 0; i < 7; i++) breakShield(s, 15, i % 3, 1, 1);
            assertEquals(0, s.flags());
            breakShield(s, 15, 1, 1, 1);
            assertEquals(1, s.flags());
        }
    }

    @Test
    void humanShieldBreaksDoNotFlag() throws Exception {
        for (int seed = 0; seed < SEEDS; seed++) {
            try (CombatScenario<AutoShieldBreaker> s = new CombatScenario<>(AutoShieldBreaker.class, seed)) {
                for (int i = 0; i < 300; i++) breakShield(s, 15, s.gaussian(5, 2, 0), s.gaussian(2, 1, 0), s.gaussian(4, 1.5, 1));
                assertEquals(0, s.flags(), "seed " + seed);
            }
        }
    }

    @Test
    void holdingAnAxeDoesNotFlag() throws Exception {
        try (CombatScenario<AutoShieldBreaker> s = new CombatScenario<>(AutoShieldBreaker.class, 1)) {
            for (int i = 0; i < 50; i++) {
                s.idle(15);
                s.tick(tick -> {
                    tick.targetBlocking = true;
                    tick.axeHitOnShield = true;
                });
                s.tick(tick -> tick.swapped = true);
            }
            assertEquals(0, s.flags());
        }
    }

    @Test
    void spammedShieldsDoNotFlag() throws Exception {
        try (CombatScenario<AutoShieldBreaker> s = new CombatScenario<>(AutoShieldBreaker.class, 1)) {
            for (int i = 0; i < 100; i++) breakShield(s, 5, 0, 1, 1);
            assertEquals(0, s.flags());
        }
    }

    private static void slam(CombatScenario<StunSlam> s, int delay) {
        s.idle(20);
        for (int i = 0; i <= delay; i++) {
            int now = i;
            s.tick(tick -> {
                tick.axeHitOnShield = now == 0;
                tick.maceSmash = now == delay;
            });
        }
    }

    @Test
    void sameTickSlamsFlag() throws Exception {
        try (CombatScenario<StunSlam> s = new CombatScenario<>(StunSlam.class, 1)) {
            for (int i = 0; i < 9; i++) slam(s, 0);
            assertEquals(0, s.flags());
            slam(s, 0);
            assertEquals(1, s.flags());
        }
    }

    @Test
    void humanSlamsDoNotFlag() throws Exception {
        for (int seed = 0; seed < SEEDS; seed++) {
            try (CombatScenario<StunSlam> s = new CombatScenario<>(StunSlam.class, seed)) {
                for (int i = 0; i < 300; i++) slam(s, s.gaussian(2.5, 1, 0));
                for (int i = 0; i < 50; i++) slam(s, 3);
                assertEquals(0, s.flags(), "seed " + seed);
            }
        }
    }

    private static void knockback(CombatScenario<AutoJumpReset> s, int offset, boolean alreadyJumping) {
        for (int i = 0; i < 8; i++) s.tick(tick -> tick.jump = alreadyJumping);
        for (int i = 0; i < 3; i++) {
            int now = i;
            s.tick(tick -> {
                tick.knockback = now == 0;
                tick.jump = now == offset || alreadyJumping;
                tick.onGround = false;
            });
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void perfectJumpResetsFlag(int offset) throws Exception {
        try (CombatScenario<AutoJumpReset> s = new CombatScenario<>(AutoJumpReset.class, 1)) {
            for (int i = 0; i < 29; i++) knockback(s, offset, false);
            assertEquals(0, s.flags());
            knockback(s, offset, false);
            assertEquals(1, s.flags());
        }
    }

    @Test
    void humanJumpResetsDoNotFlag() throws Exception {
        for (int seed = 0; seed < SEEDS; seed++) {
            try (CombatScenario<AutoJumpReset> s = new CombatScenario<>(AutoJumpReset.class, seed)) {
                for (int i = 0; i < 300; i++) knockback(s, s.random.nextInt(10) < 6 ? 0 : s.random.nextInt(2) + 1, false);
                assertEquals(0, s.flags(), "seed " + seed);
            }
        }
    }

    @Test
    void holdingJumpDoesNotFlag() throws Exception {
        try (CombatScenario<AutoJumpReset> s = new CombatScenario<>(AutoJumpReset.class, 1)) {
            for (int i = 0; i < 100; i++) knockback(s, 0, true);
            assertEquals(0, s.flags());
        }
    }
}
