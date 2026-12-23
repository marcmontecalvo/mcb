package com.vulpine.mcb.core.combat;

import java.util.List;

/**
 * What a hunt reads of an arena match: plain values, no game types. The body side fills it from the match's status.
 * A position is null where the match does not know one (a participant offline).
 */
public interface MatchView {
    /** {@code waves}, {@code teams} or {@code race} (others exist and are not hunted). */
    String mode();

    /** The match's phase: {@code running}, or how it ended ({@code won}, {@code lost}, {@code stopped}). */
    String state();

    /** The wave now under way, counting from 0. */
    int waveIndex();

    /** How many waves the match has. */
    int waves();

    /** The wave mobs alive, wherever they are. */
    List<Mob> waveMobs();

    /** Everyone in the match. */
    List<Participant> participants();

    /** The mobs a team fields (teams mode). */
    List<TeamMob> teamMobs();

    /** A wave mob. */
    record Mob(String uuid, String type, String name, Point at, double health) {}

    /** A player in the match; {@code team} is null in modes without teams. */
    record Participant(String uuid, String name, String team, boolean alive, Point at, double health) {
        /** A player whose health is not known: taken as unhurt. */
        public Participant(String uuid, String name, String team, boolean alive, Point at) {
            this(uuid, name, team, alive, at, Squad.PLAYER_HEALTH);
        }
    }

    /** A mob fighting for a team. */
    record TeamMob(String uuid, String team, String type, String name, Point at, double health, boolean alive) {}
}
