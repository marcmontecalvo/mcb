# Handover: the world eater in the Nether (December 30, 2026)

Branch `claude/project-thread-9v8543`, draft [PR 215](https://github.com/marcmontecalvo/mcb/pull/215). Work moved from Caine to the MacBook before the merge. How it all works: [REDSTONE.md](REDSTONE.md#in-the-nether-for-ancient-debris).
Delete this file with the merge that finishes the list below.

## Done

- `scripts/nether-site.py`, `scripts/dig-perimeter.py --nether` and `scripts/mine-debris.py`; bots brought in 21 of 21 and 3 of 3 debris.
- `seen_only` for gather jobs, and a `dimension` for sources: a bot in the overworld says at once that ancient debris is missing.
- On `67dbf36d2` (main up to PR 214's time, before the Nether travel work): the full `scripts/build-mod.ps1` with GameTests, 2,456 Python tests, and live `gather-job-stone_pickaxe`, `-deliver_chest`, `-ore_on_the_way`, `-full_inventory`, `-drop_op` and `hill-default`, all passed.
- On `5bcf84f04` (merged with the Nether travel work): `:base:check`, `:gather:check`, `:orders:check` passed, and both mods compile.

## Half done: lanes fly over debris

Five of 37 debris in the first three holes hung where the machines fly and were dug away with the room for them. `Dig.levels` now raises a lane over such a piece when its TNT still gets down to the ground from there (`in_the_way`, `over_debris`), and the headroom under the first
deck leaves debris that hangs clear. What still has to go is written to `debris-in-the-way.json`; `debris_flown_over` in the end line counts what was saved. Unit tests in `tests/test_nether_dig.py` pass.

**Not shown live yet.** The fourth hole had nothing in the way, so no lane had to rise.

## The fourth hole

320 136, 48 by 50, deck 90, run `20261230T152459883698Z`: 34,940 ticks, 5 decks, 142 wipers, no deck damaged, wall 0 of 12,332 broken. Debris 10 of 10 laid bare, `debris_in_the_way` 0, `debris_flown_over` 0. Left: 2,136 blocks, 520 lava springs and 333 flowing, more than in the holes before;
not looked into. No bots were sent in.

Debris at: 322 18 139, 323 10 158, 323 31 160, 323 31 161, 324 10 158, 349 12 140, 349 18 175, 353 10 164, 365 15 147, 365 15 148.

## To repeat it

The world, the run folders and the logs are on Caine only: `D:\mcb\runtime\instances\nether-eater` (saved, server down) and `D:\mcb-wt\nether-eater\results\companion`. The same ground comes from the seed.

1. `mclab instance create nether-eater`, a natural world, 26.4.1. Before its first start set `level-seed=734193` in its `server.properties`.
2. Install the mod from this branch, start the server, and set `MCLAB_INSTANCE=nether-eater` in every shell.
3. `uv run --locked python scripts/nether-site.py 192 0 --size 192` makes and loads the ground and lists the sites.
4. `uv run --locked python scripts/dig-perimeter.py 320 136 48 50 --nether --deck 90 --minutes 20`
5. `uv run --locked python scripts/mine-debris.py results/companion/<run folder of the dig> --bots 2 --minutes 12`

The third hole lost two pieces under the old rule, so it is the one that shows the new lanes: load it with `nether-site.py 0 0 --size 192 --long 32 --wide 32`, then `dig-perimeter.py 40 144 32 32 --nether --deck 90`. Before: 5 debris, 3 left.

## Left

1. Full Python run on the merged tree (it was cut off, with no result), the full Java build if main has moved, then merge PR 215.
2. Dig 40 144 again in a fresh world and see `debris_flown_over` above 0 and nothing gone. Send bots in.
3. Bring the "No lane flies lower than y 45" paragraph and the table in REDSTONE.md, and the section in IMPLEMENTED.md, up to date with that.
4. Look at the lava left in the fourth hole.
