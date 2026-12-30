# Body action ops (companion track, version 1)

Admin ops on `mcb-body` (POST `/admin`, the usual envelope: `schema_version`,
`run_id`, `episode_id`, `body_id`, `sequence`, `op`). Each emits one event
`<op>_done` or `<op>_failed` carrying `request_sequence`. `_failed` has a
`reason`, and both carry the body's `inventory` (`[{slot, item, count}]`).
The jobs that use them: [BUILDING.md](BUILDING.md), [GATHERING.md](GATHERING.md).

All actions are ones a player could do: real reach checks
(`isWithinBlockInteractionRange`), a line of sight from the eye, items only from
the inventory. The shared Java body planner moves to an interaction stance first
under `interact_reach`; these ops never walk.

## Built (wave 1)

| Op | Request fields | `_done` data |
|---|---|---|
| `dump_knowledge` | `dir` | `pack_id`, `path`, `counts` (event `knowledge_dumped` / `knowledge_failed`) |
| `wind_lift` | `method` (`stand`, `jump`, `sprint_jump`), `throw_after_jump?` (ticks, -6 to 6, default -1) | `method`, `peak` (blocks over the take-off), `cooldown_ticks` (wind-charge item cooldown), `air_ticks`, `health_lost`, `inventory`; refuses `no_charge` / `launch_stuck`. A measurement: the body throws a held wind charge at its own feet (`WindLogic`, `LiftMeter`) and reports how high it rose. Used by `combat-trial.py --measure wind-lift` and `wind-timing` |
| `craft` | `recipe`, `times` (1–256), `table` `[x,y,z]` if not 2×2, `uses?` (`{item: maxCount}` ingredient budget) | `recipe`, `crafted`, `crafted_items`, `stopped` |
| `furnace` | `pos`, `action` `load` (`input`, `count`, `fuel`, `fuel_count`), `collect` or `peek` (moves nothing) | `input_moved`/`fuel_moved` or `collected`/`collected_item`, `furnace{input,fuel,output,lit,cook_progress}` |
| `equip` | `item` | `item`, `hotbar_slot` |

## Wave 2 (built and live-checked: `scripts/check-placement.py`, `scripts/check-crafting.py`)

Common refusals of all three ops: `body_not_ready`, `route_active` (a route, step, leap or reflex
follower is running), `busy` (a `break_block` is in progress), `invalid_pos`.
Every `_failed` carries `request_sequence`, `reason` and `inventory`.

### `place_block`
Request: `{"pos":[x,y,z], "state":"minecraft:oak_stairs[facing=north,half=bottom,...]", "item":"minecraft:oak_stairs"}`.
`item` defaults to the block's own item (`wall_torch` -> `torch`).

The body stays where it is. It looks for a way to place `item` so that the
placed state matches `state` by the build's own table (`States.ignoredFor`: stairs
`shape`, `waterlogged`, `powered`, `power`, leaves `distance`/`persistent`, farmland
`moisture`, fence/wall/pane sides, bookshelf slots), plus what one click cannot decide:
connection booleans, `open` (a door or trapdoor is never placed open), and a rail's
curved or sloped `shape` (those come from the rails beside it). A straight rail's
`shape` must match, so the yaw picks it (run 20261207T064200753928Z placed one across
its target, and the build broke it as wrong). Properties the target omits are free. For each solid neighbour face
of `pos` that is visible from the eye and within reach, and each hit point on it
(face centre, then eight quarter points: up/down/left/right and corners; the
grid picks slab/stair half and door hinge), and the body's yaw snapped to the
needed horizontal facing (pitch aimed at the hit point), it asks the block item's own placement (`BlockItem.getPlacementState`, which calls
`getStateForPlacement` and the survive/obstruction checks; wall torches need this) with a
`BlockPlaceContext` built from that hit. It uses the
first candidate that gives the target state: it selects the item (same as
`equip`), sets the rotation, and performs a normal use on that face. Then it
reads the world.

`_done`: `{"pos", "placed": "<state actually in the world>", "face", "hit":[x,y,z], "yaw", "pitch"}`.
`_failed` reasons:
- `out_of_reach`
- `no_support_face`
- `state_unreachable` (no face, hit or yaw gives the state from this stance)
- `missing_item`
- `occupied` (target not replaceable)
- `placed_wrong` (the world differs after the use; includes `placed`)
- `invalid_state`, `unknown_item`, `not_placeable` (the item is not a block item)

Only faces the eye can see count: the far side of a wall or pillar is `state_unreachable`
from this stance. Clicking an interactive neighbour (door, table) would use it; not handled.

Doors, beds and tall plants: request the lower half or foot state; the game
places the other half.

### `use_block`
Request: `{"pos":[x,y,z]}` plus optional `"item"` to hold. A normal use on the
block's nearest visible face: opens or closes doors, trapdoors and gates, strips
a log when holding an axe, makes a path with a shovel or farmland with a hoe.
`_done`: `{"pos", "before", "after"}` (states). `_failed` also: `nothing_to_use`, `out_of_reach`,
`no_line_of_sight`, `no_effect` (the use was not consumed). A menu the use opens is closed.

With a bucket as `item`, `pos` is the cell the fluid goes into or comes out of, and it may be air. A water or
lava bucket fills an open cell; a water bucket also fills a dry block that can be waterlogged. `minecraft:bucket`
takes up a source, or the water out of a waterlogged block. `_failed` also: `occupied` (a block that takes no
fluid is there) and `no_support_face` (nothing beside the cell to pour against). Cauldrons are an ordinary use.

### `break_block`
Request: `{"pos":[x,y,z]}` plus optional `"tool"` (otherwise the best tool in
the inventory for the block, chosen like `equip`). `"tool":"hand"` (`Body.BARE_HAND`) digs by hand with nothing that
takes wear, as when no suitable tool is held; a caller sends it so the body does not pick a tool it is sparing. The body aims at the block and
holds attack across ticks until it breaks, the target changes, or 400 ticks pass.
It does not move.
`_done` (emitted when the block is gone): `{"pos", "broken": "<state>", "ticks"}`.
The task is cancelled (`_failed`, reason `cancelled:<why>`) by `release`, `cancel_route`, a follow op,
the watchdog or `despawn`.
Drops stay where they fall; collecting them is the walker's job.
`_failed`: `out_of_reach`, `no_line_of_sight`, `timeout`, `wrong_tool` (the block
needs a tool the inventory lacks, so it would drop nothing), `nothing_to_break` (air),
`unbreakable`, `entity_in_way` (a mob or player stayed on every ray to the block for
about 1 s; the attack is held so it is never struck: take another stance). With no suitable tool the body strikes with something that takes no wear
(`StrikeSlot`): the selected slot when it is empty or holds an unwearable plain item (`minecraft:scaffolding` yields to empty/plain slots and is unheld before `break_block`, `use_block`, and `container` raycasts because holding scaffolding expands `ScaffoldingBlock` collision to a full solid cube), else the first such hotbar slot, else one swapped up from the main inventory into the selected slot; only when all 36 slots hold
damageable or yieldable items does it strike with the selected one, and the break still happens.

A fluid that flows into a cell the body just broke (by `break_block` or a step edit) when that cell was dry
before the break is plugged at once with a held block (`leak_plugged` event): cobblestone, then dirt, then
another plain solid, never a gravity block or a valuable (`LeakPlug.VALUABLE`, excluding logs, wood, stems,
hyphae, and planks), and only beyond the counts last set by `plug_keep`. With no spare block the event has
`ok: false`, `reason: no_block` and no `item` (event data never carries null values).

### `plug_keep`
Request: `{"items": {"minecraft:<block>": n, ...}}` (at most 512 kinds, 0 ≤ n ≤ 1,000,000).
The blocks the water plug must not spend: a build sends what it still has to place, so the
plug uses only spare blocks. It replaces the previous set; `{}` lifts it. Reply:
`plug_keep_accepted` `{"kinds"}`. `CompanionBody` sends it at build start and, when it has
changed, before each `break_block`, `place_block` and `use_block`.

## Wave 3 (built and live-checked: `scripts/check-animals.py` 16/16, `scripts/check-containers.py` 18/18, `scripts/check-natural-ops.py` 14/14)

Common refusals as in wave 2. Entity ops take `"entity": "<uuid>"` from the
entities the body already senses (`PolicySensor.entities`, with `uuid` added to
each entry).

