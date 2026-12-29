"""Bootstrap on a runtime that already holds an older game version."""

import hashlib
import json
import subprocess
import zipfile

import pytest

from mclab import bootstrap


@pytest.fixture
def runtime(tmp_path, monkeypatch):
    """An empty runtime with its downloads there, and the lock that names them."""
    downloads = tmp_path / "runtime/downloads"
    downloads.mkdir(parents=True)
    server = tmp_path / "server"
    artifacts = {}

    def locked(key, name, payload=None):
        path = downloads / name
        if payload is None:
            with zipfile.ZipFile(path, "w") as zipped:
                zipped.writestr(f"{key}/bin/java.exe", name)
        else:
            path.write_bytes(payload)
        artifacts[key] = {
            "name": name,
            "url": "https://example.invalid/" + name,
            "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
        }

    locked("jdk", "jdk.zip")
    locked("gradle", "gradle-new.zip")
    locked("minecraft_server", "server-new.jar", b"new server")
    locked("fabric_launcher", "launch-new.jar", b"new launcher")
    locked("carpet", "fabric-carpet-26.4.1+v2.jar", b"new carpet")
    locked("fabric_api", "fabric-api-2+26.4.1.jar", b"new api")
    monkeypatch.setattr(bootstrap.sys, "platform", "win32")
    monkeypatch.setattr(bootstrap, "RUNTIME", tmp_path / "runtime")
    monkeypatch.setattr(bootstrap, "SERVER", server)
    monkeypatch.setattr(bootstrap, "lock", lambda: {"artifacts": artifacts})
    monkeypatch.setattr(bootstrap, "_lab_properties", lambda settings: {"a": "b"})
    monkeypatch.setattr(bootstrap, "_world_properties", lambda settings: {"a": "b"})
    return tmp_path


def test_an_upgrade_leaves_one_carpet_and_one_fabric_api(runtime):
    mods = runtime / "server/mods"
    mods.mkdir(parents=True)
    for old in ("fabric-carpet-26.3+v1.jar", "fabric-api-1+26.3.jar"):
        (mods / old).write_bytes(b"old")
    (mods / "mcb-body-0.1.0.jar").write_bytes(b"ours")
    (mods / "someone-elses-mod.jar").write_bytes(b"theirs")

    bootstrap.bootstrap()

    assert sorted(p.name for p in mods.iterdir()) == [
        "fabric-api-2+26.4.1.jar",
        "fabric-carpet-26.4.1+v2.jar",
        "mcb-body-0.1.0.jar",
        "someone-elses-mod.jar",
    ]


def test_an_older_gradle_that_bootstrap_installed_is_replaced(runtime):
    old = runtime / "runtime/toolchains/gradle"
    (old / "gradle-old").mkdir(parents=True)
    (old / ".sha256").write_text("0" * 64)

    bootstrap.bootstrap()

    assert not (old / "gradle-old").exists()
    assert (old / "gradle/bin/java.exe").exists()
    locked = bootstrap.lock()["artifacts"]["gradle"]["sha256"]
    assert (old / ".sha256").read_text() == locked


@pytest.mark.parametrize("name", ["gradle", "jdk"])
def test_a_toolchain_bootstrap_did_not_install_is_left_alone(runtime, name):
    target = runtime / "runtime/toolchains" / name
    target.mkdir(parents=True)
    (target / "mine.txt").write_text("keep")
    with pytest.raises(RuntimeError, match="Unexpected existing toolchain"):
        bootstrap.bootstrap()
    assert (target / "mine.txt").read_text() == "keep"


def test_another_jdk_is_never_replaced_because_servers_run_from_it(runtime):
    target = runtime / "runtime/toolchains/jdk"
    target.mkdir(parents=True)
    (target / ".sha256").write_text("0" * 64)
    with pytest.raises(RuntimeError, match="Unexpected existing toolchain"):
        bootstrap.bootstrap()


def test_download_uses_curl_and_checks_the_file(tmp_path, monkeypatch):
    monkeypatch.setattr(bootstrap, "RUNTIME", tmp_path)
    calls = []

    def curl(command, check):
        assert check
        calls.append(command)
        (tmp_path / "downloads/x.jar.partial").write_bytes(b"body")

    monkeypatch.setattr(subprocess, "run", curl)
    good = {
        "name": "x.jar",
        "url": "https://example.invalid/x.jar",
        "sha256": hashlib.sha256(b"body").hexdigest(),
    }
    assert bootstrap.download(good).read_bytes() == b"body"
    assert calls[0][0] == "curl" and calls[0][-1] == good["url"]
    bootstrap.download(good)
    assert len(calls) == 1, "a file that is already right is not fetched again"

    with pytest.raises(ValueError, match="Checksum mismatch"):
        bootstrap.download(good | {"sha256": "0" * 64})
    assert not (tmp_path / "downloads/x.jar.partial").exists()


def test_the_lock_names_one_game_version_everywhere():
    text = json.dumps(bootstrap.lock())
    assert "26.4.1" in text
    assert "26.3" not in text
