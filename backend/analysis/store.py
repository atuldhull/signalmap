"""File-based storage on the laptop (data stays local; DPDP). Layout: $SIGNALMAP_DATA/{sessions,runs,validation,offsets}/<id>.json"""
import json
import os
import re
from pathlib import Path

_ID = re.compile(r"^[A-Za-z0-9._-]{1,128}$")


def data_dir() -> Path:
    return Path(os.environ.get("SIGNALMAP_DATA", Path(__file__).resolve().parents[1] / "data"))


def valid_id(name: str) -> bool:
    """Safe file name: letters, digits, '.', '_', '-' only (no paths), and not '.' or '..'."""
    return bool(_ID.match(name)) and name not in (".", "..")


def _path(kind: str, item_id: str) -> Path:
    if not valid_id(item_id):
        raise ValueError(f"invalid id {item_id!r}")
    d = data_dir() / kind
    d.mkdir(parents=True, exist_ok=True)
    return d / f"{item_id}.json"


def save(kind: str, item_id: str, obj: dict) -> Path:
    p = _path(kind, item_id)
    tmp = p.with_suffix(".tmp")
    tmp.write_text(json.dumps(obj, indent=1), encoding="utf-8")
    tmp.replace(p)
    return p


def load(kind: str, item_id: str) -> dict:
    p = _path(kind, item_id)
    if not p.exists():
        raise KeyError(f"{kind}/{item_id} not found")
    return json.loads(p.read_text(encoding="utf-8"))


def exists(kind: str, item_id: str) -> bool:
    return _path(kind, item_id).exists()


def list_ids(kind: str) -> list[str]:
    d = data_dir() / kind
    if not d.exists():
        return []
    return sorted((p.stem for p in d.glob("*.json")), key=lambda s: (d / f"{s}.json").stat().st_mtime)
