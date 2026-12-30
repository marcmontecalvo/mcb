package com.vulpine.mcb.core.redstone.purpose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Trying a machine out: what it takes to say that it works, that it does not, and that nobody can tell. The machines are played here; the real ones are in the GameTests. */
class ProofsTest {
    private static final String STONE = "minecraft:stone", AIR = "minecraft:air", LEVER = "minecraft:lever[face=wall,facing=north,powered=%s]",
            CHEST = "minecraft:chest[facing=north,type=single,waterlogged=false]", HOPPER = "minecraft:hopper[enabled=true,facing=down]", COAL = "minecraft:coal", IRON = "minecraft:iron_ingot",
            RAW = "minecraft:raw_iron", PEBBLE = "minecraft:cobblestone";
    private static final Cell A = new Cell(0, 70, 0), B = new Cell(1, 70, 0), C = new Cell(2, 70, 0), TOP = new Cell(5, 70, 5), LOW = new Cell(5, 66, 5), FILTER = new Cell(5, 68, 5);

    private final MemoryWorld world = new MemoryWorld();
    private final Map<Cell, Map<String, Integer>> chests = new HashMap<>();
    private final List<Drop> lying = new ArrayList<>();
    /** What a switch does beside turning. */
    private Consumer<Cell> used = c -> { };
    private Runnable each = () -> { };
    private Set<Cell> closed = Set.of();
    private int tick;

    private Proof run(Proof proof) {
        for (tick = 0; tick < 100_000 && !proof.over(); tick++) {
            for (Proof.Turn turn = proof.turn(); turn != null; turn = proof.turn()) act(proof, turn);
            each.run();
            proof.tick();
        }
        assertTrue(proof.over());
        return proof;
    }

    private void act(Proof proof, Proof.Turn turn) {
        Cell c = turn.cell();
        if (closed.contains(c)) {
            proof.failed("unreachable");
            return;
        }
        if (turn.act() == Proof.Act.HATCH) {
            proof.done(List.of());
            return;
        }
        if (turn.act() == Proof.Act.USE) {
            String is = world.state(c);
            if (is.startsWith("minecraft:lever")) world.set(c, LEVER.formatted(!on(c)));
            used.accept(c);
            proof.done(List.of());
            return;
        }
        Map<String, Integer> in = chests.computeIfAbsent(c, k -> new HashMap<>());
        if (turn.act() == Proof.Act.PUT) turn.items().forEach((item, n) -> in.merge(item, n, Integer::sum));
        if (turn.act() == Proof.Act.TAKE) turn.items().forEach((item, n) -> in.merge(item, -n, Integer::sum));
        in.values().removeIf(n -> n <= 0);
        List<SlotItem> inside = new ArrayList<>();
        in.forEach((item, n) -> inside.add(new SlotItem(inside.size(), item, n)));
        proof.done(inside);
    }

    private boolean on(Cell c) {
        return "true".equals(BlockState.property(world.state(c), "powered"));
    }

    private static void is(Proof.Verdict verdict, String says, Proof proof) {
        assertEquals(verdict, proof.verdict(), proof.saw());
        assertTrue(proof.saw().contains(says), proof.saw());
    }

    // ---- doors

    /** A wall across x 0 to 6 and y 64 to 69 at z 0, with an opening of 3 by 3, and nothing round it. */
    private Box wall() {
        Box box = Box.of(new Cell(-1, 63, -3), new Cell(7, 70, 3));
        for (Cell c : box) world.set(c, c.y() == 63 || c.z() == 0 && c.y() < 70 ? STONE : AIR);
        world.set(A, LEVER.formatted(false));
        world.set(B, LEVER.formatted(false));
        world.set(C, LEVER.formatted(false));
        shut(false, 3, 3);
        return box;
    }

    private void shut(boolean shut, int wide, int high) {
        for (int x = 0; x < wide; x++) for (int y = 0; y < high; y++) world.set(new Cell(2 + x, 64 + y, 0), shut ? STONE : AIR);
    }

    private Proof door(Box box, Cell... switches) {
        return run(new DoorProof(world, List.of(switches), box));
    }

    @Test
    void aDoorThatOpensAndShutsWorks() {
        Box box = wall();
        used = c -> shut(on(A), 3, 3);
        is(Proof.Verdict.WORKS, "its switch opens and shuts a doorway 3 wide and 3 high", door(box, A));
        used = c -> shut(on(A) != on(B), 3, 3);
        is(Proof.Verdict.WORKS, "each of its 2 switches", door(box, A, B));
    }

