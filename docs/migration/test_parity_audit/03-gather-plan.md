# 03-gather-plan: gather planner (item trees, sources, tools, smelting, options, groups, real-pack plans)

Python files: tests/test_gather_plan.py (43), tests/test_gather_plan_real.py (33 + 1 removed), tests/test_gather_options.py (5), tests/test_gather_groups.py (8) | Java searched: mcb-core/gather (GatherPlanner, CostModel, PlanExpansion, ToolPolicy, Candidates, MineTargets, Hunger, GatherRequest), mcb-core/gather tests (GatherPlannerGoldenTest, HeldStockPlanTest, ReplacementPlanTest, PlanStockTest, ToolPolicyTest, CandidatesTest), mcb-core/golden/gather/plan.json (120 named cases + seeded_0..59), supply RecipeBook | Tests audited: 90
Counts: COVERED 61, PARTIAL 11, MISSING-TEST 4, MISSING-BEHAVIOR 1, OBSOLETE 9, STILL-PYTHON 0, PLUMBING 4

Notes on method. `GOLDEN` below means `mcb-core/gather/src/test/java/com/vulpine/mcb/core/gather/GatherPlannerGoldenTest.java:31` `#planMatchesPython`, which replays `mcb-core/golden/gather/plan.json` and asserts exact tasks, missing, cost and surplus; the named case is given. The Java planner only runs on the real vanilla pack, so the mini-pack Python tests are credited to a golden case only when the real-pack situation matches. Storage tests are OBSOLETE: the plan-time storage pass was replaced by supply Stow / `SupplyRules.makeRoom` (`docs/migration/gather_port_spec.md:92`, `:265`; `docs/DECISIONS.md:882`; `mcb-core/gather/API.md:16`; `GatherStep` has no container steps). Dropped options: `tool_choice="best"`, `ore_collect`, `strip_*`, `search_radius`, `no_climb` (`gather_port_spec.md:94`); `--no-ore-vision` strip mining dropped (`gather_port_spec.md:93`).

## Gaps (PARTIAL, MISSING-TEST, MISSING-BEHAVIOR), P1 first

No P1 gap: the planner is a pure function, and its failure paths (missing, "no source", unknown group, tier or station not reachable) are all asserted by golden cases (`cake`, `milk`, `netherite_is_missing`, `unreachable_mixed`, `empty_group`, `smithing_station`, `enchanted_table`, `stone_cutter_only`). The stall and recovery paths around worn tools are covered by `ReplacementPlanTest` and `ReplacementWaitTest` (more than Python had).

### P2 Hunting weapon choice: biggest single hit and sparing a nearly worn weapon
- Verified: confirmed (ToolPolicy.java:115-125 has no direct test; golden holds one weapon per case).
- Python: `tests/test_gather_plan.py::test_the_hunt_takes_the_weapon_with_the_biggest_single_hit` (current): with an iron sword and an iron axe held, the hunt takes the axe (crit 13.5 kills a 10 HP cow at once). `::test_the_hunt_spares_an_axe_the_kill_would_break` (current): an axe the kill would break is not chosen.
- Java today: `ToolPolicy.java:115` `huntingWeapon` picks the bow with arrows, else the minimum `killTicks`, then wear, then damage (`:120-125`), and skips a piece whose remaining use is under its wear (`:121-122`). Golden has `leather_sword` (lone iron sword), `leather_bow` (bow plus arrows), `leather_worn_sword` (a worn sword skipped, stone axe taken). Nothing holds a sword and an axe together; nothing leaves a worn axe unchosen while a better weapon is held.
- Status: MISSING-TEST (axe vs sword) and PARTIAL (spare-an-axe: the worn-sword case is the only analogue).
- Proposed Java test: `gather/ToolPolicyTest#theHuntTakesTheWeaponThatKillsInFewestStrikes` (iron sword plus iron axe held: iron axe) and `#aWeaponTheKillWouldBreakIsSpared` (iron axe at one use left plus an iron sword: iron sword; axe alone with one use: not chosen).

### P2 Mixed mining job crafts no pile of wooden pickaxes
- Verified: confirmed (no Java test or golden case with cobblestone 400, coal 40, raw_iron 20).
- Python: `test_gather_plan.py::test_no_wooden_pickaxe_spam_for_a_mixed_mining_job` (current): cobblestone 400, coal 40, raw_iron 20 craft at most one wooden pickaxe and at least one stone pickaxe.
- Java today: golden `cobble_300`, `iron_pick_and_iron` (cobble 20 plus raw_iron 5 plus iron pickaxe) fix exact tasks but not this mix; `HeldStockPlanTest#whateverIsHeldAPlanMeetsItsWantsInOrder` (`:247`) asserts order, not tool counts.
- Status: PARTIAL.
- Proposed Java test: `gather/GatherPlannerTest#aMixedMiningJobCraftsAtMostOneWoodenPickaxe` (empty inventory, wants cobblestone 400, coal 40, raw_iron 20: wooden_pickaxe crafts at most 1, stone_pickaxe at least 1).

