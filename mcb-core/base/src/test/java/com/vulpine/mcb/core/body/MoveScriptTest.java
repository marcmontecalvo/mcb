package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import org.junit.jupiter.api.Test;

class MoveScriptTest {
    private static MoveScript.Header header() {
        return new MoveScript.Header("26.3", "25", 7L,
                new MoveScript.Start(.5, 64, .5, -90, true, 0, 0, 0),
                List.of(new MoveScript.Fill(-2, 63, -3, 6, 63, 3, "minecraft:stone")), "walk");
    }

    private static MoveScript.Row row(int tick, boolean withState) {
        var held = new MoveScript.Held(1, 0, 0, tick == 2, true, false, false);
        var seen = withState ? new MoveScript.Seen(.5 + tick * .1, 64, .5, .1, -.0784, 0, true, "STANDING", true) : null;
        return new MoveScript.Row(tick, held, seen);
    }

    private static String write(MoveScript script) {
        var out = new StringWriter();
        script.write(out);
        return out.toString();
    }

    @Test
    void aScriptIsOneHeaderLineThenOneLinePerTick() {
        var script = new MoveScript(header(), List.of(row(0, true), row(1, true)));
        String text = write(script);
        assertEquals(3, text.strip().lines().count());
        assertTrue(text.lines().findFirst().orElseThrow().contains("\"format\":\"mcb-move-script\""));
    }

    @Test
    void whatIsWrittenReadsBackUnchanged() {
        var script = new MoveScript(header(), List.of(row(0, true), row(1, true), row(2, true)));
        var back = MoveScript.read(new StringReader(write(script)));
        assertEquals(script, back);
    }

    @Test
    void aScriptToReplayCarriesNoObservedState() {
        var script = new MoveScript(header(), List.of(row(0, false), row(1, false)));
        var back = MoveScript.read(new StringReader(write(script)));
        assertNull(back.rows().get(0).seen());
        assertEquals(script, back);
    }

    @Test
    void theHeldControlsKeepEveryKey() {
        var back = MoveScript.read(new StringReader(write(new MoveScript(header(), List.of(row(0, true), row(1, true), row(2, true))))));
        var held = back.rows().get(2).held();
        assertEquals(1, held.forward());
        assertTrue(held.jump());
        assertTrue(held.sprint());
        assertFalse(held.sneak());
        assertFalse(held.use());
    }

    @Test
    void anEmptyFileIsRefusedWithAReason() {
        var e = assertThrows(IllegalArgumentException.class, () -> MoveScript.read(new StringReader("")));
        assertTrue(e.getMessage().contains("header"));
    }

    @Test
    void aFileOfAnotherFormatIsRefused() {
        var e = assertThrows(IllegalArgumentException.class,
                () -> MoveScript.read(new StringReader("{\"format\":\"other\",\"version\":1}\n")));
        assertTrue(e.getMessage().contains("other"));
    }

    @Test
    void aNewerVersionIsRefusedRatherThanReadWrong() {
        var e = assertThrows(IllegalArgumentException.class,
                () -> MoveScript.read(new StringReader("{\"format\":\"mcb-move-script\",\"version\":99}\n")));
        assertTrue(e.getMessage().contains("99"));
    }

    @Test
    void aBadRowNamesItsLine() {
        String text = write(new MoveScript(header(), List.of(row(0, true)))) + "not json\n";
        var e = assertThrows(IllegalArgumentException.class, () -> MoveScript.read(new StringReader(text)));
        assertTrue(e.getMessage().contains("line 3"), e.getMessage());
    }

    @Test
    void ticksMustCountUpFromZero() {
        String text = write(new MoveScript(header(), List.of(row(0, true), row(2, true))));
        var e = assertThrows(IllegalArgumentException.class, () -> MoveScript.read(new StringReader(text)));
        assertTrue(e.getMessage().contains("tick"), e.getMessage());
    }

    @Test
    void blankLinesAreSkipped() {
        String text = write(new MoveScript(header(), List.of(row(0, true)))) + "\n\n";
        assertEquals(1, MoveScript.read(new StringReader(text)).rows().size());
    }
}