    @Test
    void oneThatLeavesAHoleOrStaysShutDoesNot() {
        Box box = wall();
        used = c -> {
            shut(on(A), 3, 3);
            world.set(new Cell(3, 65, 0), AIR);
        };
        is(Proof.Verdict.FAILS, "does not shut all the way: 1 of 9 stay open", door(box, A));
        box = wall();
        used = c -> shut(on(A), 3, 2);
        is(Proof.Verdict.FAILS, "3 beside it stay open", door(box, A));
        box = wall();
        used = c -> {
            shut(on(A), 3, 3);
            if (!on(A)) world.set(new Cell(3, 65, 0), STONE);
        };
        is(Proof.Verdict.FAILS, "does not open all the way: 8 of 9 are clear", door(box, A));
        box = wall();
        shut(true, 3, 3);
        used = c -> shut(false, 3, 3);
        is(Proof.Verdict.FAILS, "does not shut again", door(box, A));
    }

    @Test
    void aButtonOpensItForAWhile() {
        Box box = wall();
        shut(true, 3, 3);
        world.set(A, "minecraft:stone_button[face=wall,facing=north,powered=false]");
        int[] until = {-1};
        used = c -> until[0] = tick + 30;
        each = () -> shut(tick >= until[0], 3, 3);
        is(Proof.Verdict.WORKS, "its switch opens and shuts", door(box, A));
    }

    @Test
    void aSwitchThatDoesNothingIsNamed() {
        Box box = wall();
        used = c -> shut(on(A), 3, 3);
        is(Proof.Verdict.FAILS, "nothing opens with the one at " + B.text(), door(box, A, B));
        used = c -> { };
        is(Proof.Verdict.FAILS, "nothing moves", door(box, A));
        // something moves inside the wall: that is no way through
        used = c -> world.set(new Cell(6, 65, 0), on(A) ? AIR : STONE);
        world.set(new Cell(6, 65, 1), STONE);
        is(Proof.Verdict.UNSURE, "no way opens or shuts", door(box, A));
    }

    @Test
    void aLockIsOpenedByItsCode() {
        Box box = wall();
        shut(true, 3, 3);
        used = c -> shut(!(on(A) && !on(B) && on(C)), 3, 3);
        is(Proof.Verdict.WORKS, "the levers at " + A.text() + " and " + C.text() + " are used and the other 1", door(box, A, B, C));
        assertTrue(!on(A) && !on(B) && !on(C));
        used = c -> { };
        is(Proof.Verdict.FAILS, "nothing moves", door(box, A, B, C));
    }

    @Test
    void aHatchIsAWayToo() {
        Box box = Box.of(new Cell(-3, 63, -3), new Cell(3, 73, 3));
        for (Cell c : box) world.set(c, c.y() == 68 ? STONE : AIR);
        world.set(A, LEVER.formatted(false));
        used = c -> world.set(new Cell(1, 68, 1), on(A) ? AIR : STONE);
        is(Proof.Verdict.WORKS, "a hatch 1 by 1", door(box, A));
    }

    // ---- lights, and what a dispenser hands out

    @Test
    void lampsThatStayDarkAreCounted() {
        List<Cell> lamps = List.of(TOP, LOW);
        world.set(A, LEVER.formatted(false));
        lamps.forEach(lamp -> world.set(lamp, "minecraft:redstone_lamp[lit=false]"));
        used = c -> world.set(TOP, "minecraft:redstone_lamp[lit=" + on(A) + "]");
        is(Proof.Verdict.FAILS, "1 of 2 lamps never change, such as the one at " + LOW.text(), run(new LightsProof(world, List.of(A), lamps)));
        used = c -> lamps.forEach(lamp -> world.set(lamp, "minecraft:redstone_lamp[lit=" + on(A) + "]"));
        is(Proof.Verdict.WORKS, "all 2 lamps go on and off", run(new LightsProof(world, List.of(A), lamps)));
        world.set(B, LEVER.formatted(false));
        is(Proof.Verdict.FAILS, "nothing changes with the switch at " + B.text(), run(new LightsProof(world, List.of(A, B), List.of(TOP))));
    }

    /** Each lamp also gets the power of its neighbour's lever, so that none goes out by its own. */
    @Test
    void lampsSideBySideAreSwitchedTogether() {
        world.set(A, LEVER.formatted(true));
        world.set(B, LEVER.formatted(true));
        used = c -> {
            world.set(TOP, "minecraft:redstone_lamp[lit=" + (on(A) || on(B)) + "]");
            world.set(LOW, "minecraft:redstone_lamp[lit=" + on(c) + "]");
        };
        used.accept(A);
        is(Proof.Verdict.WORKS, "all 2 lamps", run(new LightsProof(world, List.of(A, B), List.of(TOP, LOW))));
        assertTrue(on(A) && on(B));
    }

