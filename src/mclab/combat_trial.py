"""Combat trials: one weapon against one mob on the play server, measured.

The operator's scene op (control API ``POST /trial``, never an MCP tool) clears the
area and the inventory, heals, sets the time, gives the kit and summons the mob
``distance`` blocks away. Then the bot acts on its own:

- a hostile mob: the guard defends; the trial ends at the first ``defense_step``
  with a kill, at ``defense_end`` (the mob fled, the bot escaped, died or was
  stopped) or at the timeout;
- an animal: it is hunted the way a player asks for meat (``gather`` its raw
  drop), which runs the animal rules (biggest single hit, crits, no sweep).

``scripts/combat-trial.py`` runs the weapon x mob matrix and writes
``results/companion/trials/<UTC stamp>.json``.
Docs: docs/COMBAT.md, "Measuring a fight".
"""

from __future__ import annotations

import dataclasses
import json
import math
import re
import statistics
import sys
import time
from collections import Counter
from datetime import UTC, datetime
from pathlib import Path

from mclab.combat_ladder import NOT_FOUGHT

M = "minecraft:"
# A trial's mobs left alive (an escape, a timeout, a death) are cleared at once and
# again before a walk back: live, a skeleton a spear escaped from shot the bot dead
# on its way to the next scene. The body clears trial mobs anywhere loaded.
CLEANUP = 48
# Staging clears as far: spawning is off by then, but mobs from before the run stay in
# the world, and one inside the range it notices a player from joins the fight.
CLEAR = CLEANUP
DISTANCE = 8  # the mob is summoned about this far from the bot, in its sight
DAY = 6000  # noon: no natural spawns joining in
POLL = 5.0  # seconds per events long-poll
JOB_WAIT = 60.0  # the control API caps a job long-poll at this
STOP_WAIT = 5.0  # a stopped job settles within a tick or two
SETTLE = 30.0  # seconds for a busy bot to go quiet before a trial (twice, with a stop)
GRACE = 3.0  # after a defence ends, this long for the guard to take it up again
FINAL = ("died", "stopped")  # defence ends nothing takes up again
# Every trial is fought on one arena: a bot further than ARENA_SLACK blocks across
# from it walks back first (one that drifted into a trench or onto ice between
# trials measured the terrain, not the weapon), for at most ARENA_WAIT seconds. So
# does one more than ARENA_RISE above or below it: a bot still down the burrow it dug
# after the last fight sees no mob from there.
ARENA_SLACK = 4.0
ARENA_RISE = 1.5
ARENA_WAIT = 120.0
DONE = ("succeeded", "failed", "cancelled")
# The parts a kit is made of, in the dashboard's order: part -> (label, group, what
# it is). A new part is one entry here and its give entries in ``kit``; the dashboard
# offers it at once.
KIT_GROUPS = ("Weapons", "Protection", "Supplies")
KIT_PARTS = {
    "sword": ("Sword", "Weapons", "Quick hits; a jump makes a critical hit."),
    "axe": ("Axe", "Weapons", "Slow, heavy hits."),
    "spear": ("Spear", "Weapons", "Long reach, with a charge attack."),
    "bow": ("Bow and 64 arrows", "Weapons", "Shoots from range."),
    "trident": ("Trident", "Weapons", "Thrown or held; Loyalty III brings it back."),
    "mace": ("Mace", "Weapons", "Hits hardest from a fall: give it wind charges."),
    "burst_mace": (
        "Wind Burst mace",
        "Weapons",
        "Density V, Wind Burst III: each blow throws the bot up for the next.",
    ),
    "wind_charge": (
        "8 wind charges",
        "Weapons",
        "Lift the bot for a mace blow; push mobs into lava or off an edge.",
    ),
    "shield": ("Shield", "Protection", "Blocks hits and arrows."),
    "armor": ("Armor", "Protection", "Helmet, chestplate, leggings and boots."),
    "food": ("Food", "Supplies", "16 cooked beef and 2 golden apples."),
    "potions": (
        "Potions",
        "Supplies",
        "Drinks healing, strength, swiftness, regeneration and fire resistance; "
        "splashes healing on itself; throws harming, weakness, slowness and poison.",
    ),
}  # fmt: skip
WEAPONS = (*KIT_PARTS, "fist")
ARMOR = ("helmet", "chestplate", "leggings", "boots")
# Materials, weakest first: the ones the bot's weapon table knows
# (mcb-core/combat Weapons) and the armor sets the game has.
WEAPON_TIERS = ("wooden", "stone", "copper", "golden", "iron", "diamond", "netherite")
ARMOR_TIERS = ("leather", "chainmail", "copper", "golden", "iron", "diamond",
               "netherite")  # fmt: skip
DEFAULT_TIER = "iron"
KIT_CHARGES = 8  # one lifts one mace blow
TIERED = ("sword", "axe", "spear")  # the parts made of the weapon material
FOOD = ((M + "cooked_beef", 16), (M + "golden_apple", 2))
# (item, potion, how many): what mcb-core/combat UsePicker drinks, splashes on itself
# and throws. A potion never stacks, so each is a give entry of its own.
POTIONS = (
    ("potion", "strong_healing", 2),
    ("potion", "strength", 1),
    ("potion", "swiftness", 1),
    ("potion", "regeneration", 1),
    ("potion", "fire_resistance", 1),
    ("splash_potion", "strong_healing", 3),
    ("splash_potion", "strong_harming", 2),
    ("splash_potion", "weakness", 1),
    ("splash_potion", "slowness", 1),
    ("splash_potion", "poison", 1),
)
LOYALTY = 3  # a thrown trident flies back: Loyalty III, the quickest return
# Undead that burn by day get a helmet so a day trial is a fight, not a sunburn.
BURNS = frozenset(
    "zombie skeleton stray bogged zombie_villager drowned phantom frostbite".split()
)
# An animal and the raw drop a player would ask for: the hunt runs through gather.
ANIMAL_DROPS = {
    "pig": "porkchop",
    "cow": "beef",
    "sheep": "mutton",
    "chicken": "chicken",
    "rabbit": "rabbit",
}
# The mobs the dashboard offers, by group (any entity name is accepted): the hostile
# ones a fight or an arena wave is made of, and the animals hunted for food.
ANIMALS = "Animals (hunted for food)"
MOBS = {
    **dict.fromkeys(
        ("zombie", "husk", "drowned", "skeleton", "stray", "bogged", "spider",
         "frostbite",
         "cave_spider", "creeper", "witch", "pillager", "vindicator"),
        "Hostile",
    ),
    **dict.fromkeys(ANIMAL_DROPS, ANIMALS),
}  # fmt: skip
_NAME = re.compile(r"[a-z][a-z_]{0,31}")
STEP_SUMS = ("kills", "hits", "crits", "shots", "damage", "jumps", "ticks", "flees",
             "raises", "block_ticks")  # fmt: skip
SMASH_SUMS = ("smashes", "smash_damage", "fall_taken")  # FightReport's mace figures
CHARGE_LOG = 8  # a fight's charge hits kept (the mod reports its first eight)


ALL = "all"  # every weapon the bot chooses between (a raid trial): sword+axe+spear+bow
ALL_PARTS = ("sword", "axe", "spear", "bow")

# The mob ladder's two kits (docs/design/MOB_LADDER_2026-12-18.md section 2): ``I`` is
# iron (sword, axe, bow and 64 arrows, shield, armor, food), ``E`` the endgame one.
KIT_I = "sword+axe+bow+shield+armor+food"
GIVE_CAP = 36  # the trial op's give entries (TrialLogic.MAX_GIVE)
_E_SWORD = {"sharpness": 5, "fire_aspect": 2, "looting": 3, "unbreaking": 3}
_E_AXE = {"sharpness": 5, "efficiency": 5, "unbreaking": 3}
_E_BOW = {"power": 5, "punch": 2, "unbreaking": 3}
_E_MACE = {"density": 5, "wind_burst": 3, "unbreaking": 3}
_E_ARMOR = {"protection": 4, "unbreaking": 3}


def _enchanted(item: str, count: int = 1, **enchantments: int) -> dict:
    out = {"item": M + item, "count": count}
    if enchantments:
        out["enchantments"] = {M + name: level for name, level in enchantments.items()}
    return out


def _kit_e() -> list[dict]:
    """Kit E: netherite with enchantments, a mace, wind charges, a water bucket,
    pearls, the potions (fire resistance among them) and golden apples, and milk."""
    return [
        _enchanted("netherite_sword", **_E_SWORD),
        _enchanted("netherite_axe", **_E_AXE),
        _enchanted("bow", **_E_BOW),
        # ten End crystals and a flying dragon outlast one stack
        *({"item": M + "arrow", "count": 64} for _ in range(4)),
        _enchanted("mace", **_E_MACE),
        _enchanted("shield", unbreaking=3),
        *(_enchanted(f"netherite_{piece}", **_E_ARMOR) for piece in ARMOR),
        {"item": M + "cooked_beef", "count": 16},
        {"item": M + "golden_apple", "count": 8},
        # the answer to a withering, which outlasts the Wither; milk never stacks
        *({"item": M + "milk_bucket", "count": 1} for _ in range(2)),
        *kit("potions"),
        {"item": M + "wind_charge", "count": 64},
        {"item": M + "water_bucket", "count": 1},
        {"item": M + "ender_pearl", "count": 16},
    ]


