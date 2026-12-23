package com.vulpine.mcb.core.item;

import com.vulpine.mcb.core.job.CellLists;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.EntityView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * What is still to go into the containers of a template and onto its signs. A slot that was seen to hold its items is
 * done for the job: hoppers move what they get and furnaces burn it, so what a slot holds later says nothing about the
 * build. What hangs or stands in a cell is looked at again and again instead, since anybody can knock it down; only a
 * minecart that was seen in its place is done for good: it may roll on.
 */
public final class Contents {
    /** One frame, painting, stand or cart of the template and what is there of it. */
    private static final class Hung {
        private final Fixture want;
        private Fixture now;
        private boolean seen;
        /** A body has worked on it, so its load is known. */
        private boolean opened;

        private Hung(Fixture want) {
            this.want = want;
        }

        private boolean done() {
            return want.in(now);
        }
    }

    private final Map<Cell, List<Hung>> hung = new TreeMap<>();

    private static final class Box {
        /** The block was put there empty, or somebody looked at what it holds or says. */
        private boolean known;
        private final List<SlotItem> left;
        private SignText says = SignText.BLANK;

        private Box(List<SlotItem> all) {
            left = new ArrayList<>(all);
        }
    }

    private final Map<Cell, CellData> data;
    /** The containers and signs with something still to do, in cell order. */
    private final Map<Cell, Box> open = new TreeMap<>();

    public Contents(Map<Cell, CellData> data) {
        this.data = data;
        data.forEach((c, d) -> {
            if (asks(d)) open.put(c, new Box(d.slots()));
            if (!d.fixtures().isEmpty()) hung.put(c, d.fixtures().stream().map(Hung::new).toList());
        });
    }

    private static boolean asks(CellData d) {
        return !d.slots().isEmpty() || d.sign() != null;
    }

    /** The containers and signs something is still to go into or onto, or that nobody has looked at yet. */
    public Set<Cell> open() {
        return Collections.unmodifiableSet(open.keySet());
    }

    /** Everything the template puts in or on it is, or was, there. */
    public boolean done(Cell c) {
        return !open.containsKey(c) && hung.getOrDefault(c, List.of()).stream().allMatch(Hung::done);
    }

    /** What it holds or says now is known; until then a body looks before anybody fetches anything for it. */
    public boolean known(Cell c) {
        Box box = open.get(c);
        return box == null || box.known;
    }

    /** What still has to go in, by slot. */
    public List<SlotItem> left(Cell c) {
        Box box = open.get(c);
        return box == null ? List.of() : Collections.unmodifiableList(box.left);
    }

    /** What the sign is to say when it does not yet; null for one that does and for anything else. */
    public SignText sign(Cell c) {
        return open.containsKey(c) ? data.get(c).sign() : null;
    }

    /** What it says now, as far as anybody knows. */
    public SignText says(Cell c) {
        Box box = open.get(c);
        return box == null ? SignText.BLANK : box.says;
    }

    /** The items all that is left takes: what goes in, and a sign's dyes, ink and wax. */
    public Map<String, Integer> cost(Cell c) {
        SignText sign = sign(c);
        return sign == null ? SlotItem.cost(left(c)) : sign.cost(says(c));
    }

    /** What still has to be put up, or to go into or onto what is up. */
    public List<Fixture> lacking() {
        return hung.values().stream().flatMap(List::stream).filter(h -> !h.done()).map(h -> h.want).toList();
    }

    /** The first thing in this cell that still has to go up or lacks something; null for none. */
    public Fixture lacking(Cell c) {
        for (Hung h : hung.getOrDefault(c, List.of())) if (!h.done()) return h.want;
        return null;
    }

    /** Somebody has seen whether it is up. */
    public boolean seen(Fixture want) {
        Hung h = of(want);
        return h != null && h.seen;
    }

    /** A cart that stood there already: what it carries is not known before a body has looked inside. */
    public boolean closed(Fixture want) {
        Hung h = of(want);
        return h != null && h.now != null && !h.opened && !want.slots().isEmpty();
    }

    /** What is there of it; null for nothing. */
    public Fixture now(Fixture want) {
        Hung h = of(want);
        return h == null ? null : h.now;
    }

    /** The paintings that hang with another picture than the template's, and what hangs there: which one comes up is chance. */
    public Map<Fixture, Fixture> otherPictures() {
        Map<Fixture, Fixture> out = new LinkedHashMap<>();
        hung.values().forEach(all -> all.forEach(h -> {
            if (h.want.otherPicture(h.now)) out.put(h.want, h.now);
        }));
        return out;
    }

    private Hung of(Fixture want) {
        for (Hung h : hung.getOrDefault(want.cell(), List.of())) if (h.want.equals(want)) return h;
        return null;
    }

    /** What is in each cell with something to hang or stand, read again. The cells where that changed anything. */
    public List<Cell> look(EntityView view) {
        List<Cell> changed = new ArrayList<>();
        hung.forEach((c, all) -> {
            List<Fixture> there = view.fixtures(c);
            if (there == null) return; // not loaded: what was known stays
            boolean any = false;
            for (Hung h : all) {
                Fixture f = there.stream().filter(t -> t.type().equals(h.want.type()) && Objects.equals(t.facing(), h.want.facing()))
                    .findFirst().orElse(null);
                any |= see(h, f, false);
            }
            if (any) changed.add(c);
        });
        return changed;
    }

