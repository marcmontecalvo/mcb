package com.vulpine.mcb.core.arena.standings;

/** One participant's match (or series): kills, downs, and health dealt, taken and healed. {@code team} is "" in co-op. */
public record Stat(String name, String team, int mobKills, int playerKills, int deaths, double dealt, double taken, double healing) {
    public int kills() { return mobKills + playerKills; }
}
