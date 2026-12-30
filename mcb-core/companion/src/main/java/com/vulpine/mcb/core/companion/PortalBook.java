package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The nether portals bodies went through and where each came out, shared by all of them: how a body finds its way back.
 * Thread-safe; the listener runs outside the lock.
 */
public final class PortalBook {
    /** Cells of one dimension this close are the same portal. */
    static final double SAME = 4;

    /** A portal, by a cell inside it. */
    public record Gate(String dimension, Cell cell) {
        boolean same(Gate other) {
            return dimension.equals(other.dimension) && apart(cell, other.cell) <= SAME;
        }
    }

    /** Who steps into {@code from} comes out at {@code to}; {@code seen} is false for a way back nobody has gone yet. */
    public record Link(Gate from, Gate to, boolean seen) {}

    private final List<Link> links = new ArrayList<>();
    private volatile Runnable onChange = () -> {};

    /** Called after every change (not after {@link #load}). */
    public void onChange(Runnable listener) {
        onChange = listener == null ? () -> {} : listener;
    }

    /** A body went in at {@code from} and came out at {@code to}. The way back is taken to be the same until one has gone it. */
    public void crossed(Gate from, Gate to) {
        boolean changed;
        synchronized (this) {
            changed = put(new Link(from, to, true));
            if (links.stream().noneMatch(l -> l.from.same(to))) changed |= put(new Link(to, from, false));
        }
        if (changed) onChange.run();
    }

    private boolean put(Link link) {
        for (Link l : links) if (l.from.same(link.from) && l.to.same(link.to) && l.seen == link.seen) return false;
        links.removeIf(l -> l.from.same(link.from));
        links.add(link);
        return true;
    }

    /** The portals known in one dimension that lead to the other. */
    public synchronized List<Link> from(String dimension, String to) {
        return links.stream().filter(l -> l.from.dimension.equals(dimension) && l.to.dimension.equals(to)).toList();
    }

    /** The portal is gone: what led in or out of it is not known any more. */
    public void forget(Gate gate) {
        boolean changed;
        synchronized (this) {
            changed = links.removeIf(l -> l.from.same(gate) || l.to.same(gate));
        }
        if (changed) onChange.run();
    }

    static double apart(Cell a, Cell b) {
        double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** The links as plain data, for a file: what {@link #load} reads back. */
    public synchronized Map<String, Object> save() {
        return Map.of("version", 1, "links", links.stream().map(l -> {
            var one = new LinkedHashMap<String, Object>();
            one.put("from", plain(l.from));
            one.put("to", plain(l.to));
            one.put("seen", l.seen);
            return one;
        }).toList());
    }

    private static Map<String, Object> plain(Gate g) {
        var out = new LinkedHashMap<String, Object>();
        out.put("dimension", g.dimension);
        out.put("pos", List.of(g.cell.x(), g.cell.y(), g.cell.z()));
        return out;
    }

    /** Restores what {@link #save} wrote (numbers may be doubles). A link it cannot read is skipped. Tells no listener. */
    public synchronized void load(Map<String, ?> saved) {
        if (!(saved.get("links") instanceof List<?> entries)) return;
        for (Object o : entries) {
            if (!(o instanceof Map<?, ?> m)) continue;
            Gate from = gate(m.get("from")), to = gate(m.get("to"));
            if (from != null && to != null) links.add(new Link(from, to, !Boolean.FALSE.equals(m.get("seen"))));
        }
    }

    private static Gate gate(Object o) {
        if (!(o instanceof Map<?, ?> m) || !(m.get("dimension") instanceof String dimension) || !(m.get("pos") instanceof List<?> at) || at.size() != 3
                || !(at.get(0) instanceof Number x) || !(at.get(1) instanceof Number y) || !(at.get(2) instanceof Number z)) return null;
        return new Gate(dimension, new Cell(x.intValue(), y.intValue(), z.intValue()));
    }
}
