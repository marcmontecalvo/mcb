# Scaffolding: how the body uses it

The user's direction (2026-11-17): scaffolding is the default for every temporary block —
towers, pillars, step-ups and bridges. It breaks instantly, the whole column drops when its
base is broken, it is cheap, and a body passes through it. Solid temporaries (dirt,
cobblestone, spare plain blocks; `Abilities.foothold` in `mcb-core/nav`) are the fallback,
never refused.

## Vanilla rules the code relies on

- **Distance.** Each scaffolding block stores `distance` 0–7. On a sturdy block, or on
  scaffolding directly below, it takes the distance of what is under it (0 on ground). Otherwise
  it is the least horizontal neighbour distance + 1. At 7 it falls. So one column reaches 6
  blocks out in every direction: one tower spans a 13-block bridge (6 + column + 6), and two
  towers carry anything longer.
- **Placing on scaffolding redirects** (`ScaffoldingBlockItem`). Clicking the top face extends
  it horizontally the way the player faces; clicking a side face goes up to the top of that
  column. Sneaking places it on the clicked face like a normal block.
- **Standing and descending.** A body above scaffolding stands on its top plate. Holding sneak
  sinks through it; jumping inside climbs it. A body beside or inside a column is not blocked
  by it. The sensor reports the shape for a body above (plate and legs), which the planner and
  motor treat as a floor, not as a wall.
- **Taking it down.** Breaking the bottom block drops the column and everything held by it.

## What the code does (commit `3954dac`)

- **Planner** (`RoutePlanner.scaffoldCells`): an edit's placed cells are scaffolding when the
  body holds it and the cell's distance would be 6 or less; an edit that would need a
  non-pillar step-up from a scaffolding floor onto scaffolding-over-scaffolding is rejected.
  The rest are solid, priced with `SOLID_PLACE = 200` so dirt/stone stays a last resort rather
  than creating floating dirt floors or `[dirt, scaffolding]` stacks. The edit carries
  `scaffold: [x,y,z,distance]` for the motor.
- **Step motor:** places scaffolding for those cells, takes a scaffolding floor as support,
  extends horizontal bridges off scaffolding with aligned plain clicks (`redirectAim`), stacks
  pillars on scaffolding with sneaking clicks, and never sneaks while on scaffolding.
- **Route motor:** holds sneak to go down inside a scaffolding column.
- **Short of scaffolding** (`Reclaim`): a new tower that lacks some has idle ones taken down first, only as many as make up
  what it lacks, the cheapest first. A bot that is shut in has none taken down for it. Two columns beside floating cells go up
  at the same time only when there is enough for both.
- **A block that fell on a ledge** and is needed again gets a tower beside it (`ScaffoldMoves.fetch`). Fallen scaffolding is
  only fetched where no more of it has to be put up for that.
- **Build job** (`mcb-core/building`, `scaffold.*`): towers and bridges are scaffolding first,
  standing towers are taken down and re-used for the next one, and the details phase ends by
  taking every scaffold down (`scaffold.Cleanup`). A checkpoint lists the scaffolds still
  standing (`build_checkpoint.scaffolds_of`), so a resumed job takes them down too.

- **No scaffolding to be had** (`Pillars`): when neither the bots nor the chests have enough, and no idle tower makes it up, a bot
  that carries what the cell takes goes up on a pillar of dirt, cobble or netherrack, as a player would. It walks to the foot and
  its own planner puts the blocks under its feet. The pillar grows with the work. Once nothing is left to do up there it digs
  out the block it stands on, one by one, until it can step off, so it neither falls nor leaves the pillar behind. Only blocks the
  house does not need count, and only those its tools bring back: cobble takes a pickaxe. After two pillars that did not serve
  a cell it is left to the others or reported.

## Known gaps (watch for these live)

- A pillar jumped up on scaffolding is only scaffolding at its first block: the next block
  would be clicked onto scaffolding, and the redirect sends it sideways. Use the side-face
  click (goes up the column) or a sneak click to keep the whole pillar scaffolding.
- Sneak descent, landing on a top plate, and the bridge redirect are covered by unit tests
  only, not yet seen in a live run.
- The planner does not yet choose a tower base to reach a set of cells, as a person does for a
  roof or a row of windows ("one tower, work all around it").

## Live checks

- `scaffold` (`scripts/check-companion-scaffold.py`, Q2): one scaffolding climb through the
  Java `goto`.
- `scaffold-challenges` (below, Q3): climb, descent, reach-out, three bridges and a stairs
  control, for the bot or a person.
