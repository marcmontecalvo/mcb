package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Contents;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.Livestock;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Pen;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Turf;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.reach.Verdict;
import com.vulpine.mcb.core.job.CellLists;
import com.vulpine.mcb.core.tend.Machines;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * What belongs into, onto and beside the blocks of a build: the items in its containers, the words on its signs, its
 * frames, paintings, armor stands and carts, and the exact item a banner or a pot is placed from. A creative body has
 * every item, so a block is filled or written on as soon as it stands, while its room is still open. {@link Contents}
 * keeps what is done. Animals and golems are hatched from their eggs when all else is done: a pen with a gap holds none.
 * The very last is a spawner, which gets its mob from an egg too: from then on they come.
 */
final class Fittings {
    /** What a {@code FILL} step does. */
    static final String INSIDE = "inside", FRONT = "front", BACK = "back", HANG = "hang", ANIMAL = "animal", SPAWNS = "spawns";
    /** A stand or a frame somebody knocks down changes no block, so they are looked at this often. */
    private static final int LOOK_TICKS = 20;
    /** The largest painting is four blocks wide and high: how far from its cell it can reach. */
    private static final int PAINTING = 3;
    private static final String HOPPER = "minecraft:hopper";

    private final Map<Cell, CellData> data;
    private final Map<Cell, String> targets;
    private final WorldView view;
    private final BlockTable table;
    private final EntityView entities;
    private final Contents contents;
    /** Hoppers that keep what is put in, and with that hold a machine still: they are filled as soon as they stand. */
    private final Set<Cell> gauges;
    private final Livestock livestock;
    /** Where each animal that is not there is hatched, once all else is done; null before that. */
    private Map<Animal, Cell> spots;
    /** How many things hang or stand on a block. */
    private final Map<Cell, Integer> held = new HashMap<>();
    /** Spawners that have their mob: nobody sees that from outside. */
    private final Set<Cell> spawning = new HashSet<>();
    /** Signs waxed with other words: nothing changes those, so they are taken down and put up again. */
    private final Set<Cell> redo = new HashSet<>();

    Fittings(Map<Cell, CellData> data, Map<Cell, String> targets, WorldView view, BlockTable table, EntityView entities) {
        this.data = data;
        this.targets = targets;
        this.view = view;
        this.table = table;
        this.entities = entities;
        this.contents = new Contents(data);
        this.gauges = Machines.gauges(targets);
        this.livestock = new Livestock(data);
        data.values().forEach(d -> d.fixtures().forEach(f -> held.merge(f.support(), 1, Integer::sum)));
    }

    /** What is done for good and nobody can see from outside, for a job that goes on after a restart. */
    Map<String, Object> save() {
        Map<String, Object> out = new LinkedHashMap<>(contents.save());
        out.put("animals", livestock.save());
        out.put("spawners", CellLists.flat(spawning));
        return out;
    }

    void restore(Map<String, Object> saved) {
        if (saved.get("animals") != null) livestock.restore(CellLists.map(saved.get("animals"), "contents.animals"));
        Predicate<Cell> stands = cell -> {
            String have = view.state(cell);
            return have == null || BlockState.name(have).equals(BlockState.name(targets.getOrDefault(cell, have)));
        };
        if (saved.get("spawners") != null) CellLists.cells(saved.get("spawners"), "contents.spawners").stream().filter(stands).forEach(spawning::add);
        contents.restore(saved, stands);
    }

    /** What hangs and stands is looked at again: the cells where that changed. */
    List<Cell> look(long ticks) {
        return ticks % LOOK_TICKS == 1 ? contents.look(entities) : List.of();
    }

    /**
     * Once only animals are left, who is in the pens already is counted, and a spot found for each of the others: the
     * cells of those that are there. While anything else is {@code pending} nothing is known of them.
     */
    List<Cell> herd(ReachWorld world, Layers pending, boolean read, long ticks) {
        if (livestock.none() || pending.isEmpty() || !pending.cells().stream().allMatch(c -> animal(pending.get(c)) || spawns(pending.get(c)))) {
            spots = null;
            return List.of();
        }
        // a snow golem that walks about changes a block every few ticks: what is known stays known meanwhile
        if (!read || spots != null && ticks % LOOK_TICKS != 1) {
            return List.of();
        }
        Map<Animal, Pen> pens = new HashMap<>();
        List<Cell> there = livestock.look(entities,
                (want, at) -> pens.computeIfAbsent(want, w -> Pen.of(world, w, Livestock.PEN)).holds(at));
        spots = new HashMap<>();
        for (Animal want : livestock.lacking()) {
            pens.computeIfAbsent(want, w -> Pen.of(world, w, Livestock.PEN)).spot().ifPresent(spot -> spots.put(want, spot));
        }
        return there;
    }