### P2 Two pickaxes held and a furnace to make: cobble is gathered for the furnace
- Verified: confirmed.
- Python: `test_gather_plan_real.py::test_stone_is_gathered_for_a_furnace_when_two_pickaxes_are_held` (current): stone plus wooden pickaxe held, table placed, iron pickaxe wanted, at least 8 cobblestone gathered.
- Java today: `ReplacementPlanTest#theCobbleOfTheFurnaceAReplacementSmeltsInIsMinedBeforeTheFurnaceIsCrafted` (`:125`) covers the replacement path, not this held-tools case. Golden `iron_pickaxe_kit_held` and `iron_pickaxe_starter_*` have different holdings.
- Status: PARTIAL.
- Proposed Java test: `gather/HeldStockPlanTest#stoneIsGatheredForTheFurnaceWhenTwoPickaxesAreHeld` (same inventory with a placed crafting table: cobblestone gather item_count at least 8, no missing).

### P2 Equipment of the Dec 2 handoff list that no Python test proves
- Verified: confirmed (HANDOFF_2026-12-02.md:113 lists seeded_13 birch_planks "no source"; the golden seeded_13 encodes the current answer).
- Python: none of the four known gaps (`seeded_13` birch_planks "no source", equipped copper pickaxe not counted as held, starter shovel crafted before the table, ingredient choice ignores quantity) has a Python test; `docs/migration/HANDOFF_2026-12-02.md:113-114` says the Python planner had them too. The nearest Python proofs of the right answer: `test_gather_groups.py::test_a_crafted_group_is_made_from_any_log` (held birch logs satisfy a planks group, no chopping) and `test_held_members_of_any_kind_count_toward_the_group`. Golden `any_planks_held_birch` and `any_planks_partly` assert the same for the real pack.
- Java today: `seeded_13` in `plan.json` encodes the current answer, so `GatherPlannerGoldenTest` locks the bug in; `HeldStockPlanTest#whateverIsHeldAPlanMeetsItsWantsInOrder` (`:247`, 1500 seeds) does not catch it (it checks wants met and order, not "no source" for an item with a source).
- Status: MISSING-BEHAVIOR (planner) and MISSING-TEST (all four).
- Proposed Java test: `gather/HeldStockPlanTest#aGroupWantHeldAsBirchPlanksIsNotMissing` (seeded_13 inventory: no `birch_planks` entry in missing), `#anEquippedCopperPickaxeIsHeld`, `#theStarterShovelIsCraftedAfterTheTable`, and `#anIngredientIsChosenForTheCountNeededNotOneAtATime`; fix the golden entry for `seeded_13` by hand rather than regenerating from Python.

### P3 Unknown recipe type reported as missing with a reason
- Verified: confirmed (no "unhandled" in Java main).
- Python: `test_gather_plan.py::test_unknown_recipe_type_is_reported_as_missing` (current): an item whose only recipe type is `create:mixing` is missing with "needs unhandled recipe type create:mixing".
- Java today: `Recipe.Station` is a closed enum; unknown types do not load, so `CostModel.java:324-336` `reason()` only ever says "needs tier", "needs station" or "no source". grep of `mcb-core/*/src/main` for "unhandled" finds nothing.
- Status: MISSING-BEHAVIOR (reporting only; the item is still reported missing).
- Proposed Java test: none needed unless modded packs return; if kept, `gather/GatherPlannerTest#anItemOnlyAnUnhandledRecipeMakesIsMissingWithThatReason`.

### P3 `food_needed` sizing of the food target
- Verified: changed (MISSING-BEHAVIOR -> MISSING-TEST: Java has GatherPlanner.foodNeeded at :182 with the same formula, unused in main like the Python one; golden helpers.json food_needed is unconsumed).
- Python: `test_gather_plan.py::test_food_needed_spends_food_above_the_sprint_floor_first` (current): `food_needed(800, 20) == 0`, `food_needed(2400, 10) == 26`.
- Java today: `GatherPlanner.java:182` `foodNeeded` is the same formula (`max(0, ceil(ticks/80 - max(0, food-6) - EPS))`), also unused in main; the planner takes `Options.foodPoints` from the caller (golden `food_10`, `food_enough`), `Hunger.FOOD_POINTS = 16` (`Hunger.java:12`). In Python `food_needed` is only exported (`gather_plan.py:65`) and defined (`:1075`); grep of `src` shows no caller.
- Status: MISSING-TEST (dead helper in both languages; golden data unconsumed).
- Proposed Java test: `gather/GatherPlannerTest#foodNeededMatchesTheGoldenHelpers` reading helpers.json `food_needed` (or delete the dead helper).

