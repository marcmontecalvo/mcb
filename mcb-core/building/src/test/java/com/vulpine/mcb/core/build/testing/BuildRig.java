package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.build.BuildContext;
import com.vulpine.mcb.core.build.BuildJob;
import com.vulpine.mcb.core.build.Restock;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.build.BuildOptions;
import com.vulpine.mcb.core.build.Phase;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * Everything a build job needs from its host, wired the way the mod wires it: one claim table, one
 * supply ledger, the job hub, the vanilla block facts and the production {@link MeteredReach reach port}. The
 * test still reports world changes to {@link BuildJob#changes()} itself (a listener on its world).
 */
public final class BuildRig {
    public static final String JOB = "build";
    /** The jobs of these tests have no world feed, so they answer for every dimension. */
    public static final String DIMENSION = "minecraft:overworld";

    /** Ground with nothing ever lying on it: a world that is not simulated drops nothing. */
    public static final DropView NO_DROPS = (x, y, z, radius) -> java.util.List.of();

    /** A host with nothing to gather: the errand fails at once, as a gather that finds no source does. */
    public static final Restock NOWHERE = (body, items, protectedCells, keep) -> new Task() {
        @Override public Status tick(long tick) { return Status.FAILED; }
        @Override public String reason() { return "no_source"; }
        @Override public void cancel() { }
    };

    public final WorldView world;
    public final JobHub hub;
    /** The hub's table: the one every job of the host claims in. */
    public final ClaimTable claims;
    public final SupplyLedger ledger;
    public final MeteredReach reach;
    public final BuildContext ctx;
    /** The id its jobs run under and its ledger holds claims and batches as. */
    public final String jobId;
    private final BiPredicate<Cell, String> occupied;
    private final Restock restock;

    public BuildRig(WorldView world, JobHub hub) {
        this(world, hub, (c, except) -> false);
    }

    /** {@code occupied}: some entity stands in the cell. */
    public BuildRig(WorldView world, JobHub hub, Predicate<Cell> occupied) {
        this(world, hub, anyone(occupied));
    }

    /** {@code occupied}: some entity other than the body with the id given (null: any) stands in the cell. */
    public BuildRig(WorldView world, JobHub hub, BiPredicate<Cell, String> occupied) {
        this(world, hub, occupied, NOWHERE);
    }

    /** {@code restock}: where a builder goes for what no chest has. */
    public BuildRig(WorldView world, JobHub hub, Predicate<Cell> occupied, Restock restock) {
        this(world, hub, anyone(occupied), restock);
    }

    public BuildRig(WorldView world, JobHub hub, BiPredicate<Cell, String> occupied, Restock restock) {
        this(world, hub, occupied, restock, JOB, new CrewStock(world));
    }

    private static BiPredicate<Cell, String> anyone(Predicate<Cell> occupied) {
        return (c, except) -> occupied.test(c);
    }

    private BuildRig(WorldView world, JobHub hub, BiPredicate<Cell, String> occupied, Restock restock, String jobId, CrewStock stock) {
        this.world = world;
        this.hub = hub;
        this.claims = hub.claims();
        this.jobId = jobId;
        this.occupied = occupied;
        this.restock = restock;
        // no crafting-station spot: the build tests carry what they place
        this.ledger = new SupplyLedger(jobId, claims, stock, ItemFacts.vanilla(), RecipeBook.vanilla(), (c, f, t) -> Optional.empty());
        this.reach = new MeteredReach(world);
        BuildContext plain = new BuildContext(world, world instanceof SimWorld sim ? sim.drops() : NO_DROPS, Facts.vanilla(), hub, ledger, reach, occupied, DIMENSION, restock);
        this.ctx = world instanceof SimWorld sim ? plain.withEntities(sim.entities()) : plain;
    }

    /**
     * The crew's next job (a later phase, as the host runs them): the same world, hub and stock (its chests, furnaces and
     * what they cook), a ledger of its own under {@code jobId}. Told of nothing yet: the host tells it of its chests.
     */
    public BuildRig then(String jobId) {
        return new BuildRig(world, hub, occupied, restock, jobId, ledger.stock());
    }

    public BuildJob job(Template template, BuildOptions options) {
        return job(template, options, ctx);
    }

    /** The same in a context of the test's own. */
    BuildJob job(Template template, BuildOptions options, BuildContext ctx) {
        return options.setIn() ? BuildJob.create(jobId, template, options, ctx, Phase.STRUCTURE) : BuildJob.create(jobId, template, options, ctx);
    }

    /** A hand-made template over world cells (air entries are cells that must be cleared). */
    public static Template template(Map<Cell, String> cells) {
        return template(cells, Map.of());
    }

    public static Template template(Map<Cell, String> cells, Map<Cell, CellData> data) {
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
            new LinkedHashMap<>(cells), data);
    }

    /** The template of a build file that leaves every cell that is not among {@code cells} as it is, as one does that was cut out of its hill. */
    public static Template sunk(Map<Cell, String> cells) {
        Cell low = cells.keySet().stream().reduce((a, b) -> new Cell(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()))).orElseThrow();
        Cell high = cells.keySet().stream().reduce((a, b) -> new Cell(Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()))).orElseThrow();
        int sx = high.x() - low.x() + 1, sy = high.y() - low.y() + 1, sz = high.z() - low.z() + 1;
        java.util.List<String> palette = new java.util.ArrayList<>(java.util.List.of("minecraft:air", Template.AS_IS));
        java.nio.ByteBuffer raw = java.nio.ByteBuffer.allocate(2 * sx * sy * sz).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < sy; y++) for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) {
            String state = cells.getOrDefault(low.offset(x, y, z), Template.AS_IS);
            if (!palette.contains(state)) palette.add(state);
            raw.putShort((short) palette.indexOf(state));
        }
        String names = palette.stream().map(n -> "\"" + n + "\"").collect(java.util.stream.Collectors.joining(","));
        String file = "{\"schema\":1,\"name\":\"sunk\",\"size\":[" + sx + "," + sy + "," + sz + "],\"palette\":[" + names + "],\"blocks\":\""
            + java.util.Base64.getEncoder().encodeToString(raw.array()) + "\"}";
        return Template.parse(file.getBytes(java.nio.charset.StandardCharsets.UTF_8), low);
    }
}