### `place_block` change (B7)
The use is performed while sneaking, so placing against a crafting table, chest,
door or furnace places the block instead of opening the neighbour. The same
permission checks as the packet path apply: spawn protection and `mayInteract`
(A5). Built: `place_block` runs with sneak on (restored afterwards); `place_block`,
`use_block`, `use_entity` and `container` fail with `protected` when
`MinecraftServer.isUnderSpawnProtection`, `ServerLevel.mayInteract` or the build limits refuse the position.
Observations: `observe()` inventory entries gain `damage` and `max_damage` for damageable stacks (A3), and
`enchantments` (`{id: level}`) for enchanted ones. A stack with potion contents (`potion`, `splash_potion`,
`lingering_potion`, `tipped_arrow`) also carries `potion` (the registry id, e.g. `minecraft:strong_healing`;
omitted when the contents name none) and `effects` (`[{"id": "minecraft:instant_health", "amplifier": 1,
"duration": 1}]` for every effect of the contents, the potion's and any custom ones; durations are the base
ticks, a splash potion applies 0.75 of them and a lingering one 0.25);
`PolicySensor.entities` entries carry `uuid`, `sheared` (sheep) and `baby` (animals).

Notes on built behaviour (differences from the first contract text):
- Entity-op `_done` events carry the entity type in `type`, as in the contract; the live scripts'
  `call()` helper moves it to `entity_type` and keeps `type` for the event kind.
- `use_entity` reports `no_effect` when nothing changed (entity state and inventory identical), because
  vanilla answers CONSUME to shears on an already sheared sheep.
- `eat` and `attack_entity` are per-tick tasks like `break_block`: `busy` while one runs, cancelled
  by `release`, `cancel_route`, follow ops and despawn (`<op>_failed`, `cancelled:<why>`).
  `eat` uses `ServerPlayerGameMode.useItem` (about 32 ticks); `_done` also has `ticks`.
- `attack_entity` and `fight` swing through `Player.attack` and then reset the cooldown, as a client does,
  only at full strength (above 0.9). Where a crit is possible they jump so that the cooldown is full as the
  fall starts, and strike on the way down (x1.5; `CombatLogic.melee`, facts in `COMBAT_MECHANICS_26.3.md`).
  Weapon choice: best sword, else axe, by durability.
- A finished walk does not leave the ops blocked: `route_active` means a goto's route, step or leap
  follower is running now.