# what a player brings to open the End's two caged crystals: blocks to build up to
# each (up to 22 over the island) and a pickaxe for the bars
CLIMB_GEAR = (
    _enchanted("netherite_pickaxe", efficiency=5, unbreaking=3),
    {"item": M + "cobblestone", "count": 64},
)


def kit(
    weapon: str, *, tier: str = DEFAULT_TIER, armor: str | None = None
) -> list[dict]:
    """The give entries for a kit: a weapon, or several parts joined by ``+``
    (``spear+sword``): one of each, arrows for a bow, Loyalty on a trident, a
    shield, a mace, ``burst_mace`` (kit E's), ``wind_charge`` (KIT_CHARGES),
    ``armor`` (a full set), ``food`` (FOOD) and ``potions`` (POTIONS, one entry each).
    The fist is an empty kit of its own; ``all`` is every weapon at once
    (``all+armor+shield``). Swords, axes and spears are made of ``tier``
    (WEAPON_TIERS), the armor of ``armor`` (ARMOR_TIERS; default: ``tier``).
    ``I`` and ``E`` are the mob ladder's iron and endgame kits."""
    if weapon == "E":
        return _kit_e()
    if weapon == "I":
        return kit(KIT_I, tier="iron", armor="iron")
    parts = []
    for part in weapon.split("+"):
        parts += ALL_PARTS if part == ALL else [part]
    known = len(parts) == len(set(parts)) and all(p in WEAPONS for p in parts)
    if not known or (len(parts) > 1 and "fist" in parts):
        raise ValueError(
            f"weapon must be one of {', '.join(WEAPONS)} or {ALL}, or several "
            "joined by +"
        )
    armor = armor or tier
    if any(p in TIERED for p in parts) and tier not in WEAPON_TIERS:
        raise ValueError(f"weapon material must be one of {', '.join(WEAPON_TIERS)}")
    if "armor" in parts and armor not in ARMOR_TIERS:
        raise ValueError(f"armor material must be one of {', '.join(ARMOR_TIERS)}")
    out = []
    for part in parts:
        if part == "bow":
            out += [{"item": M + "bow", "count": 1}, {"item": M + "arrow", "count": 64}]
        elif part == "trident":
            out.append({"item": M + "trident", "count": 1,
                        "enchantments": {M + "loyalty": LOYALTY}})  # fmt: skip
        elif part in ("shield", "mace"):
            out.append({"item": M + part, "count": 1})
        elif part == "burst_mace":
            out.append(_enchanted("mace", **_E_MACE))
        elif part == "wind_charge":
            out.append({"item": M + part, "count": KIT_CHARGES})
        elif part == "armor":
            out += [{"item": f"{M}{armor}_{piece}", "count": 1} for piece in ARMOR]
        elif part == "food":
            out += [{"item": item, "count": n} for item, n in FOOD]
        elif part == "potions":
            out += [
                {"item": M + item, "count": 1, "potion": M + potion}
                for item, potion, n in POTIONS
                for _ in range(n)
            ]
        elif part != "fist":
            out.append({"item": f"{M}{tier}_{part}", "count": 1})
    return out


MAX_GROUP = 8  # mobs of one kind in a group cell


def _mob(mob: str) -> str:
    if not isinstance(mob, str) or not _NAME.fullmatch(mob):
        raise ValueError("mob must be an entity name such as zombie")
    return mob


def group(cell: str) -> list[str]:
    """The mobs of a matrix cell: ``zombie``, ``zombie*3``, ``zombie*2+skeleton``."""
    out = []
    for part in cell.split("+"):
        name, star, count = part.partition("*")
        count = count if star else "1"
        n = int(count) if re.fullmatch(r"\d", count) else 0
        if not 1 <= n <= MAX_GROUP:
            raise ValueError(f"a group is mob or mob*N (N 1..{MAX_GROUP}): {cell!r}")
        out += [_mob(name)] * n
    return out


# The mob ladder's staging (docs/design/MOB_LADDER_2026-12-18.md section 5). Every scene
# name is accepted on the command line; the host builds ``BUILT_SCENES`` and refuses
# the rest with "scene_not_built_yet" until the slice that needs one builds it.
SCENES = ("flat", "step-4", "pool", "alcove", "corridor", "lava-ring", "nether-flat",
          "fortress", "end-island", "end-city", "water-box", "pit",
          "warden-box", "end-fight")  # fmt: skip
BUILT_SCENES = (*SCENES[:6], "pit")
# mobs the bots fight by a boss plan: the body builds them in a boss scene (the
# play instance only) and an ordered attack carries ``boss: true``
BOSS_PLANNED = frozenset({"wither", "ender_dragon"})
# bosses fought in their own place: the scene takes each bot there, so each asks
BOSS_VISITED = frozenset({"ender_dragon"})
# a boss that is not in the world this long after its scene was asked for never came
BOSS_READY = 90.0
# the mob stands inside the ring with the bot, the lava at its back
SCENE_DISTANCE = {"lava-ring": 3}
DEFAULT_SCENE = "flat"
DIMENSIONS = ("overworld", "the_nether", "the_end")
TIMES = {"noon": DAY, "midnight": 18000}
WEATHERS = ("clear", "rain", "thunder")
# hard first: the owner always plays on hard, so every ladder cell is staged on it
DIFFICULTIES = ("hard", "normal")
DEFAULT_DIFFICULTY = DIFFICULTIES[0]
TACTICS = ("auto", "focus", "flank", "split")
TARGETED = ("focus", "flank")  # the tactics that name the mob
MAX_CREW = 8
# Mobs the guard never engages unprovoked: a trial against one is an ordered fight.
NEVER_ENGAGED = frozenset("warden guardian elder_guardian ender_dragon wither".split())
# the defence actions that spend an item
USE_ACTIONS = ("eat", "drink", "splash", "throw", "use")


def parse_crews(text: str) -> tuple[int, ...]:
    """``1,2,4,8`` as the operator writes it: each 1..8, none twice."""
    out = []
    for part in text.split(","):
        part = part.strip()
        if not re.fullmatch(r"\d", part) or not 1 <= int(part) <= MAX_CREW:
            raise ValueError(
                f"crew sizes are numbers 1..{MAX_CREW} joined by commas: {text!r}"
            )
        out.append(int(part))
    if len(set(out)) != len(out):
        raise ValueError(f"crew sizes must not repeat: {text!r}")
    return tuple(out)


@dataclasses.dataclass(frozen=True)
class Stage:
    """How a trial is staged beyond weapon and mob: the crew, its orders and the
    scene. ``bots`` names the crew's bots in order (the rest are ``trial<N>``)."""

    crew: int = 1
    tactic: str | None = None
    ordered: bool = False
    scene: str | None = None
    dimension: str = "overworld"
    time: str = "noon"
    weather: str | None = None
    difficulty: str = DEFAULT_DIFFICULTY
    bots: tuple[str, ...] = ()

    @property
    def scene_name(self) -> str:
        return self.scene or DEFAULT_SCENE

    def validate(self, mobs) -> None:
        """Raise ``ValueError`` (saying what is allowed) for a name the host would
        not know, or an ordinary trial of a mob only an order engages."""
        for label, value, allowed in (
            ("scene", self.scene_name, SCENES),
            ("dimension", self.dimension, DIMENSIONS),
            ("time", self.time, tuple(TIMES)),
            ("weather", self.weather or WEATHERS[0], WEATHERS),
            ("difficulty", self.difficulty or DIFFICULTIES[0], DIFFICULTIES),
            ("tactic", self.tactic or TACTICS[0], TACTICS),
        ):
            if value not in allowed:
                options = ", ".join(allowed)
                raise ValueError(f"{label} must be one of {options}: {value!r}")
        if not 1 <= self.crew <= MAX_CREW:
            raise ValueError(f"crew must be 1..{MAX_CREW}, got {self.crew}")
        cells = list(mobs)
        if self.ordered and len(cells) != 1:
            raise ValueError("--ordered fights one mob at a time: give one --mobs cell")
        for cell in cells:
            parts = group(cell)
            if self.ordered and len(parts) != 1:
                raise ValueError(f"--ordered fights one mob, not a group: {cell!r}")
            hunted = any(p in ANIMAL_DROPS for p in parts)
            if hunted and (self.ordered or self.crew > 1):
                raise ValueError(f"an animal is hunted by one bot, alone: {cell!r}")
            never = NEVER_ENGAGED.intersection(parts)
            if never and not self.ordered:
                names = ", ".join(sorted(never))
                raise ValueError(f"{names} is never engaged unprovoked: add --ordered")


