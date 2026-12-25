package com.vulpine.mcb.core.arena.plan;

import static com.vulpine.mcb.core.arena.plan.TestPlans.AIR;
import static com.vulpine.mcb.core.arena.plan.TestPlans.GLASS;
import static com.vulpine.mcb.core.arena.plan.TestPlans.LAMP;
import static com.vulpine.mcb.core.arena.plan.TestPlans.STONE;
import static com.vulpine.mcb.core.arena.plan.TestPlans.fill;
import static com.vulpine.mcb.core.arena.plan.TestPlans.good;
import static com.vulpine.mcb.core.arena.plan.TestPlans.point;
import static com.vulpine.mcb.core.arena.plan.TestPlans.withFills;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Every validator check, ported from the Python plan tests (the golden test covers the exact texts). */
class PlanValidatorTest {
    private static Set<String> codes(Plan plan) {
        return PlanValidator.validate(plan).stream()
                .map(p -> p.substring(0, p.indexOf(':')))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Plan withTeam(Plan plan, String name, Plan.Team team) {
        Map<String, Plan.Team> teams = new LinkedHashMap<>();
        teams.put(name, team);
        return plan.withTeams(teams);
    }

    @Test
    void goodPlanIsClean() {
        assertEquals(List.of(), PlanValidator.validate(good()));
    }

    @Test
    void schemaAndName() {
        assertTrue(codes(good().withSchema(2)).contains("schema"));
        assertTrue(codes(good().withName("")).contains("name"));
        assertTrue(codes(good().withName("Bad Name")).contains("name"));
        assertTrue(PlanValidator.validate(good().withName("Bad 'x")).get(0).startsWith("name: \"Bad 'x\" must"));
        assertTrue(PlanValidator.validate(good().withName("a\\b\n")).get(0).startsWith("name: 'a\\\\b\\n' must"));
    }

    @Test
    void sizeLimits() {
        assertTrue(codes(good().withSize(new Cell(0, 5, 5))).contains("size"));
        assertTrue(codes(good().withSize(new Cell(20, PlanLimits.MAX_HEIGHT + 1, 20))).contains("size"));
        assertTrue(codes(good().withSize(new Cell(PlanLimits.MAX_FOOTPRINT + 1, 10, 20))).contains("size"));
    }

    @Test
    void fillOutOfBoundsAndOrder() {
        assertTrue(codes(withFills(good(), fill(0, 0, 0, 99, 5, 5, STONE))).contains("fill-bounds"));
        assertTrue(codes(withFills(good(), fill(-1, 0, 0, 3, 3, 3, STONE))).contains("fill-bounds"));
        assertTrue(codes(withFills(good(), fill(5, 5, 5, 4, 5, 5, STONE))).contains("fill-order"));
    }

    @Test
    void fillVolumeCap() {
        Plan big = TestPlans.bare(40, 30, 30, fill(0, 0, 0, 39, 29, 29, AIR));
        assertTrue(codes(big).contains("fill-volume"));
    }

    @Test
    void firstFillMustClearEverything() {
        Plan plan = good();
        assertTrue(codes(plan.withFills(plan.fills().subList(1, plan.fills().size()))).contains("clear-first"));
        List<Plan.Fill> shortClear = new ArrayList<>(plan.fills());
        shortClear.set(0, fill(0, 0, 0, 5, 5, 5, AIR));
        assertTrue(codes(plan.withFills(shortClear)).contains("clear-first"));
        assertEquals(List.of("clear-first: the plan has no fills"), PlanValidator.validate(plan.withFills(List.of())));
    }

    @Test
    void aBigClearMayBeSplitIntoPieces() {
        Plan plan = good();
        List<Plan.Fill> clear = fill(0, 0, 0, 23, 11, 31, AIR).split(2000);
        assertTrue(clear.size() > 1);
        List<Plan.Fill> split = new ArrayList<>(clear);
        split.addAll(plan.fills().subList(1, plan.fills().size()));
        assertEquals(List.of(), PlanValidator.validate(plan.withFills(split)));
        List<Plan.Fill> partial = new ArrayList<>(clear.subList(0, clear.size() - 1));
        partial.addAll(plan.fills().subList(1, plan.fills().size()));
        assertTrue(codes(plan.withFills(partial)).contains("clear-first"));
    }

    @Test
    void anOutOfBoundsClearDoesNotCount() {
        List<Plan.Fill> fills = new ArrayList<>(good().fills());
        fills.set(0, fill(0, 0, 0, 99, 11, 31, AIR));
        assertTrue(codes(good().withFills(fills)).contains("clear-first"));
        fills.set(0, fill(5, 0, 0, 0, 11, 31, AIR));
        assertTrue(codes(good().withFills(fills)).contains("clear-first"));
    }

    @Test
    void blockStringFormat() {
        assertTrue(codes(withFills(good(), point(5, 4, 5, "stone"))).contains("block-format"));
        assertTrue(codes(withFills(good(), point(5, 4, 5, "minecraft:Stone"))).contains("block-format"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "minecraft:sand", "minecraft:red_sand", "minecraft:gravel", "minecraft:white_concrete_powder",
        "minecraft:anvil", "minecraft:lava", "minecraft:oak_leaves", "minecraft:wheat",
        "minecraft:fire", "minecraft:oak_door[half=lower]", "minecraft:oak_trapdoor", "minecraft:stone_button",
        "minecraft:oak_pressure_plate", "minecraft:redstone_wire", "minecraft:redstone_lamp", "minecraft:lever",
        "minecraft:tnt", "minecraft:red_bed", "minecraft:chest", "minecraft:barrel", "minecraft:spawner",
        "minecraft:white_carpet"})
    void bannedBlocks(String block) {
        assertTrue(codes(withFills(good(), point(12, 4, 12, block))).contains("banned"));
    }

    @Test
    void waterOnTheFloorWithOpenSidesIsFlagged() {
        assertTrue(codes(withFills(good(), point(12, 4, 12, "minecraft:water"))).contains("water-open"));
    }

    @Test
    void aSealedPoolIsAllowed() {
        // Sunk into the floor (top y=3): stone walls and bed all round, the surface open to the room above.
        Plan pool = withFills(good(), fill(12, 1, 12, 15, 3, 15, "minecraft:water"));
        assertEquals(List.of(), PlanValidator.validate(pool));
    }

    @Test
    void aPoolWithABrokenWallLeaks() {
        Plan pool = withFills(good(), fill(12, 1, 12, 15, 3, 15, "minecraft:water"), point(11, 3, 13, AIR));
        assertTrue(codes(pool).contains("water-open"));
    }

    @Test
    void aBannedBlockIsFlaggedEvenIfOverwritten() {
        Plan plan = withFills(good(), point(12, 4, 12, "minecraft:sand"), point(12, 4, 12, AIR));
        assertTrue(codes(plan).contains("banned"));
    }

    @Test
    void tooManyDistinctBlocks() {
        List<Plan.Fill> fills = new ArrayList<>();
        fills.add(fill(0, 0, 0, 9, 9, 9, AIR));
        for (int i = 0; i < 300; i++) fills.add(point(0, 0, i % 10, "minecraft:x" + i));
        assertTrue(codes(TestPlans.bare(10, 10, 10, fills.toArray(Plan.Fill[]::new))).contains("palette"));
    }

    @Test
    void markerOutsideBounds() {
        Plan plan = good();
        Plan.Team red = plan.teams().get("red");
        List<Cell> pads = new ArrayList<>(red.pads());
        pads.add(new Cell(99, 4, 3));
        assertTrue(codes(withTeam(plan, "red", new Plan.Team(pads, red.entry()))).contains("marker-bounds"));
        assertTrue(codes(plan.withSpectator(new Cell(0, 0, -1))).contains("marker-bounds"));
        assertTrue(codes(plan.withMobSpawns(List.of(new Cell(18, 4, 99)))).contains("marker-bounds"));
    }

    @Test
    void teamNamesAndCounts() {
        Plan plan = good();
        Plan.Team red = plan.teams().get("red");
        assertTrue(codes(withTeam(plan, "mauve", red)).contains("team"));
        assertTrue(codes(plan.withTeams(Map.of())).contains("team"));
        assertTrue(codes(withTeam(plan, "red", new Plan.Team(List.of(), red.entry()))).contains("team"));
        List<Cell> twice = new ArrayList<>(red.pads());
        twice.add(red.pads().get(0));
        assertTrue(PlanValidator.validate(withTeam(plan, "red", new Plan.Team(twice, red.entry())))
                .contains("team: pad [4, 4, 27] is listed twice"));
        Map<String, Plan.Team> nine = new LinkedHashMap<>();
        for (String name : PlanLimits.TEAM_NAMES) nine.put(name, red);
        nine.put("red2", red);
        assertTrue(PlanValidator.validate(plan.withTeams(nine)).get(0).startsWith("team: need 1 to 8 teams, got 9"));
    }

    @Test
    void padNeedsFloorAndTwoAir() {
        Plan plan = good();
        assertTrue(codes(withFills(plan, point(6, 4, 27, STONE))).contains("pad-standable"));
        assertTrue(codes(withFills(plan, point(6, 5, 27, STONE))).contains("pad-standable"));
        assertTrue(codes(withFills(plan, point(6, 3, 27, AIR))).contains("pad-standable"));
    }

    @Test
    void entryMustBeStandable() {
        Plan plan = good();
        Plan.Team red = plan.teams().get("red");
        assertTrue(codes(withTeam(plan, "red", new Plan.Team(red.pads(), new Cell(7, 5, 28)))).contains("entry-standable"));
    }

    @Test
    void spawnNeedsSolid3x3FloorAnd3Air() {
        Plan plan = good();
        assertTrue(codes(withFills(plan, point(17, 3, 7, AIR))).contains("spawn-floor"));
        assertTrue(codes(withFills(plan, point(19, 6, 9, STONE))).contains("spawn-air"));
    }

    @Test
    void spawnMustBeFarFromPads() {
        assertTrue(codes(good().withMobSpawns(List.of(new Cell(12, 4, 22)))).contains("spawn-distance"));
    }

    @Test
    void capacityChecks() {
        Plan plan = good();
        assertTrue(codes(plan.withCapacity(new Plan.Capacity(2, 4, 5))).contains("capacity"));
        assertTrue(codes(plan.withCapacity(new Plan.Capacity(1, PlanLimits.PLAYERS_PER_PAD * plan.teams().get("red").pads().size() + 1, 5))).contains("capacity"));
        assertFalse(codes(plan.withCapacity(new Plan.Capacity(1, PlanLimits.PLAYERS_PER_PAD * plan.teams().get("red").pads().size(), 5))).contains("capacity"));
        assertTrue(codes(plan.withMobSpawns(List.of())).contains("capacity"));
        assertTrue(codes(plan.withCapacity(new Plan.Capacity(1, 4, -1))).contains("capacity"));
        assertTrue(codes(plan.withCapacity(new Plan.Capacity(1, 0, 5))).contains("capacity"));
    }

    @Test
    void shellMustBeSealed() {
        assertTrue(codes(withFills(good(), point(12, 11, 12, AIR))).contains("shell-open"));
        assertTrue(codes(withFills(good(), point(0, 5, 12, AIR))).contains("shell-open"));
    }

    @Test
    void noGlassInTheRoof() {
        assertTrue(codes(withFills(good(), point(12, 11, 12, GLASS))).contains("shell-open"));
        assertTrue(codes(withFills(good(), fill(12, 10, 12, 12, 11, 12, GLASS))).contains("roof-glass"));
    }

    @Test
    void roofMustExistOverFloor() {
        Set<String> found = codes(withFills(good(), fill(12, 10, 12, 12, 11, 12, AIR)));
        assertTrue(found.contains("roof-open") && found.contains("shell-open"));
    }

    @Test
    void darkCornersAreReported() {
        Plan plan = good();
        List<Plan.Fill> dark = plan.fills().stream().filter(f -> !f.block().equals(LAMP)).toList();
        assertTrue(codes(plan.withFills(dark)).contains("light"));
    }

    @Test
    void spectatorMustStandOnFloorInsideTheGallery() {
        assertTrue(codes(good().withSpectator(new Cell(11, 6, 3))).contains("spectator-standable"));
    }

    @Test
    void spectatorCutOffFromFloor() {
        assertTrue(codes(withFills(good(), fill(11, 5, 5, 11, 7, 5, AIR))).contains("spectator-path"));
    }

    @Test
    void spectatorNeedsAWindowOntoTheFloor() {
        assertTrue(codes(withFills(good(), fill(10, 6, 5, 13, 7, 5, STONE))).contains("spectator-view"));
        Set<String> open = codes(withFills(good(), fill(10, 6, 5, 13, 7, 5, AIR)));
        assertTrue(open.contains("spectator-view") || open.contains("spectator-path"));
    }

    @Test
    void unreachablePerchIsReported() {
        assertTrue(codes(withFills(good(), fill(12, 4, 15, 12, 5, 15, STONE))).contains("floor-unreachable"));
    }

    @Test
    void oneStepBlockIsNotAPerch() {
        assertEquals(List.of(), PlanValidator.validate(withFills(good(), point(12, 4, 15, STONE))));
    }

    @Test
    void pitYouCannotClimbOutOfIsATrap() {
        assertTrue(codes(withFills(good(), fill(12, 2, 15, 14, 3, 17, AIR))).contains("floor-trap"));
    }

    @Test
    void markersInASealedOffPartAreUnreachable() {
        assertTrue(codes(withFills(good(), fill(2, 4, 24, 21, 9, 24, STONE))).contains("marker-unreachable"));
    }

    @Test
    void ravagerBlockedByAOneWideGap() {
        Set<String> found = codes(withFills(good(),
                fill(2, 4, 20, 21, 9, 20, STONE), fill(10, 4, 20, 10, 9, 20, AIR), point(10, 3, 20, LAMP)));
        assertTrue(found.contains("ravager"));
        assertFalse(found.contains("floor-unreachable") || found.contains("marker-unreachable"));
    }

    @Test
    void ravagerPassesAWideGate() {
        assertFalse(codes(withFills(good(), fill(2, 4, 20, 21, 9, 20, STONE), fill(9, 4, 20, 11, 9, 20, AIR)))
                .contains("ravager"));
    }

    @Test
    void ravagerNeedsRoomAtASpawn() {
        // a spawn under a 3-high ceiling: the 2x2x4 body fits nowhere around it
        Plan plan = withFills(good(), fill(17, 7, 7, 19, 7, 9, STONE));
        assertTrue(PlanValidator.validate(plan).contains("ravager: no 2x2x4 body fits at spawn [18, 4, 8]"));
    }

    @Test
    void wallSignsAndButtonsAreAllowedInTheLobbyOnly() {
        Plan.Fill sign = point(5, 5, 5, "minecraft:oak_wall_sign[facing=east]");
        Plan.Fill button = point(6, 5, 5, "minecraft:stone_button[face=wall,facing=east]");
        for (var named : Map.of("lobby", 0, "room", 2).entrySet()) {
            Plan plan = withFills(good().withName(named.getKey()), sign, button);
            long banned = PlanValidator.validate(plan).stream().filter(p -> p.startsWith("banned")).count();
            assertEquals(named.getValue(), (int) banned, named.getKey());
        }
        Plan standing = withFills(good().withName("lobby"), point(5, 5, 5, "minecraft:oak_sign[rotation=4]"));
        assertTrue(PlanValidator.validate(standing).stream().anyMatch(p -> p.startsWith("banned")));
    }

    @Test
    void aPlanWithoutASpectatorSaysSo() {
        List<String> problems = PlanValidator.validate(good().withSpectator(null));
        assertTrue(problems.contains("spectator: the plan has no spectator marker"), problems.toString());
    }

    @Test
    void aTeamWithoutAnEntrySaysSo() {
        Plan plan = good();
        Plan.Team red = plan.teams().get("red");
        List<String> problems = PlanValidator.validate(withTeam(plan, "red", new Plan.Team(red.pads(), null)));
        assertTrue(problems.contains("entry: team red has no entry marker"), problems.toString());
    }

    @Test
    void sampleListsFourCellsThenDots() {
        List<String> problems = PlanValidator.validate(withFills(good(), fill(0, 5, 12, 0, 5, 20, AIR)));
        String shell = problems.stream().filter(p -> p.startsWith("shell-open")).findFirst().orElseThrow();
        assertTrue(shell.contains("e.g. [0, 5, 12], [0, 5, 13], [0, 5, 14], [0, 5, 15] ..."), shell);
    }
}
