package com.vulpine.mcb.core.arena.design;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.arena.plan.Grid;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanJson;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.arena.plan.PlanValidator;
import com.vulpine.mcb.core.arena.plan.Reach;
import com.vulpine.mcb.core.arena.plan.Walker;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class DesignsTest {
    static List<String> names() {
        return Designs.NAMES;
    }

    private static JsonObject params(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    @Test
    void theRegistryListsTheFiveArenasInOrderAndNotTheLobby() {
        assertEquals(List.of("vault", "duel", "hall", "crossroads", "crash_site", "lagoon"), Designs.NAMES);
        DesignException error = assertThrows(DesignException.class, () -> Designs.build("lobby", new JsonObject()));
        assertEquals("unknown_design", error.reason());
        assertThrows(DesignException.class, () -> Designs.build("nope", new JsonObject()));
        assertEquals("unknown_design", assertThrows(DesignException.class, () -> Designs.description("nope")).reason());
    }

    @ParameterizedTest
    @MethodSource("names")
    void everyDesignValidatesCleanAndIsDeterministic(String name) {
        Plan plan = Designs.build(name);
        assertEquals(name, plan.name());
        assertEquals(List.of(), PlanValidator.validate(plan));
        assertEquals(PlanJson.toJson(plan), PlanJson.toJson(Designs.build(name)));
        assertNull(plan.description());
    }

    private static void assertNull(Object value) {
        org.junit.jupiter.api.Assertions.assertNull(value);
    }

    @ParameterizedTest
    @MethodSource("names")
    void fillsStayInsideTheLimits(String name) {
        Plan plan = Designs.build(name);
        assertEquals(PlanLimits.AIR, plan.fills().get(0).block());
        assertTrue(plan.fills().stream().allMatch(f -> f.volume() <= PlanLimits.MAX_FILL_VOLUME));
        assertTrue(plan.size().y() <= PlanLimits.MAX_HEIGHT);
        assertTrue(plan.size().x() <= PlanLimits.MAX_FOOTPRINT && plan.size().z() <= PlanLimits.MAX_FOOTPRINT);
        assertTrue(Grid.of(plan).paletteSize() <= PlanLimits.MAX_PALETTE);
        assertTrue(plan.fills().size() <= PlanLimits.MAX_FILLS);
    }

    @ParameterizedTest
    @MethodSource("names")
    void noGlassCapsTheTopAndThereIsPlentyOfLight(String name) {
        Plan plan = Designs.build(name);
        Grid grid = Grid.of(plan);
        int top = plan.size().y() - 1;
        for (int x = 0; x < grid.sx; x++) {
            for (int z = 0; z < grid.sz; z++) assertFalse(grid.isGlass(grid.idx(x, top, z)), name + " glass at " + x + "," + z);
        }
        int emitting = 0;
        for (int i = 0; i < grid.size(); i++) if (grid.emission(i) != 0) emitting++;
        assertTrue(emitting > 40, name + " emits from " + emitting);
    }

    @ParameterizedTest
    @MethodSource("names")
    void spectatorsSeeThroughGlassButCannotReachTheFloor(String name) {
        Plan plan = Designs.build(name);
        Grid grid = Grid.of(plan);
        Cell s = plan.spectator();
        Set<Cell> reach = Reach.flood(grid, Walker.PLAYER, s);
        assertTrue(reach.size() > 1, name + " the gallery has room");
        Set<Cell> pads = new HashSet<>();
        plan.teams().values().forEach(t -> pads.addAll(t.pads()));
        assertTrue(reach.stream().noneMatch(pads::contains), name + " spectators reach a pad");
        boolean glass = false;
        for (int x = Math.max(0, s.x() - 14); x <= Math.min(grid.sx - 1, s.x() + 14) && !glass; x++) {
            for (int y = s.y(); y <= Math.min(grid.sy - 1, s.y() + 5) && !glass; y++) {
                for (int z = Math.max(0, s.z() - 14); z <= Math.min(grid.sz - 1, s.z() + 14); z++) {
                    if (grid.isGlass(grid.idx(x, y, z))) {
                        glass = true;
                        break;
                    }
                }
            }
        }
        assertTrue(glass, name + " has a window next to the gallery");
    }

    @Test
    void capacitiesAndTeamsAreWhatTheArenasPromise() {
        record Want(String name, int teams, int perTeam, int mobs) {}
        for (Want want : List.of(
                new Want("vault", 1, 4, 15),
                new Want("duel", 2, 2, 6),
                new Want("hall", 2, 10, 30),
                new Want("crossroads", 4, 10, 24),
                new Want("crash_site", 2, 4, 12),
                new Want("lagoon", 2, 2, 6))) {
            Plan plan = Designs.drawn(want.name(), new JsonObject());
            assertEquals(want.teams(), plan.capacity().teams(), want.name());
            assertEquals(want.perTeam(), plan.capacity().perTeam(), want.name());
            assertEquals(want.mobs(), plan.capacity().mobs(), want.name());
            assertEquals(PlanLimits.TEAM_NAMES.subList(0, want.teams()), List.copyOf(plan.teams().keySet()), want.name());
            for (Plan.Team team : plan.teams().values()) assertTrue(team.pads().size() >= want.perTeam(), want.name());
        }
        Plan lobby = Designs.lobby();
        assertEquals(new Plan.Capacity(1, 16, 0), lobby.capacity());
        assertEquals(List.of("red"), List.copyOf(lobby.teams().keySet()));
        assertEquals(List.of(), PlanValidator.validate(lobby));
    }

    @Test
    void parametersSelectVariantsAndTheyAllValidate() {
        for (String variant : List.of("{\"pillars\":4}", "{\"pillars\":6}")) {
            assertEquals(List.of(), PlanValidator.validate(Designs.build("vault", params(variant))));
        }
        assertEquals(List.of(), PlanValidator.validate(Designs.build("duel", params("{\"central_dais\":false}"))));
        for (int n : new int[] {1, 2, 3, 4}) {
            assertEquals(List.of(), PlanValidator.validate(Designs.build("hall", params("{\"pillars_per_row\":" + n + "}"))), "hall " + n);
        }
        assertFalse(PlanJson.toJson(Designs.build("hall", params("{\"pillars_per_row\":2}")))
                .equals(PlanJson.toJson(Designs.build("hall"))));
        assertEquals(PlanJson.toJson(Designs.build("vault")), PlanJson.toJson(Designs.build("vault", params("{\"pillars\":6}"))));
    }

    @Test
    void badParametersAreRefusedWithAReason() {
        record Bad(String design, String json, String detail) {}
        for (Bad bad : List.of(
                new Bad("vault", "{\"pillars\":5}", "vault pillars must be 4 or 6"),
                new Bad("vault", "{\"pillars\":\"six\"}", "vault pillars must be an integer"),
                new Bad("vault", "{\"colour\":1}", "vault has no parameter colour"),
                new Bad("duel", "{\"central_dais\":1}", "duel central_dais must be true or false"),
                new Bad("crossroads", "{\"pillars\":4}", "crossroads has no parameter pillars"),
                new Bad("hall", "{\"pillars_per_row\":99}", "hall pillars_per_row must be 0 to 7"),
                new Bad("hall", "{\"pillars_per_row\":1.5}", "hall pillars_per_row must be an integer"))) {
            DesignException error = assertThrows(DesignException.class, () -> Designs.build(bad.design(), params(bad.json())), bad.json());
            assertEquals("bad_params", error.reason(), bad.json());
            assertEquals(bad.detail(), error.detail(), bad.json());
        }
    }

    @Test
    void everyDescriptionIsOneLine() {
        for (String name : List.of("vault", "duel", "hall", "crossroads", "crash_site", "lagoon", "lobby")) {
            String text = Designs.description(name);
            assertFalse(text.isBlank(), name);
            assertFalse(text.contains("\n"), name);
        }
    }

    @Test
    void theLagoonLeavesRoomAboveTheDeckForARiptideThreeLaunch() {
        // Riptide III peaks ~30 blocks up and the launch is only offered with that whole column open.
        Grid grid = Grid.of(Designs.build("lagoon"));
        for (int y = 5; y <= 4 + 32; y++) assertFalse(grid.isSolid(16, y, 22), "y=" + y);
    }

    // --- the crash site's own promises -------------------------------------------

    @Test
    void theCrashSiteIsOneWalkableIslandAboutEightyBlocksAcross() {
        Plan plan = Designs.build("crash_site");
        Grid grid = Grid.of(plan);
        Cell first = plan.teams().get("red").pads().get(0);
        Set<Cell> reach = Reach.flood(grid, Walker.PLAYER, first);
        int minX = reach.stream().mapToInt(Cell::x).min().orElseThrow(), maxX = reach.stream().mapToInt(Cell::x).max().orElseThrow();
        int minZ = reach.stream().mapToInt(Cell::z).min().orElseThrow(), maxZ = reach.stream().mapToInt(Cell::z).max().orElseThrow();
        assertTrue(maxX - minX + 1 >= 78 && maxX - minX + 1 <= 92, "x span " + (maxX - minX + 1));
        assertTrue(maxZ - minZ + 1 >= 78 && maxZ - minZ + 1 <= 92, "z span " + (maxZ - minZ + 1));
        // the corners of the box are rock, not island
        assertTrue(reach.stream().noneMatch(c -> (c.x() - minX) + (c.z() - minZ) < 12));
    }

    @Test
    void theCrashSitePutsRedWestAndBlueEastOnGlowingPads() {
        Plan plan = Designs.drawn("crash_site", new JsonObject());
        Grid grid = Grid.of(plan);
        int centre = plan.size().x() / 2;
        for (Cell pad : plan.teams().get("red").pads()) {
            assertTrue(pad.x() < centre - 25, "red pad " + pad);
            assertTrue(grid.emission(grid.idx(pad.x(), pad.y() - 1, pad.z())) > 0, "lit pad " + pad);
        }
        for (Cell pad : plan.teams().get("blue").pads()) {
            assertTrue(pad.x() > centre + 25, "blue pad " + pad);
            assertTrue(grid.emission(grid.idx(pad.x(), pad.y() - 1, pad.z())) > 0, "lit pad " + pad);
        }
        List<Cell> red = plan.teams().get("red").pads(), blue = plan.teams().get("blue").pads();
        for (int i = 0; i < red.size(); i++) {
            assertEquals(2 * centre - red.get(i).x(), blue.get(i).x(), "mirrored x of pad " + i);
            assertEquals(red.get(i).z(), blue.get(i).z());
        }
    }

    @Test
    void theCrashSiteHasHeightsHollowsCoverAndPatchyEarth() {
        Plan plan = Designs.build("crash_site");
        Grid grid = Grid.of(plan);
        int ground = 3;
        Cell start = plan.teams().get("red").pads().get(0);
        assertEquals(ground, start.y());
        Set<Cell> reach = Reach.flood(grid, Walker.PLAYER, start);
        int highest = reach.stream().mapToInt(Cell::y).max().orElseThrow();
        assertTrue(highest - ground >= 12, "the tail fin climbs " + (highest - ground));
        assertTrue(reach.stream().mapToInt(Cell::y).min().orElseThrow() <= ground - 2, "the crater dips");
        long roofHigh = reach.stream().filter(c -> c.y() >= ground + 6).count();
        assertTrue(roofHigh >= 60, "reachable cells at ground+6: " + roofHigh);
        Set<String> earth = new HashSet<>();
        for (Cell c : reach) {
            if (c.y() == ground) earth.add(grid.base(c.x(), c.y() - 1, c.z()));
        }
        earth.retainAll(Set.of("coarse_dirt", "podzol", "mud", "packed_mud", "rooted_dirt", "moss_block"));
        assertTrue(earth.size() >= 5, "earth kinds " + earth);
        long covered = reach.stream().filter(c -> c.y() == ground).filter(c -> {
            for (int dy = 2; dy <= 5; dy++) if (grid.isSolid(c.x(), c.y() + dy, c.z())) return true;
            return false;
        }).count();
        assertTrue(covered >= 150, "covered floor cells: " + covered);
    }

    // --- the lobby ----------------------------------------------------------------

    @Test
    void theLobbyIsASealedLitRoomWhoseEntryIsTheWorldSpawn() {
        Plan lobby = Designs.lobby();
        assertEquals(new Cell(25, 12, 25), lobby.size());
        assertEquals(new Cell(12, 2, 12), lobby.teams().get("red").entry());
        assertEquals(new Cell(0, 102, 0), Slots.spawnOf(lobby));
        assertNotNull(lobby.spectator());
        assertEquals(2, LobbyRoom.VERSION);
    }

    @Test
    void theLobbyBuildsEveryStationIntoItsWall() {
        Grid grid = Grid.of(Designs.lobby());
        for (LobbyStations.Station station : LobbyStations.ALL) {
            Cell sign = station.sign();
            String block = grid.block(sign.x(), sign.y(), sign.z());
            assertTrue(block.contains("dark_oak_wall_sign"), station.id() + " sign: " + block);
            assertTrue(block.contains("facing=" + station.facing()), station.id() + " faces " + station.facing() + ": " + block);
            if (station.button() != null) {
                String button = grid.block(station.button().x(), station.button().y(), station.button().z());
                assertTrue(button.contains("stone_button"), station.id() + " button: " + button);
            }
            if (station.backingBlock() != null) {
                Cell at = station.backingMin();
                assertEquals(station.backingBlock(), grid.block(at.x(), at.y(), at.z()));
            }
        }
    }
}