    /** An animal nobody can hatch there is left to the owner and fails nothing. False when the step is another. */
    boolean leave(Cell cell, Step step, String why) {
        if (step == null || !animal(step)) {
            return false;
        }
        livestock.leave(livestock.lacking(cell), why);
        return true;
    }

    List<Map<String, Object>> animalsLeft() {
        return livestock.left();
    }

    int animalsThere() {
        return livestock.there();
    }

    /** This is an animal's cell, and it can be hatched now. */
    boolean animalAt(Cell cell, Step step) {
        return step != null && animal(step) && spots != null;
    }

    private static boolean animal(Step step) {
        return step.kind() == Step.Kind.FILL && ANIMAL.equals(step.what());
    }

    /** An animal, or the mob of a spawner: what goes in when all else is there. */
    boolean lives(Step step) {
        return step != null && (animal(step) || spawns(step));
    }

    private static boolean spawns(Step step) {
        return step.kind() == Step.Kind.FILL && SPAWNS.equals(step.what());
    }

    private boolean spawner(Cell cell) {
        CellData all = data.get(cell);
        return all != null && all.spawns() != null && !spawning.contains(cell);
    }

    /** Air with a golem's snow in it is right, and so is the dirt that a sheep leaves of grass. */
    boolean trail(Cell cell, String want, String have) {
        return BlockState.isAir(want) && livestock.trail(have) || Turf.eaten(want, have) && livestock.grazed(cell);
    }

    /** What is next where the block is right. */
    Step next(Cell cell, String have) {
        if (redo.contains(cell)) {
            return new Step(Step.Kind.BREAK, null);
        }
        if (contents.done(cell) && bookGone(cell, have)) {
            contents.emptied(cell);
        }
        if (contents.done(cell)) {
            return !livestock.done(cell) ? new Step(Step.Kind.FILL, ANIMAL) : spawner(cell) ? new Step(Step.Kind.FILL, SPAWNS) : new Step(Step.Kind.DONE, null);
        }
        return new Step(Step.Kind.FILL, !contents.open().contains(cell) ? HANG
                : contents.sign(cell) == null ? INSIDE
                : contents.sign(cell).nextIsFront(contents.says(cell)) ? FRONT : BACK);
    }

    /** A bookshelf shows which of its slots are full. */
    private boolean bookGone(Cell cell, String have) {
        CellData all = data.get(cell);
        return all != null && have.startsWith("minecraft:chiseled_bookshelf") && all.slots().stream()
                .anyMatch(s -> "false".equals(BlockState.property(have, "slot_" + s.slot() + "_occupied")));
    }

    /** The block is not right: when it is another one or none, what was in it or on it is gone too. */
    void wrong(Cell cell, String want, String have) {
        if (!BlockState.name(want).equals(BlockState.name(have))) {
            contents.emptied(cell);
            redo.remove(cell);
            spawning.remove(cell);
        }
    }

    Action work(Body body, Cell cell, Step step) {
        return switch (step.what()) {
            case INSIDE -> body.fill(cell, contents.left(cell));
            case HANG -> body.furnish(contents.lacking(cell));
            case ANIMAL -> body.hatch(livestock.lacking(cell), spot(cell));
            case SPAWNS -> body.useBlock(cell, data.get(cell).spawns() + "_spawn_egg");
            default -> body.write(cell, step.what().equals(FRONT), contents.sign(cell));
        };
    }

    /** Where the next animal of the cell is hatched; null when that is not known, or nowhere. */
    private Cell spot(Cell cell) {
        Animal next = livestock.lacking(cell);
        return next == null || spots == null ? null : spots.get(next);
    }

