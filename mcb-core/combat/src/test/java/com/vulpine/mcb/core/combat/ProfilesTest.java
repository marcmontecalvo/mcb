package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    void theNeverEngagedTypesAreTheOneSetEveryFightIsGiven() {
        var set = Profiles.neverEngagedTypes();
        assertEquals(java.util.Set.of(M + "warden", M + "guardian", M + "elder_guardian", M + "ender_dragon", M + "wither"), set);
        // one copy: the set is exactly the types neverEngaged says yes to, whichever way a caller asks
        for (String type : set) assertTrue(Profiles.neverEngaged(type), type);
        for (String type : Profiles.HOSTILE) assertEquals(set.contains(type), Profiles.neverEngaged(type), type);
        // a creeper is met by hit-and-back, so it is not never-engaged; the fight op keeps it at a distance apart
        assertFalse(set.contains(M + "creeper"));
        assertThrows(UnsupportedOperationException.class, () -> set.add(M + "zombie"));
        assertEquals(new java.util.ArrayList<String>(new java.util.TreeSet<>(set)), new java.util.ArrayList<String>(set),
                "a stable order");
    }

    @Test
    void theUndeadAreTheGamesUndeadTag() {
        // data/minecraft/tags/entity_type/undead.json of 26.4.1: #skeletons + #zombies + wither + phantom (the Smite targets)
        assertEquals(java.util.Set.of("skeleton", "stray", "wither_skeleton", "skeleton_horse", "bogged", "parched",
                "zombie_horse", "camel_husk", "zombie", "zombie_villager", "zombified_piglin", "zoglin", "drowned", "husk",
                "zombie_nautilus", "frostbite", "wither", "phantom").stream().map(n -> M + n).collect(java.util.stream.Collectors.toSet()),
                Profiles.UNDEAD);
    }

    @Test
    void aFrostbiteIsFoughtLikeAZombie() {
        assertTrue(Profiles.HOSTILE.contains(M + "frostbite"));
        assertEquals(Profiles.of(M + "zombie").steps(), Profiles.of(M + "frostbite").steps());
        assertTrue(Profiles.MELEE.contains(M + "frostbite"));
        assertEquals(.21 * .21 / .454, Profiles.pace(M + "frostbite"), 1e-9);
    }

    @Test
    void theBaneTargetsAreTheGamesArthropodTag() {
        // #arthropod: bee, endermite, silverfish, spider, cave_spider (not the poison-immune pair alone)
        assertEquals(java.util.Set.of(M + "bee", M + "endermite", M + "silverfish", M + "spider", M + "cave_spider"), Profiles.SENSITIVE_TO_BANE);
        assertTrue(Profiles.SENSITIVE_TO_BANE.containsAll(Profiles.ARTHROPODS));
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
        assertEquals(List.of(Step.MELEE, Step.SMASH, Step.SNIPE), Profiles.of(M + "player").steps());
        assertEquals(20.0, Profiles.health(M + "player"));
        assertFalse(Profiles.neverEngaged(M + "player"));
    }

    @Test
    void theSmashIsFirstForTheBrutesAndZombiesAndAfterMeleeForTheRest() {
        for (String first : List.of("ravager", "vindicator", "zombie", "husk", "drowned", "zombie_villager")) {
            assertEquals(Step.SMASH, Profiles.of(M + first).steps().getFirst(), first);
        }
        for (String rest : List.of("spider", "cave_spider", "hoglin", "zoglin", "piglin_brute", "wither_skeleton", "player")) {
            List<Step> steps = Profiles.of(M + rest).steps();
            assertEquals(Step.MELEE, steps.getFirst(), rest);
            assertEquals(Step.SMASH, steps.get(1), rest);
        }
    }

    @Test
    void mobsThatDoNotCloseInGetNoSmashStep() {
        for (String type : List.of("skeleton", "stray", "bogged", "pillager", "illusioner", "evoker", "creeper", "witch", "blaze", "ghast",
                "phantom", "breeze", "vex", "enderman", "cow", "warden", "guardian", "ender_dragon", "wither")) {
            assertFalse(Profiles.of(M + type).steps().contains(Step.SMASH), type);
        }
    }

    @Test
    void profilesKeepTheirPreferenceOrder() {
        assertEquals(List.of(Step.SNIPE, Step.THROW, Step.MELEE), Profiles.of(M + "evoker").steps());
        assertEquals(List.of(Step.SNIPE, Step.THROW, Step.MELEE), Profiles.of(M + "skeleton").steps());
        assertEquals(List.of(Step.SNIPE, Step.CHARGE, Step.THROW, Step.HIT_AND_BACK), Profiles.of(M + "creeper").steps());
        assertEquals(List.of(Step.SMASH, Step.SHIELDED, Step.SNIPE, Step.THROW), Profiles.of(M + "ravager").steps());
        assertEquals(List.of(Step.SNIPE, Step.THROW, Step.DEFLECT), Profiles.of(M + "ghast").steps());
        assertEquals(List.of(Step.SNIPE, Step.THROW, Step.MELEE), Profiles.of(M + "blaze").steps());
        for (String neutral : List.of("piglin", "zombified_piglin")) assertEquals(Step.MELEE, Profiles.of(M + neutral).steps().getFirst(), neutral);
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