### P3 Vision radius and buried ore search
- Verified: confirmed (Java tests pass vision_radius in DepositSeatsTest:292, ProgressTest:55,172, StopShortAccountingTest:86; none asserts buried-ore reach).
- Python: `test_gather_options.py::test_vision_finds_buried_ore_from_the_body_not_the_table`, `::test_vision_radius_bounds_the_search` (current): with `vision_radius=32` buried ore at 30 blocks is dug for from the body, with 20 it is not.
- Java today: `GatherRequest.java:44` bounds `vision_radius` 1 to 64; used at `MineTargets.java:76` and `StepChooser.java:130`; `CandidatesTest#pythonRanges` (`:46`) asserts `Candidates.seenNear(..., 32)` against golden `gather/candidates.json`. No test varies the radius or checks that a dig starts from the body, not the table.
- Status: PARTIAL.
- Proposed Java test: `gather/MineAnyTest#visionRadiusBoundsTheBuriedOreSearch` (ore 30 away: seen at 32, not seen at 20, measured from the body).

### P3 Group and station reporting details
- Verified: confirmed (golden known_unlisted is the only mossy case).
- Python: `test_gather_plan.py::test_restricted_executable_stations_make_table_recipes_unreachable`; `test_gather_groups.py::test_a_crafted_group_chops_any_log_when_none_is_held`, `::test_group_members_lists_the_tag`; `test_gather_options.py::test_greedy_wanted_ores_follow_the_held_pickaxes`; `test_gather_plan_real.py::test_mossy_cobblestone_is_craftable`, `::test_house_without_mob_data_reports_only_mob_drops_missing` (current and removed in b52bdda0).
- Java today: stations are the fixed `GatherSources.STATIONS` (`CostModel.java:330` reports "needs station X"; golden `smithing_station`, `enchanted_table`, `stone_cutter_only`), no per-plan executable set; `GatherPlanner#members` has no direct test; no golden asks for planks with a seen spruce; `known_unlisted` is the only mossy_cobblestone case and it is mined, not crafted; no option removes the mob table; `ore_collect` is gone (`gather_port_spec.md:94`) and the held-pickaxe ore list has no test.
- Status: PARTIAL (each half-covered as stated) and MISSING-TEST for mossy craft.
- Proposed Java test: `gather/GatherPlannerGoldenTest` case `mossy_cobblestone` (unknown block, vine plus cobble crafted), `GatherPlannerTest#membersListsTheTag`, `#aPlanksGroupWithASeenSpruceSearchesEveryLog`.

### P3 Unreachable tier reported with "needs tier"
- Verified: new gap (was COVERED)
- Python: `tests/test_gather_plan.py::test_unreachable_tier_is_reported_as_missing` (current): with the iron_pickaxe recipe dropped, diamond is missing with "needs tier iron".
- Java today: `CostModel.java:324-330` `reason()` produces "needs tier X"; golden reasons are only no source, needs station, needs mob drop, unknown item, no member of this group.
- Status: MISSING-TEST.
- Proposed Java test: `gather/GatherPlannerTest#diamondWithoutAnIronPickaxeRecipeIsMissingNeedingTierIron`.

