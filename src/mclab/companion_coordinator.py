"""Built-in LLM Team Coordinator: adaptive, team-isolated tactics and bot comms.

When bots are on a team (in an arena match or squad session), ``TeamCoordinator``
runs a lightweight background loop off the combat worker threads. Each team gets its
own isolated tactical brief (teammates, kits, health, enemies, recent team chat) and
independent LLM turn so opposing teams never share plans or private chat.

Only bots in ``chat_mode == "talker"`` are steered or spoken for; bots in
``"external"`` mode (driven by an external MCP AI agent) or ``"off"`` mode are left
under their own control while remaining visible to teammates in the brief.
"""

from __future__ import annotations

import copy
import json
import logging
import math
import re
import threading
import time
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime
from pathlib import Path

from mclab import companion_combat as combat
from mclab import companion_intents
from mclab.companion_intents import SAY_MAX, Actor
from mclab.llm_chat import ChatBackend, ChatError
from mclab.paths import ROOT

log = logging.getLogger(__name__)

PROMPT_PATH = ROOT / "prompts/team-coordinator-v3.md"
# The squad's rules (companion_squad) cover the seconds of a fight; the captain looks
# again this often for what they cannot see, and at once on a word or a death.
DEFAULT_INTERVAL_S = 15.0
DEFAULT_MIN_TURN_GAP_S = 1.5
DEFAULT_MIN_CHAT_GAP_S = 4.0
DEFAULT_ERROR_BACKOFF_S = 10.0
DEFAULT_MAX_CHAT_LINES = 2
RECENT_CHAT_LIMIT = 8
MAX_ENEMIES_IN_BRIEF = 16
MAX_ORDER_POS_DISTANCE = 100.0  # reject hallucinated lobby/off-arena coordinates

_MOB_ID_RE = re.compile(r"[a-z0-9_]+:[a-z0-9_]+")
_FENCE_RE = re.compile(r"```(?:json)?\s*(\{.*?\})\s*```", re.DOTALL | re.IGNORECASE)
_WEAPON_KEYWORDS = (
    "_sword",
    "_axe",
    "_spear",
    "bow",
    "crossbow",
    "trident",
    "shield",
    "mace",
    "golden_apple",
    "potion",
)


def extract_json_object(text: str) -> dict | None:
    """Parse one JSON object from raw, fenced, or prose-wrapped model output."""
    if not isinstance(text, str) or not text.strip():
        return None
    stripped = text.strip()
    try:
        parsed = json.loads(stripped)
        if isinstance(parsed, dict):
            return parsed
    except ValueError:
        pass
    match = _FENCE_RE.search(stripped)
    if match:
        try:
            parsed = json.loads(match.group(1))
            if isinstance(parsed, dict):
                return parsed
        except ValueError:
            pass
    # Scan for the first balanced {...} object
    start = stripped.find("{")
    while start != -1:
        depth = 0
        in_str = False
        escape = False
        for idx in range(start, len(stripped)):
            ch = stripped[idx]
            if escape:
                escape = False
                continue
            if ch == "\\" and in_str:
                escape = True
                continue
            if ch == '"':
                in_str = not in_str
                continue
            if in_str:
                continue
            if ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    try:
                        parsed = json.loads(stripped[start : idx + 1])
                        if isinstance(parsed, dict):
                            return parsed
                    except ValueError:
                        break
        start = stripped.find("{", start + 1)
    return None


def _load_prompt() -> str:
    try:
        return PROMPT_PATH.read_text(encoding="utf-8").strip()
    except OSError:
        return (
            "Coordinate your team of Minecraft bots. Return one JSON object with "
            "strategy, orders (mode/target/ally/weapon/reason), and chat "
            "([{bot,text,scope}])."
        )


def _weapons_summary(inventory: dict | None) -> list[str]:
    if not isinstance(inventory, dict):
        return []
    out = []
    for item, count in sorted(inventory.items()):
        if not count:
            continue
        short = str(item).removeprefix("minecraft:")
        if any(kw in short for kw in _WEAPON_KEYWORDS):
            out.append(f"{short}x{count}" if count > 1 else short)
    return out[:10]


