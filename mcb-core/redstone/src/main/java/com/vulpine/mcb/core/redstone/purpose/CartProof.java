package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/** Puts something into a cart whose hoppers lead to no chest, such as one that feeds furnaces, and looks whether it comes back empty. */
final class CartProof extends SwitchProof {
    /** Ticks after which a cart that has not moved on stands. */
    private static final int STANDS = 40;
    private static final int LOOKS = 4;
    /** Blocks a cart rolls until it rests against something. */
    private static final int SETTLES = 2;
    /** All that goes into a hopper cart: some leave only when they have enough on board. */
    private static final int FULL = 5 * 64;

    private final Scene scene;
    private final List<Cell> track;
    private final Cell chest;
    private final String type, item;
    private final int patience;
    private int count;
    private Cell at, start, last;
    private int rested, looks, farthest;

    /**
     * @param track where the cart runs, first the rail one is put on when there is none
     * @param type  that one
     * @param chest what it is loaded from; null when somebody puts things into the cart itself
     */
    CartProof(Scene scene, List<Cell> levers, List<Cell> track, String type, Cell chest, String item, int count, int patience) {
        super(scene.world(), levers, List.of());
        this.scene = scene;
        this.track = List.copyOf(track);
        last = track.getFirst();
        this.type = type;
        this.chest = chest;
        this.item = item;
        this.count = count;
        this.patience = patience;
    }

    /** Where a cart is on that track now: of several the one nearest to {@code last}, where it was. Null when there is none. */
    static Cell cart(Scene scene, List<Cell> track, Cell last) {
        Cell near = null;
        for (Cell c : track) {
            List<Fixture> there = scene.entities().fixtures(c);
            if (there == null || there.stream().noneMatch(Fixture::cart)) continue;
            if (near == null || far(c, last) < far(near, last)) near = c;
        }
        return near;
    }

    private static int far(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z());
    }

    @Override
    protected void see() {
        super.see();
        Cell now = cart(scene, track, last);
        if (now != null) last = now;
        rested = now != null && now.equals(at) ? rested + 1 : 0;
        at = now;
        if (now != null && start != null) farthest = Math.max(farthest, far(now, start));
    }

    @Override
    protected void begin() {
        throwAll(new ArrayDeque<>(switches), () -> {
            Cell on = cart(scene, track, last);
            if (on == null) ask(Act.PUT, track.getFirst(), Map.of(type, 1), inside -> load());
            else load();
        });
    }

    private void throwAll(Deque<Cell> levers, Runnable then) {
        if (levers.isEmpty()) then.run();
        else use(levers.poll(), () -> throwAll(levers, then));
    }

    private void load() {
        watch(patience, () -> rested >= STANDS, () -> {
            start = at == null ? track.getFirst() : at;
            put(count);
        });
    }

    private void put(int more) {
        ask(Act.PUT, chest != null ? chest : start, Map.of(item, more), inside -> {
            rested = 0;
            watch(patience, () -> false, this::check);
        });
    }

    private void check() {
        watch(patience, () -> rested >= STANDS, () -> {
            if (at == null) {
                finish(Verdict.FAILS, "its cart is gone from the track");
                return;
            }
            if (chest == null) inCart(0);
            else ask(Act.LOOK, chest, Map.of(), inside -> inCart(count(inside).getOrDefault(item, 0)));
        });
    }

    private void inCart(int waiting) {
        // it may have left while somebody looked into the chest
        watch(patience, () -> rested >= STANDS, () -> {
            ask(Act.LOOK, at == null ? start : at, Map.of(), inside -> {
                int left = waiting + count(inside).getOrDefault(item, 0);
                if (left == 0) finish(Verdict.WORKS, "its hoppers took " + count + " " + said(item) + " out of the cart" + (farthest > SETTLES ? ", which ran up to " + farthest + " blocks for that" : ""));
                else if (++looks < LOOKS) watch(patience, () -> false, this::check);
                else if (farthest <= SETTLES && count < FULL) {
                    int more = FULL - count;
                    count = FULL;
                    looks = 0;
                    put(more);
                }
                else finish(Verdict.FAILS, left + " of " + count + " " + said(item) + " are still in the cart" + (chest == null ? "" : " or the chest over it") + (farthest <= SETTLES ? ", which does not leave" : ""));
            });
        });
    }

    private void finish(Verdict verdict, String saw) {
        throwAll(new ArrayDeque<>(switches), () -> end(verdict, saw));
    }
}