def crew_names(stage: Stage, n: int) -> list[str]:
    """The ``n`` bots of a crew: the named ones first, then ``trial<position>``."""
    return [stage.bots[i] if i < len(stage.bots) else f"trial{i + 1}" for i in range(n)]


def scene(
    weapon: str,
    mob: str,
    *,
    tier: str = DEFAULT_TIER,
    armor: str | None = None,
    distance: int | None = None,
    time: int = DAY,
    stage: Stage | None = None,
) -> dict:
    """The trial op's request for one weapon against one mob or a group of them
    (``group``); each further mob of a group stands a block further off, so they
    come at the bot in a file rather than stacked in one cell. ``distance`` is the
    first one's, by default the scene's (SCENE_DISTANCE, else DISTANCE). ``stage``
    adds the ladder's scene, dimension, time of day, weather and difficulty; what it
    leaves at the default is not sent."""
    mobs = group(mob)
    if len(mobs) > 1 and any(m in ANIMAL_DROPS for m in mobs):
        raise ValueError(f"an animal is hunted alone: {mob!r}")
    if distance is None:
        distance = SCENE_DISTANCE.get(stage.scene if stage else None, DISTANCE)
    out = {
        "surface": True,
        "clear": CLEAR,
        # only the summoned mobs fight: run_matrix puts natural spawning back on
        "natural_spawns": "off",
        "clear_inventory": True,
        "heal": True,
        "time": time if stage is None else TIMES[stage.time],
        "give": [
            *kit(weapon, tier=tier, armor=armor),
            *(CLIMB_GEAR if "ender_dragon" in mobs else ()),
        ],
        # the kit's armor and shield go on before the summon: the session dresses
        # only an idle bot, and the summon sets the guard off at once
        "wear": True,
        # the trial op picks a cell about this far off, in sight and level with the bot
        "summon": [
            {"type": M + m, "distance": distance + i, "helmet": m in BURNS}
            for i, m in enumerate(mobs)
        ],
    }
    if stage is not None:
        for key, value, default in (
            ("scene", stage.scene, None),
            ("dimension", stage.dimension, "overworld"),
            ("weather", stage.weather, None),
            ("difficulty", stage.difficulty, None),
        ):
            if value != default:
                out[key] = value
    return out


def summarize(events: list[dict]) -> dict:
    """The defence a trial saw: its actions in order and the steps' totals."""
    actions, ends, failures = [], [], []
    totals = dict.fromkeys(STEP_SUMS, 0)
    steps, health, closest = 0, None, None
    lance: Counter = Counter()  # a spear charge's ticks per move, over its fights
    charge_log: list = []  # its first hits, fight by fight
    picks: Counter = Counter()  # fight steps per "target weapon style"
    kill_types: Counter = Counter()  # kills per mob type (an evoker's vexes apart)
    hurt: Counter = Counter()  # damage taken per source type, over the steps
    smash: Counter = Counter()  # mace smashes, their damage and the fall taken
    given_up: Counter = Counter()  # why a smash was not struck
    smash_log: list = []  # each launch: how high it rose, the fall at the blow
    pushes, push_log = 0, []  # wind charges thrown at mobs, and where each went
    killed_by = None
    left = None  # who was still around as the last defence ended, nearest first
    for event in events:
        data = event.get("data") or {}
        if event.get("type") == "defense":
            actions.append(data.get("action"))
        elif event.get("type") == "defense_end":
            left = data.get("left")
        elif event.get("type") == "defense_step":
            steps += 1
            for key in STEP_SUMS:
                value = data.get(key)
                if isinstance(value, (int, float)) and not isinstance(value, bool):
                    totals[key] += value
            if data.get("health") is not None:
                health = data["health"]
            near = data.get("closest")  # the nearest a fight let its target come
            if isinstance(near, (int, float)) and not isinstance(near, bool):
                closest = near if closest is None else min(closest, near)
            if data.get("end") is not None:
                ends.append(data["end"])
            if data.get("ok") is False:
                failures.append(f"{data.get('action')}: {data.get('reason')}")
            if isinstance(data.get("lance"), dict):
                lance.update({k: v for k, v in data["lance"].items() if _number(v)})
            if isinstance(data.get("charge_log"), list):
                charge_log += data["charge_log"][:CHARGE_LOG]
            if data.get("action") == "fight" and data.get("weapon") is not None:
                pick = (data.get("target_type"), data["weapon"], data.get("style"))
                picks[" ".join(_bare(p) for p in pick)] += 1
            kill_types.update(_typed_kills(data))
            if isinstance(data.get("hurt_by"), dict):
                hurt.update(
                    {_bare(k): v for k, v in data["hurt_by"].items() if _number(v)}
                )
            smash.update({k: data[k] for k in SMASH_SUMS if _number(data.get(k))})
            if isinstance(data.get("smash_log"), list):
                smash_log += data["smash_log"]
            if _number(data.get("pushes")):
                pushes += data["pushes"]
            if isinstance(data.get("push_log"), list):
                push_log += data["push_log"]
            if data.get("smash_given_up"):
                given_up[data["smash_given_up"]] += 1
            if data.get("killed_by") is not None:
                killed_by = _bare(data["killed_by"])
    out = {
        "actions": actions,
        "steps": steps,
        **totals,
        "closest": closest,
        "health": health,
        "ends": ends,
        "failures": failures,
    }
    if lance:
        out["lance"] = dict(sorted(lance.items()))
        out["charge_log"] = charge_log[: 2 * CHARGE_LOG]
    out.update({k: round(v, 1) for k, v in smash.items() if v})
    if given_up:
        out["smash_given_up"] = dict(sorted(given_up.items()))
    if smash_log:
        out["smash_log"] = smash_log
    if pushes:
        out["pushes"], out["push_log"] = pushes, push_log
    if picks:
        out["picks"] = dict(sorted(picks.items()))
    if kill_types:
        out["kill_types"] = dict(sorted(kill_types.items()))
    if hurt:
        out["hurt_by"] = {k: round(v, 1) for k, v in sorted(hurt.items())}
    if killed_by is not None:
        out["killed_by"] = killed_by
    if left:
        out["left"] = left
    return out


def _bare(name) -> str:
    """A type or item id without its namespace (``?`` when unknown)."""
    return "?" if name is None else str(name).removeprefix(M)


def _typed_kills(data: dict) -> Counter:
    """A step's kills by bare mob type (the body's ``kill_types``)."""
    types = data.get("kill_types")
    if not isinstance(types, dict):
        return Counter()
    return Counter({_bare(k): int(v) for k, v in types.items() if _number(v)})


def _kills_of(mob: str, result: dict) -> int:
    """How many of ``mob`` a job killed. A crystal or a bystander is a kill too, so
    the total only stands in for a result that names no types."""
    types = _typed_kills(result)
    return types[_bare(mob)] if types else result.get("kills") or 0


def _stop(client) -> None:
    """A trial past its time leaves nothing running into the next."""
    try:
        client.call("stop", {}, source="api")
    except Exception:  # noqa: BLE001 - the next scene clears what is left anyway
        pass


def _wait(client, job_id: str, deadline: float, clock):
    """The job once it is done, None when it vanished, or "timeout" (stopped)."""
    while True:
        left = deadline - clock()
        job = client.wait_job(job_id, min(JOB_WAIT, max(left, 0)))
        if job is None or job.get("state") in DONE:
            return job
        if clock() >= deadline:
            _stop(client)
            return "timeout"


def _position(client):
    reply = client.call("status", {}, source="api")
    state = reply.get("result") if reply.get("ok") else None
    where = state.get("position") if isinstance(state, dict) else None
    return where if isinstance(where, (list, tuple)) and len(where) == 3 else None


def parse_arena(text: str) -> tuple[int, int, int]:
    """``X,Y,Z`` (whole blocks) as the operator writes it on the command line."""
    parts = [p.strip() for p in text.split(",")]
    if len(parts) != 3 or not all(re.fullmatch(r"-?\d+", p) for p in parts):
        raise ValueError(f"arena must be X,Y,Z in whole blocks, got {text!r}")
    return tuple(int(p) for p in parts)


def locate(client) -> tuple[int, int, int] | None:
    """The block the bot stands in (the default arena), or None when unknown. A bot the
    last dragon fight left in the End goes back to the overworld first."""
    client.trial({"scene": "none"})
    where = _position(client)
    return None if where is None else tuple(math.floor(v) for v in where)


