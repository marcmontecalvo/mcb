package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Spots asked for in live runs that answered {@code no_spot} (worlds cut from the runs' checkpoints,
 * see golden/README.md). Each asks the same goal the walk got, from where the body stood.
 */
class GoldenRunSpotsTest {
    private static final String SIGN_NORTH = "minecraft:oak_wall_sign[facing=north,waterlogged=false]";
    private static final String SIGN_WEST = "minecraft:oak_wall_sign[facing=west,waterlogged=false]";
    private static final String CHAIN = "minecraft:iron_chain[axis=y,waterlogged=false]";

    private static MemoryWorld load(String file) {
        JsonArray cells = Golden.files().json(file).getAsJsonObject().getAsJsonArray("cells");
        var world = new MemoryWorld();
        for (var row : cells) {
            var r = row.getAsJsonArray();
            world.set(new Cell(r.get(0).getAsInt(), r.get(1).getAsInt(), r.get(2).getAsInt()), r.get(3).getAsString());
        }
        return world;
    }

    private static List<Spot> spots(MemoryWorld w, Goal goal, Cell from) {
        return new Spots(ReachFixtures.world(w)).find(SpotRequest.of((Goal.Reach) goal, from));
    }

    private static List<Spot> place(MemoryWorld w, Cell target, String state, Cell from) {
        return spots(w, Goal.reachToPlace(target, state), from);
    }

    /** The details-phase world with {@code target} (a sign a run did place later) cleared again. */
    private static MemoryWorld details(Cell target) {
        return load("reach/house_details_final.json.gz").set(target, "minecraft:air");
    }

    @Test
    void aWallSignOnTheBedFootHasAStandingSpot() {
        // run 20261130T133257608468Z: six goto no_spot; the bed's collision is 9/16 high, not a full face
        var w = details(new Cell(-12, 69, 64));
        assertTrue(w.state(new Cell(-12, 69, 65)).contains("red_bed"));
        for (Cell from : List.of(new Cell(-9, 69, 61), new Cell(-13, 69, 65), new Cell(-14, 69, 65), new Cell(-5, 65, 65))) {
            var spots = place(w, new Cell(-12, 69, 64), SIGN_NORTH, from);
            assertFalse(spots.isEmpty(), "from " + from);
            assertTrue(spots.stream().anyMatch(s -> s.walk() >= 0), "a walkable one from " + from);
        }
    }

    @Test
    void aWallSignHangsOnABedNextToTheOneAlreadyPlaced() {
        // facing west it hangs on the foot at x+1
        var w = details(new Cell(-13, 69, 65));
        assertFalse(place(w, new Cell(-13, 69, 65), SIGN_WEST, new Cell(-17, 69, 61)).isEmpty());
        assertFalse(place(w, new Cell(-13, 69, 65), SIGN_WEST, new Cell(-10, 69, 62)).isEmpty());
    }

    @Test
    void aSignStillNeedsASolidBlockBehindIt() {
        var w = details(new Cell(-12, 69, 64));
        w.set(new Cell(-12, 69, 65), "minecraft:air");
        assertTrue(place(w, new Cell(-12, 69, 64), SIGN_NORTH, new Cell(-9, 69, 61)).isEmpty());
        // a carpet is under the legacy solid size
        w.set(new Cell(-12, 69, 65), "minecraft:red_carpet");
        assertTrue(place(w, new Cell(-12, 69, 64), SIGN_NORTH, new Cell(-9, 69, 61)).isEmpty());
        // a bottom slab is not
        w.set(new Cell(-12, 69, 65), "minecraft:oak_slab[type=bottom,waterlogged=false]");
        assertFalse(place(w, new Cell(-12, 69, 64), SIGN_NORTH, new Cell(-9, 69, 61)).isEmpty());
    }

    @Test
    void aLeftoverScaffoldCanBeBrokenFromTheFloor() {
        // run 20261130T133257608468Z tick 796: break (-8,69,61), the scaffold the structure phase left, from (-11.4,69,63.4)
        var w = load("reach/house_details_t0796.json.gz");
        assertTrue(w.state(new Cell(-8, 69, 61)).contains("scaffolding"));
        assertFalse(spots(w, Goal.reachToBreak(new Cell(-8, 69, 61)), new Cell(-12, 69, 63)).isEmpty());
    }

