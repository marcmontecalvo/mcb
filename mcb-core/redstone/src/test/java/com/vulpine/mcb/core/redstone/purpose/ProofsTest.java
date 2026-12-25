package com.vulpine.mcb.core.redstone.purpose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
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