def home(client, arena, clock=time.monotonic) -> dict:
    """Walk a bot that drifted off the arena back to it (``goto``). Returns how far
    across it was and the end: "there", the job's state, "timeout", "refused",
    "lost_job" or "unknown" (no position)."""
    where = _position(client)
    if where is None:
        return {"from": None, "end": "unknown"}
    away = math.hypot(where[0] - (arena[0] + 0.5), where[2] - (arena[2] + 0.5))
    if away <= ARENA_SLACK and abs(where[1] - arena[1]) <= ARENA_RISE:
        return {"from": away, "end": "there"}
    head = {"from": away, **_cleanup(client)}
    # a boss blasts the ground away: put back, there is a floor to walk home on
    client.trial({"scene": "none"})
    # queued: it waits for a body the scene op just moved between worlds, which refuses
    # a job until it is ready again
    goal = {**dict(zip("xyz", arena, strict=True)), "when": "next"}
    reply = client.call("goto", goal, source="api")
    if not reply.get("ok"):
        return {**head, "end": "refused", "error": reply.get("error")}
    job = _wait(client, reply["result"]["job"]["id"], clock() + ARENA_WAIT, clock)
    if job == "timeout":
        return {**head, "end": "timeout"}
    if job is None:
        return {**head, "end": "lost_job"}
    out = {**head, "end": job["state"]}
    if job.get("error"):
        out["error"] = job["error"]
    return out


def _unreached(back: dict | None) -> str | None:
    """Why a bot is not at the arena after ``home``, or None: a fight held anywhere
    else is on ground the scene never built, so it measures nothing."""
    if back is None or back["end"] in ("there", "succeeded", "unknown"):
        return None
    return str(back.get("error") or back["end"])


def _cleanup(client) -> dict:
    """Clear every trial mob still about: {"cleared": n}, or the refusal."""
    reply = client.trial({"clear": CLEANUP})
    if not reply.get("ok"):
        return {"error": reply.get("error")}
    return {"cleared": (reply.get("result") or {}).get("cleared", 0)}


def _hunt(client, mob: str, started: float, timeout: float, clock) -> dict:
    item = M + ANIMAL_DROPS[mob]
    reply = client.call("gather", {"item": item, "count": 1}, source="api")
    if not reply.get("ok"):
        return {"end": "refused", "killed": False, "error": reply.get("error")}
    job = _wait(client, reply["result"]["job"]["id"], started + timeout, clock)
    if job == "timeout":
        return {"end": "timeout", "killed": False, "seconds": clock() - started}
    if job is None:
        return {"end": "lost_job", "killed": False}
    begun, finished = job.get("started_at"), job.get("finished_at")
    seconds = (
        finished - begun
        if isinstance(begun, (int, float)) and isinstance(finished, (int, float))
        else clock() - started
    )
    return {
        "end": job["state"],
        "killed": job["state"] == "succeeded",
        "seconds": seconds,
        "job": {k: job.get(k) for k in ("state", "result", "error")},
    }


def _quiet(state: dict) -> tuple[bool, float]:
    """Whether the bot is idle with its guard awake and its body in the world (not
    respawning after a lost fight), and how long a rest has left. The body's state
    is its last published snapshot, still "ready" while it lies dead: the session's
    state turns at the death."""
    defense = state.get("defense") or {}
    resting = defense.get("resting") or 0.0
    away = (
        state.get("body_state", "ready") != "ready"
        or state.get("session", "ready") != "ready"
    )
    busy = bool(state.get("job") or state.get("queue") or defense.get("active") or away)
    return not busy and resting <= 0, resting


def settle(client, clock=time.monotonic) -> tuple[bool, float]:
    """Wait for an idle bot whose guard is awake, so a trial never inherits the
    last one's job, fight or rest. A bot still busy after ``SETTLE`` seconds is
    stopped once and given ``SETTLE`` more. Returns (settled, seconds)."""
    start = clock()
    deadline, stopped = start + SETTLE, False
    after = int(client.events(0, wait=0).get("latest", 0))
    while True:
        reply = client.call("status", {}, source="api")
        state = reply.get("result") if reply.get("ok") else None
        quiet, resting = _quiet(state) if isinstance(state, dict) else (False, 0.0)
        now = clock()
        if quiet:
            return True, now - start
        if now >= deadline:
            if stopped:
                return False, now - start
            _stop(client)
            deadline, stopped = now + SETTLE, True
            continue
        wait = min(POLL, deadline - now)
        if resting > 0 and state.get("job") is None and not state.get("queue"):
            wait = min(wait, resting)
        # a job or a fight ending is an event: the long-poll wakes for it
        after = int(client.events(after, wait=wait).get("latest", after))


def _all_down(need: Counter, got: Counter, untyped: int) -> bool:
    """Whether every mob of the scene is killed: each type's count, kills of other
    types (an evoker's vexes, a stray) aside; kills a body reported without their
    types stand in for any kind still short."""
    short = sum(max(0, n - got[kind]) for kind, n in need.items())
    return untyped >= short


def _defend(
    client, after: int, started: float, timeout: float, clock, need: Counter
) -> dict:
    """Follow the defence this trial set off until every mob of the scene is
    killed (``need``: count by bare type), a death or stop, or an end the guard
    does not take up again within ``GRACE`` (a sniper's target walking back into
    sight is the same fight, not a new trial). ``seconds`` is the time to the last
    kill, ``first_kill`` to the first."""
    deadline = started + timeout
    seen: list[dict] = []
    begun, ended, ended_at, killed_at = False, None, None, None
    got, untyped, first = Counter(), 0, None
    while killed_at is None and ended not in FINAL:
        now = clock()
        limit = deadline if ended is None else min(deadline, ended_at + GRACE)
        if now >= limit:
            break
        batch = client.events(after, wait=min(POLL, limit - now))
        for event in batch.get("events", ()):
            after = max(after, event.get("seq", after))
            kind, data = event.get("type"), event.get("data") or {}
            if kind == "defense":
                begun, ended = True, None
            elif not begun:
                continue  # the tail of a defence from before this trial
            seen.append(event)
            if kind == "defense_step" and (data.get("kills") or 0) > 0:
                typed = _typed_kills(data)
                got.update(typed)
                untyped += max(0, int(data["kills"]) - sum(typed.values()))
                first = clock() if first is None else first
                if _all_down(need, got, untyped):
                    killed_at = clock()
                    break
            if kind == "defense_end":
                ended, ended_at = data.get("end"), clock()
                if ended in FINAL:
                    break
    if killed_at is not None:
        end, at = "killed", killed_at
    elif ended is not None:
        end, at = f"defense_{ended}", ended_at
    else:
        end, at = "timeout", clock()
        _stop(client)
    return {"end": end, "killed": end == "killed", "seconds": at - started,
            "first_kill": None if first is None else first - started,
            **summarize(seen)}  # fmt: skip


class _Bot:
    """One bot of a fleet host: the client calls ``settle``, ``home`` and ``_wait``
    make, sent to that bot."""

    def __init__(self, client, name: str):
        self.client, self.name = client, name

    def call(self, intent, args=None, key=None, source="mcp"):
        return self.client.call(intent, args, key=key, source=source, bot=self.name)

    def trial(self, spec):
        return self.client.trial(spec, bot=self.name)

    def events(self, after=0, wait=0.0):
        return self.client.events(after, wait=wait, bot=self.name)

    def wait_job(self, job_id, wait=0.0):
        return self.client.wait_job(job_id, wait, bot=self.name)


def _stop_all(client) -> None:
    """Stop every bot of the host (a crew trial past its time)."""
    try:
        client.call("stop", {}, source="api", bot="all")
    except Exception:  # noqa: BLE001 - the next scene clears what is left anyway
        pass


def fail_reason(row: dict) -> str | None:
    """Why a trial did not kill: the reason the row names, the scene's refusal, the
    first failed step, or how it ended. None for a kill."""
    if row.get("killed"):
        return None
    if row.get("fail_reason"):
        return row["fail_reason"]
    if row.get("error"):
        return row["error"]
    failures = row.get("failures")
    if failures:
        return failures[0]
    return str(row.get("end"))


def _items_used(summary: dict) -> int:
    return sum(1 for a in summary["actions"] if a in USE_ACTIONS)


def _bot_row(name: str, summary: dict, died: bool) -> dict:
    hurt = summary.get("hurt_by") or {}
    return {
        "name": name, "role": None, "died": died, "health_end": summary["health"],
        "damage_taken": round(sum(hurt.values()), 1), "hits": summary["hits"],
        "items_used": _items_used(summary),
    }  # fmt: skip


