"""Arena runtime, Python side: plans, wave presets and a standalone bridge client.

The mod (``com.vulpine.mcb.arena``) owns the rules; this module only reads the plan and
wave files under ``arenas/``, builds the mod's requests (it checks what they hold) and
talks to the body bridge's ``/admin`` endpoint without a body or a run (the arena ops
need neither). See docs/ARENA_RUNTIME.md.
"""

import itertools
import json
import re
import time
import urllib.error
import urllib.request
import uuid
from collections.abc import Callable, Sequence
from pathlib import Path

from mclab.paths import INSTANCE, ROOT, config, read_json

ARENAS = ROOT / "arenas"
WAVES = ARENAS / "waves"
# The designs the mod builds (core.arena.design.Designs.NAMES); arenas/<name>.json holds
# the generated plan of each, and a test keeps this tuple and those files in step.
DESIGNS = ("vault", "duel", "hall", "crossroads", "crash_site", "lagoon")
# PlanLimits.TEAM_NAMES in the mod
TEAM_NAMES = ("red", "blue", "green", "yellow", "purple", "aqua", "orange", "white")
LOBBY = "lobby"  # the arena the mod builds at the world spawn when the server starts
LOBBY_SPAWN = (0, 102, 0)  # its entry, the world spawn (core.arena.design.Slots)
BUILD_TIMEOUT = 900.0
OPS = (
    "arena_build",
    "arena_remove",
    "arena_list",
    "arena_status",
    "arena_start",
    "arena_stop",
    "arena_spawn",
    "arena_op",
    "arena_kit",
    "arena_lobby",
    "arena_plan",
    "arena_kits",
    "arena_series",
)
# The arena protocol this lab speaks (ArenaLogic.PROTOCOL, reported by arena_list).
# Raise both together whenever an op is added or a request gains or changes a field:
# the mod rejects a field it does not know, so a lab and a mod of different protocols
# would fail a match only once it starts. 1: every mod from before the handshake.
# 2: arena_board, arena_say and arena_start's series. 3: arena_recap (the series
# table, drawn by the mod like a match's) in place of arena_say. 4: arena_start's
# keep_inventory (arena deaths never drop; keep_inventory keeps what they carry).
# 5: arena_start's respawn_mode, respawn_count and respawn_delay_ticks (PvP respawns).
# 6: arena_start's team_mobs and team_mob_kits (counted allied mob groups in teams mode).
# 7: arena_lobby_view (the lobby's game menu, signs and floating board).
# 8: arena_lobby_view's strip (match gear taken back in the lobby) and actionbar.
# 9: a wave's mob_cap (wave mobs alive at once, in place of the arena's capacity).
# 10: arena_plan (a design's plan and problems), arena_build's design, params and at
# (a plan file is checked by the same validator), the lobby built at spawn on start.
# 11: arena_kits (the kit library: list, get, catalog, check, create, update, delete,
# duplicate) and arena_start / arena_kit's kits and roles (the mod resolves, validates
# and dresses everyone, and rerolls a respawn's kit).
# 12: arena_start's series is {id, match, of} and the mod keeps the series' record
# (standings between matches, the final table, totals in the status); arena_board
# takes sections for the mod to fit; arena_recap is gone.
# 13: arena_lobby_view is {state, show, close, actionbar, saved}: the mod words and
# draws the lobby's menus, signs, floating board and sidebar from the state, and keeps
# the hosts' settings drafts; arena_board is gone.
# 14: arena_lobby replaces arena_lobby_view: the lobby's state, rules and countdown run
# in the mod; the companion host reports its bots and takes orders.
# 15: arena_series (start, status, stop): the mod plays a series of matches with its
# bots and measures it; arena_lobby's fleet answer tells the match being hunted.
# 16: the mod runs the lobby's matches too: arena_lobby loses complete, fail and the
# fleet report's match.
PROTOCOL = 16
RESPAWN_MODES = ("elimination", "player", "team")
MAX_RESPAWNS = 99
UPDATE_MOD = "stop the arena server, run `mcarena mod-install`, then start it again"
ENVELOPE = frozenset(
    {
        "schema_version",
        "run_id",
        "episode_id",
        "body_id",
        "sequence",
        "op",
        "request_id",
    }
)
# The mod's names (PlanLimits.ARENA_NAME, ArenaRequests.PLAYER): kept in step by hand.
NAME = re.compile(r"[a-z0-9][a-z0-9_-]{0,31}")
PLAYER = re.compile(r"[A-Za-z0-9_]{1,16}")


