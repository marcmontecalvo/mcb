"""The test run must not touch the real lab.

``MCLAB_SHARED_RUNTIME`` left over in a shell once sent the instance tests into the
real ``runtime/instances`` and overwrote server jars.
"""

import os
import shutil
import subprocess
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
PWSH = shutil.which("pwsh") or shutil.which("powershell")


def test_no_lab_variable_reaches_a_test():
    assert [name for name in os.environ if name.startswith("MCLAB_")] == []


def test_a_lab_variable_from_the_shell_is_removed(tmp_path):
    env = os.environ | {"MCLAB_SHARED_RUNTIME": str(tmp_path), "MCLAB_INSTANCE": "play"}
    target = f"{Path(__file__)}::test_no_lab_variable_reaches_a_test"

    run = subprocess.run(
        [sys.executable, "-m", "pytest", "-q", "-p", "no:cacheprovider", target],
        cwd=ROOT,
        env=env,
        capture_output=True,
        text=True,
    )

    assert run.returncode == 0, run.stdout


@pytest.mark.skipif(PWSH is None, reason="needs PowerShell")
def test_the_mod_build_leaves_the_shell_as_it_found_it(tmp_path):
    # a checkout with no toolchain: the build sets its variables, then stops
    (tmp_path / "scripts").mkdir()
    script = tmp_path / "scripts" / "build-mod.ps1"
    shutil.copy(ROOT / "scripts" / "build-mod.ps1", script)
    set_by_build = ("JAVA_HOME", "GRADLE_USER_HOME")
    env = {k: v for k, v in os.environ.items() if k not in set_by_build}
    command = (
        f"try {{ & '{script}' }} catch {{ }}; "
        '"[$env:MCLAB_SHARED_RUNTIME][$env:JAVA_HOME][$env:GRADLE_USER_HOME]"'
    )

    run = subprocess.run(
        [PWSH, "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", command],
        env=env,
        capture_output=True,
        text=True,
    )

    assert run.stdout.strip().splitlines()[-1] == "[][][]", run.stderr
