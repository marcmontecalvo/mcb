package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;

/**
 * The game as orders need it, with every bot by the name players know it by. What needs a body throws {@link Refused#away}
 * while the bot has none. Server thread.
 */
public interface World {
    /** The bots that are in, the first one first. */
    List<String> bots();

    /** The people and bots online, by name. */
    List<String> players();

    /** Whether the bot's body can take a job now. */
    boolean ready(String bot);

    /** Where its feet are, or null without a body. */
    List<Double> position(String bot);

    /** The id of the dimension somebody online, a person or a bot, is in; null for one who is not there. */
    String dimension(String name);

    /** How many of each item its body carries that it can do without: no tools, weapons, armor, food or anything of a kind of its own. */
    Map<String, Integer> spare(String bot);

    /** Remembers with the world what the bot goes on with after a death or a restart; null: nothing. */
    void keep(String bot, JsonObject order);

    /** What was kept last, or null. */
    JsonObject kept(String bot);

    /** The chests, barrels and shulker boxes within so many blocks of a place in the bot's world, nearest first. */
    JsonArray chests(String bot, List<Double> near, int blocks);

    /** The middle of its base in the world it is in: the place named base, else its home; null when it has neither. */
    JsonArray base(String bot);

    /** What a player asking after it is shown: {@code body_state, position, health, food, inventory, players}; empty without a body. */
    JsonObject look(String bot);

    /**
     * Starts a job on its body: {@code {job_id, kind, ...}} with {@code replace: true}, or {@code when: "queue"} to run it
     * after those it has.
     *
     * @throws RuntimeException {@code code: detail}, and then nothing has changed
     */
    void start(String bot, JsonObject request);

    /** A job as the hub shows it ({@code kind, status, state}); null for one it does not know. */
    JsonObject job(String id);

    /** The id of the job its body is in, or null. */
    String jobOf(String bot);

    /**
     * Has the bot work on a build with those already on it: it leaves what it was doing. {@code part} is the part it is asked
     * to take, null for wherever it is needed; one already on the build only changes its part.
     *
     * @throws RuntimeException {@code code: detail}, and then nothing has changed
     */
    void join(String bot, String id, String part);

    /** What jobs call its body. Null without one. */
    String bodyId(String bot);

    /** Ends everything its body does or was going to. */
    void halt(String bot);

    /** What the guard is doing with the body. {@code defending} is why it defends itself, or null; {@code resting} in seconds. */
    record Guarding(String defending, boolean sleeping, boolean chore, double resting) {
        boolean busy() { return defending != null || sleeping || chore; }
    }

    Guarding guarding(String bot);

    /** Has the guard let go of the body, and leave it be for a while. */
    void rest(String bot);

    /** The guard's settings, after these changes. */
    JsonObject defense(String bot, JsonObject changes);

    JsonArray places(String bot);

    /** Names a place; {@code cell} null is where the bot stands, {@code dimension} null the one it is in. */
    JsonObject remember(String bot, String name, JsonArray cell, String dimension);

    /** Drops the place of that name the bot would find, in whichever dimension; false when there is none. */
    boolean forget(String bot, String name);

    /** The order for the fight the bot holds; {@code next}, unless null, replaces it. */
    JsonObject tactic(String bot, JsonObject next, String by);

    /** The bot's team as its board shows it. */
    JsonObject team(String bot);

    /** Every team and who is on it. */
    Map<String, List<String>> teams();

    /** Writes a line on the team's board, where its bots hear it. */
    void teamNote(String team, String sender, String text);

    /** Speaks in the game's chat, to one player or ({@code to} null) to everyone. */
    void speak(String bot, String text, String to);

    /** How much the bot logs, {@code lab} or {@code live}; {@code next}, unless null, changes it. */
    String logLevel(String bot, String next);

    /** For the host's log and event stream. */
    void emit(String type, JsonObject data);

    /** What a job given in chat came to ({@code job_progress}, {@code job_finished}), for the bot to say. */
    void news(String bot, String type, JsonObject job);
}
