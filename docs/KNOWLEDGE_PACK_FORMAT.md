# Knowledge pack and build file formats (version 1)

Contract between the body's `dump_knowledge` op (producer), the schematic
converter, the gathering planner ([GATHERING.md](GATHERING.md)) and the builder
([BUILDING.md](BUILDING.md)) (consumers).
Change this file first when a format changes, and bump `schema`.

All ids are namespaced strings (`minecraft:oak_planks`). Tags are written with a
leading `#` (`#minecraft:planks`). Every file is UTF-8 JSON with a top-level
`"schema": 1`.

## Pack layout

`knowledge/<pack_id>/` where `pack_id` = `<game version>-<first 12 hex of sha256
over sorted "modid@version" lines and datapack names>`, e.g. `26.3-3f9a0c1b2d4e`.

### `pack.json`
```json
{"schema": 1, "pack_id": "26.3-3f9a0c1b2d4e", "game_version": "26.3",
 "data_version": 4671, "mods": ["fabricloader@0.19.5", "minecraft@26.3", "..."],
 "datapacks": ["vanilla"], "created": "2026-11-01T20:00:00Z"}
```

### `items.json`
```json
{"schema": 1, "items": {
  "minecraft:wooden_pickaxe": {"stack": 1, "durability": 59,
     "tool": {"kind": "pickaxe", "tier": "wood", "speed": 2.0}, "fuel_ticks": 200},
  "minecraft:oak_planks": {"stack": 64, "fuel_ticks": 300},
  "minecraft:stick": {"stack": 64, "fuel_ticks": 100}}}
```
`durability` only for damageable items; `tool` only for mining tools (`kind` one of
`pickaxe`, `axe`, `shovel`, `hoe`, `sword`, `shears`; `tier` one of `wood`,
`stone`, `copper`, `iron`, `gold`, `diamond`, `netherite`, or the mod's own tier id);
`fuel_ticks` only for furnace fuels.

### `blocks.json`
```json
{"schema": 1, "blocks": {
  "minecraft:stone": {"item": "minecraft:stone", "hardness": 1.5,
     "needs_correct_tool": true, "mineable": ["pickaxe"], "gravity": false,
     "needs_support": null, "properties": {}},
  "minecraft:oak_stairs": {"item": "minecraft:oak_stairs", "hardness": 2.0,
     "needs_correct_tool": false, "mineable": ["axe"], "gravity": false,
     "needs_support": null,
     "properties": {"facing": ["north","south","west","east"], "half": ["top","bottom"],
                    "shape": ["straight","inner_left","inner_right","outer_left","outer_right"],
                    "waterlogged": ["true","false"]}},
  "minecraft:wall_torch": {"item": "minecraft:torch", "hardness": 0.0,
     "needs_correct_tool": false, "mineable": [], "gravity": false,
     "needs_support": "facing_opposite", "properties": {"facing": ["north","south","west","east"]}},
  "minecraft:fire": {"item": null, "...": "..."}}}
```
- `item`: `Block.asItem()` id, or `null` when the block has no item.
- `full_cube`: the default state's collision shape is a full block (from the game, so modded
  blocks are right too). Footholds and temporary blocks need it. Packs dumped before it lack the
  key; readers treat that as not known.
- `needs_support`: `null`, `"below"` (torch, carpet, door, sapling), `"facing_opposite"`
  (wall torch, ladder, wall sign), `"any_face"` (button, lever per `face` property),
  `"above"` (hanging lantern etc.).
- `mineable`: tool kinds from the `minecraft:mineable/*` tags.

### `tags.json`
```json
{"schema": 1, "items": {"#minecraft:planks": ["minecraft:oak_planks", "..."]},
 "blocks": {"#minecraft:logs": ["minecraft:oak_log", "..."]}}
```
Fully expanded (nested tags resolved).

