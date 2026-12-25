package com.vulpine.mcb.core.arena.plan;

import java.util.List;
import java.util.regex.Pattern;

/** The numbers every arena plan is held to (docs/ARENA_RUNTIME.md). */
public final class PlanLimits {
    public static final int SCHEMA = 1;
    /** One fill places at most this many blocks, so a build slice never hitches. */
    public static final int MAX_FILL_VOLUME = 32768;
    public static final int MAX_HEIGHT = 64;
    public static final int MAX_FOOTPRINT = 256;
    public static final int MAX_PALETTE = 255;
    public static final List<String> TEAM_NAMES = List.of("red", "blue", "green", "yellow", "purple", "aqua",
            "orange", "white");
    /** Players on one team, and in one match: what one server has been laid out for, bots and people together. */
    public static final int MAX_PER_TEAM = 32, MAX_PLAYERS = 64;
    /** A team bigger than its pads starts this many to a pad at most; players push each other clear. */
    public static final int PLAYERS_PER_PAD = 4;
    /** A mob spawn is at least this far (flat distance) from every team pad, so nothing rises on top of a player. */
    public static final int MIN_SPAWN_DISTANCE = 6;
    /** Every floor cell is lit to at least this block light. */
    public static final int MIN_LIGHT = 8;
    public static final int MAX_DROP = 3;
    /** Caps the parser keeps on whatever a client sends, before the validator looks at geometry. */
    public static final int MAX_FILLS = 5000;
    public static final int MAX_PADS = 64;
    public static final int MAX_SPAWNS = 64;
    public static final int MAX_TEAMS = 8;
    public static final int MAX_MOBS = 512;
    /** Cells a plan may place in all (two full 256-cube volumes). */
    public static final long MAX_CELLS = 33_554_432L;
    public static final String AIR = "minecraft:air";
    /** What an arena, or a team in a request, may be called: the registry name (a plan's own name is stricter, see the validator). */
    public static final Pattern ARENA_NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    /** The plan name whose wall signs and buttons are the lobby's menu stations. */
    public static final String LOBBY = "lobby";

    private PlanLimits() {}
}
