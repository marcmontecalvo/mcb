package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimBody;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** An ore nobody can see from the surface is dug down to at the height the game puts most of it, and brought back up. */
class OreDepthTest {
    private static final String RAW = "minecraft:raw_iron", PICK = "minecraft:stone_pickaxe", CHEST = "minecraft:chest";

    private final Wilds wilds = new Wilds();
    private int lowest = Wilds.GROUND;

    private void vein(int x, int y, int z, String ore) {
        wilds.fill(x, y, z, x + 1, y, z + 1, ore);
    }

    private Wilds start(String item, int count, Object... more) {
        var payload = new java.util.LinkedHashMap<String, Object>(Map.of("want", Map.of(item, count), "starter_tools", false, "spare_pickaxes", 0,
            "carry_logs", 0, "finish_deposits", false));
        for (int i = 0; i < more.length; i += 2) payload.put((String) more[i], more[i + 1]);
        return wilds.start(payload);
    }

    private void run(SimBody body, int ticks) {
        for (int i = 0; i < ticks && wilds.running(); i++) {
            wilds.step();
            lowest = Math.min(lowest, body.pose().cell().y());
        }
    }

    @Test
    void ironFarBelowIsDugDownToFoundAndBroughtBackToTheChestAtHome() {
        vein(5, 8, 3, "minecraft:iron_ore");
        wilds.put(3, Wilds.GROUND, 0, CHEST);
        var body = wilds.body("a", 0, 0, PICK, 3, "minecraft:oak_log", 8, "minecraft:bread", 8);
        start(RAW, 3, "deliver", Map.of("container", List.of(3, Wilds.GROUND, 0)));
        run(body, 12_000);
        wilds.done();
        assertTrue(lowest <= 40, "it went down: " + lowest);
        // The chest can be opened from the last steps of the staircase.
        assertTrue(body.pose().cell().y() >= Wilds.GROUND - 4, "it is out again: " + body.pose());
        assertEquals(0, body.items().count(RAW));
    }

    @Test
    void lavaOnTheStraightWayDownIsGoneRound() {
        wilds.fill(-3, 34, -3, 3, 38, 3, "minecraft:lava");
        vein(1, 10, 1, "minecraft:iron_ore");
        var body = wilds.body("a", 0, 0, PICK, 3, "minecraft:bread", 8);
        start(RAW, 3);
        run(body, 12_000);
        wilds.done();
        assertEquals(wilds.held(RAW), 3);
        assertTrue(wilds.broken.get("a").stream().noneMatch(c -> Math.abs(c.x()) <= 3 && Math.abs(c.z()) <= 3 && c.y() == 39), "no block over the lake was cut");
    }

    @Test
    void oreInViewIsMinedWithoutGoingDeep() {
        vein(4, 50, 0, "minecraft:iron_ore");
        vein(4, 10, 0, "minecraft:iron_ore");
        var body = wilds.body("a", 0, 0, PICK, 2, "minecraft:bread", 8);
        start(RAW, 3);
        run(body, 6_000);
        wilds.done();
        assertTrue(lowest >= 44, "it stayed near the first: " + lowest);
    }

    /** What the world eater leaves of the Nether: a pit, and debris that hangs in the air over its floor. */
    @Test
    void debrisThatHangsInAPitIsBroughtIn() {
        String debris = "minecraft:ancient_debris";
        wilds.world.dimension("minecraft:the_nether");
        wilds.fill(-12, 8, -12, 12, Wilds.GROUND, 12, "minecraft:air")
            .fill(5, 17, 3, 5, 18, 3, debris).fill(-7, 11, -6, -6, 11, -6, debris);
        var body = wilds.sim.addBody("a", Wilds.c(0, 8, 0), Map.of("minecraft:diamond_pickaxe", 2, "minecraft:cobblestone", 64, "minecraft:bread", 8));
        wilds.start(Map.of("want", Map.of(debris, 4), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0));
        run(body, 6_000);
        wilds.done();
        assertEquals(4, wilds.held(debris));
    }

    /** Two bots stood on a piece 38 blocks up in the third hole (December 30), dug it away under their own feet and died of the fall. */
    @Test
    void nobodyFallsFromDebrisThatHangsHighUp() {
        wilds.world.dimension("minecraft:the_nether");
        wilds.fill(-12, 8, -12, 12, Wilds.GROUND + 4, 12, "minecraft:air")
            .put(0, 44, 9, DEBRIS).put(0, 45, 10, DEBRIS);
        var bodies = List.of(digger("a", Wilds.c(0, 8, 0)), digger("b", Wilds.c(2, 8, 0)));
        wilds.start(Map.of("want", Map.of(DEBRIS, 2), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0, "seen_only", true));
        assertTrue(deepestFall(bodies, 12_000) <= 3.5, "one fell " + fall);
        // Not done(): whoever has their piece first stands and waits for the other, who is on a long climb.
        assertFalse(wilds.running(), "both came in");
        assertEquals(2, wilds.held(DEBRIS));
    }

    /** One stands on the piece at the edge of a ledge; the other does not dig it away under them. */
    @Test
    void nobodyDigsATeammateOffALedge() {
        wilds.world.dimension("minecraft:the_nether");
        wilds.fill(-12, 8, -12, 12, Wilds.GROUND + 4, 12, "minecraft:air")
            .fill(1, 44, 0, 12, 44, 0, "minecraft:netherrack").put(0, 44, 0, DEBRIS);
        var bodies = List.of(digger("a", Wilds.c(0, 45, 0)), digger("b", Wilds.c(3, 45, 0)));
        wilds.start(Map.of("want", Map.of(DEBRIS, 1), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0, "seen_only", true));
        assertTrue(deepestFall(bodies, 6_000) <= 3.5, "one fell " + fall);
        wilds.done();
        assertEquals(1, wilds.held(DEBRIS));
    }