    /** The rows of lamps in the giant base's roof: one lever is enough for a lamp, so that none changes anything while the next one is on. */
    @Test
    void aSwitchThatDoesTheSameAsAnotherIsTriedWithTheOtherOff() {
        world.set(A, LEVER.formatted(true));
        world.set(B, LEVER.formatted(true));
        world.set(TOP, "minecraft:redstone_lamp[lit=true]");
        used = c -> world.set(TOP, "minecraft:redstone_lamp[lit=" + (on(A) || on(B)) + "]");
        is(Proof.Verdict.WORKS, "its lamp goes on and off", run(new LightsProof(world, List.of(A, B), List.of(TOP))));
        assertTrue(on(A) && on(B));
        used = c -> world.set(TOP, "minecraft:redstone_lamp[lit=" + on(A) + "]");
        is(Proof.Verdict.FAILS, "nothing changes with the switch at " + B.text(), run(new LightsProof(world, List.of(A, B), List.of(TOP))));
        assertTrue(on(A) && on(B));
    }

    @Test
    void aBulbIsTurnedBack() {
        world.set(A, LEVER.formatted(false));
        world.set(TOP, "minecraft:copper_bulb[lit=true,powered=false]");
        used = c -> {
            if (on(A)) world.set(TOP, "minecraft:copper_bulb[lit=" + !"true".equals(BlockState.property(world.state(TOP), "lit")) + ",powered=true]");
        };
        is(Proof.Verdict.WORKS, "its lamp goes on and off", run(new LightsProof(world, List.of(A), List.of(TOP))));
        assertEquals("true", BlockState.property(world.state(TOP), "lit"));
    }

    @Test
    void aDispenserHandsOut() {
        world.set(A, LEVER.formatted(false));
        chests.put(TOP, new HashMap<>(Map.of("minecraft:bread", 5)));
        used = c -> {
            if (on(A)) chests.get(TOP).merge("minecraft:bread", -1, Integer::sum);
        };
        is(Proof.Verdict.WORKS, "it hands out 1 bread", run(new HandOutProof(world, List.of(A), TOP)));
        used = c -> { };
        is(Proof.Verdict.FAILS, "nothing comes out", run(new HandOutProof(world, List.of(A), TOP)));
        chests.clear();
        is(Proof.Verdict.UNSURE, "there is nothing in it", run(new HandOutProof(world, List.of(A), TOP)));
    }

    @Test
    void aSwitchThatIsGoneIsBroken() {
        chests.put(TOP, new HashMap<>(Map.of("minecraft:bread", 1)));
        closed = Set.of(A);
        world.set(A, AIR);
        is(Proof.Verdict.FAILS, "its switch at " + A.text() + " is not there", run(new HandOutProof(world, List.of(A), TOP)));
        world.set(A, LEVER.formatted(false));
        is(Proof.Verdict.UNSURE, "could not use the switch at " + A.text() + ": unreachable", run(new HandOutProof(world, List.of(A), TOP)));
    }

    // ---- items on their way

    private Proof items(List<ItemsProof.Kept> kept, boolean spare) {
        world.set(TOP, CHEST);
        world.set(LOW, CHEST);
        world.set(FILTER, HOPPER);
        world.set(A, LEVER.formatted(false));
        return run(new ItemsProof(world, List.of(A), List.of(new ItemsProof.Feed(TOP, false, Map.of(PEBBLE, 4), spare)), List.of(new ItemsProof.Wanted(PEBBLE, 4, List.of(LOW), "its chest")), kept, 50, "it came"));
    }

    private void moves(Cell from, Cell to) {
        Integer n = on(A) ? chests.getOrDefault(from, Map.of()).get(PEBBLE) : null;
        if (n == null) return;
        chests.get(from).remove(PEBBLE);
        if (to != null) chests.computeIfAbsent(to, k -> new HashMap<>()).merge(PEBBLE, n, Integer::sum);
    }

    @Test
    void whatIsPutInHasToComeOut() {
        chests.put(LOW, new HashMap<>(Map.of(PEBBLE, 10)));
        each = () -> moves(TOP, LOW);
        is(Proof.Verdict.WORKS, "it came", items(List.of(), false));
        assertEquals(Map.of(PEBBLE, 10), chests.get(LOW)); // what it put in was taken out again
        assertTrue(!on(A));
        each = () -> moves(TOP, null);
        is(Proof.Verdict.FAILS, "0 of 4 cobblestone came into its chest", items(List.of(), true));
        closed = Set.of(LOW);
        is(Proof.Verdict.UNSURE, "nobody could look into " + LOW.text(), items(List.of(), false));
        closed = Set.of(TOP);
        is(Proof.Verdict.UNSURE, "could not put anything into what is at " + TOP.text() + ": unreachable", items(List.of(), false));
    }

