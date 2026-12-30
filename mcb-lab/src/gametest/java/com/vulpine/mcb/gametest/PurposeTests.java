package com.vulpine.mcb.gametest;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.redstone.Devices;
import com.vulpine.mcb.core.redstone.purpose.Proof;
import com.vulpine.mcb.core.redstone.purpose.Purpose;
import com.vulpine.mcb.core.redstone.purpose.Purposes;
import com.vulpine.mcb.core.redstone.purpose.Scene;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * Bots are to tell what a machine is for from its drawing alone, and then whether it does that. Here they get our own devices without
 * their names, the same with one part missing, and machines out of the tower and the giant base ({@code scripts/cut-build.py}).
 */
public final class PurposeTests {
    private static final int SETTLE = 60, GROWN = 80_000, LONG = 30_000, SHORT = 6_000;
    private static final Cell ORIGIN = new Cell(3, 1, 3);

    /** What came of one thing a machine is for. */
    private record Told(Purpose purpose, Proof proof) {
        @Override
        public String toString() {
            return purpose.kind() + " (" + purpose.what() + "; " + purpose.because() + " " + purpose.box().min().text() + "): " + (proof == null ? "untried, " + purpose.why() : proof.verdict() + ", " + proof.saw());
        }
    }

    private static Template machine(String name) {
        return machine(name, "", "");
    }

