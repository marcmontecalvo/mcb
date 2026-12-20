package com.vulpine.mcb.core.arena.design;

import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The physical stations in the lobby's walls (docs/LOBBY_MENU.md, "Station layout"): a wall sign (its text is the mod's,
 * live) and a stone button on a backing block. Right-clicking either sends the station's payload plus its id as a lobby
 * command; the help sign has no button and no payload (the mod opens the game menu). One table: the lobby design builds
 * from it and the mod's click handling reads it. Cells are local to the lobby's minimum corner.
 */
public final class LobbyStations {
    private LobbyStations() {}

    /**
     * One station. {@code button} and the {@code backing*} fields are null when the station has none; {@code payload} is
     * empty for the help sign.
     */
    public record Station(
            String id,
            Cell sign,
            Cell button,
            String backingBlock,
            Cell backingMin,
            Cell backingMax,
            String facing,
            Map<String, String> payload) {
        public Station {
            payload = Map.copyOf(payload);
        }

        /** The help sign: the mod opens the game menu for it. */
        public boolean help() {
            return payload.isEmpty();
        }

        public boolean hasButton() {
            return button != null;
        }

        public boolean isSign(int lx, int ly, int lz) {
            return sign.x() == lx && sign.y() == ly && sign.z() == lz;
        }

        public boolean isButton(int lx, int ly, int lz) {
            return button != null && button.x() == lx && button.y() == ly && button.z() == lz;
        }

        /** What a click on this station dispatches: its payload and {@code "station": id}. */
        public Map<String, String> click() {
            Map<String, String> out = new LinkedHashMap<>(payload);
            out.put("station", id);
            return out;
        }
    }

    private static Station join(String team, int z) {
        return new Station(
                "join_" + team,
                new Cell(2, 3, z),
                new Cell(2, 2, z),
                "minecraft:" + team + "_concrete",
                new Cell(1, 2, z - 1),
                new Cell(1, 4, z + 1),
                "east",
                Map.of("action", "join", "team", team));
    }

    public static final List<Station> ALL = List.of(
            // West wall: the four team booths
            join("red", 7),
            join("blue", 11),
            join("green", 15),
            join("yellow", 19),
            // East wall: the READY booth
            new Station(
                    "ready",
                    new Cell(22, 3, 12),
                    new Cell(22, 2, 12),
                    "minecraft:lime_concrete",
                    new Cell(23, 2, 11),
                    new Cell(23, 4, 13),
                    "west",
                    Map.of("action", "ready_toggle")),
            // South wall: a sign telling where the game menu is
            new Station("help", new Cell(12, 3, 22), null, null, null, null, "north", Map.of()));

    /** The station whose sign or button is at this world cell of the lobby standing at {@code origin}, else null. */
    public static Station at(Cell origin, int worldX, int worldY, int worldZ) {
        if (origin == null) return null;
        int lx = worldX - origin.x(), ly = worldY - origin.y(), lz = worldZ - origin.z();
        for (Station station : ALL) if (station.isSign(lx, ly, lz) || station.isButton(lx, ly, lz)) return station;
        return null;
    }

    public static Station byId(String id) {
        for (Station station : ALL) if (station.id().equals(id)) return station;
        return null;
    }
}
