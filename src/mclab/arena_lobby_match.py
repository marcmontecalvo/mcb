"""One lobby match, run through ``arena_series``: the config the mod's lobby hands the
companion host (``arena_lobby_link``) in, the recap its results screen shows out."""

from __future__ import annotations

import json
from collections.abc import Callable
from pathlib import Path
from typing import Any

from mclab.arena import client as arena_client

SIDED_MODES = frozenset({"teams", "race"})
NOT_STARTED = frozenset({"not_started", "refused", "error"})
RANDOM = "random"  # a kit that means "roll one" (KitJson.RANDOM_SENTINEL)
TIMEOUT_S = 600.0
RECAP = (
    "winner",
    "outcome",
    "reason",
    "seconds",
    "players",
    "team_kills",
    "allied_team_kills",
    "kit_assignment",
)


class MatchNotPlayed(Exception):
    """The match never started; the text says why."""


def play(
    config: dict[str, Any],
    *,
    runtime: Path,
    admin: arena_client.ArenaClient | None = None,
    api_factory: Callable[[], Any] | None = None,
    run_series: Callable[..., Path] | None = None,
) -> dict[str, Any]:
    """Prepare the arena, run the match and return its recap."""
    from mclab import arena_series

    admin = admin or arena_client.ArenaClient.from_state()
    admin.require_protocol()
    ready = admin.prepare(config["map"], echo=_quiet)
    mode, sided = config["mode"], config["mode"] in SIDED_MODES
    battle = mode == "teams"  # respawns and allied mobs belong to Team Battle only
    bots = {bot["name"]: bot["bot_id"] for bot in config.get("bots") or ()}
    kit, kits = _kits(config, admin)
    record = (run_series or arena_series.run_series)(
        (api_factory or _companion_api(runtime))() if bots else None,
        admin,
        config["map"],
        _waves(config),
        repeat=1,
        participants=None if sided else config["participants"],
        timeout=TIMEOUT_S,
        out_dir=Path(runtime) / "matches",
        mode=mode,
        teams=config["teams"] if sided else None,
        exit=ready["spawn"],
        bots=bots,
        echo=_quiet,
        label=f"lobby-rev-{config['revision']}",
        kit=kit,
        kits=kits,
        team_mobs=_team_mobs(config) if battle else None,
        respawn_mode=config["respawn_mode"] if battle else "elimination",
        respawn_count=config["respawn_count"] if battle else 0,
    )
    return _recap(Path(record))


def _quiet(_line: str) -> None:
    """The lobby shows a match's progress itself."""


def _companion_api(runtime: Path) -> Callable[[], Any]:
    from mclab import companion_api

    path = Path(runtime) / companion_api.RUNTIME_FILE
    return lambda: companion_api.ApiClient.from_runtime(path)


def _waves(config: dict[str, Any]) -> list[dict[str, Any]]:
    if config.get("waves_preset"):
        return arena_client.load_waves(config["waves_preset"])
    return list(config.get("waves") or ())


def _team_mobs(config: dict[str, Any]) -> dict[str, list[dict[str, Any]]] | None:
    teams: dict[str, list[dict[str, Any]]] = {}
    for group in config.get("mob_groups") or ():
        entry = {"type": group["mob"], "count": int(group.get("count", 1))}
        if group.get("kit"):
            entry["kit"] = group["kit"]
        teams.setdefault(group["team"], []).append(entry)
    return teams or None


def _kits(config: dict[str, Any], admin) -> tuple[dict | None, dict | None]:
    """The series' ``kit`` (one loadout for everyone) or ``kits`` (library kits, which
    the mod resolves and checks when the match starts); at most one of them."""
    from mclab import combat_trial

    rule, spec = config.get("kit_mode") or "uniform", config.get("kit")
    wanted = spec.strip().lower() if isinstance(spec, str) else None
    if config.get("participants") and (
        rule != "uniform" or (wanted and _in_library(wanted, admin))
    ):
        team_kits = {
            key.removeprefix("team:"): kit
            for key, kit in (config.get("kit_overrides") or {}).items()
            if key.startswith("team:")
        } | (config.get("team_kits") or {})
        kits = {
            "mode": rule,
            # only uniform reads it (the lobby's default is a loadout, not a kit)
            "kit": wanted if rule == "uniform" else None,
            "team_kits": team_kits,
            "player_choices": config.get("player_kits"),
            "pool": config.get("kit_pool"),
            "reroll_on_respawn": config.get("reroll_on_respawn"),
        }
        return None, {key: value for key, value in kits.items() if value}
    if spec and wanted != "keep":
        return (
            combat_trial.kit(
                spec,
                tier=config.get("weapon_material") or combat_trial.DEFAULT_TIER,
                armor=config.get("armor_material") or combat_trial.DEFAULT_TIER,
            ),
            None,
        )
    return None, None


def _in_library(kit: str, admin) -> bool:
    if kit == RANDOM:
        return True
    listed = admin.list_kits(include_compiled=False)["kits"]
    return any(row["id"].lower() == kit for row in listed)


def _recap(record: Path) -> dict[str, Any]:
    runs = json.loads(record.read_text(encoding="utf-8")).get("runs") or []
    last = runs[-1] if runs else {"outcome": "not_started"}
    if last.get("outcome") in NOT_STARTED:
        raise MatchNotPlayed(str(last.get("error") or last["outcome"]))
    recap = {key: last[key] for key in RECAP if last.get(key) is not None}
    return {**recap, "record_path": str(record)}