    /** Nobody gets over the water of a stream that is closed in. */
    @Test
    void whatCannotBeThrownInIsPutIntoTheHopper() {
        world.set(LOW, CHEST);
        Cell water = FILTER.offset(0, 1, 0);
        closed = Set.of(water);
        each = () -> {
            Integer n = chests.getOrDefault(FILTER, Map.of()).get(PEBBLE);
            if (n != null) chests.put(LOW, new HashMap<>(Map.of(PEBBLE, n)));
        };
        is(Proof.Verdict.WORKS, "it came", run(new ItemsProof(world, List.of(), List.of(new ItemsProof.Feed(water, true, Map.of(PEBBLE, 4), false)),
            List.of(new ItemsProof.Wanted(PEBBLE, 4, List.of(LOW), "its chest")), List.of(), 50, "it came")));
    }

    @Test
    void aFilterThatRunsEmptyIsBroken() {
        chests.put(FILTER, new HashMap<>(Map.of(IRON, 41)));
        each = () -> {
            moves(TOP, LOW);
            chests.get(FILTER).put(IRON, 3);
        };
        is(Proof.Verdict.FAILS, "does not hold on to its iron ingot: 3 of 41 are left", items(List.of(new ItemsProof.Kept(FILTER, IRON)), false));
    }

    /** The honey farm of the base (December 30): a block over its redstone keeps the lock shut, and the filter took five bottles each time it was tried. */
    @Test
    void aFilterThatKeepsWhatItGetsIsFilledToSeeWhetherItOpens() {
        String honey = "minecraft:honey_bottle";
        ItemsProof.Kept filter = new ItemsProof.Kept(FILTER, honey, 16, List.of(LOW), new ItemsProof.Feed(TOP, false, Map.of(honey, 5), false));
        int[] opens = {99};
        each = () -> {
            Map<String, Integer> top = chests.getOrDefault(TOP, new HashMap<>()), in = chests.computeIfAbsent(FILTER, k -> new HashMap<>());
            while (top.getOrDefault(honey, 0) > 0 && in.getOrDefault(honey, 0) < 16) {
                top.merge(honey, -1, Integer::sum);
                in.merge(honey, 1, Integer::sum);
                if (in.get(honey) < opens[0]) continue;
                in.merge(honey, -1, Integer::sum);
                chests.computeIfAbsent(LOW, k -> new HashMap<>()).merge(honey, 1, Integer::sum);
            }
        };
        chests.put(FILTER, new HashMap<>(Map.of(honey, 1)));
        is(Proof.Verdict.FAILS, "16 honey bottle are in its filter at " + FILTER.text() + ", and it lets nothing through", sorts(filter, honey));
        chests.clear();
        chests.put(FILTER, new HashMap<>(Map.of(honey, 16)));
        is(Proof.Verdict.FAILS, "0 of 5 honey bottle came into its own chest", sorts(filter, honey));
        for (int at : new int[] {3, 11}) {
            opens[0] = at;
            chests.clear();
            chests.put(FILTER, new HashMap<>(Map.of(honey, 1)));
            is(Proof.Verdict.WORKS, "it came", sorts(filter, honey));
            assertEquals(0, chests.get(LOW).getOrDefault(honey, 0), "it is taken out again");
        }
    }

    /** The water over a filter of the base is closed in, so everything is put straight into it: there is no room for more than it holds. */
    @Test
    void aFilterThatIsFilledByHandGetsNoMoreThanFits() {
        world.set(LOW, CHEST);
        world.set(FILTER, HOPPER);
        Cell water = FILTER.offset(0, 1, 0);
        closed = Set.of(water);
        chests.put(FILTER, new HashMap<>(Map.of(PEBBLE, 34)));
        ItemsProof.Kept filter = new ItemsProof.Kept(FILTER, PEBBLE, 64, List.of(LOW), new ItemsProof.Feed(water, true, Map.of(PEBBLE, 5), false));
        int[] most = {0};
        each = () -> {
            int in = chests.get(FILTER).getOrDefault(PEBBLE, 0);
            most[0] = Math.max(most[0], in);
            if (in < 45) return;
            chests.get(FILTER).put(PEBBLE, 44);
            chests.computeIfAbsent(LOW, k -> new HashMap<>()).merge(PEBBLE, in - 44, Integer::sum);
        };
        is(Proof.Verdict.WORKS, "it came", run(new ItemsProof(world, List.of(), List.of(filter.feed()),
            List.of(new ItemsProof.Wanted(PEBBLE, 5, List.of(FILTER, LOW), "its own chest")), List.of(filter), 50, "it came")));
        assertEquals(64, most[0]);
    }

