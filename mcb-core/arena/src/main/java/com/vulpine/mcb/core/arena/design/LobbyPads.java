package com.vulpine.mcb.core.arena.design;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Where bots wait in the lobby: its sixteen pads, so the cell players arrive on stays clear. */
public final class LobbyPads {
    /** The pads in world coordinates, in the order they fill. */
    public static final List<Cell> ALL = Designs.lobby().teams().values().iterator().next().pads().stream()
            .map(pad -> new Cell(Slots.LOBBY_ORIGIN.x() + pad.x(), Slots.LOBBY_ORIGIN.y() + pad.y(), Slots.LOBBY_ORIGIN.z() + pad.z()))
            .toList();

    private LobbyPads() {}

    /** The first pad nobody stands on; with someone on every pad, the first of the emptiest. */
    public static Cell free(Collection<Cell> standing) {
        return Collections.min(ALL, Comparator.comparingInt(pad -> Collections.frequency(standing, pad)));
    }

    /** A bot at {@code at} has a pad to itself; {@code others} is where everyone else stands. */
    public static boolean settled(Cell at, Collection<Cell> others) { return ALL.contains(at) && !others.contains(at); }
}