    /** The same with one kind of block for another. */
    private static Template machine(String name, String block, String instead) {
        try (InputStream in = PurposeTests.class.getResourceAsStream("/machines/" + name + ".build.json")) {
            return Template.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\"" + block + "\"", "\"" + instead + "\"").getBytes(StandardCharsets.UTF_8), ORIGIN);
        } catch (IOException e) {
            throw new IllegalStateException(name, e);
        }
    }

    /** Reads what stands there from its drawing, tries it, and compares with what is expected: {@code "door WORKS"}, or {@code "unknown"} for what cannot be tried. */
    private static void tells(GameTestHelper game, String name, Template drawn, boolean pasted, Consumer<Yard> then, String... expected) {
        List<String> all = List.of(expected).stream().sorted().toList();
        tells(game, name, drawn, pasted, then, told -> told.stream().map(t -> t.purpose.kind() + (t.proof == null ? "" : " " + t.proof.verdict())).sorted().toList().equals(all));
    }

    private static void tells(GameTestHelper game, String name, Template drawn, boolean pasted, Consumer<Yard> then, Predicate<List<Told>> right) {
        Yard yard = new Yard(game);
        if (pasted) yard.paste(drawn);
        else yard.build(drawn);
        then.accept(yard);
        // rain on the way would keep the bees at home for a day
        var server = game.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "weather clear 200000t");
        Deque<Purpose> left = new ArrayDeque<>(Purposes.of(drawn.cells(), drawn.data()));
        List<Told> told = new ArrayList<>();
        Proof[] now = {null};
        game.onEachTick(() -> {
            if (game.getTick() < SETTLE) return;
            if (now[0] == null || now[0].over()) {
                if (left.isEmpty()) {
                    yard.leave();
                    System.out.println("PURPOSE " + name + " " + game.getTick() + " ticks: " + String.join(" | ", told.stream().map(Told::toString).toList()));
                    if (!right.test(told)) {
                        for (var d : yard.near(ORIGIN, 60)) System.out.println("LIES " + name + " " + d);
                        for (Cell c : drawn.blocks()) for (var cart : yard.carts(c)) System.out.println("RIDES " + name + " " + c.text() + " " + yard.act(new Proof.Turn(Proof.Act.LOOK, c, Map.of())));
                        for (Cell c : drawn.blocks()) if (yard.holds(c) && !yard.inside(c).isEmpty()) System.out.println("HOLDS " + name + " " + c.text() + " " + yard.inside(c));
                        for (Cell c : drawn.blocks()) {
                            String was = drawn.cells().get(c), st = yard.state(c);
                            if (!was.equals(st) && !st.contains("furnace") && !st.contains("fence") && !st.contains("pane") && !st.contains("stairs")) System.out.println("NOT " + name + " " + c.text() + " " + was + " is " + st);
                        }
                        game.fail(name + ": " + told);
                    }
                    game.succeed();
                    return;
                }
                Purpose next = left.poll();
                now[0] = next.trial() == null ? null : next.trial().begin(new Scene(yard, yard, yard.riders, () -> game.getLevel().getDefaultClockTime(), () -> game.getLevel().isRaining()));
                told.add(new Told(next, now[0]));
                if (now[0] == null) return;
            }
            if (told.getLast().purpose.slow()) yard.grow(drawn.blocks());
            for (Proof.Turn turn = now[0].turn(); turn != null; turn = now[0].turn()) {
                if (Set.of(Proof.Act.LOOK, Proof.Act.TAKE, Proof.Act.PUT).contains(turn.act()) && !yard.holds(turn.cell()) && !yard.state(turn.cell()).contains("rail")) now[0].failed("not_a_container");
                else if (yard.holds(turn.cell()) && yard.shut(turn.cell())) now[0].failed("cannot_open");
                else if (turn.act() == Proof.Act.PUT && !yard.room(turn)) now[0].failed(Proof.NO_ROOM);
                else now[0].done(yard.act(turn));
            }
            now[0].tick();
        });
    }

    /**
     * As expected, but that a box loader may lose its box: which way one jumps when it is broken is chance, and once in some 40 times it misses the water that
     * takes it away in the giant base. Then it lies there, and the trial has to say so.
     */
    private static Predicate<List<Told>> orLoses(String... expected) {
        List<String> all = List.of(expected).stream().sorted().toList();
        return told -> told.stream().map(t -> t.purpose.kind() + (t.proof == null ? "" : " " + (t.purpose.kind() == Purpose.Kind.LOADER && t.proof.saw().contains("a shulker box lies at") ? Proof.Verdict.WORKS : t.proof.verdict()))).sorted().toList().equals(all);
    }

    private static void device(GameTestHelper game, String id, String expected) {
        tells(game, id, DeviceTests.drawn(Devices.get(id, Map.of()), ORIGIN, 0), false, yard -> { }, expected);
    }

    /** The device without the block of one cell of its drawing. */
    private static void broken(GameTestHelper game, String id, int x, int y, int z, String expected) {
        tells(game, id + " broken", DeviceTests.drawn(Devices.get(id, Map.of()), ORIGIN, 0), false, yard -> yard.put(ORIGIN.offset(x, y, z), "minecraft:air"), expected);
    }

    private static void drawn(GameTestHelper game, String name, String... expected) {
        tells(game, name, machine(name), true, yard -> { }, expected);
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void repeaterClock(GameTestHelper game) {
        device(game, "repeater_clock", "lights WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void buttonDispenser(GameTestHelper game) {
        device(game, "button_dispenser", "dispenser WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void ironDoor(GameTestHelper game) {
        device(game, "iron_door", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void pistonDoor(GameTestHelper game) {
        device(game, "piston_door", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void itemSorter(GameTestHelper game) {
        device(game, "item_sorter", "item sorter WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void sortingSystem(GameTestHelper game) {
        device(game, "sorting_system", "item sorter WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void sugarCaneFarm(GameTestHelper game) {
        device(game, "sugar_cane_farm", "farm WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void kelpFarm(GameTestHelper game) {
        device(game, "kelp_farm", "farm WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void smelter(GameTestHelper game) {
        device(game, "smelter", "smelter WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void combinationLock(GameTestHelper game) {
        device(game, "combination_lock", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void pushButtonDoor(GameTestHelper game) {
        device(game, "push_button_door", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void itemElevator(GameTestHelper game) {
        device(game, "item_elevator", "item mover WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void pistonDoor3x3(GameTestHelper game) {
        device(game, "piston_door_3x3", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void pistonDoor5x5(GameTestHelper game) {
        device(game, "piston_door_5x5", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void pistonDoor6x6(GameTestHelper game) {
        device(game, "piston_door_6x6", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void pistonDoor8x8(GameTestHelper game) {
        device(game, "piston_door_8x8", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void floorDoor6x14(GameTestHelper game) {
        device(game, "floor_door_6x14", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:tower", maxTicks = SHORT)
    public void railgun(GameTestHelper game) {
        device(game, "railgun", "dispenser WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenPistonDoor(GameTestHelper game) {
        broken(game, "piston_door", 6, 4, 1, "door FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenPushButtonDoor(GameTestHelper game) {
        broken(game, "push_button_door", 1, 4, 1, "door FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenCombinationLock(GameTestHelper game) {
        broken(game, "combination_lock", 0, 2, 2, "door FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenIronDoor(GameTestHelper game) {
        broken(game, "iron_door", 1, 2, 0, "door FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenItemSorter(GameTestHelper game) {
        broken(game, "item_sorter", 1, 1, 1, "item sorter FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenSmelter(GameTestHelper game) {
        broken(game, "smelter", 1, 1, 0, "smelter FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenItemElevator(GameTestHelper game) {
        broken(game, "item_elevator", 5, 4, 0, "item mover FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenRepeaterClock(GameTestHelper game) {
        broken(game, "repeater_clock", 3, 1, 0, "lights FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenKelpFarm(GameTestHelper game) {
        broken(game, "kelp_farm", 1, 2, 1, "farm FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = SHORT)
    public void brokenButtonDispenser(GameTestHelper game) {
        broken(game, "button_dispenser", 1, 1, 1, "dispenser FAILS");
    }

    /**
     * What else is in that cut, which runs through the machine that packs boxes: neither that nor the track beside it is whole there,
     * and glass that should go elsewhere ends up in its box.
     */
    private static final List<String> FUEL = List.of("box loader UNSURE", "door WORKS", "item mover FAILS", "item mover WORKS", "smelter WORKS", "unknown");

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void fuelMaker(GameTestHelper game) {
        drawn(game, "fuel_maker", with(FUEL, "item maker WORKS"));
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void storageLanes(GameTestHelper game) {
        drawn(game, "storage_lanes", "item sorter WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void guardedDoor(GameTestHelper game) {
        drawn(game, "guarded_door", "door WORKS", "unknown");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void hallLights(GameTestHelper game) {
        drawn(game, "hall_lights", "lights WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void domeLights(GameTestHelper game) {
        drawn(game, "dome_lights", "lights WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void seaPickleFarm(GameTestHelper game) {
        drawn(game, "sea_pickle_farm", "farm UNSURE");
    }

    /**
     * The drawing was made after the last pickle was taken, and while the piston held back the coral on which they are harvested. With a pickle, and the
     * coral in its place, the farm runs.
     */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void seaPickleFarmWithAPickle(GameTestHelper game) {
        tells(game, "sea_pickle_farm with a pickle", machine("sea_pickle_farm", "minecraft:seagrass", "minecraft:sea_pickle[pickles=1,waterlogged=true]"), true, yard -> {
            yard.put(ORIGIN.offset(3, 2, 4), "minecraft:air");
            yard.put(ORIGIN.offset(3, 2, 3), "minecraft:tube_coral_block");
        }, "farm WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void flowerFarm(GameTestHelper game) {
        drawn(game, "flower_farm", "farm WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void mossFarm(GameTestHelper game) {
        drawn(game, "moss_farm", "farm UNSURE");
    }

    /**
     * The droppers that lift the empty boxes jam in some places and not in others: in which order dust tells its neighbours of a change depends on where it lies,
     * and one of them may never hear that its power is gone. So each of the two works, or a box hangs in its elevator.
     */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void boxUnloader(GameTestHelper game) {
        Yard yard = new Yard(game);
        Template drawn = machine("box_unloader");
        tells(game, "box_unloader", drawn, true, y -> { }, told -> {
            long hang = drawn.blocks().stream().filter(c -> drawn.cells().get(c).startsWith("minecraft:dropper[facing=up")).filter(c -> yard.inside(c).containsKey("minecraft:shulker_box")).count();
            return told.size() == 2 && told.stream().allMatch(t -> t.purpose.kind() == Purpose.Kind.UNLOADER) && told.stream().filter(t -> t.proof.verdict() == Proof.Verdict.FAILS).count() == hang;
        });
    }

    /** What the packing room of the giant base has beside its two long tracks. The machine that makes its fuel lies outside of the cut, so it does not run. */
    private static final List<String> BASE = List.of("box loader WORKS", "box loader WORKS", "door WORKS", "door WORKS", "item maker FAILS", "item mover WORKS", "item mover WORKS",
        "lights WORKS", "lights WORKS", "lights WORKS", "lights WORKS", "lights WORKS", "smelter WORKS", "unknown", "unknown");

    private static String[] with(List<String> all, String... more) {
        return Stream.concat(all.stream(), Stream.of(more)).toArray(String[]::new);
    }

    /** One of its long tracks has a rail drawn across it, and the other a flat rail where its cart should stand on a slope: no cart leaves. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void baseCarts(GameTestHelper game) {
        tells(game, "base_carts", machine("base_carts"), true, yard -> { }, orLoses(with(BASE, "item mover FAILS", "item mover FAILS")));
    }

    /** With those two rails put right in the world, both carts run. The cut is of the drawing as it came; the build files of the base have the two corrected. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void baseCartsOnWholeTracks(GameTestHelper game) {
        tells(game, "base_carts repaired", machine("base_carts"), true, yard -> {
            yard.put(ORIGIN.offset(17, 4, 6), "minecraft:powered_rail[powered=true,shape=north_south,waterlogged=false]");
            yard.put(ORIGIN.offset(17, 4, 33), "minecraft:detector_rail[powered=false,shape=ascending_north,waterlogged=false]");
        }, orLoses(with(BASE, "item mover WORKS", "item mover WORKS")));
    }

    /** One of our own machines ({@code scripts/draw-machines.py}) with other blocks in some of its cells, which count from the drawing's corner. */
    private static void own(GameTestHelper game, String name, Map<Cell, String> changed, String... expected) {
        tells(game, name + (changed.isEmpty() ? "" : " broken"), machine(name), false, yard -> changed.forEach((c, state) -> yard.put(ORIGIN.offset(c.x(), c.y(), c.z()), state)), expected);
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void boxEmptier(GameTestHelper game) {
        own(game, "box_emptier", Map.of(), "box unloader WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void boxFiller(GameTestHelper game) {
        own(game, "box_filler", Map.of(), "box loader WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brewer(GameTestHelper game) {
        own(game, "brewer", Map.of(), "brewer WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void cartLine(GameTestHelper game) {
        own(game, "cart_line", Map.of(), "item mover WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void mobGrinder(GameTestHelper game) {
        own(game, "mob_grinder", Map.of(), "mob farm WORKS");
    }

    /** Without the comparator that reads the box it never hears that it is empty. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenBoxEmptier(GameTestHelper game) {
        own(game, "box_emptier", Map.of(new Cell(2, 2, 3), "minecraft:air"), "box unloader FAILS");
    }

    /** Nothing takes the items out of the box. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void boxEmptierWithoutItsHopper(GameTestHelper game) {
        own(game, "box_emptier", Map.of(new Cell(3, 1, 3), "minecraft:air"), "box unloader FAILS");
    }

    /** Without the power that is taken off it breaks a box that has hardly anything in it. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenBoxFiller(GameTestHelper game) {
        own(game, "box_filler", Map.of(new Cell(6, 4, 2), "minecraft:air"), "box loader FAILS");
    }

    /** Nothing gets into the box. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void boxFillerWithoutItsHopper(GameTestHelper game) {
        own(game, "box_filler", Map.of(new Cell(3, 5, 4), "minecraft:air"), "box loader FAILS");
    }

    /** Without its lever the water runs through before anything is brewed. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenBrewer(GameTestHelper game) {
        own(game, "brewer", Map.of(new Cell(1, 2, 0), "minecraft:air"), "brewer FAILS");
    }

    /** Nothing is brewed into the water. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brewerWithoutItsHopper(GameTestHelper game) {
        own(game, "brewer", Map.of(new Cell(1, 4, 1), "minecraft:air"), "brewer FAILS");
    }

    /** Nothing takes out what the cart brings. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenCartLine(GameTestHelper game) {
        own(game, "cart_line", Map.of(new Cell(8, 2, 2), "minecraft:air"), "item mover FAILS");
    }

    /** The cart does not get to the other end. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void cartLineWithAGap(GameTestHelper game) {
        own(game, "cart_line", Map.of(new Cell(5, 3, 2), "minecraft:air"), "item mover FAILS");
    }

    /** The mobs come to the end and live. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenMobGrinder(GameTestHelper game) {
        own(game, "mob_grinder", Map.of(new Cell(9, 2, 1), "minecraft:campfire[facing=north,lit=false,signal_fire=false,waterlogged=false]"), "mob farm FAILS");
    }

    /** The mobs die, and what they drop stays where it is. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void mobGrinderWithoutItsHopper(GameTestHelper game) {
        own(game, "mob_grinder", Map.of(new Cell(9, 1, 2), "minecraft:air"), "mob farm FAILS");
    }

    /** The cart was taken away: whoever tries the line puts one on. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void cartLineWithoutACart(GameTestHelper game) {
        tells(game, "cart_line without a cart", machine("cart_line"), false, yard -> yard.carts(ORIGIN.offset(1, 3, 2)).forEach(cart -> cart.discard()), "item mover WORKS");
    }

    // ---- machines that do nothing unless somebody lives in them

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void woolFarm(GameTestHelper game) {
        own(game, "wool_farm", Map.of(), "farm WORKS");
    }

    /** Nothing sees the sheep eat. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenWoolFarm(GameTestHelper game) {
        own(game, "wool_farm", Map.of(new Cell(1, 3, 1), "minecraft:stone"), "farm FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = GROWN)
    public void honeyFarm(GameTestHelper game) {
        own(game, "honey_farm", Map.of(), "farm WORKS");
    }

    /** Nothing tells it that the hive is full. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = GROWN)
    public void brokenHoneyFarm(GameTestHelper game) {
        own(game, "honey_farm", Map.of(new Cell(1, 2, 2), "minecraft:air"), "farm FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void eggFarm(GameTestHelper game) {
        own(game, "egg_farm", Map.of(), "farm WORKS");
    }

    /** The eggs stay where they are laid. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenEggFarm(GameTestHelper game) {
        own(game, "egg_farm", Map.of(new Cell(1, 1, 1), "minecraft:stone"), "farm FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = GROWN)
    public void ironFarm(GameTestHelper game) {
        own(game, "iron_farm", Map.of(), "farm WORKS", "mob farm WORKS");
    }

    /** Villagers that nowhere sleep call no golem; one that is let in dies all the same. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = GROWN)
    public void ironFarmWithoutBeds(GameTestHelper game) {
        Map<Cell, String> gone = new HashMap<>();
        for (int x = 1; x <= 5; x++) for (int z = 9; z <= 10; z++) gone.put(new Cell(x, 14, z), "minecraft:air");
        own(game, "iron_farm", gone, "farm FAILS", "mob farm WORKS");
    }

    /** Nothing hurts the golems any more. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = GROWN)
    public void ironFarmWithoutFires(GameTestHelper game) {
        Map<Cell, String> gone = new HashMap<>();
        for (int x = 8; x <= 9; x++) for (int z = 1; z <= 4; z++) gone.put(new Cell(x, 12, z), "minecraft:stone");
        own(game, "iron_farm", gone, "farm FAILS", "mob farm FAILS");
    }

    /**
     * The farmer's pockets are full, as a player fills them. What drops comes into a hopper's reach only once it lies on the field,
     * after 10 to 12 ticks, and the farmer may take it after 10: with empty pockets it now and then took all ten plants.
     */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void cropField(GameTestHelper game) {
        tells(game, "crop_field", machine("crop_field"), false, yard -> yard.pockets("minecraft:villager", "minecraft:carrot"), "farm WORKS");
    }

    /** Nothing leads to the chest: the first row of hoppers is gone, through which the second goes. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenCropField(GameTestHelper game) {
        own(game, "crop_field", Map.of(new Cell(1, 1, 1), "minecraft:stone", new Cell(2, 1, 1), "minecraft:stone", new Cell(3, 1, 1), "minecraft:stone", new Cell(4, 1, 1), "minecraft:stone", new Cell(5, 1, 1), "minecraft:stone"), "farm FAILS");
    }

    @GameTest(structure = "mcb-gametest:tower", maxTicks = LONG)
    public void spawnerFarm(GameTestHelper game) {
        own(game, "spawner_farm", Map.of(), "mob farm WORKS");
    }

    /** They die, and what they drop stays where it is. */
    @GameTest(structure = "mcb-gametest:tower", maxTicks = LONG)
    public void spawnerFarmWithoutItsHopper(GameTestHelper game) {
        own(game, "spawner_farm", Map.of(new Cell(9, 1, 9), "minecraft:stone"), "mob farm FAILS");
    }

    /** Too light for a zombie to come out of the spawner. */
    @GameTest(structure = "mcb-gametest:tower", maxTicks = LONG)
    public void spawnerFarmWithTheLightsOn(GameTestHelper game) {
        own(game, "spawner_farm", Map.of(new Cell(3, 29, 3), "minecraft:glowstone", new Cell(7, 29, 3), "minecraft:glowstone", new Cell(3, 29, 7), "minecraft:glowstone", new Cell(7, 29, 7), "minecraft:glowstone", new Cell(5, 29, 5), "minecraft:glowstone"), "mob farm FAILS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void streamStore(GameTestHelper game) {
        drawn(game, "stream_store", "item mover WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void pumpkinCarver(GameTestHelper game) {
        drawn(game, "pumpkin_carver", "unknown");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void wallDoor(GameTestHelper game) {
        drawn(game, "wall_door", "door WORKS");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void armorDoor(GameTestHelper game) {
        drawn(game, "armor_door", "door WORKS");
    }

    /** A lane whose hopper under the filter is gone keeps what it should pass on. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenStorageLanes(GameTestHelper game) {
        tells(game, "storage_lanes broken", machine("storage_lanes"), true, yard -> yard.put(ORIGIN.offset(2, 3, 6), "minecraft:air"), "item sorter FAILS");
    }

    /** Without the comparator that reads its hopper it never hears that the fuel runs low. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = LONG)
    public void brokenFuelMaker(GameTestHelper game) {
        tells(game, "fuel_maker broken", machine("fuel_maker"), true, yard -> yard.put(ORIGIN.offset(12, 1, 7), "minecraft:air"), with(FUEL, "item maker FAILS"));
    }
}