    /** Done or failed, the body saw what is there now. */
    void worked(Cell cell, Step step, Action action) {
        if (animal(step)) {
            Animal came = livestock.lacking(cell);
            if (came != null && action.status() == Action.Status.DONE) livestock.came(came, entities, spot(cell) == null ? cell : spot(cell));
            return;
        }
        if (spawns(step)) {
            if (action.status() == Action.Status.DONE) spawning.add(cell);
            return;
        }
        action.inside().ifPresent(inside -> contents.saw(cell, inside));
        action.sign().ifPresent(sign -> contents.read(cell, sign));
        Fixture want = contents.lacking(cell);
        if (step.what().equals(HANG) && want != null) {
            action.fixture().ifPresent(now -> contents.worked(want, now));
        }
        if ("waxed".equals(action.reason())) {
            redo.add(cell);
        }
    }

    /** The exact item this step places the block from; null for the block's own. */
    String item(Cell cell, Step step) {
        CellData all = data.get(cell);
        String want = targets.get(cell);
        return all != null && want != null && BlockState.name(want).equals(BlockState.name(step.what())) ? all.item() : null;
    }

    /** How much is lost with the block for as long as it is out: what is in it and what hangs or stands on it. */
    int on(Cell cell) {
        CellData all = data.get(cell);
        return held.getOrDefault(cell, 0) + (all == null || all.slots().isEmpty() ? 0 : 1);
    }

    /** The step fills a container. */
    boolean stocks(Step step) {
        return step != null && step.kind() == Step.Kind.FILL && INSIDE.equals(step.what());
    }

    /** What goes into a hopper, or into what stands over one, runs through until its redstone holds it: that comes last. */
    boolean last(Cell cell, Step step) {
        return stocks(step) && runsOut(cell);
    }

    /** A cart leaves as soon as its rails let it, so the whole track and all that drives it come first. */
    boolean cart(Cell cell, Step step) {
        if (step == null || step.kind() != Step.Kind.FILL || !HANG.equals(step.what())) {
            return false;
        }
        Fixture want = contents.lacking(cell);
        return want != null && want.cart();
    }

    private boolean runsOut(Cell cell) {
        return hopper(cell) && !gauges.contains(cell) || hopper(cell.offset(0, -1, 0));
    }

    private boolean hopper(Cell cell) {
        String want = targets.get(cell);
        return want != null && BlockState.name(want).equals(HOPPER);
    }

    /** Why this step has to wait for something in or round the cell; null when it need not. */
    String waitsFor(Cell cell, Step step, Layers pending, BooleanSupplier quiet) {
        if (step.kind() == Step.Kind.PLACE) {
            return table.fullCube(step.what()) && opens(cell.offset(0, -1, 0), pending) ? "chest_below" : null;
        }
        if (step.kind() != Step.Kind.FILL) {
            return null;
        }
        if (animal(step)) {
            boolean snows = livestock.lacking(cell) != null && livestock.lacking(cell).type().equals(Animal.SNOW_GOLEM);
            return spots == null || snows && livestock.lacking().stream().anyMatch(a -> !a.type().equals(Animal.SNOW_GOLEM)) ? "animals_last"
                    : spot(cell) == null ? "no_room" : null;
        }
        if (spawns(step)) {
            return pending.cells().stream().allMatch(c -> spawns(pending.get(c))) ? null : "spawners_last";
        }
        if (last(cell, step)) {
            return quiet.getAsBoolean() ? null : "runs_out";
        }
        return step.what().equals(HANG) ? hangs(contents.lacking(cell), pending) : null;
    }

    /** A chest that is still to be filled does not open with a block on it, nor does its other half. */
    private boolean opens(Cell chest, Layers pending) {
        String want = targets.get(chest);
        if (want == null || !lidded(want)) {
            return false;
        }
        for (Face face : Face.values()) {
            Cell other = face.step(chest);
            if (face.horizontal() && BlockState.name(want).equals(BlockState.name(targets.getOrDefault(other, BlockState.AIR)))
                    && filling(other, pending)) {
                return true;
            }
        }
        return filling(chest, pending);
    }

    private static boolean lidded(String want) {
        String name = BlockState.name(want);
        return name.endsWith("chest") || name.endsWith("shulker_box");
    }

    private boolean filling(Cell chest, Layers pending) {
        return pending.containsKey(chest) && !contents.left(chest).isEmpty() && !runsOut(chest);
    }

