"""Tests for companion_coordinator: per-team LLM brain, isolation, triggers, chat."""

import json
import threading

import fake_teams
import pytest
from fake_mod_session import FakeSession

from mclab import companion_intents
from mclab.companion_coordinator import TeamCoordinator, extract_json_object
from mclab.companion_fleet import Fleet, Member
from mclab.companion_host import Host
from mclab.companion_intents import Actor
from mclab.companion_names import bot_name_for
from mclab.llm_chat import ChatError, Reply


class FakeBackend:
    def __init__(self, responses):
        self.responses = list(responses)
        self.calls = []
        self._lock = threading.Lock()

    def complete(self, messages, tools=None):
        with self._lock:
            self.calls.append(messages)
            if not self.responses:
                return Reply(
                    text='{"strategy":"hold","orders":{},"chat":[]}', model="fake"
                )
            nxt = self.responses.pop(0)
        if isinstance(nxt, Exception):
            raise nxt
        if callable(nxt):
            nxt = nxt(messages)
        if isinstance(nxt, dict):
            nxt = json.dumps(nxt)
        return Reply(text=str(nxt), latency_ms=12, model="fake-qwen")


@pytest.fixture
def hub(monkeypatch):
    """The body's team book, faked (the Java TeamBook has its own tests)."""
    return fake_teams.install(monkeypatch)


@pytest.fixture
def env(monkeypatch, tmp_path, hub):
    monkeypatch.setattr(companion_intents, "_allowlisted", lambda uuid, name="": True)
    sessions = {}

    def factory(bot_id):
        bot = {"id": bot_id, "name": bot_name_for(bot_id)}

        def make_session():
            s = FakeSession()
            s.auto_end = True
            sessions.setdefault(bot_id, []).append(s)
            return s

        host = Host(make_session, bot=bot, idle_s=0.01)
        host.start()
        assert host.wait_ready(5)
        return Member(bot_id, bot, host, stop=[])

    fleet = Fleet(factory, limit=6)
    yield fleet, sessions, tmp_path
    fleet.shutdown()


def test_extract_json_object_handles_plain_fenced_and_prose_wrapped_json():
    assert extract_json_object('{"strategy": "push"}') == {"strategy": "push"}
    assert extract_json_object('```json\n{"strategy": "flank"}\n```') == {
        "strategy": "flank"
    }
    assert extract_json_object(
        'Plan:\n{"orders": {"MCBot": {"mode": "split"}}}\nDone.'
    ) == {"orders": {"MCBot": {"mode": "split"}}}
    assert extract_json_object("not json at all") is None