    /**
     * Run 20261130T133257608468Z tick 4856: the iron chain at (-6,75,63), under the planks of the gable, answered no_spot
     * while this world gives four stands. All four are on two scaffolding columns in the air outside the gable: their feet
     * were already gone, and the replay that made this world leaves out scaffolding that collapses. In the game they had
     * fallen, so no_spot was right: the job has to put up scaffolding of its own (HardCellsTest).
     */
    @Test
    void theOnlyStandsOfTheGableChainAreOnScaffoldingThatHadFallen() {
        var w = load("reach/house_details_t4856.json.gz");
        Cell target = new Cell(-6, 75, 63), from = new Cell(-8, 69, 61);
        var spots = place(w, target, CHAIN, from);
        assertFalse(spots.isEmpty());
        for (int z : new int[] {60, 66}) {
            int top = 72, y = top;
            while (scaffold(w, new Cell(-5, y, z))) w.set(new Cell(-5, y--, z), "minecraft:air");
            assertTrue(y < top, "a column stood there in the replay");
            assertTrue(w.state(new Cell(-5, y, z)).equals("minecraft:air"), "nothing carried it: " + w.state(new Cell(-5, y, z)));
        }
        assertTrue(place(w, target, CHAIN, from).isEmpty());
    }

    private static boolean scaffold(MemoryWorld w, Cell c) {
        return w.state(c).startsWith("minecraft:scaffolding");
    }

    @Test
    void aBreakOfACellThatIsAlreadyAirRefusesEveryCellAsNothingToBreak() {
        // tick 796: breaking (-8,69,60) at tick 794 made the scaffold at (-8,69,61) fall; the cell was air when the walk asked
        var w = load("reach/house_details_t0796.json.gz").set(new Cell(-8, 69, 61), "minecraft:air");
        var request = SpotRequest.of((Goal.Reach) Goal.reachToBreak(new Cell(-8, 69, 61)), new Cell(-12, 69, 63));
        var spots = new Spots(ReachFixtures.world(w));
        assertTrue(spots.find(request).isEmpty());
        var why = spots.refusals(request);
        assertTrue(why.getOrDefault("nothing_to_break", 0) > 0, why.toString());
        assertTrue(why.keySet().stream().allMatch(k -> k.equals("nothing_to_break") || k.equals("unstandable")), why.toString());
    }

    @Test
    void stairsOutOnTheWallNeedATowerAndReachSaysWhy() {
        // run 20261130T132046947761Z ticks 8995, 9085, 10429: the only block to click is the plank inside, seen from
        // nowhere a body can stand; the placing is a scaffold job (ScaffoldSpots), no_spot is the right answer
        var a = load("reach/house_structure_0827.json.gz");
        var goal = (Goal.Reach) Goal.reachToPlace(new Cell(-21, 70, 67), "minecraft:birch_stairs[facing=south,half=top,shape=straight,waterlogged=false]");
        var request = SpotRequest.of(goal, new Cell(-19, 65, 65));
        var spots = new Spots(ReachFixtures.world(a));
        assertTrue(spots.find(request).isEmpty());
        var why = spots.refusals(request);
        assertTrue(why.keySet().stream().allMatch(k -> k.equals("no_line_of_sight") || k.equals("out_of_reach") || k.equals("unstandable")), why.toString());
        assertTrue(why.getOrDefault("no_line_of_sight", 0) > 0, why.toString());
    }

    @Test
    void refusalsOfAGoalThatHasSpotsListOnlyTheCellsAroundIt() {
        var w = details(new Cell(-12, 69, 64));
        var spots = new Spots(ReachFixtures.world(w));
        var request = SpotRequest.of((Goal.Reach) Goal.reachToPlace(new Cell(-12, 69, 64), SIGN_NORTH, java.util.Set.of(new Cell(-12, 69, 63))), new Cell(-9, 69, 61))
            .occupied(java.util.Set.of(new Cell(-11, 69, 63)));
        var why = spots.refusals(request);
        assertTrue(why.containsKey("avoided") && why.containsKey("occupied") && why.containsKey("unstandable"), why.toString());
        assertFalse(spots.find(request).isEmpty());
    }
}
