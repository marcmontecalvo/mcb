package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Water that no longer runs as far as it is drawn. It comes from its source by itself, but water looks where to go only when
 * something beside it changes: once somebody has dug under a stream and put the floor back, the rest of it stays dry. A player
 * puts a block down where it stopped and takes it away again, and so does the crew, once for each such place.
 */
final class Streams {
    static final String PLUG = "minecraft:glass";
    private static final List<Face> ACROSS = List.of(Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST);

    private final WorldView view;
    private final List<Cell> runs = new ArrayList<>();
    private final Map<Cell, String> targets;
    /** Where a plug is to go in now, and where one was. */
    private final Set<Cell> plugs = new LinkedHashSet<>(), tried = new HashSet<>();

    Streams(Map<Cell, String> targets, WorldView view) {
        this.targets = targets;
        this.view = view;
        targets.forEach((cell, want) -> {
            if (level(want) > 0) runs.add(cell);
        });
    }

    /** Where water stands that should run on, and has not been helped yet: those places, from now on for a plug each. */
    List<Cell> begin() {
        for (Cell cell : runs) if (stopped(cell) && tried.add(cell)) plugs.add(cell);
        return List.copyOf(plugs);
    }

    boolean at(Cell cell) {
        return plugs.contains(cell);
    }

    /** The cell changed: true when that was its plug going in, which then comes out again. */
    boolean saw(Cell cell, String now) {
        return PLUG.equals(now) && plugs.remove(cell);
    }

    /** Whatever came of them: the places that still wait for a plug. */
    List<Cell> end() {
        List<Cell> left = List.copyOf(plugs);
        plugs.clear();
        return left;
    }

    /** The places where water that is there could run on and does not. */
    List<Cell> stopped() {
        return runs.stream().filter(this::stopped).sorted().toList();
    }

    private boolean stopped(Cell cell) {
        String now = view.state(cell);
        return now != null && BlockState.isAir(now) && ACROSS.stream().anyMatch(side -> feeds(side.step(cell), targets.get(cell)));
    }

    /** Water in {@code from} runs on to where {@code want} is drawn: what is no source only does so when it cannot run down. */
    private boolean feeds(Cell from, String want) {
        String there = view.state(from), below = view.state(from.offset(0, -1, 0));
        int level = level(there);
        if (level < 0 || below == null || !BlockState.name(there).equals(BlockState.name(want)) || level >= level(want)) return false;
        return level == 0 || !BlockState.isAir(below) && !BlockState.name(below).equals(BlockState.name(there));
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
