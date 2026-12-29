package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.tend.RailBed;
import com.vulpine.mcb.core.tend.Rails;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The rails of a build in the order in which each comes to lie as it is drawn ({@link Rails}). Where a slope has no rail to climb
 * towards, a body puts one there as it puts up any other temporary block, and it comes out again as soon as the slope is in.
 */
final class RailWork {
    private final Crew crew;
    private final Rails rails;

    RailWork(Crew crew) {
        this.crew = crew;
        this.rails = new Rails(crew.board.template().cells(), crew.board.world());
    }

    Set<Cell> parts() {
        return rails.parts();
    }

    boolean early(Cell c) {
        return rails.early(c);
    }

    /** The rails that stand where one is still needed for a slope. */
    Set<Cell> holds() {
        Set<Cell> out = new HashSet<>();
        for (Cell top : rails.tops()) if (rails.helper(top) != null && RailBed.rail(crew.board.world().state(top))) out.add(top);
        return out;
    }

    /** Sees to it that somebody puts one up where it is needed now: the nearest body with nothing of its own to put up, or one that carries it. */
    void help(long tick) {
        for (Cell top : rails.tops()) {
            String state = rails.helper(top);
            Cell slope = rails.helped(top);
            if (state == null || RailBed.rail(crew.board.world().state(top)) || crew.scaffolding.holds(top)
                || crew.scaffolding.tried(slope, List.of(top)) || !floored(slope) || !floored(top)) continue;
            String item = States.parse(state).name();
            // the slope itself may be the last one there is
            int takes = item.equals(States.parse(crew.board.template().cells().get(slope)).name()) ? 2 : 1;
            if (crew.stock().getOrDefault(item, 0) < takes) continue;
            boolean stored = crew.ledger().stored().getOrDefault(item, 0) > 0;
            List<Body> near = crew.members().values().stream().filter(b -> crew.scaffolding.of(b.id()) == null && (stored || b.inventory().count(item) > 0))
                .sorted(Comparator.comparing((Body b) -> b.inventory().count(item) == 0).thenComparingLong(b -> b.pose().cell().distanceSquared(top))
                    .thenComparing(Body::id)).toList();
            for (Body body : near) {
                if (Scaffolder.register(crew, new ScaffoldPlans.Plan(body.id(), slope, List.of(top), ScaffoldPlans.Kind.PROP, item), tick)) break;
            }
        }
    }

    /** A rail is still to stand there for a slope that is not in yet. */
    boolean needs(Cell c) {
        Cell slope = rails.helped(c);
        return slope != null && !RailBed.rail(crew.board.world().state(slope));
    }

    private boolean floored(Cell c) {
        String below = crew.board.world().state(c.offset(0, -1, 0));
        return below != null && crew.board.facts().of(States.parse(below).name()).fullCube();
    }

    /** The rail that the body is to put up for a slope and does not carry, or null. */
    String lacks(Body body) {
        ScaffoldPlans.Plan own = crew.scaffolding.of(body.id());
        return own != null && RailBed.rail(own.item()) && body.inventory().count(own.item()) == 0 ? own.item() : null;
    }

    /** One of them can go in as things are, or a helper goes up: the others wait for that, and not in vain. */
    boolean goOn(long tick) {
        return rails.parts().stream().anyMatch(c -> crew.board.verdict(c) == Verdict.PLACE && !crew.deferrals.deferred(c, tick) && !rails.early(c))
            || rails.tops().stream().anyMatch(crew.scaffolding::holds);
    }

    /** A rail that others wait for is still to be gotten. */
    boolean toCome(Set<String> lacking) {
        return !lacking.isEmpty() && rails.parts().stream().anyMatch(c -> crew.board.verdict(c) != Verdict.OK
            && Materials.uses(crew.board.template().cells().get(c), crew.board.facts()).stream().anyMatch(lacking::contains));
    }

    List<Cell> wrong() {
        return rails.wrong();
    }

    /** Those that do not lie as they are drawn, and those of them that could. */
    List<Cell> bent() {
        return rails.bent();
    }

    List<Cell> amiss() {
        return rails.amiss();
    }
}
