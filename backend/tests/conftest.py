import json
from pathlib import Path

import pytest

FIXTURES = Path(__file__).resolve().parent / "data"   # B's analysis fixtures (team fixtures: contracts/fixtures)


@pytest.fixture(autouse=True)
def _tmp_data(tmp_path, monkeypatch):
    monkeypatch.setenv("SIGNALMAP_DATA", str(tmp_path / "data"))


@pytest.fixture(scope="session")
def fixture_sessions():
    return [json.loads((FIXTURES / n).read_text(encoding="utf-8"))
            for n in ("session_a_s2_walk.json", "session_b_s1_dwells.json")]


@pytest.fixture(scope="session")
def mock_sessions():
    from analysis.mock import make_all
    return make_all(1)
