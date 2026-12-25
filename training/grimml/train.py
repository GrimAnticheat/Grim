import argparse
import json
import sys
from collections import Counter
from pathlib import Path

import numpy as np
from sklearn.ensemble import GradientBoostingClassifier
from sklearn.model_selection import StratifiedGroupKFold

from . import features, metrics, model
from .recordings import load_directory
from .splits import assign_groups, split

MIN_LEGIT_PLAYERS = 20
MIN_CHEAT_PLAYERS = 8


class NotEnoughData(Exception):
    pass


def create_classifier(seed):
    return GradientBoostingClassifier(n_estimators=200, learning_rate=0.05, max_depth=3, min_samples_leaf=20,
                                      subsample=0.8, random_state=seed)


def balance(windows, rows):
    totals = Counter((windows[row].label, windows[row].player) for row in rows)
    players = Counter(label for label, _ in totals)
    weights = np.array([1 / (totals[windows[row].label, windows[row].player] * players[windows[row].label]) for row in rows])
    return weights * len(rows) / weights.sum()


def choose_threshold(windows, scores, false_positive_rate):
    legit = np.array([score for window, score in zip(windows, scores) if window.label == 0])
    return float(np.clip(np.nextafter(np.quantile(legit, 1 - false_positive_rate, method="higher"), 1), 0.5, 0.999))


def check_enough(windows, allow_small):
    legit = len({window.player for window in windows if window.label == 0})
    cheat = len({window.player for window in windows if window.label == 1})
    if legit < 4 or cheat < 4 or not allow_small and (legit < MIN_LEGIT_PLAYERS or cheat < MIN_CHEAT_PLAYERS):
        raise NotEnoughData(f"There are {legit} legit and {cheat} cheating players with full windows, "
                            f"but at least {MIN_LEGIT_PLAYERS} and {MIN_CHEAT_PLAYERS} are needed")


def train(windows, false_positive_rate=0.001, test_share=0.25, holdout_cheat=None, seed=1, allow_small=False):
    check_enough(windows, allow_small)
    rows = [features.extract(window.ticks) for window in windows]
    x = np.array(rows, dtype=np.float32)
    y = np.array([window.label for window in windows])
    groups = np.array(assign_groups(windows))
    if holdout_cheat is None:
        counts = Counter({window.cheat_type: 0 for window in windows if window.label == 1})
        counts.update(cheat for cheat, _ in {(window.cheat_type, window.player) for window in windows if window.label == 1})
        if len(counts) >= 3:
            holdout_cheat = min(counts, key=lambda cheat: (counts[cheat], cheat))

    train_rows, test_rows = split(windows, groups, test_share, seed, holdout_cheat)
    if len({y[row] for row in train_rows}) < 2 or len({groups[row] for row in train_rows if y[row]}) < 3:
        raise NotEnoughData("Too few cheating players are left for training after the held-out ones")

    out_of_fold = np.zeros(len(train_rows))
    folds = StratifiedGroupKFold(n_splits=3, shuffle=True, random_state=seed)
    for fit, check in folds.split(x[train_rows], y[train_rows], groups[train_rows]):
        fit_rows = [train_rows[row] for row in fit]
        classifier = create_classifier(seed)
        classifier.fit(x[fit_rows], y[fit_rows], balance(windows, fit_rows))
        out_of_fold[check] = classifier.predict_proba(x[[train_rows[row] for row in check]])[:, 1]
    threshold = choose_threshold([windows[row] for row in train_rows], out_of_fold, false_positive_rate)

    classifier = create_classifier(seed)
    classifier.fit(x[train_rows], y[train_rows], balance(windows, train_rows))
    scores = classifier.predict_proba(x[test_rows])[:, 1]
    report = {
        "threshold": threshold,
        "held_out_cheat": holdout_cheat,
        "training_windows": len(train_rows),
        "held_out": metrics.evaluate([windows[row] for row in test_rows], [rows[row] for row in test_rows], scores, threshold),
    }
    return classifier, report


def main():
    parser = argparse.ArgumentParser(description="Train a CombatML model from labelled Grim recordings")
    parser.add_argument("recordings", type=Path)
    parser.add_argument("--output", type=Path, default=Path("output"))
    parser.add_argument("--false-positive-rate", type=float, default=0.001)
    parser.add_argument("--holdout-cheat")
    parser.add_argument("--seed", type=int, default=1)
    parser.add_argument("--allow-small", action="store_true", help="train on too little data, for trying out the tools only")
    arguments = parser.parse_args()

    windows, skipped = load_directory(arguments.recordings)
    print(f"Loaded {len(windows)} full windows, skipped {skipped['unreviewed']} unreviewed and {skipped['invalid']} invalid recordings")
    try:
        classifier, report = train(windows, arguments.false_positive_rate, holdout_cheat=arguments.holdout_cheat,
                                   seed=arguments.seed, allow_small=arguments.allow_small)
    except NotEnoughData as error:
        sys.exit(str(error))

    arguments.output.mkdir(parents=True, exist_ok=True)
    details = {"heldOutWindows": report["held_out"]["legit_windows"] + report["held_out"]["cheat_windows"]}
    (arguments.output / "model.grimml").write_text(model.export(classifier, report["threshold"], details), encoding="utf-8", newline="\n")
    (arguments.output / "report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