## Full table
| Python test | Origin | Behavior (one sentence) | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_gather_plan.py::test_stone_pickaxe_from_nothing_follows_the_altoclef_chain | current | Stone pickaxe from nothing: logs, planks, table, sticks, wooden pickaxe, cobble, craft in order. | COVERED | GOLDEN case `stone_pickaxe` (`GatherPlannerGoldenTest.java:31` `#planMatchesPython`) | real pack twin | |
| tests/test_gather_plan.py::test_iron_pickaxe_from_nothing_adds_furnace_fuel_and_smelting | current | Iron pickaxe adds furnace, fuel and smelting. | COVERED | GOLDEN `iron_pickaxe` | | |
| tests/test_gather_plan.py::test_held_items_are_skipped | current | Held wants are not gathered. | COVERED | GOLDEN `already_held`; `PlanStockTest.java:41` `#whatIsHeldIsNotMissing` | | |
| tests/test_gather_plan.py::test_known_crafting_table_is_not_rebuilt | current | A known placed table is not crafted again. | COVERED | GOLDEN `bucket_table_known`, `bucket_stations_known` | | |
| tests/test_gather_plan.py::test_house_material_list_collapses_to_raw_gathers_and_ordered_crafts | current | A house list becomes raw gathers plus ordered crafts. | COVERED | GOLDEN `house`, `spruce_house` | | |
| tests/test_gather_plan.py::test_two_hundred_cobblestone_replaces_or_upgrades_the_tool | current | 200 cobble re-crafts or upgrades the pickaxe. | COVERED | GOLDEN `cobble_2000`, `cobble_300_worn`; `ReplacementPlanTest.java:341` | | |
| tests/test_gather_plan.py::test_held_tool_durability_is_used_before_crafting_another | current | Held tool uses count before another is made. | COVERED | `ReplacementPlanTest.java:341` `#aWornToolWithEnoughUsesForTheJobPlansNoReplacement`; GOLDEN `cobble_300_worn` | | |
| tests/test_gather_plan.py::test_cycle_between_ingot_and_block_terminates | current | Ingot/block recipe cycle ends. | COVERED | GOLDEN `iron_block_unwrap`, `coal_block`, `gold_ingot` | cycle guard `CostModel.java:326` | |
| tests/test_gather_plan.py::test_cycle_with_a_held_block_terminates | current | Cycle with a held block ends and unpacks it. | COVERED | GOLDEN `coal_from_block`, `held_iron_ore_and_blocks`; `HeldStockPlanTest.java:173` `#heldBlocksAreUnpackedAsFarAsTheyGo` | | |
| tests/test_gather_plan.py::test_unknown_recipe_type_is_reported_as_missing | current | `create:mixing`-only item is missing with "needs unhandled recipe type". | MISSING-BEHAVIOR | `CostModel.java:324-336` has no unhandled-type reason; grep "unhandled" in Java main finds none | enum Station drops unknown types | P3 |
| tests/test_gather_plan.py::test_item_with_no_source_is_reported_as_missing | current | Item with no source is missing "no source". | COVERED | GOLDEN `cake`, `milk` (reason "no source") | | |
| tests/test_gather_plan.py::test_unreachable_tier_is_reported_as_missing | current | Tier not reachable is missing. | MISSING-TEST | `CostModel.java:329` reason() adds "needs tier X"; no golden case or Java test has a "needs tier" reason (`netherite_is_missing` is a station reason) | second pass: was COVERED | P3 |
| tests/test_gather_plan.py::test_diamond_is_planned_when_an_iron_pickaxe_can_be_built | current | Diamonds are planned through an iron pickaxe. | COVERED | GOLDEN `diamonds`, `diamond_pickaxe` | | |
| tests/test_gather_plan.py::test_block_outside_sources_is_gatherable_only_when_known | current | A block not in sources is gatherable only if known. | COVERED | GOLDEN `known_unlisted`, `known_ore`; `GatherSourcesTest.java:53` `#aBlockOnlySeenWithNoSourceIsBulk` | | |
| tests/test_gather_plan.py::test_restricted_executable_stations_make_table_recipes_unreachable | current | A restricted executable set makes table recipes "needs station". | PARTIAL | `CostModel.java:330`; GOLDEN `smithing_station`, `enchanted_table`, `stone_cutter_only` | station set is fixed, no option to restrict | P3 |
| tests/test_gather_plan.py::test_replan_after_progress_shrinks_the_plan | current | Replan with progress is shorter. | COVERED | GOLDEN `house_mid_job`; `PlanQueryTest.java:36` `#answersWithTheGoldenPlan` | | |
| tests/test_gather_plan.py::test_check_order_accepts_every_mini_plan | current | Every plan passes the order checker. | COVERED | `HeldStockPlanTest.java:247` `#whateverIsHeldAPlanMeetsItsWantsInOrder` (1500 seeds); GOLDEN order | | |
| tests/test_gather_plan.py::test_wool_is_sheared_with_shears_made_from_two_iron_ingots | current | Wool is sheared with shears made from 2 iron ingots. | COVERED | GOLDEN `white_wool`, `white_wool_shears` | | |
| tests/test_gather_plan.py::test_bed_takes_sheared_wool_through_the_wool_tag | current | Bed takes sheared wool via the wool tag. | COVERED | GOLDEN `white_bed`, `any_wool` | | |
| tests/test_gather_plan.py::test_leather_is_hunted_with_a_margin_for_the_chance | current | Leather hunt count has a margin. | COVERED | GOLDEN `leather` (count 7 for 5, margin 1) | | |
| tests/test_gather_plan.py::test_a_held_sword_is_equipped_for_the_hunt_and_discounts_it | current | Held sword is equipped before the hunt and is cheaper. | COVERED | GOLDEN `leather_sword` (Equip then Hunt, cost) | | |
| tests/test_gather_plan.py::test_the_hunt_takes_the_weapon_with_the_biggest_single_hit | current | Axe beats sword for the hunt. | MISSING-TEST | `ToolPolicy.java:115-125` does it; no golden holds sword plus axe | | P2 |
| tests/test_gather_plan.py::test_the_hunt_takes_the_bow_when_it_has_arrows | current | Bow with arrows is the hunt weapon. | COVERED | GOLDEN `leather_bow`; `ToolPolicy.java:116` | | |
| tests/test_gather_plan.py::test_the_hunt_spares_an_axe_the_kill_would_break | current | A weapon the kill would break is not taken. | PARTIAL | `ToolPolicy.java:121-122`; GOLDEN `leather_worn_sword` skips a worn sword (axe case not asserted) | | P2 |
| tests/test_gather_plan.py::test_known_mob_entities_are_cheaper_to_find | current | A known animal lowers the hunt cost. | COVERED | GOLDEN `beef_known_cow`, `food_known_pig`; `CostModel.java:279` | | |
| tests/test_gather_plan.py::test_food_target_hunts_and_cooks_the_cheapest_meat | current | Food target hunts and cooks the cheapest meat. | COVERED | GOLDEN `food_10`, `cooked_beef` | | |
| tests/test_gather_plan.py::test_held_food_counts_toward_the_food_target | current | Held food counts toward the target. | COVERED | GOLDEN `food_10_held_bread`, `food_enough` | | |
| tests/test_gather_plan.py::test_food_without_a_food_table_is_reported | current | No food table is reported. | PLUMBING | mini-pack-only guard; the Java planner runs on the vanilla pack that always has foods | no Java option removes the table | |
| tests/test_gather_plan.py::test_food_needed_spends_food_above_the_sprint_floor_first | current | `food_needed` sizing math. | MISSING-TEST | `GatherPlanner.java:182` foodNeeded exists; golden helpers.json `food_needed` (gen_gather.py:452) not read by any Java test | dead helper in both | P3 |
| tests/test_gather_plan.py::test_no_wooden_pickaxe_spam_for_a_mixed_mining_job | current | Mixed mining crafts at most one wooden pickaxe. | PARTIAL | GOLDEN `iron_pick_and_iron`, `cobble_300`; the 400/40/20 mix is not a case | | P2 |
| tests/test_gather_plan.py::test_chance_drops_get_a_margin_in_blocks | current | Flint needs gravel with a margin. | COVERED | GOLDEN `flint` (gravel, margin 5); `PlanExpansion.java:287` | | |
| tests/test_gather_plan.py::test_inventory_list_with_damage_uses_remaining_durability | current | Damage in the inventory list is honoured. | COVERED | GOLDEN `cobble_300_worn`, `diamond_worn`; `ToolWearPlanTest.java:81` | | |
| tests/test_gather_plan.py::test_check_order_flags_a_tool_that_wears_out | current | Order checker flags a tool that wears out. | PLUMBING | test helper `gather_check.check_order` | Java twin is the property test `:247` | |
| tests/test_gather_plan.py::test_a_weapon_only_wears_down_its_own_use | current | Order checker wears a weapon only by hunting. | PLUMBING | test helper `gather_check.Replay` | | |
| tests/test_gather_plan.py::test_big_jobs_are_batched_into_a_chest_that_is_crafted_first | current | Big jobs get a chest crafted first and batched. | OBSOLETE | `gather_port_spec.md:92`, `:265`; `DECISIONS.md:882` (dynamic stow) | | |
| tests/test_gather_plan.py::test_a_carried_shulker_box_is_placed_instead_of_crafting_a_chest | current | Carried shulker is placed. | OBSOLETE | same as above | | |
| tests/test_gather_plan.py::test_shulker_boxes_in_a_known_chest_are_withdrawn_and_preferred | current | Shulkers in a known chest are withdrawn. | OBSOLETE | same | | |
| tests/test_gather_plan.py::test_a_known_chest_without_shulkers_takes_the_deposits_in_place | current | Deposits go to a known chest. | OBSOLETE | same | | |
| tests/test_gather_plan.py::test_stored_items_count_as_available_behind_a_withdraw | current | Stored items count as available. | OBSOLETE | same | | |
| tests/test_gather_plan.py::test_crafts_withdraw_stored_ingredients_first | current | Crafts withdraw stored ingredients first. | OBSOLETE | same | | |
| tests/test_gather_plan.py::test_small_jobs_need_no_storage | current | Small jobs add no storage steps. | OBSOLETE | same; `GatherStep` has no container steps | | |
| tests/test_gather_plan.py::test_every_coal_form_pays_for_torches_from_the_supply_box | current | Coal item, block or ore all pay for torches inside the plan. | COVERED | GOLDEN `torch`, `coal_from_block`, `held_coal_ore`; `HeldStockPlanTest.java:193` `#theCoalOfASuppliedBuildIsSmeltedFromItsOre` | withdraw half is OBSOLETE | |
| tests/test_gather_plan.py::test_deposits_beyond_one_chest_fill_known_chests_first_fit_then_a_placed_one | current | Deposit overflow fills chests first-fit. | OBSOLETE | same storage decision | | |
| tests/test_gather_plan_real.py::test_tool_is_made_before_anything_that_needs_it | current | Tool crafted before use. | COVERED | GOLDEN `stone_pickaxe`, `wooden_pickaxe` | | |
| tests/test_gather_plan_real.py::test_check_order_flags_a_gather_without_its_tool | current | Order checker flags a gather without its tool. | PLUMBING | test helper `check_order` | | |
| tests/test_gather_plan_real.py::test_smelting_fuel_is_whole_items_not_a_coal_block | current | Fuel is whole items. | COVERED | GOLDEN `iron_pickaxe`, `glass_64` | | |
| tests/test_gather_plan_real.py::test_held_fuel_is_used_before_buying_more | current | Held fuel first. | COVERED | GOLDEN `glass_coal_held`, `glass_charcoal_held` | | |
| tests/test_gather_plan_real.py::test_planks_are_crafted_once_and_leftovers_are_counted | current | Planks crafted once, surplus counted. | COVERED | GOLDEN `planks`, `sticks` (surplus asserted) | | |
| tests/test_gather_plan_real.py::test_two_hundred_cobblestone_upgrades_to_stone_pickaxes | current | 200 cobble upgrades to stone pickaxes. | COVERED | GOLDEN `cobble_300`, `cobble_2000` | | |
| tests/test_gather_plan_real.py::test_oak_is_preferred_by_default_and_known_blocks_override | current | Oak preferred; known blocks override. | COVERED | GOLDEN `any_log_seen_spruce`, `prefer_none`; `GatherPlanner` default prefer oak 0.9 | | |
| tests/test_gather_plan_real.py::test_prefer_multiplier_breaks_ties | current | Prefer multiplier breaks ties. | COVERED | GOLDEN `prefer_birch` | | |
| tests/test_gather_plan_real.py::test_stripped_log_uses_an_axe_transform | current | Stripped log is an axe transform. | COVERED | GOLDEN `stripped_log_axe`, `stripped_birch` | | |
| tests/test_gather_plan_real.py::test_in_place_transforms_are_not_item_sources | current | In-place transforms are not sources. | COVERED | GOLDEN `stripped_log`, `smooth_stone` | | |
| tests/test_gather_plan_real.py::test_mossy_cobblestone_is_craftable | current | Mossy cobble is crafted from moss or vine. | MISSING-TEST | GOLDEN has only `known_unlisted` (mined); recipe expansion is generic in `PlanExpansion.java` | | P3 |
| tests/test_gather_plan_real.py::test_vine_needs_shears | current | Vine needs shears. | COVERED | GOLDEN `vine`, `vine_shears` | | |
| tests/test_gather_plan_real.py::test_stone_pickaxe_from_nothing_real_pack | current | Stone pickaxe plan has at most 12 tasks. | COVERED | GOLDEN `stone_pickaxe` (exact tasks) | | |
| tests/test_gather_plan_real.py::test_house_without_mob_data_reports_only_mob_drops_missing | current | House with no mob table is missing only mob drops. | PARTIAL | GOLDEN `house` plans fully; no Java option removes mob data | missing-only-mob-drops path not asserted | P3 |
| tests/test_gather_plan_real.py::test_house_plans_fully_with_shearing_hunting_tools_and_storage | current | House plans fully with shearing, hunting, tools. | COVERED | GOLDEN `house`, `spruce_house` | storage part OBSOLETE | |
| tests/test_gather_plan_real.py::test_real_pack_mobs_give_leather_and_wool | current | Mobs give leather and wool. | COVERED | GOLDEN `leather`, `white_wool` | | |
| tests/test_gather_plan_real.py::test_stone_is_gathered_for_a_furnace_when_two_pickaxes_are_held | current | Cobble gathered for the furnace with two pickaxes held. | PARTIAL | `ReplacementPlanTest.java:125` covers the replacement path only | held-tools case not a golden | P2 |
| tests/test_gather_plan_real.py::test_held_ingots_that_are_wanted_do_not_make_the_pickaxe | current | Held wanted ingots are not spent. | COVERED | `HeldStockPlanTest.java:101` `#heldIngotsThatAreWantedDoNotMakeThePickaxe`; GOLDEN `held_ingots_wanted` | | |
| tests/test_gather_plan_real.py::test_a_tool_made_for_the_work_is_added_to_the_count_that_is_partly_held | current | Tool made for the work adds to the partly held count. | COVERED | `HeldStockPlanTest.java:110`; GOLDEN `held_ingots_partly` | | |
| tests/test_gather_plan_real.py::test_what_is_over_the_want_is_free_to_use | current | Over-want stock is free. | COVERED | `HeldStockPlanTest.java:117` | | |
| tests/test_gather_plan_real.py::test_members_held_for_a_group_want_are_kept_for_it | current | Group members held are kept for the group want. | COVERED | `HeldStockPlanTest.java:126`, `:133`; GOLDEN `held_planks_for_group` | | |
| tests/test_gather_plan_real.py::test_held_ore_is_smelted_rather_than_mined_again | current | Held ore is smelted. | COVERED | `HeldStockPlanTest.java:142`; GOLDEN `held_coal_ore` | | |
| tests/test_gather_plan_real.py::test_held_ore_covers_what_it_can_and_the_rest_is_got_the_usual_way | current | Held ore covers part, rest mined. | COVERED | `HeldStockPlanTest.java:154`; GOLDEN `held_copper_ore_part` | | |
| tests/test_gather_plan_real.py::test_mining_stays_the_source_when_a_furnace_for_a_little_held_ore_costs_more | current | Mining stays when a furnace costs more. | COVERED | `HeldStockPlanTest.java:164` | | |
| tests/test_gather_plan_real.py::test_held_blocks_are_unpacked_as_far_as_they_go | current | Held blocks unpacked as far as they go. | COVERED | `HeldStockPlanTest.java:173`; GOLDEN `iron_block_unwrap` | | |
| tests/test_gather_plan_real.py::test_held_ore_and_held_blocks_are_both_used (held_ore_and_held_blocks_are_both_used) | current | Held ore and blocks both used. | COVERED | `HeldStockPlanTest.java:182`; GOLDEN `held_iron_ore_and_blocks` | | |
| tests/test_gather_plan_real.py::test_a_tool_is_never_the_means_of_getting_its_own_material | current | A tool never gets its own material. | COVERED | `HeldStockPlanTest.java:204`; GOLDEN `tool_own_material` | | |
| tests/test_gather_plan_real.py::test_a_batch_of_the_tool_that_mines_its_own_material_waits_for_all_of_it | current | A batch waits for all its material. | COVERED | `HeldStockPlanTest.java:213` (3 parameter sets); GOLDEN `tool_batch` | Python used 24 | |
| tests/test_gather_plan_real.py::test_the_tools_made_for_the_work_are_new_ones_on_top_of_those_held | current | Tools made are new on top of those held. | COVERED | GOLDEN `tools_beyond_held`; `HeldStockPlanTest.java:110` | | |
| tests/test_gather_plan_real.py::test_a_tool_cheap_only_for_the_stock_is_not_made_to_get_the_means_of_getting_it | current | A tool cheap only for stock is not made. | COVERED | `HeldStockPlanTest.java:221` | | |
| tests/test_gather_plan_real.py::test_logs_do_not_wait_for_a_worn_axe_they_can_be_got_without | current | Logs do not wait for a worn axe. | COVERED | `HeldStockPlanTest.java:233`; `ReplacementWaitTest.java:178` | | |
| tests/test_gather_plan_real.py::test_the_cobble_of_a_furnace_wanted_late_is_mined_before_the_furnace_is_crafted | current | Furnace cobble mined before the furnace is crafted. | COVERED | `ReplacementPlanTest.java:125` `#theCobbleOfTheFurnaceAReplacementSmeltsInIsMinedBeforeTheFurnaceIsCrafted` | | |
| tests/test_gather_plan_real.py::test_whatever_is_held_a_plan_meets_its_wants_in_order | current | 400-seed property: any holding gives a plan meeting its wants in order. | COVERED | `HeldStockPlanTest.java:247` (1500 seeds); GOLDEN `seeded_0..59` | seeded_13 still encodes the birch_planks gap | |
| tests/test_gather_plan_real.py::test_house_material_list_plans_with_only_mob_drops_missing | removed b52bdda0 | Same as the current `test_house_without_mob_data_reports_only_mob_drops_missing` (renamed). | PARTIAL | same as that row | duplicate under old name | P3 |
| tests/test_gather_options.py::test_vision_finds_buried_ore_from_the_body_not_the_table | current | Buried ore at 30 is dug for from the body with radius 32. | PARTIAL | `GatherRequest.java:44`, `MineTargets.java:76`; `CandidatesTest.java:46` `#pythonRanges` | radius not varied in a test | P3 |
| tests/test_gather_options.py::test_vision_radius_bounds_the_search | current | Radius 20 does not reach ore at 30. | PARTIAL | same | | P3 |
| tests/test_gather_options.py::test_without_vision_the_far_table_hides_buried_ore | current | `ore_vision=False` hides far buried ore. | OBSOLETE | `gather_port_spec.md:93` (no-ore-vision A/B switch dropped) | | |
| tests/test_gather_options.py::test_tool_choice | current | Lowest sufficient tool is chosen; "best" mode too. | COVERED | `ToolPolicyTest.java:24`, `:30`; "best" dropped per `gather_port_spec.md:94` | | |
| tests/test_gather_options.py::test_greedy_wanted_ores_follow_the_held_pickaxes | current | Greedy ore list follows held pickaxes; "specific" gives one. | PARTIAL | `ore_collect` dropped (`gather_port_spec.md:94`); `MineAnyTest` exists, ore list by held tool not asserted | | P3 |
| tests/test_gather_groups.py::test_a_group_target_gathers_any_member_and_searches_them_all | current | Logs group gathers one and searches all members. | COVERED | GOLDEN `any_log` (alternatives list all logs) | | |
| tests/test_gather_groups.py::test_held_members_of_any_kind_count_toward_the_group | current | Held members count. | COVERED | GOLDEN `any_planks_held_birch`, `any_planks_partly`; `HeldStockPlanTest.java:126` | | |
| tests/test_gather_groups.py::test_a_member_seen_nearby_leads_the_search | current | A seen member leads. | COVERED | GOLDEN `any_log_seen_spruce` | | |
| tests/test_gather_groups.py::test_a_group_never_picks_a_member_that_is_not_found_in_the_world | current | Group never picks stripped members. | COVERED | GOLDEN `any_log` (no stripped_ in item or alternatives) | | |
| tests/test_gather_groups.py::test_a_crafted_group_is_made_from_any_log | current | Planks group crafted from a held birch log, no chopping. | COVERED | GOLDEN `any_planks_held_birch`, `group_and_member` | | |
| tests/test_gather_groups.py::test_a_crafted_group_chops_any_log_when_none_is_held | current | Planks group with a known spruce searches all logs. | PARTIAL | GOLDEN `any_log_seen_spruce` is a logs group, not planks | | P3 |
| tests/test_gather_groups.py::test_an_unknown_group_is_reported_missing | current | Unknown tag is missing, no tasks. | COVERED | GOLDEN `empty_group` ("no member of this group can be got"); `GatherJobTest.java:90` `#unknownGroupEndsWithReason` | reason text differs | |
| tests/test_gather_groups.py::test_group_members_lists_the_tag | current | `group_members` lists the tag members. | PARTIAL | `GatherPlanner#members`, exercised via golden only; no direct assertion | | P3 |

