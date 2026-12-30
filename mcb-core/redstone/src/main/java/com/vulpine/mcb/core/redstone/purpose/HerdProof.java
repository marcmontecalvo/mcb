package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.BlockState;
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
import java.util.function.Predicate;

/**
 * Judges a machine that does nothing unless somebody lives in it: a sheep that eats, bees that fly out, hens that lay, villagers that work or are afraid.
 * It looks who is there, lets in who is missing, from their eggs as a creative player has them, and waits until there is more in the chests.
 */
final class HerdProof extends Proof {
    /** Ticks between two that are let in, so that they do not stand in each other. */
    private static final int APART = 10;
    /** The chests are looked into about once a minute. */
    private static final int LOOK = 1_200;
    /** A night and a day of rain: longer it does not wait for bees to fly. */
    private static final int HOME = 40_000;

    /**
     * Who has to live there.
     *
     * @param type   such as {@code minecraft:sheep}
     * @param count  how many it takes
     * @param floors blocks on top of which one can be let in
     * @param box    where they are
     * @param hides  ticks in which each of them is out of its house once, where one sees it; 0 for those that have none
     * @param mixed  others of their kind live next to it, and nobody can tell them apart: those are not counted
     */
    record Herd(String type, int count, List<Cell> floors, Box box, int hides, boolean mixed) {
        Herd(String type, int count, List<Cell> floors, Box box, int hides) {
            this(type, count, floors, box, hides, false);
        }
    }

    /**
     * What has to come of it.
     *
     * @param name     in words
     * @param is       whether an item is of it: a chest may get other things, too
     * @param stores   the chests it comes into
     * @param patience ticks in which some of it should have come
     * @param lacks    what the drawing leaves out that it needs; empty when it has it all
     */
    record Harvest(String name, Predicate<String> is, List<Cell> stores, int patience, String lacks) {}

    private final Scene scene;
    private final Herd herd;
    private final Harvest harvest;
    private final List<Cell> levers;
    private final Map<Cell, Map<String, Integer>> had = new LinkedHashMap<>();
    private final Map<String, Integer> gains = new TreeMap<>();
    private final Set<Cell> hidden = new HashSet<>();
    private final Set<String> seen = new HashSet<>();
    private final Deque<Cell> floors = new ArrayDeque<>();
    private Runnable skip;
    private String shut = "";
    private int alive, before, hatched, waited;
    /** The levers that say off as it finds them. */
    private final Set<Cell> off = new HashSet<>();
    private boolean again;
    private Set<Cell> hives = Set.of();
    /** One of the hives was full once. */
    private boolean ripe;

    /** @param levers what may start or stop it; none when it runs by itself */
    HerdProof(Scene scene, Herd herd, Harvest harvest, Collection<Cell> levers) {
        super(scene.world());
        this.scene = scene;
        this.herd = herd;
        this.harvest = harvest;
        this.levers = List.copyOf(levers);
        floors.addAll(herd.floors());
    }

    /** It is asked for something only once one of these is full. */
    HerdProof filling(Collection<Cell> hives) {
        this.hives = Set.copyOf(hives);
        return this;
    }

    @Override
    protected void begin() {
        look(new ArrayDeque<>(harvest.stores()), true, () -> {
            if (had.isEmpty()) closed();
            else if (herd.mixed()) let();
            else if (herd.hides() > 0) watch(HOME, scene::fine, this::count); // at night and in the rain they are all in there
            else count();
        });
    }

    @Override
    protected void see() {
        ripe = ripe || hives.stream().anyMatch(c -> "5".equals(BlockState.property(String.valueOf(scene.world().state(c)), "honey_level")));
        Box box = herd.box();
        Cell size = box.size();
        double far = Math.max(size.x(), Math.max(size.y(), size.z()));
        alive = 0;
        for (Entity e : scene.entities().near(box.min().offset(size.x() / 2, size.y() / 2, size.z() / 2), far)) {
            if (!e.type().equals(herd.type()) || e.has(Entity.BABY) || !box.contains(e.cell())) continue;
            seen.add(e.uuid());
            alive++;
        }
    }

    // ---- who lives there

    private void count() {
        // one that comes out of its house again is another one to the game
        seen.clear();
        watch(Math.max(1, herd.hides()), () -> seen.size() >= herd.count(), this::settle);
    }

    private void settle() {
        before = seen.size();
        let();
    }

    private void let() {
        if (before + hatched >= herd.count() || floors.isEmpty()) {
            if (before + hatched == 0) {
                if (shut.isEmpty()) shut = "nobody sees where one could be let in";
                // those that have a house may sit in it
                if (herd.hides() == 0 || herd.mixed()) {
                    nobody();
                    return;
                }
            }
            run();
            return;
        }
        Cell floor = floors.poll();
        ask(Act.HATCH, floor, Map.of(herd.type() + "_spawn_egg", 1), inside -> {
            hatched++;
            // who shares a house comes to the same one: it is full much sooner
            if (herd.hides() > 0) floors.addFirst(floor);
            else floors.addLast(floor);
            watch(APART, () -> false, this::let);
        });
    }

