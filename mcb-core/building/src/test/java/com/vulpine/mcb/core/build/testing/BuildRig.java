package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.build.BuildContext;
import com.vulpine.mcb.core.build.BuildJob;
import com.vulpine.mcb.core.build.BuildOptions;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.sim.BasicRules;
import com.vulpine.mcb.core.sim.SimCosts;
import com.vulpine.mcb.core.sim.SimRules;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Everything a build job needs from its host, wired the way the mod wires it: one claim table, one
 * supply ledger, the job hub, the vanilla block facts and {@link SimReach} over the sim's rules. The
 * test still reports world changes to {@link BuildJob#changes()} itself (a listener on its world).
 */
public final class BuildRig {
    public static final String JOB = "build";

    public final WorldView world;
    public final JobHub hub;
    /** The hub's table: the one every job of the host claims in. */
    public final ClaimTable claims;
    public final SupplyLedger ledger;
    public final SimReach reach;
    public final BuildContext ctx;

    public BuildRig(WorldView world, JobHub hub) {
        this(world, hub, BasicRules.measured());
    }

    public BuildRig(WorldView world, JobHub hub, SimRules rules) {
        this(world, hub, rules, c -> false);
    }

    public BuildRig(WorldView world, JobHub hub, SimRules rules, Predicate<Cell> occupied) {
        this.world = world;
        this.hub = hub;
        this.claims = hub.claims();
        // no crafting-station spot: the build tests carry what they place
        this.ledger = new SupplyLedger(JOB, claims, world, ItemFacts.vanilla(), RecipeBook.vanilla(), (c, f, t) -> Optional.empty());
        this.reach = new SimReach(world, rules, SimCosts.measured());
        this.ctx = new BuildContext(world, Facts.vanilla(), hub, ledger, reach, occupied);
    }

    public BuildJob job(Template template, BuildOptions options) {
        return BuildJob.create(JOB, template, options, ctx);
    }

    /** A hand-made template over world cells (air entries are cells that must be cleared). */
    public static Template template(Map<Cell, String> cells) {
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (Cell c : cells.keySet()) {
            x0 = Math.min(x0, c.x());
            y0 = Math.min(y0, c.y());
            z0 = Math.min(z0, c.z());
            x1 = Math.max(x1, c.x());
            y1 = Math.max(y1, c.y());
            z1 = Math.max(z1, c.z());
        }
        return Template.of("test", new Cell(x0, y0, z0), new Cell(x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1),
            new LinkedHashMap<>(cells));
    }
}