- The build's own towers, bridges and take-down run in `site-fill` and `small-house`
  (`scripts/run-build.py`); the take-down rules are golden-tested in `mcb-core/building`.

## Scaffold challenges (bot or a person)

`scripts/check-scaffold-challenges.py` (battery check `scaffold-challenges`, slow, skipped by
`--fast`) lays one course at a time at `--origin` (a flat, empty lab spot; default the lab
fixture, 990 80 988), runs it, scores it and clears the spot again. `--list` prints them;
pick by name or `--level basic|advanced|all`.

| Level | Name | What it asks |
|---|---|---|
| basic | `climb` | onto a stone ledge five up |
| basic | `descend` | to the floor of a shaft ten deep, no damage (drop scaffolding down, stack it up, climb down) |
| basic | `reach-out` | stand two up and four out over a pit (tower, then extend sideways) |
| advanced | `bridge` | straight bridge (root + 5, 8 scaffolding) to an island in a fenced, roofed pit 10 deep, no falling in |
| advanced | `bridge-l` | the island is off every line from the pad: one turn (root + 4, 7 scaffolding) |
| advanced | `bridge-u` | a glass wall stands in front of the island: two turns round it (root + 5, 8 scaffolding) |
| advanced | `stairs` | upstairs in a two-storey house with a solid ceiling: take the stairs; any scaffolding fails it |

The geometry is pure (`src/mclab/scaffold_challenges.py`). Tests check:
- each course needs scaffolding (walking alone cannot reach the goal; the stairs course is
  walkable);
- the bridges need 0, 1 and 2 turns within scaffold distance 6;
- every pit is walled and floored in laid stone;
- the bridge courses are closed under a glass roof at y=4 on fences three high (no tower
  onto a fence to walk along it), and their pit is deeper than the scaffolding handed out
  (no column down to the floor and up again at the island);
- the roof leaves the step from the pad onto the bridge root its jump room (launch cell
  clear to feet+3, as `RoutePlanner.planEdit` and StepMotor need). A roof at y=3 kept the
  bot on the pad in the first live run (20261120T173256582204Z).

`descend` exercises drop-scaffolding descent (`scaffold_drop`, ROADMAP B2a): in vanilla
Minecraft `ScaffoldingBlockItem` refuses clicking a non-scaffolding rim block when
`getDistance == 7`, so `RoutePlanner` and `StepMotor` place a 5-block overhang crane behind
and over the rim (`(bx,y..y+2,bz)`, `(x,y+2,z)`, `(tx,y+2,tz)`) and sneak-click the
overhang's `DOWN` face to spawn distance-7 scaffolding blocks that fall and stack up from
the shaft floor (15 scaffolding total for the 10-deep shaft), then climb straight down
inside the column with zero damage.

The kit is scaffolding alone (it breaks by hand; a pickaxe would dig out of a pit or quarry
stone to pillar with). Any changed course cell fails an attempt. A bridge course also needs
the bridge left standing: the open cells are read back and scaffolding must join, face to
face, a root on the pad to the island's side, or to its corner with the corner open to walk
past (`bridge_stands`; run 20261201T054359288414Z walked off a four-cell bridge-l that way, on
the ground every tick). A sprint jump from the pad's
corner reaches the bridge-l island with no scaffolding, and bridge-u's one-turn L leaves a
gap a person can jump (review of e029b74); a jump leaves no bridge, or one with a gap. The lab kit reads the cells
back (`probe`), so a person's own scaffolding, placed or broken, does not count. A pit
13 wide crossed by dropping scaffolding onto its floor to stack a middle tower is not a
course yet: the walk down and up again cannot be ruled out, and the planner does not drop
columns (ROADMAP).

- **Bot:** `--subject bot` (default). The bot spawns at the start with the scaffolding and
  navigates to the goal with one Java `goto` (`jobs_client.walk`) with placing allowed
  (every course cell is protected). The result carries what the walk placed and broke;
  with `--show-markers` a bot run shows a green ring at its stance and a yellow outline
  round the block it works on (the Java body publishes both).
- **Person:** join the lab server with a normal client, then
  `--subject human --player <name> [--minutes 10]`. You are moved to the start with only
  the scaffolding; the green ring and beam mark the goal and the attempt ends when you stand
  on it. It is stopped and the spot restored even if the script fails part way. Results:
  `results/scaffolding/<stamp>/summary.json` (reached, damage, scaffolding used, course
  cells changed).
