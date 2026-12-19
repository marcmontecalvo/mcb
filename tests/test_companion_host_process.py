"""Companion host process: bot profiles, the adapters it wires, main and the lobby."""

import time

import pytest

from mclab import companion_host


def test_load_bot_reads_the_profile_and_checks_the_name(tmp_path):
    folder = tmp_path / "bots" / "pal"
    folder.mkdir(parents=True)
    (folder / "bot.json").write_text('{"name": "Pal_1", "roles": {"talker": true}}')
    assert (
        companion_host.load_bot({"companion": {"bot": "pal"}}, tmp_path)["name"]
        == "Pal_1"
    )
    assert companion_host.load_bot({}, tmp_path) == {"name": "MCBot"}
    (folder / "bot.json").write_text('{"name": "no spaces"}')
    with pytest.raises(ValueError, match="3-16"):
        companion_host.load_bot({"companion": {"bot": "pal"}}, tmp_path)


def test_a_renamed_bot_is_loaded_under_its_new_name(tmp_path):
    from mclab.companion_names import BotNames

    own = tmp_path / "bots" / "mcbot3"
    own.mkdir(parents=True)
    (own / "bot.json").write_text('{"name": "Scout"}')
    names = BotNames({"default": "Bolt", "mcbot2": "Rex", "mcbot3": "Dash"})
    assert companion_host.load_bot({}, tmp_path, None, names=names)["name"] == "Bolt"
    second = companion_host.load_bot({}, tmp_path, "mcbot2", names=names)
    assert second == {"name": "Rex", "id": "mcbot2"}
    # the book wins over a profile's own name too: the operator renamed it last
    assert (
        companion_host.load_bot({}, tmp_path, "mcbot3", names=names)["name"] == "Dash"
    )
    assert (
        companion_host.load_bot({}, tmp_path, "mcbot4", names=names)["name"] == "MCBot4"
    )


def test_the_repo_default_bot_is_mcbot():
    assert companion_host.load_bot({"companion": {"bot": "default"}})["name"] == "MCBot"


def test_more_bots_are_derived_from_the_default_profile(tmp_path):
    folder = tmp_path / "bots" / "default"
    folder.mkdir(parents=True)
    (folder / "bot.json").write_text(
        '{"id": "default", "name": "MCBot", "roles": {"talker": "q"},'
        ' "talker": {"history_turns": 3}}'
    )
    second = companion_host.load_bot({}, tmp_path, "mcbot2")
    assert second["id"] == "mcbot2" and second["name"] == "MCBot2"
    assert second["roles"] == {"talker": "q"} and second["talker"]["history_turns"] == 3
    # a profile of its own wins over the derived one
    own = tmp_path / "bots" / "mcbot3"
    own.mkdir()
    (own / "bot.json").write_text('{"name": "Scout"}')
    assert companion_host.load_bot({}, tmp_path, "mcbot3") == {
        "name": "Scout",
        "id": "mcbot3",
    }
    # the first bot is the default one unless the config says otherwise
    assert companion_host.load_bot({}, tmp_path, "default")["id"] == "default"
    # the derived profile is a copy: changing it leaves the default alone
    second["talker"]["history_turns"] = 9
    assert (
        companion_host.load_bot({}, tmp_path, "mcbot4")["talker"]["history_turns"] == 3
    )


def test_a_bot_that_is_neither_a_profile_nor_derived_is_refused(tmp_path):
    with pytest.raises(ValueError, match="No bot profile bots/pal"):
        companion_host.load_bot({}, tmp_path, "pal")


def test_derived_bots_follow_the_configured_profile(tmp_path):
    folder = tmp_path / "bots" / "pal"
    folder.mkdir(parents=True)
    (folder / "bot.json").write_text('{"name": "Pal_1", "roles": {"talker": "q"}}')
    settings = {"companion": {"bot": "pal"}}
    assert companion_host.load_bot(settings, tmp_path)["name"] == "Pal_1"
    assert companion_host.load_bot(settings, tmp_path, "default")["name"] == "Pal_1"
    second = companion_host.load_bot(settings, tmp_path, "mcbot2")
    assert second["name"] == "MCBot2" and second["roles"] == {"talker": "q"}


class Adapter:
    def __init__(self, log, name):
        self.log, self.name, self.port = log, name, 8777

    def stop(self):
        self.log.append(("stop", self.name))

    shutdown = stop

    def start(self):
        self.log.append(("start", self.name))


