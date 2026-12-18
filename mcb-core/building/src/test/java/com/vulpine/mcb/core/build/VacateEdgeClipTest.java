package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import org.junit.jupiter.api.Test;

/**
 * A body that stands in the cell beside a block's cell with its box (0.6 wide) reaching over the edge blocks the block as
 * much as one standing in it: run 20261215T165017793225Z left two bodies in {@code waiting_for_body} because the one
 * that clipped the next fill cell stood in a cell of its own and never stepped off, and the game refused the block.
 */
class VacateEdgeClipTest {
    private static final String COBBLE = "minecraft:cobblestone";
    private static final Cell TARGET = new Cell(0, 65, 0), FEET = new Cell(0, 65, 1);
    /** In its own cell (feet at z=1) but 0.27 over the edge into the target's. */
    private static final Pose CLIPPING = new Pose(0.5, 65.0, 1.0283, 0, 0, true);

    /** Who stands where, the way the server reads it: {@code id} is null for a player that is no body of the job. */
    private record Occupant(String id, Pose pose) {}

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final List<ScriptedBody> bodies = new ArrayList<>();
    private final List<Occupant> humans = new ArrayList<>();
    private BuildJob job;
    private long tick;

    VacateEdgeClipTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
    }

    /** Minecraft's own test: the 0.6 x 1.8 box of a body meets the cell's box, edges touching not counting. */
    private BiPredicate<Cell, String> live() {
        return (c, except) -> {
            List<Occupant> all = new ArrayList<>(humans);
            for (ScriptedBody b : bodies) all.add(new Occupant(b.id(), b.pose()));
            return all.stream().anyMatch(o -> (except == null || !except.equals(o.id())) && meets(o.pose(), c));
        };
    }

    private static boolean meets(Pose p, Cell c) {
        return p.x() - 0.3 < c.x() + 1 && p.x() + 0.3 > c.x() && p.y() < c.y() + 1 && p.y() + 1.8 > c.y()
            && p.z() - 0.3 < c.z() + 1 && p.z() + 0.3 > c.z();
    }

    private void start(ScriptedBody... who) {
        bodies.addAll(List.of(who));
        BuildRig rig = new BuildRig(world, hub);
        BuildContext ctx = BuildContext.live(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(),
            ReachFixtures.blocks(), live(), BuildRig.DIMENSION, BuildRig.NOWHERE);
        job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(TARGET, COBBLE)), BuildOptions.defaults(), ctx);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(who));
    }

    private boolean placed() {
        return world.state(TARGET).equals(COBBLE);
    }

    private void run(int ticks) {
        for (int i = 0; i < ticks && !placed(); i++) {
            hub.tick(++tick);
            for (ScriptedBody b : bodies) Puppet.play(b, world);
        }
    }

    private static List<ScriptedBody.Call> walks(ScriptedBody b) {
        return b.calls().stream().filter(c -> c.op().equals("goTo")).toList();
    }

    @Test
    void aBodyOverTheEdgeOfTheTargetStepsClearAndTheBlockGoesIn() {
        ScriptedBody a = new ScriptedBody("a").pose(CLIPPING).inventory(Puppet.items(COBBLE, 1));
        start(a);
        run(60);
        assertTrue(placed(), "the block went in: " + a.calls() + " " + job.snapshot());
        assertFalse(walks(a).isEmpty(), "it stepped off the edge first: " + a.calls());
        assertFalse(meets(a.pose(), TARGET), "and stands clear of the cell: " + a.pose());
    }

    @Test
    void aBodyOverTheEdgeStepsClearOfTheCellAnotherBodyHoldsTheItemFor() {
        ScriptedBody clipper = new ScriptedBody("a").pose(CLIPPING);
        ScriptedBody carrier = new ScriptedBody("b").pose(Puppet.at(new Cell(4, 65, 6))).inventory(Puppet.items(COBBLE, 1));
        start(clipper, carrier);
        run(120);
        assertTrue(placed(), "the other body's block went in: " + clipper.calls() + carrier.calls() + job.snapshot());
        assertFalse(walks(clipper).isEmpty(), "the body that clipped the cell moved off it: " + clipper.calls());
        assertFalse(meets(clipper.pose(), TARGET), String.valueOf(clipper.pose()));
    }

    @Test
    void aBodyOnALonePillarCentresInItsCellWhenNowhereElseIsFree() {
        // blocks in the void: the target's footing, the body's own and the carrier's, a gap too wide to cross between them
        MemoryWorld pillars = new MemoryWorld();
        pillars.set(new Cell(0, 64, 0), "minecraft:stone");
        pillars.set(new Cell(0, 64, 1), "minecraft:stone");
        pillars.set(new Cell(0, 64, -4), "minecraft:stone");
        ScriptedBody a = new ScriptedBody("a").pose(CLIPPING); // nothing to place: only stepping aside is left for it
        ScriptedBody carrier = new ScriptedBody("b").pose(Puppet.at(new Cell(0, 65, -4))).inventory(Puppet.items(COBBLE, 1));
        BuildRig rig = new BuildRig(pillars, hub);
        bodies.add(a);
        bodies.add(carrier);
        BuildContext ctx = BuildContext.live(pillars, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(),
            ReachFixtures.blocks(), live(), BuildRig.DIMENSION, BuildRig.NOWHERE);
        BuildOptions bare = new BuildOptions(0, null, java.util.Set.of(), java.util.Set.of()); // no site to level in the void
        job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(TARGET, COBBLE)), bare, ctx);
        pillars.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(a, carrier));
        for (int i = 0; i < 60 && !pillars.state(TARGET).equals(COBBLE); i++) {
            hub.tick(++tick);
            Puppet.play(a, pillars);
            Puppet.play(carrier, pillars);
        }
        assertEquals(COBBLE, pillars.state(TARGET), a.calls() + " " + carrier.calls() + " " + job.snapshot());
        Object first = walks(a).getFirst().args().get(0);
        assertEquals(Goal.standOn(FEET), first, "it walked to the middle of the cell it stands in");
    }

    @Test
    void aBodyThatCentresItselfInItsOwnCellIsNoLongerInTheWay() {
        ScriptedBody a = new ScriptedBody("a").pose(Puppet.at(FEET)).inventory(Puppet.items(COBBLE, 1));
        start(a);
        run(30);
        assertTrue(placed(), a.calls().toString());
        assertTrue(walks(a).isEmpty(), "nothing to step off: " + a.calls());
    }

    @Test
    void aBodyIsInACellItsBoxReachesButNotOneItOnlyTouches() {
        ScriptedBody a = new ScriptedBody("a").pose(CLIPPING);
        ScriptedBody b = new ScriptedBody("b").pose(Puppet.at(new Cell(5, 65, 5)));
        start(a, b);
        Crew crew = job.crew();
        assertTrue(crew.bodyIn(TARGET, null), "its box is over the edge");
        assertFalse(crew.bodyIn(TARGET, "a"), "the body asking is moving off, its own box does not count");
        assertTrue(crew.bodyIn(TARGET, "b"), "the other body's box is still over it");
        assertTrue(crew.bodyIn(FEET, "b") && crew.bodyIn(FEET.offset(0, 1, 0), "b"), "feet and head cells");
        assertFalse(crew.bodyIn(new Cell(1, 65, 1), null), "the cell beside is clear");
        assertNotNull(crew);
    }

    @Test
    void aPlayerThatIsNoBodyOfTheJobBlocksTheCellWhoeverAsks() {
        ScriptedBody a = new ScriptedBody("a").pose(Puppet.at(new Cell(5, 65, 5)));
        start(a);
        humans.add(new Occupant(null, new Pose(0.5, 65, -0.1, 0, 0, true)));
        Crew crew = job.crew();
        assertTrue(crew.bodyIn(TARGET, null));
        assertTrue(crew.bodyIn(TARGET, "a"));
    }

    @Test
    void theBoxCellsAreTheCellsThatOverlapIt() {
        for (double x = -2.6; x <= 2.6; x += 0.1) {
            for (double y = 64.0; y <= 65.9; y += 0.3) {
                for (double z = -2.6; z <= 2.6; z += 0.1) {
                    Pose p = new Pose(x, y, z, 0, 0, true);
                    List<Cell> cells = Crew.bodyCells(p);
                    for (int cx = -5; cx <= 5; cx++) {
                        for (int cy = 62; cy <= 68; cy++) {
                            for (int cz = -5; cz <= 5; cz++) {
                                Cell c = new Cell(cx, cy, cz);
                                assertEquals(Crew.overlaps(p, c), cells.contains(c), p + " " + c);
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void aBodyInTheMiddleOfItsCellIsInOnlyItsFeetAndHead() {
        assertEquals(List.of(new Cell(3, 70, -4), new Cell(3, 71, -4)), Crew.bodyCells(Puppet.at(new Cell(3, 70, -4))));
    }

    @Test
    void theBoxTakesInEveryCellMinecraftWouldCountAndNoneItOnlyTouches() {
        // 0.3 off the middle puts the face exactly on the cell edge (touching); the margin counts it, as the game's float sums can
        assertTrue(Crew.overlaps(new Pose(0.3, 65, 0.5, 0, 0, true), new Cell(-1, 65, 0)));
        assertFalse(Crew.overlaps(new Pose(0.5, 65, 0.5, 0, 0, true), new Cell(-1, 65, 0)));
        assertFalse(Crew.overlaps(new Pose(0.5, 65, 0.5, 0, 0, true), new Cell(0, 65, 1)));
        assertTrue(Crew.overlaps(new Pose(0.5, 65, 0.5, 0, 0, true), new Cell(0, 66, 0)));
        assertFalse(Crew.overlaps(new Pose(0.5, 65, 0.5, 0, 0, true), new Cell(0, 67, 0)));
        assertFalse(Crew.overlaps(new Pose(0.5, 65, 0.5, 0, 0, true), new Cell(0, 64, 0)));
    }
}
