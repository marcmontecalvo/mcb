package com.vulpine.mcb.arena;

import com.vulpine.mcb.core.arena.design.LobbyStations;
import com.vulpine.mcb.core.arena.design.Slots;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The mod's view of the lobby's physical stations (pure; docs/LOBBY_MENU.md, "Station layout"). The table itself is
 * {@link LobbyStations} in core, which the lobby design builds from too; this only reads it in plain coordinates.
 * Right-clicking a station's sign or its stone button dispatches its payload plus {@code "station": id} as a {@code "lobby"}
 * player command; the help sign (no button, an empty payload) opens the game menu instead. Python rewrites the sign text
 * through {@code arena_lobby_view}.
 */
public final class ArenaLobbyStations {
    public static final String LOBBY_ARENA = Slots.LOBBY;

    /** A station: its id, its wall sign's cell, its button's cell ({@code -1, -1, -1} for none) and its click payload. */
    public record Station(String id, int signX, int signY, int signZ, int buttonX, int buttonY, int buttonZ, Map<String, Object> payload) {
        static Station of(LobbyStations.Station s) {
            var button = s.button();
            return new Station(s.id(), s.sign().x(), s.sign().y(), s.sign().z(),
                    button == null ? -1 : button.x(), button == null ? -1 : button.y(), button == null ? -1 : button.z(),
                    Map.copyOf(s.payload()));
        }

        /** The help sign: the mod opens the game menu for it, with no Python round trip. */
        public boolean help() { return payload.isEmpty(); }

        public boolean hasButton() { return !(buttonX == -1 && buttonY == -1 && buttonZ == -1); }

        public boolean isSign(int lx, int ly, int lz) { return lx == signX && ly == signY && lz == signZ; }

        public boolean isButton(int lx, int ly, int lz) { return hasButton() && lx == buttonX && ly == buttonY && lz == buttonZ; }

        /** What a click on this station dispatches: its payload and {@code "station": id}. */
        public Map<String, Object> click() {
            var out = new LinkedHashMap<String, Object>(payload);
            out.put("station", id);
            return out;
        }
    }

    public static final List<Station> STATIONS = LobbyStations.ALL.stream().map(Station::of).toList();

    private ArenaLobbyStations() {}

    /** The station whose sign or button is at this world cell of the lobby arena at {@code origin}, else null. */
    public static Station at(int[] origin, int worldX, int worldY, int worldZ) {
        if (origin == null || origin.length < 3) return null;
        int lx = worldX - origin[0], ly = worldY - origin[1], lz = worldZ - origin[2];
        for (var station : STATIONS) if (station.isSign(lx, ly, lz) || station.isButton(lx, ly, lz)) return station;
        return null;
    }

    public static Station byId(String id) {
        for (var station : STATIONS) if (station.id().equals(id)) return station;
        return null;
    }
}