    private String hangs(Fixture want, Layers pending) {
        if (want == null) {
            return null; // it hangs already, and the cell is about to be read again
        }
        String on = view.state(want.support());
        String own = want.facing() == null ? view.state(want.cell()) : null;
        boolean within = own != null && !BlockState.isAir(own) && !table.replaceable(own); // it stands on a slab, a trapdoor
        if (!within && (on == null || BlockState.isAir(on))) {
            return "no_support";
        }
        boolean painting = want.type().equals(Fixture.PAINTING);
        // Which picture comes up depends on the room there is, so all of the wall comes first, and the frames on it.
        Box round = !painting ? Box.around(List.of(want.cell(), want.cell().offset(0, want.type().equals(Fixture.STAND) ? TALL : 1, 0), want.support()))
                : Box.of(want.cell(), want.support()).grow(PAINTING);
        for (Cell cell : round) {
            Step step = pending.get(cell);
            if (step == null || painting && !onWall(want, cell)) {
                continue;
            }
            boolean hangs = step.kind() == Step.Kind.FILL && HANG.equals(step.what());
            if (step.kind() != Step.Kind.FILL || painting && hangs && !contents.lacking(cell).type().equals(Fixture.PAINTING)) {
                return "blocks_round_it";
            }
        }
        return null;
    }

    /** In the painting's own layer or that of the wall behind it. */
    private static boolean onWall(Fixture painting, Cell cell) {
        Face face = Face.of(painting.facing());
        int off = switch (face.axis()) {
            case 0 -> painting.cell().x() - cell.x();
            case 1 -> painting.cell().y() - cell.y();
            default -> painting.cell().z() - cell.z();
        };
        return off == 0 || off == face.sign();
    }

    /**
     * What the cell is to hold for now: a trapdoor that lies across an armor stand, or across the way it comes down onto
     * what it stands on, is opened for as long as the stand is not there.
     */
    String forNow(Cell cell, String want) {
        if (want == null || !want.contains("_trapdoor[") || !want.contains("open=false")) {
            return want;
        }
        boolean across = want.contains("half=top") && lacksStand(cell);
        for (int down = 1; down <= TALL && !across; down++) {
            across = lacksStand(cell.offset(0, -down, 0));
        }
        return across ? BlockState.parse(want).with("open", "true").toString() : want;
    }

    /** The cells over a stand that hold something else for as long as it is not there. */
    static List<Cell> over(Cell stand) {
        return IntStream.rangeClosed(1, TALL).mapToObj(up -> stand.offset(0, up, 0)).toList();
    }

    private boolean lacksStand(Cell cell) {
        if (!data.containsKey(cell) || contents.done(cell)) {
            return false;
        }
        Fixture lacking = contents.lacking(cell);
        return lacking != null && lacking.type().equals(Fixture.STAND);
    }

    /** How many cells over its own a stand takes up while it is put up from the one above. */
    private static final int TALL = 2;

    /** An armor stand is put up there, for which nobody may be in the way. */
    boolean stands(Cell cell, Step step) {
        return step.kind() == Step.Kind.FILL && HANG.equals(step.what())
                && contents.lacking(cell) != null && contents.lacking(cell).type().equals(Fixture.STAND);
    }

    /** {@code places}: the reach of a hand that puts a block down, or an egg. */
    Verdict reached(ReachWorld world, ReachCheck check, ReachCheck places, Vec eye, Cell cell, Step step) {
        return switch (step.what()) {
            case ANIMAL -> {
                Cell spot = spot(cell);
                if (spot == null) yield Verdict.no("no_room");
                Cell mount = Pen.mount(world, spot);
                yield places.placeFrom(eye, mount, "minecraft:stone", Set.of(mount.offset(0, -1, 0)));
            }
            case SPAWNS -> check.useFrom(eye, cell);
            case INSIDE -> check.fillFrom(eye, cell, contents.left(cell).stream().map(s -> s.slot()).toList());
            case HANG -> {
                Fixture want = contents.lacking(cell);
                yield check.check(eye, new Goal.Reach(want.mount(world.opensToFloor(cell)), Goal.Purpose.HANG, want.side(), Set.of()), Set.of());
            }
            default -> check.check(eye, new Goal.Reach(cell, step.what().equals(FRONT) ? Goal.Purpose.USE_FRONT
                    : Goal.Purpose.USE_BACK, null, Set.of()), Set.of());
        };
    }

    /** The paintings that show another picture than the plan: which one comes up is chance. */
    Map<String, String> otherPictures() {
        Map<String, String> out = new HashMap<>();
        contents.otherPictures().forEach((want, now) -> out.put(want.cell().text(), now.variant()));
        return out;
    }
}
