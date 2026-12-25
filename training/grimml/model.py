import hashlib
import json
import math

import numpy as np

from .features import NAMES
from .schema import SCHEMA_VERSION, WINDOW_TICKS

HEADER = "GRIM-COMBAT-MODEL 1 "


def export(classifier, threshold, details):
    prior = float(classifier.init_.class_prior_[1])
    trees = []
    for stage in classifier.estimators_:
        tree = stage[0].tree_
        values = [float(value) * classifier.learning_rate for value in tree.value[:, 0, 0]]
        for node in reversed(range(tree.node_count)):
            left, right = tree.children_left[node], tree.children_right[node]
            if left >= 0:
                weights = tree.weighted_n_node_samples
                values[node] = float((values[left] * weights[left] + values[right] * weights[right]) / (weights[left] + weights[right]))
        trees.append({
            "feature": [int(feature) if feature >= 0 else -1 for feature in tree.feature],
            "threshold": [float(value) for value in tree.threshold],
            "left": [int(child) for child in tree.children_left],
            "right": [int(child) for child in tree.children_right],
            "value": values,
        })
    content = {
        "schema": SCHEMA_VERSION,
        "windowTicks": WINDOW_TICKS,
        "features": list(NAMES),
        "bias": math.log(prior / (1 - prior)),
        "threshold": float(threshold),
        "details": details,
        "trees": trees,
    }
    body = json.dumps(content, separators=(",", ":"))
    return HEADER + hashlib.sha256(body.encode("utf-8")).hexdigest() + "\n" + body


def parse(text):
    header, body = text.split("\n", 1)
    if not header.startswith(HEADER) or header[len(HEADER):] != hashlib.sha256(body.encode("utf-8")).hexdigest():
        raise ValueError("The model file is damaged")
    return json.loads(body)


def predict(content, features):
    total = content["bias"]
    for tree in content["trees"]:
        node = 0
        while tree["feature"][node] >= 0:
            value = float(np.float32(features[tree["feature"][node]]))
            node = tree["left"][node] if value <= tree["threshold"][node] else tree["right"][node]
        total += tree["value"][node]
    return 1 / (1 + math.exp(-total))