    /** A body put it up or worked on it: this is there now, its load too. True when that changes what is to do. */
    public boolean worked(Fixture want, Fixture now) {
        Hung h = of(want);
        return h != null && see(h, now, true);
    }

    private static boolean see(Hung h, Fixture now, boolean inside) {
        Fixture is = now;
        if (h.want.cart() && !inside && h.now != null) {
            is = h.now; // it is or was there, and what went in is not seen from outside
        } else if (h.want.cart() && now != null && h.now != null) {
            // what was in once is done, as in any container: a hopper cart hands it on
            List<SlotItem> held = new ArrayList<>(now.slots());
            h.want.slots().stream().filter(s -> s.in(h.now.slots()) && !s.in(now.slots())).forEach(held::add);
            is = new Fixture(now.type(), now.cell(), null, null, 0, null, now.yaw(), Map.of(), held);
        }
        boolean changed = !h.seen || inside && !h.opened || !Objects.equals(is, h.now);
        h.seen = true;
        h.opened |= inside;
        h.now = is;
        return changed;
    }

    /** The block was put there just now, or is gone: whatever was in it or on it is not any more. */
    public void emptied(Cell c) {
        CellData d = data.get(c);
        if (d == null || !asks(d)) return;
        Box box = new Box(d.slots());
        box.known = true;
        open.put(c, box);
    }

    /** A body saw this in its slots. True when that changes what is to do. */
    public boolean saw(Cell c, Collection<SlotItem> inside) {
        Box box = open.get(c);
        if (box == null || sign(c) != null) return false;
        boolean changed = !box.known | box.left.removeIf(s -> s.in(inside));
        box.known = true;
        if (box.left.isEmpty()) open.remove(c);
        return changed;
    }

    /**
     * What was seen in its place once and is done for good, for the saved job: whole containers and signs ({@code done}),
     * slots of the others ({@code slots}: cell to slot numbers) and minecarts ({@code carts}).
     */
    public Map<String, Object> save() {
        List<Cell> done = new ArrayList<>();
        Map<String, Object> slots = new LinkedHashMap<>();
        data.forEach((c, d) -> {
            if (!asks(d)) return;
            Box box = open.get(c);
            if (box == null) {
                done.add(c);
                return;
            }
            List<Integer> in = d.slots().stream().filter(s -> !box.left.contains(s)).map(SlotItem::slot).toList();
            if (!in.isEmpty()) slots.put(c.text(), in);
        });
        List<Object> carts = new ArrayList<>();
        hung.forEach((c, all) -> {
            for (int i = 0; i < all.size(); i++) {
                Hung h = all.get(i);
                if (!h.want.cart() || h.now == null) continue;
                List<Integer> in = h.want.slots().stream().filter(s -> s.in(h.now.slots())).map(SlotItem::slot).toList();
                carts.add(Map.of("cell", c.text(), "index", i, "yaw", h.now.yaw(), "opened", h.opened, "slots", in));
            }
        });
        return Map.of("done", CellLists.flat(done), "slots", slots, "carts", carts);
    }

    /** Takes over what {@link #save} gave; {@code stands}: the block that was filled is there still, as far as anybody can see. */
    public void restore(Map<String, Object> saved, Predicate<Cell> stands) {
        for (Cell c : CellLists.cells(saved.get("done"), "contents.done")) if (stands.test(c)) open.remove(c);
        CellLists.map(saved.get("slots"), "contents.slots").forEach((cell, in) -> {
            Cell c = cell(cell, "contents.slots");
            Box box = open.get(c);
            if (box == null || !stands.test(c)) return;
            Set<Integer> full = numbers(in, "contents.slots");
            box.left.removeIf(s -> full.contains(s.slot()));
        });
        for (Object o : CellLists.list(saved.get("carts"), "contents.carts")) {
            Map<String, Object> cart = CellLists.map(o, "contents.carts");
            List<Hung> there = hung.getOrDefault(cell(cart.get("cell"), "contents.carts"), List.of());
            int i = CellLists.whole(cart.get("index"), "contents.carts");
            if (i < 0 || i >= there.size() || !there.get(i).want.cart()) continue;
            Hung h = there.get(i);
            Set<Integer> in = numbers(cart.get("slots"), "contents.carts");
            h.now = new Fixture(h.want.type(), h.want.cell(), null, null, 0, null, CellLists.whole(cart.get("yaw"), "contents.carts"),
                Map.of(), h.want.slots().stream().filter(s -> in.contains(s.slot())).toList());
            h.seen = true;
            h.opened = Boolean.TRUE.equals(cart.get("opened"));
        }
    }

    private static Set<Integer> numbers(Object saved, String what) {
        return CellLists.list(saved, what).stream().map(n -> CellLists.whole(n, what)).collect(Collectors.toSet());
    }

    private static Cell cell(Object saved, String what) {
        try {
            return Cell.parse(CellLists.text(saved, what));
        } catch (RuntimeException e) {
            throw CellLists.bad(what);
        }
    }

    /** A body read this on the sign. True when that changes what is to do. */
    public boolean read(Cell c, SignText now) {
        SignText wanted = sign(c);
        if (wanted == null) return false;
        Box box = open.get(c);
        boolean changed = !box.known || !box.says.equals(now);
        box.known = true;
        box.says = now;
        if (wanted.in(now)) open.remove(c);
        return changed;
    }
}
