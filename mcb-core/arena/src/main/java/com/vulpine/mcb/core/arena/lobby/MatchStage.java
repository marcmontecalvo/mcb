package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.world.Cell;

/**
 * The server as a lobby match needs it: arenas to play in and the series that plays them. A {@code Field.Refused} from any
 * of these says why it cannot be. Every call is on the server thread, from the tick.
 */
public interface MatchStage {
    /** How the arena stands: "built", "building", "clearing" or "incomplete"; null when there is none of that name. */
    String arena(String name);

    /** Starts building the arena of this design. */
    void build(String name);

    /** Starts clearing the arena away. */
    void clear(String name);

    /** Where everyone goes when a match is over. */
    Cell exit();

    /** Asks the server's series ({@code SeriesDesk.answer}). */
    JsonObject series(JsonObject request);

    /** Saves what a match was and what came of it; the file, or null when it could not be written. */
    String keep(String id, JsonObject record);

    /** Hears of a match that a fault of ours ended. */
    void fault(String id, RuntimeException error);
}
