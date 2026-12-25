import math
import random

from grimml.recordings import Window
from grimml.schema import INSIDE, JUMP, KNOCKBACK, OUTSIDE, RELIABLE, SWAPPED_BEFORE_ATTACK, TICK, WINDOW_TICKS


def make_window(rng, cheat=False, start=0):
    step = rng.choice([0.0384, 0.15, 0.2612])
    yaw = target = rng.uniform(-180, 180)
    index = start
    ticks = bytearray()
    last_ray = OUTSIDE
    skill = rng.uniform(0.2, 0.5)
    for tick in range(WINDOW_TICKS):
        index += 1 if rng.random() > 0.01 else rng.randint(2, 30)
        target += 5 * math.sin(tick / rng.uniform(12, 18)) + rng.gauss(0, 0.5)
        error = target - yaw
        yaw += round((error * skill + rng.gauss(0, 2)) / step) * step
        if cheat:
            yaw += (target - yaw) * 0.6
        ray = INSIDE if abs(target - yaw) < 4 else OUTSIDE if abs(target - yaw) > 7 else 2
        attack = ray == INSIDE and (last_ray == OUTSIDE or rng.random() < 0.15)
        clicks = 1 if attack or rng.random() < 0.3 else 0
        flags = RELIABLE if rng.random() > 0.01 else 0
        if rng.random() < 0.03:
            flags |= KNOCKBACK | (JUMP if cheat or rng.random() < 0.3 else 0)
        if attack and rng.random() < 0.05:
            flags |= SWAPPED_BEFORE_ATTACK
        ticks += TICK.pack(index, flags, ray, 0, clicks + (rng.random() < 0.05), int(attack), yaw, rng.gauss(5, 2),
                           target, 5.0, step, rng.uniform(0.5, 1), rng.uniform(1, 3))
        last_ray = ray
    return bytes(ticks)


def make_windows(seed=1, legit=12, cheat=9, per_player=8):
    rng = random.Random(seed)
    windows = []
    for player in range(legit + cheat):
        label = int(player >= legit)
        for number in range(per_player):
            windows.append(Window(f"recording-{player}", f"player-{player}", f"session-{player}-{number // 4}", label,
                                  ("aim", "trigger", "clicker")[player % 3] if label else "unknown",
                                  rng.choice([47, 769]), rng.randint(5, 250), make_window(rng, bool(label), number * 400)))
    return windows