    private Proof sorts(ItemsProof.Kept filter, String item) {
        world.set(TOP, CHEST);
        world.set(LOW, CHEST);
        world.set(FILTER, HOPPER);
        return run(new ItemsProof(world, List.of(), List.of(filter.feed()), List.of(new ItemsProof.Wanted(item, 5, List.of(FILTER, LOW), "its own chest")), List.of(filter), 50, "it came"));
    }

    private static final String FULL_BOX = "minecraft:shulker_box{\"minecraft:container\":[" + String.join(",", java.util.Collections.nCopies(27, "{}")) + "]}";

    private void turns(Cell from, String item, Cell to, String into) {
        Integer n = chests.getOrDefault(from, Map.of()).get(item);
        if (n == null) return;
        chests.get(from).remove(item);
        chests.computeIfAbsent(to, k -> new HashMap<>()).merge(into, n, Integer::sum);
    }

    private ItemsProof packs() {
        world.set(TOP, CHEST);
        world.set(LOW, CHEST);
        return new ItemsProof(world, List.of(), List.of(new ItemsProof.Feed(TOP, false, Map.of(PEBBLE, 1), false, 20)), List.of(new ItemsProof.Wanted("full shulker box", Boxes::full, 1, List.of(LOW), "its chest")), List.of(), 50, "it packed");
    }

    @Test
    void aBoxHasToBeFullToCount() {
        each = () -> turns(TOP, PEBBLE, LOW, FULL_BOX);
        is(Proof.Verdict.WORKS, "it packed", run(packs()));
        assertEquals(Map.of(), chests.get(LOW)); // the box was taken out again
        each = () -> turns(TOP, PEBBLE, LOW, Boxes.holding(PEBBLE, 3));
        is(Proof.Verdict.FAILS, "0 of 1 full shulker box came into its chest, but 1 shulker box with 1 of its 27 slots filled", run(packs()));
        lying.add(new Drop("box", FULL_BOX, 1, 6.5, 66, 5.5));
        each = () -> { };
        is(Proof.Verdict.FAILS, "0 of 1 full shulker box came into its chest; a shulker box lies at " + LOW.offset(1, 0, 0).text(), run(packs().losing(scene(), LOW)));
        each = () -> turns(TOP, PEBBLE, LOW, FULL_BOX);
        is(Proof.Verdict.FAILS, "the box is still there", run(packs().unless(() -> "the box is still there")));
    }

    /** An ingot of the smelter beside it had come into the box of the base (December 30), and 27 shovels did not fill that any more. */
    @Test
    void aBoxWithSomethingElseInItTellsNothing() {
        each = () -> { };
        world.set(FILTER, "minecraft:shulker_box[facing=up]");
        chests.put(FILTER, new HashMap<>(Map.of(IRON, 1, PEBBLE, 26)));
        is(Proof.Verdict.UNSURE, "the box in it holds 1 iron ingot besides, and is not full", run(packs().filling(FILTER, PEBBLE)));
        chests.put(FILTER, new HashMap<>(Map.of(PEBBLE, 26)));
        is(Proof.Verdict.FAILS, "0 of 1 full shulker box came into its chest", run(packs().filling(FILTER, PEBBLE)));
        world.set(FILTER, AIR);
        is(Proof.Verdict.FAILS, "0 of 1 full shulker box came into its chest", run(packs().filling(FILTER, PEBBLE)));
    }

    /** Nothing takes away what is put in bit by bit. */
    @Test
    void aHopperThatStaysFullIsBroken() {
        ItemsProof proof = new ItemsProof(world, List.of(), List.of(new ItemsProof.Feed(FILTER, false, Map.of(PEBBLE, 5), false, 20)), List.of(new ItemsProof.Wanted(PEBBLE, 5, List.of(LOW), "its chest")), List.of(), 50, "it came");
        int asked = 0;
        for (tick = 0; tick < 1_000 && !proof.over(); tick++) {
            for (Proof.Turn turn = proof.turn(); turn != null; turn = proof.turn()) {
                if (turn.act() == Proof.Act.PUT) {
                    asked++;
                    proof.failed(Proof.NO_ROOM);
                } else act(proof, turn);
            }
            proof.tick();
        }
        is(Proof.Verdict.FAILS, "nothing takes the cobblestone out of what is at " + FILTER.text(), proof);
        assertEquals(4, asked);
    }

