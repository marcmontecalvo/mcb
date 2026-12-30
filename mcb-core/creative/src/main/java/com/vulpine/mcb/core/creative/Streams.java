package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Water that no longer runs as far as it is drawn. It comes from its source by itself, but water looks where to go only when
 * something beside it changes: once somebody has dug under a stream and put the floor back, the rest of it stays dry. A player
 * puts a block down where it stopped and takes it away again, and so does the crew, once for each such place.
 *
 * <p>Water that runs over other water spreads to no side at all, and only stays where it has been before. There the block goes
 * under it, in place of that other water, until the stream has run on.
 */
final class Streams {
    static final String PLUG = "minecraft:glass";
    /** How long a floor stays in: water looks where it can go every 5 ticks. */
    static final int RUNS_ON = 40;
    private static final String SOURCE = "0";
    private static final List<Face> ACROSS = List.of(Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST);

    private final WorldView view;
    private final List<Cell> runs = new ArrayList<>();
    private final Map<Cell, String> targets;
    /** Where a plug is to go in now, with the dry place it is for: the same one, or that beside the stream it is put under. */
    private final Map<Cell, Cell> plugs = new LinkedHashMap<>();
    /** The dry places that had one. */
    private final Set<Cell> tried = new HashSet<>();
    /** Since when each floor is in. */
    private final Map<Cell, Long> since = new HashMap<>();

    Streams(Map<Cell, String> targets, WorldView view) {
        this.targets = targets;
        this.view = view;
        targets.forEach((cell, want) -> {
            if (level(want) > 0) runs.add(cell);
        });
    }

    /** Where water stands that should run on, and has not been helped yet: those places, from now on for a plug each. */
    List<Cell> begin() {
        for (Cell cell : runs) {
            if (!dry(cell)) continue;
            Cell spot = stopped(cell) ? cell : floor(cell);
            if (spot != null && tried.add(cell)) plugs.put(spot, cell);
        }
        return List.copyOf(plugs.keySet());
    }

    /** Whether a floor is in that the water still has time to run over. */
    boolean waits(long now) {
        return plugs.entrySet().stream().filter(p -> !p.getKey().equals(p.getValue()) && PLUG.equals(view.state(p.getKey())))
            .anyMatch(p -> now - since.computeIfAbsent(p.getKey(), c -> now) < RUNS_ON);
    }

    boolean at(Cell cell) {
        return plugs.containsKey(cell);
    }

    /** The cell changed: the plugs that come out again now, as one went in, or as the water ran on over a floor. */
    List<Cell> saw(Cell cell, String now) {
        if (now == null || plugs.isEmpty() || BlockState.isAir(now)) return List.of();
        List<Cell> out = plugs.entrySet().stream().filter(p -> p.getValue().equals(cell) && (!p.getKey().equals(cell) || PLUG.equals(now)))
            .map(Map.Entry::getKey).toList();
        out.forEach(plugs::remove);
        return out;
    }

    /** Whatever came of them: the places that still wait for a plug. */
    List<Cell> end() {
        List<Cell> left = List.copyOf(plugs.keySet());
        plugs.clear();
        since.clear();
        return left;
    }

    /** The places where water that is there could run on and does not. */
    List<Cell> stopped() {
        return runs.stream().filter(cell -> dry(cell) && (stopped(cell) || floor(cell) != null)).sorted().toList();
    }

    private boolean dry(Cell cell) {
        String now = view.state(cell);
        return now != null && BlockState.isAir(now);
    }

    private boolean stopped(Cell cell) {
        return ACROSS.stream().anyMatch(side -> feeds(side.step(cell), targets.get(cell)));
    }

    /** Water in {@code from} runs on to where {@code want} is drawn: what is no source only does so when it cannot run down. */
    private boolean feeds(Cell from, String want) {
        String there = view.state(from), below = view.state(from.offset(0, -1, 0));
        int level = level(there);
        if (level < 0 || below == null || !BlockState.name(there).equals(BlockState.name(want)) || level >= level(want)) return false;
        return level == 0 || !BlockState.isAir(below) && !BlockState.name(below).equals(BlockState.name(there));
    }

    /** The drawn source under water that would run on to the dry cell if it had a floor; null for none. */
    private Cell floor(Cell dry) {
        String want = targets.get(dry);
        for (Face side : ACROSS) {
            Cell from = side.step(dry), below = from.offset(0, -1, 0);
            String there = view.state(from), pool = view.state(below), drawn = targets.get(below);
            int level = level(there);
            if (level > 0 && level < level(want) && pool != null && drawn != null && SOURCE.equals(BlockState.property(drawn, "level"))
                && Stream.of(want, pool, drawn).allMatch(s -> BlockState.name(s).equals(BlockState.name(there)))) return below;
        }
        return null;
    }

    /** How far it has run from its source, 0 for that itself and for what falls; -1 for what is no water or lava by itself. */
    private static int level(String state) {
        if (state == null) return -1;
        String name = BlockState.name(state), level = BlockState.property(state, "level");
        if (level == null || !name.equals("minecraft:water") && !name.equals("minecraft:lava")) return -1;
        int run = Integer.parseInt(level);
        return run >= 8 ? 0 : run;
    }
}
