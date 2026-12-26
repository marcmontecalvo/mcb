# ruff: noqa: E501
"""Lays out small machines in the real game (GameTest ``Bench``) and tells what they do, tick by tick."""

import json
import os
import subprocess
from pathlib import Path

from mclab.bootstrap import java
from mclab.paths import ROOT, RUNTIME


def run(trials: list[dict], ticks: int, folder: Path) -> list[list[dict]]:
    """A trial: blocks {"x,y,z": state}, size, carts ["x,y,z"], then [[tick, "x,y,z", state]]."""
    folder.mkdir(parents=True, exist_ok=True)
    plan, out = folder / "bench.json", folder / "bench-out.json"
    plan.write_text(json.dumps({"ticks": ticks, "trials": trials}))
    out.unlink(missing_ok=True)
    env = {
        **os.environ,
        "MCB_BENCH": str(plan),
        "MCB_BENCH_OUT": str(out),
        "JAVA_HOME": str(java().parent.parent),
        "GRADLE_USER_HOME": str(RUNTIME / "gradle-cache"),
    }
    done = subprocess.run(
        ["sh", "gradlew", "-p", ".", "runGametest", "-Ptests=mcb-gametest:bench_bench"],
        cwd=ROOT / "mcb-lab",
        env=env,
        capture_output=True,
        text=True,
        check=False,
    )
    if not out.exists():
        raise RuntimeError(done.stdout[-3000:] + done.stderr[-3000:])
    return json.loads(out.read_text())
