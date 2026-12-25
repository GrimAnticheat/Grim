import random
from collections import defaultdict


def assign_groups(windows):
    parent = {}

    def find(key):
        parent.setdefault(key, key)
        while parent[key] != key:
            parent[key] = parent[parent[key]]
            key = parent[key]
        return key

    for window in windows:
        parent[find(("player", window.player))] = find(("session", window.session))
    names = {}
    return [names.setdefault(find(("player", window.player)), len(names)) for window in windows]


def split(windows, groups, test_share, seed, holdout_cheat=None):
    labels = defaultdict(set)
    cheats = defaultdict(set)
    for window, group in zip(windows, groups):
        labels[group].add(window.label)
        if window.label:
            cheats[group].add(window.cheat_type)

    test = {group for group in labels if holdout_cheat is not None and holdout_cheat in cheats[group]}
    rng = random.Random(seed)
    for cheater in (False, True):
        members = sorted(group for group in labels if (1 in labels[group]) == cheater and group not in test)
        rng.shuffle(members)
        test.update(members[:max(1, round(len(members) * test_share))])
    train_rows = [row for row, group in enumerate(groups) if group not in test]
    test_rows = [row for row, group in enumerate(groups) if group in test]
    return train_rows, test_rows
