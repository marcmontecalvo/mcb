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
    private boolean blinks;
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
        next();
    }

    private void next() {
        if (at == switches.size()) {
            sum();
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

    private void sum() {
        List<Cell> dark = lamps.stream().filter(lamp -> !turned.contains(lamp)).sorted().toList();
        if (turned.isEmpty()) {
            end(Verdict.FAILS, "no lamp changes when its switches are used");
        } else if (!dark.isEmpty()) {
            end(Verdict.FAILS, dark.size() + " of " + lamps.size() + " lamps never change, such as the one at " + dark.getFirst().text());
        } else {
            end(Verdict.WORKS, (lamps.size() == 1 ? "its lamp " : "all " + lamps.size() + " lamps ") + (blinks ? "blink" + (lamps.size() == 1 ? "s" : "") + " while it is switched on" : "go" + (lamps.size() == 1 ? "es" : "") + " on and off")
                + (dead.isEmpty() ? "" : "; nothing changes with the switch at " + String.join(" and ", dead.stream().map(Cell::text).toList())));
        }
    }
}