### `recipes.json`
```json
{"schema": 1, "recipes": [
  {"id": "minecraft:oak_planks", "type": "minecraft:crafting_shapeless",
   "station": "inventory",
   "ingredients": [{"options": ["#minecraft:oak_logs"], "count": 1}],
   "result": {"item": "minecraft:oak_planks", "count": 4}},
  {"id": "minecraft:wooden_pickaxe", "type": "minecraft:crafting_shaped",
   "station": "crafting_table", "width": 3, "height": 3,
   "pattern": ["XXX", " # ", " # "], "key": {"X": ["#minecraft:planks"], "#": ["minecraft:stick"]},
   "ingredients": [{"options": ["#minecraft:planks"], "count": 3},
                   {"options": ["minecraft:stick"], "count": 2}],
   "result": {"item": "minecraft:wooden_pickaxe", "count": 1}},
  {"id": "minecraft:iron_ingot_from_smelting_raw_iron", "type": "minecraft:smelting",
   "station": "furnace", "ingredients": [{"options": ["minecraft:raw_iron"], "count": 1}],
   "result": {"item": "minecraft:iron_ingot", "count": 1}, "cook_ticks": 200},
  {"id": "create:crushing/zinc_ore", "type": "create:crushing", "station": null,
   "raw": {"...": "codec output, unparsed"}}]}
```
- `ingredients` is the aggregated list (each distinct slot ingredient with its
  count); `options` lists item ids and/or tags, any one of which satisfies it.
- `station`: `inventory` (fits 2×2), `crafting_table`, `furnace`, `blast_furnace`,
  `smoker`, `campfire`, `stonecutter`, `smithing_table`, or `null` for types we do
  not handle (then `raw` holds the codec JSON and `ingredients`/`result` may be absent).
- Special (dynamic) crafting recipes (map cloning, firework, etc.) are listed with
  `station: null`.

### `drops.json`
```json
{"schema": 1, "tools": ["hand", "wood", "stone", "iron", "diamond", "netherite", "silk_touch"],
 "drops": {
  "minecraft:stone": {"hand": [], "wood": [{"item": "minecraft:cobblestone", "min": 1, "max": 1}],
                      "silk_touch": [{"item": "minecraft:stone", "min": 1, "max": 1}]},
  "minecraft:iron_ore": {"hand": [], "wood": [], "stone": [{"item": "minecraft:raw_iron", "min": 1, "max": 1}]}}}
```
Tool keys mean "the correct tool kind for this block at that tier" (`hand` = empty
hand). A missing key means "same as the next lower tier". `min`/`max` come from
rolling the loot table 200 times, 2000 when the rolls differ (no fortune, one fixed seed); a drop seen in fewer than 100%
of rolls has `"chance": p`. Only blocks with an item or a non-empty drop appear.

### `mobs.json` (produced by the dump; added Nov 1, still schema 1)
```json
{"schema": 1, "mobs": {
  "minecraft:cow": {"category": "creature", "passive": true, "health": 10.0,
     "killed_by_player": [{"item": "minecraft:beef", "min": 1, "max": 3},
                          {"item": "minecraft:leather", "min": 0, "max": 2, "chance": 0.6}],
     "interactions": [{"item": "minecraft:bucket", "gives": "minecraft:milk_bucket"}]},
  "minecraft:sheep": {"category": "creature", "passive": true, "health": 8.0,
     "killed_by_player": [{"item": "minecraft:mutton", "min": 1, "max": 2},
                          {"item": "minecraft:white_wool", "min": 1, "max": 1}],
     "interactions": [{"item": "minecraft:shears", "gives": "minecraft:white_wool",
                       "min": 1, "max": 3, "per_color": true}]}}}
```
- `killed_by_player`: the entity's loot table rolled with a player killer and an
  empty hand, no looting (200 rolls, 2000 when they differ; `chance` when not every roll dropped it).
- `interactions`: hand-checked list for vanilla (shearing sheep and mooshrooms,
  milking, bowls on mooshrooms); `per_color` means the wool matches the sheep's
  colour.
- Only `category` `creature` / `water_creature` / `ambient` entities with
  `passive: true` are hunting targets (Marc, Nov 1: animals are allowed; hostile
  mobs are a separate question).

