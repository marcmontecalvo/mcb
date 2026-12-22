import io
import tarfile
import zipfile

import pytest

from mclab import bootstrap


def test_jdk_key_per_platform(monkeypatch):
    monkeypatch.setattr(bootstrap.sys, "platform", "win32")
    assert bootstrap.jdk_key() == "jdk"
    monkeypatch.setattr(bootstrap.sys, "platform", "darwin")
    assert bootstrap.jdk_key() == "jdk_macos_arm64"


def test_jdk_key_rejects_unsupported_platform(monkeypatch):
    monkeypatch.setattr(bootstrap.sys, "platform", "plan9")
    with pytest.raises(RuntimeError, match="plan9"):
        bootstrap.jdk_key()


def test_lock_has_an_entry_for_every_supported_platform():
    artifacts = bootstrap.lock()["artifacts"]
    for key in bootstrap.JDK_KEYS.values():
        assert key in artifacts


@pytest.mark.parametrize(
    "relative", ["jdk-25/bin/java.exe", "jdk-25/Contents/Home/bin/java"]
)
def test_java_found_for_either_layout(tmp_path, monkeypatch, relative):
    binary = tmp_path / "toolchains/jdk" / relative
    binary.parent.mkdir(parents=True)
    binary.touch()
    monkeypatch.setattr(bootstrap, "RUNTIME", tmp_path)
    assert bootstrap.java() == binary


def test_java_missing_or_ambiguous_asks_for_bootstrap(tmp_path, monkeypatch):
    monkeypatch.setattr(bootstrap, "RUNTIME", tmp_path)
    with pytest.raises(RuntimeError, match="bootstrap"):
        bootstrap.java()
    for relative in ("a/bin/java.exe", "b/Contents/Home/bin/java"):
        binary = tmp_path / "toolchains/jdk" / relative
        binary.parent.mkdir(parents=True)
        binary.touch()
    with pytest.raises(RuntimeError, match="bootstrap"):
        bootstrap.java()


def test_extract_tar(tmp_path):
    archive = tmp_path / "jdk.tar.gz"
    payload = b"#!/bin/sh\n"
    with tarfile.open(archive, "w:gz") as tarred:
        info = tarfile.TarInfo("jdk/bin/java")
        info.size = len(payload)
        tarred.addfile(info, io.BytesIO(payload))
    target = tmp_path / "out"
    target.mkdir()
    bootstrap._extract(archive, target)
    assert (target / "jdk/bin/java").read_bytes() == payload


def test_extract_tar_refuses_escaping_member(tmp_path):
    archive = tmp_path / "evil.tar"
    with tarfile.open(archive, "w") as tarred:
        info = tarfile.TarInfo("../escaped")
        info.size = 1
        tarred.addfile(info, io.BytesIO(b"x"))
    target = tmp_path / "out"
    target.mkdir()
    with pytest.raises(tarfile.FilterError):
        bootstrap._extract(archive, target)
    assert not (tmp_path / "escaped").exists()


def test_extract_zip_and_refuses_escaping_member(tmp_path):
    good = tmp_path / "good.zip"
    with zipfile.ZipFile(good, "w") as zipped:
        zipped.writestr("jdk/bin/java.exe", "x")
    target = tmp_path / "out"
    target.mkdir()
    bootstrap._extract(good, target)
    assert (target / "jdk/bin/java.exe").exists()

    evil = tmp_path / "evil.zip"
    with zipfile.ZipFile(evil, "w") as zipped:
        zipped.writestr("../escaped", "x")
    with pytest.raises(ValueError, match="Unsafe"):
        bootstrap._extract(evil, target)