SERVER_DOWN = frozenset({"server_not_running", "unreachable", "timeout"})


class ArenaError(Exception):
    """A failure with the mod's own reason code (``arena_not_ready``, ``overlap``)."""

    def __init__(self, reason: str, detail: str = "", issues: Sequence[str] = ()):
        super().__init__(f"{reason}: {detail}" if detail else reason)
        self.reason = reason
        self.detail = detail
        self.issues = list(issues)

    @property
    def server_down(self) -> bool:
        """The bridge could not be reached or did not answer: the arena server is not
        running, or is restarting. Otherwise the mod itself refused."""
        return self.reason in SERVER_DOWN or self.reason.startswith("http_")


def check_protocol(listing: dict) -> None:
    """Refuse an arena server whose mod speaks another protocol than this lab
    (``listing``: its ``arena_list`` answer): ``mod_outdated`` when the mod is older,
    with the steps that update it; ``lab_outdated`` when it is newer."""
    got = listing.get("protocol")
    got = got if isinstance(got, int) and not isinstance(got, bool) else 1
    if got < PROTOCOL:
        raise ArenaError(
            "mod_outdated",
            f"the arena server runs an older mcb-body mod (arena protocol {got}, "
            f"this lab needs {PROTOCOL}): {UPDATE_MOD}",
        )
    if got > PROTOCOL:
        raise ArenaError(
            "lab_outdated",
            f"the arena server runs a newer mcb-body mod (arena protocol {got}, this "
            f"lab speaks {PROTOCOL}): update this checkout, or {UPDATE_MOD} from it",
        )


# ---- files -----------------------------------------------------------------


def _json_file(path: Path, kind: str):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except OSError as error:
        raise ArenaError(f"no_{kind}", f"cannot read {path}: {error}") from error
    except ValueError as error:
        raise ArenaError(f"bad_{kind}", f"{path} is not JSON: {error}") from error


def _names(directory: Path) -> list[str]:
    return (
        sorted(p.stem for p in directory.glob("*.json")) if directory.is_dir() else []
    )


def _resolve(ref: str, directory: Path, kind: str) -> Path:
    path = directory / f"{ref}.json" if NAME.fullmatch(ref) else Path(ref)
    if not path.is_file():
        have = ", ".join(_names(directory)) or "none"
        raise ArenaError(f"no_{kind}", f"{ref}: not found (in {directory}: {have})")
    return path


def lobby_world_spawn(*, client_factory: Callable[[], "ArenaClient"] | None = None):
    """The arena server's world spawn for the bot: the lobby the mod built.

    The bot joins as soon as the server is up, long before any match; under the
    level's spawn there is only void. Raises ``arena_not_ready`` until the lobby
    stands, so the host retries the session."""
    return (client_factory or ArenaClient.from_state)().lobby_spawn()


def load_plan(ref: str, root: Path = ARENAS) -> dict:
    """``arenas/<name>.json`` for a name, else the file at a path."""
    plan = _json_file(_resolve(ref, root, "plan"), "plan")
    if not isinstance(plan, dict):
        raise ArenaError("bad_plan", f"{ref}: a plan is a JSON object")
    return plan


def waves_presets(root: Path = WAVES) -> list[str]:
    return _names(root)


def load_waves(ref: str, root: Path = WAVES) -> list[dict]:
    """``arenas/waves/<name>.json`` for a name, else the file at a path.

    The file holds a list of waves, or ``{"waves": [...]}``; the mod checks them.
    """
    data = _json_file(_resolve(ref, root, "waves"), "waves")
    waves = data.get("waves") if isinstance(data, dict) else data
    if not isinstance(waves, list):
        raise ArenaError("bad_waves", f"{ref}: waves are a JSON list")
    return waves


