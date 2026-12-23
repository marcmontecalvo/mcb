import pytest

from mclab import natural_world

LAB = "level-name=world\nlevel-seed=1\nlevel-type=minecraft:flat\n"


@pytest.fixture
def lab(monkeypatch, tmp_path):
    """The lab's properties in a tmp folder, with the server calls recorded."""
    properties, backup = tmp_path / "server.properties", tmp_path / "lab.bak"
    properties.write_text(LAB)
    monkeypatch.setattr(natural_world, "PROPERTIES", properties)
    monkeypatch.setattr(natural_world, "BACKUP", backup)
    monkeypatch.setattr(natural_world, "SERVER", tmp_path / "server")
    monkeypatch.setattr(natural_world, "SNAPSHOTS", tmp_path / "natural")
    calls = []
    monkeypatch.setattr(natural_world, "stop", lambda: calls.append("stop"))
    monkeypatch.setattr(natural_world, "start", lambda: calls.append("start"))
    return properties, backup, calls


def test_property_edit_only_touches_named_keys():
    text = "level-name=world\nlevel-type=minecraft\\:flat\nserver-port=25575\n"
    edited = natural_world.set_properties(text, {"level-name": "natural-1"})
    assert edited == text.replace("level-name=world", "level-name=natural-1")


def test_the_server_points_at_the_seed_and_back(lab):
    properties, backup, calls = lab
    with natural_world.natural_world(1337):
        text = properties.read_text()
        assert "level-name=natural-1337" in text
        assert "level-seed=1337" in text
        assert "level-type=minecraft\\:normal" in text
        assert backup.read_text() == LAB
    assert properties.read_text() == LAB and not backup.exists()
    assert calls == ["stop", "stop"]


def test_the_lab_comes_back_when_the_run_fails(lab):
    properties, backup, _ = lab
    with pytest.raises(KeyboardInterrupt), natural_world.natural_world(1337):
        raise KeyboardInterrupt
    assert properties.read_text() == LAB and not backup.exists()


def test_natural_world_restores_properties_left_switched_by_a_killed_run(lab):
    properties, backup, _ = lab
    properties.write_text("level-name=natural-7\nlevel-seed=7\nlevel-type=x\n")
    backup.write_text(LAB)  # the dead run's backup
    with natural_world.natural_world(9):
        assert "level-name=natural-9" in properties.read_text()
        assert backup.read_text() == LAB
    assert properties.read_text() == LAB and not backup.exists()


def test_restore_lab_has_nothing_to_do_without_a_backup(lab):
    assert natural_world.restore_lab() is False
    assert lab[2] == []


def test_restore_replaces_the_played_world_with_the_snapshot(lab, tmp_path):
    level = natural_world.level(9)
    saved, live = tmp_path / "natural" / level, tmp_path / "server" / level
    saved.mkdir(parents=True)
    (saved / "level.dat").write_text("fresh")
    live.mkdir(parents=True)
    (live / "level.dat").write_text("played")
    (live / "extra").touch()
    natural_world.restore(9)
    assert [p.name for p in live.iterdir()] == ["level.dat"]
    assert (live / "level.dat").read_text() == "fresh"
    assert lab[2] == ["stop", "start"]


def test_restore_with_stopped_true_skips_redundant_stop(lab, tmp_path):
    level = natural_world.level(9)
    saved, live = tmp_path / "natural" / level, tmp_path / "server" / level
    saved.mkdir(parents=True)
    (saved / "level.dat").write_text("fresh")
    live.mkdir(parents=True)
    (live / "level.dat").write_text("played")
    natural_world.restore(9, stopped=True)
    assert (live / "level.dat").read_text() == "fresh"
    assert lab[2] == ["start"]


def test_wait_state_returns_on_a_wanted_state_and_times_out(monkeypatch):
    states = iter(["starting", "running"])
    monkeypatch.setattr(natural_world.server, "status", lambda: {"state": next(states)})
    monkeypatch.setattr(natural_world.time, "sleep", lambda _: None)
    natural_world.wait_state({"running"}, 5)
    with pytest.raises(TimeoutError):
        natural_world.wait_state({"running"}, 0)


def test_wait_state_polls_at_wait_poll_seconds(monkeypatch):
    assert natural_world.WAIT_POLL_SECONDS == 0.5
    states = iter(["starting", "running"])
    sleeps = []
    monkeypatch.setattr(natural_world.server, "status", lambda: {"state": next(states)})
    monkeypatch.setattr(natural_world.time, "sleep", sleeps.append)
    natural_world.wait_state({"running"}, 5)
    assert sleeps == [0.5]


class _BodilessClient:
    """A session with no bot body (a person)."""

    run_id, episode_id, body_id = "run", "ep", "body"

    def __init__(self, polls_to_end=2):
        self.events: list[dict] = []
        self.heartbeats: list[bool] = []
        self._polls = polls_to_end

    def state(self, *, heartbeat=True):
        self.heartbeats.append(heartbeat)
        self._polls -= 1
        if self._polls == 0:
            self.events.append(
                {
                    "type": "course_episode_complete",
                    "run_id": "run",
                    "episode_id": "ep",
                    "body_id": "body",
                }
            )
        return {}


def test_waiting_on_a_bodiless_attempt_sends_no_heartbeat(monkeypatch):
    # review of e029b74: heartbeat is a body op; with no body every one was rejected
    # (wrong_identity) twice a second for the whole attempt. The lab watches no
    # heartbeat for these sessions (no course watchdog).
    monkeypatch.setattr(natural_world, "POLL_SECONDS", 0)
    client = _BodilessClient()
    terminal = natural_world.wait_terminal(client, 5)
    assert terminal["type"] == "course_episode_complete"
    assert client.heartbeats and not any(client.heartbeats)


def test_waiting_on_an_attempt_gives_up_at_its_deadline():
    with pytest.raises(TimeoutError):
        natural_world.wait_terminal(_BodilessClient(), 0)


def test_the_settings_backup_belongs_to_one_server():
    """Two servers with natural runs at once: one must not restore the other's port."""
    import json
    import os
    import subprocess
    import sys

    def backup(instance):
        env = {**os.environ, "MCLAB_INSTANCE": instance}
        code = (
            "import json; from mclab import natural_world as n;"
            "from mclab.paths import INSTANCE_RUNTIME as r;"
            "print(json.dumps([str(n.BACKUP), str(r)]))"
        )
        out = subprocess.run(
            [sys.executable, "-c", code],
            env=env,
            capture_output=True,
            text=True,
            check=True,
        )
        return json.loads(out.stdout)

    one, home = backup("backup-one")
    other, _ = backup("backup-two")
    assert one != other
    assert one.startswith(home)