def _defend_crew(client, names, after, started, timeout, clock, need) -> dict:
    """Follow the defences a crew trial set off, on the fleet's event stream, until
    every mob is killed (``need``: count by bare type), every bot that fought is
    dead or stopped, the bots that fought have all ended and the guard has not taken
    up again within ``GRACE``, or the timeout. Returns the end and each bot's events."""
    deadline = started + timeout
    seen: dict[str, list[dict]] = {n: [] for n in names}
    begun: set[str] = set()
    ended: dict[str, str | None] = {}  # None while a bot fights
    dead: set[str] = set()
    last_end = last_kind = None
    got, untyped = Counter(), 0
    engaged_at = killed_at = first = None
    while killed_at is None:
        now = clock()
        fighting = [n for n in begun if ended.get(n) is None]
        if begun and all(n in dead or ended.get(n) == "stopped" for n in begun):
            break  # every bot that fought is dead or stopped
        limit = deadline
        if begun and not fighting:
            limit = min(deadline, last_end + GRACE)
        if now >= limit:
            break
        batch = client.events(after, wait=min(POLL, limit - now), bot="all")
        for event in batch.get("events", ()):
            after = max(after, event.get("seq", after))
            who = event.get("bot")
            who = who if who in seen else event.get("bot_name")
            if who not in seen:
                continue
            kind, data = event.get("type"), event.get("data") or {}
            if kind == "defense":
                begun.add(who)
                ended[who] = None
                engaged_at = clock() if engaged_at is None else engaged_at
            elif who not in begun:
                continue  # the tail of a defence from before this trial
            seen[who].append(event)
            if kind == "defense_step" and (data.get("kills") or 0) > 0:
                typed = _typed_kills(data)
                got.update(typed)
                untyped += max(0, int(data["kills"]) - sum(typed.values()))
                first = clock() if first is None else first
                if _all_down(need, got, untyped):
                    killed_at = clock()
                    break
            if kind == "defense_step" and data.get("killed_by") is not None:
                dead.add(who)
            if kind == "defense_end":
                last_kind, last_end = data.get("end"), clock()
                ended[who] = last_kind
                if last_kind == "died":
                    dead.add(who)
    still_fighting = any(ended.get(n) is None for n in begun)
    if killed_at is not None:
        end, at = "killed", killed_at
    elif begun and not still_fighting:
        every_death = all(n in dead for n in begun)
        end, at = "defense_died" if every_death else f"defense_{last_kind}", last_end
    else:  # nothing began, or the bots that fought are still at it: past the time
        end, at = "timeout", clock()
        _stop_all(client)
    return {"end": end, "killed": end == "killed", "seconds": at - started,
            "ttk_s": None if killed_at is None else killed_at - (engaged_at or started),
            "first_kill": None if first is None else first - started,
            "events": seen, "dead": dead}  # fmt: skip


def _order(client, bots, mob: str, started: float, timeout: float, clock) -> dict:
    """An ordered fight: each bot is told to ``attack`` the mob, and the jobs are
    followed to their ends. ``jobs`` holds each bot's finished job (None: lost, or
    never awaited). A kill is a job that succeeded with a kill; a bot's death shows
    as its job failing with "died"."""
    ids = []
    for bot in bots:
        args = {"mob": mob, **({"boss": True} if mob in BOSS_PLANNED else {})}
        reply = bot.call("attack", args, source="api")
        if not reply.get("ok"):
            return {"end": "refused", "killed": False, "jobs": [],
                    "error": reply.get("error")}  # fmt: skip
        ids.append(reply["result"]["job"]["id"])
    jobs, end = [None] * len(bots), None
    for i, (bot, job_id) in enumerate(zip(bots, ids, strict=True)):
        job = _wait(bot, job_id, started + timeout, clock)
        if job == "timeout":
            _stop_all(client)
            end = "timeout"
            # a stopped job still carries its totals: read them once it has settled
            for k in range(i, len(bots)):
                jobs[k] = bots[k].wait_job(ids[k], STOP_WAIT)
            break
        jobs[i] = job
    results = [j.get("result") or {} if isinstance(j, dict) else {} for j in jobs]
    kills = sum(_kills_of(mob, r) for r in results)
    failed = next(
        (j for j in jobs if isinstance(j, dict) and j.get("state") != "succeeded"), None
    )
    if end is None:
        if kills:
            end = "killed"
        elif any(j is None for j in jobs):
            end = "lost_job"
        else:
            end = "failed" if failed is not None else "no_kill"
    return {"end": end, "killed": end == "killed", "seconds": clock() - started,
            "jobs": jobs, "results": results,
            "error": None if failed is None or end == "timeout"
            else failed.get("error")}  # fmt: skip


def _boss_ready(bot, mob: str, clock) -> dict:
    """Ask for the boss scene until it says the boss is in the world, and return that
    reply. The first ask builds the scene or takes the bot to it; later ones report how
    far it is. A scene that reports no ``ready`` was built at once."""
    deadline = clock() + BOSS_READY
    while True:
        reply = bot.trial({"boss": f"minecraft:{mob}"})
        result = reply.get("result") or {}
        if not reply.get("ok") or result.get("ready", True):
            return reply
        if clock() >= deadline:
            step = result.get("step")
            return {"ok": False, "result": result,
                    "error": f"boss_not_ready: {mob} still at step {step!r} "
                             f"after {BOSS_READY:.0f} s"}  # fmt: skip
        after = int(bot.events(0, wait=0).get("latest", 0))
        bot.events(after, wait=POLL)


def run_crew(
    client,
    weapon: str,
    mob: str,
    timeout: float,
    clock=time.monotonic,
    arena=None,
    gear: dict | None = None,
    stage: Stage | None = None,
) -> dict:
    """A trial fought by a crew of ``stage.crew`` bots of one fleet host: each is
    settled and brought to the arena, the crew is made a team with its directive
    (``stage.tactic``; focus on the mob for a crew of two or more), the kit goes on
    every bot, the lead's scene summons the mob last, and the crew's fight is
    measured. An ordered stage sends each bot ``attack`` at the mob instead."""
    stage = stage or Stage()
    names = crew_names(stage, stage.crew)
    bots = [_Bot(client, n) for n in names]
    spec = scene(weapon, mob, stage=stage, **(gear or {}))
    head = {"weapon": weapon, "mob": mob, "crew": len(bots), "scene": stage.scene_name,
            "dimension": stage.dimension, "difficulty": stage.difficulty,
            "weather": stage.weather, "ordered": stage.ordered}  # fmt: skip

    def refused(error, end="scene_refused"):
        row = {**head, "end": end, "killed": False, "error": error, "bots": [],
               "deaths": 0, "ttk_s": None, "boss_phases": []}  # fmt: skip
        return {**row, "fail_reason": fail_reason(row)}

    settled, waited, back, lost = True, 0.0, None, None
    for i, bot in enumerate(bots):
        ok, seconds = settle(bot, clock)
        settled, waited = settled and ok, waited + seconds
        if arena is not None:
            there = home(bot, arena, clock)
            if i == 0:
                back = there
            why = _unreached(there)
            if why and lost is None:
                lost = f"arena_unreached: {bot.name}: {why}"
            if there["end"] != "there" and there["from"] is not None:
                ok, more = settle(bot, clock)  # the walk may have woken the guard
                settled, waited = settled and ok, waited + more
    head.update(settled=settled, settle=waited)
    if back is not None:
        head["arena"] = back
    if lost:
        return refused(lost, "arena_unreached")
    cell = group(mob)[0]
    mode = stage.tactic or ("focus" if len(bots) > 1 and not stage.ordered else None)
    if len(bots) > 1:
        reply = client.set_teams({"trial": names})
        if not reply.get("ok"):
            return refused(reply.get("error"), "team_refused")
    after = int(client.events(0, wait=0, bot="all").get("latest", 0))
    started = clock()
    reply = None
    boss = stage.ordered and mob in BOSS_PLANNED
    for bot in [*bots[1:], bots[0]]:  # the lead summons last: nothing fights unkitted
        # a boss is built by the boss_scene op, never by the trial's summon
        bare = bot is not bots[0] or boss
        reply = bot.trial({**spec, "summon": []} if bare else spec)
        if not reply.get("ok"):
            return refused(reply.get("error"))
    if boss:
        visitors = [*bots[1:], bots[0]] if mob in BOSS_VISITED else bots[:1]
        for bot in visitors:
            reply = _boss_ready(bot, mob, clock)
            if not reply.get("ok"):
                return refused(reply.get("error"))
        started = clock()  # waiting for the boss is not fighting it
    if mode is not None and not stage.ordered:
        # a directive that names the mob is posted once the mob is in the world: the
        # lead's summon reply is its arrival (the host adds the entity before replying)
        args = {"mode": mode, **({"target": cell} if mode in TARGETED else {})}
        for bot in bots:
            tactic = bot.call("tactic", args, source="api")
            if not tactic.get("ok"):
                out = refused(tactic.get("error"), "tactic_refused")
                out["cleanup"] = _cleanup(client)  # the mob is already there
                _stop_all(client)
                return out
    head["scene_result"] = reply.get("result")
    head["armor"] = ((head["scene_result"] or {}).get("wear") or {}).get("armor")
    if mob in ANIMAL_DROPS:
        row = {**head, **_hunt(bots[0], mob, started, timeout, clock)}
        row.update(bots=[], deaths=0, boss_phases=[],
                   ttk_s=row.get("seconds") if row["killed"] else None)  # fmt: skip
        return {**row, "fail_reason": fail_reason(row)}
    if stage.ordered:
        return _ordered_row(client, bots, head, cell, started, timeout, clock)
    need = Counter(group(mob))
    out = _defend_crew(client, names, after, started, timeout, clock, need)
    summaries = {n: summarize(out["events"][n]) for n in names}
    rows = [_bot_row(n, summaries[n], n in out["dead"]) for n in names]
    total = summarize([e for n in names for e in out["events"][n]])
    healths = [r["health_end"] for r in rows if r["health_end"] is not None]
    row = {
        **head,
        "end": out["end"], "killed": out["killed"], "seconds": out["seconds"],
        "ttk_s": out["ttk_s"], "first_kill": out["first_kill"], **total,
        "health": min(healths) if healths else None, "bots": rows,
        "deaths": sum(1 for r in rows if r["died"]),
        "damage_taken": round(sum(r["damage_taken"] for r in rows), 1),
        "boss_phases": [],
    }  # fmt: skip
    if not row["killed"]:
        row["cleanup"] = _cleanup(client)
    return {**row, "fail_reason": fail_reason(row)}


