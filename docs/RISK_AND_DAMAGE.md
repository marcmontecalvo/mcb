# Risk and damage: when taking a hit is the better move

Status: open design note (2026-11-17). Today only one piece is implemented (the build's
last-resort drop, below). The rest is for when movement, combat and hostile mobs get
their own work.

## The user's direction

Damage is a cost, not a wall. Avoiding it is good, but not at any price:

- A drop that costs a heart or two is fine. Going down to half health, or even to
  about three hearts, is acceptable when the alternative is worse.
- Running down a hill and taking a few 4-5 block drops beats creeping down, placing
  blocks to make steps, and standing still long enough for hostile mobs to arrive.
- Slow and careful has its own risk: time exposed at night, time near mobs, blocks
  spent, and the job not getting done.
- After taking damage, eat if there is food, so health regenerates (vanilla needs
  food at 18 or more to heal by itself).

## What exists now

- The Java navigator decides every drop by health (`FallDamage`, `mcb-core/nav/API.md`):
  it takes a drop that leaves at least the health floor, waits and eats first when it is
  too hurt (`walk_healing`), and refuses one no full bar survives. A caller can only
  forbid damage for one walk (`no_fall_damage`); `Walk.damage` says what a walk cost.
- A drop that hurts is priced: `RoutePlanner.hurt(h)` adds
  `HURT_TICKS_PER_POINT = 40` ticks per HP lost (a 6-block drop is about a 26-block
  walk), so stairs or a short way round still beat jumping off the roof. Checked by
  "takes the stairs over a drop that hurts" in `RoutePlannerTest`.
- Food: a build body starts with 16 cooked beef (`run-build.py CARRIED_FOOD`). At the
  chests anyway, a body short of `SupplyRules.FOOD_KEEP = 16` takes food along
  (`Fetch`, `SupplyLedger.foodTopup`).
- Eating is Java's (`mcb-core/base` `consume.Hunger`, `Consumables`): a body eats what
  it carries at a food bar of `EAT_AT = 14` or less. At `STARVING = 10` with nothing to
  eat it asks each food source in turn (a chest); the first miss lets the work go on,
  the second ends the job with `no_food` as its reason.
- Items are used from anywhere in the inventory: a step that needs an item outside the
  hotbar has the Java step motor move it into a hotbar slot first. Nothing is kept on
  the hotbar ahead of time.

## What is missing (for the movement / combat work)

1. **Damage as a rising route cost.** The price per HP is fixed (40 ticks). It should rise
   as health falls (cheap at full health, prohibitive near the floor).
2. **Exposure as a cost.** Time spent standing still or edit-building (pillar, bridge,
   step cuts) should carry a risk price that grows at night, in the open, and with
   hostiles in view. That is what makes "run down and take the hit" win over "creep
   down placing blocks".
3. **A health budget per task.** Jobs say how low they will let health go (a build
   near home might accept three hearts; a long trip out might keep more in reserve).
4. **Ask for food.** With no food held or stored, say so in chat so a player can hand
   some over, instead of only recording it. Other jobs than the build should tend
   hunger the same way.
5. **Fall damage modifiers.** Water, hay bales, slime, powder snow, beds and similar
   cushion or cancel a fall; armour and Feather Falling reduce it. Pricing drops should
   use them.
6. **Retreat and recovery.** Below the floor: stop taking damaging moves, back off from
   mobs, eat, and wait to heal before carrying on.

Prove each with a battery scenario (for example: a hillside descent at night with
hostiles spawning, timing the careful route against the fast one and counting the
damage taken).
