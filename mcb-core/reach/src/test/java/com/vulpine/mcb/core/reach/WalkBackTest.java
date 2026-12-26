package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The walks that end in a cell, for a stand the flood from the body did not get to. */
class WalkBackTest {
    private static final Cell HERE = new Cell(0, 64, 0);
    private static final String STONE = "minecraft:stone";
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
    private static final String DOOR = "minecraft:oak_door[facing=north,half=HALF,hinge=left,open=false,powered=false]";

    private static MemoryWorld field(int r) {
        return new MemoryWorld().fill(new Box(new Cell(-r, 63, -r), new Cell(r, 63, r)), STONE);
    }

    private static WalkBack back(MemoryWorld w, int forward, int limit, Cell... stands) {
        var world = ReachFixtures.world(w);
        return WalkBack.meet(world, WalkFlood.from(world, HERE, 3, forward), List.of(stands), 3, limit);
    }

    @Test
    void aStandBeyondTheFloodIsMetByTheWaysThatEndInIt() {
        Cell far = new Cell(20, 64, 0);
        var met = back(field(30), 100, 2500, far);
        assertEquals(far, met.stand());
        assertTrue(met.cost() >= 20 && met.cost() <= 24, "about the walk's twenty steps: " + met.cost());
    }

    @Test
    void theNearestStandIsTheOneMet() {
        Cell near = new Cell(0, 64, 15);
        assertEquals(near, back(field(30), 100, 2500, new Cell(-28, 64, 0), near).stand());
    }

    @Test
    void aPlatformNoWalkGoesUpToIsKnownToBeOutOfReach() {
        var w = field(30).fill(new Box(new Cell(5, 70, 5), new Cell(8, 70, 8)), STONE);
        var none = back(w, 100, 2500, new Cell(6, 71, 6));
        assertNull(none.stand());
        assertEquals(-1, none.cost());
        assertFalse(none.limited());
    }

    @Test
    void waysBackThatNeverEndSayNothing() {
        var cut = back(field(60), 60, 50, new Cell(50, 64, 50));
        assertNull(cut.stand());
        assertTrue(cut.limited());
    }

    @Test
    void aStandTheFloodKnowsIsMetAtItsOwnCost() {
        assertEquals(3, back(field(30), 2500, 2500, new Cell(3, 64, 0)).cost());
    }

    /** Over rough ground with drops, steps, doors and scaffolding the two floods agree about what can be walked to. */
    @Test
    void theWaysBackAreTheWaysForthTurnedRound() {
        var random = new Random(7);
        for (int trial = 0; trial < 30; trial++) {
            var world = ReachFixtures.world(rough(random));
            Cell from = new Cell(0, 61, 0);
            while (!world.standable(from)) from = from.offset(0, 1, 0);
            var all = WalkFlood.from(world, from, 3, 100_000);
            var start = WalkFlood.from(world, from, 3, 1);
            var wrong = new ArrayList<String>();
            for (int x = -6; x <= 6; x++) {
                for (int z = -6; z <= 6; z++) {
                    for (int y = 61; y <= 72; y++) {
                        Cell c = new Cell(x, y, z);
                        if (!WalkFlood.passable(world, c)) continue;
                        int back = WalkBack.meet(world, start, List.of(c), 3, 100_000).cost();
                        if (back != all.cost(c)) wrong.add(c.text() + " forth=" + all.cost(c) + " back=" + back);
                    }
                }
            }
            assertEquals(List.of(), wrong, "trial " + trial);
        }
    }

    private static MemoryWorld rough(Random random) {
        var w = field(0).fill(new Box(new Cell(-6, 60, -6), new Cell(6, 60, 6)), STONE);
        w.set(new Cell(0, 63, 0), "minecraft:air");
        for (int x = -6; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                int top = 60 + (random.nextInt(4) == 0 ? random.nextInt(7) : random.nextInt(2));
                for (int y = 61; y <= top; y++) w.set(new Cell(x, y, z), STONE);
                int what = random.nextInt(12);
                if (what == 0) for (int k = 1; k <= 1 + random.nextInt(5); k++) w.set(new Cell(x, top + k, z), SCAFFOLD);
                if (what == 1) {
                    w.set(new Cell(x, top + 1, z), DOOR.replace("HALF", "lower"));
                    w.set(new Cell(x, top + 2, z), DOOR.replace("HALF", "upper"));
                }
            }
        }
        return w;
    }

    /** Honey takes the jump: a body in a hollow of it stays there, and both searches say so. */
    @Test
    void nobodyGetsUpABlockFromHoney() {
        for (String floor : List.of("minecraft:honey_block", "minecraft:slime_block")) {
            var w = field(8);
            w.set(HERE.offset(0, -1, 0), floor);
            for (Cell round : List.of(new Cell(1, 64, 0), new Cell(-1, 64, 0), new Cell(0, 64, 1), new Cell(0, 64, -1))) w.set(round, STONE);
            var world = ReachFixtures.world(w);
            Cell inIt = floor.contains("honey") ? HERE.offset(0, -1, 0) : HERE, out = new Cell(1, 65, 0);
            boolean gets = !floor.contains("honey");
            assertEquals(gets, WalkFlood.from(world, inIt, 3, 2500).cost(out) >= 0, floor);
            assertEquals(gets, WalkBack.before(world, List.of(out), 3, 2500).contains(inIt), floor);
        }
    }
}
