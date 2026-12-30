package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Objects;

/**
 * One fight a body is asked to run until its target is dead, it must break off, or the time is up.
 *
 * @param entity uuid of the one thing to fight, or null for every hostile within {@code radius}
 * @param weapon item id to fight with, or null for the body's own choice
 * @param radius how far away a target may be
 * @param floor health at or below which the body breaks off
 * @param maxTicks when it gives up
 * @param anchor where the body keeps to (a guard's post), or null to range freely
 * @param leash how far from the anchor it may chase; ignored without an anchor
 * @param allowPlayer a player may be the target
 * @param allow the entity type (namespaced) of a boss this order is for, taken out of the never-engage set for this fight only; or null
 * @param group who else is in it on either side
 */
public record FightOrder(String entity, String weapon, Tactic tactic, int radius, int floor, int maxTicks, Cell anchor, int leash,
        boolean allowPlayer, String allow, Group group) {
    public static final int DEFAULT_LEASH = 6;

    public static final int DEFAULT_RADIUS = 12;
    public static final int DEFAULT_FLOOR = 6;
    public static final int DEFAULT_MAX_TICKS = 600;

    /**
     * How far (level, blocks) from its target a smash launches. The mob goes on walking in while the body stands still,
     * throws and leaves the ground, and a mob that arrives first knocks the launch away: a vindicator covers two blocks
     * of it. What is left the body drifts while it is up, on the standing launch too.
     */
    public static final double LAUNCH_GAP = 4.5;

    /** How the body moves and strikes; the mod's fight styles. A {@code KITE} runs from everyone hunting it and shoots whenever it has the room. A {@code DEFLECT} stands and lets a ghast shoot: the fireball is hit back at it. */
    public enum Style {
        MELEE, POKE, LANCE, HIT_AND_BACK, SNIPE, THROW, HUNT, SMASH, KITE, DEFLECT
    }

    /**
     * The others in a fight, by uuid; the body looks up where they are as it moves.
     *
     * @param pack those hunting the same target with it: it comes at the target from its own side
     * @param rivals the enemies a body that keeps away keeps away from, its target among them or not
     */
    public record Group(List<String> pack, List<String> rivals) {
        public static final Group NONE = new Group(List.of(), List.of());

        public Group {
            pack = List.copyOf(pack);
            rivals = List.copyOf(rivals);
        }
    }

    /**
     * How a smash gets the body above its target. The mace is an opener, never a ledge hunt: a body is lifted
     * only by something that costs it no walking, and strikes the one blow from the air before it swaps to a sword
     * or an axe.
     */
    public enum Lift {
        /** A wind charge thrown at its own feet and a jump on top of the burst: the high launch, the hardest blow. */
        WIND,
        /** The wind charge alone, thrown standing: about half as high, so down again sooner, and it fits a lower ceiling. */
        WIND_STAND,
        /** Rocket-boosted elytra climb, then a dive onto the target; a water bucket under the miss. */
        DIVE,
        /** A Riptide trident thrown in water or rain, which flings the body up and over; a water bucket under the miss. */
        RIPTIDE;

        /** Whether a wind charge does the lifting. */
        public boolean wind() {
            return this == WIND || this == WIND_STAND;
        }
    }

    /**
     * @param crit strike on the way down from a jump
     * @param sweep let a sword hit what stands beside the target
     * @param keepMin nearest the body lets the target come; with {@code keepMax} 0 for no stand-off
     * @param keepMax farthest it lets the target get
     * @param melee item id swung when the target comes too near for the weapon (or, for a smash, once the blow is struck), or null
     * @param noGaze never look the target in the eyes
     * @param lift how a smash is lifted; null unless the style is {@link Style#SMASH}
     */
    public record Tactic(Style style, boolean crit, boolean sweep, double keepMin, double keepMax, String melee, boolean noGaze, Lift lift) {
        /** Walk up and swing, with critical hits. */
        public static final Tactic MELEE = new Tactic(Style.MELEE, true, true, 0, 0, null, false);
        /** Charge with a spear held out. */
        public static final Tactic LANCE = new Tactic(Style.LANCE, false, true, 0, 0, null, false);

        /** Any tactic that needs no lift. */
        public Tactic(Style style, boolean crit, boolean sweep, double keepMin, double keepMax, String melee, boolean noGaze) {
            this(style, crit, sweep, keepMin, keepMax, melee, noGaze, null);
        }

        public Tactic {
            Objects.requireNonNull(style, "style");
            if (keepMin < 0 || keepMax < keepMin) throw new IllegalArgumentException("a stand-off needs 0 <= near <= far: " + keepMin + ", " + keepMax);
            if (style == Style.SMASH && lift == null) throw new IllegalArgumentException("a smash needs a lift");
            if (style != Style.SMASH && lift != null) throw new IllegalArgumentException("only a smash has a lift");
        }

        /** Strike the opening blow with the mace from the air a {@code lift} gives, then swing {@code melee}. */
        public static Tactic smash(Lift lift, String melee) {
            return new Tactic(Style.SMASH, false, false, 0, 0, melee, false, lift);
        }

        /** Shoot at the target from between {@code near} and {@code far} blocks, following what runs. */
        public static Tactic snipe(double near, double far) {
            return new Tactic(Style.SNIPE, false, true, near, far, null, false);
        }

        /** Run after an animal and swing at it alone. */
        public static Tactic hunt(boolean crit) {
            return new Tactic(Style.HUNT, crit, false, 0, 0, null, false);
        }

        /** Whether it keeps its distance. */
        public boolean standsOff() {
            return keepMax > 0;
        }
    }

    public FightOrder(String entity, String weapon, Tactic tactic, int radius, int floor, int maxTicks) {
        this(entity, weapon, tactic, radius, floor, maxTicks, null, DEFAULT_LEASH, false, null, Group.NONE);
    }

    public FightOrder(String entity, String weapon, Tactic tactic, int radius, int floor, int maxTicks, Cell anchor, int leash,
            boolean allowPlayer) {
        this(entity, weapon, tactic, radius, floor, maxTicks, anchor, leash, allowPlayer, null, Group.NONE);
    }

    public FightOrder {
        Objects.requireNonNull(tactic, "tactic");
        Objects.requireNonNull(group, "group");
        if (leash <= 0) throw new IllegalArgumentException("a leash must be positive: " + leash);
        if (radius <= 0 || floor < 0 || maxTicks <= 0) {
            throw new IllegalArgumentException("a fight needs a radius, a floor and a time: " + radius + ", " + floor + ", " + maxTicks);
        }
    }

    /** One target, everything else as the body usually fights. */
    public static FightOrder target(String entity, String weapon, Tactic tactic) {
        return new FightOrder(Objects.requireNonNull(entity, "entity"), weapon, tactic, DEFAULT_RADIUS, DEFAULT_FLOOR, DEFAULT_MAX_TICKS);
    }

    public FightOrder radius(int blocks) {
        return new FightOrder(entity, weapon, tactic, blocks, floor, maxTicks, anchor, leash, allowPlayer, allow, group);
    }

    public FightOrder floor(int health) {
        return new FightOrder(entity, weapon, tactic, radius, health, maxTicks, anchor, leash, allowPlayer, allow, group);
    }

    /** Keep to {@code post}, chasing no farther than {@code leash} blocks from it. */
    public FightOrder guarding(Cell post, int leash) {
        return new FightOrder(entity, weapon, tactic, radius, floor, maxTicks, Objects.requireNonNull(post, "post"), leash, allowPlayer, allow, group);
    }

    /** Fight a planned boss of this type, which is otherwise never engaged. */
    public FightOrder allowing(String bossType) {
        return new FightOrder(entity, weapon, tactic, radius, floor, maxTicks, anchor, leash, allowPlayer, Objects.requireNonNull(bossType, "bossType"), group);
    }

    /** A player may be the target. */
    public FightOrder allowingPlayer() {
        return new FightOrder(entity, weapon, tactic, radius, floor, maxTicks, anchor, leash, true, allow, group);
    }

    /** Fought along with, and against, these others. */
    public FightOrder among(Group others) {
        return new FightOrder(entity, weapon, tactic, radius, floor, maxTicks, anchor, leash, allowPlayer, allow, others);
    }
}
