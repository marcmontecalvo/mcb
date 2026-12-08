# Combat port plan — 2026-12-07

Status: plan for a Sonnet implementer. Builds on `docs/migration/combat_world_port_spec.md` and issue #75 (slice 1,
the place book, landed as b34cb7be). Rules (DECISIONS Nov 29): Java does the work, one copy, a slice ports a unit with
its tests and deletes the Python copy in the same change, no fallbacks, no Python left calling a superseded path.
Python first (DECISIONS Dec 7, #71): port what the Python did, from the code cited here.

**Progress (Dec 8).** Slices 1–3 are completed and merged to `main` (`origin/port/combat-core` deleted):
- Done: body ops `d53f667a`; 3.2 `e7e659ce`, `c5d27c8f`; 3.3 `8ab424d3`, `44309b18`, `d225585e`, `b1be447f` (sim
  zombies that strike back); 3.4a `e239bbe3` (guard decisions, burrow); 3.4b `297d47ea` (a job lends its body to
  the guard); 3.4c `467bd17f` (`GuardLayer`, `Defender`); 3.5a `e1c8b6a0` (`BodyHub` ticks the guard before jobs,
  `attack` kind registered, `defense_set`/`defense_stop` ops, `/state` carries `defense`); 3.5b `6cb1ae1e` (the
  companion drives the Java attack job and guard; Session and host guard and attack loops deleted); 3.5c
  `958c3f2c` (deleted `companion_{combat,defense,attack,pursuit,consumables,burrow}.py` and tests,
  `CompanionBody` fight wrappers and `eat_when_needed`, `jobs_client.team_claim`, `/teams?bot=` `claims`, stripped
  unwieldable `weapon` before `Directive.parse` in `TeamOps`); `#101` `a28a74db` (full fight/escape telemetry on
  `defense_step`/`job_step`, death flush in `BodyRuntime`/`GuardLayer`, `Host.status().defense.resting`, immediate
  `_stop_guard` relay); live verified (`mclab qual --fast` 16/16 PASS, `check-companion-jobs.py` 22/22,
  `combat-trial.py` 12/12 killed); merged to `main`.
- Next in `#75`: slice 4 (drop sqlite world memory).
- Known gap: a loyal trident is not thrown and recalled in Java yet (#100; FIX_PARITY_MATRIX).

## 1. Slices (dependency order)

| # | Slice | Java added | Python deleted |
|---|-------|------------|----------------|
| 2 | Teams + directive | `mcb-core/combat`: `Directive`, `TeamBook`; ops `team_set`, `team_clear`, `team_note`, `directive`, `team_claim` (transitional); `GET /teams` | `companion_team.py`, `companion_squad.py` |
| 3 | Combat: core + attack job + guard | `Weapons`, `Profiles`, `Tactics`, `UsePicker`, `Marks`, `Pursuit`, `TargetPicker`, `Tally`, `AttackJob`, `DefensePolicy`, `Guard`, `GuardAction`, `Burrow`, `Defender`, `Medic`; `GuardLayer` in BodyRuntime; `attack` job kind; `defense_set` op | `companion_combat`, `companion_consumables`, `companion_pursuit`, `companion_attack`, `companion_defense`, `companion_burrow`; Session attack and guard methods; host `Defend` |
| 4 | World memory | (none) | sqlite world memory in `companion_body`, `companion_session`, `multi_build_session`; `spatial_memory`, `spatial_archive`, `section_codec`, `pathing_grid`, `memory_policy`, `observation_worker` |

**Why not #75's attack → guard → teams.** The consumables decider and the combat tables are called from both paths:
- **Attack:** `_consume` (companion_session.py:1592), `_fight_floor` (:1618), `_recover` (:1559),
  `combat.loyal/WEAPONS/forced_tactic` (:1620-1626), `_attack_tactic` (:1763-1788), `combat.never_engaged`
  (companion_attack.py:119), `combat.RANGED` (:470).
- **Guard:** `defend → _consume` (companion_session.py:979), `_rest → _recover` (:1012), `_can_heal` (:1236),
  `combat.loyal` (:886), and `defense.decide`, a pure function that calls `combat.tactic`, `first` and
  `never_engaged` for each threat (companion_defense.py:155, :227, :234, :238).

Porting attack first leaves the Python guard calling `companion_consumables` and `companion_combat` after Java has
replaced them (two copies), or needs temporary ops threaded through a pure decider; guard first is the same in reverse.
**Slice 3 takes consumables and combat together with both callers.** No slice regresses: the Java attack job keeps
in-fight heals, splashes and buffs, and the Java guard gets the same decider.

Teams go first because TargetPicker's split, protect and flank read teammates and claims (companion_attack.py:265-340);
with teams last, Java would need pushes from a Python TeamBoard.

Slice 3 is large: one change in five commits (§3.8). Commits 3.1–3.4 add Java nothing calls yet; 3.5 wires it and
deletes the Python, and is the only commit that changes behaviour.

## 2. Slice 2 — Teams + directive

New Gradle unit:
- `settings.gradle`: `include 'combat'`.
- `mcb-core/combat/build.gradle`: `api project(':base')`, `testImplementation project(':sim')`.
- `mcb-core/companion/build.gradle`: `api project(':combat')`.
- Package `com.vulpine.mcb.core.combat`. `BodyHub` holds one `TeamBook` (hub-wide, like `PlaceBook`).

### 2.1 Python → Java map (companion_team.py)

| Python | Java |
|---|---|
| `TACTIC_MODES`, `TACTIC_MODE_SET` (:25-35) | `Directive.Mode`: AUTO FOCUS PROTECT REGROUP SPLIT KITE HOLD FLANK (lower-case on the wire) |
| `DEFAULT_TTL_S=25`, `MAX_TTL_S=300` | `Directive.DEFAULT_TTL_S`, `Directive.MAX_TTL_S` |
| `TacticDirective` (+`active`, `to_dict`, `from_args`) (:43-125) | `record Directive(mode, target, ally, At position, weapon, reason, issuedBy, createdMs, expiresMs)`; `active(nowMs)`, `toMap(nowMs)`, `Directive.parse(JsonObject, issuedBy, nowMs)` (refusals `JobPayload.bad`) |
| `DEFAULT_DIRECTIVE` | `Directive.AUTO` |
| `Session._directive`, `set_directive` (:510), `get_directive` (:516) | `TeamBook.directive(bot)` / `TeamBook.direct(bot, Directive)`; past expiry reads AUTO |
| `CLAIM_TTL_S=15`, `MESSAGE_LIMIT=40` | `TeamBook.CLAIM_TTL_TICKS=300`, `TeamBook.MESSAGE_LIMIT` |
| `BotCombatState` (:132) | `TeamBook.Claim(targetUuid, targetLabel, arena, tick)`; the snapshot reads health and position live from the body |
| `_TeamSlot` (:165) | `TeamBook.Team(members, plan, planBy, planAt, messages, roles, strategy, solo)` |
| `set_teams` | `TeamBook.set(teams, arena, mode, matchId, solo, roles)` |
| `clear_teams`, `active`, `team_names`, `metadata` | `clear()`, `active()`, `names()`, `metadata()` |
| `team_of`, `same_team`, `teammates_of`, `enemies_of`, `members_of` | `teamOf`, `sameTeam`, `teammatesOf`, `enemiesOf`, `membersOf` |
| `update_bot_state`, `clear_bot_state` | `claim(bot, uuid, label, arena, tick)`, `release(bot)` |
| `claims_for` | `claimsFor(bot, tick)` (teammates' live claims) |
| `roles_for`, `set_strategy`, `strategy_for`, `set_plan`, `record_message` | `roles(team)`, `strategy(team, record)`, `strategy(team)`, `plan(team, text, by)`, `note(team, message)` |
| `snapshot_team`, `snapshot_for`, `snapshot_all` | `snapshot(team)`, `snapshotFor(bot)`, `snapshotAll()` |
| `healths`, `squad_on`, `squad_focus`, `set_squad_focus` | **Dropped** (squad only, §2.5). `solo` stays a team flag. |
| `STRATEGY_MODES`; Python copies of `MAX_TTL_S`, `TACTIC_MODES` | Move to `companion_intents.py` (the parser's vocabulary); the op validates again. |

### 2.2 Ops

- **Added (mcb-body):** `team_set`, `team_clear`, `team_note {team, plan|strategy|message}`, `directive {mode, target,
  ally, pos, weapon, reason, ttl_s, issued_by}` (no `mode` = read; reply `Directive.toMap`), `team_claim {target_uuid,
  target_label, arena}` (null target = release; **temporary**, removed in slice 3), and `GET /teams[?team=|?bot=]` next
  to `/crews` (BodyHub.java:230).
- **Routing:** `BodyRuntime.dispatch` → `hub.teams()`, like `placeOp` (BodyRuntime.java:549).
- **`JOB_SAFE_OPS`** (BodyRuntime.java:122-123): add all five.

### 2.3 Tests

| Python test | Java test / action |
|---|---|
| `test_companion_team.py` | **Port** to `TeamBookTest`, `DirectiveTest`: set/clear, sameTeam/teammates/enemies, claim TTL, roles, snapshot keys; directive TTL, expiry to auto, mode validation, `ttl_s<=0` forever. **Drop** RLock thread-safety and dict-formatting-only tests. |
| `test_companion_squad.py` | **Drop all.** The squad is not ported (DECISIONS Nov 29); #77 restores it from git. |
| `test_companion_attack_job.py` squad tests (medic, roles, strategy focus, raid slices; ~:1074–:1350) | **Drop.** |
| `test_companion_consumables.py` `mate_mark`/`mate_heal` tests (~:440–:472) | **Drop** with `mate_mark`/`mate_heal` (only the squad medic `_support` used them). |
| `test_companion_attack_job.py` "directives publish claims" (~:885) | Stays Python with a faked `team_claim`; ported in slice 3. |
| `test_companion_host.py` board-wiring and attach-race tests (~:1403, :1755) | **Drop.** Host directive tests use a faked `directive` op. |
| Fleet, coordinator, api, mcp tests that build a `TeamBoard` | Rewrite against a fake `GET /teams` plus team ops (grep `TeamBoard` in `tests/`). |

### 2.4 Python cut-over

- `companion_session.py`: delete `_directive`, `set_directive`, `get_directive`, `team_board`, `_in_squad` (:1427),
  `_squad_plan` (:1433), `_support` (:1072) and the squad branches of `_attack_loop` (:1541, :1551, :1557-1558,
  :1597-1598, :1607-1617, :1631, :1661). Each look reads the directive from the `directive` op and the claims from
  `GET /teams?bot=`; `update_bot_state` (:1580) becomes a `team_claim`; the `finally` (:1389) a `team_claim(None)`.
- `companion_host.py`: drop the import (:47); `directive`/`set_directive` (:115-150) and the tactic intent (:349-355)
  go through the `directive` op; the host still emits the `tactic` event (companion_protocol.py:37) from its reply.
- `companion_intents.py:13`: its own constants (§2.1).
- `companion_fleet.py` (:31, :114, :388, :590-648, team chat :672-862), `companion_coordinator.py` (:233, :436-437,
  :706, :828-838; the `combat.WEAPONS` check at :732 stays until slice 3), `companion_api.py` (:280, :334-361),
  `arena_hunt.py` (:524-533), `mcb_mcp.py` (:351-403, :526, :722, :859-876): team ops and `GET /teams`.
- **Deleted:** `companion_team.py`, `companion_squad.py`, `tests/test_companion_team.py`, `tests/test_companion_squad.py`.

### 2.5 What the attack loop loses with the squad, and the seam

Lost: squad foe weights (focus, peel), the regroup walk to the leader (`REGROUP_GAIN`), the squad anchor and leash, the
medic's `mate_heal` and tipped arrows (`squad_plan.ranged`), `urgent` (capped looks at `TEAM_LOOK_TICKS`),
`set_squad_focus`, roles and strategy focus, the solo A/B control. Directives (focus, protect, regroup, split, kite,
hold, flank) are **kept**.

Seam (slice 3): `TargetPicker.hunt(..., FoeWeights weights)` with `FoeWeights.NONE`; `AttackJob` takes a `SquadHook`
(`SquadHook.NONE`) whose `plan(Look)` returns `SquadPlan(weights, walkTo, anchor, leash, ranged, urgent, heal)`;
`TeamBook` keeps `roles`, `strategy`, `solo` for #77.

## 3. Slice 3 — Combat (core + attack job + guard)

### 3.1 Base extensions (mcb-core/base)

- `Body`: add `drink(item)`, `throwPotion(item, At at)`, `escape(EscapeOrder)`, `wear()`; `Vitals.effects()` as
  `List<Effect(id, amplifier, ticksLeft)>`. `LiveBody` maps them to the existing ops (BodyRuntime.java:566-571);
  `SimBody` simulates them.
- `FightOrder`: add `At anchor`, `int leash`, `boolean allowPlayer`; `OpRequest.fight` (OpRequest.java:98-118) sends
  `anchor`, `leash`, `allow_player`.
- `FightReport`: add `hits`, `crits`, `damage`, `shots`, `ticks`, `closest` (BodyEntity.java:1008-1026 has them) and
  `reason` for a failed fight.
- `RouteReflex.HOSTILES` reads `Profiles.HOSTILE` (one copy).

### 3.2 companion_combat.py → `Weapons`, `Profiles`, `Tactics`

| Python | Java |
|---|---|
| `HOSTILE` (:13), `MOB_HEALTH`, `ANIMAL_HEALTH`, `mob_health` | `Profiles.HOSTILE`, `Profiles.health(type)` |
| `CRIT`, `CRIT_CYCLE`, `CHARGE_SPEED/CYCLE`, `SNIPE_KEEP`, `HUNT_KEEP`, `ARROWS`, `SHIELD`, `TRIDENT`, `MELEE_KINDS`, `SWING_KINDS` | `Weapons` constants |
| `Weapon` (:70), `_table`, `WEAPONS` (:132), `MELEE_RANKED` (:133), `weapon` (:140) | `Weapons.Weapon`, `Weapons.ALL`, `Weapons.MELEE_RANKED`, `Weapons.of(name)` |
| `Tactic` + `wire` (:145-160) | `Tactics.Plan(weapon, FightOrder.Tactic)` |
| `AVOID`, `Profile`, `PROFILES` (:175-217), `HUNT`, `RANGED` (:220), `never_engaged` (:228), `first` (:232) | `Profiles.of(type)`, `neverEngaged`, `first`, `RANGED` |
| `_held`, `_best`, `kill_ticks`, `_quickest`, `_fewest_hits`, `charge_first`, `_arrows`, `hunt_weapon`, `tactic` (:320), `_first_style` | `Tactics.tactic(type, inventory, loyal)` + private helpers |
| `LOYALTY`, `loyal`, `_throw`, `fists`, `RANGED_STYLES`, `ranged_tactic`, `ordered_tactic`, `forced_tactic`, `_style` | `Tactics.loyal`, `fists`, `rangedTactic`, `orderedTactic`, `forcedTactic`, `RANGED_STYLES` |
| `can_shoot` (:396) | **Dropped:** only a test calls it. |

### 3.3 consumables, pursuit, attack

| Python | Java |
|---|---|
| consumables constants `HEAL_AT`…`SUPPORT_S`; `UNDEAD`, `ARTHROPODS`, `BRUTES`, `MELEE`, `ARCHERS`, `FIRE_MOBS` | `UsePicker` constants; mob sets to `Profiles` |
| `Effect`, `Held`, `held` (:166), `Body.from_observation` | `Vitals.Effect`, `UsePicker.Held.of(inventory)`, `UsePicker.Self.of(vitals, pose)` |
| `Foe`, `ranged` (:226), `read_foe` (:238), `foes_from` (:250) | `UsePicker.Foe.of(Entity)`, `UsePicker.ranged(foes)` |
| `Use` (+`summary`), `Marks` | `UsePicker.Use(kind, item, At at, reason)` with `step()`; `Marks` |
| `_drink` … `_heal` (:406), `THROWS` (:469), `_at`/`_catches`/`_points`/`_intensity`/`_throw` (:541), `_buff` (:578) | `UsePicker` private methods |
| `decide` (:605), `can_heal` (:669), `fight_floor` (:680) | `UsePicker.decide`, `canHeal`, `fightFloor` |
| pursuit: constants, `own_speed`, `Look`, `Pursuit` | `Pursuit` (nested `Look`) |
| attack: `LOST`, `INVULNERABLE`, `KILLED`, `LOW_HEALTH`, `UNHURTABLE_MODES`, `WAITING`, `NO_MATCH`, `MATCH_OVER`, `MODES` | `TargetPicker.Pick` sealed: `Found(Victim)`, `End(outcome)`, `Waiting`, `NoMatch` |
| `Victim` (+`seen`, `label`, `hurtable`), `_entry`, `_position`, `_nearest`, `_player` (:73), `find` (:100) | `TargetPicker.Victim`, `TargetPicker.find(spec, Look, roster, self, chosen)` |
| `foes` (:132), `hunt` (:177), `THREAT` … `HOLD_ENGAGE_RADIUS` | `TargetPicker.foes(MatchView, ...)`, `TargetPicker.hunt(...)`, constants |
| `ally_position` (:265), `teammate_positions` (:282), `flank_goal` (:313), `_threat` (:342), `_victim`, `_called` (:436), `_guard` (:453), `_commit` (:485) | `TargetPicker` (camelCase) |
| `arena_here` (:507) | `ArenaMatchView.arenaHere(pose)` (mcb-body) |
| `Tally` (:519; `for_job`, `add`, `result`) | `Tally`, one per AttackJob, kept across a guard suspend |
| — | `MatchView` (mode, state, waveIndex, waves, waveMobs, participants, teamMobs); `ArenaMatchView` in the `arena` package over `ArenaMatch.status()` (:1109-1181) |

### 3.4 defense, burrow, Session, host

| Python | Java |
|---|---|
| `PLAYER`, `THREAT_DY`, `ALLY_LEASH`, `ESCAPE_NEAR`, `CREEPER_SWELL`, `WEAPONS`, `ARCHER_RANGE`, `FIGHT_RADIUS_MAX`, `_BOUNDS` | `Guard` constants; `DefensePolicy.BOUNDS` |
| `DefensePolicy` (:45; `from_config`, `changed`, `as_dict`) | `record DefensePolicy(floorHealth, threatRadius, allyRadius, baseRadius)` with `parse`, `with(JsonObject)`, `toMap` |
| `Threat`, `Ally`, `Situation`, `Action` | `Guard.Threat`, `Guard.Ally`, `Guard.Situation`, `GuardAction` |
| `threats` (:129), `fight_radius` (:164), `allies` (:171), `best_weapon` (:184), `_pressed` (:188), `decide` (:200) | `Guard` (same names) |
| burrow: `DEPTH` … `MATERIALS`, `Burrow`, `plan_burrow` (:59), `dig_in` (:100), `dig_out` (:115) | `Burrow.plan(WorldView, feet)`, `digIn(Body)`, `digOut(Body)` over `WorldView`, not Python `memory.cells` (companion_session.py:955) |
| session guard: `hunting`, `threat` (:855), `_decide` (:873) | `GuardLayer.decide(tick)`, once per tick; stands down while the job is an arena `AttackJob` |
| `defense_policy`, `_load_defense` (:832), `defense_settings` (:842) | `GuardLayer.policy` + `defense_set` op; the JSON file and config stay Python, sent at session start and on the defense intent |
| `_still_out_of_reach` (:902), `_out_of_reach`, `_base` (:908), `_base_weapons` (:913), `_crew_containers` (:933), `_burrow_plan` (:952), `_feet` (:957) | `Defender`: out-of-reach map; base from `PlaceBook` `base`/`home` (not provenance `spawn`); weapons from `ServerCrews` within `BASE_EXTENT`; `Burrow.plan` |
| `defend` (:967), `_fight` (:1107), `_escape` (:1140), `_walk_away` (:1149), `_regroup` (:1171), `_shelter` (:1178), `_arm` (:1185), `_burrow` (:1196), `_may_leave` (:1219), `_can_heal` (:1229), `_rest` (:1010), `_dress` | `Defender.step(GuardAction)`: consumables first, then the action |
| `_latest`, `_held`, `_friends` (:1026), `_consume` (:1039), `_use` (:1057, retry after `USE_RETRY_S`), `_recover` (:1094), `_fight_floor` (:1102) | `Medic.consume(look, foes, friends)`, `Medic.recover(look)`; used by `AttackJob` and `Defender` |
| `run`'s attack branch, `attack` (:1357), `_arena_name` (:1392), `_arena_status` (:1403), `_attack_foes` (:1409), `_directive_move` (:1452), `_attack_loop` (:1506), `_approach` (:1727), `_attack_over` (:1741), `_roster` (:1745), `_kiting` (:1754), `_attack_tactic` (:1769) | `AttackJob` (§3.6); `_roster` → `LivePlayers` |
| `_outcome` (:87), `_fight_step` (:97), `_stalled` (:111), `OUTCOME_FIELDS`, `STALL_CLOSED`; constants :55-172 | `AttackJob.step(FightReport)`, `AttackJob.stalled(report, distance)`; constants to `AttackJob`/`Defender` |
| `trial` (:1000) | **Stays** (lab use; out of scope) |
| host: `Defend` (session :184), `_guard` (:667), `_defend` (:683), `_guarded`, `_guarded_call`, `_rest_until`, `_defense_cancel`, the Defend arms of `_execute` (:838-850) and `_idle_tick` (:893) | **Deleted.** `GuardLayer` emits `defense`, `defense_step`, `defense_end` with the same payloads; the host relays them; `_announce` runs on `defense` (chat stays Python) |

### 3.5 Ops

- **Added:** the `attack` job kind (BodyHub constructor, next to `GotoJob.factory`); `defense_set {floor_health,
  threat_radius, ally_radius, base_radius, enabled}` replying the settings (job-safe); the `defense*` events.
- **`directive` reply** gains `weapon_dropped:true` when `Weapons.of(weapon)==null` (replaces
  `companion_coordinator.py:732`).
- **Removed:** `team_claim` (AttackJob calls `TeamBook.claim`); the Python wrappers `CompanionBody.fight`, `escape`,
  `drink`, `throw_potion`, `consume` (companion_body.py:520-640) once grep shows no other caller. The Java ops stay.
- **Kept:** `arena_list`, `arena_status` (MCP and lab).
- **Cut-over:** `companion_session.run` sends `attack` to `_java_job` (:1293) as goto does; `companion_host.py` :373
  and :1016-1023 call `defense_set`.

### 3.6 The `attack` job

Payload: `target` is one of `{mob}`, `{player}`, `{arena: name|true}`, `{}` (nearest hostile); optional `weapon`.
Refusals `bad_request`. Context: `JobContext.entities()`/`world()`, a `MatchView` supplier (mcb-body), `LivePlayers`,
`TeamBook`, `Medic`, `Pursuit`, `Tally`, `Walker` (as `GotoJob`).

Snapshot: `stage` (attacking, waiting, approaching, consuming, defending, done), `detail` (Python's progress text),
`reason`, Tally fields (`outcome`, `target`, `kills`, `hits`, `damage`, `crits`, `fights`), and `waves_cleared`,
`waves` in an arena.

`tick(now)`: at most one pending body action (fight, drink, throw, eat, walk). While it is unsettled a tick only
watches it (cancel, death, the arena walk wall). Once settled, the tick runs one **look**; every fight ends at a look,
as in Python (`FIGHT_TICKS=200`, `PLAYER_LOOK_TICKS=60`, `TEAM_LOOK_TICKS=60` under a non-auto directive):

1. **Look.** Pose and vitals (no pose: FAILED `died`); `TeamBook.directive(self)`, `TeamBook.claimsFor(self, now)`;
   `MatchView` in an arena.
2. **Pick.** Arena: `TargetPicker.hunt(view, look, chosen, held, pursuit.blocked(now), directive, claims,
   FoeWeights.NONE)`; else `TargetPicker.find(spec, look, roster, self, chosen)`. `NoMatch` → FAILED `arena X runs no
   match`; `Waiting` → stage `waiting`, `medic.recover`, wait 20 ticks (`ARENA_WAIT_TICKS`); `End(won|lost|stopped)`
   → DONE with that outcome plus `waves_cleared`, `waves`; `End(lost|invulnerable)` from `find` → DONE; `Found` → keep
   `chosen` and `pickedAt` (non-player targets), `TeamBook.claim(...)`.
3. **Consume.** `medic.consume(look, foes, friends)` with `foes = TargetPicker.foes`; a started use is the pending
   action; a refused one is retried after 100 ticks (`USE_RETRY_S`).
4. **Floor.** `base = 0` in an arena, else `policy.floorHealth`; health ≤ base → DONE `low_health`.
5. **Directive move.** `_directive_move` (regroup, protect, hold, flank) → a walk; may set the fight anchor and leash.
6. **Plan.** `floor = UsePicker.fightFloor(...)`; effective weapon = the named one, else `directive.weapon` if
   `Tactics.forcedTactic` accepts it; `kiting` = directive `kite`, or `Pursuit` against a player; plan =
   `_attack_tactic`, which can refuse: FAILED `I won't fight a X: it is too dangerous`, `I have a X but no arrows for
   it`, `I am not holding a X`.
7. **Move or fight.** Walk if distance > 24 (`ATTACK_CHASE`) or (outside an arena) the target is unseen; in an arena
   at most an 80-tick wall (`ARENA_WALK_S`), else far walks in legs. Else `body.fight(new FightOrder(uuid,
   plan.weapon, plan.tactic, radius, floor, maxTicks, anchor, leash, allowPlayer))`, radius 32 in an arena, else
   `min(32, max(threatRadius, ceil(d)+2))`; `allowPlayer` when the target is a player.
8. **Settled fight.** `tally.add(report)` and a step, then: killed → DONE `killed` outside an arena, else
   `chosen=null`; cancelled* → CANCELLED unless the reason is `guard` (§3.7); low_health → next look if `floor > base`,
   else DONE `low_health`; invulnerable → DONE; not_allowed / bad_request → FAILED `I may not attack X`; unreachable or
   a stalled timeout → walk to radius 2 (`RETRY_WALK_RADIUS`); under 10 ticks spent → wait the rest.

### 3.7 Guard layer (mcb-body `GuardLayer`, from `BodyRuntime.preTickTail`, BodyRuntime.java:290)

1. Each tick, unless disabled or resting, `Guard.decide(situation)`. A non-`none` action **suspends** the body's job
   (`hub.jobs().jobOf(bodyId)`, new `Job.suspend(reason)` / `Job.resume()`): its pending action is cancelled with
   reason `guard`, its stage is `defending`, and it is not ticked while suspended. With no job, the guard runs idle,
   as `_idle_tick` did.
2. `Defender.step` runs one step per settled action, emits `defense` (on a kind change), `defense_step`,
   `defense_end {end: clear|stopped|died, steps}`, then resumes the job; its next tick is a fresh look and its `Tally`
   is kept (as Python kept it across re-runs, `test_companion_attack_job.py:664`).
3. Stand-down: an arena `AttackJob` (Python `hunting`, companion_session.py:1383). A non-arena attack stays guarded.
4. Stop: `cancel_route` / `release` ends the defence `stopped` (`_defense_cancel`, companion_host.py:651).
5. `LiveDefense` / `Reflex` (walk-only, `under_attack`) stay; the guard runs first.

### 3.8 Tests and commit order

| Python test | Java test |
|---|---|
| `test_companion_combat.py` | `WeaponsTest`, `TacticsTest`, `ProfilesTest`. Drop `can_shoot` (dead) and `wire` dict tests. `test_combat_trial.py:981` → `WeaponsTest` "every trial tier sword/axe/spear is known". |
| `test_companion_consumables.py` (less the slice-2 drops) | `UsePickerTest`, `MarksTest` |
| `test_companion_pursuit.py` | `PursuitTest` |
| `test_companion_attack.py` (squad tests dropped) | `TargetPickerTest`, `TallyTest`; one `FoeWeights` seam test; `test_arena_allied_mobs.py` → `TargetPickerTest` |
| `test_companion_attack_job.py` (squad dropped) | `AttackJobTest` (fake `Body` and `MatchView`, scripted `FightReport`s), `AttackSimTest` (needs sim mobs) |
| `test_companion_defense.py`, `test_companion_burrow.py` | `GuardTest`, `DefensePolicyTest`, `BurrowTest` (sim `WorldView`) |
| `test_companion_session.py` guard and attack tests | `DefenderTest`, `MedicTest`; drop Session plumbing (the Defend exception, `_latest` caching) |
| `test_companion_host.py` Defend, `_defend`, idle-guard tests | Drop the mechanism tests; port "guard preempts a job and the job resumes" as `GuardLayerTest` or a sim job test |
| `test_companion_body.py` `consumables.Use` test | Drop (wrapper removed) |

Commits: **3.1** base extensions + tests; **3.2** Weapons, Profiles, Tactics, UsePicker, Marks, Pursuit + tests;
**3.3** TargetPicker, Tally, MatchView/ArenaMatchView, AttackJob + tests (not registered); **3.4** Guard,
DefensePolicy, Burrow, Defender, Medic, GuardLayer, `Job.suspend` + tests (not wired); **3.5** register `attack`, wire
GuardLayer, `defense_set`, remove `team_claim`, cut the Python callers, delete the Python modules and tests, update
`mcb-core/companion/API.md`.

## 4. Risks (behaviour the Java lacks today)

1. **No guard preemption of Java jobs.** The host halts and re-runs jobs from Python polls (companion_host.py:637-726,
   :838-850; companion_java.run_job); `Reflex` acts only inside a walk (nav/Reflex.java:40-61); `Job` has no
   suspend/resume.
2. **`FightOrder` lacks anchor, leash, allowPlayer** (FightOrder.java:14; OpRequest.java:98-118), though `FightLogic`
   parses them (FightLogic.java:19, :33-59, :66). Without them player attacks are refused `not_allowed` and hold and
   protect lose their leash.
3. **`FightReport` is kills, killed, where only** (FightReport.java:10). The Tally needs hits, crits, damage; `_stalled`
   needs closest, shots, ticks (companion_session.py:111-121); the data exists at BodyEntity.java:1008-1026.
4. **`Body` lacks drink, throwPotion, escape, wear, effects** (Body.java:13-90; Vitals.java:7); the ops exist
   (BodyRuntime.java:566-571).
5. **Arena status is package-private** (`ArenaMatch.status()`, `state()`, ArenaMatch.java:1109, :47): `ArenaMatchView`
   lives in `com.vulpine.mcb.arena`, or `ArenaRuntime.status(JsonObject)` (:277) becomes public.
6. **New ops must be job-safe** (`JOB_SAFE_OPS`, BodyRuntime.java:122-123), or a mid-fight directive is refused.
7. **Avoid list incomplete.** `FightLogic.avoidType` knows only creeper and warden (FightLogic.java:78) against the
   `PROFILES` avoid list (companion_combat.py:175-217): pass the Profiles avoid set in, or AttackJob filters first.
8. **Burrow read Python world memory** (`memory.cells`, companion_session.py:955): `WorldView` must expose fluids and
   solidity for the `SEALS`/`OPEN` checks.
9. **Base weapons came over HTTP** (`/crews`, companion_session.py:913-950): Java reads `ServerCrews` directly, within
   `BASE_EXTENT` of the `base`/`home` place.
10. **Look granularity.** Python re-picks only between fights (60/200-tick fights). Keep that; no per-tick retargeting.
11. **Hostile list copies.** `RouteReflex.HOSTILES` (BodyEntity.java:464) mirrors Python `HOSTILE`; read
    `Profiles.HOSTILE`.
12. **The sim has no hostile mobs, potions or arena match.** `AttackSimTest` and `GuardLayer` sim tests need sim mobs
    and a fake `MatchView`; budget it in commit 3.3.
13. **Events and steps.** Python `progress(step=...)` emits `job_step` events (fight and use steps). The Java job must
    emit the same step maps, or MCP `wait_events` and raid analysis lose them.
