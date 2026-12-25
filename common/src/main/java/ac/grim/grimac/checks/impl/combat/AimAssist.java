package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTick;
import ac.grim.grimac.utils.combat.SampleWindow;
import ac.grim.grimac.utils.math.GrimMath;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "AimAssist", stableKey = "grim.combat.aim_assist", description = "Rotated in a way that a mouse cannot while aiming at a player", experimental = true)
public class AimAssist extends CombatCheck {
    private static final Verbose V = Verbose.of("near={f64}, away={f64}, tracking={f64}");
    private static final int COMBAT_TICKS = 20;
    private static final int MAX_STEPS = 30;
    private static final float MAX_PRECISE_YAW = 2048;
    private static final float NEAR_ANGLE = 30;
    private static final float AWAY_ANGLE = 60;
    private static final double MIN_TARGET_SPEED = 2;
    private static final double MAX_TARGET_SPEED = 45;

    private SampleWindow near;
    private SampleWindow away;
    private SampleWindow residuals;
    private SampleWindow delayedResiduals;
    private double[] nearDeltas;
    private int nextNearDelta;
    private double lastStep;
    private double minNearRate;
    private double maxAwayRate;
    private double maxTrackingError;

    public AimAssist(GrimPlayer player) {
        super(player);
    }

    @Override
    protected void onTick(@NotNull CombatHistory history) {
        if (!history.isReliable(3)) return;

        CombatTick tick = history.get(0);
        CombatTick last = history.get(1);
        boolean fighting = isFighting(history);
        checkGrid(tick, Math.abs(tick.yaw - last.yaw), fighting);
        if (fighting && last.hasTarget && history.get(2).hasTarget) {
            checkTracking(tick, last, history.get(2));
        }
    }

    private static boolean isFighting(CombatHistory history) {
        if (!history.get(0).hasTarget) return false;
        for (int ago = 0; ago < Math.min(COMBAT_TICKS, history.size()); ago++) {
            if (history.get(ago).targetAttacks > 0) return true;
        }
        return false;
    }

    private void checkGrid(CombatTick tick, double delta, boolean fighting) {
        double step = tick.yawStep;
        if (Math.abs(step - lastStep) > 1e-3) {
            near.clear();
            away.clear();
            lastStep = step;
        }
        if (step <= 0 || delta == 0 || Math.abs(tick.yaw) > MAX_PRECISE_YAW) return;
        if (delta / step > MAX_STEPS) return;

        float angle = Math.abs(GrimMath.wrapDegrees(tick.yaw - tick.targetYaw));
        double offGrid = isOnGrid(delta, step) ? 0 : 1;
        if (!tick.hasTarget || angle > AWAY_ANGLE) {
            away.add(offGrid);
        } else if (fighting && angle < NEAR_ANGLE) {
            near.add(offGrid);
            nearDeltas[nextNearDelta] = delta;
            nextNearDelta = (nextNearDelta + 1) % nearDeltas.length;
            if (near.isFull() && away.isFull()) {
                evaluateGrid();
            }
        }
    }

    private void evaluateGrid() {
        if (near.mean() < minNearRate || away.mean() > maxAwayRate) {
            reward();
            return;
        }
        if (!followsAnotherGrid()) {
            flag(V.write(verbose()).f64(near.mean()).f64(away.mean()).f64(-1));
        }
        near.clear();
    }

    private boolean followsAnotherGrid() {
        for (int i = 1; i < nearDeltas.length; i++) {
            double step = GrimMath.gcd(nearDeltas[i], nearDeltas[i - 1]);
            if (step <= GrimMath.MINIMUM_DIVISOR) continue;
            int onGrid = 0;
            for (double delta : nearDeltas) {
                if (delta / step > 0.5 && isOnGrid(delta, step)) onGrid++;
            }
            if (onGrid >= nearDeltas.length / 2) return true;
        }
        return false;
    }

    private static boolean isOnGrid(double delta, double step) {
        double steps = delta / step;
        return Math.abs(steps - Math.rint(steps)) < 0.1;
    }

    private void checkTracking(CombatTick tick, CombatTick last, CombatTick beforeLast) {
        double speed = Math.abs(GrimMath.wrapDegrees(tick.targetYaw - last.targetYaw));
        double lastSpeed = Math.abs(GrimMath.wrapDegrees(last.targetYaw - beforeLast.targetYaw));
        if (Math.min(speed, lastSpeed) < MIN_TARGET_SPEED || Math.max(speed, lastSpeed) > MAX_TARGET_SPEED) return;

        residuals.add(Math.abs(GrimMath.wrapDegrees(tick.yaw - tick.targetYaw)) / speed);
        delayedResiduals.add(Math.abs(GrimMath.wrapDegrees(tick.yaw - last.targetYaw)) / lastSpeed);
        if (!residuals.isFull()) return;

        double error = Math.min(residuals.median(), delayedResiduals.median());
        if (error <= maxTrackingError) {
            flag(V.write(verbose()).f64(-1).f64(-1).f64(error));
        } else {
            reward();
        }
        residuals.clear();
        delayedResiduals.clear();
    }

    @Override
    protected void onReset() {
        residuals.clear();
        delayedResiduals.clear();
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        int samples = Math.max(40, config.getIntElse(getConfigName() + ".min-samples", 60));
        near = new SampleWindow(samples);
        away = new SampleWindow(samples);
        residuals = new SampleWindow(samples);
        delayedResiduals = new SampleWindow(samples);
        nearDeltas = new double[samples];
        nextNearDelta = 0;
        minNearRate = config.getDoubleElse(getConfigName() + ".min-off-grid-rate-near-target", 0.6);
        maxAwayRate = config.getDoubleElse(getConfigName() + ".max-off-grid-rate-elsewhere", 0.1);
        maxTrackingError = config.getDoubleElse(getConfigName() + ".max-tracking-error", 0.05);
    }
}
