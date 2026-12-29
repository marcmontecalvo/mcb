package com.vulpine.mcb.body;

/**
 * When the off hand holds a totem of undying instead of the shield (pure; BodyTotem reads the game). A totem saves only
 * a body that holds it as it dies, so one carried comes up while the next blows could kill, and the shield comes back
 * once the body has recovered. Evokers drop one each, which is what a raid is won with.
 * Docs: docs/COMBAT.md, "Totems".
 */
final class TotemLogic {
    private TotemLogic() {}

    enum Off { EMPTY, SHIELD, TOTEM, OTHER }

    enum Act { TOTEM, SHIELD, NONE }

    /** A heavy blow before armor: a vindicator's axe or a ravager's bite on hard is about this. */
    static final double HEAVY = 20;
    /** Never lower than this: two blows and a splash can land between one look and the next heal. */
    static final double LEAST = 8;
    /** Health over the line at which the shield comes back. */
    static final double RECOVERED = 4;
    static final double FULL = 20;

    /** The health at and under which the totem is up; `through`: the share of a heavy blow the armor lets through. */
    static double danger(double through) {
        return Math.min(FULL, Math.max(LEAST, HEAVY * through));
    }

    /**
     * What to put in the off hand now. `ours`: the totem there, or the last one, was put up by this rule; one put there
     * by anyone else stays. `health` counts absorption.
     */
    static Act act(Off off, boolean ours, boolean totem, boolean shield, double health, double danger) {
        return switch (off) {
            case OTHER -> Act.NONE;
            case SHIELD -> totem && health <= danger ? Act.TOTEM : Act.NONE;
            case TOTEM -> ours && shield && health >= Math.min(FULL, danger + RECOVERED) ? Act.SHIELD : Act.NONE;
            case EMPTY -> totem && (health <= danger || !shield) ? Act.TOTEM : ours && shield ? Act.SHIELD : Act.NONE;
        };
    }
}