def _ordered_row(client, bots, head, cell, started, timeout, clock) -> dict:
    """The row of an ordered fight (``_order``): the totals of the bots' jobs."""
    out = _order(client, bots, cell, started, timeout, clock)
    base = {**head, "bots": [], "deaths": 0, "ttk_s": None, "boss_phases": []}
    if out["end"] == "refused":
        row = {**base, "end": "scene_refused", "killed": False, "error": out["error"]}
        return {**row, "fail_reason": fail_reason(row)}
    rows = [
        {"name": bot.name, "role": None,
         # a winner that dies of its wounds has a job that succeeded: the result tells
         "died": bool(result.get("died"))
         or "died" in str((job or {}).get("error") or "").lower(),
         "health_end": result.get("health_end"),
         "damage_taken": round(result.get("damage_taken") or 0.0, 1),
         "damage_dealt": round(result.get("damage") or 0.0, 1),
         "fights": result.get("fights") or 0,
         "hits": result.get("hits") or 0, "items_used": 0}
        for bot, job, result in zip(bots, out["jobs"], out["results"], strict=True)
    ]  # fmt: skip
    sums = {k: sum(r.get(k) or 0 for r in out["results"])
            for k in ("kills", "hits", "crits", "shots")}  # fmt: skip
    healths = [r["health_end"] for r in rows if r["health_end"] is not None]
    row = {
        **base, "end": out["end"], "killed": out["killed"], "seconds": out["seconds"],
        "ttk_s": out["seconds"] if out["killed"] else None, **sums, "bots": rows,
        "deaths": sum(1 for r in rows if r["died"]), "fail_reason": out["error"],
        "health": min(healths) if healths else None,
        "damage_taken": round(sum(r["damage_taken"] for r in rows), 1),
        "damage_dealt": round(sum(r["damage_dealt"] for r in rows), 1),
        "jobs": out["jobs"],
    }  # fmt: skip
    kill_types = sum((_typed_kills(r) for r in out["results"]), Counter())
    if kill_types:
        row["kill_types"] = dict(sorted(kill_types.items()))
    if not row["killed"]:
        row["cleanup"] = _cleanup(client)
    row["fail_reason"] = fail_reason(row)
    return row


def run_one(
    client,
    weapon: str,
    mob: str,
    timeout: float,
    clock=time.monotonic,
    arena=None,
    gear: dict | None = None,
    stage: Stage | None = None,
) -> dict:
    """Wait for a quiet bot, bring it back to the arena (when one is given), set
    the scene, let the bot act, and measure it. ``gear``: the kit's materials
    (``{"tier": ..., "armor": ...}``, as ``scene`` takes them). A ``stage`` with a
    crew, named bots or an order is fought by ``run_crew``."""
    if stage is not None and (stage.crew > 1 or stage.ordered or stage.bots):
        return run_crew(client, weapon, mob, timeout, clock, arena, gear, stage)
    spec = scene(weapon, mob, stage=stage, **(gear or {}))
    settled, waited = settle(client, clock)
    back = None
    if arena is not None:
        back = home(client, arena, clock)
        if back["end"] != "there" and back["from"] is not None:
            settled, more = settle(client, clock)  # the walk may have woken the guard
            waited += more
    head = {"weapon": weapon, "mob": mob, "settled": settled, "settle": waited}
    if back is not None:
        head["arena"] = back
    why = _unreached(back)
    if why:
        return {**head, "end": "arena_unreached", "killed": False,
                "error": f"arena_unreached: {why}"}  # fmt: skip
    after = int(client.events(0, wait=0).get("latest", 0))
    started = clock()
    reply = client.trial(spec)
    if not reply.get("ok"):
        return {**head, "end": "scene_refused", "killed": False,
                "error": reply.get("error")}  # fmt: skip
    head["scene"] = reply.get("result")
    head["armor"] = ((head["scene"] or {}).get("wear") or {}).get("armor")
    if mob in ANIMAL_DROPS:
        return {**head, **_hunt(client, mob, started, timeout, clock)}
    need = Counter(group(mob))
    row = {**head, **_defend(client, after, started, timeout, clock, need)}
    if not row["killed"]:
        row["cleanup"] = _cleanup(client)
    return row


def cell_name(weapon, mob, crew=1) -> str:
    """A matrix cell's name in the summary: ``weapon/mob``, and ``|crew=N`` past one."""
    return f"{weapon}/{mob}" + (f"|crew={crew}" if crew != 1 else "")


def _stamp(row: dict, crew: int, stage: Stage | None) -> dict:
    """A row with the ladder's fields filled in where the run left them out (a
    legacy single-bot trial has no crew, scene or reason)."""
    if stage is None:
        return row
    out = {"crew": crew, **row}
    out["fail_reason"] = fail_reason(out)
    if not isinstance(out.get("scene"), str):  # a legacy row keeps the host's reply
        if out.get("scene") is not None:
            out["scene_result"] = out["scene"]
        out["scene"] = stage.scene_name
    out.setdefault("dimension", stage.dimension)
    out.setdefault("difficulty", stage.difficulty)
    out.setdefault("weather", stage.weather)
    out.setdefault("ordered", stage.ordered)
    return out


def _ensure_bots(client, names) -> list[str]:
    """Put in the bots of ``names`` the host lacks; the names added. A refusal (the
    host's bot cap) stops the run with the host's reason."""
    present = {b.get("id") for b in client.bots()}
    added = []
    for name in names:
        if name in present:
            continue
        reply = client.add_bot(name)
        if not reply.get("ok"):
            raise RuntimeError(f"cannot add bot {name}: {reply.get('error')}")
        added.append(name)
    return added


def _clear_weather(client, stage: Stage | None) -> None:
    """Put the weather back to clear after a cell that staged rain or thunder (the
    host holds a staged weather for the whole cell, as an operator's command would)."""
    if stage is None or stage.weather in (None, "clear"):
        return
    try:
        client.trial({"weather": "clear"})
    except Exception:  # noqa: BLE001 - the next cell's staging sets its own weather
        pass


def _restore_spawns(client) -> None:
    """Put natural spawning back on after a run (every trial turns it off)."""
    try:
        client.trial({"natural_spawns": "on"})
    except Exception as exc:  # noqa: BLE001 - said, since the world keeps the rule
        print(f"natural spawning was not put back on: {exc}", file=sys.stderr)


def _release(client, added, staged: bool) -> None:
    """Take out the bots the run added; put back the scene and the ground dug."""
    for name in added:
        try:
            client.remove_bot(name)
        except Exception:  # noqa: BLE001 - the rest still leave
            pass
    try:
        client.trial({"scene": "none"})
    except Exception:  # noqa: BLE001 - the next trial restores it at its start
        pass
    if staged:
        try:  # a boss that outlived its row would kill every bot that respawns
            client.trial({"clear": CLEANUP})
        except Exception:  # noqa: BLE001 - the next boss scene clears again
            pass


