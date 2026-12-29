package com.vulpine.mcb.core.build.herd;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Livestock;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Pen;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The animals and golems of a survival build, brought one at a time when everything else stands. Golems are built from their
 * blocks. The others come from around the site, on a lead or behind food, and two that are in a pen are bred for more. Whom
 * nobody can bring is left to the owner with the reason ({@link Livestock#left}); it never fails the build.
 */
public final class Herd {
    /** How far a body goes for an animal. */
    static final int SEARCH = 64;
    /** After feeding, an animal breeds again only this much later. */
    private static final long RESTS = 6000;
    /** The same animal fails twice and is left. */
    private static final int TRIES = 2;
    /** One bone in three tames a wolf. */
    private static final int BONES = 8;
    private static final List<Face> WAYS = List.of(Face.SOUTH, Face.EAST, Face.NORTH, Face.WEST);

    private final Livestock stock;
    private final Yard yard;
    private final Map<Animal, Integer> failed = new HashMap<>();
    /** Living ones that would not come. */
    private final Set<String> stubborn = new HashSet<>();
    private final Map<String, Long> bred = new HashMap<>();
    private PenWork errand;
    private Animal wanted;

    private final Consumer<Map<String, Object>> tell;

    /** @param tell hears how each errand ended */
    public Herd(Map<Cell, CellData> data, Yard yard, Consumer<Map<String, Object>> tell) {
        this.stock = new Livestock(data);
        this.tell = tell;
        this.yard = yard;
    }

    public Livestock stock() {
        return stock;
    }

    /** Some of them are still to come. */
    public boolean open() {
        return !stock.none() && !stock.lacking().isEmpty();
    }

    /** A body is on it. */
    public boolean busy() {
        settle();
        return errand != null;
    }

    /** What this body is to do next; null when nobody can bring any more, all of whom are then {@link Livestock#left}. */
    public Task next(Body body, long tick) {
        settle();
        if (errand != null) throw new IllegalStateException("one at a time");
        ReachWorld world = yard.reach().get();
        Map<Animal, Pen> pens = new HashMap<>();
        stock.look(yard.entities(), (want, at) -> pens.computeIfAbsent(want, w -> Pen.of(world, w, Livestock.PEN)).holds(at));
        for (Animal want : stock.lacking().stream().sorted(Comparator.comparing(Animal::built).thenComparing(a -> a.type().equals(Animal.SNOW_GOLEM))).toList()) {
            String why = plan(want, pens.computeIfAbsent(want, w -> Pen.of(world, w, Livestock.PEN)), world, body, tick);
            if (errand != null) {
                wanted = want;
                return errand;
            }
            stock.leave(want, why);
        }
        return null;
    }

    private void settle() {
        if (errand == null || errand.running()) return;
        String why = errand.reason();
        tell.accept(Map.of("animal", wanted.type(), "cell", wanted.cell().text(), "by", errand.getClass().getSimpleName(), "result", why.isEmpty() ? "done" : why));
        if (!why.isEmpty() && !why.equals("cancelled")) {
            if (errand instanceof BringAnimal bring && !why.equals(PenWork.SLIPPED_OUT)) stubborn.add(bring.uuid());
            if (failed.merge(wanted, 1, Integer::sum) >= TRIES) stock.leave(wanted, why);
        }
        errand = null;
    }

    /** Sets {@link #errand}, or says why nobody can bring it. */
    private String plan(Animal want, Pen pen, ReachWorld world, Body body, long tick) {
        if (pen.cells().isEmpty()) return "no_room";
        if (want.built()) return golem(want, pen, world, body, tick);
        if (want.moves() == Animal.Moves.SWIMS) return "comes_by_itself_or_in_a_bucket";
        if (!want.led()) return "yours_to_bring";
        if (!pen.open() && pen.gates().isEmpty()) return "no_gate";
        Optional<String> food = want.feed().stream().filter(f -> has(body, f, 2, tick)).findFirst();
        if (food.isPresent()) {
            List<Entity> pair = yard.entities().near(want.cell(), Livestock.PEN).stream()
                .filter(e -> e.type().equals(want.type()) && !e.has(Entity.BABY) && pen.holds(e.cell()) && tick - bred.getOrDefault(e.uuid(), -RESTS) >= RESTS)
                .limit(2).toList();
            if (pair.size() == 2) {
                pair.forEach(e -> bred.put(e.uuid(), tick));
                errand = new BreedPair(yard, body, pen, stock, want, pair, food.get(),
                    pair.stream().anyMatch(want::treat) ? treats(want, body, tick) : 0);
                return "";
            }
        }
        String tool = has(body, Animal.LEAD, 1, tick) ? Animal.LEAD : want.feed().stream().filter(f -> has(body, f, 1, tick)).findFirst().orElse(null);
        if (tool == null) return "no_lead";
        Optional<Entity> found = around(want, pen, world);
        if (found.isEmpty()) {
            tell.accept(Map.of("animal", want.type(), "cell", want.cell().text(), "by", "search", "result", "none_near", "seen",
                yard.entities().near(want.cell(), SEARCH).stream().filter(e -> e.type().equals(want.type())).map(e -> e.cell().text() + " " + e.traits()
                    + (pen.holds(e.cell()) ? " in the pen" : "") + (stock.counted(e) ? " counted" : "") + (stubborn.contains(e.uuid()) ? " stubborn" : "")).toList()));
            return "none_near";
        }
        // a horse is wider than a gate
        if (found.get().width() > 1 && !pen.open() && pen.gates().stream().noneMatch(a -> pen.gates().stream().anyMatch(b -> a.distanceSquared(b) == 1))) {
            return "gate_too_narrow";
        }
        int treat = want.treat(found.get()) ? treats(want, body, tick) : 0;
        errand = new BringAnimal(yard, body, pen, stock, want, found.get(), tool, treat);
        return "";
    }

    /** How much of what is used on the animal is taken along: one dye, and as many bones as there are up to {@link #BONES}. */
    private int treats(Animal want, Body body, long tick) {
        int n = want.item().endsWith("_dye") ? 1 : BONES;
        while (n > 0 && !has(body, want.item(), n, tick)) n--;
        return n;
    }

    private boolean has(Body body, String item, int count, long tick) {
        return yard.ledger().cannotGet(body.id(), Map.of(item, count), tick).isEmpty();
    }

    /** The nearest one that is nobody's: grown, without a name or a lead, and not fenced in. One that has the color already is best. */
    private Optional<Entity> around(Animal want, Pen pen, ReachWorld world) {
        return yard.entities().near(want.cell(), SEARCH).stream()
            .filter(e -> e.type().equals(want.type()) && !e.has(Entity.BABY) && !e.has(Entity.TAMED) && !e.has(Entity.LEASHED) && !e.named()
                && !stock.counted(e) && !stubborn.contains(e.uuid()) && (pen.open() || !pen.holds(e.cell())))
            .sorted(Comparator.comparing((Entity e) -> want.treat(e)).thenComparingDouble(e -> square(e, want.cell())).thenComparing(Entity::uuid))
            .filter(e -> Pen.of(world, new Animal(want.type(), e.cell(), null), Livestock.PEN).open()).findFirst();
    }

    private static double square(Entity e, Cell c) {
        double dx = e.x() - c.x(), dy = e.y() - c.y(), dz = e.z() - c.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private String golem(Animal want, Pen pen, ReachWorld world, Body body, long tick) {
        Map<String, Integer> items = BuildGolem.items(want);
        if (!yard.ledger().cannotGet(body.id(), items, tick).isEmpty()) return "missing_blocks";
        List<Entity> near = yard.entities().near(want.cell(), Livestock.PEN);
        Optional<Map<Cell, String>> layout = pen.cells().stream().flatMap(c -> WAYS.stream().filter(way -> fits(want, c, way, world))
            .map(way -> want.blocks(c, way.dx, way.dz))).filter(l -> near.stream().noneMatch(e -> e.bodyId() == null && l.keySet().stream().anyMatch(c -> over(e, c))))
            .findFirst();
        if (layout.isEmpty()) return "no_room";
        errand = new BuildGolem(yard, body, pen, stock, want, layout.get());
        return "";
    }

    /** The animal stands in the cell, or reaches into it. */
    private static boolean over(Entity e, Cell c) {
        double wide = e.width() / 2 + .5;
        return Math.abs(e.x() - c.x() - .5) < wide && Math.abs(e.z() - c.z() - .5) < wide && Math.abs(e.y() - c.y()) < 1;
    }

    /** Its blocks go into air on a floor, and beside an iron golem's head and foot there is nothing. */
    private static boolean fits(Animal want, Cell at, Face way, ReachWorld world) {
        Set<Cell> free = new HashSet<>(want.blocks(at, way.dx, way.dz).keySet());
        for (Cell c : free) if (world.collision(c.offset(0, -1, 0)).isEmpty()) return false;
        if (want.type().equals(Animal.IRON_GOLEM)) {
            for (int along = 0; along <= 2; along += 2) {
                for (int side = -1; side <= 1; side += 2) free.add(at.offset(along * way.dx + side * way.dz, 0, along * way.dz + side * way.dx));
            }
        }
        return free.stream().allMatch(c -> world.state(c) != null && BlockState.isAir(world.state(c)));
    }
}
