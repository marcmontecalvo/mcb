package com.vulpine.mcb.arena;

import com.vulpine.mcb.core.arena.series.Field;

/**
 * The bots of a series: what {@link Field} asks of them, answered by the server that holds their bodies and jobs. Server
 * thread; a refusal is a {@link Field.Refused}.
 */
public interface ArenaBots {
    /** Null when no bot of that name is held. */
    Field.Bot body(String name);

    /** Sends a bot to fight in the arena, out of whatever it does; the job's id. */
    String attack(String name, String arena);

    /** Null for a job that is not known. */
    Field.Job job(String id);

    /** Ends whatever the bot does. */
    void halt(String name);

    void team(Field.Side side);

    void disband(String matchId);
}