def _pos(value) -> list[float] | None:
    if isinstance(value, (list, tuple)) and len(value) == 3:
        return [round(float(v), 1) for v in value]
    return None


@dataclass
class _TeamBrain:
    team: str
    pending_trigger: str | None = None
    urgent: bool = False
    waiting_for_snapshot: bool = False
    last_turn_at: float = -math.inf
    last_chat_at: float = -math.inf
    backoff_until: float = -math.inf
    last_wave: int | None = None
    last_alive: dict[str, bool] = field(default_factory=dict)


class TeamCoordinator:
    """Per-team LLM tactical coordinator bound to a ``Fleet``."""

    def __init__(
        self,
        fleet,
        *,
        backend,
        prompt: str | None = None,
        results_dir: Path | None = None,
        interval_s: float = DEFAULT_INTERVAL_S,
        min_turn_gap_s: float = DEFAULT_MIN_TURN_GAP_S,
        min_chat_gap_s: float = DEFAULT_MIN_CHAT_GAP_S,
        error_backoff_s: float = DEFAULT_ERROR_BACKOFF_S,
        max_chat_lines: int = DEFAULT_MAX_CHAT_LINES,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self.fleet = fleet
        self.backend = backend
        self.prompt = prompt if prompt is not None else _load_prompt()
        self.log_dir = (results_dir or ROOT / "results") / "companion-coordinator"
        self.interval_s = float(interval_s)
        self.min_turn_gap_s = float(min_turn_gap_s)
        self.min_chat_gap_s = float(min_chat_gap_s)
        self.error_backoff_s = float(error_backoff_s)
        self.max_chat_lines = max(0, int(max_chat_lines))
        self._clock = clock

        self._cond = threading.Condition()
        self._brains: dict[str, _TeamBrain] = {}
        self._latest_arena: str | None = None
        self._latest_match: dict | None = None
        self._busy = False
        self._closed = False
        self._started = False
        self._log_lock = threading.Lock()
        self._thread = threading.Thread(
            target=self._run, daemon=True, name="companion-coordinator"
        )

    # -- lifecycle ------------------------------------------------------------

    def start(self) -> None:
        with self._cond:
            if self._started or self._closed:
                return
            self._started = True
        self._thread.start()

    def stop(self) -> None:
        with self._cond:
            self._closed = True
            self._brains.clear()
            self._cond.notify_all()
        if self._started and self._thread.is_alive():
            self._thread.join(3.0)

    def wait_idle(self, timeout: float = 10.0) -> bool:
        """Wait until no team has a pending trigger and no LLM turn is running."""
        deadline = time.monotonic() + timeout
        with self._cond:
            while self._busy or any(
                b.pending_trigger is not None for b in self._brains.values()
            ):
                left = deadline - time.monotonic()
                if left <= 0:
                    return False
                self._cond.wait(min(left, 0.05))
        return True

    # -- fleet & match hooks --------------------------------------------------

    def _controlled_bots_for(self, team: str) -> dict[str, dict]:
        """lowercased bot name -> bot row for bots on ``team`` in ``talker`` mode."""
        members = {m.lower() for m in self.fleet.team_board.members_of(team)}
        out: dict[str, dict] = {}
        for row in self.fleet.bots():
            name = str(row.get("name") or "")
            if name.lower() in members and row.get("chat_mode") == "talker":
                out[name.lower()] = row
        return out

    def on_teams_changed(self, snapshot: dict) -> None:
        teams = snapshot.get("teams") or {}
        arena = snapshot.get("arena")
        with self._cond:
            if self._closed:
                return
            self._brains = {}
            self._latest_arena = arena
            self._latest_match = None
            for team_name, row in teams.items():
                squad = row.get("squad") if isinstance(row, dict) else None
                if isinstance(squad, dict) and squad.get("on") is False:
                    continue  # a solo team: every bot for itself, nobody calls
                # For arena matches, wait for the first live match snapshot so the
                # opening plan sees real arena positions and enemies instead of stale
                # lobby coordinates. Non-arena squads fire match_start immediately.
                brain = _TeamBrain(
                    team=team_name,
                    pending_trigger=None if arena else "match_start",
                    urgent=not bool(arena),
                    waiting_for_snapshot=bool(arena),
                )
                self._brains[team_name] = brain
            self._cond.notify_all()

    def on_teams_cleared(self) -> None:
        with self._cond:
            self._brains.clear()
            self._latest_arena = None
            self._latest_match = None
            self._cond.notify_all()

    def on_team_chat(self, team: str, actor: Actor, text: str) -> bool:
        """Wake ``team``'s coordinator immediately on teammate chat. Returns True if
        this coordinator owns the tactical response for ``team``."""
        if self.backend is None:
            return False
        if not self._controlled_bots_for(team):
            return False
        with self._cond:
            if self._closed or team not in self._brains:
                return False
            brain = self._brains[team]
            brain.pending_trigger = "team_chat"
            brain.urgent = True
            brain.backoff_until = -math.inf
            self._cond.notify_all()
            return True

    def on_match_snapshot(self, arena: str, match: dict) -> None:
        """Ingest a live match snapshot and fire edge-triggered tactical beats."""
        if not isinstance(match, dict):
            return
        if match.get("state") != "running":
            return
        now = self._clock()
        participants = [
            p
            for p in (match.get("participants") or ())
            if isinstance(p, dict) and p.get("name")
        ]
        wave_idx = match.get("wave_index")
        with self._cond:
            if self._closed or not self._brains:
                return
            self._latest_arena = arena
            self._latest_match = copy.deepcopy(match)
            woke = False
            for brain in self._brains.values():
                trigger = None
                urgent = False

                # 0. First live arena snapshot unlocks opening match_start turn
                if brain.waiting_for_snapshot:
                    brain.waiting_for_snapshot = False
                    if isinstance(wave_idx, int):
                        brain.last_wave = wave_idx
                    brain.last_alive = {
                        str(p["name"]).lower(): bool(p.get("alive"))
                        for p in participants
                    }
                    brain.pending_trigger = "match_start"
                    brain.urgent = True
                    woke = True
                    continue

                # 1. Wave transition
                if isinstance(wave_idx, int):
                    if brain.last_wave is not None and wave_idx > brain.last_wave:
                        trigger, urgent = "wave_started", True
                    brain.last_wave = wave_idx

                # 2. Casualty / respawn transition
                current_alive = {
                    str(p["name"]).lower(): bool(p.get("alive")) for p in participants
                }
                if brain.last_alive:
                    for key, is_alive in current_alive.items():
                        prev = brain.last_alive.get(key)
                        if prev is not None and prev != is_alive:
                            trigger, urgent = "casualty", True
                            break
                brain.last_alive = current_alive

                # A hurt teammate is no trigger: the squad's peel answers it on the
                # bots' next look (companion_squad), a turn here a second later.

                # 3. Periodic reassessment
                if (
                    trigger is None
                    and brain.pending_trigger is None
                    and now - brain.last_turn_at >= self.interval_s
                ):
                    trigger, urgent = "periodic", False

                if trigger is not None:
                    if brain.pending_trigger != "team_chat":
                        brain.pending_trigger = trigger
                        brain.urgent = brain.urgent or urgent
                        woke = True
            if woke:
                self._cond.notify_all()

    # -- worker ---------------------------------------------------------------

    def _pick_ready_locked(self, now: float) -> tuple[str, str, bool] | None:
        """Pick the next team whose trigger is eligible to run right now."""
        best = None
        for team, brain in self._brains.items():
            if brain.pending_trigger is None:
                continue
            if now < brain.backoff_until:
                continue
            is_chat = brain.pending_trigger == "team_chat"
            if not is_chat and now - brain.last_turn_at < self.min_turn_gap_s:
                continue
            priority = 0 if is_chat else (1 if brain.urgent else 2)
            cand = (
                priority,
                brain.last_turn_at,
                team,
                brain.pending_trigger,
                brain.urgent,
            )
            if best is None or cand[:2] < best[:2]:
                best = cand
        if best is None:
            return None
        _, _, team, trigger, urgent = best
        brain = self._brains[team]
        brain.pending_trigger = None
        brain.urgent = False
        return team, trigger, urgent

    def _next_wait_locked(self, now: float) -> float:
        wait = 0.5
        for brain in self._brains.values():
            if brain.pending_trigger is None:
                continue
            if now < brain.backoff_until:
                wait = min(wait, max(0.05, brain.backoff_until - now))
            elif brain.pending_trigger != "team_chat":
                gap_left = (brain.last_turn_at + self.min_turn_gap_s) - now
                if gap_left > 0:
                    wait = min(wait, max(0.05, gap_left))
        return wait

    def _run(self) -> None:
        while True:
            with self._cond:
                while not self._closed:
                    now = self._clock()
                    picked = self._pick_ready_locked(now)
                    if picked is not None:
                        self._busy = True
                        break
                    self._cond.wait(self._next_wait_locked(now))
                if self._closed:
                    return
            team, trigger, _urgent = picked
            try:
                self._coordinate_team(team, trigger)
            except Exception as exc:  # noqa: BLE001 - worker never dies
                log.exception("team coordinator turn failed for %s", team)
                self._log({"team": team, "trigger": trigger, "error": repr(exc)})
            finally:
                with self._cond:
                    self._busy = False
                    self._cond.notify_all()

    # -- one team turn --------------------------------------------------------

    def _build_brief(
        self, team: str, trigger: str, controlled: dict[str, dict]
    ) -> dict:
        board = self.fleet.team_board
        snap = board.snapshot_team(team) or {}
        meta = board.metadata()
        match = (
            copy.deepcopy(self._latest_match)
            if isinstance(self._latest_match, dict)
            else {}
        )
        bot_rows = {str(r.get("name", "")).lower(): r for r in self.fleet.bots()}
        roles = snap.get("roles") or {}

        match_parts = {
            str(p.get("name", "")).lower(): p
            for p in (match.get("participants") or ())
            if isinstance(p, dict) and p.get("name")
        }
        teammates = []
        ally_positions: list[tuple[float, float, float]] = []
        for member_name in snap.get("members") or []:
            key = member_name.lower()
            bot_row = bot_rows.get(key)
            mp = match_parts.get(key) or {}
            entry: dict = {
                "name": member_name,
                "is_bot": bot_row is not None,
                "controlled": key in controlled,
                "alive": mp.get("alive", True),
            }
            if roles.get(member_name):
                entry["role"] = roles[member_name]
            if bot_row is not None:
                try:
                    st = self.fleet.status(bot_row["id"])
                except Exception:  # noqa: BLE001
                    st = {}
                entry["health"] = (
                    mp.get("health")
                    if mp.get("health") is not None
                    else st.get("health")
                )
                pos = _pos(mp.get("position") or st.get("position"))
                if pos is not None:
                    entry["position"] = pos
                weapons = _weapons_summary(st.get("inventory"))
                if weapons:
                    entry["weapons"] = weapons
                tactic = st.get("tactic")
                if isinstance(tactic, dict):
                    entry["tactic"] = {
                        k: v
                        for k, v in tactic.items()
                        if k in ("mode", "target", "ally", "weapon")
                    }
            else:
                if mp.get("health") is not None:
                    entry["health"] = mp["health"]
                pos = _pos(mp.get("position"))
                if pos is not None:
                    entry["position"] = pos
            bstate = (snap.get("bot_states") or {}).get(member_name)
            if isinstance(bstate, dict) and bstate.get("target_label"):
                entry["target"] = bstate["target_label"]
            if entry.get("alive") and entry.get("position"):
                ally_positions.append(tuple(entry["position"]))
            teammates.append(entry)

        enemies = self._enemies_for_brief(team, match, ally_positions)
        recent_chat = [
            {
                "sender": m.get("sender"),
                "text": m.get("text"),
                "channel": m.get("channel"),
            }
            for m in (snap.get("recent_messages") or [])[-RECENT_CHAT_LIMIT:]
        ]
        brief: dict = {
            "team": team,
            "arena": snap.get("arena") or meta.get("arena") or self._latest_arena,
            "mode": snap.get("mode") or meta.get("mode"),
            "trigger": trigger,
            "current_plan": snap.get("plan"),
            "teammates": teammates,
            "enemies": enemies,
            "recent_team_chat": recent_chat,
        }
        call = (snap.get("squad") or {}).get("focus")
        called = next(
            (
                p.get("name")
                for p in match_parts.values()
                if call and str(p.get("uuid")) == call and p.get("alive")
            ),
            None,
        )
        if called:  # the enemy the squad's rules have the team on
            brief["squad_call"] = called
        if match.get("waves"):
            brief["wave"] = {
                "current": int(match.get("wave_index") or 0) + 1,
                "total": match.get("waves"),
            }
        mobs: dict[str, int] = {}
        for m in match.get("wave_mobs") or ():
            if isinstance(m, dict) and m.get("type"):
                kind = str(m["type"]).removeprefix("minecraft:")
                mobs[kind] = mobs.get(kind, 0) + 1
        if mobs:  # what is alive at a glance: the rows below are capped
            brief["mobs"] = mobs
        current = snap.get("strategy")
        if roles or current:  # a raid squad: the strategy its rules follow
            current = current or {}
            brief["strategy"] = {
                "mode": current.get("mode") or "stack",
                "focus": str(current.get("focus") or "").removeprefix("minecraft:")
                or None,
                "leader": current.get("leader"),
            }
        return brief

    def _enemies_for_brief(
        self,
        team: str,
        match: dict,
        ally_positions: list[tuple[float, float, float]],
    ) -> list[dict]:
        rows: list[dict] = []
        mode = match.get("mode")
        if mode == "teams":
            for p in match.get("participants") or ():
                if not isinstance(p, dict) or not p.get("alive"):
                    continue
                if p.get("team") == team:
                    continue
                pos = _pos(p.get("position"))
                entry: dict = {
                    "kind": "player",
                    "name": p.get("name"),
                    "team": p.get("team"),
                }
                if p.get("health") is not None:
                    entry["health"] = round(float(p["health"]), 1)
                if pos is not None:
                    entry["position"] = pos
                rows.append(entry)
            for m in match.get("team_mobs") or ():
                if (
                    not isinstance(m, dict)
                    or m.get("team") == team
                    or not m.get("alive", True)
                ):
                    continue
                pos = _pos(m.get("position"))
                entry = {
                    "kind": "mob",
                    "type": str(m.get("type") or "").removeprefix("minecraft:"),
                    "team": m.get("team"),
                }
                if m.get("health") is not None:
                    entry["health"] = round(float(m["health"]), 1)
                if pos is not None:
                    entry["position"] = pos
                rows.append(entry)
        for m in match.get("wave_mobs") or ():
            if not isinstance(m, dict):
                continue
            pos = _pos(m.get("position"))
            entry = {
                "kind": "mob",
                "type": str(m.get("type") or "").removeprefix("minecraft:"),
            }
            if m.get("health") is not None:
                entry["health"] = round(float(m["health"]), 1)
            if pos is not None:
                entry["position"] = pos
            rows.append(entry)

        for entry in rows:
            pos = entry.get("position")
            if pos is not None and ally_positions:
                entry["nearest_ally_dist"] = round(
                    min(math.dist(pos, a) for a in ally_positions), 1
                )
        rows.sort(
            key=lambda r: (r.get("kind") != "player", r.get("nearest_ally_dist", 999.0))
        )
        return rows[:MAX_ENEMIES_IN_BRIEF]

    def _coordinate_team(self, team: str, trigger: str) -> None:
        if self.backend is None:
            return
        controlled = self._controlled_bots_for(team)
        if not controlled:
            return
        brief = self._build_brief(team, trigger, controlled)
        now = self._clock()
        entry: dict = {
            "team": team,
            "trigger": trigger,
            "model": None,
            "latency_ms": 0,
            "strategy": None,
            "team_strategy": None,
            "orders": {},
            "chat": [],
            "error": None,
        }
        messages = [
            {"role": "system", "content": self.prompt},
            {
                "role": "user",
                "content": json.dumps(brief, separators=(",", ":"), default=str),
            },
        ]
        try:
            reply = self.backend.complete(messages, None)
            entry["model"] = reply.model or getattr(self.backend, "model", None)
            entry["latency_ms"] = reply.latency_ms
        except ChatError as error:
            entry["error"] = str(error)
            with self._cond:
                if team in self._brains:
                    self._brains[team].last_turn_at = now
                    self._brains[team].backoff_until = now + self.error_backoff_s
            self._log(entry)
            return

        decision = extract_json_object(reply.text)
        with self._cond:
            if team in self._brains:
                self._brains[team].last_turn_at = self._clock()
        if not isinstance(decision, dict):
            entry["error"] = "non-json coordinator response"
            self._log(entry)
            return

        self._apply_decision(team, decision, trigger, controlled, entry, brief)
        self._log(entry)

    @staticmethod
    def _team_centroid(brief: dict) -> tuple[float, float, float] | None:
        pts = [
            tuple(m["position"])
            for m in (brief.get("teammates") or ())
            if isinstance(m, dict)
            and m.get("alive")
            and isinstance(m.get("position"), list)
            and len(m["position"]) == 3
        ]
        if not pts:
            return None
        n = len(pts)
        return (
            sum(p[0] for p in pts) / n,
            sum(p[1] for p in pts) / n,
            sum(p[2] for p in pts) / n,
        )

    def _apply_decision(
        self,
        team: str,
        decision: dict,
        trigger: str,
        controlled: dict[str, dict],
        entry: dict,
        brief: dict | None = None,
    ) -> None:
        # "plan" (prompt v2), or "strategy" as v1 named it; a quiet turn has neither
        strategy = decision.get("plan") or decision.get("strategy")
        if isinstance(strategy, str) and strategy.strip():
            clean_strategy = " ".join(strategy.split())[:160]
            self.fleet.team_board.set_plan(team, clean_strategy, by="coordinator")
            entry["strategy"] = clean_strategy
        # prompt v3: the raid squad's strategy (companion_squad), an object
        if isinstance(decision.get("strategy"), dict):
            self._apply_strategy(team, decision["strategy"], entry)

        allowed_tactic_keys = set(companion_intents.INTENTS["tactic"][1])
        centroid = self._team_centroid(brief or {})
        orders = decision.get("orders")
        if isinstance(orders, dict):
            for bot_name, raw in orders.items():
                row = controlled.get(str(bot_name).lower())
                if row is None or not isinstance(raw, dict):
                    continue
                filtered = {
                    k: v
                    for k, v in raw.items()
                    if k in allowed_tactic_keys and v is not None
                }
                if not filtered or "mode" not in filtered:
                    continue
                # Strip non-weapon items (e.g. golden_apple, shield) so the bot never
                # tries to melee mobs with food or a shield.
                if "weapon" in filtered:
                    raw_w = str(filtered["weapon"]).strip().lower()
                    norm_w = raw_w if ":" in raw_w else f"minecraft:{raw_w}"
                    if norm_w not in combat.WEAPONS:
                        filtered.pop("weapon", None)
                # Coerce numeric float coordinates (e.g. 992.5 -> 993) and drop
                # hallucinated off-arena coordinates (e.g. lobby 0,102,0).
                if all(k in filtered for k in ("x", "y", "z")):
                    coords = []
                    for axis in ("x", "y", "z"):
                        val = filtered[axis]
                        if (
                            isinstance(val, (int, float))
                            and not isinstance(val, bool)
                            and math.isfinite(val)
                        ):
                            filtered[axis] = int(round(val))
                            coords.append(float(filtered[axis]))
                    if (
                        len(coords) == 3
                        and centroid is not None
                        and math.dist(coords, centroid) > MAX_ORDER_POS_DISTANCE
                    ):
                        for axis in ("x", "y", "z"):
                            filtered.pop(axis, None)
                try:
                    companion_intents.validate("tactic", filtered)
                except ValueError as err:
                    entry.setdefault("skipped_orders", []).append(
                        {"bot": row["name"], "error": str(err)}
                    )
                    continue
                reply = self.fleet.call("tactic", filtered, Actor("api"), bot=row["id"])
                if reply.get("ok"):
                    entry["orders"][row["name"]] = filtered

        chat_items = decision.get("chat")
        if (
            not isinstance(chat_items, list)
            or not chat_items
            or self.max_chat_lines <= 0
        ):
            return
        now = self._clock()
        allow_chat = trigger in ("match_start", "team_chat")
        with self._cond:
            brain = self._brains.get(team)
            if brain is not None and not allow_chat:
                allow_chat = (now - brain.last_chat_at) >= self.min_chat_gap_s
        if not allow_chat:
            return

        sent = 0
        for item in chat_items:
            if sent >= self.max_chat_lines:
                break
            if not isinstance(item, dict):
                continue
            row = controlled.get(str(item.get("bot") or "").lower())
            if row is None:
                continue
            text = item.get("text")
            if not isinstance(text, str):
                continue
            line = " ".join(text.split())[:SAY_MAX]
            if not line:
                continue
            scope = str(item.get("scope") or "team").strip().lower()
            try:
                if scope == "public":
                    res = self.fleet.call(
                        "say", {"text": line, "to": None}, Actor("api"), bot=row["id"]
                    )
                    ok = bool(res.get("ok"))
                else:
                    self.fleet.team_say(row["id"], line)
                    ok = True
            except Exception as err:  # noqa: BLE001
                log.warning("coordinator chat for %s failed: %s", row["id"], err)
                ok = False
            if ok:
                sent += 1
                entry["chat"].append({"bot": row["name"], "text": line, "scope": scope})
        if sent:
            with self._cond:
                if team in self._brains:
                    self._brains[team].last_chat_at = self._clock()

    def _apply_strategy(self, team: str, raw: dict, entry: dict) -> None:
        """Set the team's strategy on the board unless it is the one in force. A mode,
        leader or focus the board refuses is logged as ``skipped_strategy``."""
        mode = str(raw.get("mode") or "").strip().lower()
        focus = str(raw.get("focus") or "").strip().lower() or None
        if focus and ":" not in focus:
            focus = f"minecraft:{focus}"
        leader = str(raw.get("leader") or "").strip() or None
        if focus and not _MOB_ID_RE.fullmatch(focus):
            entry["skipped_strategy"] = f"focus {focus!r} is no mob type"
            return
        board = self.fleet.team_board
        current = (board.snapshot_team(team) or {}).get("strategy") or {}
        same = (
            current.get("mode") == mode
            and current.get("focus") == focus
            and str(current.get("leader") or "").lower() == str(leader or "").lower()
        )
        if same:
            return
        try:
            kept = board.set_strategy(team, mode, focus=focus, leader=leader,
                                      by="coordinator")  # fmt: skip
        except (ValueError, LookupError) as error:
            entry["skipped_strategy"] = str(error)
            return
        entry["team_strategy"] = {k: kept[k] for k in ("mode", "focus", "leader")}

    def _log(self, entry: dict) -> None:
        now = datetime.now(UTC)
        record = {"ts": now.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z", **entry}
        try:
            with self._log_lock:
                self.log_dir.mkdir(parents=True, exist_ok=True)
                path = self.log_dir / f"{now:%Y-%m-%d}.jsonl"
                with path.open("a", encoding="utf-8") as handle:
                    handle.write(json.dumps(record, default=str) + "\n")
        except OSError:
            pass


def start_for_fleet(
    fleet, *, bot: dict, results_dir: Path | None = None
) -> TeamCoordinator | None:
    """Build and start a ``TeamCoordinator`` from the bot profile's LLM config.

    Uses ``roles.coordinator`` if configured, else ``roles.talker``. Returns None
    when no chat backend is configured or reachable at config load time.
    """
    roles = bot.get("roles") or {}
    role = roles.get("coordinator") or roles.get("talker")
    if not role:
        return None
    settings = bot.get("coordinator") or {}
    deadline = float(
        settings.get("deadline_s", (bot.get("talker") or {}).get("deadline_s", 15.0))
    )
    try:
        backend = ChatBackend.from_config(role, deadline_s=deadline)
    except ChatError as error:
        log.warning("team coordinator disabled (%s)", error)
        return None
    coord = TeamCoordinator(
        fleet,
        backend=backend,
        results_dir=results_dir or ROOT / "results",
        interval_s=float(settings.get("interval_s", DEFAULT_INTERVAL_S)),
        min_turn_gap_s=float(settings.get("min_turn_gap_s", DEFAULT_MIN_TURN_GAP_S)),
        min_chat_gap_s=float(settings.get("min_chat_gap_s", DEFAULT_MIN_CHAT_GAP_S)),
    )
    fleet.attach_coordinator(coord)
    coord.start()
    return coord


__all__ = [
    "TeamCoordinator",
    "extract_json_object",
    "start_for_fleet",
]
