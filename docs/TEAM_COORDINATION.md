# Multi-Bot Team Coordination & Communication

End-to-end architecture, operational contracts, live A/B arena benchmark results, and optimization notes for coordinated multi-bot teams across both the built-in local LLM coordinator (`atom-qwen-chat`) and external MCP/HTTP agents.

## 1. Overview & Goals

Prior to this feature, multi-bot arena matches (`arena_hunt.py`) and multi-bot Play sessions ran each bot as an isolated solo loop: bots had no shared tactical board, could not receive live tactical directives without cancelling their active `attack` job, could not talk privately within their team without leaking to opposing teams, and had no built-in team tactician.

The team coordination layer adds:

1. **Per-team isolated state (`TeamBoard`)** — separate team rosters, tactical directives, target claims, and private team chat logs per team.
2. **Live tactical steering (`TacticDirective`)** — mid-fight tactical orders (`auto`, `focus`, `protect`, `regroup`, `split`, `kite`, `hold`, `flank`) applied inside `Session._attack_loop` without cancelling the running job.
3. **Built-in LLM Team Coordinator (`TeamCoordinator`)** — one isolated coordinator thread per team that reads live match snapshots + team chat and issues directives + short teammate callouts, strictly honoring per-bot `chat_mode` (`"talker"` vs `"external"` vs `"off"`).
4. **Full parity across surfaces** — instant intents (`tactic`, `team_status`, `team_say`), HTTP control API (`/teams`, `/teams/match-snapshot`), and fleet-mode MCP tools (`tactic`, `team_status`, `team_say`, `set_teams`, team chat in `read_chat`).

## 2. Architecture & Module Map