def _fake_adapters(monkeypatch, log, *, fail=()):
    import sys
    import types as pytypes

    from mclab import paths

    def module(name, **attrs):
        value = pytypes.ModuleType(name)
        value.__dict__.update(attrs)
        monkeypatch.setitem(sys.modules, f"mclab.{name}", value)
        import mclab

        monkeypatch.setattr(mclab, name, value, raising=False)

    def serve(host, *, port, token, on_shutdown=None):
        if "api" in fail:
            raise OSError("port in use")
        log.append(("serve", port, token))
        log.append(("on_shutdown", on_shutdown))
        return Adapter(log, "api")

    def start(host, *, bot, instance, **kwargs):
        if "talker" in fail:
            raise RuntimeError("no model")
        log.append(("talker", bot["name"], instance, sorted(kwargs)))
        return Adapter(log, "talker")

    def ingress(host, talker, source, *, players, **kwargs):
        log.append(
            (
                "ingress",
                host is talker,
                source,
                players,
                kwargs.get("lobby"),
                kwargs.get("board"),
                kwargs.get("publisher"),
                kwargs.get("poll_s"),
            )
        )
        return Adapter(log, "ingress")

    module("companion_api", serve=serve)
    module("companion_talker", start=start)
    module(
        "companion_ingress",
        Ingress=ingress,
        bridge_events_source=lambda: "events-source",
        bridge_players_source=lambda: "players-source",
    )
    monkeypatch.setattr(
        paths, "INSTANCE", pytypes.SimpleNamespace(name="play"), raising=False
    )


def test_adapters_are_wired_and_the_handshake_written(tmp_path, monkeypatch):
    import json

    log = []
    _fake_adapters(monkeypatch, log)

    def hook():
        pass

    stops = companion_host._start_adapters(
        "fleet", {"companion_port": 8777}, "tok", tmp_path, on_shutdown=hook
    )
    assert log == [
        ("serve", 8777, "tok"),
        ("on_shutdown", hook),
        # one ingress for the fleet: the fleet is its host and its talker
        (
            "ingress",
            True,
            "events-source",
            "players-source",
            None,
            None,
            None,
            None,
        ),
        ("start", "ingress"),
    ]
    handshake = json.loads((tmp_path / "companion-host.json").read_text())
    assert handshake["port"] == 8777 and handshake["token"] == "tok"
    assert handshake["pid"] > 0
    assert len(stops) == 2


def test_a_failing_adapter_does_not_stop_the_others(tmp_path, monkeypatch):
    log = []
    _fake_adapters(monkeypatch, log, fail=("api",))
    stops = companion_host._start_adapters(
        "fleet", {"companion_port": 8777}, "tok", tmp_path
    )
    assert log == [
        (
            "ingress",
            True,
            "events-source",
            "players-source",
            None,
            None,
            None,
            None,
        ),
        ("start", "ingress"),
    ]
    assert not (tmp_path / "companion-host.json").exists()
    assert len(stops) == 1


def test_arena_instance_wires_lobby_and_board_into_ingress(tmp_path, monkeypatch):
    import types as pytypes

    from mclab import paths

    log = []
    _fake_adapters(monkeypatch, log)
    monkeypatch.setattr(
        paths, "INSTANCE", pytypes.SimpleNamespace(name="arena"), raising=False
    )
    refreshed = []
    monkeypatch.setattr(companion_host, "_refresh_lobby", refreshed.append)
    stops = companion_host._start_adapters(
        "fleet", {"companion_port": 8777}, "tok", tmp_path
    )
    ingress_call = next(e for e in log if e[0] == "ingress")
    lobby_obj, board_cb = ingress_call[4], ingress_call[5]
    publisher, poll_s = ingress_call[6], ingress_call[7]
    for _ in range(100):  # the refresh runs on its own thread
        if refreshed:
            break
        time.sleep(0.01)
    assert refreshed == [publisher]
    assert lobby_obj is not None
    assert callable(lobby_obj._on_launch)
    assert board_cb is None  # the publisher owns the floating board
    assert publisher.lobby is lobby_obj
    assert poll_s == 0.25
    assert len(stops) == 2


def test_the_arena_host_brings_the_lobby_up_to_date_at_start_and_republishes():
    # A resumed bot spawns at its saved position, so nothing else rebuilds a lobby
    # left from an older design before players arrive.
    calls, sleeps = [], []

    def ensure():
        calls.append("ensure")
        if len(calls) < 3:
            raise OSError("server still starting")

    class Publisher:
        def publish(self):
            calls.append("publish")

    assert companion_host._refresh_lobby(
        Publisher(), ensure=ensure, attempts=5, delay_s=2.0, sleep=sleeps.append
    )
    assert calls == ["ensure", "ensure", "ensure", "publish"]
    assert sleeps == [2.0, 2.0]


def test_the_lobby_refresh_gives_up_after_its_attempts():
    sleeps = []

    def ensure():
        raise OSError("down")

    class Publisher:
        def publish(self):
            raise AssertionError("never published")

    assert not companion_host._refresh_lobby(
        Publisher(), ensure=ensure, attempts=3, delay_s=1.0, sleep=sleeps.append
    )
    assert sleeps == [1.0, 1.0]


