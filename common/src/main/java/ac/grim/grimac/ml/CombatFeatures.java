package ac.grim.grimac.ml;

import lombok.experimental.UtilityClass;
import org.jetbrains.annotations.NotNull;

import java.nio.ByteBuffer;
import java.util.List;

@UtilityClass
public final class CombatFeatures {
    public static final List<String> NAMES = List.of(
            "click_rate", "click_interval_mean", "click_interval_std", "multi_click_rate", "attack_rate", "hit_ratio",
            "yaw_speed_mean", "yaw_speed_std", "yaw_accel_mean", "yaw_jerk_mean", "pitch_speed_mean", "pitch_accel_mean",
            "yaw_error_mean", "yaw_error_std", "pitch_error_mean", "pitch_error_std", "yaw_error_at_attack",
            "inside_rate", "outside_rate", "target_speed_mean", "tracking_gain", "tracking_correlation",
            "off_grid_rate", "still_rate", "snap_rate", "charge_at_attack", "swap_attack_rate",
            "entry_rate", "entry_delay_mean", "knockback_jump_rate",
            "distance_mean", "distance_std", "distance_at_attack");

    private static final int RELIABLE = 1;
    private static final int SWAPPED_BEFORE_ATTACK = 1 << 3;
    private static final int KNOCKBACK = 1 << 7;
    private static final int JUMP = 1 << 8;
    private static final int OUTSIDE = 1;
    private static final int INSIDE = 3;
    private static final int MAX_ENTRY_DELAY = 10;
    private static final double MAX_GRID_STEPS = 30;
    private static final double SNAP_DEGREES = 20;

    private static final class Stats {
        private double sum;
        private double squares;
        private int count;

        private void add(double value) {
            sum += value;
            squares += value * value;
            count++;
        }

        private double mean(double fallback) {
            return count == 0 ? fallback : sum / count;
        }

        private double std() {
            if (count == 0) return 0;
            double mean = sum / count;
            return Math.sqrt(Math.max(0, squares / count - mean * mean));
        }
    }