def parse_team_mobs(items: list[str] | None) -> dict[str, list[dict]] | None:
    """``["red=skeleton*2+wolf@Fang", "blue=zombie*3"]`` to ``team_mobs`` dict."""
    if not items:
        return None
    out: dict[str, list[dict]] = {}
    for item in items:
        team, sep, spec = item.partition("=")
        if not sep or not NAME.fullmatch(team) or not spec.strip():
            raise ArenaError(
                "bad_request",
                f"--team-mob wants TEAM=type*count+type (got {item!r})",
            )
        groups = out.setdefault(team, [])
        for raw_part in spec.split("+"):
            part = raw_part.strip()
            if not part:
                raise ArenaError(
                    "bad_request",
                    f"--team-mob wants TEAM=type*count+type (got {item!r})",
                )
            head, has_at, label = part.partition("@")
            kind, has_star, count_str = head.partition("*")
            kind = kind.strip()
            if not kind or (has_star and (not count_str.isdigit() or count_str == "0")):
                raise ArenaError(
                    "bad_request",
                    f"--team-mob wants TEAM=type*count+type (got {item!r})",
                )
            full_type = kind if ":" in kind else f"minecraft:{kind}"
            group: dict = {
                "type": full_type,
                "count": int(count_str) if has_star else 1,
            }
            if has_at:
                group["name"] = label.strip()
            groups.append(group)
    return out


def match_request(
    name: str,
    mode: str,
    *,
    waves=None,
    participants=None,
    teams=None,
    exit=None,  # noqa: A002 - the mod's field name
    respawn_mode: str | None = None,
    respawn_count: int | None = None,
    respawn_delay_ticks: int | None = None,
    team_mobs: dict[str, Sequence[dict]] | None = None,
    team_mob_kits: dict[str, dict] | None = None,
    kits: dict | None = None,
    roles: dict | None = None,
) -> dict:
    """The match a series plays (an ``arena_start`` request; the mod adds the series
    and what players keep): ``waves`` (co-op), ``teams`` (team against team; waves
    optional, empty for none) or ``race`` (teams race to kill the waves).

    ``kits`` / ``roles``: how the mod dresses everyone before the match (``{"mode",
    "kit", "team_kits", "player_choices", "pool", "seed", "reroll_on_respawn"}`` and
    ``{"preset", "players": {name: role}}``). ``exit``: the cell participants still in
    the arena go to at the end. ``respawn_mode`` / ``respawn_count`` /
    ``respawn_delay_ticks``, ``team_mobs`` / ``team_mob_kits`` (counted allied mob
    groups and default team mob kits): ``teams`` mode only. The mod checks it all."""
    fields = {
        "name": name,
        "mode": mode,
        "waves": waves or None,
        "participants": participants,
        "teams": teams,
        "exit": None if exit is None else list(exit),
        "respawn_mode": respawn_mode,
        "respawn_count": respawn_count,
        "respawn_delay_ticks": respawn_delay_ticks,
        "team_mobs": team_mobs,
        "team_mob_kits": team_mob_kits,
        "kits": kits,
        "roles": roles,
    }
    return {key: value for key, value in fields.items() if value is not None}


def parse_teams(items: list[str] | None) -> dict[str, list[str]] | None:
    """``["red=Ann,Bo", "blue=Cy"]`` to ``{"red": ["Ann", "Bo"], "blue": ["Cy"]}``."""
    if not items:
        return None
    teams: dict[str, list[str]] = {}
    for item in items:
        team, _, members = item.partition("=")
        players = [p for p in members.split(",") if p]
        if (
            not NAME.fullmatch(team)
            or not players
            or not all(PLAYER.fullmatch(p) for p in players)
        ):
            raise ArenaError(
                "bad_request", f"--team wants name=Player,Player (got {item!r})"
            )
        teams[team] = players
    return teams


# ---- the client --------------------------------------------------------------