def test_coordinator_applies_orders_and_team_chat_independently_per_team(env):
    fleet, sessions, tmp_path = env
    fleet.add()  # MCBot (red)
    fleet.add()  # MCBot2 (red)
    fleet.add()  # MCBot3 (blue)

    def decide(messages):
        brief = json.loads(messages[-1]["content"])
        if brief["team"] == "red":
            # Red must NOT see Blue's private messages or directives
            assert all(m["name"] != "MCBot3" for m in brief["teammates"])
            return {
                "strategy": "Focus MCBot3 together",
                "orders": {
                    "MCBot": {
                        "mode": "focus",
                        "target": "MCBot3",
                        "reason": "main target",
                    },
                    "MCBot2": {"mode": "flank", "target": "MCBot3", "reason": "pinch"},
                    "MCBot3": {"mode": "kite"},  # enemy bot: MUST be ignored!
                },
                "chat": [
                    {
                        "bot": "MCBot",
                        "text": "Focusing MCBot3, flank right!",
                        "scope": "team",
                    },
                    {"bot": "MCBot2", "text": "Flanking right now!", "scope": "team"},
                ],
            }
        return {
            "strategy": "Kite Red",
            "orders": {
                "MCBot3": {"mode": "kite", "reason": "outnumbered"},
            },
            "chat": [
                {"bot": "MCBot3", "text": "Kiting Red!", "scope": "team"},
            ],
        }

    backend = FakeBackend([decide, decide])
    coord = TeamCoordinator(
        fleet,
        backend=backend,
        results_dir=tmp_path,
        interval_s=60.0,
        min_turn_gap_s=0.0,
        min_chat_gap_s=0.0,
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams(
            {"red": ["MCBot", "MCBot2", "Ann"], "blue": ["MCBot3", "Bob"]},
            arena="crossroads",
            mode="teams",
            match_id="m-1",
        )
        fleet.push_match_snapshot(
            "crossroads",
            {
                "mode": "teams",
                "state": "running",
                "participants": [
                    {
                        "name": "MCBot",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [988, 102, 4],
                    },
                    {
                        "name": "MCBot2",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [991, 102, 4],
                    },
                    {
                        "name": "Ann",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [994, 102, 4],
                    },
                    {
                        "name": "MCBot3",
                        "team": "blue",
                        "alive": True,
                        "health": 20.0,
                        "position": [1018, 102, 25],
                    },
                    {
                        "name": "Bob",
                        "team": "blue",
                        "alive": True,
                        "health": 20.0,
                        "position": [1018, 102, 28],
                    },
                ],
                "wave_mobs": [],
            },
        )
        assert coord.wait_idle(5.0)
        assert len(backend.calls) == 2

        assert fleet.status("default")["tactic"]["mode"] == "focus"
        assert fleet.status("default")["tactic"]["target"] == "MCBot3"
        assert fleet.status("mcbot2")["tactic"]["mode"] == "flank"
        assert (
            fleet.status("mcbot3")["tactic"]["mode"] == "kite"
        )  # NOT overwritten by Red!

        # Red bots whispered Ann privately; Blue bot whispered Bob privately
        assert sessions["default"][0].said == [
            ("[red] Focusing MCBot3, flank right!", "Ann")
        ]
        assert sessions["mcbot2"][0].said == [("[red] Flanking right now!", "Ann")]
        assert sessions["mcbot3"][0].said == [("[blue] Kiting Red!", "Bob")]

        # Team plans recorded separately per team
        assert fleet.team_status("default")["plan"] == "Focus MCBot3 together"
        assert fleet.team_status("mcbot3")["plan"] == "Kite Red"
    finally:
        coord.stop()


def test_coordinator_respects_external_chat_mode_and_never_overrides_external_bot(env):
    fleet, sessions, tmp_path = env
    fleet.add()  # MCBot (talker)
    fleet.add()  # MCBot2 (external MCP agent!)
    fleet.set_chat_mode("mcbot2", "external")

    seen_briefs = []

    def decide(messages):
        brief = json.loads(messages[-1]["content"])
        seen_briefs.append(brief)
        return {
            "strategy": "Support MCBot2",
            "orders": {
                "MCBot": {"mode": "split"},
                "MCBot2": {
                    "mode": "kite"
                },  # MUST be ignored because mcbot2 is external!
            },
            "chat": [
                {"bot": "MCBot2", "text": "I should not speak!", "scope": "team"},
                {
                    "bot": "MCBot",
                    "text": "Splitting around you MCBot2!",
                    "scope": "team",
                },
            ],
        }

    coord = TeamCoordinator(
        fleet,
        backend=FakeBackend([decide]),
        results_dir=tmp_path,
        interval_s=60.0,
        min_turn_gap_s=0.0,
        min_chat_gap_s=0.0,
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams(
            {"red": ["MCBot", "MCBot2"]}, arena="vault", mode="waves", match_id="m-2"
        )
        fleet.push_match_snapshot(
            "vault",
            {
                "mode": "waves",
                "state": "running",
                "wave_index": 0,
                "waves": 2,
                "participants": [
                    {
                        "name": "MCBot",
                        "alive": True,
                        "health": 20.0,
                        "position": [310, 102, 0],
                    },
                    {
                        "name": "MCBot2",
                        "alive": True,
                        "health": 20.0,
                        "position": [312, 102, 0],
                    },
                ],
                "wave_mobs": [
                    {
                        "uuid": "z1",
                        "type": "minecraft:zombie",
                        "health": 20.0,
                        "position": [320, 102, 0],
                    }
                ],
            },
        )
        assert coord.wait_idle(5.0)

        mates = {m["name"]: m for m in seen_briefs[0]["teammates"]}
        assert mates["MCBot"]["controlled"] is True
        assert mates["MCBot2"]["controlled"] is False

        assert fleet.status("default")["tactic"]["mode"] == "split"
        assert fleet.status("mcbot2")["tactic"]["mode"] == "auto"  # untouched!
        assert sessions["mcbot2"][0].said == []  # external bot not spoken for!
        assert sessions["default"][0].said == [("Splitting around you MCBot2!", None)]
    finally:
        coord.stop()


def test_human_teammate_chat_immediately_wakes_coordinator_and_updates_tactics(env):
    fleet, sessions, tmp_path = env
    fleet.add()  # MCBot
    fleet.add()  # MCBot2

    opening = {
        "strategy": "Split pressure",
        "orders": {"MCBot": {"mode": "split"}, "MCBot2": {"mode": "split"}},
        "chat": [],
    }
    reaction = {
        "strategy": "Protect Ann and focus Bob",
        "orders": {
            "MCBot": {"mode": "focus", "target": "Bob"},
            "MCBot2": {"mode": "protect", "ally": "Ann"},
        },
        "chat": [
            {"bot": "MCBot", "text": "Copy Ann, focusing Bob!", "scope": "team"},
            {"bot": "MCBot2", "text": "On my way to cover you Ann!", "scope": "team"},
        ],
    }
    backend = FakeBackend([opening, reaction])
    coord = TeamCoordinator(
        fleet,
        backend=backend,
        results_dir=tmp_path,
        interval_s=60.0,
        min_turn_gap_s=10.0,  # human chat MUST bypass normal gap!
        min_chat_gap_s=10.0,
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams(
            {"red": ["MCBot", "MCBot2", "Ann"], "blue": ["Bob"]},
            arena="crossroads",
            mode="teams",
            match_id="m-3",
        )
        fleet.push_match_snapshot(
            "crossroads",
            {
                "mode": "teams",
                "state": "running",
                "participants": [
                    {
                        "name": "MCBot",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [988, 102, 4],
                    },
                    {
                        "name": "MCBot2",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [991, 102, 4],
                    },
                    {
                        "name": "Ann",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [994, 102, 4],
                    },
                    {
                        "name": "Bob",
                        "team": "blue",
                        "alive": True,
                        "health": 20.0,
                        "position": [1018, 102, 25],
                    },
                ],
                "wave_mobs": [],
            },
        )
        assert coord.wait_idle(5.0)
        assert fleet.status("default")["tactic"]["mode"] == "split"

        # Ann calls out in chat without even typing a bot's name!
        # The mod notes the line on her team's board and says it is for the captain.
        assert coord.captains() == ["blue", "red"]
        fleet.team_record("red", "Ann", "help me, focus Bob!", channel="public")
        fleet.hear(
            Actor("chat", name="Ann", uuid="u-ann"),
            "help me, focus Bob!",
            {"team": "red", "captain": True},
        )
        assert coord.wait_idle(5.0)

        assert len(backend.calls) == 2
        brief = json.loads(backend.calls[1][-1]["content"])
        assert brief["trigger"] == "team_chat"
        assert any(
            "help me, focus Bob!" in m["text"] for m in brief["recent_team_chat"]
        )
        assert fleet.status("default")["tactic"]["mode"] == "focus"
        assert fleet.status("default")["tactic"]["target"] == "Bob"
        assert fleet.status("mcbot2")["tactic"]["mode"] == "protect"
        assert fleet.status("mcbot2")["tactic"]["ally"] == "Ann"
        assert sessions["default"][0].said == [("[red] Copy Ann, focusing Bob!", "Ann")]
        assert sessions["mcbot2"][0].said == [
            ("[red] On my way to cover you Ann!", "Ann")
        ]
    finally:
        coord.stop()


def test_match_snapshot_triggers_on_a_wave_and_never_on_low_health(env):
    fleet, sessions, tmp_path = env
    fleet.add()  # MCBot
    fleet.add()  # MCBot2

    triggers = []

    def record(messages):
        brief = json.loads(messages[-1]["content"])
        triggers.append(brief["trigger"])
        return {"strategy": "adapt", "orders": {}, "chat": []}

    backend = FakeBackend([record, record, record, record])
    coord = TeamCoordinator(
        fleet,
        backend=backend,
        results_dir=tmp_path,
        interval_s=60.0,
        min_turn_gap_s=0.0,
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams(
            {"coop": ["MCBot", "MCBot2", "Ann"]},
            arena="vault",
            mode="waves",
            match_id="m-4",
        )
        # Healthy wave 0 snapshot -> fires match_start once arena coords & mobs exist
        fleet.push_match_snapshot(
            "vault",
            {
                "mode": "waves",
                "state": "running",
                "wave_index": 0,
                "waves": 3,
                "participants": [
                    {
                        "name": "MCBot",
                        "alive": True,
                        "health": 20.0,
                        "position": [0, 64, 0],
                    },
                    {
                        "name": "MCBot2",
                        "alive": True,
                        "health": 20.0,
                        "position": [2, 64, 0],
                    },
                    {
                        "name": "Ann",
                        "alive": True,
                        "health": 20.0,
                        "position": [4, 64, 0],
                    },
                ],
                "wave_mobs": [
                    {
                        "uuid": "z1",
                        "type": "minecraft:zombie",
                        "health": 20.0,
                        "position": [10, 64, 0],
                    }
                ],
            },
        )
        assert coord.wait_idle(5.0)
        assert triggers == ["match_start"]

        # Ann drops below 10 HP: the squad's peel answers that on the bots' next
        # look (the Java squad), so it costs no coordinator turn
        fleet.push_match_snapshot(
            "vault",
            {
                "mode": "waves",
                "state": "running",
                "wave_index": 0,
                "waves": 3,
                "participants": [
                    {
                        "name": "MCBot",
                        "alive": True,
                        "health": 20.0,
                        "position": [0, 64, 0],
                    },
                    {
                        "name": "MCBot2",
                        "alive": True,
                        "health": 20.0,
                        "position": [2, 64, 0],
                    },
                    {
                        "name": "Ann",
                        "alive": True,
                        "health": 6.0,
                        "position": [4, 64, 0],
                    },
                ],
                "wave_mobs": [
                    {
                        "uuid": "z1",
                        "type": "minecraft:zombie",
                        "health": 20.0,
                        "position": [10, 64, 0],
                    }
                ],
            },
        )
        assert coord.wait_idle(5.0)
        assert triggers == ["match_start"]

        # New wave 1 -> triggers wave_started!
        fleet.push_match_snapshot(
            "vault",
            {
                "mode": "waves",
                "state": "running",
                "wave_index": 1,
                "waves": 3,
                "participants": [
                    {
                        "name": "MCBot",
                        "alive": True,
                        "health": 20.0,
                        "position": [0, 64, 0],
                    },
                    {
                        "name": "MCBot2",
                        "alive": True,
                        "health": 20.0,
                        "position": [2, 64, 0],
                    },
                    {
                        "name": "Ann",
                        "alive": True,
                        "health": 8.0,
                        "position": [4, 64, 0],
                    },
                ],
                "wave_mobs": [
                    {
                        "uuid": "w1",
                        "type": "minecraft:witch",
                        "health": 26.0,
                        "position": [15, 64, 0],
                    }
                ],
            },
        )
        assert coord.wait_idle(5.0)
        assert triggers[-1] == "wave_started"
    finally:
        coord.stop()


def test_coordinator_degrades_gracefully_on_backend_error_and_logs(env):
    fleet, _, tmp_path = env
    fleet.add()
    coord = TeamCoordinator(
        fleet,
        backend=FakeBackend([ChatError("atom unreachable")]),
        results_dir=tmp_path,
        interval_s=60.0,
        min_turn_gap_s=0.0,
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams(
            {"red": ["MCBot", "Ann"]}, arena=None, mode=None, match_id="m-5"
        )
        assert coord.wait_idle(5.0)
        # Bot stays safe on auto directive; error logged cleanly
        assert fleet.status("default")["tactic"]["mode"] == "auto"
        logs = list((tmp_path / "companion-coordinator").glob("*.jsonl"))
        assert len(logs) == 1
        entry = json.loads(logs[0].read_text(encoding="utf-8").splitlines()[0])
        assert "atom unreachable" in entry["error"]
    finally:
        coord.stop()


def test_coordinator_handles_teams_enemies_public_chat_invalid_orders_and_casualty(env):
    from mclab.companion_coordinator import start_for_fleet

    fleet, sessions, tmp_path = env
    fleet.add()  # MCBot (red)
    fleet.add()  # MCBot2 (blue)

    # start_for_fleet returns None when no backend configured or unknown backend
    assert start_for_fleet(fleet, bot={"id": "default", "name": "MCBot"}) is None
    assert (
        start_for_fleet(
            fleet, bot={"id": "default", "roles": {"coordinator": "does-not-exist"}}
        )
        is None
    )

    seen_briefs = []

    def respond(messages):
        brief = json.loads(messages[-1]["content"])
        seen_briefs.append(brief)
        if len(seen_briefs) == 1:
            return {
                "strategy": "Push Blue",
                "orders": {
                    "MCBot": {"mode": "focus"},  # invalid (missing target) -> skipped!
                    "MCBot2": {"mode": "kite"},
                },
                "chat": [
                    {"bot": "MCBot", "text": "Good luck Blue!", "scope": "public"},
                ],
            }
        return "not-json-at-all"

    coord = TeamCoordinator(
        fleet,
        backend=FakeBackend([respond, respond, respond]),
        results_dir=tmp_path,
        interval_s=60.0,
        min_turn_gap_s=0.0,
        min_chat_gap_s=0.0,
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams(
            {"red": ["MCBot"], "blue": ["MCBot2"]},
            arena="crossroads",
            mode="teams",
            match_id="m-6",
        )
        # Baseline teams snapshot with enemy player + team_mob unlocks match_start
        base_match = {
            "mode": "teams",
            "state": "running",
            "participants": [
                {
                    "name": "MCBot",
                    "team": "red",
                    "alive": True,
                    "health": 20.0,
                    "position": [0, 64, 0],
                },
                {
                    "name": "MCBot2",
                    "team": "blue",
                    "alive": True,
                    "health": 18.0,
                    "position": [12, 64, 0],
                },
            ],
            "team_mobs": [
                {
                    "uuid": "tm1",
                    "team": "blue",
                    "type": "minecraft:skeleton",
                    "alive": True,
                    "health": 20.0,
                    "position": [10, 64, 0],
                },
                {
                    "uuid": "tm2",
                    "team": "red",
                    "type": "minecraft:wolf",
                    "alive": True,
                    "health": 20.0,
                    "position": [1, 64, 0],
                },
            ],
            "wave_mobs": [],
        }
        fleet.push_match_snapshot("crossroads", base_match)
        assert coord.wait_idle(5.0)
        assert ("Good luck Blue!", None) in sessions["default"][0].said

        # MCBot2 goes down -> casualty trigger!
        down_match = json.loads(json.dumps(base_match))
        down_match["participants"][1]["alive"] = False
        fleet.push_match_snapshot("crossroads", down_match)
        assert coord.wait_idle(5.0)

        red_briefs = [b for b in seen_briefs if b["team"] == "red" and b["enemies"]]
        assert red_briefs
        assert any(e.get("type") == "skeleton" for e in red_briefs[-1]["enemies"])
        assert all(e.get("type") != "wolf" for e in red_briefs[-1]["enemies"])

        fleet.clear_teams(match_id="m-6")
        assert coord.wait_idle(5.0)
    finally:
        coord.stop()


def test_coordinator_waits_for_arena_snapshot_coerces_floats_and_rejects_lobby_coords(
    env,
):
    fleet, _, tmp_path = env
    fleet.add()  # MCBot
    fleet.add()  # MCBot2

    backend = FakeBackend(
        [
            {
                "strategy": "Hold arena edge and flank",
                "orders": {
                    # Float coords in arena -> coerced cleanly to ints!
                    "MCBot": {
                        "mode": "hold",
                        "x": 992.4,
                        "y": 102.0,
                        "z": 10.6,
                    },
                    # Hallucinated lobby coords (0, 102, 0) 990 blocks away -> dropped!
                    # Non-weapon item (golden_apple) -> stripped!
                    "MCBot2": {
                        "mode": "flank",
                        "target": "Bob",
                        "weapon": "golden_apple",
                        "x": 0.0,
                        "y": 102.0,
                        "z": 0.0,
                    },
                },
                "chat": [],
            }
        ]
    )
    coord = TeamCoordinator(
        fleet,
        backend=backend,
        results_dir=tmp_path,
        interval_s=60.0,
        min_turn_gap_s=0.0,
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams(
            {"red": ["MCBot", "MCBot2"], "blue": ["Bob"]},
            arena="crossroads",
            mode="teams",
            match_id="m-7",
        )
        # Must NOT fire prematurely before live arena snapshot arrives
        assert coord.wait_idle(2.0)
        assert len(backend.calls) == 0

        fleet.push_match_snapshot(
            "crossroads",
            {
                "mode": "teams",
                "state": "running",
                "participants": [
                    {
                        "name": "MCBot",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [988, 102, 4],
                    },
                    {
                        "name": "MCBot2",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [991, 102, 4],
                    },
                    {
                        "name": "Bob",
                        "team": "blue",
                        "alive": True,
                        "health": 20.0,
                        "position": [1018, 102, 25],
                    },
                ],
                "wave_mobs": [],
            },
        )
        assert coord.wait_idle(5.0)
        assert len(backend.calls) == 1
        assert fleet.status("default")["tactic"]["position"] == [992, 102, 11]
        assert fleet.status("mcbot2")["tactic"]["mode"] == "flank"
        assert "position" not in fleet.status("mcbot2")["tactic"]
        assert "weapon" not in fleet.status("mcbot2")["tactic"]
        logs = list((tmp_path / "companion-coordinator").glob("*.jsonl"))
        assert len(logs) == 1
        entry = json.loads(logs[0].read_text(encoding="utf-8").splitlines()[0])
        assert "weapon" not in entry["orders"]["MCBot2"]
    finally:
        coord.stop()


def test_a_solo_team_gets_no_turn_and_the_other_team_still_does(env):
    fleet, _, tmp_path = env
    fleet.add()  # MCBot (red, solo)
    fleet.add()  # MCBot2 (blue)
    backend = FakeBackend([])
    coord = TeamCoordinator(
        fleet, backend=backend, results_dir=tmp_path, min_turn_gap_s=0.0
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams({"red": ["MCBot"], "blue": ["MCBot2"]}, solo=["red"])
        assert coord.wait_idle(5.0)
        briefs = [json.loads(call[-1]["content"]) for call in backend.calls]
        assert [b["team"] for b in briefs] == ["blue"]
        # a teammate's word wakes no coordinator for the solo team either
        assert coord.on_team_chat("red", Actor("chat", name="Ann"), "go") is False
    finally:
        coord.stop()


def _pvp_snapshot():
    def row(name, team, health, x):
        return {
            "name": name,
            "uuid": "u-" + name.lower(),
            "team": team,
            "alive": True,
            "health": health,
            "position": [x, 4, 0],
        }

    return {
        "mode": "teams",
        "state": "running",
        "participants": [
            row("MCBot", "red", 20.0, 0),
            row("MCBot2", "red", 20.0, 2),
            row("Bob", "green", 20.0, 9),
            row("Cal", "green", 7.0, 12),
        ],
    }


def test_a_plan_reply_sets_the_teams_plan_on_the_book(env):
    fleet, _, tmp_path = env
    fleet.add()  # MCBot
    fleet.add()  # MCBot2
    briefs = []

    def decide(messages):
        briefs.append(json.loads(messages[-1]["content"]))
        return {"plan": "Pick off Cal", "orders": {}, "chat": []}

    coord = TeamCoordinator(
        fleet, backend=FakeBackend([decide]), results_dir=tmp_path, min_turn_gap_s=0.0
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams(
            {"red": ["MCBot", "MCBot2"], "green": ["Bob", "Cal"]},
            arena="crossroads",
            mode="teams",
            match_id="m-9",
        )
        fleet.push_match_snapshot("crossroads", _pvp_snapshot())
        assert coord.wait_idle(5.0)
        assert fleet.team_snapshot("red")["plan"] == "Pick off Cal"
    finally:
        coord.stop()


def test_a_quiet_reply_leaves_the_plan_and_the_orders_as_they_were(env):
    fleet, _, tmp_path = env
    fleet.add()
    fleet.add()
    backend = FakeBackend(['{"orders":{},"chat":[]}'])
    coord = TeamCoordinator(
        fleet, backend=backend, results_dir=tmp_path, min_turn_gap_s=0.0
    )
    fleet.attach_coordinator(coord)
    coord.start()
    try:
        fleet.set_teams({"red": ["MCBot", "MCBot2"]})
        fleet.team_plan("red", "Hold the bridge", by="Ann")
        assert coord.wait_idle(5.0)
        assert len(backend.calls) == 1
        assert fleet.team_snapshot("red")["plan"] == "Hold the bridge"
        assert fleet.status("default")["tactic"]["mode"] == "auto"
    finally:
        coord.stop()


def test_the_captain_is_slower_than_a_fight_and_its_prompt_says_so():
    from mclab import companion_coordinator as cc

    assert cc.PROMPT_PATH.name == "team-coordinator-v3.md"
    prompt = cc._load_prompt()
    assert '{"orders":{},"chat":[]}' in prompt  # the quiet turn, nine tokens
    assert "reason" not in prompt.split("Orders")[0]  # no per-order prose to write
    assert cc.DEFAULT_INTERVAL_S >= 15.0  # the squad rules cover the seconds between


# --- captain v3: a raid squad's strategy --------------------------


def _raid_snapshot(*mobs, wave=2):
    return {
        "mode": "waves",
        "state": "running",
        "wave_index": wave,
        "waves": 6,
        "participants": [
            {"name": "MCBot", "alive": True, "position": [20.5, 2, 30.5]},
            {"name": "MCBot2", "alive": True, "position": [22.5, 2, 30.5]},
            {"name": "MCBot3", "alive": True, "position": [18.5, 2, 31.5]},
        ],
        "wave_mobs": [
            {
                "uuid": f"m{i}",
                "type": f"minecraft:{kind}",
                "health": 24.0,
                "position": [20.5 + i, 2, 12.5],
            }
            for i, kind in enumerate(mobs)
        ],  # fmt: skip
    }


def _raid_captain(env, *responses):
    fleet, _, tmp_path = env
    for _ in range(3):
        fleet.add()
    backend = FakeBackend(list(responses))
    coord = TeamCoordinator(
        fleet,
        backend=backend,
        results_dir=tmp_path,
        interval_s=60.0,
        min_turn_gap_s=0.0,
        min_chat_gap_s=0.0,
    )
    fleet.attach_coordinator(coord)
    coord.start()
    fleet.set_teams(
        {"red": ["MCBot", "MCBot2", "MCBot3"]},
        arena="vault",
        mode="waves",
        roles={"MCBot": "vanguard", "MCBot2": "striker", "MCBot3": "medic"},
    )
    return fleet, backend, coord


def _turns(tmp_path) -> list[dict]:
    rows = []
    for path in (tmp_path / "companion-coordinator").glob("*.jsonl"):
        rows += [json.loads(line) for line in path.read_text().splitlines()]
    return rows


def test_the_captain_sees_the_squads_roles_and_sets_its_strategy(env):
    seen = {}

    def decide(messages):
        seen["brief"] = json.loads(messages[-1]["content"])
        strategy = {"mode": "kite", "focus": "evoker", "leader": "mcbot"}
        return {"plan": "kite", "orders": {}, "chat": [], "strategy": strategy}

    fleet, backend, coord = _raid_captain(env, decide)
    try:
        raid = _raid_snapshot("ravager", "evoker", "pillager")
        fleet.push_match_snapshot("vault", raid)
        assert coord.wait_idle(5.0)
        brief = seen["brief"]
        roles = {m["name"]: m.get("role") for m in brief["teammates"]}
        assert roles == {"MCBot": "vanguard", "MCBot2": "striker", "MCBot3": "medic"}
        assert brief["strategy"] == {"mode": "spread", "focus": None, "leader": None}
        assert brief["mobs"] == {"ravager": 1, "evoker": 1, "pillager": 1}
        got = fleet.team_snapshot("red")["strategy"]
        assert (got["mode"], got["focus"], got["leader"]) == (
            "kite", "minecraft:evoker", "MCBot",
        )  # fmt: skip
        (turn,) = _turns(env[2])
        assert turn["team_strategy"] == {"mode": "kite", "focus": "minecraft:evoker",
                                         "leader": "MCBot"}  # fmt: skip
    finally:
        coord.stop()


def test_a_strategy_the_board_refuses_is_logged_and_changes_nothing(env):
    bad = {"orders": {}, "chat": [], "strategy": {"mode": "charge"}}
    stranger = {"orders": {}, "chat": [], "strategy": {"mode": "stack", "leader": "A"}}
    fleet, backend, coord = _raid_captain(env, bad, stranger)
    try:
        fleet.push_match_snapshot("vault", _raid_snapshot("vindicator"))
        assert coord.wait_idle(5.0)
        fleet.push_match_snapshot("vault", _raid_snapshot("vindicator", wave=3))
        assert coord.wait_idle(5.0)
        assert fleet.team_snapshot("red")["strategy"]["mode"] == "spread"
        errors = [t.get("skipped_strategy") for t in _turns(env[2])]
        assert len(errors) == 2 and all(errors)
    finally:
        coord.stop()


def test_the_same_strategy_again_is_no_change(env, hub):
    kite = {"orders": {}, "chat": [], "strategy": {"mode": "kite"}}
    fleet, backend, coord = _raid_captain(env, kite, kite)
    try:
        fleet.push_match_snapshot("vault", _raid_snapshot("ravager"))
        assert coord.wait_idle(5.0)
        assert hub.strategy_writes == 1
        fleet.push_match_snapshot("vault", _raid_snapshot("ravager", wave=3))
        assert coord.wait_idle(5.0)
        assert len(backend.calls) == 2
        assert hub.strategy_writes == 1
        assert [t.get("team_strategy") for t in _turns(env[2])][1] is None
    finally:
        coord.stop()


def test_a_v1_strategy_string_is_still_the_teams_plan(env):
    fleet, backend, coord = _raid_captain(
        env, {"strategy": "hold the gate", "orders": {}, "chat": []}
    )
    try:
        fleet.push_match_snapshot("vault", _raid_snapshot("pillager"))
        assert coord.wait_idle(5.0)
        assert fleet.team_status("default")["plan"] == "hold the gate"
        assert fleet.team_snapshot("red")["strategy"]["mode"] == "spread"
    finally:
        coord.stop()


def test_the_captain_prompt_is_v3_and_teaches_the_strategy():
    from mclab import companion_coordinator as cc

    assert cc.PROMPT_PATH.name == "team-coordinator-v3.md"
    text = cc._load_prompt()
    for word in ('"strategy"', "stack", "spread", "kite", "leader", "medic"):
        assert word in text