- `container` deposits/withdraws by quick-move for whole stacks and by pick up, one-by-one place and put back
  for partial counts. Without `items`, `deposit` moves every inventory stack that is not damageable, food or a
  tool, and not in the first three inventory slots. Failures leave moved items moved.
  Shulker boxes keep their contents when broken (checked: the dropped item's `container` component lists them).
- The ops work inside a running `natural_start` session (check-natural-ops.py), including after a
  finished `goto`. Companion sessions (`subject` `carpet_body`) may use `tick_limit` up to
  1,200,000 and a goal of any distance; other subjects keep the old limits (24,000 ticks, 384 blocks).

### `attack_entity`
Request: `{"entity":"<uuid>", "weapon":"<item>"?}`. Targets animals and hostile mobs
(`Animal` or `Enemy`, not tamed, not a player, not a villager); anything else is refused
with `not_allowed`. The body equips the weapon, or the best sword/axe held (else
an empty hand). It aims at the entity's box centre each tick and, with the entity
within entity interaction range and in sight, jump-crits (see above). Where no crit is
possible (water, a ladder, a low ceiling) it strikes at full cooldown; a grounded sword
hit that would sweep a non-hostile beside the target (the rest of a herd, a pet) is
struck sprinting, which never sweeps. It only jumps: if the animal walks out of reach
the op fails with `out_of_reach` once landed, and Python re-approaches. It ends when
the entity dies or after 200 ticks.
`_done`: `{"entity", "type", "killed": true, "at": [x,y,z], "ticks", "hits", "crits"}`; `at` is where the
entity ended up (its drops lie there: a hunted animal runs between the look and the kill). `_failed`:
`out_of_reach`, `no_line_of_sight`, `not_allowed`, `not_found`, `timeout`,
`cancelled:<why>`.
The gather hunt does not use this op: it fights the animal with `fight` (`entity`, tactic `hunt`), whose
per-tick chase follows an animal that walks off (a strike in place failed `out_of_reach` over and over).
Drops stay where they fall; the hunt collects them round the fight's `at`, looking again for up to 20 ticks
when the kill's receipt arrives before its drop shows.

### `fight`
Request: `{"entity":"<uuid>"?, "radius":12?, "floor":6?, "max_ticks":600?, "anchor":[x,y,z]?, "leash":6?, "weapon":"<item>"?, "tactic":{...}?}`.
A per-tick combat motor (`busy` while it or another task runs). `radius` 2..64 (past 32 only the requested target is fought), `floor` (health, 0..19),
`max_ticks` 20..2400, `leash` 1..32; any other value fails with `bad_request`. `tactic` is what the Java combat core
(`mcb-core/combat` `Tactics`, from the old `companion_combat.tactic`) picks for the target and the inventory:
`{"style", "crit", "sweep", "keep":[min,max]?,
"melee":"<item>"?, "no_gaze"?}`, with `style` one of:
- `melee` (default; crit `true`, sweep `true`): the jump-crit cycle, sprinting in when out of reach.
- `hunt`: the same swing, for a target with no mob profile (an animal); sweep `false`.
- `poke` (spear): hold the `keep` band (eye to box, default 2.5..4) and jab through the item's
  `PiercingWeapon.attack` (the server's stab path) at full charge, 2..4.5 blocks from the eye. The band is
  judged where the gap will be `POKE_LEAD` (6) ticks on at its closing speed, so the body backs off before a
  target walking in is inside it; a back step that is blocked is stepped round (the flee below). Against a
  creeper, a `poke` band such as 3.6..4.4 keeps the body's feet past the 3-block fuse (`Tactics` picks `lance` for
  creepers, and `CombatLogic.fightsCreepers` accepts `lance`, `hit_and_back`, or a `poke` whose near edge plus 0.3
  is past 3); a creeper that
  is lit anyway (swell climbing, or a draining swell at least half on: `CombatLogic.lit`; a jab leaves a
  one-tick flicker that is not) is outrun as `hit_and_back` does, then the band is taken again
  (`CombatLogic.poke`).
- `hit_and_back` (creeper): a sprint hit (extra knockback), then flee until it is more than
  7.5 blocks off and its swell has drained fully; then in again. A flee steers as the `escape` op does
  (`EscapeTask.steer`: each grounded tick the safe heading with the least pressure from every mob around,
  sprint-jumping over level ground), so a blocked straight line is stepped round, never stood in. Creepers do not end this fight with `avoid`, nor a
  poke whose band's near edge plus a creeper's half-width (0.3) is past 3 (`CombatLogic.fightsCreepers`).
- `snipe` (bow): hold the `keep` band (default 8..15), draw for 20 ticks while in sight (a draw is held while
  sight is lost), aim with gravity, drag and the target's lead (`CombatLogic.aim`), release. Inside 4 blocks it
  fights `melee` with the `melee` item when one is given.
- `throw` (trident): as `snipe` with the trident (`weapon`): a 10-tick draw, aimed for its 2.5 a tick
  (`CombatLogic.TRIDENT_DRAW`, `TRIDENT_SPEED`). While it is out (in flight, coming back), a target inside 4
  blocks meets the `melee` item and the band is kept otherwise. A trident without Loyalty
  (`EnchantmentHelper.getTridentReturnToOwnerAcceleration` 0) is never thrown: it is swung. `Tactics` sends
  `throw` only for a Loyalty trident (`observe()` rows carry `enchantments`; note `#100` is open for wiring Loyalty
  enchantments through `Inventory.Stack` in Java).

A shield in the off hand (`BLOCKS_ATTACKS`, not on cooldown from an axe) is raised in `melee` and
`hit_and_back` while some melee mob would reach the body before a late raise blocks (its box within 1.3 blocks
of ours after 6 ticks at its closing speed; `ShieldLogic`), held while that lasts, and lowered the tick a
strike is ready in reach or when no melee mob is close. Archers, spellcasters, creepers and a stunned ravager
are not threats. `snipe`, `throw`, `poke` and `lance` lower it before using the main hand.
`no_gaze` aims at an enderman's legs, never its eyes. `bad_request` for an unknown style or a bad field. `entity` (optional) is
engaged first while it is alive and within `radius`; it must pass the `attack_entity` target rules
(`not_allowed`, `not_found` at start). Otherwise the target is the nearest living entity of
`RouteReflex.HOSTILES` minus creeper and warden, within `radius`, `|dy| <= 6`, with line of sight.
`radius` is widened to the tactic's `keep` maximum plus 3 (`FightLogic.reach`, at most 32): a bow keeping 8..15
blocks off would otherwise back out of a radius of 12 and end `done` with its target alive.
`weapon` defaults to the best sword/axe held and is re-picked mid-fight when it breaks.
Each tick, in order: health <= `floor` ends `low_health`; more than `max_ticks` ticks ends `timeout`; a
creeper (except under a tactic that fights creepers, above) or a warden within 3.5 blocks ends `avoid` (handled by Java
`Guard` / `AttackJob`); no target left ends `done`. Then the style above runs. Every step toward or away from the target is
one cell at a time (through the body controls, 2-tick expiry, released when the task ends) and only if
that cell is standable and safe per `RouteGeometry` (drop up to 3, a one-block step up with a jump) and
within `leash` of `anchor` (no leash without `anchor`). When the straight step toward the target is blocked
(a ledge two up, a wall) an approach (melee, hunt, poke, hit-and-back, and a snipe out of sight) walks a chase
path instead: `FightLogic.chase`, breadth first over the same one-cell steps, to a stance within 2.5 blocks
across and 1.5 up or down of the target, inside 16 blocks of the body and 4096 cells. It is planned again
every 20 ticks, when the target moves 1.5 blocks, or when the body is knocked off it. Each step is checked
facing its own direction (the safety sweep samples along the facing). With no path the body holds still and
searches again every 10 ticks; a target that has come 1 block nearer than when the path was lost (a zombie
walking up) restarts the wait from there, and one that has not after 40 ticks (2 s) ends the fight
`unreachable` (`FightLogic.noPath`; live trial: an axe stood under a skeleton two blocks up for 200 ticks).
Sprinting needs food above 6.
`_done`: `{"kills", "hits", "crits", "shots", "damage", "style", "ticks", "health", "flees", "end": "clear",
"inventory"}`, `closest` (the nearest the target came, feet to feet) once there was a target, `flee_log` (the
first 8 flee starts: `tick`, `cause` swell/blocked/after_hit, `distance`, `eye`, and for a creeper
`swell_dir`, `swelling`, `ignited`) when it fled, and with `entity` also `killed` (that target died) and `at`
(where, for its drops); `damage` is the health the targets lost while targeted (read each tick, so arrows
that land later count; a kill counts what the target had left). `kills` counts each target that died (its
health at or below 0) with the body as its killer (vanilla kill credit), once, whether a swing, a jab or an
arrow that landed later killed it; a creeper that blew up is removed with health left and is no kill.
`kill_types` (kills by entity type) when it killed; `hurt_by` (the damage the body took, by the direct source's
entity type, an evoker's fangs not the evoker, else the damage kind; health regained between ticks is not
counted); `raises` and `block_ticks` (the shield) when it was raised.
With wind charges in the bag also `pushes` and `push_log` (the first 8: `tick`, `type`, `why` blast/void/lava/drop,
`gap`, `fuse` for a creeper, `reckoned` and `flew` blocks, `down`, `end_gap`, `gone` when the foe died of it). A
`smash_log` row also has `waited` (ticks a launch was held, by cause: hand, air, cooldown, moving, refused) and `bounces`
(one row a Wind Burst: `rise`, `fall`, `dealt`).
A foe the body struck last stays its target to 16 blocks in view, past `radius`, so a knocked-off foe is finished.
`_failed`: `{"reason"}` of `low_health`, `timeout`, `avoid`, `unreachable`, `bad_request`, `not_allowed`,
`not_found`, `busy`, `cancelled:<why>`, `died` (the body died in the fight: the counters so far and
`killed_by`, the death's own source), plus the `_done` counters but `end` (`Task.failure`), and after a
failed path search `chase`: `{"from":[x,y,z], "to":[x,y,z], "expanded":cells, "exits":[feet y or null for
east, west, south, north]}`. Python fights an `unreachable` target only from range for 30 s
(`companion_session.OUT_OF_REACH_S`).

### `escape`
Request: `{"radius":24?, "clear":16?, "max_ticks":200?}`; `radius` 4..32, `clear` 4..`radius`, `max_ticks`
20..1200, else `bad_request`. The active getaway, unlike a walk away (a route to one spot): each tick on
the ground it scores the eight headings whose next cell is standable and safe (`RouteGeometry`, drop up to
3, a step up) by the hostiles' field Σ1/d² two blocks along it, every `RouteReflex.HOSTILES` mob within
`radius` counted, new spawns included (each heading's cell checked facing that heading). It takes the lowest
(the current heading's field x0.9, so it does not jitter), faces it and sprints (food above 6). It jumps over level ground with headroom (a sprint-jump), and
on any step up. In the air it holds the heading. It ends `done` when no hostile has been within `clear`
for 20 ticks (`end: "clear"`) or after `max_ticks` (`end: "timeout"`).
`_done`: `{"end", "ticks", "jumps", "distance", "nearest", "health"}`, and `pushes` and `push_log` as in `fight`
(a lit creeper it cannot outrun gets a wind charge). `_failed`: `cornered` (no safe
heading for 20 ticks, or less than 2 blocks covered in 40; `Defender` then walks away by route), `bad_request`, `busy`, `cancelled:<why>`.
The observation (`/state`) also carries `time_of_day` (day time modulo 24000).

### `trial` (operator only: never an intent or MCP tool)
Sets the scene for a combat trial on the play server (`scripts/combat-trial.py` sends it through the host's
control API, `POST /trial`, which keeps the mod's request sequence). Structured fields only, never a
command string; any other key is `bad_request`:
`{"surface":bool?, "clear":0..48?, "clear_inventory":bool?, "give":[{"item","count":1..256,
"enchantments":{id: 1..10}? (max 4; a trident's Loyalty), "potion":"<potion id>"? (a registry id such as
`minecraft:strong_healing`; sets the stack's potion contents, for `minecraft:potion`, `splash_potion`,
`lingering_potion` or `tipped_arrow`)}]? (max 36),
"wear":bool?, "heal":bool?, "time":0..23999?, "summon":[{"type", "offset":[dx,dy,dz] (each -32..32) | "distance":2..32,
"helmet":bool?}]? (max 8)}`; each summon has exactly one of `offset` and `distance`.
Order: check every item, potion, enchantment and entity id against the registries first (`unknown_item`,
`unknown_potion`, `unknown_enchantment`, `unknown_entity`; nothing changes on a bad id), then `surface` (the body moves to the top of its column, the first free
cell over the top non-leaf block, so a trial never starts in a hole or a cave), then `clear` (discards earlier trial mobs (tag `mcb_trial`), hostiles,
dropped items, XP orbs and projectiles within that radius; never players), `clear_inventory`, `give`
(split into stacks, `inventory_full`), `wear` (the `wear` op's choice of armor and shield goes on; its
`put_on`, `worn` and `armor` come back as `wear`: the session dresses only an idle body, and the summon
wakes the guard at once), `heal` (full health and food, saturation 5, no fire, no effects),
`time` (moves the clock forward to that day time, never back), then `summon` (at the feet cell plus the
offset; with `surface`, dy counts from the ground of the summon's own column instead; tagged `mcb_trial`,
spawned as by a command; `helmet` adds a leather helmet that never drops, so undead do not burn by day).
An offset summon whose box would overlap blocks fails `no_room` (a mob put into a hillside suffocates unseen).
A `distance` summon stands on the first cell of `TrialLogic.ring(distance)` (16 headings, east first, the exact
distance all round, then one and two blocks nearer or farther) whose ground is within a block of the body's
feet, is dry, has room for the mob, and is in the body's line of sight; none fails `no_spot`. The combat trials
use it: an offset summon east of the bot stood on a rise out of its sight in three of sixteen trials, and the
guard, which reacts to what it sees, never knew it was there. The Ender Dragon and the Wither are `not_allowed`.
A summoned mob is finalized as a natural spawn (a skeleton gets its bow, a zombie may get gear).
`_done`: `{"surface": y?, "cleared": n?, "time"?, "given": n (give entries), "summoned":[{type,uuid,at}],
"health"}`.
`_failed`: `bad_request`, `not_allowed`, `unknown_item`, `unknown_potion`, `unknown_enchantment`, `unknown_entity`,
`inventory_full`, `cannot_create_entity`, `no_room`, `no_spot`, `busy`.

### `wear`
Puts on the best armor carried (main inventory, slots 0–35) in each armor slot, and a shield in the off
hand (`GearLogic.plan`). Pieces rank by armor points, then toughness, then Protection levels, then uses
left. A worn piece at least as good stays on, and the piece it replaces goes back to the slot the new one
came from. A piece with no armor points (a carved pumpkin, an elytra) never goes in an armor slot. An off
hand holding something that is not gear (a totem, a torch) is left alone. No fields.
The mod asks for it itself when the gear it carries or wears changes (`GearWatch`, one signature of every gear
row, dressed for once; the Python host no longer does): on idle ticks, announced as `body_dressed` or
`body_dress_failed`.
`_done`: `{"put_on": [item...], "worn": {"head"|"chest"|"legs"|"feet"|"offhand": item}, "armor": points,
"inventory"}`. `_failed`: `busy`, `route_active`.

### `drop`
Request: `{"pos":[x,y,z], "items":[{"item","count"}, ...]}`. Turns to the middle of the
block at `pos` and throws the items, a stack at a time, as the drop key does
(`Player.drop`): they fly off from the eyes, land about two to four blocks away on open
ground and cannot be picked up for 40 ticks. All of them or none. The count of an item comes
from its smallest stacks first, whole while they fit, then part of the next smallest (equal stacks
from the higher slot, so the main inventory before the hotbar), so a surplus the size of a partial
stack frees its slot (`ActionLogic.dropPlan`).
`_done`: `{"toward", "dropped": {item: count}}`. `_failed`: `missing_item`,
`unknown_item`, `invalid_count`, `route_active`, `busy`.
Used by the gather job to clear an inventory full of by-products where there is no chest
(`mcb-core/gather/API.md`). Live check: `scripts/check-gather-job.py --only drop_op`.

### `use_entity`
Request: `{"entity":"<uuid>", "item":"<item>"?}`. A single normal use on the
entity (`interactOn`) with the item held, e.g. shears on a sheep, or a bucket on a
cow. Reach and line of sight as above.
`_done`: `{"entity", "type", "result": "<InteractionResult>", "before", "after"}`
(for sheep, `sheared` before and after). `_failed`: `out_of_reach`,
`no_line_of_sight`, `no_effect`, `not_found`.

### `eat`
Request: `{"item":"<food item>"?}` (default: the held food that restores the most).
The body holds use until the item is consumed (about 32 ticks), and is not allowed
to move meanwhile.
`_done`: `{"item", "food_before", "food_after", "saturation_after", "ticks"}`. `_failed`:
`no_food`, `not_hungry` (food is full and the item can't always be eaten),
`interrupted`, `cancelled:<why>`.
`eat` and `drink` are one task (`ConsumeTask`): it is done when the held stack shrank, emptied or became
another item (the last potion leaves a glass bottle), `interrupted` when the use stops with the stack whole or
runs past 200 ticks.

### `drink`
Request: exactly one of `{"potion":"<potion id>"}` (e.g. `minecraft:strong_healing`; `"milk"` for a milk
bucket) or `{"slot": 0..35}`. The first inventory slot 0-35 holding a `minecraft:potion` of that potion id
(never a splash or lingering one), a milk bucket for `"milk"`, or the named slot if it holds a potion or milk,
is moved into the hand as `equip` does (a main-inventory stack swaps up into the first empty hotbar slot) and
used with `ServerPlayerGameMode.useItem` for about 32 ticks, as `eat`. A `busy`/`route_active` body refuses, as
`eat`. The hotbar is not restored.
`_done`: `{"item", "potion"? (the id drunk; "milk" for milk), "health_before", "health_after", "effects" (the
body's active effects after, `{id, amplifier, duration}`), "ticks", "inventory"}`. `_failed`: `bad_request`
(neither or both of `potion` and `slot`, a malformed id or a slot outside 0..35), `no_potion` (nothing matches),
`interrupted`, `busy`, `route_active`, `cancelled:<why>`.

### `throw_potion`
Request: `{"potion":"<potion id>", "item":"minecraft:splash_potion"|"minecraft:lingering_potion"?,
"at":"self"|{"entity":"<uuid>"}|{"position":[x,y,z]}}` (`item` defaults to the splash potion; `at` is
required). The first slot 0-35 holding that item with that potion is moved into the hand and thrown with
`ServerPlayerGameMode.useItem`, in the same server tick (a one-shot action like `equip`, not a task). Aim:
`self` looks straight down (pitch 90, the yaw kept) so the potion shatters at the body's feet. An entity or a
position goes through `ThrowLogic`, a ballistic solver of this game version's flight (read from the 26.3
bytecode): `ThrowablePotionItem.use` calls `Projectile.spawnProjectileFromRotation(..., -20, 0.5, 1)`, so the
launch direction is `(-sin yaw cos pitch, -sin(pitch - 20 deg), cos yaw cos pitch)` normalised and scaled to
speed 0.5 (with inaccuracy 1: a triangular noise of up to 0.017 per axis); the potion starts 0.1 below the eye;
each tick gravity 0.05 is subtracted from the vertical speed, then all three speeds are multiplied by 0.99
(0.8 in water), then it moves; it shatters on the first block or entity (`AbstractThrownPotion`). The solver
finds the lowest arc whose simulated path falls through the target's height within 0.5 block of it (an entity's
target is its feet, led by its horizontal velocity times the flight time). The reach of a 0.5-speed lob is
short: about 5.5 blocks on the flat from standing eye height, less uphill (a target 3 blocks up at 3 blocks away
is out of reach). The body should stand still: its own velocity adds to the throw's and the solver does not
model it. Nothing is restored afterwards (the fight op selects its weapon each call).
`_done`: `{"potion", "item", "target": [x,y,z] (where it was aimed, the led point for a moving entity),
"yaw", "pitch", "flight_ticks" (predicted; 0 for self), "inventory"}`. `_failed`: `bad_request`, `no_potion`,
`not_found` (the entity uuid is not in the level or is dead), `out_of_range` (no pitch lands it), `blocked`
(the predicted flight, clipped tick by tick against block colliders, meets a block nearer the body's feet than
`ThrowLogic.BREAKS_NEAR`, 4.75: it would break there and splash the body; a block farther off is allowed, it
only falls short), `no_effect` (the game refused the use), `busy`, `route_active`. Every refusal comes before
the slot or aim changes.

### Observation: effects and fire (`/state`, extended observation)
A body spawned with `extended_observation` (the companion's) also reports `effects` (its active effects, each
`{"id": "minecraft:regeneration", "amplifier": 0, "duration": ticks}`, duration -1 for infinite), `absorption`
(float, health points of absorption: 2 per heart), `saturation` (float food saturation) and `fire_ticks` (remaining
burning ticks, 0 when not burning). `/state` also gives `air` and `max_air` in ticks (300 when full). The frozen course observation does not carry them.

### `container`
Chests, barrels, shulker boxes, hoppers, dispensers and droppers. Request:
`{"pos":[x,y,z], "action":"deposit"|"withdraw"|"peek", "items":[{"item":"minecraft:oak_log","count":64}, ...]}`.
For `deposit` with `items` omitted, it deposits everything except tools, food and
the hotbar's first 3 slots. It opens the container as a use would (reach check;
the clicked face must be visible), moves stacks with legal menu clicks (quick
move), and closes the menu.
`_done`: `{"pos", "moved":[{item,count}], "contents":[{slot,item,count}]}`.
`_failed`: `not_a_container`, `out_of_reach`, `cannot_open` (e.g. a chest under a
solid block), `container_full`, `inventory_full`, `missing_item`.
A shulker box keeps its contents when broken with `break_block` (the game does
this). Every `container` op, a job's or a direct one, writes what it saw to the body's crew
(see Crews below): the box's item totals once it was opened, also after `container_full`,
`inventory_full` or `missing_item` (what a partial move moved stays moved), and `not_a_container`
forgets the cell. A hopper, dispenser or dropper is nobody's stock: nothing is written for it.

### `fill`
Puts items into single slots of any block that holds some: chests, hoppers, furnaces, brewing stands and the like
through their menu, chiseled bookshelves, shelves, lecterns, jukeboxes and decorated pots by using the item on them.
Request: `{"pos":[x,y,z], "slots":[{"slot":0,"item":"minecraft:dirt","count":5}, ...]}`; no `slots` only looks.
`item` is an item key (an id, with its data components when it is a special one). A slot is brought up to `count`:
what does not belong there comes out first, and what it holds beyond the ask stays. A double chest's halves are asked for
each by its own cell. A slot that cannot be filled does not keep the others from it.
`_done`: `{"pos", "inside":[{slot,item,count,data?}]}`: all the block holds now.
`_failed`: the first reason, with `inside` once the block was seen into: `not_a_container`, `missing_item`,
`inventory_full`, `slot_refused` (the slot does not take the item), `slot_taken` (a lectern or pot that gives nothing
back), `cannot_open`, `out_of_reach`, `no_line_of_sight`, `bad_slot`, `invalid_count`.
Live check: `scripts/check-fill.py`.

### `write`
Writes one side of a sign, standing, on a wall or hanging. Request: `{"pos":[x,y,z], "front":true, "text":
{"front":{"lines":["","Ores"],"color":"orange","glow":true}, "back":{...}, "waxed":true}}`; without `text` it only reads.
`text` is what the whole sign is to say in the end (a side left out may say anything); the visit does the `front` or
the back of it, from where the body stands in front of that side. It types the words, then uses the dye and the ink
(`ink_sac` takes a glow away), and waxes the sign when the other side is right already.
`_done`: `{"pos", "sign":{front?, back?, waxed}}`: all it says now; a side nobody wrote on is left out.
`_failed`, with `sign`: `wrong_side`, `waxed` (it says something else and takes nothing more), `missing_item` (the words
are there without their dye or ink), `cannot_edit` (somebody else is writing on it), `sign_refused`; without:
`not_a_sign`, `out_of_reach`, `no_line_of_sight`.
Placing a sign with `place_block` closes its editor at once, so that another body can write on it.
Live check: `scripts/check-signs.py`.

### `furnish`
Puts up an item frame, painting, armor stand or minecart, unless it is there, and gives it what belongs in it or on it.
Request: `{"pos":[x,y,z], "fixture":{"type":"minecraft:item_frame", "cell":[x,y,z], "facing":"south", "item":"minecraft:clock",
"turns":3}}`; a painting has `variant`, a stand `yaw` and `worn` (`{"head":"minecraft:iron_helmet"}`), a cart `slots` as in `fill`.
`_done`: `{"pos", "fixture"}`: what is there now. A painting's `variant` is the one the game chose.
`_failed`, with `fixture` when something is there: `missing_item`, `slot_taken`, `slot_refused`, `cannot_open`, `no_effect`;
without: `no_room` (the game refused it), `no_support_face`, `out_of_reach` (three blocks), `no_line_of_sight`.
Live check: `scripts/check-furnish.py`.

### `hatch`
Uses a spawn egg on the floor of a cell, as a creative player does, and then gives the animal its `item`: a sheep's dye, the
bone a wolf is tamed with (one at a time until it takes). A slab or a carpet in the cell is the floor.
Request: `{"pos":[x,y,z], "type":"minecraft:sheep", "item":"minecraft:red_dye"}`; `item` may be left out.
`_done`: `{"pos", "entity", "type", "given"}`; `given` is false when the item did not take or the animal was out of reach.
`_failed`: `no_egg`, `missing_item` (a survival body has none), `no_support_face`, `out_of_reach`, `no_line_of_sight`,
`no_effect` (the game let none come).
Live check: a creative run of `farmyard.build.json` (`scripts/make-farmyard.py`), compared by `scripts/analysis/check_fittings.py`.

### Places
The place book (`PlaceBook` in `mcb-core/companion`) is per body and dimension. The body files its own `home` (provenance `spawn` at the
first spawn) and `death` (provenance `died`); the intents `remember_place` and `list_places` name and list the rest
([orders](../mcb-core/orders/API.md)). A goto job's `{place:name}` target is looked up in the same book (`unknown_place`).

### Teams: `team_set`, `team_clear`, `team_note`, `GET /teams`
The hub-wide team book (`TeamBook` and `Directive` in `mcb-core/combat`, served by `TeamOps`); the team member key is the player name. Each op replies `<op>_done` (with `request_sequence`) or `<op>_failed` with `reason` and `detail`.
- `team_set {teams:{name:[members]}, arena?, mode?, match_id?, solo?:[team], roles?:{member:role}}` replaces every team (and its plans, strategies, notes and claims) -> `_done {snapshot}`. A member on two teams, or a `solo` name that is no team -> `bad_request`.
- `team_clear {match_id?}` -> `_done {cleared, snapshot}`; with a `match_id` that is not the current match nothing is cleared. Orders given to bodies are left alone.
- `team_note {team, plan? | strategy?:{mode, focus?, leader?} | message?, by?, sender?, channel?}` -> `_done {strategy?}` (the kept strategy). Unknown team -> `not_found`; nothing to set, a bad strategy mode or a leader off the team -> `bad_request`.
- A bot's order for the fight (`focus protect regroup split kite hold flank auto`) is given and read with the `tactic` intent. It lasts 25 s, `ttl_s` 0 until it is replaced, and reads `auto` once over. A `weapon` nothing can wield is left out and told with `weapon_dropped`.
- Target claims are written by the Java `attack` job itself (there is no claim op).
- `GET /teams` -> `{arena, mode, match_id, teams:{name: snapshot}}`; `?team=<name>` one snapshot (404 `unknown_team`); `?bot=<player>` that player's team snapshot plus `claims` of its teammates. A snapshot: `team, arena, mode, match_id, members, plan, plan_by, solo, roles, strategy, bot_states, recent_messages`.

### The guard: `defense_set`, `defense_stop`
The mod's `GuardLayer` (`mcb-core/companion`) defends every ready body each tick, before the jobs: it decides
(fight, arm, regroup, shelter, burrow, walk away, escape) and carries the action out, borrowing the body from its job
and handing it back. An arena `attack` job stands it down. Both ops are job-safe.
- `defense_set {floor_health?, threat_radius?, ally_radius?, base_radius?, enabled?}` changes this body's settings
  (bounds as `DefensePolicy.BOUNDS`) -> `_done {defense:{defending, resting_ticks, policy, enabled}}`; a non-number,
  a value out of bounds or a non-boolean `enabled` -> `_failed {reason:"bad_request", detail}`.
- `defense_stop {}` ends a defence in progress and rests the guard 200 ticks; nothing to stop is not an error.
- Events (scoped to the body): `defense {action, reason, job}` when the action changes, `defense_step {action, ...outcome,
  job}` after each step, `defense_end {end:clear|stopped|died, steps, job}`. `job` is the borrowed Java job's id.
- `GET /state` carries the same `defense` map.

## Job ops (mcb-core jobs on live bodies)

The server owns one mcb-core `JobHub` (`ServerJobs`, beside `BodyHub`). A job drives one or more bodies
through `LiveBody` (mcb-core `Body`), and every action runs the op code documented above. Python:
`mclab.jobs_client`; live checks: `scripts/check-jobs.py`, `scripts/check-companion-jobs.py`.

**Tick order** (`BodyHub` pre-tick): body heads, then the bridge inbox (requests run), then
`WorldWatch.flush()` (last tick's block changes reach their watchers), then `jobs.tick()` (gone bodies
leave, every job ticks once, events and snapshots publish), then `walks.tick()` (every body's
navigator, see `goto` below), then each body's `preTickTail` (motors, watchdog). A job therefore sees
this tick's requests and last tick's world changes, and its actions start before the motors run. A walk
a job starts plans in the same tick, and the motor order the navigator gives takes its first step in that
tick too.

**A body in a job** refuses every direct op except `heartbeat`, `cancel_route`, `release`, `despawn`,
`trace`, `dump_knowledge`, `region_dump` and `gather_plan`, plus `/controls`. The refusal is
`body_in_job:<job id>`.
`job_cancel` and `job_stop` always work. The idle watchdog does not run while the body is in a job. A body that is
despawned, retired or dies leaves its job at the start of the next tick (`job_body_gone`, then `job_left`).

Acks are `<op>_done` `{request_sequence, job_id, ...}` or `<op>_failed` `{request_sequence, job_id?,
reason, detail}`.

### `job_start`
`{job_id, kind, bodies?:[id], dimension?, when?:"now"|"queue", replace?:bool, ...kind payload}`. `_done`:
`{job_id, kind, bodies, queued}`. Without `dimension` the job runs in the first body's. A body that is busy (in a job,
or waiting for a queued one) refuses the start, unless `replace` ends the bodies' jobs and drops their queued ones first
(`why` `replaced`), or `when:"queue"` lets the job wait until all its bodies are free. A body's queued jobs start in the
order they came, in the tick the one before ends. A body that is not ready is waited for; any other reason a queued job
cannot start ends it FAILED with a readable snapshot (`job_dequeued`). Failures: `bad_request` (detail names the field),
`job_exists`, `unknown_kind`, `unknown_body`, `body_not_ready`, `body_in_job`, `unknown_dimension`, `other_crew`
(`detail` `<body> is in <crew>`: every body of a job is of the first body's crew, checked when the job is queued too). A kind is a factory registered by name in mcb-core's `JobHub`
(`register(kind, factory)`; `BodyHub` registers the mod's kinds); the factory reads its payload with `JobPayload` and reports a malformed
field as `bad_request`. A job id is refused with `job_exists` while that job runs and while it is among the 64
most recently finished jobs.

`survives_restart: true` in the payload keeps a `build` or `creative_build` over a restart ([BUILDING.md](BUILDING.md#after-a-restart)):
with its bodies gone it is `PARKED`, and it goes on when a body of the same name is ready. The id stays the same.

Kinds `build` and `creative_build` take `device: <id>` in place of `template`, and `try_device` tries what they built
([REDSTONE.md](REDSTONE.md#asking-for-one)).

### `job_join` / `job_leave`
`{job_id, body}`. `_done`: `{job_id, body}`. Join failures: `no_running_job`, `unknown_body`, `body_in_job`,
`other_crew` (`detail` `<body> is in <crew>`). Leave failure: `not_in_job`.

### `job_cancel`
`{job_id, why?}` (default `requested`). `_done`: `{job_id}`. Failure: `no_running_job`. A queued job is dropped and
ends CANCELLED, and so does a parked one.

### `job_release`
`{job_id}`. `_done`: `{job_id}`. Failure: `no_kept_job`. A build that ended DONE keeps its cells owned (see "Job events");
this op is the owner's way to let them go. Walks then treat the cells as free again, and a job waiting on them goes on.

### `job_stop`
`{body, why?}` (default `stop`). Ends whatever the body does, in one tick: its job (the job ends for its other bodies
too), its queued jobs, its walk and its running action. `_done`: `{body, stopped?, cancelled:[ids]}`, where `stopped` is
the job that ended and `cancelled` the queued ones. Failure: `unknown_body`. An idle body answers with nothing stopped.
A player's `/mcb stop` does this for each companion it means: a body spawned with `companion: true`. `/mcb stop` means the
only companion (with several it stops none and lists them), `/mcb stop <name>` that one and `/mcb stop all` every one.
A lab job's bodies are never stopped by it.

### Job events
`job_started`, `job_joined`, `job_left`, `job_body_gone`, `job_cancelled`, `job_ended` `{status}`,
`job_error` `{where, error}`, `job_kept` `{cells}` (a job that ended DONE keeps `Job.keeps()` owned: a finished build keeps its
walls, roof, floor and doors, not its inside; no walk breaks or places in them, and walks use the doors; saved in
`mcb-kept.json` in the world root and reloaded at start), `job_released`, `job_parked` `{why}` and `job_unparked` (a job that outlives the server waits for its bodies, and goes on), and any event a kind emits. Each carries `job_id` and `job_tick`, and goes
into the bridge event log. A job that throws ends FAILED and emits `job_error`; its watches close, its claims
are released, and the other jobs keep running (`JobHub` isolates each job).

### The body agenda and hand-offs (slice 1, Dec 18)
Each body has one agenda in the `JobHub` (`docs/design/BODY_AGENDA_2026-12-18.md`), ticked before the jobs. The job's
worker is the body's `Route`; anything else that needs the body posts a **stop** (`give`, `take`; meals, pickups and
the guard follow in later slices). Urgency: `NOW` (taken at once, preempts a lower running stop, which fails
`preempted:<kind>`), `AT_BREAK` (taken when the worker is between units or on a plain walk), `WHEN_IDLE`. A worker
mid-place, mid-break or climbing is BUSY and only a `NOW` stop takes it. A stop of at most 600 ticks
(`BodyAgenda.SHORT_TICKS`) keeps the job's claims; a longer one (or an overrun) gives back what only this body held
(`Route.letGo`). A body that waits `STARVED_TICKS` (1200) for a stop gets `stop_starved`. When the stop ends the worker
decides afresh (`Route.rejoin`).
- The job holds a guarded `Body` view. While a stop holds the body its actions fail `body_on_stop` (and a
  `body_conflict` event) and `cancel` does nothing, so no second writer reaches the body.
- **Hand-off.** A body that has what a teammate needs posts a `give` stop in its own agenda (food `AT_BREAK`); the
  receiver runs a `take` stop. They meet on a `HandoffRendezvous`: the giver finishes its current unit, food is
  met where the giver is, materials where a working receiver is (an idle or waiting side walks). The giver throws,
  the thrown drop is reserved for the receiver for 600 ticks (every drop view hides it: build, site, gather, strays),
  and the receiver picks it up. A suck-back by the giver is repositioned once; the second ends `sucked_back`.
  Failures name the cause: `partner:<reason>` when the other side ended first (for example
  `partner:preempted:defend`), `reposition_stuck`, `drop_lost`, `sucked_back`.
- Events (scoped to the body): `stop_requested`, `stop_declined`, `stop_started`, `stop_preempted`, `stop_ended`
  (carries the end, the ticks and `short_ticks`, the 600 limit), `stop_starved`, `stop_route_ended`, `body_on_stop`,
  `body_conflict`. Ending a job's route (`end`) cancels the stops waiting on it.

### `GET /jobs` and `GET /jobs?id=<job id>`
Without `id`: `{schema_version, launch_id, running:[id], queued:[{id, kind, bodies, position}], finished:[id], kept:[{id, kind, dimension, cells}],
parked:[{id, kind, dimension, waits_for:[name]}]}` (`cells` is a count).
With `id`: `{schema_version, launch_id, id, kind, status, bodies, state}`, where `state` is the kind's snapshot. A missing id gets 404
`{error:"unknown_job"}`. The 64 most recently finished jobs keep their snapshot
(`JobHub.KEEP_FINISHED`). Snapshots are published
on the server thread and served from the HTTP thread.

### Crews (what a group of bodies knows of its chests)
mcb-core `Crews` (`ServerCrews`, beside the `JobHub`; spec: `docs/CREW_MEMORY.md`). Every body is in one crew
(default `all`) and shares that crew's container memory per dimension. A ready body is attached to its crew's stock
for its dimension at the start of each tick (a dimension change re-attaches) and detached when it goes. Every
`container` op writes to the body's crew stock, and a job reads the stock of its first body's crew (in the job's
dimension), so what one body sees every other body of the crew and every later job knows. The crew tick is the
server tick count, for job and direct observations alike.
- **Spawn:** the spawn request takes an optional `crew` (an id like a job id, `[A-Za-z0-9_.:-]{1,80}`; absent =
  `all`). A malformed one refuses the spawn before any body is made (`bad_request: crew`, as `invalid_name` is).
- **`crew_assign`** `{body, crew}`: `_done` `{body, crew}`. Failures: `bad_request`, `unknown_body`,
  `body_not_ready`, `in_job` (`detail` `<body> is in <job>`). The body's reservations in its old crew are released.
- **`GET /crews`**: `{schema_version, launch_id, crews:[{crew, dimension, containers:[{cell:"x,y,z", contents:{},
  seen_by, seen_tick}], members:{<body>:{item:count}}, reservations:[{body, cell, item, count, expires}],
  sightings:[{block, cell, count, seen_tick}]}]}` (where the crew saw what can be gathered), one
  entry per crew and dimension with a stock or members. Published on the server thread like `/jobs`.
- **Saved** in the world folder as `mcb-crews.json` (`{crews:{<crew>:{<dimension>:[{cell, contents, seen_by, single?, other?}]}},
  sightings:{<crew>:{<dimension>:[{block, cells, count}]}}}`; seen containers only; a file without `sightings` loads too) after every world save and when the server stops, written to `mcb-crews.json.tmp` and then
  moved. Loaded when the server starts (a loaded container has `seen_tick` 0). An unreadable file is moved to
  `mcb-crews.json.broken` and logged; the server starts with empty crews.

### Kind `script` (for tests)
`{steps:{<body>:[{do:"break"|"place"|"peek", pos:[x,y,z], state?}]}, watch?:[[x0,y0,z0],[x1,y1,z1]],
hold?:bool}`. Each body walks to reach its step (with `WalkThenAct`) and then acts. `peek` opens a container
and reads it without moving anything. Up to 256 steps. State: `{why, bodies:{<id>:{status, reason, steps,
done, results:[{do, pos, status, reason, detail, items?}]}}, changes:[[x,y,z,old,new]], changes_dropped}`.
The changes list keeps the first 256 changes inside `watch`. The job ends DONE when every script finished
without a failure. It ends FAILED with `step_failed` or `no_workers`. With `hold` it keeps running until
cancelled. A job body walks with the Java navigator (`Walks`, see `goto`) under `WalkRules.OPEN`: every
ability is on, so it digs, places and climbs to its target. No walk, a job's or a `goto` op's, cuts or builds in
the cells another running job owns (`JobHub.ownedByOther`, asked with the body's dimension).

### Kinds `goto` and `follow`
`goto`: `{target:{pos:[x,y,z]}|{player:name}, radius?:0..32 (2), hint?:[x,y,z]}`. Every body walks to within `radius` of
the place, or of the player wherever they walk meanwhile. `follow`: `{player, distance?:2..8 (4), hint?:[x,y,z]}`. Every
body keeps within `distance` of the player (each further body one block more) until the job is cancelled. `hint` (whole
numbers) is where to look for a player out of sight. Snapshots, reasons and rules: `mcb-core/companion/API.md`. Live
check (not run yet): `scripts/check-companion-jobs.py`.

### Kind `attack`
`{target?:{mob:id}|{player:name}|{arena:name|true}, weapon?:item}`; no target is the nearest hostile. One body fights
with the per-mob tactic and weapon, heals and buffs mid-fight, and looks again after every fight. Outside an arena it
ends at the body's defence floor (`low_health`), on a kill, or when the target is gone; an arena attack hunts every wave
mob until the match ends and stands the guard down. Snapshot `stage, detail, reason` plus the tally (`outcome, target,
kills, hits, damage, crits, fights`) and `waves_cleared, waves` in an arena; `job_step` events carry each fight. Rules
and reasons: `mcb-core/companion/API.md`.

### Kind `gather`
`{want:{item|"#tag":count}, home?:[x,y,z], explore_cap?:0..64, vision_radius?:1..64, deliver?:{container:[x,y,z]|null},
keep?:[items], starter_tools?:bool, spare_pickaxes?, carry_logs?}`. Plans with the Java gather planner and runs the
plan with every joined body (mine, collect drops, craft, smelt, transform, hunt with `fight`, shear with
`use_entity`, eat, deliver to a chest). Walks under the job's rules (delivery chest and stations protected, no fall
damage). Ends `done`, `missing` (state `missing:[{item, reason}]`), `stalled` or `cancelled`. Payload, snapshot,
events and claims: `mcb-core/gather/API.md`. No live check yet.

**Job walks.** A job walks its bodies with `Body.goTo(Goal, WalkRules)` (mcb-core `base`). `WalkRules` is
the same five additions as the goto op's `policy` (`protectedCells`, `costlyCells`, `keepShut`, `reserved`,
`noFallDamage`), and `goTo(goal)` is `WalkRules.OPEN`. Abilities are never switched per task. A build job
passes its plan's cells as protected, and its fetches and stows walk under the job's rules too. The rules
belong to that one walk.

**Job body actions.** Beyond the direct ops' surface, a job body reads `vitals()` (health, max health, food,
saturation), breaks with a chosen tool (`breakBlock(cell, tool)`), runs a furnace (`furnace(cell,
FurnaceOrder)`: peek, load, fuel or take; the action carries the `FurnaceState` afterwards) and eats a chosen
item (`eat(item)`). Furnace failures: `not_a_furnace`, `out_of_reach`, `cannot_open`, `missing_input`,
`missing_fuel`, `not_smeltable`, `not_fuel`, `slot_occupied`, `inventory_full`. The simulator implements the
same surface with the same codes (it has no `cannot_open`).

### `region_dump`
`{box:[[x0,y0,z0],[x1,y1,z1]], containers?:[[x,y,z]], dimension?}`. It needs no job and is allowed while a
body is in one. The reply is the stage-file shape, in parts: `region_dump_part` `{request_sequence, part,
parts, cells:[[x,y,z,state]]}`, then `region_dump_done` `{request_sequence, box, dimension, parts, cells,
unloaded, containers:[{pos, contents:{item:count}}]}`. Cells come in x, y, z order with air included, 2048
cells per part. Cells in unloaded chunks are skipped and counted in `unloaded`. Container contents come from
chests, barrels and shulker boxes inside the box or listed in `containers` (up to 256). The box holds at most
131072 cells. Failures: `bad_request`, `too_large`, `unknown_dimension`.

### `gather_plan`
`{want:{item|"#tag":count}, inventory?:{item:count}}`. What the gather planner would do to hold `want`
starting from `inventory` (default empty). Read-only: it looks at no world, container or body, needs no job
and is allowed while a body is in one. `gather_plan_done` `{request_sequence, tasks:[{type, ...}],
missing:[{type:"Missing", item, reason}], cost, surplus:[[item,count]]}`, the shape of the planner golden
(`mcb-core/golden/gather/plan.json`): `type` is the step's name (`Gather`, `Hunt`, `Shear`, `Craft`,
`Smelt`, `Transform`, `PlaceStation`, `Equip`), the other keys are its snake_case fields, and a null field is
left out on the wire. A `Gather`, `Shear` or `Transform` step under a worn tool's replacement also has
`hold:{awaits, barred}` (it waits for `awaits` to be replaced; it wears none of `barred`); the op's inventory
carries no wear, so its own answers have none. No known stations, blocks or kit are assumed. Failures: `gather_plan_failed`
`{request_sequence, reason:"bad_request", detail}`. Python: `mclab.jobs_client.gather_plan`.

### World change feed (no op)
A mixin on `LevelChunk.setBlockState` records every real state change on the server thread.
`WorldWatch.flush()` delivers the changes in order, at the start of the next tick, to the subscriptions
whose box holds them (`WorldChanges.changed(cell, old, new)`). The state text is cached per `BlockState`.
With no subscription the cost is one list check per block change. With subscriptions it is a box test
per subscription and the buffered entries. Jobs subscribe through `JobContext.watch`, and `JobHub` closes
the watch when the job ends.

## `goto` (the Java navigator, admin)

Walks one body to a goal with mcb-core's `Navigator` (mcb-core/nav/API.md): it plans one search over every
standing spot the goal has (those it would have to dig out included), follows with the route / step / leap motors, replans on block changes, and ends with nav's reason
code. Python: `mclab.jobs_client.goto` (`send_goto` + `wait_goto`); live check: `scripts/check-goto.py`.

Request: `{op:"goto", goal, policy?}`.
- `goal` is exactly one of:
  - `{stand_on:[[x,y,z], ...]}`: 1 to 64 feet cells; the one that is cheapest to walk to wins.
  - `{near:[x,y,z], radius, height?}`: any feet cell within `radius` blocks (0..32, straight line between
    cells) and at most `height` levels above or below (0..384, default the radius). It is one plan to the
    whole region, so no cells are listed. Python: `jobs_client.near(cell, radius, height=None)`.
  - `{reach:[x,y,z], purpose:"break"|"place"|"use", state?, avoid?:[[x,y,z]], distance?}`. `state` (a
    blockstate, up to 512 characters) is required for `place` and refused otherwise. `avoid` lists cells the
    body must not stand in (up to 64). `distance` (more than 0, default 4.5) is how far from the eye the work
    may be; the body's own reach caps it. The walk never digs the target itself (to break it is the caller's
    work), but it does dig its way to a buried one.
  - `{reach_any:[[x,y,z], ...], purpose:"break"|"use", avoid?:[[x,y,z]], distance?}`: 1 to 64 targets that
    are as good as each other (any of these ore cells). One walk to wherever one of them can be worked from;
    `outcome.targets` says which. Not for `place`: each of those has its own state. A `break` is done at
    once when every target is already gone.
- `policy` (all keys optional; none at all is `WalkRules.OPEN`: everything on). The keys only add:
  `protected:[[x,y,z]]` (cells the walk never edits) and `keep_shut:[[x,y,z]]` (doors and gates left as they
  are), up to 4096 cells each; `costly`: up to 4096 `[x,y,z,cost]` cells the walk may break only at that
  extra cost (a built block; cost > 0); `reserve:{item id: count}` (up to 64 items, 0..2304 each: what the
  walk must leave in the inventory); `no_fall_damage` (boolean).
- An unknown or malformed key is `bad_request` with the field as detail (`goal.purpose`,
  `policy.reserve`, ...). There is no key that switches an ability.

Replies (each with `request_sequence`):
- `goto_started` `{goal}` once the walk is accepted.
- `goto_done` `{reason:"", detail, outcome}` when it arrives.
- `goto_failed` `{reason, detail, outcome?}`. Reasons from nav: `unreachable`, `no_spot`, `no_progress`,
  `stuck`, `cancelled`, `refused`. Refusals before any walk (no `outcome`): `bad_request`,
  `body_not_ready`, `body_busy` (detail names what drives the body: `break_block`, an action op's name or `controls`).
- A stopped walk is `cancelled` and its detail starts with why: `cancel_route: ...`, `release: ...`,
  `replaced: ...` (a new goto), `body_not_ready: ...`, `retired: ...`, `player_stop: ...`.
- `outcome`: `{end:[x,y,z], spot?:[x,y,z], targets:[[x,y,z]], ticks, plans, replans, last_plan,
  motor_reason, boxed_in, damage, no_spot_why, placed:[[x,y,z]], broken:[[x,y,z,old state]]}`. `targets`: the
  `reach` / `reach_any` cells that can be worked from where the body arrived (empty when it failed, or
  arrived because nothing was left to do).

Nav's own events (`walk_finished`, `plan_accepted`, `plan_finished`, `partial_route`,
`route_edge_unfollowable`, ...) go
to the same body's event log.

**One driver per body.** While a goto walk runs, the body refuses every op except `goto` (which replaces
it), `heartbeat`, `cancel_route`, `release`, `despawn`, `trace`, `dump_knowledge`, `region_dump` and
`gather_plan`, with `body_in_goto`; `/controls` is refused the same way. The reverse is `body_busy` above. A body in a
job refuses `goto` with `body_in_job:<job id>`. `cancel_route` (and `release`, and a companion's `/mcb stop`) ends the walk.
The idle watchdog does not run while a goto walk runs.

**Hosting** (`Walks`, mcb-body). One `Navigator` per body over thin ports: `LiveMotors` (the motor slots
the follow ops use; the motors read nav's `NavFacts`, so motor and planner judge the same cells, and they
open doors except `keep_shut` ones), `LiveSense` (pose, velocity, water and air, food, health,
inventory, and living entities near a point), `LiveWorld` + `LiveShapes` + the knowledge pack's
`BlockTable`, the `JobHub`'s one `ClaimTable` (walks and jobs see each other's standing spots), the 10 ms
plan slice, and the body's event log. A `WorldWatch` box of +-48 x +-24 blocks around the body feeds the navigator's block changes; it
re-centres once the body has moved 16 blocks.

## Arena ops

Admin ops for the protected arena runtime ([ARENA_RUNTIME.md](ARENA_RUNTIME.md): plan, rules, events,
status shape). They need **no body, run or episode**; the envelope still needs `sequence` and
`request_id`, and the ack carries both back. Acks are `<op>_done` / `<op>_failed` (`reason`, `detail`).
Python: `CompanionBody.arena_*`, `mclab.arena.client.ArenaClient`, `mcplay arena ...`.

### `arena_build`
Either `{plan, origin?:[x,y,z], name?, dimension?}` (a plan file's JSON) or `{design, params?, at?:[x,y,z],
name?, dimension?}` (a design of `core.arena.design.Designs`: `vault`, `duel`, `hall`, `crossroads`,
`crash_site`); exactly one of `plan` and `design`, `params` only with a design, `origin` and `at` not both. With
no cell the arena takes the first free slot east of the lobby. Validates the whole plan first (the one
`PlanValidator`, every problem named), then places it in time-budgeted batches over ticks (forceloading its
chunks), and persists the registry. `name` defaults to the plan's name. `arena_build_done`: `{name,
state:"building", cells, chunks, bounds}`; progress comes as `arena_build_progress`, the end as `arena_built` or
`arena_build_aborted`. Failures: `bad_plan`, `unknown_design`, `bad_params`, `design_failed`, `bad_block`,
`overlap`, `unknown_dimension`, `busy`.

### `arena_plan`
`{design, params?}`. Builds the design's plan without placing anything. Design `custom` takes the arena form's
`params`: `name`, and optionally `description`, `width`, `depth`, `height`, `per_team`, `mobs`, `cover`, `floor`, `wall`, `seed`. `arena_plan_done`: `{design, plan, problems}`
(the plan's JSON with its `description`, and what the validator says; empty means usable). Failures:
`unknown_design`, `bad_params`, `design_failed`.

### `arena_remove`
`{name, restore?:false}`. Drops the arena (protection ends). With `restore:true` the bounds are
cleared to air first (state `clearing`, then `arena_removed {restored:true}`). `arena_remove_done`:
`{name, restoring}`. Failure: `unknown_arena`.

### `arena_list`
`{}`. `arena_list_done`: `{arenas:[summary]}` (name, dimension, state, origin, size, bounds,
capacity, teams, mob_spawns, spectator, match_state).

### `arena_status`
`{name}`. `arena_status_done`: the summary plus `build` (while a job runs), `match` and
`blocked_spawns`. Failure: `unknown_arena`.

### `arena_start`
`{name, mode:"waves"|"teams", waves?:[{mobs:{type:count}, delay_ticks}], participants?:[names],
teams?:{team:[names]}}`. Waves mode needs `waves`; participants default to the players inside the
bounds. Teams mode assigns round-robin unless `teams` is given. `arena_start_done`:
`{name, mode, participants, waves?}`, then `arena_match_started`. Failures: `unknown_arena`,
`arena_not_ready`, `match_running`, `no_mob_spawns`, `over_capacity`, `unknown_entity`,
`not_a_mob`, `participant_offline`, `no_participants`, `duplicate_participant`, `bad_request`
(malformed waves), `not_allowed` (forbidden mob).

### `arena_stop`
`{name}`. Ends the running match (mobs discarded, scoreboard team removed) and the arena's series, also one
that is waiting for its players. `arena_stop_done`: `{name, state:"stopped"}`; a match that was on also emits
`arena_match_stopped`. Failure: `no_match`, with neither.

### `arena_protected` (existing ops)
`place_block`, `use_block` (item use that would place or burn) and `break_block`, and the scaffold
ops built on them, fail with `arena_protected` when the target cell is inside an arena's bounds.

## Lab support (mcb-lab, not the body)

### `kit` (lab op, acts on the current body by name, like `fixture`)
Request: `{"op":"kit", "player":"<body name>", "inventory":[{"item":"minecraft:oak_log","count":8}, ...],
"place":[{"state":"minecraft:crafting_table","offset":[2,0,0]}, ...], "clear":[dx,dy,dz radius]}`.
Clears the inventory and sets these stacks. Places blocks at offsets from the
body's feet cell. `clear` sets the box feet-cell +-dx, 0..dy, +-dz to air (the body's two cells excepted), puts stone under
it where the floor is air, and removes item entities. Order: clear, place, inventory (each part optional;
`inventory` replaces the whole inventory). `state` is any block-state string (`minecraft:air` works).
Extra parts, applied after `inventory`: `"food": 0..20` sets the food level (saturation 0);
`"summon":[{"entity":"minecraft:sheep","offset":[3,0,0],"baby":false}]` spawns entities at offsets from
the body's feet cell (max 16). **Fixture simplification:** summoned mobs get `setPersistenceRequired()` and
`setNoAi(true)`, so they stay where put and do not despawn (a wandering animal would leave reach during a check);
a `clear` also removes mobs in its box. A `place` entry may carry `"contents":[{"item":"minecraft:shulker_box","count":4}]`
(chest, barrel or shulker box; stacks split at their maximum size into the first free slots), e.g. a supply
chest holding shulker boxes: `{"state":"minecraft:chest[facing=north]","offset":[3,0,0],"contents":[...]}`.
`"equip":[{"slot":"feet","item":"minecraft:leather_boots"}]` wears items in `head`/`chest`/`legs`/`feet`/`offhand`
(max 6, one per slot; `invalid_slot`, `unknown_item`, `duplicate_slot` refuse the whole kit part).
`"effects":[{"effect":"minecraft:speed","amplifier":1,"ticks":600}]` clears the subject's effects, then applies these
(amplifier 0..255 default 0, ticks 1..1,000,000 default 1200, max 16; `unknown_effect`, `invalid_amplifier`,
`invalid_ticks`). Both run after `inventory`; `kit_done` adds `worn` and `effects` counts. The shared move recorder
(`scripts/record-move.py`) lays a scenario's `setup` (any of these fields) after its bare-floor reset.
`"bare":true` strips the body first (inventory, armor slots, effects, freeze ticks, fire) and heals it to full so a scene starts clean; the recorder sets it (with `food` 17 unless the scene says otherwise, so nothing heals on its own mid-recording) and puts back every cell a scene placed. A `move_record` header carries `gear` (`leatherBoots`, `ticksFrozen`) and each row `frozen` (freeze ticks), so a replay starts from the same gear.
`"random_ticks": 0..4096` sets the world's `random_tick_speed` (the game's own is 3), so that plants grow sooner; it stays until it is set again (`invalid_random_ticks`).
`"nearby": <radius up to 32>` adds a list of the entities around the body to `kit_done` (a lab-side debugging
view): `type`, `uuid`, `position`, and for items `item`, `count`, `container` (stacks inside a shulker
box item), for sheep `sheared`.
`kit_done` data: `cleared`, `placed`, `stacks`, `summoned`, `summoned_entities` (`[{entity, uuid}]`), `nearby`;
`kit_failed`: `reason`. Refused during course episodes and other runs; **allowed inside a running natural
session** (`natural_start`), where the usual run/episode/body identity must match.
Events `kit_done` / `kit_failed`. Only the lab grants items; the body never
does (D9).