## Verification
Checked by: second pass. Gaps checked: 7 (confirmed 6, changed 1, refuted 0); 1 new gap from a COVERED row. COVERED rows checked: 25 spread across the table (wrong: 1). Golden case names cited exist in plan.json (183 cases); cited Java test lines opened and match their methods.
OBSOLETE rows checked: 9 (reclassified: 0; gather_port_spec.md:92,93,94,265 and DECISIONS.md:882 say storage batching and no-ore-vision were replaced or dropped on purpose). STILL-PYTHON reclassified: 0. Names fixed: 90 (prefix `tests/<file>.py::`; `test_held_ore_and_blocks_are_both_used` -> `test_held_ore_and_held_blocks_are_both_used`).
Weak matches left COVERED: ToolWearPlanTest:81 tests wear-unknown-as-new (the damage goldens cobble_300_worn and diamond_worn carry the row); ReplacementWaitTest:178 only loosely matches its row.
Changes:
- test_unreachable_tier_is_reported_as_missing COVERED -> MISSING-TEST P3: no "needs tier" reason in any golden or Java test.
- test_food_needed_spends_food_above_the_sprint_floor_first MISSING-BEHAVIOR P3 -> MISSING-TEST P3: GatherPlanner.foodNeeded exists, golden food_needed unconsumed.
