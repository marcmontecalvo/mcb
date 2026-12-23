# Creative building

A creative body has its own builder: package `com.vulpine.mcb.core.creative` (unit `mcb-core/creative`), job kind
`creative_build`. It shares no code with the survival builder ([BUILDING.md](BUILDING.md)): it needs no
materials, scaffolding, footholds or walks. The survival builder is unchanged.

## How it builds

One body builds; another that joined takes over when it leaves. Each tick the body does one action or flies on.

1. What is in the way goes first, from the top down.
2. Then the blocks go in from the bottom up, layer by layer, the nearest one that can be worked first.
3. For each it flies to a cell from which it can see the click that makes that exact state, and never closes itself in.
4. At the end it flies home, reads every cell once more, and is done only when all of them match.

| Class | Does |
|---|---|
| `Air`, `Flyer`, `FlyPath` | where a flying body fits, following a path, finding one |
| `BlockMatch`, `Step` | is a cell right, and the next single action to make it right |
| `Hands` | can this step be done from this spot |
| `Exits` | is a spot open to the outside |
| `Detour` | temporary filler to place against, and digging in and repairing |
| `Lights` | fires and portals: when they are lit, and keeping the body out of them |
| `CreativeBuildJob` | the job itself |

## When a cell cannot be worked yet

- **Nothing beside it makes that state.** A block counts as something to place against only when a click on it gives the
  wanted state (`ReachCheck.holders`). Two hoppers facing each other each need the other, and a bottom slab cannot go
  against a top one. A double slab may start with either half. When nothing is left to wait for, dirt is put
  beside the cell and taken out afterwards.
- **It is closed in.** The cheapest way through the blocks is dug and repaired. Filler is taken out by that way before it closes.
- **A door's hinge** is decided by the full blocks beside it, and by the click only when both sides are even
  (`DoorHinge`). A door waits until the walls allow the side it names.
- A cell that still cannot be done is reported in `failed` with its reason, and the rest is finished.

## Blocks that no click makes

The rules are `com.vulpine.mcb.core.tend` (unit `mcb-core/base`), which the survival builder uses too:

- **Stacked:** candles, sea pickles, turtle eggs, snow layers and petals go in one, then more is used on them.
- **Lit:** candles with flint and steel. A campfire that should be out gets a shovel.
- **Grown:** crops, stems, berries and tall seagrass with bone meal. Tall grass is placed whole.
- **Fires and portals** are lit when everything else is done. A portal needs its whole obsidian frame, or the cell is
  reported as `no_portal_frame`. A fire is lit once, whether it keeps burning or not.
- **Roughly right is right.** An age nobody can see (cactus, cane, vines, kelp), which piece of a vine is its tip, a crop that
  grew further than drawn, and nether wart of any age all count as done. So does a vine with one of its drawn sides.
- Half a tall plant in the plan becomes the short plant or nothing (`Halves`), and a vine that nothing holds is left out: it
  grows down from the one above (`HangingVines`).
- Trees are built as drawn, block by block. The survival builder grows them ([BUILDING.md](BUILDING.md#fire-portals-candles-and-plants)).
- Water plants need water that is there already: this builder pours none (`needs_water`).

## After a restart

As the survival build ([BUILDING.md](BUILDING.md#after-a-restart)), with `survives_restart: true` in the request. The record holds
the cells outside the build to put back, the bookshelves already filled, the fires that were lit, where the bodies started from and the counts. It names no body, so another crew can go on
with it. A bot that comes back with `keep_state` is in creative again if it left in creative. A fire that was lit and has burnt out is not lit again.

## Running one

Add `--creative` to `scripts/run-build.py`. `scripts/analysis/watch_build.py` prints progress, and
`scripts/analysis/check_house.py <run folder>` compares every cell of the finished world with the plan, states included.

## Proven live

`house-large` on seed 31415926 with one body (run `20261223T123632738579Z`): 4:37 and passed, all 1,227 blocks
placed and nothing wrong. About 2:12 of that cleared 340 blocks of hillside; the house itself took about 2:20. Since
books go into chiseled bookshelves, the finished house matches its build file in all 4,410 cells (run `20261223T163204104752Z`).
Every facing of a hopper comes out as drawn, in creative and in survival (`hoppers.build.json`, 676 of 676 cells each).
Survival with three bodies takes about 11 minutes.

## Not supported

Liquids, container contents, sign text, frames, paintings, armor stands and carts. The survival builder has these.
Books in chiseled bookshelves are put in (`Step` kind `FILL`), because they are part of the block's state and show from outside.
