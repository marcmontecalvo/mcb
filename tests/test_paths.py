"""``paths.replace_file``: the one atomic swap every saved JSON file goes through."""

import os

import pytest

from mclab import paths


def _flaky_replace(denials: int, calls: list):
    real = os.replace

    def replace(source, target):
        calls.append((source, target))
        if len(calls) <= denials:
            raise PermissionError(5, "Access is denied")
        real(source, target)

    return replace


def test_a_target_held_open_briefly_is_replaced_once_it_is_let_go(
    tmp_path, monkeypatch
):
    target = tmp_path / "roster.json"
    target.write_text("old", encoding="utf-8")
    source = tmp_path / ".roster.tmp"
    source.write_text("new", encoding="utf-8")
    calls: list = []
    monkeypatch.setattr(paths.os, "replace", _flaky_replace(3, calls))
    monkeypatch.setattr(paths.time, "sleep", lambda seconds: None)

    paths.replace_file(source, target)

    assert target.read_text(encoding="utf-8") == "new"
    assert not source.exists()
    assert len(calls) == 4


def test_a_target_that_stays_locked_fails_loudly_and_keeps_both_files(
    tmp_path, monkeypatch
):
    target = tmp_path / "roster.json"
    target.write_text("old", encoding="utf-8")
    source = tmp_path / ".roster.tmp"
    source.write_text("new", encoding="utf-8")
    calls: list = []
    waits: list = []
    monkeypatch.setattr(paths.os, "replace", _flaky_replace(10_000, calls))
    monkeypatch.setattr(paths.time, "sleep", waits.append)

    with pytest.raises(PermissionError):
        paths.replace_file(source, target)

    assert len(calls) == paths.REPLACE_TRIES
    assert sum(waits) == pytest.approx((paths.REPLACE_TRIES - 1) * paths.REPLACE_WAIT_S)
    assert target.read_text(encoding="utf-8") == "old"
    assert source.exists()  # the caller decides whether to drop it


def test_other_errors_are_not_retried(tmp_path):
    with pytest.raises(FileNotFoundError):
        paths.replace_file(tmp_path / "missing.tmp", tmp_path / "target.json")


@pytest.mark.parametrize(
    ("name", "arena"),
    [
        ("arena", True),
        ("arena-sweep", True),
        ("arena2", False),
        ("arenas", False),
        ("play", False),
        ("lab", False),
        ("dash", False),
        ("", False),
        (None, False),
    ],
)
def test_an_instance_named_arena_or_arena_dash_something_hosts_the_lobby(name, arena):
    assert paths.is_arena_instance(name) is arena
