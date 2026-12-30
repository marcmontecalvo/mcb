package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.redstone.purpose.Proof;
import com.vulpine.mcb.core.redstone.purpose.Scene;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Bodies find out whether the machines of a build do what they are for. */
class PurposeTrialsTest {
    private static final String LEVER = "minecraft:lever[face=floor,facing=north,powered=%s]", LAMP = "minecraft:redstone_lamp[lit=%s]", HOPPER = "minecraft:hopper[enabled=true,facing=down]",
            CHEST = "minecraft:chest[facing=north,type=single,waterlogged=false]";
    private static final Cell A = new Cell(0, 64, 0), LIT = new Cell(1, 64, 0), B = new Cell(20, 64, 0), DARK = new Cell(21, 64, 0), TOP = new Cell(40, 66, 0), LOW = new Cell(40, 64, 0);
    private final MemoryWorld world = new MemoryWorld();
    private final Map<Cell, String> plan = new LinkedHashMap<>();
    private final Map<Cell, Map<String, Integer>> chests = Map.of(TOP, new LinkedHashMap<>(), LOW, new LinkedHashMap<>(Map.of("minecraft:cobblestone", 9)));

    PurposeTrialsTest() {
        drawn(A, LEVER.formatted(false));
        drawn(LIT, LAMP.formatted(false));
        drawn(B, LEVER.formatted(true));
        drawn(DARK, LAMP.formatted(true));
        drawn(TOP, CHEST);
        drawn(TOP.offset(0, -1, 0), HOPPER);
        drawn(LOW, CHEST);
        drawn(new Cell(60, 64, 0), "minecraft:repeater[delay=1,facing=north,locked=false,powered=false]");
        drawn(new Cell(61, 64, 0), "minecraft:note_block[instrument=harp,note=0,powered=false]");
    }

    private void drawn(Cell c, String state) {
        plan.put(c, state);
        world.set(c, state);
    }

    /** The first lever lights its lamp, the wire of the second is cut, and what is put into the upper chest comes into the lower one. */
    private ScriptedBody body(String id) {
        ScriptedBody body = new ScriptedBody(id);
        body.inventory(new Inventory(Map.of("minecraft:cobblestone", 64), 30));
        body.onCall(call -> {
            Cell c = call.args().getFirst() instanceof Cell at ? at : null;
            if (call.op().equals("useBlock")) {
                boolean on = !"true".equals(BlockState.property(world.state(c), "powered"));
                world.set(c, LEVER.formatted(on));
                if (c.equals(A)) world.set(LIT, LAMP.formatted(on));
            }
            if (call.op().equals("container")) {
                @SuppressWarnings("unchecked")
                Map<String, Integer> items = (Map<String, Integer>) call.args().get(2);
                if (call.args().get(1) == Body.ContainerOp.DEPOSIT) items.forEach((item, n) -> chests.get(LOW).merge(item, n, Integer::sum));
                if (call.args().get(1) == Body.ContainerOp.WITHDRAW) items.forEach((item, n) -> chests.get(c).merge(item, -n, Integer::sum));
                call.handle().transfer(null, "", chests.get(c), items);
                return;
            }
            call.handle().done("");
        });
        return body;
    }

    private CheckCircuitsJob job(boolean slow) {
        return new CheckCircuitsJob("c", plan, world, 40).telling(Map.of()).proving(new Scene(world, (x, y, z, r) -> List.of(), (x, y, z, r) -> List.of()), slow, null);
    }

    private static Map<?, ?> row(CheckCircuitsJob job, String is, int x) {
        return ((List<?>) job.snapshot().get("purposes")).stream().map(r -> (Map<?, ?>) r).filter(r -> r.get("is").equals(is) && ((List<?>) r.get("at")).getFirst().equals(x)).findFirst().orElseThrow();
    }

