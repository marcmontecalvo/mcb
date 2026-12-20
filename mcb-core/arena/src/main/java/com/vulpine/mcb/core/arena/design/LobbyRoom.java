package com.vulpine.mcb.core.arena.design;

import static com.vulpine.mcb.core.arena.design.Palette.mc;

import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

/**
 * The room the arena server's players spawn in: a sealed, lit hall floating in the void. Glass walls look out on the sky;
 * sixteen pads (one red team) hold an 8v8 roster while it waits, and the team entry at the centre is the world spawn. Six
 * stations ({@link LobbyStations}) sit in the walls: four team booths on the west wall and a READY booth on the east wall,
 * each a wall sign and a stone button on team-coloured concrete, and a help sign on the south wall. The mod rewrites the
 * signs live and sends the clicks to the lobby; the rest of the game is the menu (docs/LOBBY_MENU.md).
 */
final class LobbyRoom {
    /** Raise it whenever {@link #plan()} changes: a stale lobby is rebuilt on server start. */
    static final int VERSION = 2;

    static final String DESCRIPTION = "The room the arena server's players spawn in: a sealed, lit hall floating in the void.";

    private LobbyRoom() {}

    static Plan plan() {
        String wall = mc("quartz_bricks"), floor = mc("smooth_quartz"), glass = mc("glass");
        String trim = mc("cut_copper"), glow = mc("sea_lantern");
        Builder b = new Builder("lobby", new Cell(25, 12, 25));
        int top = b.top();
        b.shell(wall, 2, 2, 2, 22, top, 22);
        b.box(2, 1, 2, 22, 1, 22, floor);
        for (int side = 0; side < 4; side++) { // a window band in every wall, above the stations
            b.rotated(side, 12, 12, () -> b.box(5, 5, 0, 19, top - 1, 1, glass));
        }
        b.disc(12, 12, 3, 1, 1, trim);
        b.point(12, 1, 12, glow);
        List<Cell> pads = new ArrayList<>();
        for (int z : new int[] {16, 19}) for (int x = 5; x < 21; x += 2) pads.add(new Cell(x, 2, z));
        for (Cell pad : pads) b.point(pad.x(), 1, pad.z(), trim);
        b.team("red", pads, new Cell(12, 2, 12));
        b.galleryNorth(12, 4, 3, 3, wall);
        for (LobbyStations.Station station : LobbyStations.ALL) {
            if (station.backingMin() != null && station.backingBlock() != null) {
                Cell lo = station.backingMin(), hi = station.backingMax();
                b.box(lo.x(), lo.y(), lo.z(), hi.x(), hi.y(), hi.z(), station.backingBlock());
            }
            b.wallSign(station.sign().x(), station.sign().y(), station.sign().z(), "dark_oak", station.facing());
            if (station.button() != null) {
                b.button(station.button().x(), station.button().y(), station.button().z(), "stone", station.facing());
            }
        }
        List<int[]> lanterns = new ArrayList<>();
        for (int x : new int[] {5, 12, 19}) for (int z : new int[] {9, 14, 20}) lanterns.add(new int[] {x, z});
        b.hangLanterns(lanterns.toArray(int[][]::new));
        b.ensureLight(glow);
        return b.toPlan(new Plan.Capacity(1, pads.size(), 0));
    }
}
