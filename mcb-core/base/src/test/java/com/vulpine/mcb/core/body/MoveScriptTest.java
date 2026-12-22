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
    void pitchTiltItemActionsAndTheSceneSurviveTheFile() {
        var setup = new MoveScript.Setup(true, 3, 2, 1, 14, 9.5, java.util.Map.of("speed", 1), true, 3, 2);
        var h = new MoveScript.Header("26.3", "25", 7L, new MoveScript.Start(.5, 64, .5, -90, false, 0, 0, 0, 35),
                List.of(), "glide", null, setup);
        var held = new MoveScript.Held(0, .5, 3, false, false, false, true, -4.5, "rocket:30");
        var seen = new MoveScript.Seen(.5, 64, .5, 0, 0, 0, false, "FALL_FLYING", false, null, 17.0, 2.5);
        var script = new MoveScript(h, List.of(new MoveScript.Row(0, held, seen)));
        var back = MoveScript.read(new StringReader(write(script)));
        assertEquals(script, back);
        assertEquals(35, back.header().start().pitch());
        assertEquals(-4.5, back.rows().get(0).held().tilt());
        assertEquals("rocket:30", back.rows().get(0).held().act());
        assertEquals(setup, back.header().setup());
        assertEquals(17.0, back.rows().get(0).seen().health());
        assertEquals(2.5, back.rows().get(0).seen().fallDistance());
    }

    @Test
    void aScriptWrittenBeforeTheseFieldsStillReads() {
        String old = "{\"format\":\"mcb-move-script\",\"version\":1,\"game\":\"26.3\",\"java\":\"25\",\"seed\":1,"
                + "\"start\":{\"x\":0.5,\"y\":64.0,\"z\":0.5,\"yaw\":0.0,\"onGround\":true,\"vx\":0.0,\"vy\":0.0,\"vz\":0.0},"
                + "\"world\":[],\"note\":\"\"}\n"
                + "{\"tick\":0,\"held\":{\"forward\":1.0,\"strafe\":0.0,\"turn\":0.0,\"jump\":false,\"sprint\":false,"
                + "\"sneak\":false,\"use\":false},\"seen\":{\"x\":0.5,\"y\":64.0,\"z\":0.5,\"vx\":0.0,\"vy\":0.0,\"vz\":0.0,"
                + "\"onGround\":true,\"pose\":\"STANDING\",\"sprinting\":false}}\n";
        var script = MoveScript.read(new StringReader(old));
        assertEquals(0, script.header().start().pitch());
        assertNull(script.header().setup());
        assertEquals(0, script.rows().get(0).held().tilt());
        assertNull(script.rows().get(0).held().act());
        assertNull(script.rows().get(0).seen().health());
        assertNull(script.rows().get(0).seen().fallDistance());
    }

    @Test
    void aHeldStretchActsOnItsFirstTickOnly() {
        var held = new MoveScript.Held(1, 0, 0, false, true, false, false, 2, "rocket:22");
        var stretch = held.over(3);
        assertEquals(3, stretch.size());
        assertEquals(held, stretch.get(0));
        var after = new MoveScript.Held(1, 0, 0, false, true, false, false, 2, null);
        assertEquals(List.of(after, after), stretch.subList(1, 3));
        assertEquals(List.of(), held.over(0));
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