def test_the_lobby_publisher_sends_through_the_arena_client_and_skips_bots():
    sent, skipped = [], []

    class Client:
        def lobby_view(self, **fields):
            sent.append(fields)
            return {"ok": True}

    class Fleet:
        def bots(self):
            return [{"name": "MCBot"}, {"id": "x"}]

    class Lobby:
        def snapshot(self):
            raise RuntimeError("not needed here")

    publisher = companion_host._lobby_publisher(
        Lobby(),
        Fleet(),
        None,
        client_factory=Client,
        players=lambda: ["Ann", "MCBot"],
    )
    publisher._send(signs={})
    assert sent == [{"signs": {}}]
    assert list(publisher._skip()) == ["MCBot"]

    class Broken:
        def bots(self):
            raise OSError("fleet down")

    broken = companion_host._lobby_publisher(
        Lobby(), Broken(), None, client_factory=Client, players=lambda: []
    )
    assert list(broken._skip()) == skipped


def test_a_member_is_a_host_and_a_talker_under_the_bots_own_name(tmp_path, monkeypatch):
    log = []
    _fake_adapters(monkeypatch, log)
    started = []

    class FakeHost:
        def __init__(self, factory, *, bot):
            self.bot = bot
            started.append(("host", bot["id"], bot["name"]))

        def start(self):
            started.append(("start",))

    monkeypatch.setattr(companion_host, "Host", FakeHost)
    monkeypatch.setattr(
        companion_host,
        "load_bot",
        lambda settings, root, fleet_id, names: {
            "name": names.renamed.get(fleet_id) or f"Bot_{fleet_id}"
        },
    )
    # The name book beside the instance's files is read for every bot built.
    from mclab.companion_names import BotNames

    BotNames({"mcbot2": "Rex"}).save(tmp_path)
    monkeypatch.setattr(
        companion_host,
        "session_factory",
        lambda bot, **kwargs: started.append(("session", kwargs["slot"])),
    )
    make = companion_host.member_factory({}, tmp_path, None)
    first, second = make("default"), make("mcbot2")
    assert (first.id, first.bot["id"], second.bot["id"]) == (
        "default",
        "default",
        "mcbot2",
    )
    assert [e for e in started if e[0] == "session"] == [
        ("session", "default"),
        ("session", "mcbot2"),
    ]
    # the first bot logs where it always did; the others under their own folder
    talkers = [e for e in log if e[0] == "talker"]
    assert talkers == [
        ("talker", "Bot_default", "play", []),
        ("talker", "Rex", "play", ["results_dir"]),
    ]
    assert len(first.stop) == 1 and first.talker is not None


def test_a_talker_that_will_not_start_leaves_the_bot_playing(tmp_path, monkeypatch):
    log = []
    _fake_adapters(monkeypatch, log, fail=("talker",))

    class FakeHost:
        def __init__(self, factory, *, bot):
            pass

        def start(self):
            log.append("host start")

    monkeypatch.setattr(companion_host, "Host", FakeHost)
    monkeypatch.setattr(
        companion_host,
        "load_bot",
        lambda settings, root, fleet_id, names: {"name": "MCBot"},
    )
    monkeypatch.setattr(companion_host, "session_factory", lambda bot, **kw: None)
    member = companion_host.member_factory({}, tmp_path, None)("default")
    assert log == ["host start"]
    assert member.talker is None and member.stop == []


def test_main_runs_until_a_signal_then_cleans_up(tmp_path, monkeypatch):
    from mclab import companion_fleet, companion_session, paths

    log, handlers = [], {}
    made = []

    class FakeFleet:
        def __init__(self, factory):
            made.append((self, factory))

        def add(self):
            log.append("fleet add")

        def shutdown(self):
            log.append("fleet shutdown")

    def fake_adapters(fleet, settings, token, runtime, *, on_shutdown):
        (runtime / "companion-host.json").write_text("{}")
        assert "SIGTERM" in handlers and fleet is made[0][0]
        on_shutdown()  # the supervisor asks over the control API
        return [lambda: log.append("adapter stop"), lambda: 1 / 0]

    monkeypatch.setattr(companion_fleet, "Fleet", FakeFleet)
    monkeypatch.setattr(companion_host, "_start_adapters", fake_adapters)
    monkeypatch.setattr(companion_host, "member_factory", lambda *args: "factory")
    monkeypatch.setattr(paths, "config", lambda: {"companion_port": 8777})
    monkeypatch.setattr(companion_session, "instance_runtime", lambda: tmp_path)
    monkeypatch.setattr(
        companion_host.signal,
        "signal",
        lambda number, handler: handlers.setdefault(
            {getattr(companion_host.signal, "SIGTERM", None): "SIGTERM"}.get(
                number, number
            ),
            handler,
        ),
    )
    assert companion_host.main([]) == 0
    assert log == ["fleet add", "adapter stop", "fleet shutdown"]
    assert not (tmp_path / "companion-host.json").exists()
    assert made[0][1] == "factory"


def test_server_launch_id_reads_the_supervisor_record(tmp_path):
    state = tmp_path / "supervisor.json"
    assert companion_host._server_launch_id(state) is None  # no record yet
    state.write_text("not json", encoding="utf-8")
    assert companion_host._server_launch_id(state) is None
    state.write_text('{"launch_id": "abc123", "pid": 1}', encoding="utf-8")
    assert companion_host._server_launch_id(state) == "abc123"
    state.write_text('{"pid": 1}', encoding="utf-8")
    assert companion_host._server_launch_id(state) is None
