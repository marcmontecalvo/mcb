package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.FightOrder.Tactic;
import java.util.List;

/**
 * What the guard decided to do about the hostiles near it.
 *
 * @param reason says what the bot reacts to and why
 * @param target fight: the entity uuid first engaged
 * @param item fight: the weapon; arm: the weapon to fetch
 * @param where arm: the container; regroup: the ally; shelter: the base
 * @param anchor fight: stay within {@code leash} of this (an ally)
 * @param tactic fight: how
 * @param pearl escape: a held ender pearl is thrown when the chaser keeps up ({@link Pearls#escape})
 * @param glide escape: take off on wind charges and glide away ({@link Glides#escape}); wins over the pearl
 */
public record GuardAction(Kind kind, String reason, String target, String item, Point where, Point anchor, Double leash,
                          List<Guard.Threat> threats, Tactic tactic, boolean pearl, boolean glide) {
    public enum Kind {
        NONE, FIGHT, ARM, REGROUP, SHELTER, BURROW, WALK_AWAY, ESCAPE
    }

    public GuardAction {
        threats = threats == null ? List.of() : List.copyOf(threats);
    }

    public GuardAction(Kind kind, String reason, String target, String item, Point where, Point anchor, Double leash,
                       List<Guard.Threat> threats, Tactic tactic) {
        this(kind, reason, target, item, where, anchor, leash, threats, tactic, false, false);
    }

    public GuardAction(Kind kind, String reason, String target, String item, Point where, Point anchor, Double leash,
                       List<Guard.Threat> threats, Tactic tactic, boolean pearl) {
        this(kind, reason, target, item, where, anchor, leash, threats, tactic, pearl, false);
    }

    /** An action that carries only what it saw. */
    static GuardAction of(Kind kind, String reason, Point where, List<Guard.Threat> threats) {
        return new GuardAction(kind, reason, null, null, where, null, null, threats, null);
    }
}
