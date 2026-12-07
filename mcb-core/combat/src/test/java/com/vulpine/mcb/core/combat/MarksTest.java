package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.combat.UsePicker.Foe;
import com.vulpine.mcb.core.combat.UsePicker.Held;
import com.vulpine.mcb.core.combat.UsePicker.Kind;
import com.vulpine.mcb.core.combat.UsePicker.Self;
import com.vulpine.mcb.core.combat.UsePicker.Use;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Effects thrown on foes, remembered until they wear off; time is in ticks. */
class MarksTest {
    private static final String M = "minecraft:";
    private static final Point HERE = new Point(0, 64, 0);

    private static Held potion(int slot, String name, String effect, int amplifier, String item, int duration) {
        return new Held(slot, M + item, 1, M + name, List.of(new Vitals.Effect(M + effect, amplifier, duration)), 0);
    }

    private static final Held HARM = potion(12, "strong_harming", "instant_damage", 1, "splash_potion", 1);
    private static final Held WEAK = potion(13, "weakness", "weakness", 0, "splash_potion", 1800);
    private static final Held SPLASH_HEAL = potion(11, "strong_healing", "instant_health", 1, "splash_potion", 1);
    private static final Held GAPPLE = new Held(2, M + "golden_apple", 2, null, List.of(), 4);

    private static Foe foe(String kind, double x, double z, String uuid) {
        return new Foe(uuid, M + kind, new Point(x, 64, z), 0, new Point(0, 0, 0));
    }

    private static Self body(double health) {
        return new Self(health, HERE, 20, 0, 0, 0, Map.of());
    }

    private static Use decide(Self b, List<Held> items, List<Foe> foes, Map<String, Set<String>> marks) {
        return UsePicker.decide(b, items, UsePicker.ranged(foes, b.at()), marks, List.of());
    }

    private static Use harmOn(String... targets) {
        return new Use(Kind.THROW, M + "splash_potion", "harm", M + "strong_harming", ThrowAt.point(5, 64, 0),
                M + "instant_damage", List.of(targets), 0);
    }

    private static long seconds(double s) {
        return Math.round(s * 20);
    }

    @Test
    void marksRememberAThrownEffectOnItsTargetsUntilItWearsOff() {
        Marks marks = new Marks();
        Use use = new Use(Kind.THROW, M + "splash_potion", "weaken", M + "weakness", ThrowAt.entity("v1"), M + "weakness",
                List.of("v1", "v2"), 1800);
        marks.record(use, 0);
        assertEquals(Map.of("v1", Set.of(M + "weakness"), "v2", Set.of(M + "weakness")), marks.active(seconds(10)));
        assertEquals(Map.of(), marks.active(seconds(10_000)));
    }

    @Test
    void aMarkLastsHalfTheEffectOrAtLeastFifteenSeconds() {
        Marks marks = new Marks();
        Use longer = new Use(Kind.THROW, M + "splash_potion", "weaken", M + "weakness", ThrowAt.entity("v1"), M + "weakness",
                List.of("v1"), 1800); // 90 s of effect: remembered 45 s
        marks.record(longer, 0);
        assertTrue(marks.active(seconds(44)).get("v1").contains(M + "weakness"));
        assertNull(marks.active(seconds(46)).get("v1"));
        Use shorter = new Use(Kind.THROW, M + "splash_potion", "poison", M + "poison", ThrowAt.entity("v2"), M + "poison",
                List.of("v2"), 100); // 5 s of effect: remembered the 15 s minimum
        marks.record(shorter, 0);
        assertNotNull(marks.active(seconds(14)).get("v2"));
        assertNull(marks.active(seconds(16)).get("v2"));
    }

    @Test
    void aSplashInFlightMarksItsTargetsUntilItHasLanded() {
        Marks marks = new Marks();
        marks.record(harmOn("v1"), 0);
        assertEquals(Map.of("v1", Set.of(Marks.IN_FLIGHT)), marks.active(seconds(0.5)));
        assertEquals(Map.of(), marks.active(Marks.FLIGHT_TICKS + seconds(0.1))); // instant: no mark left
    }

    @Test
    void aSupportThrowAlsoMarksItsTargetSupported() {
        Marks marks = new Marks();
        Use support = new Use(Kind.THROW, M + "splash_potion", "support", M + "healing", ThrowAt.entity("m1"),
                M + "instant_health", List.of("m1"), 1);
        marks.record(support, 0);
        assertEquals(Set.of(Marks.IN_FLIGHT, Marks.SUPPORTED), marks.active(seconds(0.5)).get("m1"));
        assertEquals(Set.of(Marks.SUPPORTED), marks.active(Marks.FLIGHT_TICKS + seconds(0.1)).get("m1"));
        assertEquals(Map.of(), marks.active(Marks.SUPPORT_TICKS + 1));
    }

    @Test
    void noSecondSplashGoesAtAFoeTheFirstHasNotReachedYet() {
        // Live run 20261124T040230Z: two harming and a weakness thrown at one vindicator in 0.2 s, before the first
        // had landed.
        Foe vindicator = foe("vindicator", 5.5, 0, "v1");
        Marks marks = new Marks();
        marks.record(harmOn("v1"), 0);
        assertNull(decide(body(20), List.of(HARM, WEAK), List.of(vindicator), marks.active(seconds(0.2))));
        Use landed = decide(body(20), List.of(HARM, WEAK), List.of(vindicator), marks.active(seconds(2.0)));
        assertNotNull(landed);
        assertEquals("harm", landed.reason()); // it lived: throw again
    }

    @Test
    void aSplashInFlightStillCountsAgainstTheUndeadItWouldHeal() {
        List<Foe> pillagers = List.of(foe("pillager", 6.0, 0.0, "p1"), foe("pillager", 6.0, 1.0, "p2"));
        assertNotNull(decide(body(20), List.of(HARM), pillagers, Map.of())); // worth a harming alone
        List<Foe> group = List.of(pillagers.get(0), pillagers.get(1), foe("zombie", 6.5, -0.5, "z1"));
        assertNull(decide(body(20), List.of(HARM), group, Map.of("z1", Set.of(Marks.IN_FLIGHT))));
    }

    @Test
    void noSecondHealFollowsOneBeforeTheHealthShowsIt() {
        // Live run 20261124T041629Z: two healing splashes on itself back to back, each look still reading the old health.
        Marks marks = new Marks();
        Use splash = new Use(Kind.THROW, M + "splash_potion", "heal", M + "strong_healing", ThrowAt.SELF, null, List.of(), 0);
        marks.record(splash, 0);
        List<Foe> close = List.of(foe("vindicator", 3, 0, "c1"));
        Use soon = decide(body(8), List.of(SPLASH_HEAL, GAPPLE), close, marks.active(seconds(0.3)));
        assertTrue(soon == null || !soon.reason().equals("heal"));
        Use later = decide(body(8), List.of(SPLASH_HEAL, GAPPLE), close, marks.active(seconds(2.0)));
        assertNotNull(later);
        assertEquals("heal", later.reason());
    }

    @Test
    void eatingForAHealMarksItToo() {
        Marks marks = new Marks();
        marks.record(new Use(Kind.EAT, M + "golden_apple", "heal", null, null, null, List.of(), 0), 0);
        assertEquals(Map.of(Marks.SELF, Set.of(Marks.IN_FLIGHT)), marks.active(seconds(0.5)));
    }
}
