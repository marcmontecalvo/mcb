package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * What a build job is given by its host: the live world and the id of its dimension, block facts, the hub (events,
 * dropping a stalled worker, the claims of every job's bodies, what other jobs own), the job's supply ledger (the host
 * tells it where the chests are) and the reach port ({@link #live} wires the production one). The restock port is
 * where a builder goes for what no chest has (null: nowhere, the job ends blocked and names what it lacks).
 */
public record BuildContext(WorldView world, BlockFacts facts, JobHub hub, SupplyLedger ledger, WorkReach reach,
                           Predicate<Cell> occupied, String dimension, Restock restock) {
    public BuildContext {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(facts, "facts");
        Objects.requireNonNull(hub, "hub");
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(reach, "reach");
        Objects.requireNonNull(occupied, "occupied");
        Objects.requireNonNull(dimension, "dimension");
    }

    public BuildContext(WorldView world, BlockFacts facts, JobHub hub, SupplyLedger ledger, WorkReach reach,
                        Predicate<Cell> occupied, String dimension) {
        this(world, facts, hub, ledger, reach, occupied, dimension, null);
    }

    public BuildContext(WorldView world, BlockFacts facts, JobHub hub, SupplyLedger ledger, WorkReach reach, String dimension) {
        this(world, facts, hub, ledger, reach, c -> false, dimension);
    }

    /** The same context with {@code restock} as where a short builder goes for what no chest has. */
    public BuildContext withRestock(Restock restock) {
        return new BuildContext(world, facts, hub, ledger, reach, occupied, dimension, restock);
    }

    /** The hub's table: a job with a table of its own would not see what other jobs' bodies hold. */
    public ClaimTable claims() {
        return hub.claims();
    }

    /**
     * The production wiring: reach is {@link ReachWork} over the same live world, with the host's block
     * shapes and block table (the mod's {@code BlockShapes} adapter and the KnowledgeDump pack; there is
     * no table to default to, which is why a context is never built without a reach). Hosts call this;
     * only tests pass a {@code WorkReach} of their own.
     */
    public static BuildContext live(WorldView world, BlockFacts facts, JobHub hub, SupplyLedger ledger,
                                    BlockShapes shapes, BlockTable blocks, String dimension) {
        return new BuildContext(world, facts, hub, ledger, new ReachWork(world, shapes, blocks), dimension);
    }

    public static BuildContext live(WorldView world, BlockFacts facts, JobHub hub, SupplyLedger ledger,
                                    BlockShapes shapes, BlockTable blocks, Predicate<Cell> occupied, String dimension) {
        return new BuildContext(world, facts, hub, ledger, new ReachWork(world, shapes, blocks), occupied, dimension);
    }
}