    /** What its lever holds back comes out when the lever is put back, and a button starts it. */
    @Test
    void whatALeverHoldsBackIsWaitedFor() {
        world.set(TOP, CHEST);
        world.set(LOW, CHEST);
        world.set(A, LEVER.formatted(false));
        boolean[] pressed = {false};
        world.set(B, "minecraft:stone_button[face=floor,facing=north,powered=false]");
        used = c -> pressed[0] |= c.equals(B);
        each = () -> {
            if (!on(A) && pressed[0]) turns(TOP, Boxes.water(), LOW, Boxes.bottle("minecraft:awkward"));
        };
        ItemsProof brews = new ItemsProof(world, List.of(A), List.of(new ItemsProof.Feed(TOP, false, Map.of(Boxes.water(), 3), false)), List.of(new ItemsProof.Wanted("brewed potions", Boxes::brewed, 3, List.of(LOW), "its chest")), List.of(), 80, "it brews");
        is(Proof.Verdict.WORKS, "it brews", run(brews.holding().startedBy(List.of(B))));
        assertTrue(!on(A));
        // somebody left the lever on: it is not turned the wrong way round, and is on again afterwards
        world.set(A, LEVER.formatted(true));
        each = () -> moves(TOP, LOW);
        is(Proof.Verdict.WORKS, "it came", run(new ItemsProof(world, List.of(A), List.of(new ItemsProof.Feed(TOP, false, Map.of(PEBBLE, 4), false)), List.of(new ItemsProof.Wanted(PEBBLE, 4, List.of(LOW), "its chest")), List.of(), 50, "it came")));
        assertTrue(on(A));
    }

    @Test
    void whatIsInABoxOrABottleIsRead() {
        assertEquals("minecraft:shulker_box{\"minecraft:container\":[{\"item\":{\"count\":5,\"id\":\"minecraft:cobblestone\"},\"slot\":0}]}", Boxes.holding(PEBBLE, 5));
        assertTrue(Boxes.box("minecraft:red_shulker_box") && !Boxes.box(PEBBLE) && Boxes.full(FULL_BOX) && !Boxes.full(Boxes.EMPTY));
        assertEquals("empty shulker box", Boxes.said(Boxes.EMPTY));
        assertEquals("potion of water", Boxes.said(Boxes.water()));
        assertEquals("cobblestone", Boxes.said(PEBBLE));
        assertEquals("minecraft:swiftness", Boxes.potion("minecraft:splash_potion{\"minecraft:potion_contents\":\"minecraft:swiftness\"}"));
        assertTrue(!Boxes.brewed(Boxes.water()) && !Boxes.brewed(PEBBLE) && !Boxes.brewed("minecraft:potion") && !Boxes.brewed("minecraft:potion{\"minecraft:potion_contents\":{}}"));
    }

    // ---- minecarts

    private static final Cell RAIL = new Cell(0, 70, 9), FAR = new Cell(8, 70, 9);
    private static final String CART = "minecraft:hopper_minecart";
    private Cell cart = RAIL;

    private final EntityView riders = new EntityView() {
        @Override
        public List<Entity> near(double x, double y, double z, double radius) {
            return List.copyOf(mobs);
        }

        @Override
        public List<Fixture> fixtures(Cell c) {
            return c.equals(cart) ? List.of(new Fixture(CART, c, null, null, 0, null, 0, Map.of(), List.of())) : List.of();
        }
    };
    private final List<Entity> mobs = new ArrayList<>();

    private Scene scene() {
        return new Scene(world, (x, y, z, r) -> List.copyOf(lying), riders);
    }

    private static List<Cell> track() {
        List<Cell> out = new ArrayList<>();
        for (int x = 0; x <= 8; x++) out.add(RAIL.offset(x, 0, 0));
        return out;
    }

    /** What is in the cart goes with it. */
    private void rolls(Cell to) {
        if (cart.equals(to)) return;
        Map<String, Integer> load = chests.remove(cart);
        cart = to;
        if (load != null) chests.put(to, load);
    }

    private Proof line(Cell chest) {
        world.set(A, LEVER.formatted(false));
        chests.clear();
        return run(new CartProof(scene(), List.of(A), track(), CART, chest, RAW, 4, 60));
    }

    @Test
    void aCartHasToComeBackEmpty() {
        each = () -> {
            boolean loaded = chests.getOrDefault(RAIL, Map.of()).containsKey(RAW);
            if (loaded) rolls(FAR);
            else if (cart.equals(FAR) && tick % 90 == 0) {
                chests.remove(FAR);
                rolls(RAIL);
            }
        };
        is(Proof.Verdict.WORKS, "its hoppers took 4 raw iron out of the cart, which ran up to 8 blocks for that", line(null));
        assertTrue(!on(A));
        // one that waits until it is full
        each = () -> {
            if (chests.getOrDefault(RAIL, Map.of()).getOrDefault(RAW, 0) >= 300) {
                chests.remove(RAIL);
                rolls(FAR);
            }
        };
        rolls(RAIL);
        is(Proof.Verdict.WORKS, "its hoppers took 320 raw iron", line(null));
        rolls(RAIL);
        each = () -> { };
        is(Proof.Verdict.FAILS, "320 of 320 raw iron are still in the cart, which does not leave", line(null));
        is(Proof.Verdict.FAILS, "are still in the cart or the chest over it, which does not leave", line(TOP));
        each = () -> cart = B;
        is(Proof.Verdict.FAILS, "its cart is gone from the track", line(null));
    }