### `foods-26.4.1.json` (hand-written, `knowledge/sources/`)
`{"schema": 1, "foods": {"minecraft:cooked_beef": {"nutrition": 8, "saturation": 12.8}, ...}}`,
covering 19 vanilla foods. Read by the mod's `GamePack`; `mobs.json`
is read from the pack root when present.

### `sources.json` (hand-written for vanilla; not produced by the dump)
Mobs are listed here too, with `"where": "mob"`, e.g.
`"minecraft:cow": {"where": "mob", "biomes": "grassland"}`.
```json
{"schema": 1, "sources": {
  "minecraft:oak_log": {"where": "tree", "biomes": "temperate"},
  "minecraft:stone": {"where": "underground", "y": [-64, 256]},
  "minecraft:iron_ore": {"where": "underground", "y": [-64, 72]},
  "minecraft:sand": {"where": "surface", "near": "water"}}}
```
A crop names what the drop table cannot say, because the dump only breaks a block in its first state:
```json
"minecraft:wheat": {"where": "field", "biomes": "village", "ripe": {"age": "7"},
   "gives": [{"item": "minecraft:wheat", "min": 1, "max": 1}], "seed": "minecraft:wheat_seeds"}
```
- `where: field`: somebody sowed it. The planner prices a field as far away until one is seen, and never takes it as a
  stand-in for another block.
- `ripe`: the state it must have to be harvested. `gives`: what it drops then. `seed`: the item sown again in its place.

