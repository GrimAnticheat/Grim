from collections import defaultdict, deque

from .features import NAMES
from .schema import WINDOW_TICKS

WINDOW_HOURS = WINDOW_TICKS / 20 / 3600
HISTORY = 8
MIN_SUSPICIOUS = 5


def ping_group(ping):
    return "ping under 50" if ping < 50 else "ping 50-150" if ping <= 150 else "ping over 150"


def count_alerts(windows, scores, threshold):
    recordings = defaultdict(list)
    for window, score in zip(windows, scores):
        recordings[window.recording].append((window, score))
    alerts = {0: 0, 1: 0}
    flagged = set()
    for rows in recordings.values():
        history = deque(maxlen=HISTORY)
        for window, score in rows:
            history.append(score >= threshold)
            if history[-1] and sum(history) >= MIN_SUSPICIOUS:
                alerts[window.label] += 1
                flagged.add(window.player)
                history.clear()
    return alerts, flagged


def rates(rows):
    legit = [flagged for label, flagged in rows if label == 0]
    cheat = [flagged for label, flagged in rows if label == 1]
    flagged = sum(legit) + sum(cheat)
    return {
        "legit_windows": len(legit),
        "cheat_windows": len(cheat),
        "precision": sum(cheat) / flagged if flagged else None,
        "recall": sum(cheat) / len(cheat) if cheat else None,
        "false_positive_rate": sum(legit) / len(legit) if legit else None,
    }


def evaluate(windows, features, scores, threshold):
    flags = [score >= threshold for score in scores]
    rows = list(zip((window.label for window in windows), flags))
    report = rates(rows)
    alerts, flagged_players = count_alerts(windows, scores, threshold)
    legit_players = {window.player for window in windows if window.label == 0}
    cheat_players = {window.player for window in windows if window.label == 1}
    legit_hours = report["legit_windows"] * WINDOW_HOURS
    report.update(
        legit_players=len(legit_players),
        cheat_players=len(cheat_players),
        legit_players_alerted=len(legit_players & flagged_players),
        cheat_players_alerted=len(cheat_players & flagged_players),
        legit_combat_hours=legit_hours,
        false_flagged_windows_per_hour=sum(flag for label, flag in rows if label == 0) / legit_hours if legit_hours else None,
        false_alerts_per_hour=alerts[0] / legit_hours if legit_hours else None,
    )

    hit_ratio = NAMES.index("hit_ratio")
    legit_ratios = sorted(row[hit_ratio] for window, row in zip(windows, features) if window.label == 0)
    skilled = legit_ratios[int(len(legit_ratios) * 0.75)] if legit_ratios else 0
    groups = defaultdict(list)
    for window, row, entry in zip(windows, features, rows):
        groups[ping_group(window.ping)].append(entry)
        groups[f"client protocol {window.client}"].append(entry)
        if window.label == 1:
            groups[f"cheat {window.cheat_type}"].append(entry)
        elif row[hit_ratio] >= skilled:
            groups["most accurate legit quarter"].append(entry)
    report["groups"] = {name: rates(entries) for name, entries in sorted(groups.items())}
    return report
