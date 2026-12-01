package com.vulpine.mcb.core.build.site;

import static com.vulpine.mcb.core.build.site.SiteRules.FLOWERS;
import static com.vulpine.mcb.core.build.site.SiteRules.POND_PLANTS;
import static com.vulpine.mcb.core.build.site.SiteRules.ident;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.trees.Trees;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;

/** How the cells to break are sorted into phases, and what counts as solid ground for the site. */
public final class Clearing {
    /** Tree logs, other cuts (terrain, plants) and leaves, each in plan order. */
    public record Phases(List<Cell> logs, List<Cell> cuts, List<Cell> leaves) {}

    private Clearing() {}

    /** Splits the cells to break into tree logs, other cuts and leaves, in plan order. */
    public static Phases phases(List<Cell> breaks, WorldView world) {
        List<Cell> logs = new ArrayList<>(), cuts = new ArrayList<>(), leaves = new ArrayList<>();
        for (Cell p : breaks) {
            String state = world.state(p);
            if (Trees.isLog(state)) logs.add(p);
            else if (ident(state) != null && ident(state).contains("_leaves")) leaves.add(p);
            else cuts.add(p);
        }
        return new Phases(logs, cuts, leaves);
    }

    /** A block to stand on by its name: not air, fluid, pond plant, replaceable or a listed flower; unknown is not solid. */
    public static boolean solid(String state) {
        String id = ident(state);
        return id != null && !id.isEmpty() && !States.AIR.contains(id) && !States.FLUIDS.contains(id)
            && !POND_PLANTS.contains(id) && !States.REPLACEABLE.contains(id) && !FLOWERS.contains(id);
    }
}
