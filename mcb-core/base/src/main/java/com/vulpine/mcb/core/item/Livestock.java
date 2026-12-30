package com.vulpine.mcb.core.item;

import com.vulpine.mcb.core.job.CellLists;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Which animals of a template are there. One that was seen in its pen is done for good: it walks about, and may die or be
 * eaten later. Each living animal counts for one of the template's.
 */
public final class Livestock {
    /** How far from its cell an animal is looked for: the size of a large pen. */
    public static final int PEN = 24;

    /** Whether an animal that stands in one cell is in the same pen as the template's. */
    @FunctionalInterface
    public interface Pens {
        boolean holds(Animal want, Cell at);
    }

    private static final class Head {
        private final Animal want;
        private boolean there;
        /** Why nobody brings it; null while somebody may. */
        private String left;

        private Head(Animal want) {
            this.want = want;
        }

        private boolean open() {
            return !there && left == null;
        }
    }

    private final Map<Cell, List<Head>> heads = new TreeMap<>();
    /** The living ones that count already, by uuid. */
    private final Set<String> counted = new HashSet<>();

    public Livestock(Map<Cell, CellData> data) {
        data.forEach((c, d) -> {
            if (!d.animals().isEmpty()) heads.put(c, d.animals().stream().map(Head::new).toList());
        });
    }

    public boolean none() {
        return heads.isEmpty();
    }

    /** Nothing more is to do for the animals of this cell: each is, or was, there, or is left to the owner. */
    public boolean done(Cell c) {
        return heads.getOrDefault(c, List.of()).stream().noneMatch(Head::open);
    }

    /** The first animal of this cell that is still to come; null for none. */
    public Animal lacking(Cell c) {
        for (Head h : heads.getOrDefault(c, List.of())) if (h.open()) return h.want;
        return null;
    }

    /** All that are still to come, in cell order. */
    public List<Animal> lacking() {
        return heads.values().stream().flatMap(Collection::stream).filter(Head::open).map(h -> h.want).toList();
    }

    /** Nobody can bring it: it is left to the owner, and holds nothing up. */
    public void leave(Animal want, String why) {
        for (Head h : heads.getOrDefault(want.cell(), List.of())) {
            if (!h.open() || !h.want.equals(want)) continue;
            h.left = why;
            return;
        }
    }

    /** Those left to the owner, each with its cell and the reason, for a snapshot. */
    public List<Map<String, Object>> left() {
        return heads.values().stream().flatMap(Collection::stream).filter(h -> h.left != null && !h.there)
            .map(h -> Map.<String, Object>of("type", h.want.type(), "cell", h.want.cell().text(), "reason", h.left)).toList();
    }

    /** How many are there, or were. */
    public int there() {
        return (int) heads.values().stream().flatMap(Collection::stream).filter(h -> h.there).count();
    }

    /** This living one counts for one of the template's already. */
    public boolean counted(Entity e) {
        return counted.contains(e.uuid());
    }

    /** Who is in the pens already counts. The cells where that changed anything. */
    public List<Cell> look(EntityView view, Pens pens) {
        List<Cell> changed = new ArrayList<>();
        heads.forEach((c, all) -> {
            for (Head h : all) {
                if (!h.open()) continue;
                Optional<Entity> found = nearest(view, h.want, c, PEN, pens);
                if (found.isEmpty()) continue;
                count(h, found.get());
                if (!changed.contains(c)) changed.add(c);
            }
        });
        return changed;
    }

    /** One was brought, hatched or built for {@code want} and should be near {@code at}: it counts, whether it is found there or not. */
    public void came(Animal want, EntityView view, Cell at) {
        for (Head h : heads.getOrDefault(want.cell(), List.of())) {
            if (!h.open() || !h.want.equals(want)) continue;
            Optional<Entity> done = nearest(view, want, at, 4, (w, cell) -> true);
            done.ifPresent(e -> counted.add(e.uuid()));
            boolean plain = done.isEmpty() && view.near(at, 4).stream().anyMatch(e -> want.treat(e) && !counted(e));
            if (plain) h.left = "not_treated"; // it is there, without its color or untamed
            else h.there = true;
            return;
        }
    }

    private void count(Head h, Entity e) {
        h.there = true;
        counted.add(e.uuid());
    }

    private Optional<Entity> nearest(EntityView view, Animal want, Cell at, double radius, Pens pens) {
        return view.near(at, radius).stream().filter(e -> want.like(e) && !counted(e) && pens.holds(want, e.cell()))
            .min(Comparator.comparingDouble((Entity e) -> square(e, at)).thenComparing(Entity::uuid));
    }

    private static double square(Entity e, Cell at) {
        double dx = e.x() - at.x() - .5, dy = e.y() - at.y(), dz = e.z() - at.z() - .5;
        return dx * dx + dy * dy + dz * dz;
    }

    /** The snow a golem leaves where it walks is none of the build's to clear: it would only come back. No fence is needed for one, so it may be anywhere. */
    public boolean trail(String have) {
        if (have == null || !have.startsWith("minecraft:snow[") || !"1".equals(BlockState.property(have, "layers"))) return false;
        return heads.values().stream().flatMap(Collection::stream).anyMatch(h -> h.want.type().equals(Animal.SNOW_GOLEM));
    }

    /** The grass there may have been eaten by a sheep that has come: it grows back from beside it, and is eaten again. */
    public boolean grazed(Cell c) {
        return heads.values().stream().flatMap(Collection::stream).anyMatch(h -> h.there && h.want.type().equals(Animal.SHEEP) && roams(h, c));
    }

    private static boolean roams(Head h, Cell c) {
        Cell home = h.want.cell();
        return Math.abs(home.x() - c.x()) <= PEN && Math.abs(home.y() - c.y()) <= PEN && Math.abs(home.z() - c.z()) <= PEN;
    }

    /** For the saved job: how many of each cell's animals came ({@code there}), and which living ones they are ({@code counted}). */
    public Map<String, Object> save() {
        Map<String, Object> there = new LinkedHashMap<>();
        heads.forEach((c, all) -> {
            List<Integer> in = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) if (all.get(i).there) in.add(i);
            if (!in.isEmpty()) there.put(c.text(), in);
        });
        return Map.of("there", there, "counted", counted.stream().sorted().toList());
    }

    public void restore(Map<String, Object> saved) {
        CellLists.map(saved.get("there"), "animals.there").forEach((cell, in) -> {
            Cell c;
            try {
                c = Cell.parse(cell);
            } catch (RuntimeException e) {
                throw CellLists.bad("animals.there");
            }
            List<Head> all = heads.getOrDefault(c, List.of());
            for (Object n : CellLists.list(in, "animals.there")) {
                int i = CellLists.whole(n, "animals.there");
                if (i >= 0 && i < all.size()) all.get(i).there = true;
            }
        });
        for (Object id : CellLists.list(saved.get("counted"), "animals.counted")) counted.add(CellLists.text(id, "animals.counted"));
    }
}
