package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.combat.Profiles.Step;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Which fighting styles each mob gets, and what each is worth. */
class ProfilesTest {
    private static final String M = "minecraft:";

    @Test
    void theHostileListIsTheBodysOneCopy() {
        assertSame(Hostiles.HOSTILE, Profiles.HOSTILE);
    }

    @Test
    void everyHostileHasAProfile() {
        for (String type : Profiles.HOSTILE) assertTrue(Profiles.has(type), type);
    }

    @Test
    void bossesAndWardensAreNeverEngaged() {
        for (String boss : List.of("warden", "ender_dragon", "wither", "guardian", "elder_guardian")) {
            assertTrue(Profiles.neverEngaged(M + boss), boss);
        }
        assertFalse(Profiles.neverEngaged(M + "zombie"));
        assertFalse(Profiles.neverEngaged(M + "creeper"));
        assertFalse(Profiles.neverEngaged(M + "ravager"));
    }

    @Test
    void anEvokerIsFoughtBeforeItsVexes() {
        assertTrue(Profiles.first(M + "evoker"));
        assertFalse(Profiles.first(M + "skeleton"));
        assertFalse(Profiles.first(M + "cow"));
    }

    @Test
    void aMobWithoutAProfileIsAnAnimalToHunt() {
        assertEquals(List.of(Step.HUNT), Profiles.of(M + "cow").steps());
        assertFalse(Profiles.has(M + "cow"));
        assertFalse(Profiles.neverEngaged(M + "cow"));
    }

    @Test
    void aPlayerIsAMeleeTargetNotAnAnimal() {
        assertEquals(List.of(Step.MELEE, Step.SNIPE), Profiles.of(M + "player").steps());
        assertEquals(20.0, Profiles.health(M + "player"));
        assertFalse(Profiles.neverEngaged(M + "player"));
    }

    @Test
    void profilesKeepTheirPreferenceOrder() {
        assertEquals(List.of(Step.SNIPE, Step.THROW, Step.MELEE), Profiles.of(M + "evoker").steps());
        assertEquals(List.of(Step.SNIPE, Step.THROW, Step.MELEE), Profiles.of(M + "skeleton").steps());
        assertEquals(List.of(Step.SNIPE, Step.CHARGE, Step.THROW, Step.HIT_AND_BACK), Profiles.of(M + "creeper").steps());
        assertEquals(List.of(Step.SHIELDED, Step.SNIPE, Step.THROW), Profiles.of(M + "ravager").steps());
        assertEquals(List.of(Step.SNIPE, Step.THROW), Profiles.of(M + "ghast").steps());
        assertEquals(List.of(Step.MELEE), Profiles.of(M + "breeze").steps());  // it deflects arrows
        assertEquals(List.of(Step.MELEE), Profiles.of(M + "vex").steps());
        assertTrue(Profiles.of(M + "enderman").noGaze());
        assertFalse(Profiles.of(M + "zombie").noGaze());
    }

    @Test
    void mobsThatHurtFromRangeAreMarked() {
        for (String kind : List.of("pillager", "illusioner", "skeleton", "witch", "blaze", "ghast", "breeze", "evoker")) {
            assertTrue(Profiles.RANGED.contains(M + kind), kind);
        }
        assertFalse(Profiles.RANGED.contains(M + "zombie"));
    }

    @Test
    void healthIsTheMobsAndFallsBackToAZombiesOrAPigs() {
        assertEquals(100, Profiles.health(M + "ravager"));
        assertEquals(32, Profiles.health(M + "illusioner"));
        assertEquals(20, Profiles.health(M + "zombie"));
        assertEquals(20, Profiles.health(M + "x"));
        assertEquals(4, Profiles.animalHealth(M + "chicken"));
        assertEquals(10, Profiles.animalHealth(M + "pig"));
        assertEquals(10, Profiles.animalHealth(M + "unlisted_animal"));
        assertEquals(10, Profiles.animalHealth(null));
    }
}
