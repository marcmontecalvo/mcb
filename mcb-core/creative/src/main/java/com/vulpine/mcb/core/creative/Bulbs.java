package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Copper bulbs that have to be switched by hand. A bulb changes with every pulse it gets and stays so, and a new one is
 * dark. One that is drawn lit without power needs a pulse, which a player gives it with a block of redstone put beside it and
 * taken away again.
 */
final class Bulbs {
    static final String POWER = "minecraft:redstone_block";
    /** What the block of redstone would set off as well. */
    private static final Pattern HEARS = Pattern.compile("redstone|repeater|comparator|piston|rail|door|gate|dispenser|dropper|crafter|hopper|bulb|tnt|note_block|bell|observer");

    private final Map<Cell, String> targets;
    private final WorldView view;
    private final List<Cell> bulbs = new ArrayList<>();
    /** Where a block of redstone is put for which bulb. */
    private final Map<Cell, Cell> pulses = new LinkedHashMap<>();

    Bulbs(Map<Cell, String> targets, WorldView view) {
        this.targets = targets;
        this.view = view;
        targets.forEach((cell, state) -> {
            if (state.contains("copper_bulb") && !on(state, "powered")) bulbs.add(cell);
        });
    }

    /** Finds a place for a pulse to each bulb that is not as drawn; those places, none when all are right or nothing can be done. */
    List<Cell> begin() {
        for (Cell bulb : bulbs) {
            String now = view.state(bulb);
            if (now == null || right(bulb, now) || on(now, "powered")) continue;
            for (Face face : Face.values()) {
                Cell spot = face.step(bulb);
                if (!free(spot) || pulses.containsKey(spot) || !quiet(spot, bulb)) continue;
                pulses.put(spot, bulb);
                break;
            }
        }
        return List.copyOf(pulses.keySet());
    }

    boolean at(Cell spot) {
        return pulses.containsKey(spot);
    }

    /** The cell changed; the places whose bulb is right now, and which are cleared again. */
    List<Cell> saw(Cell cell, String now) {
        List<Cell> over = new ArrayList<>();
        if (pulses.isEmpty() || now == null || !pulses.containsValue(cell) || !right(cell, now)) return over;
        pulses.forEach((spot, bulb) -> {
            if (bulb.equals(cell)) over.add(spot);
        });
        over.forEach(pulses::remove);
        return over;
    }

    /** Whatever came of them: the places that are still taken. */
    List<Cell> end() {
        List<Cell> left = List.copyOf(pulses.keySet());
        pulses.clear();
        return left;
    }

    private boolean right(Cell bulb, String now) {
        return !now.contains("copper_bulb") || on(targets.get(bulb), "lit") == on(now, "lit");
    }

    private static boolean on(String state, String property) {
        return "true".equals(BlockState.property(state, property));
    }

    private boolean free(Cell spot) {
        String want = targets.get(spot), now = view.state(spot);
        return now != null && BlockState.isAir(now) && (want == null || BlockState.isAir(want));
    }

    private boolean quiet(Cell spot, Cell bulb) {
        for (Face face : Face.values()) {
            Cell near = face.step(spot);
            String now = view.state(near);
            if (!near.equals(bulb) && (now == null || HEARS.matcher(BlockState.name(now)).find())) return false;
        }
        return true;
    }
}
