package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The ways through a building too big to look at every cell of ({@link Spaces}), for all bodies that fly about in it. It is read
 * a piece a tick when somebody first needs it, and anew for whoever finds no way by what was read before they set out.
 */
public final class Airways {
    /** Sections read in a tick. */
    private static final int READ = 60;

    /** The building as it was at some time. */
    private static final class View {
        final Spaces spaces;
        final long begun;
        long last = Long.MIN_VALUE;
        boolean whole;

        View(Spaces spaces, long begun) {
            this.spaces = spaces;
            this.begun = begun;
        }
    }

    private final Box site;
    private final Supplier<ReachWorld> worlds;
    /** With the doors as they are, and with all open that a hand opens. */
    private final View[] views = new View[2];

    /** @param site the building, and where the bodies are round it */
    public Airways(Box site, Supplier<ReachWorld> worlds) {
        this.site = site;
        this.worlds = worlds;
    }

    /** Reads on; true once it is known how the building is, as it was at {@code since} or later. */
    boolean known(boolean doors, long since, long tick) {
        int which = doors ? 1 : 0;
        View view = views[which];
        if (view == null || view.begun < since) view = views[which] = new View(new Spaces(air(doors), site), tick);
        if (view.whole || view.last == tick) return view.whole;
        view.last = tick;
        view.spaces.look(air(doors));
        view.whole = !view.spaces.readOn(READ);
        return view.whole;
    }

    private Air air(boolean doors) {
        ReachWorld world = worlds.get();
        return new Air(doors ? FlyThenUse.opened(world) : world);
    }

    /** From {@code from} to the nearest of {@code to} there is a way to; {@code air} is as it is now. */
    Optional<List<Cell>> way(boolean doors, Air air, Vec from, List<Cell> to) {
        Spaces spaces = views[doors ? 1 : 0].spaces;
        spaces.look(air);
        Cell here = from.cell();
        return to.stream().filter(cell -> spaces.joined(here, cell)).min(Comparator.comparingInt(cell -> Spaces.steps(here, cell)))
            .flatMap(cell -> spaces.way(air, from, cell));
    }
}
