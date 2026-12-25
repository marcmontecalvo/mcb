package com.vulpine.mcb.body;

import com.vulpine.mcb.core.nav.IronDoors;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Set;

/** One body's hands at the iron doors on its route: {@link IronDoors} decides, this presses the button or throws the lever. */
final class LiveDoors {
    private final NavTerrain terrain;
    private final IronDoors iron = new IronDoors();
    private List<Cell> route = List.of();
    private Set<Cell> shut = Set.of();

    LiveDoors(NavTerrain terrain) { this.terrain = terrain; }

    /** A new route begins; {@code keepShut} are the doors the walk's owner keeps shut. */
    void begin(List<Cell> cells, Set<Cell> keepShut) {
        route = List.copyOf(cells);
        shut = keepShut;
    }

    /** The switch used for the door on the next steps, or the wooden hatch opened there, of the route, or null; {@code next} is the first cell still to get to. */
    Cell ahead(ServerPlayer player, int next, long tick) {
        var left = route.subList(Math.min(next, route.size()), route.size());
        Cell by = use(player, iron.next(world(), left, shut, player.getX(), player.getY(), player.getZ(), tick));
        if (by != null) {
            var pos = new BlockPos(by.x(), by.y(), by.z());
            if (player.level().getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock) BuildingMoves.opened(player, pos);
        }
        return by;
    }

    /** The lever put back behind the body, or null. */
    Cell behind(ServerPlayer player) {
        return use(player, iron.putBack(world(), player.getX(), player.getY(), player.getZ()));
    }

    private ReachWorld world() { return new ReachWorld(terrain.world(), terrain.shapes(), terrain.blocks()); }

    private static Cell use(ServerPlayer player, Cell by) {
        if (by == null) return null;
        var pos = new BlockPos(by.x(), by.y(), by.z());
        try {
            BodyBuild.checkPermission(player, pos);
            player.level().getBlockState(pos).useWithoutItem(player.level(), player, BodyBuild.nearestHit(player, pos));
        } catch (BodyActions.Fail refused) {
            return null; // not from here after all: asked again when the next try is due
        }
        return by;
    }
}
