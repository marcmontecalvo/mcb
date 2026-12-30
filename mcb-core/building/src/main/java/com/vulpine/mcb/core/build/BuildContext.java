package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * What a build job is given by its host: the live world, what lies on its ground, and the id of its dimension, block facts, the hub (events,
 * dropping a stalled worker, the claims of every job's bodies, what other jobs own), the job's supply ledger (the host
 * tells it where the chests are) and the reach port ({@link #live} wires the production one). The restock port is
 * where a builder goes for what no chest has; every host supplies one (a host with nowhere to go says so with an errand
 * that fails, it does not leave the port out).
 * <p>{@code occupied} answers whether some player's box meets a cell: its second argument is the id of a body of the job
 * whose box does not count (null: every box counts), so a body that is leaving a cell is not held there by its own.
 */
public record BuildContext(WorldView world, DropView drops, BlockFacts facts, JobHub hub, SupplyLedger ledger, WorkReach reach,
                           BiPredicate<Cell, String> occupied, String dimension, Restock restock, EntityView entities, ChestView chests) {
    public BuildContext {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(drops, "drops");
        Objects.requireNonNull(facts, "facts");
        Objects.requireNonNull(hub, "hub");
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(reach, "reach");
        Objects.requireNonNull(occupied, "occupied");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(restock, "restock");
        Objects.requireNonNull(entities, "entities");
        Objects.requireNonNull(chests, "chests");
    }

    /** A host that shows no frames, paintings, stands or carts. */
    public BuildContext(WorldView world, DropView drops, BlockFacts facts, JobHub hub, SupplyLedger ledger, WorkReach reach,
                        BiPredicate<Cell, String> occupied, String dimension, Restock restock) {
        this(world, drops, facts, hub, ledger, reach, occupied, dimension, restock, (x, y, z, radius) -> List.of(), ChestView.NONE);
    }

    /** A host that cannot tell whose box it is: every box counts whoever asks. */
    public BuildContext(WorldView world, DropView drops, BlockFacts facts, JobHub hub, SupplyLedger ledger, WorkReach reach,
                        Predicate<Cell> occupied, String dimension, Restock restock) {
        this(world, drops, facts, hub, ledger, reach, anyone(occupied), dimension, restock);
    }

    private static BiPredicate<Cell, String> anyone(Predicate<Cell> occupied) {
        Objects.requireNonNull(occupied, "occupied");
        return (c, except) -> occupied.test(c);
    }

    /** The same context with {@code restock} as where a short builder goes for what no chest has. */
    public BuildContext withRestock(Restock restock) {
        return new BuildContext(world, drops, facts, hub, ledger, reach, occupied, dimension, restock, entities, chests);
    }

    /** The same context with {@code entities} as what the bodies see hanging and standing in the build. */
    public BuildContext withEntities(EntityView entities) {
        return new BuildContext(world, drops, facts, hub, ledger, reach, occupied, dimension, restock, entities, chests);
    }

    /** The same context with {@code chests} as those the materials may be in, besides the ones the ledger is told of. */
    public BuildContext withChests(ChestView chests) {
        return new BuildContext(world, drops, facts, hub, ledger, reach, occupied, dimension, restock, entities, chests);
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
    public static BuildContext live(WorldView world, DropView drops, BlockFacts facts, JobHub hub, SupplyLedger ledger,
                                    BlockShapes shapes, BlockTable blocks, String dimension, Restock restock) {
        return live(world, drops, facts, hub, ledger, shapes, blocks, (c, except) -> false, dimension, restock);
    }

    /** {@code occupied}: some box meets the cell, whoever's it is. */
    public static BuildContext live(WorldView world, DropView drops, BlockFacts facts, JobHub hub, SupplyLedger ledger,
                                    BlockShapes shapes, BlockTable blocks, Predicate<Cell> occupied, String dimension,
                                    Restock restock) {
        return live(world, drops, facts, hub, ledger, shapes, blocks, anyone(occupied), dimension, restock);
    }

    /** {@code occupied}: some box meets the cell, other than the box of the body whose id is the second argument (null: any). */
    public static BuildContext live(WorldView world, DropView drops, BlockFacts facts, JobHub hub, SupplyLedger ledger,
                                    BlockShapes shapes, BlockTable blocks, BiPredicate<Cell, String> occupied, String dimension,
                                    Restock restock) {
        return new BuildContext(world, drops, facts, hub, ledger, new ReachWork(world, shapes, blocks), occupied, dimension, restock);
    }
}
