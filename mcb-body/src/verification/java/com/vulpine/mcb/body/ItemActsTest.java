package com.vulpine.mcb.body;

public final class ItemActsTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static boolean refused(String text) {
        try { ItemActs.parse(text); return false; } catch (BodyActions.Fail fail) { return true; }
    }

    public static void main(String[] args) {
        var thrown = ItemActs.parse("wind_charge");
        check(thrown.kind() == ItemActs.Kind.WIND_CHARGE && thrown.args().length == 0, "a throw carries no numbers");
        var burst = ItemActs.parse("wind_burst:1.5,-60,2");
        check(burst.kind() == ItemActs.Kind.WIND_BURST && burst.args()[1] == -60, "a burst names its place");
        check(ItemActs.parse("rocket:22").args()[0] == 22, "rocket lifetime");
        check(ItemActs.parse("riptide:3").args()[0] == 3, "riptide level");
        check(ItemActs.parse("knockback:0.4,1,0").arg(3, 0) == 0, "no resistance unless given");
        check(ItemActs.parse("knockback:0.4,1,0,0.5").arg(3, 0) == 0.5, "resistance given");
        check(ItemActs.parse("explosion:0,0,0,4,1").args().length == 5, "explosion");
        check(ItemActs.parse("ender_pearl").kind() == ItemActs.Kind.ENDER_PEARL, "a pearl throw");
        check(refused("ender_pearl:1"), "a pearl carries no numbers");
        check(ItemActs.parse("lunge:3").args()[0] == 3, "lunge level");
        check(refused("lunge"), "a lunge names its level");
        check(ItemActs.parse("smash").kind() == ItemActs.Kind.SMASH, "a mace smash");
        check(refused("smash:1"), "a smash carries no numbers");
        check(refused("teleport:1"), "unknown act");
        check(refused("rocket"), "too few numbers");
        check(refused("wind_charge:1"), "too many numbers");
        check(refused("riptide:x"), "not a number");
    }
}
