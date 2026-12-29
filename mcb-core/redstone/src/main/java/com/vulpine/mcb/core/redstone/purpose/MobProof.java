package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Lets some mobs into what kills them, from their eggs as a creative player has them, and looks whether what they drop comes into the chests.
 * Where nobody has eggs or gets to the place it waits for those that come by themselves.
 */
final class MobProof extends Proof {
    /** Enough of them that some drop something. */
    static final int MOBS = 6;
    /** Ticks between two of them, so that they do not stand in each other. */
    private static final int APART = 10;
    /** Waiting for mobs that come by themselves: five minutes. */
    private static final int ALONE = 6_000;
    private static final int LOOKS = 4;

    private final Scene scene;
    private final Cell floor;
    private final String mob;
    private final Box box;
    private final List<Cell> stores;
    private final int patience;
    private final Map<Cell, Map<String, Integer>> had = new LinkedHashMap<>();
    private final Map<String, Integer> gains = new TreeMap<>();
    private final Set<Cell> hidden = new HashSet<>();
    private final Set<String> seen = new HashSet<>();
    private Set<String> alive = Set.of();
    private Runnable looking;
    private String shut = "";
    private int hatched, looks;

    /**
     * @param floor    what the mobs are put on top of; null when the drawing shows no place where one would get to its end
     * @param mob      which ones, such as {@code minecraft:zombie}
     * @param box      where they are while they live
     * @param patience ticks until the last of them should be dead and what it dropped in the chest
     */
    MobProof(Scene scene, Cell floor, String mob, Box box, Collection<Cell> stores, int patience) {
        super(scene.world());
        this.scene = scene;
        this.floor = floor;
        this.mob = mob;
        this.box = box;
        this.stores = List.copyOf(stores);
        this.patience = patience;
    }

    @Override
    protected void begin() {
        look(new ArrayDeque<>(stores), true, floor == null ? () -> alone("nobody sees where one could be put in") : this::hatch);
    }

    @Override
    protected void see() {
        Cell size = box.size();
        double far = Math.max(size.x(), Math.max(size.y(), size.z()));
        Set<String> now = new HashSet<>();
        for (Entity e : scene.entities().near(box.min().offset(size.x() / 2, size.y() / 2, size.z() / 2), far)) {
            if (!e.player() && e.bodyId() == null && box.contains(e.cell())) now.add(e.uuid());
        }
        seen.addAll(now);
        alive = now;
    }

    private void hatch() {
        if (hatched == MOBS) {
            watch(patience, () -> false, this::sum);
            return;
        }
        ask(Act.HATCH, floor, Map.of(mob + "_spawn_egg", 1), inside -> {
            hatched++;
            watch(APART, () -> false, this::hatch);
        });
    }

    private void alone(String why) {
        shut = why;
        watch(ALONE, () -> false, this::sum);
    }

    @Override
    protected void missed(Turn was, String why) {
        if (was.act() == Act.LOOK) {
            hidden.add(was.cell());
            looking.run();
        } else if (was.act() == Act.HATCH && hatched == 0) alone("nobody could put one in: " + why);
        else if (was.act() == Act.HATCH) watch(patience, () -> false, this::sum);
        else super.missed(was, why);
    }

    private void look(Deque<Cell> places, boolean first, Runnable then) {
        Cell c = places.poll();
        if (c == null) {
            then.run();
            return;
        }
        looking = () -> look(places, first, then);
        ask(Act.LOOK, c, Map.of(), inside -> {
            if (first) had.put(c, count(inside));
            else if (had.containsKey(c)) count(inside).forEach((item, n) -> gains.merge(item, n - had.get(c).getOrDefault(item, 0), Integer::sum));
            looking.run();
        });
    }

    private void sum() {
        gains.clear();
        look(new ArrayDeque<>(stores), false, () -> {
            gains.values().removeIf(n -> n <= 0);
            String mobs = said(mob) + "s";
            if (!gains.isEmpty()) {
                end(Verdict.WORKS, (hatched > 0 ? hatched + " " + mobs + " went in, and " : "") + "it stored " + String.join(" and ", gains.entrySet().stream().map(e -> e.getValue() + " " + said(e.getKey())).toList()));
            } else if (!hidden.isEmpty()) {
                end(Verdict.UNSURE, "nobody could look into its chests at " + String.join(" and ", hidden.stream().sorted().map(Cell::text).toList()));
            } else if (hatched > 0 && !seen.isEmpty() && !alive.isEmpty() && ++looks < LOOKS) {
                watch(patience, () -> false, this::sum);
            } else if (seen.isEmpty()) {
                end(Verdict.UNSURE, hatched > 0 ? "no " + said(mob) + " stays there: the world may be peaceful" : shut + ", and none came by itself in " + ALONE / 1_200 + " minutes");
            } else if (hatched == 0) {
                end(Verdict.UNSURE, shut + ", and of the " + seen.size() + " mobs that were there nothing came into its chest");
            } else {
                end(Verdict.FAILS, alive.isEmpty() ? hatched + " " + mobs + " died in it, and nothing of them came into its chest" : alive.size() + " of " + hatched + " " + mobs + " are still alive in it");
            }
        });
    }
}
