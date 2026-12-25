import gzip
import json
import struct

import numpy as np
import pytest

from grimml import features, metrics, model
from grimml.recordings import InvalidRecording, Window, load_directory, read_windows
from grimml.schema import SCHEMA_VERSION, TICK_BYTES, WINDOW_TICKS
from grimml.splits import assign_groups, split
from grimml.train import NotEnoughData, choose_threshold, train
from tests import fixtures
from tests.synthetic import make_windows


@pytest.fixture(scope="module")
def windows():
    return make_windows()


@pytest.fixture(scope="module")
def trained(windows):
    return train(windows, false_positive_rate=0.05, allow_small=True)


def write(path, chunks, schema=SCHEMA_VERSION, label="CHEAT"):
    data = struct.pack(">IHH", 0x47524D4C, 1, schema)
    for ping, ticks in chunks:
        data += struct.pack(">ii", ping, len(ticks) // TICK_BYTES) + ticks
    path.write_bytes(gzip.compress(data))
    path.with_suffix(".json").write_text(json.dumps({"player": "p", "session": "s", "label": label, "clientProtocol": 769}))


def test_reads_full_windows_and_skips_the_rest(tmp_path, windows):
    ticks = windows[0].ticks
    write(tmp_path / "a.gmr", [(40, ticks), (41, ticks[:TICK_BYTES * 5])])
    write(tmp_path / "b.gmr", [(40, ticks)], label="UNREVIEWED")
    write(tmp_path / "c.gmr", [(40, ticks)], schema=99)
    loaded, skipped = load_directory(tmp_path)
    assert [(window.ping, window.ticks, window.label) for window in loaded] == [(40, ticks, 1)]
    assert skipped == {"unreviewed": 1, "invalid": 1}


def test_reads_recordings_cut_off_by_a_crash(tmp_path, windows):
    path = tmp_path / "a.gmr"
    write(path, [(40, window.ticks) for window in windows[:4]])
    path.write_bytes(path.read_bytes()[:-2000])
    assert 0 < len(read_windows(path)) < 4


def test_rejects_other_files(tmp_path):
    path = tmp_path / "a.gmr"
    path.write_bytes(b"something else")
    with pytest.raises(InvalidRecording):
        read_windows(path)


def test_split_never_shares_players_or_sessions():
    windows = [Window(str(row), f"p{row % 40}", f"s{row % 40 // 2 if row % 40 < 4 else row % 40}", int(row % 40 > 25),
                      f"c{row % 3}", 47, 0, b"") for row in range(400)]
    groups = assign_groups(windows)
    train_rows, test_rows = split(windows, groups, 0.25, 1, "c1")
    assert sorted(train_rows + test_rows) == list(range(400))
    for key in ("player", "session"):
        assert not {getattr(windows[row], key) for row in train_rows} & {getattr(windows[row], key) for row in test_rows}
    assert "c1" not in {windows[row].cheat_type for row in train_rows if windows[row].label}


def test_exported_model_matches_scikit_learn(windows, trained):
    classifier, report = trained
    content = model.parse(model.export(classifier, report["threshold"], {}))
    rows = [features.extract(window.ticks) for window in windows]
    expected = classifier.predict_proba(np.array(rows, dtype=np.float32))[:, 1]
    assert np.allclose([model.predict(content, row) for row in rows], expected, rtol=0, atol=1e-12)


def test_damaged_model_is_refused(trained):
    text = model.export(trained[0], 0.9, {})
    with pytest.raises(ValueError):
        model.parse(text.replace("0.9", "0.1", 1))


def test_report_has_a_cheat_the_model_never_saw(trained):
    report = trained[1]
    assert report["held_out_cheat"] in ("aim", "trigger", "clicker")
    assert f"cheat {report['held_out_cheat']}" in report["held_out"]["groups"]


def test_refuses_too_little_data(windows):
    with pytest.raises(NotEnoughData):
        train(windows)


def test_threshold_respects_the_false_positive_rate():
    windows = [Window("r", "p", "s", 0, "", 47, 0, b"")] * 1000
    scores = np.linspace(0, 0.95, 1000)
    threshold = choose_threshold(windows, scores, 0.01)
    assert (scores >= threshold).mean() <= 0.01


def test_alerts_need_several_suspicious_windows():
    windows = [Window("r", "p", "s", 0, "", 47, 0, b"")] * 10
    assert metrics.count_alerts(windows, [1, 0] * 3 + [0] * 4, 0.5)[0][0] == 0
    assert metrics.count_alerts(windows, [1] * 5 + [0] * 5, 0.5)[0][0] == 1


def test_java_fixtures_are_current():
    text = (fixtures.DIRECTORY / "synthetic-model.grimml").read_text(encoding="utf-8")
    content = model.parse(text)
    data = (fixtures.DIRECTORY / "windows.bin").read_bytes()
    size = WINDOW_TICKS * TICK_BYTES
    lines = (fixtures.DIRECTORY / "expected.csv").read_text().splitlines()
    assert len(lines) == len(data) // size
    for number, line in enumerate(lines):
        row = features.extract(data[number * size:(number + 1) * size])
        assert [float(value) for value in line.split(",")] == [model.predict(content, row), *row]
