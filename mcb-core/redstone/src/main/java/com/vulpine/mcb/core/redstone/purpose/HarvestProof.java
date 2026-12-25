package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Runs what makes something, or waits until it runs by itself, and looks whether there is more in its chests afterwards.
 */
final class HarvestProof extends SwitchProof {
    /** Ticks from the cut until what was cut is in the chest. */
    private static final int STORED = 400;

    private final List<Cell> plants, stores;
    private final Set<String> spent;
    private final int patience;
    private final String lacks;
    private final Map<Cell, Map<String, Integer>> had = new LinkedHashMap<>();
    private final Map<String, Integer> gains = new TreeMap<>();
    private final List<String> hidden = new ArrayList<>();
    private Runnable looking;
    private boolean grown, cut, running, counting, again;
    private final DropView drops;
    private final Box ground;
    private final Set<String> lying = new HashSet<>();

    /**
     * @param switches what starts it; none when it runs by itself
     * @param plants   where something grows that is cut there; the trial waits for that. Empty when that is not to be seen
     * @param stores   the chests it fills; empty when it leaves what it made lying in {@code ground}
     * @param lacks    what the drawing leaves out that it needs, so that nothing can come of it; empty when it has it all
     * @param spent    what it uses up, which is no harvest
     */
    HarvestProof(WorldView world, DropView drops, Box ground, List<Cell> switches, Collection<Cell> plants, Collection<Cell> stores, Set<String> spent, int patience, String lacks) {
        super(world, switches, List.of());
        this.drops = drops;
        this.ground = ground;
        this.plants = List.copyOf(plants);
        this.stores = List.copyOf(stores);
        this.spent = spent;
        this.patience = patience;
        this.lacks = lacks;
    }

    @Override
    protected void see() {
        super.see();
        boolean now = plants.stream().anyMatch(c -> plant(String.valueOf(world.state(c))));
        cut |= grown && !now;
        grown = now;
        if (stores.isEmpty() && running) lying();
    }

    private void lying() {
        Cell size = ground.size();
        double far = Math.max(size.x(), Math.max(size.y(), size.z()));
        for (Drop d : drops.near(ground.min().offset(size.x() / 2, size.y() / 2, size.z() / 2), far)) {
            // what lies there from the start is no harvest
            if (ground.contains(d.cell()) && lying.add(d.uuid()) && counting) gains.merge(d.item(), d.count(), Integer::sum);
        }
    }

    static boolean plant(String state) {
        String name = Drawing.bare(state);
        return Set.of("sugar_cane", "bamboo", "cactus", "kelp", "kelp_plant", "melon", "pumpkin").contains(name);
    }

    @Override
    protected void begin() {
        look(new ArrayDeque<>(stores), true, () -> {
            running = true;
            if (stores.isEmpty()) lying();
            counting = true;
            begun();
        });
    }

    private void begun() {
        start(new ArrayDeque<>(switches), () -> {
            cut = false;
            watch(patience, () -> cut, () -> watch(STORED, () -> false, this::sum));
        });
    }

    private void start(Deque<Cell> levers, Runnable then) {
        if (levers.isEmpty()) then.run();
        else use(levers.poll(), () -> start(levers, then));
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
            look(places, first, then);
        });
    }

    @Override
    protected void missed(Turn was, String why) {
        if (was.act() == Act.LOOK) {
            hidden.add(was.cell().text());
            looking.run();
        } else super.missed(was, why);
    }

    private void sum() {
        look(new ArrayDeque<>(stores), false, () -> {
            gains.keySet().removeAll(spent);
            gains.values().removeIf(n -> n <= 0);
            // a lever says on, or it says off: one of the two runs it
            List<Cell> levers = switches.stream().filter(this::lever).toList();
            if (gains.isEmpty() && !again && !levers.isEmpty()) {
                again = true;
                begun();
                return;
            }
            Runnable then = () -> {
                if (!gains.isEmpty()) {
                    end(Verdict.WORKS, (stores.isEmpty() ? "it left lying " : "it stored ") + String.join(" and ", gains.entrySet().stream().map(e -> e.getValue() + " " + said(e.getKey())).toList()));
                } else if (!hidden.isEmpty()) {
                    end(Verdict.UNSURE, "nobody could look into its chests at " + String.join(" and ", hidden));
                } else if (!lacks.isEmpty()) {
                    end(Verdict.UNSURE, "nothing came of it: " + lacks);
                } else {
                    end(Verdict.FAILS, cut ? "it cut something, and nothing came of it" : "nothing came of it in " + patience / 20 + " seconds");
                }
            };
            // as they were
            start(new ArrayDeque<>(again ? List.of() : levers), then);
        });
    }
}
