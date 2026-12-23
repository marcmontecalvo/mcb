package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What wakes a body that has nothing to do, and what one that can do nothing more does with its load. */
class WaitingBodyTest {
    private static final String PLANKS = "minecraft:oak_planks", STONE = "minecraft:stone";
    private static final Cell CELL = new Cell(0, 65, 0), CHEST = new Cell(2, 65, 0);

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final BuildRig rig = new BuildRig(world, hub);
    private long tick;

    /** A body whose every edit is refused on the tick it is made, as the real one's are. */
    private record Refusing(ScriptedBody real, List<String> done) implements Body {
        @Override public String id() { return real.id(); }
        @Override public Pose pose() { return real.pose(); }
        @Override public boolean inWater() { return real.inWater(); }
        @Override public Inventory inventory() { return real.inventory(); }
        @Override public Vitals vitals() { return real.vitals(); }
        @Override public boolean busy() { return real.busy(); }
        @Override public Action goTo(Goal goal, WalkRules rules) { return real.goTo(goal, rules); }
        @Override public Action breakBlock(Cell c, String tool) { return refuse(); }
        @Override public Action placeBlock(Cell c, String state) { return refuse(); }
        @Override public Action useBlock(Cell c, String item) { return refuse(); }
        @Override public Action craft(String recipe, int times, Cell table) { return real.craft(recipe, times, table); }
        @Override public Action furnace(Cell c, FurnaceOrder order) { return real.furnace(c, order); }
        @Override public Action equip(String item) { return real.equip(item); }
        @Override public Action eat(String item) { return real.eat(item); }
        @Override public Action drink(String potion) { return real.drink(potion); }
        @Override public Action throwPotion(String potion, String item, com.vulpine.mcb.core.body.ThrowAt target) { return real.throwPotion(potion, item, target); }
        @Override public Action escape(com.vulpine.mcb.core.body.EscapeOrder order) { return real.escape(order); }
        @Override public Action wear() { return real.wear(); }
        @Override public Action fight(FightOrder order) { return real.fight(order); }
        @Override public Action useEntity(String entity, String item) { return real.useEntity(entity, item); }
        @Override public Action drop(Map<String, Integer> items, Cell toward) { return real.drop(items, toward); }
        @Override public void cancel() { real.cancel(); }

        @Override
        public Action container(Cell c, ContainerOp op, Map<String, Integer> items) {
            done.add(op + " " + items);
            real.inventory(Inventory.empty(36));
            ActionHandle h = new ActionHandle();
            h.done("", items);
            return h;
        }

        private static Action refuse() {
            return ActionHandle.failed("no_line_of_sight", "");
        }
    }

    private BuildJob start(Body body) {
        BuildJob job = rig.job(BuildRig.template(Map.of(CELL, PLANKS)), BuildOptions.defaults());
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(body));
        return job;
    }

    private void step() {
        hub.tick(++tick);
    }

    private static long calls(ScriptedBody b, String op) {
        return b.calls().stream().filter(c -> c.op().equals(op)).count();
    }

    @Test
    void aBodyTheStallRuleStopsOnAnEditPutsItsLoadAwayBeforeItLeaves() {
        world.fill(Box.of(new Cell(-1, 64, -1), new Cell(2, 64, 1)), STONE);
        world.set(CHEST, "minecraft:chest");
        rig.ledger.addContainer(CHEST);
        rig.ledger.observe(CHEST, Map.of(), 0, "earlier");
        ScriptedBody real = new ScriptedBody("a").pose(Puppet.at(new Cell(1, 65, 0))).inventory(Puppet.items(PLANKS, 4));
        Refusing a = new Refusing(real, new java.util.ArrayList<>());
        BuildJob job = start(a);
        for (int i = 0; i < 12000 && hub.jobOf("a").isPresent(); i++) {
            step();
            // it gets nowhere either: every walk ends where it began, though the chest is at hand from there
            if (real.calls().isEmpty() || real.last().status() != Action.Status.RUNNING) continue;
            if (real.calls().getLast().args().getFirst() instanceof Goal.StandOn) real.last().fail("unreachable", "");
            else real.last().done("");
        }
        assertEquals(JobStatus.FAILED, job.status(), String.valueOf(job.snapshot()));
        assertEquals("stalled", job.snapshot().get("stop"));
        assertEquals(List.of("DEPOSIT {" + PLANKS + "=4}"), a.done());
    }

    @Test
    void aBodyThatCouldNotReachTheChestIsWokenByAChangeInTheStores() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), STONE);
        Cell far = new Cell(12, 65, 12);
        world.set(far, "minecraft:chest");
        rig.ledger.addContainer(far);
        rig.ledger.observe(far, Map.of(PLANKS, 1), 0, "earlier");
        ScriptedBody a = new ScriptedBody("a").pose(Puppet.at(new Cell(-4, 65, 0))).inventory(Inventory.empty(36));
        start(a);
        step();
        assertEquals(1, calls(a, "goTo"), a.calls().toString());
        a.last().fail("unreachable", "");
        for (int i = 0; i < 10; i++) step();
        assertEquals(1, calls(a, "goTo"), "nothing changed: it is not tried again and again");
        rig.ledger.observe(far, Map.of(PLANKS, 2), tick, "other"); // another body got there
        step();
        assertEquals(2, calls(a, "goTo"), a.calls().toString());
    }

    @Test
    void aBodyWaitingForStockSetsOutOnTheTickItArrives() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), STONE);
        Cell far = new Cell(12, 65, 12);
        world.set(far, "minecraft:chest");
        rig.ledger.addContainer(far);
        rig.ledger.observe(far, Map.of(), 1, "other"); // as the job begins: an older memory would send it to look at once
        ScriptedBody a = new ScriptedBody("a").pose(Puppet.at(new Cell(-4, 65, 0))).inventory(Inventory.empty(36));
        start(a);
        for (int i = 0; i < 5; i++) step();
        assertEquals(0, calls(a, "goTo"), a.calls().toString());
        rig.ledger.observe(far, Map.of(PLANKS, 2), tick, "other");
        step();
        assertEquals(1, calls(a, "goTo"), a.calls().toString());
    }

    @Test
    void aBodyWaitingForAHeldCellTakesItOnTheTickItIsLetGo() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), STONE);
        ScriptedBody a = new ScriptedBody("a").pose(Puppet.at(new Cell(0, 65, 2))).inventory(Puppet.items(PLANKS, 4));
        assertTrue(rig.claims.claim(ClaimKey.cell(CELL), "other-job", 0, 10_000));
        start(a);
        for (int i = 0; i < 5; i++) step();
        assertEquals(0, calls(a, "placeBlock"), a.calls().toString());
        assertFalse(rig.claims.claim(ClaimKey.cell(CELL), "a", tick));
        rig.claims.release(ClaimKey.cell(CELL), "other-job");
        step();
        assertEquals(1, calls(a, "placeBlock"), a.calls().toString());
    }
}