class HttpTransport:
    """GET and POST against the body bridge, with its bearer token."""

    def __init__(self, port: int, token: str, timeout: float = 5.0):
        self.port, self.token, self.timeout = port, token, timeout

    def _send(self, request: urllib.request.Request) -> dict:
        request.add_header("Authorization", "Bearer " + self.token)
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:  # noqa: S310
                return json.loads(response.read())
        except urllib.error.HTTPError as error:
            raise ArenaError(f"http_{error.code}", error.reason) from error
        except (urllib.error.URLError, OSError) as error:
            raise ArenaError(
                "unreachable", f"bridge port {self.port}: {error}"
            ) from error

    def get(self, path: str) -> dict:
        return self._send(urllib.request.Request(f"http://127.0.0.1:{self.port}{path}"))

    def post(self, path: str, payload: dict) -> dict:
        request = urllib.request.Request(
            f"http://127.0.0.1:{self.port}{path}",
            data=json.dumps(payload).encode(),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        return self._send(request)


_sequence = itertools.count(time.time_ns() // 1000)


class ArenaClient:
    """Sends arena ops to ``/admin`` and reads their answers from ``/events``."""

    def __init__(
        self,
        transport,
        *,
        clock: Callable[[], float] = time.monotonic,
        sleep: Callable[[float], None] = time.sleep,
    ):
        self.transport, self._clock, self._sleep = transport, clock, sleep
        self.cursor: int | None = None

    @classmethod
    def from_state(
        cls, *, state_file: Path | None = None, settings: dict | None = None
    ) -> "ArenaClient":
        state_file = INSTANCE.state if state_file is None else state_file
        if not state_file.is_file():
            raise ArenaError(
                "server_not_running", "no server state file: start the server first"
            )
        settings = config() if settings is None else settings
        return cls(
            HttpTransport(settings["bridge_port"], read_json(state_file)["token"])
        )

    # -- transport
    def _events(self, after: int) -> dict:
        return self.transport.get(f"/events?after={after}")

    def _cursor(self) -> int:
        if self.cursor is None:
            self.cursor = self._events(2**62)["latest_sequence"]
        return self.cursor

    def call(self, op: str, *, timeout: float = 15.0, **fields) -> dict:
        """One op: its ``<op>_done`` data, or an ArenaError with the mod's reason."""
        self._cursor()
        sequence = next(_sequence)
        self.transport.post(
            "/admin",
            {
                "schema_version": 1,
                "run_id": "arena-cli",
                "episode_id": "arena-cli",
                "body_id": "arena-cli",
                "sequence": sequence,
                "op": op,
                "request_id": uuid.uuid4().hex,
                **fields,
            },
        )
        deadline = self._clock() + timeout
        while True:
            for event in self._poll():
                data = event["data"]
                if data.get("request_sequence") != sequence:
                    continue
                if event["type"] in (f"{op}_done", f"{op}_failed"):
                    self._stop_at(event)
                if event["type"] == f"{op}_done":
                    return {
                        k: v
                        for k, v in data.items()
                        if k not in ("request_sequence", "request_id")
                    }
                if event["type"] == f"{op}_failed":
                    raise ArenaError(
                        str(data.get("reason", "failed")),
                        str(data.get("detail", "")),
                        [str(i) for i in data.get("issues") or ()],
                    )
            if self._clock() >= deadline:
                raise ArenaError(
                    "timeout",
                    f"{op} was not answered in {timeout:g}s (is the server running?)",
                )
            self._sleep(0.1)

    def _poll(self) -> list[dict]:
        batch = self._events(self._cursor())
        events = sorted(batch["events"], key=lambda e: e["sequence"])
        if events:
            self.cursor = events[-1]["sequence"]
        return events

    def _stop_at(self, event: dict) -> None:
        """Leave the events after ``event`` unread: a caller that returns on it hands
        the rest of its batch to the next poll (a small arena's ``arena_built`` comes
        in the same batch as its ``arena_build_done``)."""
        self.cursor = event["sequence"]

    def wait_for(
        self,
        name: str,
        kinds: set[str],
        *,
        timeout: float,
        on_event: Callable[[dict], None] | None = None,
    ) -> dict:
        """The next event of arena ``name`` of a type in ``kinds``.

        The arena's other events go to ``on_event``.
        """
        deadline = self._clock() + timeout
        while True:
            for event in self._poll():
                if event["data"].get("name") != name:
                    continue
                if event["type"] in kinds:
                    self._stop_at(event)
                    return event
                if on_event is not None:
                    on_event(event)
            if self._clock() >= deadline:
                raise ArenaError(
                    "timeout", f"no {sorted(kinds)} for {name} in {timeout:g}s"
                )
            self._sleep(0.5)

    # -- players
    def say(self, text: str, to: str | None = None) -> None:
        """A line in game chat (from the bot, or MCB with no bot), to one player."""
        self.transport.post("/say", {"text": text, **({"to": to} if to else {})})

    def online(self) -> dict[str, dict]:
        """Every player online by lowercased name: ``{"name", "fake", ...}``."""
        return {p["name"].lower(): p for p in self.transport.get("/players")["players"]}

    # -- the ops
    def build(
        self,
        plan: dict,
        origin=None,
        *,
        name: str | None = None,
        dimension: str | None = None,
    ) -> dict:
        """Build a plan file's object at ``origin``, or in the first free slot east of
        the lobby when ``origin`` is None. The mod's validator judges it."""
        extra: dict = {
            k: v for k, v in (("name", name), ("dimension", dimension)) if v is not None
        }
        if origin is not None:
            extra["origin"] = list(origin)
        return self.call("arena_build", plan=plan, **extra)

    def build_design(
        self,
        design: str,
        *,
        params: dict | None = None,
        at=None,
        name: str | None = None,
        dimension: str | None = None,
    ) -> dict:
        """Build one of ``DESIGNS`` at ``at``, or in the first free slot east of the
        lobby when ``at`` is None."""
        extra: dict = {
            k: v
            for k, v in (("params", params), ("name", name), ("dimension", dimension))
            if v is not None
        }
        if at is not None:
            extra["at"] = list(at)
        return self.call("arena_build", design=design, **extra)

    def plan(self, design: str, params: dict | None = None) -> dict:
        """``{design, plan, problems}``: the plan the mod makes for ``design`` and what
        its validator finds wrong with it (nothing, for the shipped designs)."""
        extra = {} if params is None else {"params": params}
        return self.call("arena_plan", design=design, **extra)

    def lobby_spawn(self) -> tuple[int, int, int]:
        """The lobby's entry, the world spawn, once the lobby stands.

        The arena server's mod builds the lobby when it starts (docs/ARENA_RUNTIME.md);
        until it is built this raises ``arena_not_ready``, so a caller retries."""
        for entry in self.list()["arenas"]:
            if entry["name"] == LOBBY:
                if entry.get("state") == "built":
                    return LOBBY_SPAWN
                raise ArenaError(
                    "arena_not_ready", f"the lobby is {entry.get('state')}, not built"
                )
        raise ArenaError(
            "arena_not_ready", "the server has no lobby (not an arena server?)"
        )

    def prepare(
        self,
        name: str,
        *,
        echo: Callable[[str], None],
        timeout: float = BUILD_TIMEOUT,
    ) -> dict:
        """Make the lobby and arena ``name`` ready for a match: the arena's design (else
        its plan file) is built in the first free slot unless it stands already."""
        if name == LOBBY:
            raise ArenaError(
                "bad_request", "the lobby is where players wait, not an arena"
            )
        listed = {entry["name"]: entry for entry in self.list()["arenas"]}
        lobby = listed.get(LOBBY, {})
        if lobby.get("state") == "building":
            echo("waiting for the lobby to finish building")
            self._await_built(LOBBY, echo, timeout)
        spawn = self.lobby_spawn()
        state = listed.get(name, {}).get("state")
        if state == "clearing":
            raise ArenaError(
                "arena_busy", f"{name} is being cleared; build it again once it is gone"
            )
        if state == "incomplete":  # the server stopped mid-build: start it over
            echo(f"{name}: the last build was cut short; building it again")
            self.remove(name)
            state = None
        built: list[str] = []
        if state != "built":
            if state is None:
                echo(f"building {name}")
                if name in DESIGNS:
                    self.build_design(name)
                else:
                    self.build(load_plan(name), name=name)
            else:  # building
                echo(f"waiting for {name} to finish building")
            self._await_built(name, echo, timeout)
            built.append(name)
        origin = next(
            (e["origin"] for e in self.list()["arenas"] if e["name"] == name), None
        )
        return {"arena": name, "origin": origin, "spawn": spawn, "built": built}

    def _await_built(
        self, name: str, echo: Callable[[str], None], timeout: float
    ) -> None:
        def progress(event: dict) -> None:
            percent = event["data"].get("percent")
            if percent is not None:
                echo(f"{name}: {percent}%")

        event = self.wait_for(
            name,
            {"arena_built", "arena_build_aborted"},
            timeout=timeout,
            on_event=progress,
        )
        if event["type"] == "arena_build_aborted":
            reason = str(event["data"].get("reason", "aborted"))
            raise ArenaError(reason, f"building {name} stopped: {reason}")

    def remove(self, name: str, *, restore: bool = False) -> dict:
        return self.call("arena_remove", name=name, restore=restore)

    def list(self) -> dict:
        return self.call("arena_list")

    def require_protocol(self) -> dict:
        """The arena list, once the server's mod is known to speak this lab's
        protocol (``check_protocol``). Asked before anything starts: a mismatch is
        then said at once, not as a match that fails after everyone is ready."""
        listing = self.list()
        check_protocol(listing)
        return listing

    def status(self, name: str) -> dict:
        return self.call("arena_status", name=name)

    def stop(self, name: str) -> dict:
        return self.call("arena_stop", name=name)

    def series(self, do: str, **fields) -> dict:
        """A series of matches, which the mod plays (``core.arena.series``): ``do`` is
        ``start`` (``id``, ``match`` from ``match_request``, ``bots``, ``matches``, ...),
        ``status`` (``id`` and the cursors of the last answer, ``next_note`` and
        ``next_row``), ``stop`` (``id``, ``why``) or ``hunting`` (the match being
        played, whichever series it belongs to)."""
        return self.call("arena_series", do=do, **fields)

    # -- the lobby
    def lobby(self, do: str, **fields) -> dict:
        """The lobby (``core.arena.lobby.LobbyCalls``): ``do`` is ``state``, ``act``
        (one player's action), or the companion host's ``fleet``
        (``mclab.arena_lobby_link``)."""
        return self.call("arena_lobby", do=do, **fields)

    # -- the world and its players
    def spawn(self, position) -> dict:
        """The world spawn, exactly (no spawn radius): the arena server's lobby."""
        return self.call("arena_spawn", position=list(position))

    def op(self, player: str, *, op: bool = True) -> dict:
        """Give (or take away) an online player's operator status."""
        return self.call("arena_op", player=player, operator=op)

    def kit(
        self,
        players: Sequence[str],
        give: Sequence[dict] | None = None,
        *,
        kits: dict | None = None,
        roles: dict | None = None,
    ) -> dict:
        """Each player cleared, given ``give``, dressed and healed; ``give`` None
        keeps what they carry and only heals. With ``kits`` / ``roles`` (as in
        ``start``) the mod resolves the kits and dresses everyone instead."""
        if kits is not None or roles is not None:
            fields = {"kits": kits, "roles": roles}
            return self.call(
                "arena_kit",
                players=list(players),
                **{k: v for k, v in fields.items() if v is not None},
            )
        kit: dict = {"heal": True}
        if give is not None:
            kit = {"give": give, "clear_inventory": True, "heal": True, "wear": True}
        return self.call("arena_kit", players=list(players), kit=kit)

    # -- the kit library (the mod's, in ``runtime/arena-kits.json``)
    def kits(self, action: str, **fields) -> dict:
        """One ``arena_kits`` action (``list``, ``get``, ``catalog``, ``check``,
        ``create``, ``update``, ``delete``, ``duplicate``); fields are the mod's, None
        ones are left out. A refused kit raises ``ArenaError`` with ``reason``
        ``invalid_kit`` and the mod's ``issues``."""
        return self.call(
            "arena_kits",
            action=action,
            **{k: v for k, v in fields.items() if v is not None},
        )

    def list_kits(
        self, *, catalog: bool = False, include_compiled: bool = True
    ) -> dict:
        return self.kits(
            "list",
            catalog=True if catalog else None,
            include_compiled=None if include_compiled else False,
        )

    def get_kit(self, kit_id: str, *, include_compiled: bool = True) -> dict:
        return self.kits(
            "get", id=kit_id, include_compiled=None if include_compiled else False
        )

    def kit_catalog(self) -> dict:
        return self.kits("catalog")

    def check_kit(self, kit: dict) -> dict:
        return self.kits("check", kit=kit)

    def create_kit(self, kit: dict) -> dict:
        return self.kits("create", kit=kit)

    def update_kit(self, kit_id: str, kit: dict) -> dict:
        return self.kits("update", id=kit_id, kit=kit)

    def delete_kit(self, kit_id: str) -> dict:
        return self.kits("delete", id=kit_id)

    def duplicate_kit(
        self,
        kit_id: str,
        *,
        name: str | None = None,
        new_id: str | None = None,
        description: str | None = None,
        tweak: dict | None = None,
    ) -> dict:
        return self.kits(
            "duplicate",
            id=kit_id,
            name=name,
            new_id=new_id,
            description=description,
            tweak=tweak,
        )