    @Test
    void aCartIsPutOnWhenThereIsNone() {
        world.set(TOP, CHEST);
        world.set(LOW, CHEST);
        cart = null;
        List<Proof.Turn> asked = new ArrayList<>();
        ItemsProof line = new ItemsProof(world, List.of(), List.of(new ItemsProof.Feed(RAIL, false, Map.of(PEBBLE, 4), false)), List.of(new ItemsProof.Wanted(PEBBLE, 4, List.of(LOW), "its chest")), List.of(), 50, "it came")
            .riding(scene(), track(), CART);
        for (tick = 0; tick < 1_000 && !line.over(); tick++) {
            for (Proof.Turn turn = line.turn(); turn != null; turn = line.turn()) {
                asked.add(turn);
                if (turn.items().containsKey(CART)) cart = FAR; // it rolls off at once
                act(line, turn);
                turns(FAR, PEBBLE, LOW, PEBBLE);
            }
            line.tick();
        }
        is(Proof.Verdict.WORKS, "it came", line);
        assertTrue(asked.contains(new Proof.Turn(Proof.Act.PUT, RAIL, Map.of(CART, 1))) && asked.contains(new Proof.Turn(Proof.Act.PUT, FAR, Map.of(PEBBLE, 4))), asked.toString());
    }

    // ---- mobs

    private Proof mobs(Cell floor) {
        mobs.clear();
        chests.put(LOW, new HashMap<>(Map.of("minecraft:rotten_flesh", 2)));
        return run(new MobProof(scene(), floor, "minecraft:zombie", 6, Box.around(List.of(LOW, TOP)), List.of(LOW), 100));
    }

    private void comes(int each) {
        if (tick % each == 5 && mobs.size() < 9) mobs.add(new Entity("m" + tick, "minecraft:zombie", 5.5, 67, 5.5, .6, 1.95, null, false, false));
    }

    @Test
    void whatMobsDropHasToComeIntoTheChest() {
        each = () -> {
            comes(20);
            if (tick == 150) chests.get(LOW).merge("minecraft:rotten_flesh", 3, Integer::sum);
        };
        is(Proof.Verdict.WORKS, "6 zombies went in, and it stored 3 rotten flesh", mobs(TOP));
        each = () -> comes(20);
        is(Proof.Verdict.FAILS, "9 of 6 zombies are still alive in it", mobs(TOP));
        each = () -> {
            comes(20);
            if (tick > 100) mobs.clear();
        };
        is(Proof.Verdict.FAILS, "6 zombies died in it, and nothing of them came into its chest", mobs(TOP));
        each = () -> { };
        is(Proof.Verdict.UNSURE, "no zombie stays there: the world may be peaceful", mobs(TOP));
        closed = Set.of(TOP);
        is(Proof.Verdict.UNSURE, "nobody could put one in: unreachable, and none came by itself in 5 minutes", mobs(TOP));
        each = () -> comes(20);
        is(Proof.Verdict.UNSURE, "nobody sees where one could be put in, and of the 9 mobs that were there nothing came into its chest", mobs(null));
        closed = Set.of(LOW);
        is(Proof.Verdict.UNSURE, "nobody could look into its chests at " + LOW.text(), mobs(TOP));
    }

    @Test
    void aFurnaceBurnsAndIsEmptied() {
        world.set(FILTER, "minecraft:furnace[facing=north,lit=false]");
        chests.put(LOW, new HashMap<>());
        int[] left = {0};
        each = () -> {
            Integer raw = chests.getOrDefault(TOP, Map.of()).get(RAW);
            if (raw != null && chests.get(LOW).containsKey(COAL)) {
                chests.get(TOP).remove(RAW);
                left[0] = 600;
            }
            world.set(FILTER, "minecraft:furnace[facing=north,lit=" + (left[0]-- > 0) + "]");
        };
        is(Proof.Verdict.WORKS, "smelted 3 raw iron", run(new FurnaceProof(world, TOP, LOW, FILTER, 3)));
        each = () -> { };
        is(Proof.Verdict.FAILS, "does not burn", run(new FurnaceProof(world, TOP, LOW, FILTER, 3)));
        world.set(FILTER, "minecraft:furnace[facing=north,lit=true]");
        is(Proof.Verdict.FAILS, "6 of 3 raw iron are not smelted", run(new FurnaceProof(world, TOP, LOW, FILTER, 3)));
        chests.put(FILTER, new HashMap<>(Map.of(IRON, 3)));
        each = () -> chests.getOrDefault(TOP, new HashMap<>()).remove(RAW);
        is(Proof.Verdict.FAILS, "nothing takes the iron out", run(new FurnaceProof(world, TOP, LOW, FILTER, 3)));
    }

