package com.vulpine.mcb.body;

import com.vulpine.mcb.body.TotemLogic.Act;

public final class TotemLogicTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) {
        // how low is low: a heavy blow (20 raw) through what is worn, never under four hearts
        check(TotemLogic.danger(.13) == 8, "netherite with Protection IV: four hearts");
        check(TotemLogic.danger(.8) == 16, "iron: a vindicator takes 16");
        check(TotemLogic.danger(1) == 20, "bare: any time");

        // shield in the off hand, a totem in the pack
        check(TotemLogic.act(TotemLogic.Off.SHIELD, false, true, false, 12, 8) == Act.NONE, "healthy: the shield stays");
        check(TotemLogic.act(TotemLogic.Off.SHIELD, false, true, false, 8, 8) == Act.TOTEM, "low: the totem comes up");
        check(TotemLogic.act(TotemLogic.Off.SHIELD, false, false, false, 3, 8) == Act.NONE, "low, no totem carried");
        // the totem it put up itself goes back once health is well over the line, not at the line
        check(TotemLogic.act(TotemLogic.Off.TOTEM, true, false, true, 9, 8) == Act.NONE, "just over: it stays up");
        check(TotemLogic.act(TotemLogic.Off.TOTEM, true, false, true, 12, 8) == Act.SHIELD, "recovered: the shield again");
        check(TotemLogic.act(TotemLogic.Off.TOTEM, true, false, true, 20, 20) == Act.SHIELD, "full health is recovered whatever is worn");
        check(TotemLogic.act(TotemLogic.Off.TOTEM, true, false, false, 20, 8) == Act.NONE, "no shield to take instead");
        check(TotemLogic.act(TotemLogic.Off.TOTEM, false, true, true, 20, 8) == Act.NONE, "a totem someone else put there is left alone");
        // the totem spent: the next one while still low, else the shield
        check(TotemLogic.act(TotemLogic.Off.EMPTY, true, true, true, 5, 8) == Act.TOTEM, "spent, still low, one more");
        check(TotemLogic.act(TotemLogic.Off.EMPTY, true, false, true, 5, 8) == Act.SHIELD, "spent, none left");
        check(TotemLogic.act(TotemLogic.Off.EMPTY, false, true, false, 20, 8) == Act.TOTEM, "an empty hand and no shield: hold it");
        check(TotemLogic.act(TotemLogic.Off.EMPTY, false, false, true, 20, 8) == Act.NONE, "dressing is the wear op's");
        // a torch or a map in the off hand is not gear: only a body in danger drops it
        check(TotemLogic.act(TotemLogic.Off.OTHER, false, true, true, 4, 8) == Act.NONE, "something else in hand");
        System.out.println("TotemLogicTest ok");
    }
}