Blocks to look for in the world. The gathering planner treats any block listed
here (or present in the bot's map memory) as gatherable.

## Build file (`*.build.json`, schema 1 or 2)

Produced by `mclab schematic convert`; consumed by the builder.

```json
{"schema": 1, "name": "Oak house", "source": "house.litematic",
 "data_version": 4671, "size": [11, 8, 9],
 "palette": ["minecraft:air", "minecraft:oak_planks",
             "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]"],
 "blocks": "<base64 of little-endian uint16 palette indices>",
 "materials": {"minecraft:oak_planks": 212, "minecraft:oak_stairs": 34},
 "flags": [{"state": "minecraft:farmland[moisture=0]", "count": 6, "reason": "no_item", "how": "use hoe on dirt"}]}
```
- Cell order: index = (y · size_z + z) · size_x + x, origin at the minimum corner.
- Schema 2 is the same with `blocks` packed: base64 of gzip of those numbers. The converter writes it for more than 32,768
  cells and whenever ground is left out; readers take both.
- A palette entry `minecraft:structure_void` means "leave what is there": such cells are not the template's. No `data` or
  `entities` row may name one. The optional `ground` is the layer, counted from 0, that the ground left out comes up to
  ([BUILDING.md](BUILDING.md#the-template)).
- Palette entry 0 is always `minecraft:air`. Air cells mean "must be air" unless
  the builder is told to keep existing blocks.
- States are written as `id[prop=value,...]` with properties sorted by name.
- Multiple Litematica regions are merged into one box.
- Blocks are converted as the schematic has them, nothing swapped. Water and lava
  cells stay in the template; `water[level=0]` counts one `minecraft:water_bucket`
  in `materials`, flowing water counts nothing.
- With a knowledge pack, an id the pack lacks is upgraded only when the game itself
  renamed it and the pack has the new name (`minecraft:chain` to
  `minecraft:iron_chain` in 1.21.9, `grass_path` to `dirt_path`, `grass` to
  `short_grass`), as the game does when it loads an older file. Palette states
  that merge are merged and the cells remapped. The optional `"renamed"` key maps
  each old id to its new one, and the CLI prints `RENAMED old -> new`.
- Any other id the pack lacks (a mod's, a resource pack's, a typo) is kept in the
  palette, counts no item, and is flagged `"reason": "unknown_block"`.
- `materials` counts what a survival build uses up, bone meal and stacked candles included
  (`mclab.tend`, held to the body's own rules by `tests/fixtures/tend-costs.json`).
- The optional `"trees"` lists the trees a survival build grows from a sapling: `cell` (index of the
  lowest log), `kind` (`oak`) and `cells` (indexes of its other logs and its leaves). `blocks` still has
  them as drawn, and `materials` counts a sapling and bone meal in their place. `--trees drawn` leaves
  the key out.

### What blocks hold, say or show (`items` and `data`)

Both keys are optional; a build without such blocks has neither.

```json
{"items": ["minecraft:stone{\"minecraft:custom_name\":\"Item filter\"}", "minecraft:dirt",
           "minecraft:blue_banner{\"minecraft:banner_patterns\":[{\"color\":\"white\",\"pattern\":\"minecraft:border\"}]}"],
 "data": [
   {"cell": 12, "slots": [[0, 1, 41], [1, 0, 1]]},
   {"cell": 40, "item": 2},
   {"cell": 41, "sign": {"front": {"lines": ["Storage", "", "", ""], "color": "orange", "glow": true}, "waxed": true}}]}
```
- `cell` is the index into `blocks`. `items` lists each item once; `slots` and `item` index it.
- An **item key** is the item id, followed by its data components as compact JSON with sorted
  keys when it has any. An item's wear (`damage`, `repair_cost`) is left out.
- `slots` is `[slot, item, count]`: chests, barrels, hoppers, droppers, furnaces and so on, the
  books of a chiseled bookshelf, and slot 0 for a lectern's book or a jukebox's disc.
- `item` is what the block is placed from when a plain item would not do: a patterned banner, a
  pot with sherds (`minecraft:pot_decorations`, by side), a named chest.
- `sign` has the sides that say something (`front`, `back`) and `waxed`. Styled text is kept as its words.
- `spawns` is the mob that a spawner makes, such as `minecraft:zombie`.
- `materials` counts all of it: the items that go in under their keys, the exact item instead of
  the plain one, and a sign's dye, glow ink and honeycomb.
- Left out, with a flag: a furnace's output (`output_slot`), food on a campfire (`cooks_away`), and
  items saved before 1.20.5 (`old_item_data`). Bees in a hive
  are not carried over; those that flew are (`entities`).

### What hangs and stands in it (`entities`)

Optional. Item frames, paintings, armor stands and minecarts; items index the same `items` list.

```json
{"entities": [
  {"type": "minecraft:item_frame", "cell": 12, "facing": "west", "item": 4, "turns": 2},
  {"type": "minecraft:painting", "cell": 40, "facing": "south", "variant": "minecraft:orb"},
  {"type": "minecraft:armor_stand", "cell": 41, "yaw": 90, "worn": {"head": 5, "chest": 6}},
  {"type": "minecraft:hopper_minecart", "cell": 60, "slots": [[0, 1, 64]]},
  {"type": "minecraft:sheep", "cell": 70, "alive": true, "item": 7}]}
```
- `cell` is the cell the entity is in (a painting's is the one a player clicks into; a larger picture reaches
  past it), and `facing` the side it looks to: the block it hangs on is behind it.
- `turns` (1 to 7) is how often the framed item was turned. `yaw` is one of eight ways, 0 south and 90 west.
- `materials` counts the entity's own item and everything in or on it.
- Flagged: `invisible` frames and `posed` stands (size, arms, pose, a turn between the eight), which are put up
  plain; `no_arms` (a stand's hand items), `no_rail` (a cart off the rails), `not_kept` (monsters, bats) and
  `not_built` (boats and the like), which are left out. Dropped items and arrows are ignored.
- `alive` marks an animal or a golem: `cell` is where it stood when the schematic was saved, and it belongs in the pen round it. Its `item`
  is what is used on it there: a sheep's dye, the bone or fish of a tamed wolf or cat. `materials` counts that, a golem's blocks, and one lead
  for all the others. Flagged: `plain_animal` (a name, saddle, armor or chest, which is left out), `outside` (the box), and `on_the_ground`: with
  the ground left out, the animals that stood on it stay out too.