def run_matrix(
    client,
    weapons,
    mobs,
    *,
    out_dir: Path | str,
    timeout: float,
    clock=time.monotonic,
    run_one=run_one,
    echo=None,
    arena=None,
    repeat: int = 1,
    baseline: dict | None = None,
    gear: dict | None = None,
    stage: Stage | None = None,
    crews=None,
    ladder: Path | str | None = None,
    sha: str | None = None,
    stop_after_identical: int | None = None,
) -> Path:
    """Every weapon against every mob (or group), ``repeat`` times round the whole
    matrix (so drift over the run spreads over every cell), each on ``arena`` when
    given. The file is rewritten after each trial, with the per-cell ``summary``
    and the ``regressions`` against a ``baseline`` summary, so a stopped run keeps
    what it measured.

    ``stage`` stages the trials (``Stage``). ``crews`` (e.g. ``(1, 2, 4, 8)``) runs
    each cell with each crew size on named bots, adding the bots the host lacks
    (and taking those out again). A cell (weapon, mob, crew) that fails the same
    way ``stop_after_identical`` times running is ended with that reason. With a
    ``ladder`` file, the run is merged into it at the end (``combat_ladder``)."""
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
    path = out_dir / f"{stamp}.json"
    if crews is not None:
        stage = stage or Stage()
    record = {"started": stamp, "timeout": timeout, "repeat": repeat,
              "arena": list(arena) if arena is not None else None,
              "gear": gear, "summary": {}, "regressions": [],
              "stage": None if stage is None else dataclasses.asdict(stage),
              "crews": None if crews is None else list(crews),
              "ladder": None if ladder is None else str(ladder),
              "ladder_regressions": [], "trials": []}  # fmt: skip
    plan = [None] if crews is None else list(crews)  # a crew size per cell, or none
    added = []
    streak: dict[tuple, tuple[tuple, int]] = {}  # cell -> (how it failed, times)
    stopped: set[tuple] = set()
    weathered = False
    try:
        if crews is not None:
            wanted = dict.fromkeys(n for c in crews for n in crew_names(stage, c))
            added = _ensure_bots(client, wanted)
        for n in range(1, repeat + 1):
            for weapon in weapons:
                for mob in mobs:
                    for size in plan:
                        crew = size or (stage.crew if stage else 1)
                        cell = (weapon, mob, crew)
                        if cell in stopped:
                            continue
                        kw = {} if stage is None else {"stage": stage}
                        if size is not None:  # named bots, even for a crew of one
                            names = tuple(crew_names(stage, size))
                            kw["stage"] = dataclasses.replace(
                                stage, crew=size, bots=names
                            )
                        weathered = True  # a cell in flight may have staged weather
                        row = _stamp(
                            run_one(client, weapon, mob, timeout, clock,
                                    arena=arena, gear=gear, **kw),
                            crew, stage)  # fmt: skip
                        row["repeat"] = n
                        _clear_weather(client, stage)
                        weathered = False
                        _track(row, cell, streak, stopped, stop_after_identical, echo)
                        record["trials"].append(row)
                        record["summary"] = summary(record["trials"])
                        if baseline is not None:
                            record["regressions"] = compare(record["summary"], baseline)
                        path.write_text(json.dumps(record, indent=2), encoding="utf-8")
                        if echo is not None:
                            echo(table([row], header=len(record["trials"]) == 1))
    finally:
        if weathered:  # a run stopped mid-cell leaves no weather behind
            _clear_weather(client, stage)
        _restore_spawns(client)
        _release(client, added, stage is not None and stage.scene is not None)
    if ladder is not None:
        from mclab import combat_ladder

        merged = combat_ladder.load(ladder)
        record["ladder_regressions"] = combat_ladder.merge(
            merged, record["trials"], trials_file=str(path), sha=sha
        )
        combat_ladder.save(ladder, merged)
        path.write_text(json.dumps(record, indent=2), encoding="utf-8")
    return path


def _track(row, cell, streak, stopped, limit, echo) -> None:
    """Count how a cell has failed running; at ``limit`` identical failures end the
    cell (``stopped``) with that reason on the row and a loud line."""
    if not limit or row.get("killed"):
        streak.pop(cell, None)
        return
    how = (str(row.get("end")), fail_reason(row))
    last, times = streak.get(cell, (None, 0))
    times = times + 1 if last == how else 1
    streak[cell] = (how, times)
    if times >= limit:
        stopped.add(cell)
        row["stopped_identical"] = f"{how[0]}: {how[1]}"
        if echo is not None:
            echo(f"STOP {cell_name(*cell)} failed {times} times running the same way: "
                 f"{row['stopped_identical']}")  # fmt: skip


# --- measuring the wind-charge self-launch (COMBAT_ABILITIES §3.2) -------------------
# The mace opens a fight from the top of a wind-charge launch. How high each way of
# launching lifts the body, and how long the charge's cooldown lasts, is not known:
# knowledge/measured/wind_lift-26.4.1.json holds estimates until this fills it from live
# throws (the body's ``wind_lift`` op, one launch per call, through the trial route).
WIND_METHODS = ("stand", "jump", "sprint_jump")  # mcb-core route WindLift.Method keys
WIND_TIMINGS = tuple(range(-3, 5))  # ticks from the jump to the throw, both ways
WIND_CHARGES = 4  # given before each sample, so a spent charge never ends the run
WIND_FIELDS = ("peak", "cooldown_ticks", "air_ticks", "health_lost")


def wind_scene(method: str, throw_after_jump: int | None = None) -> dict:
    """The trial op's request for one measured launch: a bare surface, healed, with
    wind charges only. ``measure`` makes the host run the body's ``wind_lift`` op after
    the scene (no mob, so the guard never takes the body from it).
    ``throw_after_jump`` asks for another timing than the body's own."""
    if method not in WIND_METHODS:
        raise ValueError(f"method must be one of {', '.join(WIND_METHODS)}")
    scene = {
        "surface": True,
        "clear": CLEAR,
        "clear_inventory": True,
        "heal": True,
        "time": DAY,
        "give": [{"item": M + "wind_charge", "count": WIND_CHARGES}],
        "measure": "wind_lift",
        "method": method,
    }
    if throw_after_jump is not None:
        scene["throw_after_jump"] = throw_after_jump
    return scene


def measure_one(
    client, method: str, clock=time.monotonic, throw_after_jump: int | None = None
) -> dict:
    """One launch: wait for a quiet bot, set the scene, read the body's measurement.
    ``{"method", "ok": True, peak, cooldown_ticks, air_ticks, health_lost}`` or
    ``{"method", "ok": False, "error"}``."""
    spec = wind_scene(method, throw_after_jump)
    settle(client, clock)
    reply = client.trial(spec)
    if not reply.get("ok"):
        return {"method": method, "ok": False, "error": reply.get("error")}
    lift = (reply.get("result") or {}).get("lift") or {}
    row = {k: lift.get(k) for k in WIND_FIELDS}
    if not _number(row["peak"]) or not _number(row["cooldown_ticks"]):
        return {"method": method, "ok": False, "error": f"no measurement: {lift!r}"}
    return {"method": method, "ok": True, **row}


def lift_table(samples: list[dict], base: dict) -> dict:
    """The wind-lift table from the good ``samples``: per method the median peak (a
    method with none keeps ``base``'s estimate), the median cooldown over every
    sample, and the spread of each, kept for the audit. ``measured`` is true only
    when every method has a sample."""
    good = [s for s in samples if s.get("ok")]
    peaks = dict(base.get("peaks") or {})
    spread = {}
    for method in WIND_METHODS:
        rises = [s["peak"] for s in good if s["method"] == method]
        if rises:
            peaks[method] = round(statistics.median(rises), 2)
            spread[method] = {"n": len(rises), **(_spread(rises) or {})}
    cooldowns = [s["cooldown_ticks"] for s in good]
    table = {
        **{k: v for k, v in base.items() if k not in ("peaks", "samples")},
        "measured": all(m in spread for m in WIND_METHODS),
        "peaks": peaks,
        "samples": spread,
    }
    if cooldowns:
        table["cooldown_ticks"] = round(statistics.median(cooldowns))
        table["cooldown_spread"] = _spread(cooldowns)
    if table["measured"]:
        table.pop("note", None)
    return table


def measure_wind_lift(
    client,
    *,
    table: Path | str,
    repeat: int,
    methods=WIND_METHODS,
    clock=time.monotonic,
    echo=None,
    measure=measure_one,
) -> dict:
    """``repeat`` launches of each method, round by round (so drift spreads over every
    method), then the table file rewritten from them. A refused or failed launch is
    echoed and left out of the medians; the file is written after every round, so a
    stopped run keeps what it measured. Returns the table."""
    table = Path(table)
    base = json.loads(table.read_text(encoding="utf-8"))
    samples: list[dict] = []
    result = base
    repeated = _RepeatedFailure()
    for _ in range(repeat):
        for method in methods:
            row = measure(client, method, clock)
            samples.append(row)
            if echo is not None:
                echo(_lift_line(method, row))
            if repeated.seen(row):  # the same failure twice running: stop
                _write_table(table, lift_table(samples, base))
                raise RuntimeError(repeated.reason(method))
        result = lift_table(samples, base)
        _write_table(table, result)
    return result


def sweep_wind_timing(
    client,
    *,
    repeat: int,
    timings=WIND_TIMINGS,
    method: str = "jump",
    clock=time.monotonic,
    echo=None,
    measure=measure_one,
) -> dict:
    """How high ``method`` lifts the body by the ticks between its jump and its throw
    (negative: the throw goes first), ``repeat`` launches of each, round by round.
    ``{"method", "timings": {ticks: {n, median, ...}}, "best"}``: what the body's
    ``WindLogic.THROW_AFTER_JUMP`` is set from. The lift table is not touched."""
    peaks: dict[int, list[float]] = {t: [] for t in timings}
    repeated = _RepeatedFailure()
    for _ in range(repeat):
        for ticks in timings:
            row = measure(client, method, clock, throw_after_jump=ticks)
            label = f"{method} throw_after_jump={ticks}"
            if echo is not None:
                echo(_lift_line(label, row))
            if row["ok"]:
                peaks[ticks].append(row["peak"])
            if repeated.seen(row):
                raise RuntimeError(repeated.reason(label))
    rows = {t: {"n": len(p), **_spread(p)} for t, p in peaks.items() if p}
    best = max(rows, key=lambda t: rows[t]["median"]) if rows else None
    return {"method": method, "timings": rows, "best": best}


