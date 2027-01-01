package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One job's worth of test supply, built on the simulator: a stone floor with chests standing on
 * it, a shared ledger and bodies tracked by it. The ledger only learns chest contents from
 * container results; changing a chest here (or through a SimHuman) behind its back is what makes
 * it stale, as in play.
 */
final class Rig {
    static final String PLANKS = "minecraft:oak_planks";
    static final String ANDESITE = "minecraft:andesite";
    static final Cell NEAR = new Cell(10, 64, 0);
    static final Cell MID = new Cell(20, 64, 0);
    static final Cell FAR = new Cell(30, 64, 0);
    /** Bodies stand on y 64, chests and tables go on y 64 too: the floor is the layer below. */
    static final Box FLOOR = Box.of(new Cell(-5, 63, -5), new Cell(45, 63, 25));

    final ItemFacts facts = ItemFacts.vanilla();
    final SimWorld world = new SimWorld();
    final Simulation sim = new Simulation(world);
    final ClaimTable claims = new ClaimTable();
    final RecipeBook book = RecipeBook.vanilla();
    /** What the ledger's StationSpots asks; tests swap it ({@link #spotsAt}). Default: no free spot. */
    StationSpots spots = (c, f, t) -> Optional.empty();
    /** Every (center, taken) the search was asked with, in order. */
    final List<Set<Cell>> asked = new ArrayList<>();
    final SupplyLedger ledger = new SupplyLedger("job", claims, world, facts, book,
        (c, f, t) -> {
            asked.add(Set.copyOf(t));
            return spots.near(c, f, t);
        });
    /** The tick the harness is in; bodies stamp their calls with it. */
    long now;
    private int placed;

    Rig() {
        world.fill(FLOOR, "minecraft:stone");
    }

    /** The first of {@code cells} that is neither taken nor the body's feet, like reach's search would. */
    Rig spotsAt(Cell... cells) {
        spots = (c, f, taken) -> java.util.Arrays.stream(cells)
            .filter(x -> !taken.contains(x) && !x.equals(f)).findFirst();
        return this;
    }

    static Map<String, Integer> map(Object... kv) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return m;
    }

    /** A simulated body tracked by the ledger, standing in a column west of the chests, 2 cells apart. */
    Seen body(String id) {
        return body(id, new Cell(0, 64, 2 * placed));
    }

    Seen body(String id, Cell feet) {
        placed++;
        Seen b = new Seen(sim.addBody(id, feet), () -> now);
        ledger.track(b);
        return b;
    }

    /** A body that does nothing by itself: the test settles each of its requests. */
    Scripted scripted(String id) {
        Scripted s = new Scripted(this, id);
        ledger.track(s.body);
        return s;
    }

    /** A chest nobody told the ledger about, with these contents. */
    Cell chest(Cell cell, Object... kv) {
        world.putContainer(cell, "minecraft:chest", map(kv));
        return cell;
    }

    /** A chest the ledger has already seen, with its real contents at that moment. */
    Cell known(Cell cell, Object... kv) {
        chest(cell, kv);
        ledger.observe(cell, contents(cell), 0, "earlier");
        return cell;
    }

    /** A chest the job knows the spot of but never opened. */
    Cell unknown(Cell cell, Object... kv) {
        chest(cell, kv);
        ledger.addContainer(cell);
        return cell;
    }

    Map<String, Integer> contents(Cell chest) {
        return world.container(chest).orElseThrow().contents();
    }

    int count(Cell chest, String item) {
        return world.container(chest).orElseThrow().count(item);
    }

    /** Somebody drops items into the chest, unseen by the ledger. */
    void put(Cell chest, String item, int n) {
        world.container(chest).orElseThrow().add(item, n);
    }

    /** Furnaces standing in the world that the job knows of. */
    Rig furnaces(Cell... cells) {
        for (Cell c : cells) {
            world.set(c, "minecraft:furnace");
            ledger.furnaces().note(c);
        }
        return this;
    }

    /** The chest is broken: the world reads air there. */
    void remove(Cell chest) {
        world.set(chest, "minecraft:air");
    }

    Ticker ticker() {
        return new Ticker(t -> now = t, t -> sim.step());
    }

    /** The cell a goal is about: the target of a reach, the first of a stand-on set. */
    static Cell target(Goal goal) {
        return goal instanceof Goal.Reach r ? r.target() : goal instanceof Goal.Near n ? n.centre() : ((Goal.StandOn) goal).cells().first();
    }
}
