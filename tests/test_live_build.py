"""The driver of a live build: what it does about the bots a build lets go."""

import importlib.util
from pathlib import Path
from types import SimpleNamespace

SCRIPTS = Path(__file__).parents[1] / "scripts"


def _driver(monkeypatch):
    monkeypatch.syspath_prepend(str(SCRIPTS))
    spec = importlib.util.spec_from_file_location(
        "live_build", SCRIPTS / "live-build.py"
    )
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _bot(name):
    return SimpleNamespace(name=name, bridge=SimpleNamespace(body_id=f"body-{name}"))


def test_a_bot_the_build_let_go_joins_again_after_a_while(monkeypatch):
    live = _driver(monkeypatch)
    bots, away = [_bot("B0"), _bot("B1")], {}
    snap = {"status": "RUNNING", "bodies": ["body-B0"]}
    assert live.join_again(bots, snap, away, 1000) == []
    assert live.join_again(bots, snap, away, 1000 + live.AGAIN_S - 1) == []
    assert live.join_again(bots, snap, away, 1000 + live.AGAIN_S) == [bots[1]]
    assert live.join_again(bots, snap, away, 1001 + live.AGAIN_S) == [], "once"
    both = {"status": "RUNNING", "bodies": ["body-B0", "body-B1"]}
    assert live.join_again(bots, both, away, 5000) == []
    assert live.join_again(bots, snap, away, 5001) == [], "counted anew"


def test_nobody_joins_a_build_that_is_over(monkeypatch):
    live = _driver(monkeypatch)
    away = {"B0": 0.0}
    over = {"status": "FAILED", "bodies": []}
    assert live.join_again([_bot("B0")], over, away, 9000) == []
