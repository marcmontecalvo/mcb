package com.vulpine.mcb.core.body;

/**
 * What a walk is for, as {@link WalkRules#purpose()} names it: every navigation event of the walk carries it, so a log
 * can tell the walks of a pickup tour, a chest fetch and a build apart (their stops, replans and ticks).
 */
public final class WalkPurpose {
    /** To a build stand. */
    public static final String BUILD = "build";
    /** Out of a pocket the body is shut in. */
    public static final String ESCAPE = "escape";
    /** To a dropped item, to pick it up. */
    public static final String PICKUP = "pickup";
    /** To a chest: to take, to put, to place or clear one, or for the block a full one needs. */
    public static final String CHEST = "chest";
    /** To a crafting table. */
    public static final String CRAFT = "craft";
    /** To a furnace, or to where one goes. */
    public static final String SMELT = "smelt";
    /** To where a crafting table goes. */
    public static final String STATION = "station";
    /** Through a tree being felled. */
    public static final String FELL = "fell";
    /** To a block or animal to gather. */
    public static final String GATHER = "gather";
    /** After a target to fight. */
    public static final String ATTACK = "attack";
    /** Away from a threat, or to the gear to meet it. */
    public static final String DEFEND = "defend";
    /** To a bed to sleep in, or to fetch the one put down. */
    public static final String SLEEP = "sleep";
    /** To a teammate to hand food. */
    public static final String FEED = "feed";
    /** To a teammate, to be handed part of the building materials it carries. */
    public static final String SHARE = "share";
    /** To where unwanted items are thrown away. */
    public static final String DISCARD = "discard";
    /** Out to look for what is not in sight yet. */
    public static final String EXPLORE = "explore";
    /** To a place a player asked for. */
    public static final String GOTO = "goto";
    /** After a player being followed. */
    public static final String FOLLOW = "follow";

    private WalkPurpose() {
    }
}
