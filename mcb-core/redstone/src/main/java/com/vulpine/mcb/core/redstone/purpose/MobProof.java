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
import java.util.function.BooleanSupplier;

/**
 * Lets some mobs into what kills them, from their eggs as a creative player has them, and looks whether what they drop comes into the chests.
 * Where nobody has eggs or gets to the place it waits for those that come by themselves. A spawner makes them itself, as long as somebody stands near.
 */
final class MobProof extends Proof {
    /** Ticks between two of them, so that they do not stand in each other. */
    private static final int APART = 10;
    /** Waiting for mobs that come by themselves: five minutes. */
    private static final int ALONE = 6_000;
    private static final int LOOKS = 4;
    /** Ticks in which a spawner has made some, three times over; and those after which one from an egg is gone in a peaceful world. */
    private static final int MAKES = 2_400, GOES = 40;

    private final Scene scene;
    private final Cell floor;
    private final String mob;
    private final int mobs;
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
    private Cell spawner;

    /**
     * @param floor    what the mobs are put on top of; null when the drawing shows no place where one would get to its end
     * @param mob      which ones, such as {@code minecraft:zombie}
     * @param mobs     how many: enough of them that some drop something
     * @param box      where they are while they live
     * @param patience ticks until the last of them should be dead and what it dropped in the chest
     */
    MobProof(Scene scene, Cell floor, String mob, int mobs, Box box, Collection<Cell> stores, int patience) {
        super(scene.world());
        this.scene = scene;
        this.floor = floor;
        this.mob = mob;
        this.mobs = mobs;
        this.box = box;
        this.stores = List.copyOf(stores);
        this.patience = patience;
    }

    /** They come out of that spawner. Without chests it is enough that they come. */
    MobProof from(Cell spawner) {
        this.spawner = spawner;
        return this;
    }

    @Override
    protected void begin() {
        if (spawner != null) look(new ArrayDeque<>(stores), true, () -> stand(MAKES, () -> seen.size() >= mobs, this::made));
        else look(new ArrayDeque<>(stores), true, floor == null ? () -> alone("nobody sees where one could be put in") : this::hatch);
    }

    @Override
    protected void see() {
        Cell size = box.size();
        double far = Math.max(size.x(), Math.max(size.y(), size.z()));
        Set<String> now = new HashSet<>();
        for (Entity e : scene.entities().near(box.min().offset(size.x() / 2, size.y() / 2, size.z() / 2), far)) {
            if (!e.player() && e.bodyId() == null && box.contains(e.cell()) && (spawner == null || e.type().equals(mob))) now.add(e.uuid());
        }
        seen.addAll(now);
        alive = now;
    }

    // ---- out of a spawner

    /** Whoever looked into a chest may be too far from it now. */
    private void stand(int ticks, BooleanSupplier until, Runnable then) {
        ask(Act.STAND, spawner, Map.of(), inside -> watch(ticks, until, then));
    }

    private void made() {
        if (seen.isEmpty()) none();
        else if (stores.isEmpty()) end(Verdict.WORKS, came());
        else stand(patience, () -> false, this::stored);
    }

    private String came() {
        return seen.size() + " " + said(mob) + (seen.size() == 1 ? "" : "s") + " came out of its spawner";
    }

    private void stored() {
        gains.clear();
        look(new ArrayDeque<>(stores), false, () -> {
            gains.values().removeIf(n -> n <= 0);
            if (!gains.isEmpty()) end(Verdict.WORKS, came() + ", and it stored " + gained());
            else if (!hidden.isEmpty()) closed();
            else if (++looks < LOOKS) stand(patience, () -> false, this::stored);
            else end(Verdict.FAILS, came() + ", and nothing of them came into its chest");
        });
    }

    /** It is too light there, or the world is a peaceful one. One from an egg tells which. */
    private void none() {
        String nothing = "nothing came out of its spawner in " + MAKES / 1_200 + " minutes";
        shut = nothing + ", and nobody could tell whether the world is peaceful";
        if (floor == null) end(Verdict.UNSURE, shut);
        else ask(Act.HATCH, floor, Map.of(mob + "_spawn_egg", 1), inside -> watch(GOES, () -> false, () -> {
            if (alive.isEmpty()) peaceful();
            else end(Verdict.FAILS, nothing);
        }));
    }

    private void peaceful() {
        end(Verdict.UNSURE, "no " + said(mob) + " stays there: the world may be peaceful");
    }

    // ---- from eggs

    private void hatch() {
        if (hatched == mobs) {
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
        } else if (was.act() == Act.HATCH && spawner != null) end(Verdict.UNSURE, shut + ": " + why);
        else if (was.act() == Act.HATCH && hatched == 0) alone("nobody could put one in: " + why);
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

    private String gained() {
        return String.join(" and ", gains.entrySet().stream().map(e -> e.getValue() + " " + said(e.getKey())).toList());
    }

    private void closed() {
        end(Verdict.UNSURE, "nobody could look into its chests at " + String.join(" and ", hidden.stream().sorted().map(Cell::text).toList()));
    }

    private void sum() {
        gains.clear();
        look(new ArrayDeque<>(stores), false, () -> {
            gains.values().removeIf(n -> n <= 0);
            String all = said(mob) + "s";
            if (!gains.isEmpty()) {
                end(Verdict.WORKS, (hatched > 0 ? hatched + " " + all + " went in, and " : "") + "it stored " + gained());
            } else if (!hidden.isEmpty()) {
                closed();
            } else if (hatched > 0 && !seen.isEmpty() && !alive.isEmpty() && ++looks < LOOKS) {
                watch(patience, () -> false, this::sum);
            } else if (seen.isEmpty()) {
                if (hatched > 0) peaceful();
                else end(Verdict.UNSURE, shut + ", and none came by itself in " + ALONE / 1_200 + " minutes");
            } else if (hatched == 0) {
                end(Verdict.UNSURE, shut + ", and of the " + seen.size() + " mobs that were there nothing came into its chest");
            } else {
                end(Verdict.FAILS, alive.isEmpty() ? hatched + " " + all + " died in it, and nothing of them came into its chest" : alive.size() + " of " + hatched + " " + all + " are still alive in it");
            }
        });
    }
}
