# Where MCB stands

State on December 22, 2026. What is next is in [ROADMAP.md](ROADMAP.md). The dated record of
each change, with its runs and limits, is in [IMPLEMENTED.md](IMPLEMENTED.md).

"Live" means it passed on a real Minecraft server. "Simulator" means it passed only in the
offline Java simulator, and "tests" means unit tests only. Update the row when that changes.

## Building

| What | Proven |
|---|---|
| The Java build driver, started by `scripts/run-build.py`, builds in survival | Live |
| `house-large` in creative, one body, by the creative builder ([CREATIVE_BUILDING.md](CREATIVE_BUILDING.md)): 1,227 of 1,227, nothing wrong | Live, 277 s |
| The same with a crew ([times](CREATIVE_BUILDING.md#proven-live)) | Live, every block placed: ten bodies 34 s, five 95 s, two 172 s |
| Water, lava, contents, signs, frames, paintings, stands and carts in creative (`fitted-room`) | Live, 62 s with one body, 29 s with three |
| Animals and golems of a build ([BUILDING.md](BUILDING.md#animals-and-golems)): spawn eggs in creative; leads, food, breeding and golem blocks in survival | Live, three bots on `farmyard`: 17 of 17 in creative; in survival all kinds but bees and squid |
| `small-house`, one body | Live |
| A build goes on after a server stop or crash, survival and creative ([BUILDING.md](BUILDING.md#after-a-restart)) | Live on `small-house`, and with ten creative bodies on `house-large`; larger builds in tests only |
| `house-large`, one, two and three bodies: 1,227 of 1,227 details, nothing wrong | Live. On the 26.4 site one body 958 s, three 554-623 s. Up to 26.3 one body about 1,757 s, two 748-849 s, three 666-790 s |
| Footholds, picking up fallen scaffolding, filling yard holes, removing dirt left by tree felling | Live |
| Shares, peer hand-offs and the body agenda | Live |
| Mansion (81,981 blocks) in creative, ten bodies: every block right | Live, 11:47 (19:13 before the bodies placed in flight) |
| Tower (337,464 blocks) in creative, ten bodies: every block right | Simulator, 49 min (20 bodies: 29 min); live, December 24: all of them in one pass of 55 min ([numbers](CREATIVE_BUILDING.md#proven-live)) |
| Dome without its hill (206,310 blocks) in creative, ten bodies | Live, December 24: 206,166 of 206,169 cells in five passes, and from an empty world again 206,164 in four ([numbers](CREATIVE_BUILDING.md#proven-live)). Every block right in the simulator |
| Mansion in survival, dome with its hill (844,297) | They convert to plans. Not built yet |

## Gathering

| What | Proven |
|---|---|
| Gathering in Java, scenarios G1-G10 | Live and simulator |
| One pool of work, with deposits shared between bodies | Live |
| A starving body hunts for game | Simulator |
| Bringing the haul to the chests at the base, making another when they are full | Live |
| Going to where the crew saw a resource before exploring | Live |

## Navigation and movement

| What | Proven |
|---|---|
| Planner, navigator and motors, all in Java | Live. Goto battery 23 of 23, job check 22 of 22 |
| Through Nether portals and back, alone or after a player; bridges over lava | Live, `scripts/check-nether.py` (portal, follow, a 30-block lava lake) |
| Building Nether portals that lead where they were asked to, up a tower too | Live, `scripts/check-nether.py` (raise, own_way, both_ends, up_tower, over_nothing) |
| Scaffold challenges | Live |
| Planning spread over ticks, so a search never freezes the server | Live, 22 of 22 |
| Swimming and diving with a breath budget | Live |
| Flying: 1,000 blocks by elytra and rockets, landing within a block, and a stop in mid-air | Live, 5 of 5 (`scripts/check-flight.py`) |
| Follow course | Simulator |
| Movement physics: 220 live recordings replay exactly in the simulator | Recorded live, replayed in the simulator |

## Combat

| What | Proven |
|---|---|
| Guarding a player or place, sleeping at night, fighting through a night | Live, single runs ([IMPLEMENTED](IMPLEMENTED.md)) |
| Attack, guard and squad jobs in the mod | Live. `scripts/combat-trial.py` 12 of 12 |
| Ghasts by their own fireballs, blazes without a bow, angry piglins, gold worn among piglins | Live, one mob at a time: 5 of 5, 5 of 5, 4 of 4 |
| Riding a Riptide trident along open water: 165 blocks at 3.2 to 3.8 times the swim, unhurt | Live, `scripts/check-ride.py` |
| Dive smash against a vindicator 10 of 10, and a Riptide throw across a pond at an archer in the rain 10 of 10 | Live, `COMBAT_LIFT=dive-series` and `surge` in `scripts/check-combat-lifts.py` |
| Mace opener on a wind charge, Wind Burst, elytra dive, Riptide strike, spear Lunge, glide escape, pearl close | Live, `scripts/check-combat-lifts.py` |
| Enchantments counted in gear and attack choice: Sharpness, Smite, Bane of Arthropods, Breach, Density, Wind Burst, Fire Aspect, Power, Flame, Impaling, the protections, Feather Falling | Tests, and used in live fights |
| Not counted yet: crossbow enchantments, Punch, Knockback, Infinity, Channeling | Not built |
| Lancer against skirmisher | Live. Lunges in, then draws a sword: 9 of 20 (0 of 14 with only a spear) |
| Bots on one team: shared target, help for a dying mate, medic | Live. With a medic it beat the same bots on their own in the raid ladder, without one it did not ([TEAM_COORDINATION.md](TEAM_COORDINATION.md)) |
| A full raid: twelve waves of 10 to 100 raiders on hard | Live. Four and five bots in netherite with a stack of golden apples each won 4 of 4; three bots reach 10 or 11 waves, four in diamond 4 ([table](TEAM_COORDINATION.md#the-full-raid-december-29-2026)) |
| Two against two | Live, 34 fights, none stuck. No proven edge for the team rules |
| Wither | Live. 8 of 9, then 4 of 4 after the fix |
| Ender Dragon | One bot won 4 of 4 on the real End island, Hard, kit E (December 23) |
| Warden, Elder Guardian | Not started |

## Arena

| What | Proven |
|---|---|
| Kits, plans, lobby, series, standings and the match driver, all in the mod | Live |
| Arena designer and duels started from the lab page | Live |

## Companion and chat

| What | Proven |
|---|---|
| Body keeper in the mod: spawn, dress, guard, death and respawn | Live |
| Jobs, place book and team book in Java | Live |
| In-game chat, in the mod | Live, on a test server with scripted players. Calls to a team: live, given by a bot through `/mcb ask` |
| MCP and HTTP API and intents, still in Python | Live |
| The everyday orders (come, follow, stay, guard, give, fetch, store, resume), after a death, a restart and without the model | Live, with a scripted player (`scripts/check-companion-orders.py`) |

## Lab

| What | Proven |
|---|---|
| React page: run forms, schematic conversion, deleting runs, ending an inspection | Live |
| Several lab servers side by side (`MCLAB_INSTANCE`) | Live |
| `mclab qual --fast` | Live, 16 of 16 |
| The live map: the ground and the players of the lab, play or arena server | Live on the lab server (flat, natural and Nether); play and arena by tests |
| Comparing finished runs and house builds on the History page | Tests |