class _RepeatedFailure:
    """Whether a run of launches has failed the same way twice running."""

    def __init__(self):
        self.error = None

    def seen(self, row: dict) -> bool:
        error = None if row["ok"] else str(row.get("error") or "unknown")
        again = error is not None and error == self.error
        self.error = error
        return again

    def reason(self, label: str) -> str:
        return f"the same failure twice running ({label}): {self.error}"


def _lift_line(method: str, row: dict) -> str:
    if not row["ok"]:
        return f"{method} FAILED {row.get('error')}"
    return f"{method} peak={row.get('peak')} cooldown={row.get('cooldown_ticks')}"


def _write_table(path: Path, table: dict) -> None:
    path.write_text(json.dumps(table, indent=2) + "\n", encoding="utf-8")


def _number(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def _spread(values: list[float]) -> dict | None:
    if not values:
        return None
    ordered = sorted(values)
    p90 = ordered[max(0, math.ceil(0.9 * len(ordered)) - 1)]
    return {"median": statistics.median(ordered), "mean": statistics.fmean(ordered),
            "min": ordered[0], "max": ordered[-1], "p90": p90}  # fmt: skip


def _mean(rows: list[dict], key: str) -> float | None:
    values = [r[key] for r in rows if _number(r.get(key))]
    return statistics.fmean(values) if values else None


def _damage_taken(row: dict) -> float | None:
    """The damage a trial's bots took: the crew row's total, else the sum of its
    sources (a single-bot row's ``hurt_by``)."""
    if _number(row.get("damage_taken")):
        return row["damage_taken"]
    hurt = row.get("hurt_by")
    if isinstance(hurt, dict):
        return sum(v for v in hurt.values() if _number(v))
    return None


def _ladder_figures(rows: list[dict], killed: list[dict]) -> dict:
    """What the mob ladder reads of a cell: wins (a kill with no bot lost), the
    kill-time median and p90, deaths and the damage taken."""
    deaths = [r.get("deaths") or 0 for r in rows]
    times = [
        r["ttk_s"] if _number(r.get("ttk_s")) else r.get("seconds") for r in killed
    ]
    spread = _spread([t for t in times if _number(t)])
    taken = [d for d in map(_damage_taken, rows) if d is not None]
    return {
        "trials": len(rows),
        "wins": sum(
            1 for r, d in zip(rows, deaths, strict=True) if r.get("killed") and not d
        ),
        "ttk_median_s": spread["median"] if spread else None,
        "ttk_p90_s": spread["p90"] if spread else None,
        "deaths_total": sum(deaths),
        "deaths_per_trial": sum(deaths) / len(rows) if rows else None,
        "damage_taken_median": statistics.median(taken) if taken else None,
    }


def summary(trials: list[dict]) -> dict:
    """Per ``weapon/mob`` cell: trials, kills, and how the trials ended and failed;
    then, of the trials fought only: the kill rate, the spread of the time to kill
    (kills only) and of the health left, mean hits, crits, shots and flees, and the
    crit rate (crits over hits)."""
    cells: dict[str, list[dict]] = {}
    for row in trials:
        name = cell_name(row.get("weapon"), row.get("mob"), row.get("crew") or 1)
        cells.setdefault(name, []).append(row)
    out = {}
    for cell, rows in cells.items():
        killed = [r for r in rows if r.get("killed")]
        fought = [r for r in rows if r.get("end") not in NOT_FOUGHT]
        hits = sum(r["hits"] for r in fought if _number(r.get("hits")))
        crits = sum(r["crits"] for r in fought if _number(r.get("crits")))
        failures = Counter(f for r in rows for f in r.get("failures") or ())
        out[cell] = {
            "n": len(rows),
            "killed": len(killed),
            "kill_rate": len(killed) / len(fought) if fought else None,
            "seconds": _spread(
                [r["seconds"] for r in killed if _number(r.get("seconds"))]
            ),
            "health": _spread(
                [r["health"] for r in fought if _number(r.get("health"))]
            ),
            **{
                key: _mean(fought, key)
                for key in (
                    "hits",
                    "crits",
                    "shots",
                    "flees",
                    "damage",
                    "raises",
                    "armor",
                )  # fmt: skip
            },
            "crit_rate": crits / hits if hits else None,
            "ends": dict(Counter(str(r.get("end")) for r in rows)),
            "failures": dict(failures),
            **_ladder_figures(fought, killed),
            "stopped_identical": next(
                (r["stopped_identical"] for r in rows if r.get("stopped_identical")),
                None,
            ),
        }
        hurt: Counter = Counter()
        for r in fought:
            if isinstance(r.get("hurt_by"), dict):
                hurt.update({k: v for k, v in r["hurt_by"].items() if _number(v)})
        if hurt:  # per trial: the cell's sources of damage, side by side
            out[cell]["hurt_by"] = {k: v / len(rows) for k, v in sorted(hurt.items())}
        killers = Counter(r["killed_by"] for r in rows if r.get("killed_by"))
        if killers:
            out[cell]["killed_by"] = dict(killers)
    return out


# A cell is worse than its baseline past these: a kill rate this much lower, a
# median time to kill this much longer (by both the share and the seconds), or
# the lowest health left this much lower.
WORSE_KILL_RATE = 0.2
WORSE_SECONDS = (0.25, 1.0)
WORSE_HEALTH = 4.0


def compare(now: dict, base: dict) -> list[dict]:
    """The cells of ``now`` worse than in ``base`` (both ``summary`` results)."""
    out = []

    def flag(cell, metric, was, is_):
        out.append({"cell": cell, "metric": metric, "was": was, "now": is_})

    for cell, c in now.items():
        b = base.get(cell)
        if b is None:
            continue
        rates = b["kill_rate"], c["kill_rate"]  # None: never fought
        if None not in rates and rates[0] - rates[1] >= WORSE_KILL_RATE:
            flag(cell, "kill_rate", b["kill_rate"], c["kill_rate"])
        if c["seconds"] and b["seconds"]:
            was, is_ = b["seconds"]["median"], c["seconds"]["median"]
            share, seconds = WORSE_SECONDS
            if is_ > was * (1 + share) and is_ - was > seconds:
                flag(cell, "seconds.median", was, is_)
        if c["health"] and b["health"]:
            was, is_ = b["health"]["min"], c["health"]["min"]
            if was - is_ >= WORSE_HEALTH:
                flag(cell, "health.min", was, is_)
    return out


SUMMARY_COLUMNS = (
    ("cell", 22), ("n", 3), ("kill%", 5), ("med_s", 6), ("p90_s", 6),
    ("min_hp", 6), ("hits", 5), ("crit%", 5), ("shots", 5), ("flees", 5),
)  # fmt: skip


def summary_table(cells: dict) -> str:
    """A plain-text table, one row per cell of a ``summary``."""

    def pct(v):
        return "-" if v is None else f"{100 * v:.0f}"

    def num(v):
        return "-" if v is None else f"{v:.1f}"

    lines = [" ".join(n.ljust(w) for n, w in SUMMARY_COLUMNS),
             " ".join("-" * w for _, w in SUMMARY_COLUMNS)]  # fmt: skip
    for cell, c in cells.items():
        s, h = c["seconds"] or {}, c["health"] or {}
        values = (cell, str(c["n"]), pct(c["kill_rate"]), num(s.get("median")),
                  num(s.get("p90")), num(h.get("min")), num(c["hits"]),
                  pct(c["crit_rate"]), num(c["shots"]), num(c["flees"]))  # fmt: skip
        cols = zip(values, SUMMARY_COLUMNS, strict=True)
        lines.append(" ".join(v.ljust(w) for v, (_, w) in cols))
    return "\n".join(lines)


COLUMNS = (
    ("weapon", 6), ("mob", 9), ("end", 15), ("actions", 22), ("kills", 5),
    ("hits", 4), ("crits", 5), ("shots", 5), ("damage", 6), ("health", 6),
    ("flees", 5), ("closest", 7), ("seconds", 7),
)  # fmt: skip


def _cell(row: dict, key: str) -> str:
    value = row.get(key)
    if value is None:
        return "-"
    if isinstance(value, list):
        return ",".join(str(v) for v in value) or "-"
    if isinstance(value, float):
        return f"{value:.1f}"
    return str(value)


def table(rows: list[dict], *, header: bool = True) -> str:
    """A plain-text table, one row per trial."""
    lines = []
    if header:
        lines.append(" ".join(name.ljust(width) for name, width in COLUMNS))
        lines.append(" ".join("-" * width for _, width in COLUMNS))
    for row in rows:
        lines.append(" ".join(_cell(row, name).ljust(width) for name, width in COLUMNS))
    return "\n".join(lines)
