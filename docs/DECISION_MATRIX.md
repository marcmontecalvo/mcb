# Decision matrix

This page separates settled direction from questions that still need a product
or architecture decision. Implementation tasks and verification gates are not
open decisions.

## Settled

| Topic | Decision | Authority |
|---|---|---|
| Navigation strategy | Deterministic Java route planning over admitted/remembered geometry; the motor refuses unknown cells. Models set goals and profiles, not per-tick movement. | [NAVIGATION.md](NAVIGATION.md), [DECISIONS.md](DECISIONS.md) |
| Bot logic in Java (Dec 2026) | Bot logic moves to Java when it is touched and the Python copy is deleted, with no fallback or switch back. The lab builds only on the Java build job (`scripts/run-build.py`, #57). | [migration/README.md](migration/README.md), [DECISIONS.md](DECISIONS.md) "The Python build runner is deleted" |
| Python first for Java faults (Dec 7, 2026) | A Java fault is looked up in the old Python (Nov 3 `1fcbf683` and the last tree before the file's deletion) before any fix is designed; what Python had is ported and the comparison recorded. | [DECISIONS.md](DECISIONS.md), [migration/FIX_PARITY_MATRIX_2026-12-07.md](migration/FIX_PARITY_MATRIX_2026-12-07.md) |
| Body and lab split | `mcb-body` owns sensing and control; `mcb-lab` owns evaluation and must score other named players without the MCB body. | [NAVIGATION.md](NAVIGATION.md) |
| Baritone comparison | Baritone is a matched-awareness reference; its relevant movement/cost behavior may be reimplemented with attribution, but source is not copied. Pivot only if matched comparisons justify it. | [NAVIGATION.md](NAVIGATION.md), [BARITONE_WEIGHTS_AND_MOVES_2026-10-30.md](BARITONE_WEIGHTS_AND_MOVES_2026-10-30.md) |
| Lab frontend stack | Keep Python as backend; use React, TypeScript, Vite, Tailwind, shared theme tokens, and `@homenet/ui`, served as static assets. | [LAB_UI.md](LAB_UI.md), [DECISIONS.md](DECISIONS.md) |
| External-agent interface | MCP is the integration endpoint for external agents. The first release supports one bot and validated jobs; it does not expose direct motor control. | [COMPANION.md](COMPANION.md) |
| Companion runtime (Nov 23, 2026) | The companion plays on a separate play server (its own world and ports, mcb-body only) through one persistent host process; MCP and in-game chat (local Atom Qwen) are built together on one validated intent path. A model picks tasks, never motor actions; `stop` is handled in code. | [COMPANION.md](COMPANION.md), [DECISIONS.md](DECISIONS.md) |
| Companion planner overrides | Gather and build accept planner profile overrides and record effective settings. | [RUN_CONFIG.md](RUN_CONFIG.md) |
| Night survival for now | Lab episodes: the nightfall shelter protocol; route-weight changes and reactive flight were rejected for the lab direction. The companion (Nov 23, 2026) defends itself instead: fight when armed above the health floor, else arm, regroup, shelter or burrow (row below). | Historical; `git show 33cf79c6:docs/ROADMAP_HISTORY_2026-11-15.md`. |
| Companion auto-defence (Nov 23, 2026) | Always on. The mod's guard decides (fight, arm, regroup, shelter, burrow, walk away, escape), borrows the body from its job, defends, then gives it back. Floor (default 3 hearts) and radii are settings, never an off switch. | [COMPANION.md](COMPANION.md), [DECISIONS.md](DECISIONS.md) |
| Shelter and nights (Dec 23, 2026) | A bot that is unarmed or at its health floor is no one to shelter with; a person or an armed bot is. A hurt bot heals in a hole at night before it goes on. An idle bot sleeps at night; a working one only when a person does. | Chosen by the agent from live nights, by the what-would-a-player-do rule. | [COMPANION.md](COMPANION.md#nights) |
| Companion attack on a player (Nov 23, 2026) | Allowed only as the owner's order: the `attack` job, trusted callers only, and a player target needs the operator or a name the config lists (an empty config names nobody). The mod needs `allow_player` per request, so auto-defence can never hit a player. The bot is never its own target; the owner may name themselves; a creative, spectator or invulnerable target ends the job `invulnerable`. `/mcb`, MCP, the API and the chat model all reach the same intent; `trial` reaches none. | [COMBAT.md](COMBAT.md#ordered-fights), [DECISIONS.md](DECISIONS.md) |
| Companion combat technique (Nov 23, 2026) | Python picks a tactic per target type and the weapon (a table, not branches); the mod carries it out per tick (crit timing, cooldowns, aim, footwork). Walking away and escaping differ: `escape` sprint-jumps and steers by every hostile. A mob a melee fight cannot reach is left to range or escape, never given up on by a failure cap. A creeper is fought only from past its fuse (hit-and-back, or a spear's band), and the guard's per-poll checks read memory, never storage. A weapon swap is taken only when the kill-time model says it is quicker (the charge-then-sword was measured slower), and an archer is a threat as far as it shoots. Live evidence comes from operator-only `trial` matrices on the play instance, each fought on one flat arena. | [COMBAT.md](COMBAT.md), [DECISIONS.md](DECISIONS.md) |
| Arena server (Nov 24, 2026) | Matches run on their own instance (`arena`, a void world, LAN, no ops needed): a lobby at spawn, arenas built beside it on demand (since Dec 20 the mod builds the lobby and every arena from the Java designs and validates each plan), players taken to pads and back. One dashboard card (**Arena**: PvE, PvP, Kill race; roster of name, team, op) and **Combat trials**; build/stop/remove are advanced tools. In team games the bot targets other teams' players; one bot for now. | [ARENA_RUNTIME.md](ARENA_RUNTIME.md#the-arena-server), [DECISIONS.md](DECISIONS.md) |
| Bot names and team marks (Nov 24, 2026) | A bot is renamed through the arena server's name book (`bot-names.json`, `companion_names.BotNames`): same slot, id, profile and memory, its slot name still means it; the host, dashboard and arena scripts all tell bots by the book. A rename restarts the bot in its place (`Fleet.restart`) and is refused while it has a job. Arena teams mark names with a `■` in the team colour instead of colouring the name. Skins wait on a source of Mojang-signed textures. | Owner request in chat, Nov 24 2026; DECISIONS "Bot names and team marks" |
| Arena scoreboard and stats (Nov 24, 2026) | The mod owns the live match board (kills, downs, waves; it stays up when the match ends) and the after-action table in chat (`ArenaRecap`: kills, downs, health dealt, taken and healed in pixel-aligned columns, exact figures on hover). Python owns the series: standings on the lobby sidebar between matches, and the totals at the end, drawn by the mod's table, through the validated `arena_board` / `arena_recap` ops (since Dec 20 the mod owns the series and the lobby's sidebar too, and both ops are gone). Damage is health really lost; instant health is credited to the drinker or thrower. | [ARENA_RUNTIME.md](ARENA_RUNTIME.md#boards-and-recaps), [DECISIONS.md](DECISIONS.md) |
| Dec 2 review follow-ups (#92) | Settled all open questions: world-aware stray expiry capped at `min(6000t, despawnTimer)` (`P13`); conserve lowest adequate build tools (`P18`); unify enclosure check with `RoutePlanner.ENCLOSED_BLOCKS` (`P19`); targeted idle avoid wakes (`P21b`); drop reservations & re-peek split double chests (`P24`); clean `Fetch.wrapUp` on reassign (`P4`/`P4b`); move to chests via double-chest lid clearing, pillar stands & foothold grabs before reporting both `job_chest_unreachable` and `job_shortfall` (`P20`/`P20b`); keep cave air open (`P12`) & whole-tree gather (`P14`/`P14b`); drop missing "84 probes" note (`P16`). | [DECISIONS.md](DECISIONS.md), [migration/FIX_PARITY_MATRIX_2026-12-07.md](migration/FIX_PARITY_MATRIX_2026-12-07.md), issue #92 |

## Open decisions

No unresolved decision blocks the active phase 2 work. The plan explicitly defers
these later choices until their prerequisites are available:

| Topic | What remains to choose | Timing / constraint | Authority |
|---|---|---|---|
| Agent hooks and plugin/tool packaging | Decide which agent-side hooks or packaging improve capability discovery, job follow-through and cancellation beyond the bespoke skills and MCP contract. | When a chosen agent needs more than the MCP contract and the skills give it. | [COMPANION.md](COMPANION.md) |
| Browser voice engines | Select local transcription and speech playback engines after measuring latency and usability. | With issue #85; use the same validated chat path and retain text fallback. | [ROADMAP.md](ROADMAP.md#companion-and-chat), issue #85 |
| Default build order (zones or storeys) | Keep zones as the default or switch to `--order storeys`. On d07edfc the structure labs tie (storeys mean 22:33, zones 22:46, spread 18:59–24:41; DECISIONS "Storey build order and band stages"). | After #11 / #12 (cleanup leftovers) and a whole house-large comparison on one commit (#14). Zones stays the default until then. | [DECISIONS.md](DECISIONS.md), issue #14 |
| Skin source and workflow | Establish which skin options are practical and choose a workflow based on the spike. | With issue #87, the live check of several bodies and signed skins. | [ROADMAP.md](ROADMAP.md#combat-and-arena), issue #87 |

Other active items are implementation or verification tasks and belong in
[ROADMAP.md](ROADMAP.md). Do not re-open settled stack, navigation, planner-role,
MCP, or night-protocol choices merely because older documents contain unanswered-
question sections.

Add a row here only when an authorized owner needs to choose between materially
different behaviors or architectures. Record the options, consequences, owner,
date, selected choice, and any evidence that informed it. Keep implementation
status and verification gaps in the roadmap instead.