    private static final String DEBRIS = "minecraft:ancient_debris";
    private double fall;

    private SimBody digger(String id, com.vulpine.mcb.core.world.Cell at) {
        return wilds.sim.addBody(id, at, Map.of("minecraft:diamond_pickaxe", 2, "minecraft:cobblestone", 128, "minecraft:bread", 8));
    }

    /** The furthest that a body came down between two places where it stood. */
    private double deepestFall(List<SimBody> bodies, int ticks) {
        var from = new java.util.HashMap<String, Double>();
        for (int i = 0; i < ticks && wilds.running(); i++) {
            wilds.step();
            for (SimBody body : bodies) {
                var pose = body.pose();
                double top = Math.max(from.getOrDefault(body.id(), pose.y()), pose.y());
                fall = Math.max(fall, top - pose.y());
                from.put(body.id(), pose.onGround() ? pose.y() : top);
            }
        }
        return fall;
    }

    /** Debris in the rock behind the wall is nearer, but nobody in the pit can see it. */
    @Test
    void onlyDebrisThatShowsIsGoneFor() {
        String debris = "minecraft:ancient_debris";
        wilds.world.dimension("minecraft:the_nether");
        wilds.fill(-12, 8, -12, 12, Wilds.GROUND, 12, "minecraft:air")
            .fill(16, 9, 0, 17, 10, 0, debris).fill(-12, 10, -9, -12, 11, -9, debris);
        var body = wilds.sim.addBody("a", Wilds.c(10, 8, 0), Map.of("minecraft:diamond_pickaxe", 2, "minecraft:cobblestone", 64, "minecraft:bread", 8));
        wilds.start(Map.of("want", Map.of(debris, 2), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0, "seen_only", true));
        run(body, 6_000);
        wilds.done();
        assertEquals(2, wilds.held(debris));
        assertTrue(wilds.broken.get("a").stream().noneMatch(c -> c.x() > 12), "it dug into the wall: " + wilds.broken.get("a"));
    }

    /** Diamonds lie most just over the bedrock. */
    @Test
    void diamondsAreLookedForJustOverTheBedrock() {
        wilds.fill(10, -57, 3, 11, -57, 4, "minecraft:deepslate_diamond_ore");
        var body = wilds.body("a", 0, 0, "minecraft:iron_pickaxe", 3, "minecraft:bread", 16);
        start("minecraft:diamond", 2);
        run(body, 20_000);
        wilds.done();
        assertTrue(lowest <= -30, "lowest " + lowest);
        assertTrue(new ArrayList<>(wilds.broken.get("a")).stream().allMatch(c -> c.y() > -60));
    }

    /** The way out of a diamond mine wears out more than one pickaxe: a player makes the next one on the way. */
    @Test
    void diamondsAreBroughtUpFromTheBottomThoughThePickaxesBreakOnTheWay() {
        wilds.fill(10, -57, 3, 11, -57, 4, "minecraft:deepslate_diamond_ore").put(3, Wilds.GROUND, 0, CHEST);
        var body = wilds.body("a", 0, 0, "minecraft:iron_pickaxe", 1, PICK, 1, "minecraft:oak_log", 16, "minecraft:crafting_table", 1, "minecraft:bread", 16);
        start("minecraft:diamond", 2, "deliver", Map.of("container", List.of(3, Wilds.GROUND, 0)));
        run(body, 30_000);
        wilds.done();
        assertTrue(lowest <= -50, "lowest " + lowest);
        assertTrue(body.pose().cell().y() >= Wilds.GROUND - 1, "it is out again: " + body.pose());
    }

    /** What is broken at arm's length out of a seam one block high lies where no body fits: it is dug out, not left. */
    @Test
    void whatLiesInAHoleTooLowToStandInIsDugOut() {
        wilds.fill(1, 40, 0, 5, 41, 0, "minecraft:air").fill(7, 41, 0, 9, 41, 1, "minecraft:iron_ore");
        var body = wilds.sim.addBody("a", Wilds.c(1, 40, 0), Map.of(PICK, 2));
        wilds.start(Map.of("want", Map.of(RAW, 6), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0, "explore_cap", 8));
        run(body, 2_000);
        wilds.done();
        assertEquals(6, wilds.held(RAW));
    }

    @Test
    void oreThatComesIntoViewOnTheWayDownIsTaken() {
        wilds.fill(6, -20, 2, 7, -20, 3, "minecraft:diamond_ore");
        var body = wilds.body("a", 0, 0, "minecraft:iron_pickaxe", 1, PICK, 2, "minecraft:oak_log", 16, "minecraft:bread", 16);
        start("minecraft:diamond", 2);
        run(body, 12_000);
        wilds.done();
        assertTrue(lowest >= -24, "it went no deeper than the diamonds: " + lowest);
    }

    @Test
    void whatCooksForAMomentIsTakenAlongBeforeTheWayDown() {
        wilds.fill(6, -57, 2, 7, -57, 3, "minecraft:deepslate_diamond_ore");
        var body = wilds.body("a", 0, 0, "minecraft:iron_pickaxe", 1, PICK, 2, "minecraft:oak_log", 16, "minecraft:bread", 16,
            "minecraft:furnace", 1, "minecraft:coal", 2, RAW, 3);
        wilds.start(Map.of("want", Map.of("minecraft:diamond", 2, "minecraft:iron_ingot", 3), "starter_tools", false, "spare_pickaxes", 0,
            "carry_logs", 0, "finish_deposits", false));
        wilds.until(() -> body.pose().cell().y() < 40, 12_000);
        assertEquals(3, body.items().count("minecraft:iron_ingot"));
        run(body, 12_000);
        wilds.done();
    }
}