    @Test
    void eachMachineIsToldWithWhetherItDoesItsJob() {
        CheckCircuitsJob job = job(false);
        job.join(body("b1"));
        job.join(body("b2"));
        for (int t = 0; t < 6_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(true, row(job, "lights", 0).get("works"));
        assertEquals(false, row(job, "lights", 20).get("works"));
        assertTrue(row(job, "lights", 20).get("saw").toString().contains("no lamp changes"));
        assertEquals(true, row(job, "item mover", 40).get("works"), row(job, "item mover", 40).toString());
        assertEquals(Map.of("minecraft:cobblestone", 9), chests.get(LOW)); // what was put in is taken out again
        assertNull(row(job, "unknown", 60).get("works"));
        assertEquals("nobody knows what it should do", row(job, "unknown", 60).get("saw"));
        assertEquals(LEVER.formatted(false), world.state(A));
        assertEquals(LEVER.formatted(true), world.state(B));
    }

    /** The sorters of the giant base (December 30): basalt stands before the left half of some chests, and the right half is free. */
    @Test
    void aDoubleChestIsOpenedByTheHalfOneGetsAt() {
        Cell free = LOW.offset(1, 0, 0);
        drawn(LOW, CHEST.replace("single", "left"));
        drawn(free, CHEST.replace("single", "right"));
        ScriptedBody body = new ScriptedBody("b1");
        body.inventory(new Inventory(Map.of("minecraft:cobblestone", 64), 30));
        body.onCall(call -> {
            Cell c = call.args().getFirst() instanceof Cell at ? at : null;
            if (!call.op().equals("container")) {
                call.handle().done("");
                return;
            }
            if (LOW.equals(c)) {
                call.handle().fail("unreachable", "basalt stands before it");
                return;
            }
            @SuppressWarnings("unchecked")
            Map<String, Integer> items = (Map<String, Integer>) call.args().get(2);
            if (call.args().get(1) == Body.ContainerOp.DEPOSIT) items.forEach((item, n) -> chests.get(LOW).merge(item, n, Integer::sum));
            if (call.args().get(1) == Body.ContainerOp.WITHDRAW) items.forEach((item, n) -> chests.get(LOW).merge(item, -n, Integer::sum));
            call.handle().transfer(null, "", chests.get(free.equals(c) ? LOW : TOP), items);
        });
        CheckCircuitsJob job = job(false);
        job.join(body);
        for (int t = 0; t < 6_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(true, row(job, "item mover", 40).get("works"), row(job, "item mover", 40).toString());
        assertEquals(Map.of("minecraft:cobblestone", 9), chests.get(LOW));
    }

    /** What is carried goes on through the pipes for a while: that comes last. */
    @Test
    void whatLeavesSomethingBehindComesLast() {
        plan.clear();
        drawn(TOP, CHEST);
        drawn(TOP.offset(0, -1, 0), HOPPER);
        drawn(LOW, CHEST);
        drawn(B.offset(80, 0, 0), LEVER.formatted(false));
        drawn(DARK.offset(80, 0, 0), LAMP.formatted(false));
        ScriptedBody body = body("b1");
        CheckCircuitsJob job = job(false);
        job.join(body);
        for (int t = 0; t < 6_000 && !job.status().terminal(); t++) job.tick(t);
        List<String> ops = body.calls().stream().map(c -> c.op()).filter(op -> op.equals("useBlock") || op.equals("container")).toList();
        assertEquals("useBlock", ops.getFirst(), ops.toString());
    }

    @Test
    void withoutBeingAskedNobodyTouchesAnything() {
        ScriptedBody body = body("b1");
        CheckCircuitsJob job = new CheckCircuitsJob("c", plan, world, 40).telling(Map.of());
        job.join(body);
        for (int t = 0; t < 1_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status());
        assertTrue(body.calls().isEmpty());
        assertEquals("not tried", row(job, "lights", 0).get("saw"));
    }

    @Test
    void whatNobodyGetsToIsNotCalledBroken() {
        ScriptedBody body = new ScriptedBody("b1");
        body.onCall(call -> call.handle().fail("unreachable", "no way there"));
        CheckCircuitsJob job = job(false);
        job.join(body);
        for (int t = 0; t < 3_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status());
        assertNull(row(job, "lights", 0).get("works"));
        assertTrue(row(job, "lights", 0).get("saw").toString().contains("unreachable"));
    }

    @Test
    void whatABodyThatLeavesHadBegunIsDoneByTheNext() {
        ScriptedBody first = new ScriptedBody("b1"), second = body("b2");
        CheckCircuitsJob job = job(false);
        job.join(first);
        for (int t = 0; t < 150; t++) job.tick(t);
        assertEquals("proving", job.snapshot().get("stage"));
        job.join(second);
        job.leave("b1");
        for (int t = 150; t < 6_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(true, row(job, "lights", 0).get("works"));
        CheckCircuitsJob stopped = job(false);
        stopped.join(first);
        for (int t = 0; t < 150; t++) stopped.tick(t);
        stopped.suspend("b1", "guard");
        stopped.tick(150);
        stopped.resume("b1");
        stopped.cancel("stop");
        assertEquals(JobStatus.CANCELLED, stopped.status());
    }

    @Test
    void whatARequestSaysIsRead() {
        assertTrue(CheckCircuitsJob.asks(Map.of("prove", true), "prove"));
        assertThrows(IllegalArgumentException.class, () -> CheckCircuitsJob.asks(Map.of("prove", "yes"), "prove"));
    }

    // ---- carts, potions and mobs: what a body does for them

    private static final Cell RAIL = new Cell(0, 65, 30), CHEST_AT = new Cell(0, 64, 31);
    private static final String CART = "minecraft:hopper_minecart";
    private final List<SlotItem> aboard = new ArrayList<>(List.of(new SlotItem(0, "minecraft:kelp", 3)));
    private boolean there = true;

    private static Fixture cart(List<SlotItem> load) {
        return new Fixture(CART, RAIL, null, null, 0, null, 0, Map.of(), load);
    }

    private final EntityView riders = new EntityView() {
        @Override
        public List<Entity> near(double x, double y, double z, double radius) {
            return List.of();
        }

        @Override
        public List<Fixture> fixtures(Cell c) {
            return there && c.equals(RAIL) ? List.of(cart(List.of())) : List.of();
        }
    };

    private Map<?, ?> tried(ScriptedBody body, Map<Cell, String> blocks, Map<Cell, CellData> data) {
        blocks.forEach(world::set);
        CheckCircuitsJob job = new CheckCircuitsJob("c", blocks, world, 5).telling(data).proving(new Scene(world, (x, y, z, r) -> List.of(), riders), false, null);
        job.join(body);
        for (int t = 0; t < 20_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status());
        return (Map<?, ?>) ((List<?>) job.snapshot().get("purposes")).getFirst();
    }

    /** A cart over a hopper over a chest; what is put into it comes into the chest. */
    private Map<?, ?> rides(ScriptedBody body) {
        Map<String, Integer> chest = new LinkedHashMap<>();
        body.onCall(call -> {
            if (call.op().equals("furnish")) {
                there = true;
                Fixture want = (Fixture) call.args().getFirst();
                for (SlotItem s : want.slots()) chest.merge(s.key(), s.count(), Integer::sum);
                call.handle().furnished(null, "", cart(aboard));
            } else if (call.op().equals("container")) call.handle().transfer(null, "", chest, Map.of());
            else call.handle().done("");
        });
        return tried(body, Map.of(RAIL, "minecraft:rail[shape=north_south,waterlogged=false]", RAIL.offset(0, -1, 0), "minecraft:hopper[enabled=true,facing=south]", CHEST_AT, CHEST),
            Map.of(RAIL, new CellData(List.of(), null, null, List.of(cart(List.of())))));
    }

    private static List<Object> calls(ScriptedBody body, String op, int arg) {
        return body.calls().stream().filter(c -> c.op().equals(op)).map(c -> c.args().get(arg)).toList();
    }

    @Test
    void aCartIsLoadedWhereItHasRoom() {
        ScriptedBody body = new ScriptedBody("b1").inventory(new Inventory(Map.of("minecraft:cobblestone", 64), 30));
        assertEquals(true, rides(body).get("works"));
        // first it looks inside, then it fills a slot where nothing is yet
        assertEquals(List.of(cart(List.of()), cart(List.of(new SlotItem(1, "minecraft:cobblestone", 4)))), calls(body, "furnish", 0));
    }

    @Test
    void aCartIsBroughtAlongWhereNoneIs() {
        there = false;
        ScriptedBody body = new ScriptedBody("b1").inventory(new Inventory(Map.of("minecraft:cobblestone", 64, CART, 1), 30));
        assertEquals(true, rides(body).get("works"));
        // it is put on once, then looked into, then loaded
        assertEquals(List.of(cart(List.of()), cart(List.of()), cart(List.of(new SlotItem(1, "minecraft:cobblestone", 4)))), calls(body, "furnish", 0));
        there = false;
        Map<?, ?> without = rides(new ScriptedBody("b2").inventory(new Inventory(Map.of("minecraft:cobblestone", 64), 30)));
        assertNull(without.get("works"));
        assertTrue(without.get("saw").toString().contains("nobody carries 1 " + CART), without.toString());
    }

    private static Inventory.Stack stack(int slot, String item, String data, int count) {
        return new Inventory.Stack(slot, item, count, null, List.of(), Map.of(), data, 0);
    }

    /** In survival a bottle of water has to be one, and a box with something in it is not put in for an empty one. */
    @Test
    void whatIsCarriedIsTheVeryThing() {
        String water = "{\"minecraft:potion_contents\":{\"potion\":\"minecraft:water\"}}", other = "{\"minecraft:potion_contents\":{\"potion\":\"minecraft:healing\"}}";
        Cell stand = new Cell(0, 65, 50);
        Map<Cell, String> brewer = Map.of(stand, "minecraft:brewing_stand[has_bottle_0=false,has_bottle_1=false,has_bottle_2=false]", stand.offset(0, 1, 0), HOPPER, stand.offset(0, -1, 0), HOPPER, stand.offset(0, -2, 0), CHEST);
        for (String data : List.of(water, other)) {
            ScriptedBody body = new ScriptedBody("b1").inventory(new Inventory(Map.of("minecraft:potion", 3, "minecraft:blaze_powder", 1, "minecraft:nether_wart", 1), 30, Map.of(),
                List.of(stack(0, "minecraft:potion", data, 3), stack(1, "minecraft:blaze_powder", "", 1), stack(2, "minecraft:nether_wart", "", 1))));
            body.onCall(call -> {
                if (call.op().equals("container")) call.handle().transfer(null, "", Map.of(), Map.of());
                else if (call.op().equals("fill")) call.handle().filled(null, "", List.of());
                else call.handle().done("");
            });
            Map<?, ?> told = tried(body, brewer, Map.of());
            assertEquals(data.equals(other), told.get("saw").toString().contains("nobody carries 3 minecraft:potion{"), told.toString());
        }
    }

    /** A hopper that is full: the body looks into it once for each try and does not go on for ever. */
    @Test
    void whatIsFullIsLeftAlone() {
        Cell top = new Cell(0, 66, 90), low = top.offset(0, -2, 0);
        ScriptedBody body = new ScriptedBody("b1").creative(true);
        List<SlotItem> full = new ArrayList<>();
        for (int i = 0; i < 27; i++) full.add(new SlotItem(i, "minecraft:kelp", 64));
        body.onCall(call -> {
            if (call.op().equals("fill")) call.handle().filled(null, "", full);
            else if (call.op().equals("container")) call.handle().transfer(null, "", Map.of(), Map.of());
            else call.handle().done("");
        });
        Map<?, ?> told = tried(body, Map.of(top, CHEST, top.offset(0, -1, 0), HOPPER, low, CHEST), Map.of());
        assertNull(told.get("works"));
        assertTrue(told.get("saw").toString().contains(Proof.NO_ROOM), told.toString());
        assertEquals(1, calls(body, "fill", 0).size());
    }

    /** Without a hopper at its side the bottles go into a stand by hand, each into the slot where it belongs. */
    @Test
    void aStandIsFilledSlotBySlot() {
        Cell stand = new Cell(0, 65, 50), low = stand.offset(0, -2, 0);
        ScriptedBody body = new ScriptedBody("b1").creative(true);
        Map<String, Integer> chest = new LinkedHashMap<>();
        body.onCall(call -> {
            if (call.op().equals("fill")) {
                call.handle().filled(null, "", List.of());
                if (call.args().getFirst().equals(stand.offset(0, 1, 0)) && !((List<?>) call.args().get(1)).isEmpty()) chest.put("minecraft:potion{\"minecraft:potion_contents\":{\"potion\":\"minecraft:awkward\"}}", 3);
            } else if (call.op().equals("container")) call.handle().transfer(null, "", chest, Map.of());
            else call.handle().done("");
        });
        Map<?, ?> told = tried(body, Map.of(stand, "minecraft:brewing_stand[has_bottle_0=false,has_bottle_1=false,has_bottle_2=false]", stand.offset(0, 1, 0), HOPPER, stand.offset(0, -1, 0), HOPPER, low, CHEST), Map.of());
        assertEquals("brewer", told.get("is"));
        assertEquals(true, told.get("works"), told.toString());
        List<Object> filled = calls(body, "fill", 1);
        String water = "minecraft:potion{\"minecraft:potion_contents\":{\"potion\":\"minecraft:water\"}}";
        assertTrue(filled.contains(List.of(new SlotItem(4, "minecraft:blaze_powder", 1))), filled.toString());
        assertTrue(filled.contains(List.of(new SlotItem(0, water, 1), new SlotItem(1, water, 1), new SlotItem(2, water, 1))), filled.toString());
    }

    /** A spawner makes nothing for a body that is far away, so one goes there and stays, and only then lets one in to tell why nothing came. */
    @Test
    void somebodyStaysNearASpawner() {
        Cell spawner = new Cell(0, 65, 90);
        ScriptedBody body = new ScriptedBody("b1").creative(true);
        body.onCall(call -> call.handle().done(""));
        Map<?, ?> told = tried(body, Map.of(spawner, "minecraft:spawner", spawner.offset(1, -1, 0), "minecraft:stone"), Map.of(spawner, new CellData(List.of(), null, null, List.of(), List.of(), "minecraft:husk")));
        assertEquals("makes husks", told.get("what"), told.toString());
        assertEquals("no husk stays there: the world may be peaceful", told.get("saw"));
        assertTrue(body.calls().getFirst().args().contains(Goal.near(spawner, 12)), body.calls().toString());
        assertEquals("hatch", body.calls().getLast().op());
    }

    @Test
    void mobsAreLetInWithTheirEggs() {
        Cell source = new Cell(0, 65, 70), fire = new Cell(1, 64, 70);
        ScriptedBody body = new ScriptedBody("b1").creative(true);
        Map<String, Integer> chest = new LinkedHashMap<>();
        body.onCall(call -> {
            if (call.op().equals("hatch")) chest.merge("minecraft:bone", 1, Integer::sum);
            if (call.op().equals("container")) call.handle().transfer(null, "", chest, Map.of());
            else call.handle().done("");
        });
        Map<?, ?> told = tried(body, Map.of(source, "minecraft:water[level=0]", source.offset(0, -1, 0), "minecraft:stone", fire, "minecraft:campfire[facing=north,lit=true,signal_fire=false,waterlogged=false]",
            fire.offset(0, 1, 0), "minecraft:water[level=1]", fire.offset(0, -1, 0), HOPPER, fire.offset(0, -2, 0), CHEST), Map.of(fire.offset(0, -2, 0), new CellData(List.of(new SlotItem(0, "minecraft:bone", 5)), null, null)));
        assertEquals("mob farm", told.get("is"), told.toString());
        assertEquals(true, told.get("works"), told.toString());
        assertEquals(6, body.calls().stream().filter(c -> c.op().equals("hatch") && c.args().equals(List.of(new Animal("minecraft:skeleton", source, null), source))).count(), body.calls().toString());
    }
}
