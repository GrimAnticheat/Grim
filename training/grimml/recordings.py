import json
import struct
import zlib
from dataclasses import dataclass
from pathlib import Path

from .schema import FORMAT_VERSION, MAGIC, SCHEMA_VERSION, TICK_BYTES, WINDOW_TICKS

HEADER = struct.Struct(">IHH")
WINDOW_HEADER = struct.Struct(">ii")
READ_BYTES = 4096
LABELS = {"LEGIT": 0, "CHEAT": 1}


class InvalidRecording(Exception):
    pass


@dataclass(frozen=True)
class Window:
    recording: str
    player: str
    session: str
    label: int
    cheat_type: str
    client: int
    ping: int
    ticks: bytes


def read_windows(path):
    raw = path.read_bytes()
    decompressor = zlib.decompressobj(zlib.MAX_WBITS | 16)
    data = bytearray()
    try:
        for start in range(0, len(raw), READ_BYTES):
            data += decompressor.decompress(raw[start:start + READ_BYTES])
    except zlib.error as error:
        if not data:
            raise InvalidRecording(f"{path.name}: {error}") from error
    if len(data) < HEADER.size:
        raise InvalidRecording(f"{path.name}: it is empty")
    magic, file_format, schema = HEADER.unpack_from(data)
    if magic != MAGIC or file_format != FORMAT_VERSION:
        raise InvalidRecording(f"{path.name}: it is not a supported recording")
    if schema != SCHEMA_VERSION:
        raise InvalidRecording(f"{path.name}: it uses schema {schema}, expected {SCHEMA_VERSION}")

    offset = HEADER.size
    windows = []
    while offset + WINDOW_HEADER.size <= len(data):
        ping, ticks = WINDOW_HEADER.unpack_from(data, offset)
        offset += WINDOW_HEADER.size
        if not 0 < ticks <= WINDOW_TICKS:
            raise InvalidRecording(f"{path.name}: a window has {ticks} ticks")
        size = ticks * TICK_BYTES
        if offset + size > len(data):
            break
        if ticks == WINDOW_TICKS:
            windows.append((ping, bytes(data[offset:offset + size])))
        offset += size
    return windows


def load_directory(directory):
    windows = []
    skipped = {"unreviewed": 0, "invalid": 0}
    for path in sorted(Path(directory).rglob("*.gmr")):
        try:
            info = json.loads(path.with_suffix(".json").read_text(encoding="utf-8"))
            if info["label"] not in LABELS:
                skipped["unreviewed"] += 1
                continue
            for ping, ticks in read_windows(path):
                windows.append(Window(path.stem, info["player"], info["session"], LABELS[info["label"]],
                                      info.get("cheatType") or "unknown", info["clientProtocol"], ping, ticks))
        except (OSError, ValueError, KeyError, InvalidRecording) as error:
            skipped["invalid"] += 1
            print(f"Skipping {path.name}: {error}")
    return windows, skipped
