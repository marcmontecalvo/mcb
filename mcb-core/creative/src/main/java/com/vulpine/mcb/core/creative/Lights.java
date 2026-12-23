package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The fires and portals of a build. They are lit when all else is done: fire spreads to wood, and a portal takes away
 * whoever touches it. A fire is lit once; one that has nothing to keep it burning goes out again, as it does for a player.
 */
final class Lights {
    private static final String END_PORTAL = "minecraft:end_portal";
    private static final Set<String> TAKES_AWAY = Set.of(PortalFrame.PORTAL, END_PORTAL, "minecraft:end_gateway");

    private final Map<Cell, String> targets;
    private final WorldView view;
    private final Map<Cell, Optional<PortalFrame>> frames = new HashMap<>();
    private final Set<Cell> lit = new HashSet<>();

    Lights(Map<Cell, String> targets, WorldView view) {
        this.targets = targets;
        this.view = view;
    }

    /** A block no body may touch. */
    static boolean away(String state) {
        return state != null && TAKES_AWAY.contains(BlockState.name(state));
    }

    /** A fire or a portal is asked for there: it comes after everything else. */
    boolean last(Cell cell) {
        String want = targets.get(cell);
        return want != null && (Tend.struck(BlockState.parse(want)) || away(want));
    }

    /** The cell changed: a fire that burns where one is asked for has been lit, whatever becomes of it. */
    void saw(Cell cell, String now) {
        String want = targets.get(cell);
        if (want != null && fire(want) && now != null && BlockState.name(now).equals(BlockState.name(want))) lit.add(cell);
    }

    void lit(Cell cell) {
        lit.add(cell);
    }

    /** The fires that were lit: for the saved job. */
    Set<Cell> lit() {
        return lit;
    }

    /** A fire that was lit and has gone out. */
    boolean burnt(Cell cell, String want, String have) {
        return lit.contains(cell) && BlockState.isAir(have) && fire(want);
    }

    private static boolean fire(String want) {
        return Tend.struck(BlockState.parse(want)) && !away(want);
    }

    /** Why the cell is not lit now; null when it can be. */
    String waitsFor(Cell cell, Collection<Cell> pending) {
        if (pending.stream().anyMatch(c -> !last(c))) return "lit_last";
        if (fire(targets.get(cell))) return Tend.burns(targets.get(cell), view.state(cell.offset(0, -1, 0))) ? null : "no_support";
        Optional<PortalFrame> frame = frame(cell);
        if (frame.isEmpty() || !frame.get().border().stream().allMatch(c -> PortalFrame.obsidian(view.state(c)))) return "no_portal_frame";
        return frame.get().strike().equals(cell) ? null : "portal_not_open";
    }

    /** A body standing there would be in the fire or the portal. */
    boolean reaches(Cell cell, Cell stand) {
        if (!last(cell)) return false;
        Set<Cell> lit = frame(cell).map(PortalFrame::inside).orElse(Set.of(cell));
        return lit.contains(stand) || lit.contains(stand.offset(0, 1, 0));
    }

    private Optional<PortalFrame> frame(Cell cell) {
        return frames.computeIfAbsent(cell, at -> PortalFrame.of(at, c -> targets.getOrDefault(c, view.state(c))));
    }
}
