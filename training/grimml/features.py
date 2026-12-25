import math

from .schema import (INSIDE, JUMP, KNOCKBACK, OUTSIDE, RELIABLE, SWAPPED_BEFORE_ATTACK, TICK)

NAMES = (
    "click_rate", "click_interval_mean", "click_interval_std", "multi_click_rate", "attack_rate", "hit_ratio",
    "yaw_speed_mean", "yaw_speed_std", "yaw_accel_mean", "yaw_jerk_mean", "pitch_speed_mean", "pitch_accel_mean",
    "yaw_error_mean", "yaw_error_std", "pitch_error_mean", "pitch_error_std", "yaw_error_at_attack",
    "inside_rate", "outside_rate", "target_speed_mean", "tracking_gain", "tracking_correlation",
    "off_grid_rate", "still_rate", "snap_rate", "charge_at_attack", "swap_attack_rate",
    "entry_rate", "entry_delay_mean", "knockback_jump_rate",
    "distance_mean", "distance_std", "distance_at_attack",
)
MAX_ENTRY_DELAY = 10
MAX_GRID_STEPS = 30
SNAP_DEGREES = 20


class Stats:
    def __init__(self):
        self.sum = 0.0
        self.squares = 0.0
        self.count = 0

    def add(self, value):
        self.sum += value
        self.squares += value * value
        self.count += 1

    def mean(self, fallback=0.0):
        return self.sum / self.count if self.count else float(fallback)

    def std(self):
        if not self.count:
            return 0.0
        mean = self.sum / self.count
        return math.sqrt(max(0.0, self.squares / self.count - mean * mean))


def wrap(degrees):
    wrapped = math.fmod(degrees, 360)
    if wrapped >= 180:
        return wrapped - 360
    return wrapped + 360 if wrapped < -180 else wrapped


def extract(window):
    click_intervals, entry_delay = Stats(), Stats()
    yaw_speed, yaw_acceleration, yaw_jerk = Stats(), Stats(), Stats()
    pitch_speed, pitch_acceleration = Stats(), Stats()
    absolute_yaw_error, yaw_error, attack_yaw_error = Stats(), Stats(), Stats()
    absolute_pitch_error, pitch_error = Stats(), Stats()
    target_speed, attack_charge = Stats(), Stats()
    distance, attack_distance = Stats(), Stats()
    clicks = multi_clicks = attacks = attack_ticks = swap_attacks = inside = outside = 0
    grid_samples = off_grid = still = snaps = knockbacks = knockback_jumps = 0
    yaw_target = yaw_squares = target_squares = 0.0

    last = None
    last_yaw_delta = last_pitch_delta = last_acceleration = 0.0
    streak = 0
    last_click = entry = -1
    awaiting_jump = False
    n = 0

    for tick in TICK.iter_unpack(window):
        n += 1
        index, flags, ray, _, tick_clicks, tick_attacks, yaw, pitch, target_yaw, target_pitch, yaw_step, _, tick_distance = tick
        consecutive = last is not None and index - last[0] == 1 and bool(flags & last[1] & RELIABLE)
        if not consecutive:
            streak = 0
            last_click = entry = -1
            awaiting_jump = False

        clicks += tick_clicks
        attacks += tick_attacks
        if tick_clicks > 1:
            multi_clicks += 1
        if tick_clicks > 0:
            if last_click >= 0:
                click_intervals.add(index - last_click)
            last_click = index

        error = wrap(yaw - target_yaw)
        absolute_yaw_error.add(abs(error))
        yaw_error.add(error)
        absolute_pitch_error.add(abs(pitch - target_pitch))
        pitch_error.add(pitch - target_pitch)
        distance.add(tick_distance)
        inside += ray == INSIDE
        outside += ray == OUTSIDE

        if consecutive:
            yaw_delta = wrap(yaw - last[6])
            pitch_delta = pitch - last[7]
            target_delta = wrap(target_yaw - last[8])
            speed = abs(yaw_delta)
            yaw_speed.add(speed)
            pitch_speed.add(abs(pitch_delta))
            target_speed.add(abs(target_delta))
            yaw_target += yaw_delta * target_delta
            yaw_squares += yaw_delta * yaw_delta
            target_squares += target_delta * target_delta
            still += speed == 0
            snaps += speed >= SNAP_DEGREES
            if speed > 0 and yaw_step > 0 and speed / yaw_step <= MAX_GRID_STEPS:
                steps = speed / yaw_step
                grid_samples += 1
                off_grid += abs(steps - round(steps)) >= 0.1

            streak += 1
            if streak >= 2:
                acceleration = yaw_delta - last_yaw_delta
                yaw_acceleration.add(abs(acceleration))
                pitch_acceleration.add(abs(pitch_delta - last_pitch_delta))
                if streak >= 3:
                    yaw_jerk.add(abs(acceleration - last_acceleration))
                last_acceleration = acceleration
            last_yaw_delta = yaw_delta
            last_pitch_delta = pitch_delta

            if ray == INSIDE and last[2] == OUTSIDE:
                entry = index

        if tick_attacks > 0:
            attack_ticks += 1
            attack_yaw_error.add(abs(error))
            attack_distance.add(tick_distance)
            if consecutive:
                attack_charge.add(last[11])
            if flags & SWAPPED_BEFORE_ATTACK:
                swap_attacks += 1
        if entry >= 0 and (tick_attacks > 0 or index - entry >= MAX_ENTRY_DELAY):
            entry_delay.add(index - entry)
            entry = -1

        jump = bool(flags & JUMP)
        if awaiting_jump and jump:
            knockback_jumps += 1
        awaiting_jump = False
        if flags & KNOCKBACK:
            knockbacks += 1
            if jump:
                knockback_jumps += 1
            else:
                awaiting_jump = True
        last = tick

    total = max(1, n)
    moves = max(1, yaw_speed.count)
    return [
        clicks / total, click_intervals.mean(), click_intervals.std(), multi_clicks / total,
        attacks / total, attacks / max(1, clicks),
        yaw_speed.mean(), yaw_speed.std(), yaw_acceleration.mean(), yaw_jerk.mean(),
        pitch_speed.mean(), pitch_acceleration.mean(),
        absolute_yaw_error.mean(), yaw_error.std(), absolute_pitch_error.mean(), pitch_error.std(), attack_yaw_error.mean(),
        inside / total, outside / total,
        target_speed.mean(), yaw_target / target_squares if target_squares > 0 else 0.0,
        yaw_target / math.sqrt(yaw_squares * target_squares) if yaw_squares > 0 and target_squares > 0 else 0.0,
        off_grid / max(1, grid_samples), still / moves, snaps / moves,
        attack_charge.mean(), swap_attacks / max(1, attack_ticks),
        entry_delay.count / total, entry_delay.mean(MAX_ENTRY_DELAY), knockback_jumps / max(1, knockbacks),
        distance.mean(), distance.std(), attack_distance.mean(),
    ]
