package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Uses the switch of a dispenser or dropper and looks whether there is less in it. */
final class HandOutProof extends SwitchProof {
    private final Cell from;
    private int at;

    HandOutProof(WorldView world, List<Cell> switches, Cell from) {
        super(world, switches, List.of(from));
        this.from = from;
    }

    @Override
    protected void begin() {
        ask(Act.LOOK, from, Map.of(), inside -> {
            if (inside.isEmpty()) end(Verdict.UNSURE, "there is nothing in it");
            else next(count(inside));
        });
    }

    private void next(Map<String, Integer> had) {
        if (at == switches.size()) {
            end(Verdict.FAILS, "nothing comes out when its switch is used");
            return;
        }
        Cell hand = switches.get(at++);
        use(hand, () -> ask(Act.LOOK, from, Map.of(), inside -> {
            Map<String, Integer> gone = new TreeMap<>(had), has = count(inside);
            gone.replaceAll((item, n) -> n - has.getOrDefault(item, 0));
            gone.values().removeIf(n -> n <= 0);
            Runnable then = gone.isEmpty() ? () -> next(had)
                : () -> end(Verdict.WORKS, "it hands out " + String.join(" and ", gone.entrySet().stream().map(e -> e.getValue() + " " + said(e.getKey())).toList()));
            if (lever(hand)) use(hand, then);
            else then.run();
        }));
    }
}