    // ---- what is made

    private Proof harvest(List<Cell> stores, List<Cell> plants, String lacks) {
        world.set(A, LEVER.formatted(true));
        return run(new HarvestProof(world, (x, y, z, r) -> List.copyOf(lying), Box.around(List.of(LOW, TOP)), List.of(A), plants, stores, Set.of("minecraft:bone_meal"), 100, lacks));
    }

    @Test
    void aFarmFillsItsChest() {
        each = () -> {
            if (on(A)) chests.computeIfAbsent(LOW, k -> new HashMap<>()).merge("minecraft:kelp", 1, Integer::sum);
            chests.computeIfAbsent(LOW, k -> new HashMap<>()).merge("minecraft:bone_meal", 1, Integer::sum);
        };
        // the lever was on, and only then it runs: it is put back and waited for once more
        Proof farm = harvest(List.of(LOW), List.of(), "");
        is(Proof.Verdict.WORKS, "it stored", farm);
        assertTrue(!farm.saw().contains("bone meal") && on(A), farm.saw());
        each = () -> { };
        is(Proof.Verdict.FAILS, "nothing came of it in 5 seconds", harvest(List.of(LOW), List.of(), ""));
        is(Proof.Verdict.UNSURE, "nothing came of it: there is no moss", harvest(List.of(LOW), List.of(), "there is no moss"));
        closed = Set.of(LOW);
        is(Proof.Verdict.UNSURE, "nobody could look into its chests", harvest(List.of(LOW), List.of(), ""));
    }

    @Test
    void aFarmWithoutAChestLeavesItLying() {
        lying.add(new Drop("old", "minecraft:poppy", 9, 5.5, 67, 5.5));
        each = () -> {
            if (tick == 60) lying.add(new Drop("new", "minecraft:poppy", 2, 5.5, 67, 5.5));
        };
        is(Proof.Verdict.WORKS, "it left lying 2 poppy", harvest(List.of(), List.of(), ""));
    }

    @Test
    void whatIsCutAndLostIsTold() {
        world.set(FILTER, "minecraft:sugar_cane[age=0]");
        each = () -> world.set(FILTER, tick % 60 < 30 ? "minecraft:sugar_cane[age=0]" : AIR);
        is(Proof.Verdict.FAILS, "it cut something, and nothing came of it", harvest(List.of(LOW), List.of(FILTER), ""));
    }

    private Proof refill(int most) {
        world.set(B, "minecraft:piston[extended=false,facing=up]");
        world.set(LOW, HOPPER);
        chests.put(LOW, new HashMap<>(Map.of("minecraft:white_carpet", 100)));
        Runnable before = each;
        each = () -> {
            before.run();
            int has = chests.get(LOW).getOrDefault("minecraft:white_carpet", 0);
            if (has >= most || tick % 10 != 0) return;
            chests.get(LOW).put("minecraft:white_carpet", has + 1);
            world.set(B, "minecraft:piston[extended=" + (has % 2 == 0) + ",facing=up]");
        };
        Proof out = run(new RefillProof(world, List.of(B), LOW, "minecraft:white_carpet"));
        each = before;
        return out;
    }

    @Test
    void whatIsUsedUpIsMadeAgain() {
        is(Proof.Verdict.WORKS, "it ran until 100 white carpet were in it again, and stopped", refill(100));
        is(Proof.Verdict.FAILS, "it ran, and 40 white carpet are in its hopper where 100 were", refill(40));
        is(Proof.Verdict.FAILS, "it does not start", refill(0));
        is(Proof.Verdict.FAILS, "it does not stop, though", refill(Integer.MAX_VALUE));
        chests.clear();
        is(Proof.Verdict.UNSURE, "is empty and stays so", run(new RefillProof(world, List.of(B), TOP, "minecraft:white_carpet")));
    }

    @Test
    void whatIsSaidOfAnItem() {
        assertEquals("iron ingot", Proof.said(IRON));
        assertEquals("stone", Proof.said("minecraft:stone{\"minecraft:custom_name\":\"Item filter\"}"));
        assertEquals("item mover", Purpose.Kind.MOVER.toString());
        assertEquals(new LinkedHashMap<>(Map.of(IRON, 3)), Proof.count(List.of(new SlotItem(0, IRON, 1), new SlotItem(4, IRON, 2))));
    }
}
