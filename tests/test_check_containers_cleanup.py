"""Regression tests for live check fixture cleanup and mixin metadata."""

from __future__ import annotations

import importlib.util
import sys
from contextlib import nullcontext

import pytest

from mclab.paths import ROOT


def _load_script(name: str):
    scripts_dir = str(ROOT / "scripts")
    if scripts_dir not in sys.path:
        sys.path.insert(0, scripts_dir)
    path = ROOT / "scripts" / name
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), path)
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


@pytest.mark.parametrize(
    ("script", "reach"),
    [
        ("check-containers.py", 6),
        ("check-placement.py", 9),  # its farthest block: out of reach, nine ahead
    ],
)
def test_check_clears_its_fixture_in_finally(monkeypatch, tmp_path, script, reach):
    """What a check leaves behind breaks the next one: chests block the fixture
    reset, and check-placement's pillar at (993,80,988) failed the scaffold check
    (battery qual-fbe3d78, run 20261201T013000737802Z)."""
    mod = _load_script(script)
    kits: list[dict] = []
    sent: list[str] = []
    closed: list[bool] = []

    class FakeBridge:
        def send(self, op, **_kw):
            sent.append(op)
            return {"sequence": len(sent)}

        def close(self):
            closed.append(True)

    monkeypatch.setattr(mod, "exclusive_arena", lambda: nullcontext())
    monkeypatch.setattr(mod, "results_folder", lambda: tmp_path)
    monkeypatch.setattr(mod, "open_bridge", lambda _f: FakeBridge())
    monkeypatch.setattr(
        mod, "spawn_ready", lambda _b: {"body": {"position": [990.5, 80.0, 988.5]}}
    )
    monkeypatch.setattr(mod, "feet_cell", lambda _s: [990, 80, 988])
    monkeypatch.setattr(mod, "kit", lambda _b, **kw: kits.append(kw) or {"nearby": []})

    def boom(*_a, **_kw):
        raise RuntimeError("simulated mid-check failure")

    monkeypatch.setattr(mod, "call", boom)
    monkeypatch.setattr(sys, "argv", [script])

    try:
        mod.main()
    except RuntimeError as error:
        assert "simulated mid-check failure" in str(error)

    assert len(kits) >= 2, f"expected cleanup kit call in finally, saw {kits}"
    assert "clear" in kits[-1], f"cleanup must clear its blocks, saw {kits[-1]}"
    assert min(kits[-1]["clear"][0], kits[-1]["clear"][2]) >= reach
    assert sent == ["despawn"]
    assert closed == [True]


def test_enderman_grief_mixin_disables_remapping_for_multi_target_shadow():
    """Multi-target @Mixin with @Shadow must set remap=false on unobfuscated 26.3."""
    source = (
        ROOT
        / "mcb-body/src/main/java/com/vulpine/mcb/arena/mixin/EndermanGriefMixin.java"
    ).read_text(encoding="utf-8")
    assert "@Shadow(remap = false)" in source
