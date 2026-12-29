# Arena runtime

A fixed, protected fighting space the lab builds from a plan, then runs wave or team matches in.
Java: `mcb-body/.../arena/` (a second entrypoint, `ArenaMod`, and its own mixin config
`mcb-arena.mixins.json`, in the same jar). Python: `src/mclab/arena/client.py` (plans, waves, a standalone
bridge client), `src/mclab/arena_cli.py` (`mcplay arena ...`), and the `CompanionBody.arena_*`
wrappers. Op contracts: [BODY_ACTION_OPS.md](BODY_ACTION_OPS.md#arena-ops).

Arena ops are admin ops that need **no body, run or episode**: the bridge dispatches them at the top
of `admit`, before identity and sequence checks, so `mcplay arena` works beside a running session.
The registry is `mcb_arenas.json` in the world root (saved atomically).

## Plan

```json
{"schema": 1, "name": "vault", "size": [sx, sy, sz],
 "fills": [{"from": [0,0,0], "to": [sx-1,sy-1,sz-1], "block": "minecraft:air"}],
 "markers": {"teams": {"red": {"pads": [[x,y,z]], "entry": [x,y,z]}},
             "mob_spawns": [[x,y,z]], "spectator": [x,y,z]},
 "capacity": {"teams": 2, "per_team": 4, "mobs": 15}}
```

Coordinates are local to the min corner (`origin`). Fills apply in order. **The first fill clears
the whole bounds to air**: the arena owns its bounds, and a build overwrites whatever stood there
(only a bounds already held by another arena is refused). Unknown top-level keys are ignored. The
plan is validated entirely (blocks, markers inside the bounds, capacity) before a single block is
placed, by the one validator in `mcb-core/arena` (`core.arena.plan.PlanValidator`: structure, markers,
capacity, sealing, roofs, light, reach for a player and a ravager, spawn distance; the rules are in
[ARENAS.md](ARENAS.md)); a plan with problems is refused with `bad_plan` and the problem list.
Where a plan comes from:

- **A design.** `arena_build {design: "vault", params?, at?}` builds the plan `core.arena.design.Designs`
  generates (`vault`, `duel`, `hall`, `crossroads`, `crash_site`; `params` are the design's keyword
  parameters, bad ones refuse with `bad_params`, an unknown design with `unknown_design`). The design
  `custom` is laid out from the dashboard form's numbers; its `params` need a `name` ([ARENAS.md](ARENAS.md)).
  `arena_plan {design, params?}` returns the same plan and its validator problems without building
  anything (`mcplay arena plan` and the previews use it).
- **A plan file.** `arena_build {plan: {...}, origin?, name?}` for experiments. Exactly one of `plan` and
  `design` is given, `params` only with a design.
- **Where it stands.** `origin` (or a design's `at`) is the min corner. With neither, the arena takes
  the first free slot east of the lobby (`Slots.originFor`: `MAX_FOOTPRINT + 64` apart, never overlapping
  a registered arena); an arena already registered keeps its origin.

Files live in `arenas/<name>.json` for the offline readers (the dashboard's arena help, the lobby's map
list); they are **generated from the Java designs** (`gradlew -p mcb-core :arena:generateArenaPlans`,
which `DesignFilesTest` keeps current) and carry a `description`. Wave presets in `arenas/waves/`
(`vault-raid`, `mixed-10`).

States: `building` -> `built`; `clearing` (restore on remove); `incomplete` (a build or clear was
interrupted by a restart: remove it, then build again). Only a `built` arena can start a match.

## Protection (always on, every player, fake players included)

Inside an arena's bounds:

- no block is broken or placed; no bucket, flint and steel, fire charge or bone meal; no entity
  items (boats, minecarts, armor stands, spawn eggs) are used;
- explosions destroy no arena block; fire does not spread or burn (it is frozen), and fire outside
  within 4 blocks is put out; mobs break no blocks (endermen, silverfish, door breakers, `Mob`
  breakers);
- the body's own `place_block`, `use_block`, `break_block` and scaffold ops fail with
  `arena_protected`;
- no natural spawns. Allowed: wave mobs (tag `mcb_arena:<name>`), mobs made by a wave mob (adopted
  by spawn reason, parent type and a 32-block range, so riders, splits and summons count), tamed
  pets and `mcb_trial` mobs. Everything else is discarded and counted in `blocked_spawns`.
  Stale wave-tagged mobs are removed at startup and when loaded while no match runs.

Opening doors, chests and other plain `use` of blocks stays allowed; only placing and the items
above are refused.

Not covered: pistons and dispensers, water or lava flowing in from outside, lightning, farmland and
turtle-egg trampling, and `/` commands run by an operator.

## Matches

`mode: "waves"`: the participants all fight on one side. Each starts on a pad (every team marker's
pads in plan order, so the sealed arenas need no door) facing the centre; players share pads when there are more of them than pads, and more than
`capacity.teams * capacity.per_team` is refused (`over_capacity`). Code: `ArenaLogic.wavePads`.
Team players share their team's pads the same way.

Limits (`PlanLimits`): 8 teams (red, blue, green, yellow, purple, aqua, orange, white), 32 players a
team, 64 in a match, 4 players to a pad. Every built-in design gets pads for all 8 teams
(`StartPads`, markers only), and an arena built before that takes its design's pads and capacity at
server start (`ArenaRecord.refresh`). A wave is a `{mobs: {type: count}, delay_ticks}`; mobs spawn round-robin over the
`mob_spawns` markers (room-checked, `COMMAND` spawn reason), are persistent, and are retargeted to
the nearest live participant every 10 ticks. `capacity.mobs` is how many wave mobs are alive at
once, not a wave's size: a bigger wave spawns the cap when it starts and the rest as wave mobs fall,
kinds taking turns so it stays mixed; mobs a wave mob made (vexes, reinforcements) take places too
(`ArenaLogic.WaveFeed`). The wave is cleared when none is alive and none is queued. Only an arena
with `capacity.mobs` 0 refuses waves (`over_capacity`). `delay_ticks` counts from the match start for wave 0
and from the previous wave being cleared afterwards. Won when the last wave is cleared; lost when no
participant is live (alive, online, same level, inside the bounds). Mobs are discarded when the
match ends.

Litter (dropped items, experience orbs, arrows and other projectiles, potion clouds) is cleared
from the bounds when a match starts and when it ends, while its chunks are still held
(`arena_cleared` when there was any), and litter that loads from a chunk file inside an arena
whose match is running is refused: it was left before chunk holding kept it loaded. Players dying
inside a registered arena (or in a running match) never drop items or experience onto the floor
(`PlayerDeathMixin`, `ServerPlayerRespawnMixin`): their inventory is cleared on death unless the
match was started with `keep_inventory: true` ("Keep what they carry"), in which case their
inventory and experience are restored on respawn. Intentionally thrown items, arrows and potion
clouds stay for the match and are swept when it ends.

`mode: "teams"`: players go to their team's pads, a scoreboard team `mcb_<8 hex>` per arena team is
made with friendly fire off, and it is removed afterwards. Each name (over the head, in the tab list
and in chat) gets a square in the team's colour before it, `■ Ann`; the name itself keeps its
normal colour, since red or blue text reads badly (`ArenaLogic.nameTag`: the team has no colour of
its own, the square is its prefix).
Won by the last team with a live member; `draw` is a loss with winner none.

### Boards and recaps

The sidebar is drawn as a table: each line is a score holder whose display name is the text and
whose fixed number format is the value; the scores only order the lines (`ArenaBoard`). Layout is
pure and shared by every board, and it lives in `mcb-core/arena`
(`com.vulpine.mcb.core.arena.standings`: `MatchBoard`, `SeriesBoard`, `Recap`, `Fit`, `Palette`),
with no Minecraft types. Every board fits the sidebar's 15 lines (`Fit`): each head line stays, and
players share the rest round-robin, with "+n more" closing a team that cannot show everyone. That
covers 1v1, 8v8, and 50 mobs against 7 players. Python sends no layout and does no fitting.

- **The live match board** (`mcbk_<8 hex>`, one per arena), titled "Kills · Match 2/5" (or the
  arena's name outside a series):
  - When the match has waves: "Wave 2/5" and "Mobs left 13" first.
  - Sided modes: each team in its colour with how many are up and the team's kills, then its
    players by kills.
  - Co-op: everyone by kills.
  - A downed player is grey and struck through. The board redraws on every kill and down, and
    every 5 ticks, sending only the lines that changed.
- **When a match ends**, its board **stays up** with its final state, retitled "Red wins! · 2/5",
  "Victory!", "Defeated", "Draw" or "Stopped". It used to vanish, so a kill made on the last blow
  never showed.
- **The after-action table** is sent to chat for everyone in the arena's world and the
  participants (`Recap.table`; the mod's `ArenaMatch` sends it):
  - **Header.** "Match 2 of 5 · Red wins! · 1:42". A lone match drops "1 of 1": "Stopped · 1:09".
  - **Columns.** Kills, Downs, Dealt, Taken and Healed, right-aligned under gray titles.
  - **Rows.** In a team game, each team's row of totals comes first, bold in its colour, with its
    players indented under it in the team colour. In co-op, every player is listed in white.
    Players are ordered by damage dealt.
  - **Numbers.** Whole numbers, coloured by column: kills white, downs red, dealt yellow, taken
    gray, healed green. A zero is dimmed.
  - **Top damage.** The top dealer's damage is gold and bold, and the row ends in a gold ★. The star
    sits after the last column: it isn't an ASCII glyph, so its width can't be measured.
  - **Hover.** Hovering a row shows the exact figures to a tenth, and kills split into mobs and
    players.
  - **Alignment.** Chat uses a proportional font. Every word is measured in the default font's
    advances (a glyph plus one pixel, one more when bold), and the gaps are padded with spaces
    (4 px) and bold spaces (5 px). Padding is exact for any gap from 12 px; the minimum gap of
    8 px is a pixel off only at 11.
  - **Width.** 8-a-side with 16-character names fits the default 320 px chat.
  - **Limits.** A client that forces the Unicode font sees the columns slightly off.
- **The series is the mod's.** Each match of a series starts with `series {id, match, of}`; the mod
  keeps one `SeriesRecord` per id (`ArenaRuntime.seriesRecords`) and adds every finished match to it
  (`ArenaMatch.recordInSeries`: outcome, winner, reason and each player's tally). A match whose id
  is known and whose number is above 1 continues that record; a different `of` or mode under the
  same id is refused (`bad_request`). A match 1 starts a fresh record.
- **Between the matches of a series** (`of` above 1), 5 seconds after a match ends (so its own final
  board is read first) the mod puts the **series board** on the sidebar (`mcbs_<8 hex>`, one per
  arena): "duel · 2 of 5 played" (then "final"), each team's wins with its players' series kills and
  a draws line; in co-op, the matches won and everyone's kills. The next match's start takes it down.
- **At the series' end** (the last match played, or a series match that ended `stopped`) the mod
  sends everyone's totals to chat in the same table, under "duel · final standings" and the score
  "Red 3 · Blue 2 · 1 draw" (or "Won 3 of 5"; "stopped after 3 of 5" when it ended early). The server
  log keeps each series board and the standings as text (`series <id> board: ...`, `PlainText`). A series
  that Python abandons (a human or bot never ready for the next match) draws no final table: the
  mod cannot tell it from a pause.
- **The totals are reported**, not recomputed by Python: `arena_status`'s `match.series` and the
  match-end event's `series` carry `{id, arena, mode, of, match, played, finished, teams, wins,
  draws, won (co-op), runs, players}`, where `players` maps each name to `{team?, matches, wins,
  kills, mob_kills, player_kills, deaths, damage_dealt, damage_taken, healing}`. The hunt's results
  file `summary.players` is that map.
- **A single match** (`of` 1) keeps its own final board and recap.
- The match and series boards are swept at server start, like the teams.

What counts (`ArenaLogic.Tally`, fed by `LivingStatsMixin` and `HealEffectMixin`):

- **Dealt and taken.** A hit is the health plus absorption the entity really lost across
  `LivingEntity.hurtServer`, so armour, enchantments, a blocked blow and overkill are already
  counted (a killing blow counts what was left, also for a Carpet fake player, which refills its health
  inside `die`: `ArenaLogic.healthLost`).
  - It is *taken* by a participant, whoever hit them.
  - It is *dealt* by a participant (`DamageSource.getEntity`, so an arrow or a thrown trident or
    potion is its owner's) only to a wave mob or an enemy.
  - A fall, your own splash, a teammate's stray hit and a hit on anything else are never dealt.
- **Healing** is what `heal` really gives back, capped at the missing health.
  - Instant health from a potion counts for whoever drank or threw it (the effect's indirect
    source), when that is the healed player or a teammate.
  - Any other heal (regeneration, food) counts for the healed player themselves.
  - Healing an enemy counts for nobody.
- **Downs** are deaths in the match.

## Lobby ops

- `arena_recap` (gone in protocol 12) and `arena_board` (gone in protocol 13) have no successor: the mod draws the
  after-action tables from its own tallies and the lobby's sidebar from the lobby's state.
- `arena_lobby_view` (gone in protocol 14): the lobby lives in the mod, so nothing sends its state.
- `arena_lobby {do, …}` (protocol 14) is the one op for the lobby. See [The lobby](#the-lobby).
- In these ops, an unknown field is refused (`bad_request`).
- `arena_start` takes `series: {id, match, of}` (protocol 12; `id` 1–64 characters of letters,
  digits and `_ . : -`, 1 ≤ match ≤ of ≤ 1000): the series' record, board and final table.

### The lobby

The lobby (seats, host, settings, ready check, countdown, results) is `core.arena.lobby.Lobby`, ticked by the mod
on the server thread. Clicks, signs, `/mcb lobby` and G act on it directly, with no Python in between. It lives in memory: every
server start is a new lobby with the default settings.

**The match** starts in the mod too. When the countdown ends, `LobbyMatch` builds the arena if it does not stand yet, starts
a series of one match (see [Series](#series)) and follows it to the results screen. The record of what was played goes to
`runtime/instances/<instance>/matches/lobby-<UTC stamp>.json` (`-Dmcb.arena.matches`; without the property,
`mcb_matches` in the world folder). A match between people needs neither the companion host nor the dashboard.

Only the bots run in the companion host. It and the dashboard talk to the lobby through `arena_lobby {do, …}`
(`ArenaClient.lobby`):

| `do` | who | fields | answer |
|---|---|---|---|
| `state` | the dashboard | none | `{lobby: snapshot}` |
| `act` | the dashboard | `player`, `payload`, `operator?` | the action's result; a refusal is `{ok: false, code, message, revision}` |
| `fleet` | the companion host | `lobby`, `done`, `bots: [{id, ready, error?}]`, `names` | the work still to do: bots to add, restart or remove, each with a `seq` |

- **Reports.** `arena_lobby_link.LobbyLink` reports when something changed and at least every 5 s. The mod's event
  `arena_lobby_wanted {work}` makes it report at once when there is work.
- **Orders repeat until done.** An order is in every answer until a report's `done` reaches its `seq`, so
  a lost answer or a restarted host loses nothing. `lobby` is the id of the lobby those numbers count for; a restarted
  server has another one and counts from 1 again.
- **A silent host.** After 15 s without a report the host counts as gone: its bots are not ready and a bot asked for is
  refused with "The companion host isn't running, so no bot can start." A match being played goes on, but a
  host that comes back takes its bots up anew, which takes them out of that match.
- **The dashboard** only reads and acts (`arena_lobby_api`, behind `/api/lobby`); its Start is the same action as the
  one in the game.

### Protocol check

The mod refuses a request field it doesn't know. A lab newer than the installed mod would
otherwise fail a match only after everyone had typed `/mcb ready`. This happened once: the
`series` field reached an older mod, and the match ended at once.

- **What the mod reports.** `arena_list` returns `protocol` (`ArenaLogic.PROTOCOL`). A mod from
  before the check reports nothing, which counts as 1.
- **What the lab expects.** `mclab.arena.client.PROTOCOL`. A test keeps the two numbers equal.
- **When to raise it.** Raise both together whenever an op is added or a request gains or changes
  a field. Protocol 2 added `arena_board`, `arena_say` and `series`. Protocol 3 replaced
  `arena_say` with `arena_recap`. Protocol 4 added `arena_start`'s `keep_inventory`. Protocol 10
  (arena slice 2) added `arena_plan` and `arena_build`'s `design`, `params` and `at`, made `origin`
  optional (the first free slot), and put the validator on every build. Protocol 11 (arena slice 1)
  added `arena_kits` and `kits` / `roles` on `arena_start` and `arena_kit`
  (see [Kits and roles](#kits-and-roles)). Protocol 12 (arena slice 3)
  made `series` `{id, match, of}`, gave `arena_board` sections and removed `arena_recap`. Protocol 13 (arena
  slice 4) made `arena_lobby_view` carry the lobby's `state` instead of finished screens, and removed `arena_board`.
  Protocol 14 (arena slice 5) replaced `arena_lobby_view` with `arena_lobby`. Protocol 15 (arena
  slice 6) added `arena_series` (see [Series](#series)). Protocol 16 took the match out of `arena_lobby` (`complete`,
  `fail` and the report's `match`): the mod plays the lobby's match itself.
- **Where it is checked.** Every match is checked before it starts:
  - The dashboard's Start checks before it launches the script, and shows the error on the run.
  - `arena-hunt.py` checks before it builds the world or asks for the series
    (`ArenaClient.require_protocol`).
- **The errors.** An older mod fails with `mod_outdated` and the fix: stop the server, run
  `mcarena mod-install`, start it again. A newer mod fails with `lab_outdated`.
- **Later refusals.** After the check passes, a request the server refuses is a fault, not a
  version gap (a series id reused with a different size, say, is `bad_request`).

### Waiting for players

A series (see [Series](#series)) waits on the server before **every** match, not only the first
(`ReadyCheck`): until every named player is online and every human among them is alive and has typed
`/mcb ready` (or `ready` alone in chat) since the wait began. Bots need only be online. Each human is
whispered how to start when they join; one who leaves must be ready again. A ready player hears who is
still awaited, and everyone hears "Everyone is ready: the match starts." Later matches greet with "Arena
duel, match 2 of 5, is waiting for you". After the timeout (`ready_timeout_s`, 900 by default) the series
fails with `players_not_ready`, naming who did not join, respawn or type ready. The dashboard and
`arena-hunt.py` wait before the first match too (`wait_first: true`), `mcplay arena start` only with
`--ready-timeout S`; a lobby match does not (its players already readied up in the lobby).

A human on the death screen is not ready: the wait says "Waiting for Ann to respawn." A ready typed while
dead counts once they are back. Before this, a player killed in match 1 was still dead when match 2
started: their team counted as out at once (matches 2-5 "won" in 0.2 s), and the start's kit healed the
dead player, so the game took them for alive and ignored their respawn click. `arena_start` and
`arena_kit` also refuse a dead participant (`participant_dead`), and `arena_start` an offline one
(`participant_offline`); a dead player is never healed or moved.

Joining players start at the world spawn exactly when it lies inside a built arena (the arena
server's lobby; `SpawnFinderMixin`, `ArenaLogic.keepsSpawnExact`). Outside adventure mode the game
otherwise searches the spawn's column from the top down and stands them on the lobby's roof.
Bots do not wait on that cell: one that joins in the lobby, or comes back from a match, goes to a free
one of the lobby's sixteen pads (`LobbyPads`, `ArenaLobby.toPad`). It is moved only then, so a bot that
is following someone or was sent somewhere in the lobby is left alone.

Chunks are forceloaded while a build or match needs them (refcounted; chunks someone else forced
are never released). Each arena persists the chunks it forced, so a crash is cleaned up at the next
start.

## Events (`/events`, source `fabric_start`)

| Event | Data |
|---|---|
| `arena_build_progress` | `name, kind (build/restore), percent, placed, total` (about every 20 ticks) |
| `arena_built` | `name, ticks, cells, bounds` |
| `arena_build_aborted` | `name, ticks, reason` |
| `arena_removed` | `name, restored` |
| `arena_match_started` | `name, mode, participants, waves` or `teams` |
| `arena_wave_started` | `name, wave, waves, size, mobs, queued, failed` (`mobs` spawned now, `queued` waiting for room) |
| `arena_wave_cleared` | `name, wave, waves` |
| `arena_cleared` | `name, litter` (entities cleared when a match ended) |
| `arena_match_won` / `arena_match_lost` / `arena_match_stopped` | `name, mode, winner?, reason?, waves_cleared, waves, kills` (per player: `mobs, players, deaths, damage_dealt, damage_taken, healing, team?`), `team_kills?, duration_ticks, series?` (the series record with this match in it, as in the status) |

Acks are `<op>_done` / `<op>_failed` (`reason`, `detail`) carrying `request_sequence` and
`request_id`. Failure reasons: `bad_request` (a malformed request or waves), `not_allowed` (a
forbidden mob such as the ender dragon), `bad_plan`, `bad_block`, `overlap`,
`unknown_arena`, `unknown_dimension`, `arena_not_ready`, `match_running`, `no_match`,
`no_mob_spawns`, `over_capacity`, `unknown_entity`, `not_a_mob`, `participant_offline`,
`participant_dead`, `no_participants`, `duplicate_participant`, `busy` (at most 4 jobs at once), `internal`.

## Status shape (`arena_status`)

```json
{"name": "vault", "dimension": "minecraft:overworld", "state": "built",
 "origin": [..], "size": [..], "bounds": {"min": [..], "max": [..]},
 "capacity": {"teams": 2, "per_team": 4, "mobs": 15},
 "teams": {"red": 2}, "mob_spawns": 4, "spectator": [..], "match_state": "running",
 "build": {"name": "vault", "kind": "build", "percent": 40, "placed": 1, "total": 3},
 "blocked_spawns": 12,
 "match": {"name": "vault", "mode": "waves", "state": "running", "ticks": 340,
           "wave_index": 1, "waves": 3, "next_wave_in_ticks": 0, "spawned": 9, "killed": 4, "queued": 6,
           "wave_mobs": [{"uuid": "..", "type": "minecraft:zombie", "position": [..], "health": 20.0,
                          "velocity": [vx, vy, vz]}],
           "participants": [{"uuid": "..", "name": "Ann", "alive": true, "team": "red",
                             "mob_kills": 2, "player_kills": 1, "deaths": 0,
                             "damage_dealt": 34.5, "damage_taken": 12.0, "healing": 8.0}],
           "teams_alive": {"red": 1},
           "series": {"id": "20261220T101500Z", "arena": "vault", "mode": "teams", "of": 5,
                      "match": 2, "played": 2, "finished": false, "teams": ["red", "blue"],
                      "wins": {"red": 1, "blue": 1}, "draws": 0,
                      "runs": [{"match": 1, "outcome": "won", "winner": "red"}],
                      "players": {"Ann": {"team": "red", "matches": 2, "wins": 1, "kills": 3, ..}}}}}
```

`build` appears only while a job runs; `match` only after a match has started (it keeps the result
after the end). A finished match reports `state` won, lost or stopped with `reason` and `winner`.
Waves mode carries `wave_index`, `waves`, `next_wave_in_ticks`, `spawned`, `killed`, `queued`, `wave_mobs`;
teams mode carries `teams_alive`. A wave mob's `velocity` is its motion this tick in blocks per
second (the bot leads a thrown splash with it).

A match started with `kits` or `roles` also carries `kits` (the plan, below) and, once a player has
come back from a respawn in a new kit, `kit_rerolls`: a list of
`{player, respawn_index, kit_id, kit_name}`.

## Kits and roles

The kit library, the validator and the resolver live in `mcb-core/arena` (package
`com.vulpine.mcb.core.arena.kit`, no Minecraft types); `ArenaKits` and `ArenaMatch` in the mod run
them. Python holds none of the rules: the dashboard and the lobby ask the mod.

- **Store.** `runtime/arena-kits.json`, one file shared by every instance (the supervisor passes
  `-Dmcb.arena.kits=<path>`; without the property the mod keeps `mcb_arena_kits.json` in the world).
  Written atomically; the ten built-in classes are read-only: fighter, archer, tank, skirmisher, plus the move kits aeronaut (elytra + 64 rockets), breacher (Density/Wind Burst mace + wind charges), diver (Riptide trident), blinker (ender pearls), lancer (Lunge spear and an iron sword) and paladin (fully enchanted diamond set). Kits may carry elytra, firework rockets (max 64), ender pearls (max 16) and the `lunge` enchant.
- **`arena_kits {action, ...}`** (protocol 11). Actions: `list` (`catalog?`, `include_compiled?`), `get`
  (`id`), `catalog`, `check` (`kit`: validates and scores without saving), `create` (`kit`), `update`
  (`id`, `kit`), `delete` (`id`), `duplicate` (`id`, `name`, `new_id?`, `description?`, `tweak?`:
  `add_items`, `remove_items`, `enchant_tweaks`). Reads answer `arena_kits_done`; a refusal is
  `arena_kits_failed` with `reason` (`not_found`, `readonly_builtin`, `duplicate_id`, `invalid_kit`,
  `bad_request`) and, for a kit that breaks a rule, `issues`, each naming the entry and the rule.
  Python: `ArenaClient.kits` and the `list_kits` ... `duplicate_kit` helpers; the dashboard's
  `/api/kits*` routes (`mclab.arena_kit_api`) map them to 200/400/403/404/409 and answer 503
  `arena_unavailable` while the arena server is down.
- **Rules.** One catalog and rule table (`Limits`), three profiles: `LIBRARY` (saved kits: at most 36
  slots, 4 enchantments per item, 4 weapons, 128 arrows, 64 food, 8 golden apples, 6 potions, name 40
  and description 200 characters), `GIVE_LIST` (a raw `arena_kit` give list, the old `KitPolicy`: 6
  weapons, 16 potions, each entry one stack, slots not counted) and `ROLE_PRESET` (a bundled preset:
  the give list's legality, each entry at most one stack of 64, no aggregate caps). Spear
  enchantments are legal.
- **`arena_start {kits?, roles?}`.** `kits` is `{mode, kit?, team_kits?, player_choices?, pool?,
  reroll_on_respawn?, seed?}`; `mode` is `uniform` (`kit`, default fighter), `team_kits`,
  `class_picker`, `everyone_random` or `player_choice`; `"random"` as a kit id rolls from `pool`
  (default: every library kit). `roles` is `{players: {name: role}, preset?}`; roles are `vanguard`,
  `striker` and `medic`, the preset is a bundled name (`raid`, `raid-diamond`, `raid-iron`, `raid-mobility` (elytra + rockets, mace + wind charges, Riptide, pearls, Lunge spear), `raid-stocked` (the raid kit with 64 golden apples each); default
  `raid`), and a role player's kit is `role:<role>`. The mod validates every kit and the roles
  first (`invalid_kit` with `issues`, `invalid_roles`, `unknown_preset`, `invalid_mode`,
  `invalid_choice`, `invalid_seed` for a negative seed), then dresses
  humans and bots in one step after the participants are placed, before the start snapshots. The
  reply carries `kits`: `{mode, seed, pool, reroll_on_respawn, shared_kit, recap_summary,
  assignments: {player: {kit_id, kit_name, random_rolled, ...}}, roles?, role_preset?}`.
- **Respawns.** With `reroll_on_respawn` a player coming back from a reserved respawn is dressed in a
  fresh kit (the same mode's rule, a seed from SHA-256 of `seed:player:respawn_index`), bots and
  humans alike, and the roll is appended to `kit_rerolls`. A reroll that fails is logged and the
  player gets the match-start snapshot back.
- **`arena_kit {players, kit | kits?, roles?}`** dresses players now: either `kit`, a raw kit
  (`{give, clear_inventory?, heal?, wear?}`, held to the `GIVE_LIST` profile), or a `kits` and / or
  `roles` config the mod resolves for just these players; not both ways at once.
- **Dealing the RNG.** The generator is SplitMix64 (`KitRng`): the same `seed` gives the same kits
  on any machine. An omitted `seed` is drawn from the clock and reported in the plan.

## The bot's hunt

`attack {arena: NAME}` (or `arena: true`, the arena the bot stands in; in chat `/mcb attack arena`)
is the bot's hunt mode. Each look reads `arena_status` and takes the live wave mob with the least
distance / `THREAT` weight (evoker 3, witch 2.5, others 1: casters first, since what they do goes
on while they live), wherever it is in the bounds. The one already chosen is kept while it lives,
unless a mob of greater weight comes out ahead (`TargetPicker.THREAT`). Vault raid
20261124T044539Z died three times in wave 4 sniping the nearest pillager while the witches'
splashes and poison did 100 of the damage. If the body does not see it,
the bot walks to it; otherwise one `fight` op runs against it with the usual tactic. Between waves
the bot eats if it needs to and waits. The job ends only with the match (`won`, `lost`, `stopped`),
with the job's kills, hits and damage plus `waves_cleared`. Inside a hunt there is no threat
radius, and `GuardLayer` stands down: the hunt is the defence. The fight has no health floor, because
the arena has no shelter and a match is lost only by dying. The bot must be a participant (the
default is everyone inside when the match starts). A wave mob within 24 blocks is fought even when
the body's short entity sensor (8 blocks) misses it: the status places it and the fight op tracks
it by uuid. A mob `Guard` would avoid (a ravager with only a sword) is fought with the best melee
weapon held (`Tactics.orderedTactic`). Each fight lands as a `job_step` event (weapon, target
type, `hurt_by`, `killed_by`). Code: `TargetPicker` (`mcb-core/combat`), `AttackJob` (`mcb-core/companion`), `GuardLayer`.

Food and potions (`UsePicker`, carried out by `Medic`): before every fight the hunt asks what the moment
calls for, with every wave mob as a foe and the players in sight as friends no harmful splash may
reach. A use is a step of its own (`action` eat / drink / throw, `purpose`, `potion` or `item`).
While a heal is held (a healing or regeneration potion, a golden apple) the fight breaks off at
`HEAL_AT` (10 health) so the bot heals and fights on; the "no floor" rule applies once nothing heals.
Between waves it eats to a full bar, which regenerates fastest. A use the body refuses waits
`USE_RETRY_S` before it is tried again. A thrown splash marks its targets in flight for `FLIGHT_S`
(1.5 s), so no second potion follows it at a mob the first may already have killed; a heal marks
the bot itself the same way (from the op's end), so no second heal follows one its health does not
show yet. The rules are in [COMBAT.md](COMBAT.md#food-and-potions).

Every walk in a hunt (a chase past 24 blocks, or toward a mob the fight op found unreachable) is
one `walk_to` under `walk_wall(ARENA_WALK_S)` (4 s), never `walk_far`'s legs: a walk cannot heal or
fight back, and the look after it can. Run 20261124T040230Z died in a 29 s walk toward an
unreachable vindicator with five heals held. Damage the bot did to itself (its own splash) is
counted as `self:<id>` in `hurt_by` and `killed_by`.

A harmful splash is aimed where its targets will be when it lands (0.6 s on, by `velocity`; a
melee mob of unknown course is taken to be charging), and never along a line some foe would catch
it on nearer than 4.75 blocks, since the lowest arc flies 1 to 1.6 blocks up all the way and its
splash would take the bot. No harmful splash flies while a vex or phantom is within 8 blocks. The
vault raid 20261124T043026Z showed both: its own harming took it for 4 and 3. The body also clips the
predicted flight against the blocks and refuses the throw (`blocked`) when it would break on one within
4.75 blocks of its feet: raid 20261124T045928Z took 10 from a harming splash that broke on a block in
front (the policy sees mobs, not blocks; the body sees both). The same raid's
fight op refused a vex as a pet (a vex is `OwnableEntity`, its evoker the owner); a pet is now
owned and not hostile (`ActionLogic.pet`).

### Series

A series is the same match played `matches` times. **The mod runs it** (`core.arena.series`, ticked by
`ArenaRuntime.tickSeries`): it waits for the players ([Waiting for players](#waiting-for-players)) and for
busy bots to be free, hands out the kits, heals, starts the match, gives every bot its attack job and its
team, sends a bot again when the match brings it back, samples once a second, ends the match and starts the
next. Whoever asked for it only reads; if they go away, the series plays on.

| `arena_series` | |
|---|---|
| `{do: start, id, match, kit?, solo?, bots?, ops?, matches?, wait_first?, ready_timeout_s?, timeout_s?}` | `match` is an `arena_start` request without `series` and `keep_inventory`; `bots` names the roster's bots; `kit` dresses whoever the match itself does not. Refused with `series_running` or `series_exists`. |
| `{do: status, id, next_note?, next_row?}` | `{id, arena, state, error, match, of, playing, notes, next_note, rows, next_row, summary}`; `state` is `running`, `finished`, `failed` or `stopped`. Pass back `next_note` and `next_row` to get each note and row once. |
| `{do: stop, id, why?}` | Ends the match and the series. `arena_stop {name}` does the same for whatever series the arena runs, also one still waiting for its players. |
| `{do: hunting}` | `{hunting: <the match being played>}`, whichever series it belongs to; left out when there is none. |

- **A field without a value is left out** of every answer and row (`error`, `winner`): the event writer drops nulls.
- **An arena has one series at a time** (`SeriesDesk`) and remembers the last one until the next begins. All of
  it is in memory: a server restart ends it.
- **Kits.** A series without a kit leaves inventories as they are, also for a plain `mcplay arena start`.
- **Getting in.** The bots' attack jobs start once each bot's move into the arena has settled (at most 10 s; after that
  the row says which bot did not and why).
- **Going back to the lobby.** Gear a match dealt is taken off in the tick its wearer returns. In the lobby players
  cannot hurt each other; a fall or a command still can.
- **When a match ends.** With its winner, at `timeout_s`, or as `abandoned` when every bot's job is over and no
  live human is left. A match the arena refuses is a `not_started` row with the reason.
- **Length.** A row's `seconds` come from the match's own ticks.
- **The results file.** A lobby match's is written by the mod (see [The lobby](#the-lobby)).
  `scripts/arena-hunt.py` goes through `mclab.arena_series.run_series`: it finds or puts in the bots, starts the series, prints its notes and writes `results/companion/arena/<stamp>.json` with
  every match's row (samples, steps, damage by source, food and potions used by purpose, `uses`) and the
  summary. The kit is `all+armor+shield+trident+food+potions` unless another is named.
- **The companion host** hears of a match too: the mod sends `arena_series_match {match_id}` when one starts or ends, and
  `mclab.arena_match_follower` then asks `{do: hunting}` once and puts a `team_update` in the bots' events.

### Team games: the bot against players

`arena-hunt.py --mode teams|race --team red=MCBot,Ann --team blue=Bob` plays team matches. The
bot's foes (`TargetPicker.foes`) are the placed wave mobs and, in `teams` mode only, the live
participants of every team but its own (names matched case-insensitively): it hunts the nearest
weighted foe as above, fights a player with `allow_player`, and never splashes a harmful potion
where a teammate would be caught (the enemies are not "friends"). In `race` it hunts only wave
mobs; teammates are never targets. Each match row keeps the tally (`winner`, per-player `players`
with `team`, `mob_kills`, `player_kills`, `deaths`, `damage_dealt`, `damage_taken`, `healing`;
`team_kills`), the bot's own job kills as `bot_kills`, and `bot_won` when the bot played on a team;
the row's `series` is the mod's record of the series as that match left it, and the summary counts
`winners`, `bot_wins` and takes each player's series totals and wins (`players`) from the last
`series` the mod reported (core `SeriesRecord`; Python no longer sums them). With no
bot in the roster the script needs no companion host: it starts the match and samples it until it
ends or times out. `--op NAME` / `--deop NAME` set operator status once before the first match
(`arena_op`; the bot is skipped), and every player gets the same kit (`arena_kit`).

### Fighting players that run (live series 20261124T164259Z)

A dad and son on red played five matches against the bot alone on blue; it lost three. Two
faults, both in the attack job, none in the Java fight op (which tracks one uuid and already
backs off to a stand-off band for `snipe` / `throw`):

- **It chased on foot.** `PROFILES["minecraft:player"]` was a static `("melee", "snipe")`, so the
  sword came first however far the player ran; every fight of the series was a swing (shots 0)
  while the bow and a Loyalty trident sat in the kit. `Pursuit` now records
  the gap to a player foe at every look (looks are every `PLAYER_LOOK_TICKS`, 60 ticks, for a
  player; a mob keeps `FIGHT_TICKS`) and says the foe cannot close when the gap is over
  4 blocks and shrinks by under 0.8 blocks a second across at least 1.5 s (a band: it is closed
  on again from 1.6). A bot slower than the foe's measured pace (`Pursuit.ownSpeed`: speed +20%, slowness
  -15% a level, multiplied) knows it after 10 ticks, so a splash of slowness does not cost two
  more fights. A kited bot fights with `Tactics.rangedTactic` (bow with arrows, else a Loyalty
  trident's throw), which the sword then backs up under 4 blocks. A named weapon stays the
  owner's word. A foe walking in, or standing still, is met in melee as before.
- **It stuck to one foe while the other did the damage.** Target selection kept the chosen player for
  good. `TargetPicker` now leaves a chosen player only for a clear reason: the
  foe is gone; the bot found no way to it (`stuck`: kept out of melee and nothing held reaches
  it, left alone for `BLOCK_TICKS` = 10 s); the other enemy is within `PRESS_GAP` (4.5) while the
  chosen one is over `KEEP_FAR` (6) away; or, after `HOLD_TICKS` (2 s), the other is under half
  as far. A fresh pick is held for 2 s, so two players equally far never flip-flop, and it is never
  swapped for a stuck one. Wave mobs keep the old rule (kept unless a heavier `THREAT` appears).

Evidence gaps: `fight_done` has no per-attacker damage, so "the other player did the damage" is
read from where each stood (proximity), not from `hurt_by` uuids; the live check is pending.

### Several bots

A match can have several copies of the bot, on one team or on both (2v2, 3v3, bots and people
mixed, up to 8 a team). Built, **live check pending**.

- **Names.** The first bot is `MCBot` (fleet id `default`); the others are `MCBot2` … `MCBot99`
  (ids `mcbot2` …). `mclab.companion_names` holds the mapping (`bot_id_for`, `bot_name_for`,
  `bot_id_for_name`); it imports nothing heavy, so the dashboard and `play_runs`
  can use it. A roster name matching `MCBot` or `MCBot<N>` is a bot.
- **Renaming.** Any bot can be renamed (`BotNames`, the arena instance's
  `runtime/instances/arena/bot-names.json`, id -> name; only renamed slots are listed). Its id,
  profile, saved state and memory stay; its old slot name still means it (a roster saved before
  the rename never waits for a human `MCBot2`). The host reads the book every time it builds a bot
  (`member_factory` -> `load_bot(names=)`; the book wins over a profile's own name), and
  `POST /bots/<id>/restart` (`Fleet.restart`, `ApiClient.restart_bot`) has a bot leave and come
  back in its place, still first if it was; meanwhile requests to it say it is restarting. The
  dashboard's `POST /api/bots/rename {name, to}` (`play_runs.rename_bot`) refuses a name that is no
  bot, a new name a saved player or another bot has, and a bot with a job (rename between
  matches); then saves the book and restarts the bot if the host runs it. With the host down the
  name waits for its next start. `/api/roster`, `/api/roster/online` and `/api/where` serve the
  book as `bots`; `play_runs`, `arena_roster.record_match` and `arena_series.resolve_bots` tell bots by it, and a
  roster with one bot under two names is refused. The game sees a new player: an offline-mode
  UUID comes from the name, so the bot's server-side inventory and position start fresh (a match
  hands out its kit anyway).
- **Bodies.** The mod's body hub gives each bot its own body, routed and tagged by body id. The
  companion `Fleet` (`companion_fleet.py`, up to 16) keeps one `Member` (host, session, talker) per
  bot with its own files. `ApiClient` routes by `bot=` (`bots()`, `add_bot(id)`; adding an
  existing id is a no-op).
- **Hunt.** `arena-hunt.py --team red=MCBot,Ann --team blue=MCBot2,Bob --world` reads the roster,
  asks the host which bots are running (`resolve_bots`), and puts in the missing ones
  (`ensure_bots`, echoed `put in mcbot2`) before waiting for the humans. `--bot NAME` (repeatable)
  names a bot that is not a derived name; it must already be running. A bot that cannot be put in
  ends the script with exit 2 and a reason; bots are never waited for as humans and never made
  operators. From there the mod's series drives them: each bot gets the kit, is sent to hunt its own
  foes (the live participants of the other teams, so bots fight each other as well) and ends with
  the match. A bot whose attack is refused is recorded (`outcome: refused`, `refused_by`), not
  retried. When every bot's job is over but a human is still alive in the match, it plays on until
  it ends or the timeout hits.
- **Results.** One bot keeps the flat row (`bot`, `bot_won`, `bot_kills`, …). Several give
  totals (`bot_kills`, `hits`, `damage`, `hurt_by`, `uses`) and a `bots` object keyed by name with
  each bot's `min_health`, `job_state`, `error`, `steps`, `hurt_by`, `killed_by`, `picks`,
  `uses`, `hits`, `damage`, `bot_kills`, `team`, `bot_won`. Samples carry `bot_health` per bot. The
  series summary adds `bots[name] = {runs, wins, bot_kills, deaths, min_health, hurt_by}`.
- **Dashboard.** The Arena roster has "+ Add a bot (MCBot2)", which names the next free bot and
  puts it on the smaller team; a bot cannot be an operator (`play_runs` refuses it too) and
  counts toward capacity. The "where to watch" card lists only the humans a match waits on. A
  bot's row has a ✎ to rename it (a name box, Rename and ✕; a refusal shows under it), and a
  roster from before a rename is shown with each bot's current name.
- **Not done.** The MCP tools (`goto`, `attack`, …) drive the first bot only: there is no `bot`
  argument yet.

## The arena server

A third instance, `config/instances/arena.json` (`mcarena`, like `mcplay`; game `25566`, bridge
`8785`, supervisor `8786`, companion `8787`, LAN on, 20 players): an empty void world (flat, one air
layer, `the_void` biome, no structures), so people who join need no operator rights and see
nothing but the lobby and the arenas. The play world is untouched.

**The mod readies the world when the server starts** (`ArenaRuntime.ensureLobby`, only on the `arena`
instance, `-Dmclab.instance=arena`, or an `arena-<tag>` copy of it, so a thread can run its own arena
server beside the shared one: `mclab.paths.is_arena_instance`); the lab no longer builds it:

1. the **lobby** (`Designs.lobby`, never offered as a match arena): a 25 × 25 lit quartz hall with
   glass windows and a spectator gallery, built at `Slots.LOBBY_ORIGIN` so its entry is `(0, 102, 0)`.
   Its six stations (`LobbyStations`: four join signs, a ready sign and a help sign, each a wall sign
   with a button below it) are in `mcb-core/arena`, and `ArenaLobbyStations` reads them. Menus, sign text
   and the display come from `core.arena.lobby` (see [LOBBY_MENU.md](LOBBY_MENU.md)).
   `Designs.LOBBY_VERSION` is recorded in `mcb_arena_lobby.json` (`{"version": N}`) in the world
   folder; when the registered lobby is missing, `incomplete` or of another version, the mod clears it
   and builds it again. Bump the version when the room or its stations change;
2. the world spawn is set to the lobby's entry: everyone who joins (or dies outside a match) starts
   there;
3. an arena is built when a match asks for it. The lobby's match does this in the mod (`LobbyMatch`, by the same
   rules). For a scripted one, `mclab.arena.client.ArenaClient.prepare` (called by
   `arena-hunt.py --world`, which the dashboard's arena runs always pass) waits for the lobby, then sends
   `arena_build {design: NAME}` (or the plan file for a name that is not a design) with no cell, so
   the mod places it in the first free slot east of the lobby. An arena already registered keeps its
   origin; one left half-built is removed and rebuilt; one still clearing refuses with `arena_busy`.
   Build progress is echoed (`vault: 40%`); a build that aborts stops the series.

The bot joins as soon as the server is up, and under the level's spawn there is only void (it fell
out of the world at every retry), which is why the mod builds the lobby at start. The instance's
`companion.spawn: "lobby"` makes the companion host's world spawn
`mclab.arena.client.lobby_world_spawn`, which asks the mod for the lobby (`ArenaClient.lobby_spawn`:
the lobby's entry once it is built, else `arena_not_ready`); the session starts there and comes back
there after a death, and the host retries a start that fails. Other instances keep the level's spawn
(`companion.spawn` `"level"`, the default).

The match then takes the players from the lobby to their pads and, at its end, back to the lobby
(`start`'s `exit`). Matches wait for every named human to join and type `/mcb ready` as before.
Bootstrapping the instance needs the EULA accepted in `runtime/instances/arena/server/eula.txt`
(as for play) and the mod installed (`mcarena mod-install` after `scripts/build-mod.ps1`).

## CLI

```
mcplay arena plan NAME|all [--out DIR] [--no-previews]    # asks the mod (arena_plan); previews as PNG
mcplay arena build DESIGN|PLAN [--plan FILE] [--at X Y Z] [--as NAME] [--dimension ID] [--wait]
                          [--timeout S]                   # no --at: the first free slot east of the lobby
mcplay arena prepare NAME [--timeout S]                   # wait for the lobby; build NAME if it is missing
mcplay arena start NAME [--mode waves|teams] [--waves PRESET|FILE] [--players A B] [--team red=A,B]
                        [--ready-timeout S]
mcplay arena stop NAME | status NAME | list | remove NAME [--restore]
```

Each command prints one JSON object (`ok` first) and exits 0, or prints `reason` and `detail` and
exits 1. The CLI reads the bridge token from the server state file; it needs a running server.
Waves, respawns and team mobs are checked by the mod alone, which answers `bad_request`,
`not_allowed` or `unsupported_mob`; Python only refuses a waves file that is not a list (`bad_waves`).
