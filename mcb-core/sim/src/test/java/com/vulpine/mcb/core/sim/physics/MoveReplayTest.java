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

    private static double walked(List<MoveScript.Fill> world, MoveScript.Held keys, int soulSpeed, int swiftSneak) {
        var setup = new MoveScript.Setup(false, 0, 0, 0, 20, 0, null, false, soulSpeed, swiftSneak);
        var h = new MoveScript.Header("26.3", "25", 1L, header().start(), world, "scene", null, setup);
        return MoveReplay.record(h, held(20, keys)).rows().get(19).seen().x();
    }

    @Test
    void theSetupWearsSwiftSneakAndSoulSpeed() {
        var stone = header().world();
        var soul = List.of(new MoveScript.Fill(-4, 63, -4, 30, 63, 4, "minecraft:soul_soil"));
        assertTrue(walked(stone, SNEAK, 0, 3) > walked(stone, SNEAK, 0, 0) + .5);
        assertTrue(walked(soul, WALK, 3, 0) > walked(soul, WALK, 0, 0) + .5);
    }

    private static MoveScript.Seen after(double startY, List<MoveScript.Held> keys, java.util.Map<String, Integer> effects) {
        var start = new MoveScript.Start(.5, startY, .5, -90, startY == 64, 0, 0, 0);
        var setup = new MoveScript.Setup(false, 0, 0, 0, 20, 0, effects, false, 0, 0);
        var h = new MoveScript.Header("26.3", "25", 1L, start, header().world(), "scene", null, setup);
        var rows = MoveReplay.record(h, keys).rows();
        return rows.get(rows.size() - 1).seen();
    }

    /** The game counts an effect down before the body travels, so one with n ticks left moves the body for n - 1. */
    @Test
    void anEffectEndsWhenItsTicksRunOut() {
        var start = new MoveScript.Start(.5, 64, .5, -90, true, 0, 0, 0);
        var setup = new MoveScript.Setup(false, 0, 0, 0, 20, 0, java.util.Map.of("levitation", 1), false, 0, 0, 0,
                java.util.Map.of("levitation", 5));
        var h = new MoveScript.Header("26.3", "25", 1L, start, header().world(), "scene", null, setup);
        var rows = MoveReplay.record(h, held(8, MoveScript.Held.NONE)).rows();
        assertTrue(rows.get(3).seen().vy() > rows.get(2).seen().vy(), "the fourth tick still levitates");
        assertTrue(rows.get(4).seen().vy() < rows.get(3).seen().vy(), "the fifth tick does not");
    }

    /** Both of two effects end on their own tick: the one still running keeps working. */
    @Test
    void anEffectThatEndsLeavesTheOthersOn() {
        var still = held(40, MoveScript.Held.NONE);
        var start = new MoveScript.Start(.5, 74, .5, -90, false, 0, 0, 0);
        var setup = new MoveScript.Setup(false, 0, 0, 0, 20, 0, java.util.Map.of("levitation", 0, "slow_falling", 0), false,
                0, 0, 0, java.util.Map.of("levitation", 4));
        var h = new MoveScript.Header("26.3", "25", 1L, start, header().world(), "scene", null, setup);
        var last = MoveReplay.record(h, still).rows().get(39).seen();
        assertEquals(20, last.health(), 1e-9);
        assertTrue(last.vy() < 0 && last.vy() > -.4, "falling slowly: " + last.vy());
    }

    @Test
    void resistanceTakesAFifthOfAFallForEachLevel() {
        var still = held(30, MoveScript.Held.NONE);
        assertEquals(13, after(74, still, java.util.Map.of()).health(), 1e-9);
        assertEquals(15.8f, after(74, still, java.util.Map.of("resistance", 1)).health(), 1e-9);
    }

    @Test
    void jumpBoostAddsABlockOfSafeFallForEachLevel() {
        var still = held(30, MoveScript.Held.NONE);
        assertEquals(15, after(74, still, java.util.Map.of("jump_boost", 1)).health(), 1e-9);
    }

    @Test
    void blindnessStopsASprint() {
        var run = held(10, new MoveScript.Held(1, 0, 0, false, true, false, false));
        assertTrue(after(64, run, java.util.Map.of()).sprinting());
        assertFalse(after(64, run, java.util.Map.of("blindness", 0)).sprinting());
    }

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
    void aStrafeMovesTheBodySidewaysToItsLook() {
        // yaw -90 looks along +x, so the left key moves it along -z... the left of +x is -z in this game
        var left = new MoveScript.Held(0, 1, 0, false, false, false, false);
        var seen = MoveReplay.record(header(), held(15, left)).rows().get(14).seen();
        assertTrue(Math.abs(seen.z() - .5) > .5, "moved sideways: " + seen.z());
        assertEquals(.5, seen.x(), 1e-9);
    }

    @Test
    void aDiagonalIsNormalisedSoItBeatsForwardAloneByTheKeyFactor() {
        var diagonal = MoveReplay.record(header(), held(15, new MoveScript.Held(1, 1, 0, false, false, false, false))).rows().get(14).seen();
        var straight = MoveReplay.record(header(), held(15, WALK)).rows().get(14).seen();
        double d = Math.hypot(diagonal.x() - .5, diagonal.z() - .5), s = Math.hypot(straight.x() - .5, straight.z() - .5);
        // keys read .98 each; their diagonal is longer than one, so moveRelative cuts it to 1: forward alone keeps the .98
        assertEquals(s / .98f, d, 1e-9);
    }

    @Test
    void aSpeedFromTheStartLooksDownAndATiltChangesIt() {
        var start = new MoveScript.Start(.5, 64, .5, -90, true, 0, 0, 0, 30);
        var h = new MoveScript.Header("26.3", "25", 1L, start, header().world(), "look");
        var tilt = new MoveScript.Held(0, 0, 0, false, false, false, false, 100, null);
        var script = MoveReplay.record(h, List.of(tilt, MoveScript.Held.NONE));
        assertEquals(90, script.rows().get(0).seen().pitch(), 1e-9, "clamped at straight down");
    }

    @Test
    void aSceneSetsWornItemsEffectsAndTheFallAlreadyTaken() {
        var setup = new MoveScript.Setup(true, 2, 0, 0, 15, 4.5, java.util.Map.of("speed", 1), true, 0, 0);
        var h = new MoveScript.Header("26.3", "25", 1L, header().start(), header().world(), "scene", null, setup);
        var plain = MoveReplay.record(header(), held(12, WALK)).rows().get(11).seen();
        var crawling = MoveReplay.record(h, held(12, WALK)).rows().get(11).seen();
        assertEquals("SWIMMING", crawling.pose(), "crawling pose out of water");
        assertTrue(crawling.fallDistance() >= 0);
        assertTrue(plain.fallDistance() == 0);
    }

    /** One bread held down: it is eaten in its 32nd tick of use, and nothing is left to start again. */
    @Test
    void aFoodUseEndsWhenTheItemIsEatenAndTheWalkIsFullSpeedAgain() {
        var setup = new MoveScript.Setup(false, 0, 0, 0, 10, 0, null, false, 0, 0, 32);
        var h = new MoveScript.Header("26.3", "25", 1L, header().start(), header().world(), "eat", null, setup);
        var rows = MoveReplay.record(h, held(45, EAT)).rows();
        double eating = rows.get(31).seen().vx();
        assertTrue(eating < .03, "still slowed on the tick the use completes: " + eating);
        assertTrue(rows.get(32).seen().vx() > 2 * eating, "full input the tick after: " + rows.get(32).seen().vx());
        assertTrue(rows.get(44).seen().vx() > .11, "and it stays walking while use is still held");
    }

    @Test
    void anItemActionStartsARocketInAGlide() {
        var setup = new MoveScript.Setup(true, 0, 0, 0, 20, 0, null, false, 0, 0);
        var open = new MoveScript.Header("26.3", "25", 1L, new MoveScript.Start(.5, 80, .5, -90, false, 0, 0, 0, -20), List.of(), "glide", null, setup);
        var all = new ArrayList<MoveScript.Held>();
        all.add(new MoveScript.Held(0, 0, 0, true, false, false, false));
        all.addAll(held(1, MoveScript.Held.NONE));
        all.add(new MoveScript.Held(0, 0, 0, true, false, false, false));
        all.addAll(held(10, MoveScript.Held.NONE));
        var glide = MoveReplay.record(open, all);
        assertEquals("FALL_FLYING", glide.rows().get(12).seen().pose());
        var boosted = new ArrayList<>(all);
        boosted.set(5, new MoveScript.Held(0, 0, 0, false, false, false, false, 0, "rocket:30"));
        var rocket = MoveReplay.record(open, boosted);
        assertTrue(rocket.rows().get(12).seen().vx() > glide.rows().get(12).seen().vx() + .1);
    }

    /** The live recorder turns the look before the tick's item action, so a charge thrown while tilting down goes down. */
    @Test
    void anItemActionSeesThisTicksTurnAndTilt() {
        var together = held(40, MoveScript.Held.NONE);
        together.set(0, new MoveScript.Held(0, 0, 0, false, false, false, false, 90, "wind_charge"));
        var before = held(40, MoveScript.Held.NONE);
        before.set(0, new MoveScript.Held(0, 0, 0, false, false, false, false, 90, null));
        before.set(1, act("wind_charge"));
        var one = MoveReplay.record(header(), together).rows();
        var two = MoveReplay.record(header(), before).rows();
        double top = one.stream().mapToDouble(r -> r.seen().y()).max().orElseThrow();
        assertEquals(two.stream().mapToDouble(r -> r.seen().y()).max().orElseThrow(), top, 1e-9);
        assertTrue(top > 65, "thrown at the feet: " + top);
    }

    @Test
    void aWindBurstActionLaunchesTheBodyUp() {
        var burst = new MoveScript.Held(0, 0, 0, false, false, false, false, 0, "wind_burst:.5,64,.5");
        var rows = new ArrayList<MoveScript.Held>();
        rows.add(burst);
        rows.addAll(held(10, MoveScript.Held.NONE));
        var seen = MoveReplay.record(header(), rows).rows().get(5).seen();
        assertTrue(seen.y() > 65, "launched: " + seen.y());
        assertFalse(seen.onGround());
    }

    private static MoveScript.Held act(String act) {
        return new MoveScript.Held(0, 0, 0, false, false, false, false, 0, act);
    }

    private static double peak(MoveScript script) {
        return script.rows().stream().mapToDouble(r -> r.seen().y()).max().orElseThrow();
    }

    @Test
    void aWindChargeBurstUnderABodyInTheAirLiftsItHigherThanAJumpAlone() {
        var jump = new MoveScript.Held(0, 0, 0, true, false, false, false);
        var jumpOnly = new ArrayList<MoveScript.Held>();
        jumpOnly.addAll(held(1, jump));
        jumpOnly.addAll(held(40, MoveScript.Held.NONE));
        var alone = MoveReplay.record(header(), jumpOnly);
        // the jump's tick-4 position is where the charge goes off: just under the feet
        var at = alone.rows().get(4).seen();
        var combo = new ArrayList<>(jumpOnly);
        combo.set(4, act("wind_burst:" + at.x() + "," + (at.y() - .3) + "," + at.z()));
        var chained = MoveReplay.record(header(), combo);
        assertTrue(peak(chained) > peak(alone) + .8, "chained peak " + peak(chained) + " vs " + peak(alone));
    }

    @Test
    void aWindBurstForgivesTheFallAboveWhereItWentOff() {
        var jump = new MoveScript.Held(0, 0, 0, true, false, false, false);
        var rows = new ArrayList<MoveScript.Held>();
        rows.add(jump);
        rows.addAll(held(30, MoveScript.Held.NONE));
        var first = MoveReplay.record(header(), rows).rows().get(4).seen();
        rows.set(4, act("wind_burst:" + first.x() + "," + (first.y() - .3) + "," + first.z()));
        rows.addAll(held(80, MoveScript.Held.NONE));
        var script = MoveReplay.record(header(), rows);
        assertEquals(20, script.rows().get(script.rows().size() - 1).seen().health(), 1e-9, "no damage from the high landing");
    }

    @Test
    void aSprintJumpIntoAWindBurstCarriesMoreSpeedAndHeightThanTheSprintJump() {
        var rows = new ArrayList<MoveScript.Held>();
        rows.addAll(held(1, SPRINT_JUMP));
        rows.addAll(held(40, new MoveScript.Held(1, 0, 0, false, true, false, false)));
        var plain = MoveReplay.record(header(), rows);
        var at = plain.rows().get(4).seen();
        // behind the body and under it, so the push has a forward part
        var burst = new ArrayList<>(rows);
        burst.set(4, new MoveScript.Held(1, 0, 0, false, true, false, false, 0,
                "wind_burst:" + (at.x() - .8) + "," + (at.y() - .3) + "," + at.z()));
        var chained = MoveReplay.record(header(), burst);
        assertTrue(chained.rows().get(10).seen().vx() > plain.rows().get(10).seen().vx(), "faster along the run");
        assertTrue(peak(chained) > peak(plain) + .5, "higher: " + peak(chained) + " vs " + peak(plain));
    }

    @Test
    void aRocketLightedMidGlideKeepsPullingUntilItsLifeRunsOut() {
        var setup = new MoveScript.Setup(true, 0, 0, 0, 20, 0, null, false, 0, 0);
        var open = new MoveScript.Header("26.3", "25", 1L, new MoveScript.Start(.5, 120, .5, -90, false, 0, 0, 0, -10), List.of(), "glide", null, setup);
        var all = new ArrayList<MoveScript.Held>();
        all.add(new MoveScript.Held(0, 0, 0, true, false, false, false));
        all.addAll(held(1, MoveScript.Held.NONE));
        all.add(new MoveScript.Held(0, 0, 0, true, false, false, false));
        all.addAll(held(40, MoveScript.Held.NONE));
        var glide = MoveReplay.record(open, all);
        var lit = new ArrayList<>(all);
        lit.set(8, act("rocket:12"));
        var boosted = MoveReplay.record(open, lit);
        double during = boosted.rows().get(18).seen().vx(), after = boosted.rows().get(40).seen().vx();
        assertTrue(during > glide.rows().get(18).seen().vx() + .5, "pulled while it burns");
        assertTrue(after < during, "and drag takes it back once it is spent");
        assertEquals("FALL_FLYING", boosted.rows().get(40).seen().pose());
    }

    @Test
    void healthLostToALandingIsReported() {
        var tall = new MoveScript.Header("26.3", "25", 1L, new MoveScript.Start(.5, 74, .5, -90, false, 0, 0, 0), header().world(), "fall");
        var seen = MoveReplay.record(tall, held(40, MoveScript.Held.NONE)).rows().get(39).seen();
        assertTrue(seen.health() < 20, "fell 10 blocks: " + seen.health());
        assertTrue(seen.onGround());
    }

    @Test
    void aRecordedHealthThatDiffersIsReported() {
        var tall = new MoveScript.Header("26.3", "25", 1L, new MoveScript.Start(.5, 74, .5, -90, false, 0, 0, 0), header().world(), "fall");
        var script = MoveReplay.record(tall, held(40, MoveScript.Held.NONE));
        var rows = new ArrayList<>(script.rows());
        var s = rows.get(39).seen();
        rows.set(39, new MoveScript.Row(39, rows.get(39).held(), new MoveScript.Seen(s.x(), s.y(), s.z(), s.vx(), s.vy(), s.vz(),
                s.onGround(), s.pose(), s.sprinting(), s.frozen(), s.health() + 1, s.fallDistance())));
        assertEquals("health", MoveReplay.replay(new MoveScript(script.header(), rows), MoveReplay.Tolerance.EXACT).first().field());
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
        double free = MoveReplay.record(header(), walk).rows().get(9).seen().vx();
        var cold = new MoveScript.Header("26.3", "25", 1L, header().start(), header().world(), "test", new MoveScript.Gear(false, 70));
        double slowed = MoveReplay.record(cold, walk).rows().get(9).seen().vx();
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

    /** Every live recording of vanilla under tests/data/moves must replay exactly, tick by tick: vanilla mixes floats into its doubles. */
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
                    var report = MoveReplay.replay(MoveScript.read(in), MoveReplay.Tolerance.EXACT);
                    if (report.first() != null) failures.add(file.getFileName() + ": " + report.first());
                }
            }
        }
        assertTrue(seen > 0, "no recordings found");
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }
}
