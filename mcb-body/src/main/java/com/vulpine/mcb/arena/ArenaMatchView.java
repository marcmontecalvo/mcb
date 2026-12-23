package com.vulpine.mcb.arena;

import com.vulpine.mcb.core.combat.MatchView;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.combat.Squad;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * An arena match's status, read as the hunt reads it. The status leaves out what a match does not have: the wave
 * clock and its mobs (no waves), team mobs (none fielded), a participant's team (no teams) or position (offline).
 * What it always carries (mode, state, each participant's uuid, name and alive flag) is required: a status without
 * it is refused, not guessed at.
 */
public final class ArenaMatchView implements MatchView {
    private final String mode;
    private final String state;
    private final int waveIndex;
    private final int waves;
    private final List<Mob> waveMobs;
    private final List<Participant> participants;
    private final List<TeamMob> teamMobs;

    private ArenaMatchView(String mode, String state, int waveIndex, int waves, List<Mob> waveMobs,
                           List<Participant> participants, List<TeamMob> teamMobs) {
        this.mode = mode;
        this.state = state;
        this.waveIndex = waveIndex;
        this.waves = waves;
        this.waveMobs = waveMobs;
        this.participants = participants;
        this.teamMobs = teamMobs;
    }

    /** The view of a match status as {@code ArenaMatch.status()} builds it. */
    public static ArenaMatchView of(Map<String, Object> status) {
        var mode = (String) required(status, "mode");
        var state = (String) required(status, "state");
        var waveMobs = new ArrayList<Mob>();
        for (var m : list(status, "wave_mobs")) {
            waveMobs.add(new Mob(text(m, "uuid"), text(m, "type"), (String) m.get("name"), point(m), number(m, "health")));
        }
        var participants = new ArrayList<Participant>();
        for (var p : listRequired(status, "participants")) {
            participants.add(new Participant(text(p, "uuid"), text(p, "name"), (String) p.get("team"),
                    (Boolean) required(p, "alive"), p.containsKey("position") ? point(p) : null,
                    p.containsKey("health") ? number(p, "health") : Squad.PLAYER_HEALTH));
        }
        var teamMobs = new ArrayList<TeamMob>();
        for (var m : list(status, "team_mobs")) {
            // the status lists only the live ones
            teamMobs.add(new TeamMob(text(m, "uuid"), text(m, "team"), text(m, "type"), (String) m.get("name"), point(m),
                    number(m, "health"), true));
        }
        return new ArenaMatchView(mode, state, status.containsKey("wave_index") ? ((Number) status.get("wave_index")).intValue() : 0,
                status.containsKey("waves") ? ((Number) status.get("waves")).intValue() : 0, waveMobs, participants, teamMobs);
    }

    /** The view of a running match. */
    static ArenaMatchView of(ArenaMatch match) { return of(match.status()); }

    /** The name of the arena whose box holds the point, else null. */
    public static String arenaHere(ArenaRegistry registry, String dimension, double x, double y, double z) {
        var arena = registry.atPoint(dimension, x, y, z);
        return arena == null ? null : arena.name();
    }

    @Override public String mode() { return mode; }
    @Override public String state() { return state; }
    @Override public int waveIndex() { return waveIndex; }
    @Override public int waves() { return waves; }
    @Override public List<Mob> waveMobs() { return waveMobs; }
    @Override public List<Participant> participants() { return participants; }
    @Override public List<TeamMob> teamMobs() { return teamMobs; }

    private static Object required(Map<String, Object> row, String key) {
        var value = row.get(key);
        if (value == null) throw new IllegalArgumentException("match status lacks " + key);
        return value;
    }

    private static String text(Map<String, Object> row, String key) { return (String) required(row, key); }

    private static double number(Map<String, Object> row, String key) { return ((Number) required(row, key)).doubleValue(); }

    private static Point point(Map<String, Object> row) {
        var at = (List<?>) required(row, "position");
        return new Point(((Number) at.get(0)).doubleValue(), ((Number) at.get(1)).doubleValue(), ((Number) at.get(2)).doubleValue());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> status, String key) {
        var value = status.get(key);
        return value == null ? List.of() : (List<Map<String, Object>>) value;
    }

    private static List<Map<String, Object>> listRequired(Map<String, Object> status, String key) {
        required(status, key);
        return list(status, key);
    }
}
