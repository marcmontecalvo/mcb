package com.vulpine.mcb.core.sim.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.MoveScript;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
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
    void recordedFreezeTicksAreComparedWhenTheyAreThereAndIgnoredWhenNot() {
        var script = MoveReplay.record(header(), held(6, WALK));
        assertEquals(0, script.rows().get(2).seen().frozen());
        var rows = new ArrayList<>(script.rows());
        var seen = rows.get(2).seen();
        rows.set(2, new MoveScript.Row(2, rows.get(2).held(), new MoveScript.Seen(seen.x(), seen.y(), seen.z(),
                seen.vx(), seen.vy(), seen.vz(), seen.onGround(), seen.pose(), seen.sprinting(), 9)));
        var report = MoveReplay.replay(new MoveScript(script.header(), rows), MoveReplay.Tolerance.EXACT);
        assertEquals("frozen", report.first().field());
        rows.set(2, new MoveScript.Row(2, rows.get(2).held(), new MoveScript.Seen(seen.x(), seen.y(), seen.z(),
                seen.vx(), seen.vy(), seen.vz(), seen.onGround(), seen.pose(), seen.sprinting())));
        assertEquals(null, MoveReplay.replay(new MoveScript(script.header(), rows), MoveReplay.Tolerance.EXACT).first());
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

    private static MoveScript.Header onPowderSnow(MoveScript.Gear gear) {
        return new MoveScript.Header("26.3", "25", 1L, new MoveScript.Start(.5, 64, .5, 0, true, 0, -.0784, 0),
                List.of(new MoveScript.Fill(0, 63, 0, 0, 63, 12, "minecraft:powder_snow"),
                        new MoveScript.Fill(0, 61, 0, 0, 62, 12, "minecraft:powder_snow"),
                        new MoveScript.Fill(0, 60, 0, 0, 60, 12, "minecraft:stone")), "test", gear);
    }

    @Test
    void leatherBootsFromTheHeaderStandOnPowderSnow() {
        var walk = held(40, WALK);
        var bare = MoveReplay.record(onPowderSnow(null), walk).rows().get(39).seen();
        var boots = MoveReplay.record(onPowderSnow(new MoveScript.Gear(true, 0)), walk).rows().get(39).seen();
        assertTrue(bare.y() < 63, "bare feet sink");
        assertEquals(64.0, boots.y(), 1e-9);
        assertTrue(boots.onGround());
    }

    @Test
    void frozenTicksFromTheHeaderSlowTheFirstSteps() {
        var walk = held(10, WALK);
        double free = MoveReplay.record(header(), walk).rows().get(9).seen().vz();
        var cold = new MoveScript.Header("26.3", "25", 1L, header().start(), header().world(), "test", new MoveScript.Gear(false, 70));
        double slowed = MoveReplay.record(cold, walk).rows().get(9).seen().vz();
        assertTrue(slowed < free * 0.9, "half frozen walks at about three quarters: " + slowed + " vs " + free);
    }

    @Test
    void gearSurvivesTheFile() {
        var script = MoveReplay.record(onPowderSnow(new MoveScript.Gear(true, 20)), held(3, WALK));
        var out = new StringWriter();
        script.write(out);
        var back = MoveScript.read(new StringReader(out.toString()));
        assertEquals(new MoveScript.Gear(true, 20), back.header().gear());
        assertNull(MoveScript.read(new StringReader(roundTrip(header()))).header().gear());
    }

    private static String roundTrip(MoveScript.Header h) {
        var out = new StringWriter();
        new MoveScript(h, List.of()).write(out);
        return out.toString();
    }

    /** Every live recording of vanilla under tests/data/moves must replay to within a thousandth, tick by tick. */
    @Test
    void everyLiveRecordingOfVanillaReplaysTickByTick() throws IOException {
        Path dir = Path.of("..", "..", "tests", "data", "moves");
        assertTrue(Files.isDirectory(dir), "recordings folder missing: " + dir.toAbsolutePath());
        var failures = new ArrayList<String>();
        int seen = 0;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".jsonl")).sorted().toList()) {
                seen++;
                try (var in = Files.newBufferedReader(file)) {
                    var report = MoveReplay.replay(MoveScript.read(in), new MoveReplay.Tolerance(1e-3, 1e-3));
                    if (report.first() != null) failures.add(file.getFileName() + ": " + report.first());
                }
            }
        }
        assertTrue(seen > 0, "no recordings found");
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }
}
