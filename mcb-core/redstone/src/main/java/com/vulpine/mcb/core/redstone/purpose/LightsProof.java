package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Uses each switch of some lamps and sees which of them go on and off. */
final class LightsProof extends SwitchProof {
    /** A lamp that turns this often after one use blinks. */
    private static final int BLINKS = 4;

    private final List<Cell> lamps;
    private final Set<Cell> turned = new HashSet<>();
    private final Map<Cell, String> was = new HashMap<>();
    private final Map<Cell, Integer> turns = new HashMap<>();
    private final List<Cell> dead = new ArrayList<>();
    /** How they were lit at the start: a copper bulb turns once a pulse and stays so, and is turned back. */
    private final Map<Cell, String> first = new HashMap<>();
    private boolean blinks, restored;
    private int at;

    LightsProof(WorldView world, List<Cell> switches, List<Cell> lamps) {
        super(world, switches, lamps);
        this.lamps = List.copyOf(lamps);
    }

    @Override
    protected void changed() {
        for (Cell lamp : lamps) {
            String lit = lit(lamp), before = was.put(lamp, lit);
            if (before != null && !before.equals(lit)) turns.merge(lamp, 1, Integer::sum);
        }
    }

    private String lit(Cell lamp) {
        return String.valueOf(BlockState.property(String.valueOf(world.state(lamp)), "lit"));
    }

    @Override
    protected void begin() {
        for (Cell lamp : lamps) first.put(lamp, lit(lamp));
        was.putAll(first);
        next();
    }

    private void next() {
        if (at == switches.size()) {
            // lamps beside each other may each be lit by the switches of the others, too
            List<Cell> levers = switches.stream().filter(this::lever).toList();
            if (!dead.isEmpty() && levers.size() > 1) alone(levers);
            else if (turned.size() < lamps.size() && !turned.isEmpty() && levers.size() > 1) together(new ArrayList<>(levers), () -> together(new ArrayList<>(levers), this::sum));
            else sum();
            return;
        }
        Cell hand = switches.get(at++);
        turns.clear();
        use(hand, () -> {
            if (turns.isEmpty()) dead.add(hand);
            turned.addAll(turns.keySet());
            blinks |= turns.values().stream().anyMatch(n -> n >= BLINKS);
            if (lever(hand)) use(hand, this::next);
            else next();
        });
    }

    /** Where two switches light the same lamp, neither changes anything while the other is on: those are tried once more with all of them off. */
    private void alone(List<Cell> levers) {
        List<Cell> on = levers.stream().filter(lever -> "true".equals(BlockState.property(String.valueOf(world.state(lever)), "powered"))).toList();
        List<Cell> again = List.copyOf(dead);
        dead.clear();
        together(new ArrayList<>(on), () -> each(new ArrayList<>(again), () -> together(new ArrayList<>(on), this::sum)));
    }

    private void each(List<Cell> left, Runnable then) {
        if (left.isEmpty()) {
            then.run();
            return;
        }
        Cell hand = left.removeFirst();
        turns.clear();
        use(hand, () -> {
            if (turns.isEmpty()) dead.add(hand);
            turned.addAll(turns.keySet());
            if (lever(hand)) use(hand, () -> each(left, then));
            else each(left, then);
        });
    }

    private void together(List<Cell> left, Runnable then) {
        if (left.isEmpty()) {
            then.run();
            return;
        }
        turns.clear();
        use(left.removeFirst(), () -> {
            turned.addAll(turns.keySet());
            together(left, then);
        });
    }

    private void sum() {
        if (!restored && lamps.stream().anyMatch(lamp -> !first.get(lamp).equals(lit(lamp)))) {
            restored = true;
            List<Cell> levers = switches.stream().filter(this::lever).toList();
            together(new ArrayList<>(switches), () -> together(new ArrayList<>(levers), this::sum));
            return;
        }
        List<Cell> dark = lamps.stream().filter(lamp -> !turned.contains(lamp)).sorted().toList();
        if (turned.isEmpty()) {
            end(Verdict.FAILS, "no lamp changes when its switches are used");
        } else if (!dark.isEmpty()) {
            end(Verdict.FAILS, dark.size() + " of " + lamps.size() + " lamps never change, such as the one at " + dark.getFirst().text());
        } else if (!dead.isEmpty()) {
            end(Verdict.FAILS, "all " + lamps.size() + " lamps go on and off, but nothing changes with the switch at " + String.join(" and ", dead.stream().map(Cell::text).toList()));
        } else {
            end(Verdict.WORKS, (lamps.size() == 1 ? "its lamp " : "all " + lamps.size() + " lamps ") + (blinks ? "blink" + (lamps.size() == 1 ? "s" : "") + " while it is switched on" : "go" + (lamps.size() == 1 ? "es" : "") + " on and off"));
        }
    }
}
