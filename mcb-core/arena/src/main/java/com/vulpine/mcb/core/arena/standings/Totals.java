package com.vulpine.mcb.core.arena.standings;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One player's series: matches played, wins (their team's, or the co-op match won), kills, downs and health dealt,
 * taken and healed, summed (health to a tenth). {@code team} is "" in co-op.
 */
public record Totals(String name, String team, int matches, int wins, int mobKills, int playerKills, int deaths, double dealt, double taken,
                     double healing) {
    public int kills() { return mobKills + playerKills; }

    /** This match's numbers added in; {@code won} when the match counts as a win for this player. */
    Totals plus(Stat stat, boolean won) {
        return new Totals(name, team, matches + 1, wins + (won ? 1 : 0), mobKills + stat.mobKills(), playerKills + stat.playerKills(),
                deaths + stat.deaths(), Palette.tenth(dealt + stat.dealt()), Palette.tenth(taken + stat.taken()),
                Palette.tenth(healing + stat.healing()));
    }

    /** The totals as a table row (the same figures as a match's). */
    public Stat toStat() { return new Stat(name, team, mobKills, playerKills, deaths, dealt, taken, healing); }

    /** The report's row for a player: the keys a match's players carry, plus matches, wins and kills. */
    public Map<String, Object> row() {
        var out = new LinkedHashMap<String, Object>();
        if (!team.isEmpty()) out.put("team", team);
        out.put("matches", matches);
        out.put("wins", wins);
        out.put("kills", kills());
        out.put("mob_kills", mobKills);
        out.put("player_kills", playerKills);
        out.put("deaths", deaths);
        out.put("damage_dealt", dealt);
        out.put("damage_taken", taken);
        out.put("healing", healing);
        return out;
    }
}