| Module / File | Responsibility |
|---|---|
| [`src/mclab/companion_team.py`](../src/mclab/companion_team.py) | `TacticDirective` dataclass (`TACTIC_MODES`, validation, TTL expiry, `to_dict`/`from_dict`) and `TeamBoard` (thread-safe per-team roster, directives, target claims, team chat ring buffer, strict team isolation). |
| [`src/mclab/companion_squad.py`](../src/mclab/companion_squad.py) | The squad's reflexes (section 9): pure rules over `arena_status` that every bot of a team evaluates on each look. The team's call (one enemy player for the whole squad, with hysteresis kept on the `TeamBoard`) and the peel (the foes on a badly hurt teammate, for the nearest healthy one). A plan weighs foes; it never names a target outright. |
| [`src/mclab/companion_coordinator.py`](../src/mclab/companion_coordinator.py) | `TeamCoordinator`, the team's captain (per-team LLM loop driven by `ChatBackend`; triggers `match_start`, `team_chat`, `casualty`, `wave_started`, `periodic` every 15 s; JSON parser/sanitizer; telemetry in `results/companion-coordinator/YYYY-MM-DD.jsonl`). It makes no turn for a solo team. |
| [`prompts/team-coordinator-v2.md`](../prompts/team-coordinator-v2.md) | The captain's prompt: the squad fights by reflex, the captain answers humans and changes the plan; a quiet turn is `{"orders":{},"chat":[]}`. (`v1`, kept for the record, called targets on a 5 s timer.) |
| [`src/mclab/companion_attack.py`](../src/mclab/companion_attack.py) | Team-aware `hunt()` / `_threat()`: a called target (`focus`, `flank`) and the squad's `weights` divide a foe's distance as `THREAT` does; `_guard` puts an enemy in the bot's face before any call; plus `team_claims`, `ally_position`, `teammate_positions`, `flank_goal`. |
| [`src/mclab/companion_session.py`](../src/mclab/companion_session.py) | Live directive slot (`set_directive`/`clear_directive`/`active_directive`), `_directive_move` (`regroup`, `protect`, `hold`, `flank`), `team_board` claim publishing, `_squad_plan` (the squad's rules in `auto` and `kite`), `TEAM_LOOK_TICKS = 60` (section 9.3: 30 cost fighting time), the walk after a fight that reached nothing (`_stalled`, `RETRY_WALK_RADIUS`), weapon-whitelist safety guard against `combat.WEAPONS`. |
| [`src/mclab/companion_intents.py`](../src/mclab/companion_intents.py) | Instant intents `tactic`, `team_status`, `team_say`; schema validation (`TACTIC_MODES`, target/ally/position/weapon/ttl_s). |
| [`src/mclab/companion_protocol.py`](../src/mclab/companion_protocol.py) | Event types `tactic`, `team_update`, `team_chat`. |
| [`src/mclab/companion_host.py`](../src/mclab/companion_host.py) | Instant-intent dispatch for `tactic`/`team_status`/`team_say`; wires `companion_coordinator.start_for_fleet` in `_start_adapters`. |
| [`src/mclab/companion_fleet.py`](../src/mclab/companion_fleet.py) | Shared `TeamBoard` ownership, team-isolated `team_say` routing (whispers to human teammates, `chat_in` channel `"team"` to bot teammates), group addressing (`everyone`, `team`, multiple bot names) with sequential talker handoff, forwarding human team chat to coordinator. |
| [`src/mclab/companion_api.py`](../src/mclab/companion_api.py) | `GET /teams`, `POST /teams`, `DELETE /teams`, `POST /teams/match-snapshot` + `ApiClient` methods. |
| [`src/mclab/mcb_mcp.py`](../src/mclab/mcb_mcp.py) | MCP tools `tactic`, `team_status`, `team_say`, `set_teams` (fleet mode), and `team_chat` formatting in `read_chat`. |
| [`src/mclab/arena_hunt.py`](../src/mclab/arena_hunt.py) | Registers teams (`set_teams`) at match start, pushes live `arena_status` snapshots (`push_match_snapshot`) during each sample tick, and clears teams on match end. `solo` (`scripts/arena-hunt.py --solo TEAM`) names the teams that play as individuals, the control arm of an A/B; the series file records it. |
| [`src/mclab/companion_talker.py`](../src/mclab/companion_talker.py) | Injects live team roster, active directive, and recent team chat into the per-bot talker context (`prompts/companion-talker-v1.md`). |

## 3. Contracts & Safety Guarantees

- **Strict Team Isolation:** Opposing teams never share a `TeamBoard` view, never receive each other's `team_say` messages, and run independent `TeamCoordinator` calls. `TeamBoard.snapshot(team=...)` filters strictly to that team's members, claims, directives, and chat.
- **`chat_mode` Ownership:** `TeamCoordinator` only plans for and issues directives to bots whose `chat_mode == "talker"`. Bots in `"external"` (MCP-controlled) or `"off"` (uncoordinated) are never overwritten by the built-in coordinator. When a team has zero `"talker"` bots, the coordinator makes zero LLM calls for that team.
- **No Bot Authority Escalation:** Bot-originated messages use `Actor(source="bot")` and cannot invoke owner/operator-only commands.
- **First-Snapshot Gate:** When `set_teams(..., arena=...)` registers an arena match, the coordinator enters `waiting_for_snapshot=True` and suppresses `match_start` until the first live `arena_status` snapshot arrives (preventing stale lobby coordinates `(0, 102, 0)` and empty enemy rosters).
- **Directive Sanitization:** Both `companion_coordinator.py` and `companion_session.py` enforce:
  - `weapon` is stripped unless it is an actual combat weapon in `companion_combat.WEAPONS` (blocking non-weapons like `golden_apple` or `minecraft:shield`).
  - `position` floats are rounded to integer block coordinates and dropped if `> 100` blocks from the team centroid (blocking hallucinated lobby anchors).
  - Non-expired TTL clamping (`5..120s`, default `20s`).

## 4. Live A/B Arena Experiments (Nov 28, 2026)

All live runs used `mcarena` (Minecraft 26.3, arena protocol 8) with built-in coordinator backend `atom-qwen-chat` (`qwen3.8-flash-next` at `10.10.70.3:4000`, median tactical turn latency **3.3–5.0s**). Coordinator transcripts are stored in `results/companion-coordinator/2026-11-28.jsonl`.

> **Methodological note:** Runs across code revisions (v1 → v2 → v3) and map geometries (`crossroads` adjacent Red-vs-Blue vs 180°-symmetric Red-vs-Green) are reported separately and never pooled. Two aborted series (`20261128T215247Z.json`, `20261128T220610Z.json`) failed with `Map observation gap` after long server uptime without restart and are excluded from performance metrics; one `duel` series (`20261128T222609Z.json`) timed out 3/3 at 122s due to navigation stalls off `duel`'s elevated pads.

### 4.1 Symmetric 2v2 PvP (`crossroads`, Red North vs Green South — Exact 180° Mirror)

`red` (`MCBot, MCBot2`, pads `(25,4,4)` / `(28,4,4)`) vs `green` (`MCBot3, MCBot4`, pads `(37,4,58)` / `(34,4,58)`).

| Series & Artifact | Condition | Score (R–G) | Median Dur | Red Kills / Dmg | Green Kills / Dmg | Coord Turns / Med Lat |
|---|---|---:|---:|---:|---:|---:|
| `pvp-sym-coord-off` ([`20261128T223323Z.json`](../results/companion/arena/20261128T223323Z.json)) | Both OFF | **1–2** | 31.7s | 3 / 153.4 | 4 / 127.5 | 0 |
| `pvp-sym-red-on` ([`20261128T223508Z.json`](../results/companion/arena/20261128T223508Z.json)) | **Red ON**, Green OFF | **0–3** | 29.0s | **0 / 58.5** | **6 / 149.6** | 15 turns (0 err) / 3,796ms |
| `pvp-sym-green-on` ([`20261128T223642Z.json`](../results/companion/arena/20261128T223642Z.json)) | Red OFF, **Green ON** | **2–1** | 32.8s | **4 / 159.7** | **3 / 121.8** | 17 turns (0 err) / 3,296ms |

**Symmetric PvP Takeaway:** Across 6 side-balanced symmetric matches (3 Red-ON + 3 Green-ON), **the coordinated team won only 1/6 (16.7%)** while **the uncoordinated team won 5/6 (83.3%)**. Turning coordination ON degraded whichever team enabled it (Red dropped 1–2 → 0–3 and 153.4 → 58.5 dmg; Green dropped 2–1 → 1–2 and 127.5 → 121.8 dmg).

### 4.2 Asymmetric 2v2 PvP (`crossroads`, Red North vs Blue East — Adjacent Corners)

Early runs used `red` vs `blue` on `crossroads`. Inspecting [`arenas/crossroads.json`](../arenas/crossroads.json) revealed spawn asymmetry: Blue's first two pads `(58,4,25)` / `(58,4,28)` face directly toward Red while Red's first two pads `(25,4,4)` / `(28,4,4)` sit on the far side of its base. Uncoordinated Blue won 5/6 (83%) even after swapping bot pairs.

| Series & Artifact | Condition / Code Revision | Score (R–B) | Median Dur | Red Kills / Dmg | Blue Kills / Dmg | Notes |
|---|---|---:|---:|---:|---:|---|
| `pvp-2v2-coord-off` ([`20261128T213856Z.json`](../results/companion/arena/20261128T213856Z.json)) | Both OFF | 0–3 | 15.3s | 0 / 85.2 | 6 / 163.7 | Baseline (Blue spawn bias) |
| `pvp-2v2-off-swapped` ([`20261128T220928Z.json`](../results/companion/arena/20261128T220928Z.json)) | Both OFF (bot pairs swapped) | 1–2 | 19.5s | 3 / 161.5 | 4 / 173.9 | Confirms Blue spawn advantage |
| `pvp-2v2-red-coord-on` ([`20261128T214014Z.json`](../results/companion/arena/20261128T214014Z.json)) | Red ON (v1, pre-fixes) | 0–3 | 14.8s | 2 / 84.5 | 6 / 121.2 | Exposed lobby-snapshot bug |
| `pvp-2v2-red-coord-v2` ([`20261128T215723Z.json`](../results/companion/arena/20261128T215723Z.json)) | Red ON (v2, snapshot fix) | 0–3 | 19.4s | 1 / 84.6 | 6 / 150.7 | LLM forced `bow`/`iron_sword` |
| `pvp-2v2-red-coord-v3` ([`20261128T220834Z.json`](../results/companion/arena/20261128T220834Z.json)) | Red ON (v3, weapon guard + prompt) | **1–2** | 14.8s | **3 / 109.6** | 5 / 127.0 | Red won Run 1 (18.0s) via focus switch |

### 4.3 3-Bot Co-op Raid (`vault`, `--mode waves --waves vault-raid`, 6 Waves)

`MCBot`, `MCBot2`, `MCBot3` vs 6-wave pillager/vindicator/witch/evoker/ravager raid (elimination mode, 3 runs each).

| Series & Artifact | Condition | Wins | Mean Waves | Runs (Waves / Dur) | Mean Wave Splits (W1 / W2 / W3 / W4 / W5) | Total Mob Kills | Total Dmg Out / In | Total Healing |
|---|---|---:|---:|---|---|---:|---:|---:|
| `raid-3bot-coord-off` ([`20261128T214146Z.json`](../results/companion/arena/20261128T214146Z.json)) | All OFF | 0/3 | **4.33 / 6** | 5/6 (198.2s), 4/6 (131.9s), 4/6 (128.8s) | 18.5s / 21.9s / 23.6s / 39.4s / 57.2s | **94** | **2,436.8** / **165.1** | 570.1 |
| `raid-3bot-coord-on` ([`20261128T215843Z.json`](../results/companion/arena/20261128T215843Z.json)) | All ON (v1, pre-weapon-guard) | 0/3 | 3.00 / 6 | 4/6 (162.5s), 3/6 (191.5s), 2/6 (72.0s) | 18.5s / 23.7s / 68.1s / 41.4s | 61 | 1,648.0 / 225.6 | 444.8 |
| `raid-3bot-coord-v2` ([`20261128T221757Z.json`](../results/companion/arena/20261128T221757Z.json)) | All ON (v2, post-fix) | 0/3 | **4.00 / 6** | 4/6 (124.6s), 4/6 (201.1s), 4/6 (127.9s) | 18.6s / 24.0s / 25.3s / 48.7s | **91** | **2,222.8** / 445.7 | 634.9 |

`raid-3bot-coord-v2` coordinator telemetry: 69 turns, 0 errors, median latency **4,734ms**, 0 forced weapons, directives: `focus` (174), `protect` (17), `auto` (9), `regroup` (1), `kite` (1). Removing forced non-weapons recovered +1.00 wave/run and +30 kills over v1, bringing coordinated raids close to baseline (4.00 vs 4.33 waves, 91 vs 94 kills), though damage taken was **2.7× higher** (445.7 vs 165.1) and W3/W4 clear times were slower (W4: 48.7s vs 39.4s).

## 5. Bugs Found & Fixed During Live Testing

1. **Premature `match_start` on lobby state** (`companion_coordinator.py`): Previously fired immediately upon `set_teams`, sending lobby coords `(0, 102, 0)` and `enemies: []`. Fixed with `waiting_for_snapshot=True` until the first live `on_match_snapshot` arrives.
2. **Float & hallucinated lobby coordinates** (`companion_coordinator.py`): LLM emitted float coords (`995.5`) and stale lobby `(0, 102, 0)`. Fixed by rounding numeric coords to `int` and rejecting anchors `> 100` blocks from the team centroid.
3. **Non-weapon items forced as melee weapon** (`companion_coordinator.py`, `companion_session.py`, `prompts/team-coordinator-v1.md`): LLM emitted `"weapon": "golden_apple"` and `"weapon": "minecraft:shield"`, causing `forced_tactic` to swing them for 1-damage uncritted melee hits, and forced `"bow"` against witches. Fixed by whitelisting against `combat.WEAPONS` in both coordinator and session, plus prompt instruction to omit `weapon`.

## 6. Root-Cause Diagnosis: Why Coordination Still Lost 1–5 in Symmetric PvP & Took 2.7× Damage in Raids

Inspecting [`src/mclab/companion_attack.py`](../src/mclab/companion_attack.py) lines 388–398 alongside the symmetric PvP damage logs exposed the exact failure mechanism:

1. **`focus` is a hard override that bypasses `PRESS_GAP` self-defense (`companion_attack.py:389-397`):**
   - In `pvp-sym-red-on`, Red's coordinator issued `focus MCBot4` on 100% of turns (27/27). Because `_threat()` returns the focused target **before** the `PRESS_GAP` (`4.5` blocks) / `KEEP_FAR` (`6.0` blocks) check, both Red bots walked right past `MCBot3` while `MCBot3` crit them to death in melee. Result: `MCBot3` went **6 kills / 0 deaths / 116.0 dmg dealt / 0.0 dmg taken** across 3 full matches!
   - The exact same mechanism hurt `raid-3bot-coord-v2`: `focus pillager` / `focus witch` forced bots to ignore vindicators and ravagers already swinging at 2 blocks, inflating damage taken from `165.1` to `445.7` (2.7×) and slowing Wave 4 clears (`48.7s` vs `39.4s`).
2. **Reaction latency mismatch (3.3–5.0s LLM + up to 3.0s `TEAM_LOOK_TICKS`):**
   - A 2v2 PvP match lasts only **15–35s**, and an individual melee exchange is decided in **3–5s**. By the time a 4s LLM decision lands and the bot finishes its current 60-tick (`3.0s`) `fight` slice, the tactical situation has already inverted.
3. **No tactical synergy yet beyond target naming:**
   - Prompt v1 steered the coordinator almost exclusively into `focus` (`27/27` in `pvp-sym-red-on`, `29/29` in `pvp-sym-green-on`, `174/202` in `raid-3bot-coord-v2`).
   - Meanwhile, the solo `companion_attack` + `companion_combat` + `companion_consumables` loop already has strong deterministic micro-tactics (`THREAT` weights for casters, `PRESS_GAP` melee defense, optimal weapon/crit selection, potion ballistics). Hard-overriding those micro-tactics with a slow 4s LLM target string degrades micro-combat faster than focus-fire helps.

## 7. Prioritized Optimization Opportunities

1. **Make `focus` a soft scoring bonus instead of a hard override (Highest impact):**
   - In `companion_attack._threat()`, apply `focus` as a multiplicative distance discount (e.g., `FOCUS_WEIGHT = 2.0–2.5`, comparable to `THREAT["minecraft:witch"]`) **after** checking whether another foe is actively pressing inside `PRESS_GAP` (`4.5` blocks) while the focused target is `> KEEP_FAR` (`6.0` blocks). That way bots converge on the same target at mid/long range, **never** turn their backs on an enemy swinging in their face, and collapse 2v1 onto whichever enemy engages first.
2. **Split deterministic instant squad micro-coordination from LLM macro-strategy:**
   - Compute zero-latency deterministic squad heuristics directly in Python every tick/slice:
     - **PvP lowest-HP / nearest-centroid focus:** automatically focus the enemy with lowest HP (or closest to the team centroid) when within engage range, switching on the exact tick someone drops low or dies (0ms latency instead of 4,000ms).
     - **PvE caster/peel heuristic:** automatically assign 1 bot to peel vindicators/ravagers pressing a low-HP ally (`< 10 HP`) while healthy teammates burst witches/evokers, and spread splash-harming / avoid bunching up inside witch/evoker AoE.
   - Reserve the LLM `TeamCoordinator` for **macro strategy, human teammate chat commands, role assignment (`flank`/`hold`/`split`/`kite`), and narrative team comms** — never micromanaging raw target names on a 5s timer during a 15s melee brawl.
3. **Interrupt `fight` op on urgent directive change:**
   - Currently `Session._attack_loop` only re-reads `self.active_directive()` between 60-tick (`3.0s`) `fight` slices (`TEAM_LOOK_TICKS = 60`). Reducing `TEAM_LOOK_TICKS` (e.g. `25–30` ticks) or cancelling the current `fight` step when a new urgent directive arrives (`protect` on a critical ally, or human-issued `tactic`) cuts reaction lag without thrashing.
4. **Coordinate consumables & spacing (Raids):**
   - In `vault-raid`, bots currently die to overlapping vindicator bursts + witch/evoker AoE while healing inside melee reach (`dmg_in` 445.7). Shared `TeamBoard` state already tracks ally positions and HP — using it to (a) step out / kite while an ally body-blocks or peels when `HP <= 10`, and (b) avoid clustering within 4 blocks of each other against splash potions / evoker fangs directly targets the Wave 5/6 bottleneck.
5. **Cut LLM coordinator latency (if keeping LLM in the tactical loop):**
   - Trim prompt + state JSON payload (~40–50% fewer tokens), disable reasoning/thinking tokens on `qwen3.8-flash-next` for tactical turns (if supported by the endpoint), or benchmark a faster non-thinking instruct model on the local GPU/Atom endpoint to bring latency from ~4s down to `< 800ms`.
6. **Investigate `duel` arena navigation stall & long-session map ring gap:**
   - Separate from coordination, live testing surfaced two arena infra issues worth tracking: (a) `duel` 2v2 timed out 3/3 at 122s (`20261128T222609Z.json`), and (b) running >6 consecutive matches without restarting `mcarena` can hit `RuntimeError: Map observation gap; start a new generation and rescan`.

## 8. Verification Status (Before the Optimization Pass)

- **Automated tests:** `656 passed` across `test_companion_team.py`, `test_companion_coordinator.py`, `test_companion_attack*.py`, `test_companion_session.py`, `test_companion_intents.py`, `test_companion_host.py`, `test_companion_fleet.py`, `test_companion_api.py`, `test_mcb_mcp.py`, `test_companion_talker.py`, `test_arena_hunt.py`, `test_companion_parity.py`; `ruff check` clean.
- **Line coverage of new/modified core modules:** `companion_team.py` (92%), `companion_coordinator.py` (89%), `companion_attack.py` (94%), `companion_intents.py` (97%), `companion_host.py` (94%), `companion_api.py` (95%), `mcb_mcp.py` (91%), `companion_talker.py` (92%), `arena_hunt.py` (94%), `companion_fleet.py` (85%).
- **Live arena runs:** 10 completed A/B series (30 live matches across `crossroads` and `vault`) + coordinator JSONL telemetry recorded in `results/companion/arena/` and `results/companion-coordinator/2026-11-28.jsonl`.

## 9. Optimization Pass (Nov 28–29, 2026): Squad Reflexes, Captain v2

Sections 4 to 8 describe the first version. This section is what replaced it and what the live runs showed. Sections 6 and 7 stay as the record of why.

### 9.1 What changed

| Item from section 7 | What was built |
|---|---|
| 1. Soft focus | A called target (`focus`, `flank`) and the squad's weights divide a foe's distance (`FOCUS_WEIGHT = 2.0`, `PEEL_WEIGHT = 3.0`) as `THREAT` does. `_guard` puts an enemy in the bot's face first, so no call walks a bot past a foe swinging at it. |
| 2. Reflexes apart from strategy | `companion_squad.py`: pure rules over `arena_status`, evaluated by every bot of a team on each look. The team's call (one enemy for the squad, kept on the `TeamBoard` with hysteresis) and the peel (the foes on a teammate at or under 10 health, for the nearest healthy teammate). The LLM captain (`prompts/team-coordinator-v2.md`) no longer names targets; it answers humans and changes the plan. |
| 3. Shorter looks | Tried at 30 ticks and withdrawn (9.3). `TEAM_LOOK_TICKS = 60`. |
| 5. Captain latency | A quiet turn is `{"orders":{},"chat":[]}` (9 output tokens). Live: 45 raid turns, 0 errors, median **828 ms** (was 3.3–5.0 s), 0 target orders. |
| A/B control | `scripts/arena-hunt.py --solo TEAM`: that team plays as individuals (no squad rules, no captain turns). The waves team is `coop`. |

### 9.2 Faults found while verifying (all fixed, each with a test)

1. **The team board never reached a bot before its first death** (`companion_host._open_session`). The fleet attached the board while the session was still joining the server, so `attach_team` saw no session and the session was published without it. Squad rules, target claims and (by the same race) an early order were off for every boot session. This predates the optimization pass: the series of section 4 never shared claims either. The host now hands over board and order under its lock when it publishes the session.
2. **A fight that reached nothing was repeated forever** (`companion_session._stalled`). A look that ended `timeout` with no hit, no shot and no ground gained was treated as a normal fight: three bots stood 11.6 blocks apart for 150 s (series `20261129T002049Z`, run 6). It is now walked nearer, as `unreachable` is.
3. **The walk after `unreachable` did nothing from inside 6 blocks** (`RETRY_WALK_RADIUS = 2`). Two bots stood 3.6 blocks apart for 120 s (series `20261129T004536Z`, run 1): the walk ended within `ATTACK_WALK_RADIUS`, which they were already inside.
4. **The squad's health rules never fired live.** `arena_status` reports no `health` for players (only for mobs), and the unit tests had assumed it did. A teammate's health now comes from the `TeamBoard` (`TeamBoard.healths`, each bot's own report, fresh for `CLAIM_TTL_S`), so the peel works. An enemy player's health is still unknown to the squad: that needs `health` in `ArenaMatch`'s participant rows (a Java change, not made).
5. **A bounded recall built every record it read** (`spatial_archive.recall`, `section_codec.section_rows`/`build_cell`). It deep-copied up to 131,072 cells to keep 4,096. It now builds only the cells it returns (0.56 s to 0.17 s on a live archive). This was first taken for the cause of the map gap below; it is not.
6. **A map gap named nothing** (`observation_worker`). The lane's own error was masked by the driver's `Background map admission failed`. The log now says which step was stuck and for how long, and the lane's first error.

### 9.3 Live results

All on `mcarena`, each block after a fresh server start. Squad means squad rules on; solo is the `--solo` control. Blocks before fault 1 was fixed are not listed: they compared nothing.

**2v2 PvP, `crossroads`, Red vs Green, side-balanced pairs**

| Pair | Looks | Captain | Squad wins | Solo wins | Timeouts | Squad kills | Solo kills | Series |
|---|---:|---|---:|---:|---:|---:|---:|---|
| v4 | 30 ticks | off | 4 | 8 | 0 | 9 | 17 | `20261129T003252Z`, `20261129T003658Z` |
| v5 (+ teammate health) | 30 ticks | off | 5 | 6 | 1 | 14 | 15 | `20261129T004536Z`, `20261129T005154Z` |
| v7 | 60 ticks | on | **7** | **4** | 0 | **17** | **8** | `20261129T013357Z` (5 runs, one abandoned), `20261129T013943Z` |

**3-bot raid, `vault`, `vault-raid`, 3 matches each (no arm won a raid)**

| Arm | Looks | Captain | Mean waves of 6 | Mob kills | Damage taken | Series |
|---|---:|---|---:|---:|---:|---|
| Solo | up to 200 ticks | none | 4.33 | 110 | 421 | `20261129T005754Z` |
| Squad | 30 ticks | off | 3.67 | 70 | 309 | `20261129T010704Z` |
| Squad | 60 ticks | off | 4.67 | 102 | 262 | `20261129T011542Z` |
| Squad | 60 ticks | on | 4.33 | 95 | 357 | `20261129T012511Z` |

What they support:

- **30-tick looks cost more than they bought.** Every look ends the fight op and drops a drawn bow. In the raid the squad ran 331 fights of 27 ticks on average (solo: 133 of 93), fought 14% less of each match and loosed 18% fewer arrows a tick. A kill already ends a fight by itself, so the short look bought little. Preempting a running fight when the call changes would give the reaction without the cost; it needs a cancel path in the body's fight op and is not built.
- **At 60 ticks the squad is level with solo in the raid and takes less damage** (262 and 357 against 421), and ahead in the last PvP pair. With 3 raid matches an arm and 11 to 12 PvP matches a pair, none of this is proof: the PvP pairs before v7 went the other way at 30 ticks.
- **"Captain off" in v4 to v6 was an accident**: the detached server start did not pass `.env`, so the host logged `team coordinator disabled (configured credential is unavailable)`. Those blocks measure the reflexes alone.

### 9.4 Open

- **Map observation gap after a death.** A bot's admission lane sits in `recall` for 5.6 to 5.8 s (the sqlite busy timeout is 5 s) about when it dies and is moved to the lobby; its map then fails closed, `respawn failed` and the session is reopened. It hits bots already out of the match, but it cost one run of series `20261129T013357Z`. Cause not yet named; the lane now logs its own error.
- **Enemy health for the squad's call** (`ArenaMatch` participants, Java).
- **Fight preemption on a changed call** in place of short looks.
- From section 7, untouched: consumables and spacing in raids (item 4), the `duel` navigation stall (item 6).
- `pytest-cov` is not installed, so coverage of this pass was not measured.
