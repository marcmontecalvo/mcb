package com.vulpine.mcb.core.sim.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.MoveScript;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MoveReplayTest {
    private static MoveScript.Header header() {
        return new MoveScript.Header("26.3", "25", 1L, new MoveScript.Start(.5, 64, .5, -90, true, 0, 0, 0),
                List.of(new MoveScript.Fill(-4, 63, -4, 30, 63, 4, "minecraft:stone")), "test");
    }

    private static List<MoveScript.Held> held(int ticks, MoveScript.Held h) {
        var out = new ArrayList<MoveScript.Held>();
        for (int i = 0; i < ticks; i++) out.add(h);
        return out;
    }

    private static final MoveScript.Held WALK = new MoveScript.Held(1, 0, 0, false, false, false, false);
    private static final MoveScript.Held SPRINT_JUMP = new MoveScript.Held(1, 0, 0, true, true, false, false);
    private static final MoveScript.Held SNEAK = new MoveScript.Held(1, 0, 0, false, false, true, false);
    private static final MoveScript.Held EAT = new MoveScript.Held(1, 0, 0, false, false, false, true);

    private static List<MoveScript.Held> mixed() {
        var all = new ArrayList<MoveScript.Held>();
        all.addAll(held(10, MoveScript.Held.NONE));
        all.addAll(held(20, WALK));
        all.addAll(held(30, SPRINT_JUMP));
        all.addAll(held(15, SNEAK));
        all.addAll(held(15, EAT));
        all.addAll(held(10, MoveScript.Held.NONE));
        return all;
    }

    @Test
    void aRecordingReplaysWithNoDifference() {
        var script = MoveReplay.record(header(), mixed());
        var report = MoveReplay.replay(script, MoveReplay.Tolerance.EXACT);
        assertNull(report.first(), () -> String.valueOf(report.first()));
        assertEquals(script.rows().size(), report.ticks());
        assertEquals(0, report.maxPosition(), 0);
    }

    @Test
    void aRecordingSurvivesTheFileAndReplaysTheSame() {
        var out = new StringWriter();
        MoveReplay.record(header(), mixed()).write(out);
        var report = MoveReplay.replay(MoveScript.read(new StringReader(out.toString())), MoveReplay.Tolerance.EXACT);
        assertNull(report.first(), () -> String.valueOf(report.first()));
    }

    @Test
    void aRecordingHoldsWhatTheBodyDid() {
        var script = MoveReplay.record(header(), held(20, WALK));
        var last = script.rows().get(19).seen();
        assertTrue(last.x() > 1.5, "walked +x from .5: " + last.x());
        assertTrue(last.onGround());
        assertEquals("STANDING", last.pose());
    }

    @Test
    void theFirstTickThatDiffersIsNamedWithTheField() {
        var script = MoveReplay.record(header(), held(20, WALK));
        var rows = new ArrayList<>(script.rows());
        var wrong = rows.get(7).seen();
        rows.set(7, new MoveScript.Row(7, rows.get(7).held(), new MoveScript.Seen(wrong.x() + .05, wrong.y(), wrong.z(),
                wrong.vx(), wrong.vy(), wrong.vz(), wrong.onGround(), wrong.pose(), wrong.sprinting())));
        var report = MoveReplay.replay(new MoveScript(script.header(), rows), new MoveReplay.Tolerance(.01, .01));
        assertNotNull(report.first());
        assertEquals(7, report.first().tick());
        assertEquals("x", report.first().field());
        assertEquals(.05, report.maxPosition(), 1e-9);
    }

    @Test
    void aDifferenceInsideTheToleranceIsNotReported() {
        var script = MoveReplay.record(header(), held(20, WALK));
        var rows = new ArrayList<>(script.rows());
        var seen = rows.get(5).seen();
        rows.set(5, new MoveScript.Row(5, rows.get(5).held(), new MoveScript.Seen(seen.x() + .004, seen.y(), seen.z(),
                seen.vx(), seen.vy(), seen.vz(), seen.onGround(), seen.pose(), seen.sprinting())));
        var report = MoveReplay.replay(new MoveScript(script.header(), rows), new MoveReplay.Tolerance(.01, .01));
        assertNull(report.first());
        assertEquals(.004, report.maxPosition(), 1e-9);
    }

    @Test
    void aFlagThatDiffersIsReported() {
        var script = MoveReplay.record(header(), held(10, WALK));
        var rows = new ArrayList<>(script.rows());
        var seen = rows.get(3).seen();
        rows.set(3, new MoveScript.Row(3, rows.get(3).held(), new MoveScript.Seen(seen.x(), seen.y(), seen.z(),
                seen.vx(), seen.vy(), seen.vz(), !seen.onGround(), seen.pose(), seen.sprinting())));
        var report = MoveReplay.replay(new MoveScript(script.header(), rows), new MoveReplay.Tolerance(.01, .01));
        assertEquals("onGround", report.first().field());
    }

    @Test
    void aScriptWithoutObservedStateJustReplaysAndHasNoDifference() {
        var rows = new ArrayList<MoveScript.Row>();
        for (int i = 0; i < 10; i++) rows.add(new MoveScript.Row(i, WALK, null));
        var report = MoveReplay.replay(new MoveScript(header(), rows), MoveReplay.Tolerance.EXACT);
        assertNull(report.first());
        assertEquals(10, report.ticks());
    }

    @Test
    void aStrafeIsRefusedUntilTheBodyMovesSideways() {
        var rows = List.of(new MoveScript.Row(0, new MoveScript.Held(0, 1, 0, false, false, false, false), null));
        assertThrows(IllegalArgumentException.class, () -> MoveReplay.replay(new MoveScript(header(), rows), MoveReplay.Tolerance.EXACT));
    }

    @Test
    void theWorldComesFromTheHeader() {
        // no floor: the body falls; with the floor it stands
        var open = new MoveScript.Header("26.3", "25", 1L, new MoveScript.Start(.5, 64, .5, -90, false, 0, 0, 0), List.of(), "");
        var fell = MoveReplay.record(open, held(10, MoveScript.Held.NONE)).rows().get(9).seen();
        assertFalse(fell.onGround());
        assertTrue(fell.y() < 64);
    }
}