    public static double @NotNull [] extract(byte @NotNull [] window) {
        int n = window.length / CombatSchema.TICK_BYTES;
        ByteBuffer buffer = ByteBuffer.wrap(window);

        Stats clickIntervals = new Stats();
        Stats yawSpeed = new Stats();
        Stats yawAcceleration = new Stats();
        Stats yawJerk = new Stats();
        Stats pitchSpeed = new Stats();
        Stats pitchAcceleration = new Stats();
        Stats absoluteYawError = new Stats();
        Stats yawError = new Stats();
        Stats absolutePitchError = new Stats();
        Stats pitchError = new Stats();
        Stats attackYawError = new Stats();
        Stats targetSpeed = new Stats();
        Stats attackCharge = new Stats();
        Stats distance = new Stats();
        Stats attackDistance = new Stats();
        Stats entryDelay = new Stats();
        int clicks = 0;
        int multiClicks = 0;
        int attacks = 0;
        int attackTicks = 0;
        int swapAttacks = 0;
        int inside = 0;
        int outside = 0;
        int gridSamples = 0;
        int offGrid = 0;
        int still = 0;
        int snaps = 0;
        int knockbacks = 0;
        int knockbackJumps = 0;
        double yawTarget = 0;
        double yawSquares = 0;
        double targetSquares = 0;

        int lastIndex = 0;
        int lastFlags = 0;
        int lastRay = 0;
        double lastYaw = 0;
        double lastPitch = 0;
        double lastTargetYaw = 0;
        double lastCharge = 0;
        double lastYawDelta = 0;
        double lastPitchDelta = 0;
        double lastAcceleration = 0;
        int streak = 0;
        int lastClickIndex = -1;
        int entryIndex = -1;
        boolean awaitingJump = false;

        for (int i = 0; i < n; i++) {
            int index = buffer.getInt();
            int flags = buffer.getShort();
            int ray = buffer.get();
            buffer.get();
            int tickClicks = buffer.get();
            int tickAttacks = buffer.get();
            double yaw = buffer.getFloat();
            double pitch = buffer.getFloat();
            double targetYaw = buffer.getFloat();
            double targetPitch = buffer.getFloat();
            double yawStep = buffer.getFloat();
            double charge = buffer.getFloat();
            double tickDistance = buffer.getFloat();

            boolean consecutive = i > 0 && index - lastIndex == 1 && (flags & lastFlags & RELIABLE) != 0;
            if (!consecutive) {
                streak = 0;
                lastClickIndex = -1;
                entryIndex = -1;
                awaitingJump = false;
            }

            clicks += tickClicks;
            attacks += tickAttacks;
            if (tickClicks > 1) multiClicks++;
            if (tickClicks > 0) {
                if (lastClickIndex >= 0) clickIntervals.add(index - lastClickIndex);
                lastClickIndex = index;
            }

            double error = wrap(yaw - targetYaw);
            absoluteYawError.add(Math.abs(error));
            yawError.add(error);
            absolutePitchError.add(Math.abs(pitch - targetPitch));
            pitchError.add(pitch - targetPitch);
            distance.add(tickDistance);
            if (ray == INSIDE) inside++;
            if (ray == OUTSIDE) outside++;

            if (consecutive) {
                double yawDelta = wrap(yaw - lastYaw);
                double pitchDelta = pitch - lastPitch;
                double targetDelta = wrap(targetYaw - lastTargetYaw);
                double speed = Math.abs(yawDelta);
                yawSpeed.add(speed);
                pitchSpeed.add(Math.abs(pitchDelta));
                targetSpeed.add(Math.abs(targetDelta));
                yawTarget += yawDelta * targetDelta;
                yawSquares += yawDelta * yawDelta;
                targetSquares += targetDelta * targetDelta;
                if (speed == 0) still++;
                if (speed >= SNAP_DEGREES) snaps++;
                if (speed > 0 && yawStep > 0 && speed / yawStep <= MAX_GRID_STEPS) {
                    double steps = speed / yawStep;
                    gridSamples++;
                    if (Math.abs(steps - Math.rint(steps)) >= 0.1) offGrid++;
                }

                streak++;
                if (streak >= 2) {
                    double acceleration = yawDelta - lastYawDelta;
                    yawAcceleration.add(Math.abs(acceleration));
                    pitchAcceleration.add(Math.abs(pitchDelta - lastPitchDelta));
                    if (streak >= 3) yawJerk.add(Math.abs(acceleration - lastAcceleration));
                    lastAcceleration = acceleration;
                }
                lastYawDelta = yawDelta;
                lastPitchDelta = pitchDelta;

                if (ray == INSIDE && lastRay == OUTSIDE) entryIndex = index;
            }

            if (tickAttacks > 0) {
                attackTicks++;
                attackYawError.add(Math.abs(error));
                attackDistance.add(tickDistance);
                if (consecutive) attackCharge.add(lastCharge);
                if ((flags & SWAPPED_BEFORE_ATTACK) != 0) swapAttacks++;
            }
            if (entryIndex >= 0 && (tickAttacks > 0 || index - entryIndex >= MAX_ENTRY_DELAY)) {
                entryDelay.add(index - entryIndex);
                entryIndex = -1;
            }

            boolean jump = (flags & JUMP) != 0;
            if (awaitingJump && jump) knockbackJumps++;
            awaitingJump = false;
            if ((flags & KNOCKBACK) != 0) {
                knockbacks++;
                if (jump) {
                    knockbackJumps++;
                } else {
                    awaitingJump = true;
                }
            }

            lastIndex = index;
            lastFlags = flags;
            lastRay = ray;
            lastYaw = yaw;
            lastPitch = pitch;
            lastTargetYaw = targetYaw;
            lastCharge = charge;
        }

        int moves = Math.max(1, yawSpeed.count);
        int total = Math.max(1, n);
        return new double[]{
                (double) clicks / total, clickIntervals.mean(0), clickIntervals.std(), (double) multiClicks / total,
                (double) attacks / total, (double) attacks / Math.max(1, clicks),
                yawSpeed.mean(0), yawSpeed.std(), yawAcceleration.mean(0), yawJerk.mean(0),
                pitchSpeed.mean(0), pitchAcceleration.mean(0),
                absoluteYawError.mean(0), yawError.std(), absolutePitchError.mean(0), pitchError.std(), attackYawError.mean(0),
                (double) inside / total, (double) outside / total,
                targetSpeed.mean(0), targetSquares > 0 ? yawTarget / targetSquares : 0,
                yawSquares > 0 && targetSquares > 0 ? yawTarget / Math.sqrt(yawSquares * targetSquares) : 0,
                (double) offGrid / Math.max(1, gridSamples), (double) still / moves, (double) snaps / moves,
                attackCharge.mean(0), (double) swapAttacks / Math.max(1, attackTicks),
                (double) entryDelay.count / total, entryDelay.mean(MAX_ENTRY_DELAY), (double) knockbackJumps / Math.max(1, knockbacks),
                distance.mean(0), distance.std(), attackDistance.mean(0)
        };
    }

    private static double wrap(double degrees) {
        double wrapped = degrees % 360;
        if (wrapped >= 180) return wrapped - 360;
        return wrapped < -180 ? wrapped + 360 : wrapped;
    }
}
