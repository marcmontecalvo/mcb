package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;

/**
 * What needs a pulse by hand once all is built, which a player gives with a block of redstone put beside it and taken away
 * again. A copper bulb changes with every pulse and stays so, and a new one is dark: one that is drawn lit without power gets
 * one. A sticky piston that is drawn out and has no power was put in with its blocks where the drawing has them, one cell from
 * it: it holds none of them until it has been out once.
 */
public final class Pulses {
    public static final String POWER = "minecraft:redstone_block";
    /** What the block of redstone would set off as well. */
    private static final Pattern HEARS = Pattern.compile("redstone|repeater|comparator|piston|rail|door|gate|dispenser|dropper|crafter|hopper|bulb|tnt|note_block|bell|observer|slime|honey");

    private final Map<Cell, String> targets;
    private final WorldView view;
    private final List<Cell> bulbs = new ArrayList<>();
    /** The heads of the sticky pistons that are drawn out, with their pistons. */
    private final Map<Cell, Cell> heads = new LinkedHashMap<>();
    /** Where a block of redstone is put, for which bulb or piston head. */
    private final Map<Cell, Cell> pulses = new LinkedHashMap<>();

    public Pulses(Map<Cell, String> targets, WorldView view) {
        this.targets = targets;
        this.view = view;
        targets.forEach((cell, state) -> {
            if (state.contains("copper_bulb") && !on(state, "powered")) bulbs.add(cell);
            if (!state.startsWith("minecraft:sticky_piston[") || !on(state, "extended")) return;
            for (Face face : Face.values()) {
                if (face.name().equalsIgnoreCase(BlockState.property(state, "facing"))) heads.put(face.step(cell), cell);
            }
        });
    }

    /** Finds a place for a pulse to each that needs one; those places, none when all are right or nothing can be done. */
    public List<Cell> begin() {
        return begin((spot, powered) -> true);
    }

    /** The same with a say in which places will do for which bulb or piston. */
    public List<Cell> begin(BiPredicate<Cell, Cell> fits) {
        wanting().forEach((seen, powered) -> begin(powered, seen, fits));
        return List.copyOf(pulses.keySet());
    }

    /** Whether the drawing has anything that may need one. */
    public boolean any() {
        return !bulbs.isEmpty() || !heads.isEmpty();
    }

    /** Whether what the place is for has not had its pulse. */
    public boolean wanted(Cell spot) {
        return pulses.containsKey(spot) && wanting().containsKey(pulses.get(spot));
    }

    /** Whether the pulse from there has done its work: the bulb has turned, or the piston is all the way out. */
    public boolean done(Cell spot) {
        Cell seen = pulses.get(spot);
        String now = seen == null ? null : view.state(seen);
        return now != null && right(seen, now);
    }

    /** The bulb or piston that the place is for. */
    public Cell powered(Cell spot) {
        Cell seen = pulses.get(spot);
        return heads.getOrDefault(seen, seen);
    }

    /** Whether there is a place for the one that {@code seen} shows. */
    public boolean placed(Cell seen) {
        return pulses.containsValue(seen);
    }

    /** What still needs a pulse: the cell that shows that it had one, the bulb itself or where the piston's head comes, and the bulb or piston. */
    public Map<Cell, Cell> wanting() {
        Map<Cell, Cell> out = new LinkedHashMap<>();
        for (Cell bulb : bulbs) {
            String now = view.state(bulb);
            if (now != null && !right(bulb, now) && !on(now, "powered")) out.put(bulb, bulb);
        }
        heads.forEach((head, piston) -> {
            if (empty(head, piston)) out.put(head, piston);
        });
        return out;
    }

    private void begin(Cell powered, Cell seen, BiPredicate<Cell, Cell> fits) {
        for (Face face : Face.values()) {
            Cell spot = face.step(powered);
            if (spot.equals(seen) || !free(spot) || pulses.containsKey(spot) || !quiet(spot, powered) || !fits.test(spot, powered)) continue;
            pulses.put(spot, seen);
            return;
        }
    }

    /** The piston is in, and what it should hold stands one cell from it. */
    private boolean empty(Cell head, Cell piston) {
        String now = view.state(piston), gap = view.state(head);
        if (now == null || gap == null || !BlockState.isAir(gap) || !now.startsWith("minecraft:sticky_piston[") || on(now, "extended")) return false;
        Cell load = head.offset(head.x() - piston.x(), head.y() - piston.y(), head.z() - piston.z());
        String drawn = targets.get(load), there = view.state(load);
        return drawn != null && there != null && !BlockState.isAir(drawn) && BlockState.name(drawn).equals(BlockState.name(there));
    }

    public boolean at(Cell spot) {
        return pulses.containsKey(spot);
    }

    /** The cell changed; the places whose bulb or piston has had its pulse, and which are cleared again. */
    public List<Cell> saw(Cell cell, String now) {
        List<Cell> over = new ArrayList<>();
        if (pulses.isEmpty() || now == null || !pulses.containsValue(cell) || !right(cell, now)) return over;
        pulses.forEach((spot, bulb) -> {
            if (bulb.equals(cell)) over.add(spot);
        });
        over.forEach(pulses::remove);
        return over;
    }

    /** Whatever came of them: the places that are still taken. */
    public List<Cell> end() {
        List<Cell> left = List.copyOf(pulses.keySet());
        pulses.clear();
        return left;
    }

    private boolean right(Cell bulb, String now) {
        // a piston whose power goes before it is all the way out leaves its blocks behind
        if (heads.containsKey(bulb)) return now.startsWith("minecraft:piston_head");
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
            // a piston reacts to what powers the cell over it, too
            Cell under = near.offset(0, -1, 0);
            String below = view.state(under);
            if (!under.equals(bulb) && !under.equals(spot) && below != null && below.contains("piston[")) return false;
        }
        return true;
    }
}
