package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SignText.Side;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Writing on signs: each side from its own, dye and ink after the words, the wax last. */
class WriteOpTest {
    private static final Side ORES = new Side(List.of("", "Ores"), "orange", true), EXIT = new Side(List.of("Exit"), "black", false);
    private static final String DYE = "minecraft:orange_dye", GLOW = "minecraft:glow_ink_sac", WAX = "minecraft:honeycomb";
    private static final Cell AT = c(0, 1, 2);

    private final Simulation sim = T.flat();

    /** A body north of the sign, whose front looks north. */
    private SimBody body(Object... items) {
        sim.world().set(AT, "minecraft:oak_sign[rotation=8,waterlogged=false]");
        return sim.addBody("a", c(0, 1, 0), T.items(items));
    }

    private static void failed(Action a, String reason, SignText says) {
        assertEquals(reason, a.reason());
        assertEquals(Optional.of(says), a.sign());
    }

    @Test
    void theSideTheBodyStandsAtGetsItsWordsColorAndGlow() {
        SimBody b = body(DYE, 1, GLOW, 1, WAX, 1);
        SignText wanted = new SignText(ORES, EXIT, true);
        Action a = b.write(AT, true, wanted);
        assertEquals(Action.Status.DONE, a.status(), a.reason());
        assertEquals(Optional.of(new SignText(ORES, null, false)), a.sign(), "no wax before the back is written");
        assertEquals(Map.of(WAX, 1), b.inventory().counts());
        assertEquals("no_line_of_sight", b.write(AT, false, wanted).reason());
        assertEquals(new SignText(ORES, null, false), sim.world().sign(AT));
    }

    @Test
    void waxGoesOnWhenAllIsSaidAndKeepsItSo() {
        SimBody b = body(WAX, 1);
        assertEquals(Optional.of(new SignText(EXIT, null, true)), b.write(AT, true, new SignText(EXIT, null, true)).sign());
        failed(b.write(AT, true, new SignText(ORES, null, false)), "waxed", new SignText(EXIT, null, true));
        assertEquals(Action.Status.DONE, b.write(AT, true, new SignText(EXIT, null, true)).status(), "nothing to change");
    }

    @Test
    void withoutItsDyeTheWordsAreThereAllTheSame() {
        failed(body().write(AT, true, new SignText(ORES, null, false)), "missing_item", new SignText(new Side(ORES.lines(), "black", false), null, false));
    }

    @Test
    void aLookReadsIt() {
        SimBody b = body();
        assertEquals(Optional.of(SignText.BLANK), b.write(AT, true, null).sign());
        assertEquals("not_a_sign", b.write(c(1, 0, 0), true, null).reason());
        sim.world().set(AT, "minecraft:air");
        assertEquals(SignText.BLANK, sim.world().sign(AT), "gone with the sign");
    }
}
