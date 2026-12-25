import random
from pathlib import Path

from grimml import features, model
from grimml.train import train
from tests.synthetic import make_window, make_windows

DIRECTORY = Path(__file__).resolve().parents[2] / "common" / "src" / "test" / "resources" / "ml"


def create():
    classifier, _ = train(make_windows(), false_positive_rate=0.05, allow_small=True)
    text = model.export(classifier, 0.9, {"synthetic": True})
    content = model.parse(text)
    rng = random.Random(99)
    windows = [make_window(rng, number % 2 == 1) for number in range(20)]
    lines = []
    for window in windows:
        row = features.extract(window)
        lines.append(",".join(repr(value) for value in [model.predict(content, row), *row]))
    return text, b"".join(windows), "\n".join(lines) + "\n"


def write():
    text, windows, expected = create()
    DIRECTORY.mkdir(parents=True, exist_ok=True)
    (DIRECTORY / "synthetic-model.grimml").write_text(text, encoding="utf-8", newline="\n")
    (DIRECTORY / "windows.bin").write_bytes(windows)
    (DIRECTORY / "expected.csv").write_text(expected, encoding="utf-8", newline="\n")


if __name__ == "__main__":
    write()
