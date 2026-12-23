package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.trees.Trees;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/** A block of the wall beside a body in a shaft or tunnel: dug out, its cell takes a station. */
record Niche(Cell cell, String tool) {
    private static final int[][] SIDES = {{-1, 0}, {0, -1}, {0, 1}, {1, 0}};

    /**
     * The first that is natural ground no water or lava is behind, the upper ones first: they are in full view. A wall
     * that only one of the {@code spared} tools opens is passed over, and one the hand opens is dug by hand.
     */
    static Optional<Niche> beside(GatherOps ops, SupplyLedger supply, GamePack pack, String station, Set<Cell> tried,
                                  Set<String> spared) {
        var tools = new ToolPolicy(pack);
        for (Cell cell : walls(ops).toList()) {
            if (tried.contains(cell) || supply.isProtected(cell) || !takes(supply.world(), pack, station, cell)) continue;
            var breaking = tools.breaking(BlockState.name(supply.world().state(cell)), "hand", ops.body.inventory(), spared);
            if (breaking.able()) return Optional.of(new Niche(cell, breaking.tool()));
        }
        return Optional.empty();
    }

    /**
     * The same with no tool at all: a body whose last pickaxe broke at the bottom of its shaft opens stone by hand, slowly,
     * as a player does. The stone is lost, the place is had.
     */
    static Optional<Niche> byHand(GatherOps ops, SupplyLedger supply, GamePack pack, String station, Set<Cell> tried) {
        return walls(ops).filter(cell -> !tried.contains(cell) && !supply.isProtected(cell) && takes(supply.world(), pack, station, cell))
            .findFirst().map(cell -> new Niche(cell, Body.BARE_HAND));
    }

    private static Stream<Cell> walls(GatherOps ops) {
        Cell feet = ops.body.pose().cell();
        return Stream.of(1, 0).flatMap(up -> Stream.of(SIDES).map(side -> feet.offset(side[0], up, side[1])));
    }

    private static boolean takes(WorldView world, GamePack pack, String station, Cell cell) {
        String state = world.state(cell), below = world.state(cell.offset(0, -1, 0)), above = world.state(cell.offset(0, 1, 0));
        if (state == null || below == null || above == null) return false;
        String block = BlockState.name(state);
        // Only a chest needs room to open.
        boolean room = !Deliveries.CHEST.equals(station) || BlockState.isAir(above);
        return room && pack.sources().containsKey(block) && !Trees.isLog(state) && solid(pack, state) && solid(pack, below)
            && !pack.blocks().of(BlockState.name(above)).gravity() && Candidates.sealed(world, cell, false);
    }

    /** A body has a floor at this cell and room on it, or natural ground that no water or lava is behind in the way of it. */
    static boolean opens(WorldView world, GamePack pack, Cell cell) {
        String below = world.state(cell.offset(0, -1, 0));
        return below != null && solid(pack, below) && freeOrDug(world, pack, cell) && freeOrDug(world, pack, cell.offset(0, 1, 0));
    }

    private static boolean freeOrDug(WorldView world, GamePack pack, Cell cell) {
        String state = world.state(cell);
        if (state == null) return false;
        return BlockState.isAir(state) || pack.sources().containsKey(BlockState.name(state)) && solid(pack, state) && Candidates.sealed(world, cell, false);
    }

    private static boolean solid(GamePack pack, String state) {
        var fact = pack.blocks().of(BlockState.name(state));
        return !BlockState.isAir(state) && fact.fullCube() && !fact.gravity();
    }
}