    private void nobody() {
        end(Verdict.UNSURE, "no " + said(herd.type()) + " lives there, and " + shut);
    }

    // ---- what comes of it

    /** With all levers on, and then with all off: one of the two runs it. */
    private void run() {
        if (!again) levers.stream().filter(c -> !said(c)).forEach(off::add);
        boolean on = !again;
        turn(new ArrayDeque<>(levers.stream().filter(c -> said(c) != on).toList()), () -> {
            waited = 0;
            rest();
        });
    }

    /** What a lever says now. */
    private boolean said(Cell lever) {
        return "true".equals(BlockState.property(String.valueOf(scene.world().state(lever)), "powered"));
    }

    private void rest() {
        int some = Math.min(LOOK, harvest.patience() - waited);
        waited += some;
        watch(some, () -> false, this::sum);
    }

    private void turn(Deque<Cell> left, Runnable then) {
        Cell c = left.poll();
        if (c == null) then.run();
        else ask(Act.USE, c, Map.of(), inside -> turn(left, then));
    }

    private void sum() {
        gains.clear();
        look(new ArrayDeque<>(harvest.stores()), false, () -> {
            gains.entrySet().removeIf(e -> e.getValue() <= 0 || !harvest.is().test(e.getKey()));
            if (gains.isEmpty() && waited < harvest.patience() && !gone()) rest();
            else if (gains.isEmpty() && !again && !levers.isEmpty() && !gone()) {
                again = true;
                run();
            } else {
                // the levers as they were
                turn(new ArrayDeque<>(levers.stream().filter(c -> said(c) == off.contains(c)).toList()), this::tell);
            }
        });
    }

    /** Whoever was let in is dead or got away; where they hide nobody can say that. */
    private boolean gone() {
        return herd.hides() == 0 && alive == 0;
    }

    private void tell() {
        if (!gains.isEmpty()) {
            end(Verdict.WORKS, who() + "it stored " + String.join(" and ", gains.entrySet().stream().map(e -> e.getValue() + " " + said(e.getKey())).toList()));
        } else if (!hidden.isEmpty()) closed();
        else if (gone()) end(Verdict.FAILS, who().replaceFirst(", and $", "") + (before + hatched == 1 ? " and is gone" : " and are gone"));
        else if (before + hatched == 0 && seen.isEmpty()) nobody();
        else {
            String nothing = who() + "no " + harvest.name() + " came into its chest in " + harvest.patience() / LOOK + " minutes";
            String lacks = harvest.lacks().isEmpty() && !hives.isEmpty() && !ripe ? "no hive was full in that time" : harvest.lacks();
            end(lacks.isEmpty() ? Verdict.FAILS : Verdict.UNSURE, nothing + (lacks.isEmpty() ? "" : ": " + lacks));
        }
    }

    private void closed() {
        end(Verdict.UNSURE, "nobody could look into its chests at " + String.join(" and ", hidden.stream().sorted().map(Cell::text).toList()));
    }

    /** Who was there, for the start of a sentence. */
    private String who() {
        if (before + hatched == 0) return "nobody saw a " + said(herd.type()) + " there, and ";
        String own = before == 0 ? "" : many(before) + (before == 1 ? " lives there" : " live there"), let = hatched == 0 ? "" : (before == 0 ? many(hatched) : hatched) + (hatched == 1 ? " was let in" : " were let in");
        return own + (own.isEmpty() || let.isEmpty() ? "" : " and ") + let + ", and ";
    }

    private String many(int n) {
        String name = said(herd.type());
        return n + " " + name + (n == 1 || name.equals("sheep") ? "" : "s");
    }

    // ---- hands

    @Override
    protected void missed(Turn was, String why) {
        switch (was.act()) {
            case LOOK -> {
                hidden.add(was.cell());
                skip.run();
            }
            // the next place may do
            case HATCH -> {
                shut = "nobody could let one in: " + why;
                let();
            }
            default -> super.missed(was, why);
        }
    }

    private void look(Deque<Cell> places, boolean first, Runnable then) {
        Cell c = places.poll();
        if (c == null) {
            then.run();
            return;
        }
        skip = () -> look(places, first, then);
        ask(Act.LOOK, c, Map.of(), inside -> {
            if (first) had.put(c, count(inside));
            else if (had.containsKey(c)) count(inside).forEach((item, n) -> gains.merge(item, n - had.get(c).getOrDefault(item, 0), Integer::sum));
            skip.run();
        });
    }
}
