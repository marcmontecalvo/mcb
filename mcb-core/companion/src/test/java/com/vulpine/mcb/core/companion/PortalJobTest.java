package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.tend.PortalLinks;
import com.vulpine.mcb.core.tend.PortalSpot;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A portal built, lit and placed so that it leads where it was asked to. The bodies are scripted, and the game's own part is played here. */
class PortalJobTest {
    private final Rig rig = new Rig();
    private ScriptedBody bot;

    @BeforeEach
    void someoneWithTheStuff() {
        rig.job = "p";
        bot = rig.body("bot", 0.5);
        carry(40);
        for (int x = -40; x <= 40; x++) for (int z = -40; z <= 40; z++) {
            rig.nether.set(new Cell(x, 63, z), "minecraft:netherrack");
            rig.world.set(new Cell(x, 63, z), "minecraft:stone");
        }
    }

    private void carry(int obsidian) {
        bot.inventory(new Inventory(Map.of("minecraft:obsidian", obsidian, "minecraft:flint_and_steel", 1, "minecraft:diamond_pickaxe", 1, "minecraft:dirt", 5), 30));
    }

    private MemoryWorld in() {
        return rig.dimensions.get("bot").equals(Rig.NETHER) ? rig.nether : rig.world;
    }

    private static Set<Set<Cell>> portals(MemoryWorld world) {
        var out = new HashSet<Set<Cell>>();
        for (Cell c : world.cells()) {
            var cells = PortalFrame.joined(c, world::state);
            if (!cells.isEmpty()) out.add(Set.copyOf(cells));
        }
        return out;
    }

    /** Plays the game until the job ends: every walk gets there, and who stands in a portal is taken where the game takes them. */
    private void play() {
        for (int t = 0; t < 4000 && rig.status().equals("RUNNING"); t++) {
            rig.tick();
            if (bot.calls().isEmpty() || bot.last().status() != Action.Status.RUNNING) continue;
            var goal = (Goal) bot.calls().getLast().args().getFirst();
            Cell to = goal instanceof Goal.StandOn on ? on.cells().iterator().next() : ((Goal.Near) goal).centre();
            if (goal instanceof Goal.Near && !PortalFrame.joined(to, in()::state).isEmpty()) to = to.offset(0, 0, 2);  // a walk to one keeps out of it
            bot.pose(new Pose(to.x() + 0.5, to.y(), to.z() + 0.5, 0, 0, true));
            bot.last().done("");
            if (goal instanceof Goal.StandOn && in().state(to.offset(0, -1, 0)).equals("minecraft:air")) in().set(to.offset(0, -1, 0), "minecraft:cobblestone"); // the walk lays its floor
            if (PortalFrame.joined(to, in()::state).isEmpty()) continue;
            rig.ticks(5);
            cross();
        }
    }

    private void cross() {
        boolean down = in() == rig.world;
        MemoryWorld there = down ? rig.nether : rig.world;
        Pose p = bot.pose();
        var out = PortalLinks.exit(down, p.x(), p.y(), p.z(), portals(there));
        if (out == null) {
            Cell c = PortalLinks.target(down, p.x(), p.y(), p.z());
            var made = new PortalSpot(new Cell(c.x() + (down ? rig.aside : 2), down ? rig.floor : 64, c.z() + (down ? rig.south : 1)), "x");
            made.inside().forEach(x -> there.set(x, "minecraft:nether_portal[axis=x]"));
            made.border().forEach(x -> there.set(x, "minecraft:obsidian"));
            out = made.inside();
        }
        Cell at = new java.util.TreeSet<>(out).first();
        rig.dimensions.put("bot", down ? Rig.NETHER : Rig.OVERWORLD);
        bot.pose(new Pose(at.x() + 0.5, at.y(), at.z() + 0.5, 0, 0, true));
    }

    private static Map<String, Object> pos(int x, int y, int z) {
        return Map.of("pos", List.of(x, y, z));
    }

    private Set<Cell> leadsTo(MemoryWorld from, Set<Cell> portal) {
        MemoryWorld there = from == rig.world ? rig.nether : rig.world;
        Cell c = new java.util.TreeSet<>(portal).first();
        return PortalLinks.exit(from == rig.world, c.x() + .5, c.y(), c.z() + .5, portals(there));
    }

    private static double level(Set<Cell> portal, int x, int z) {
        return portal.stream().mapToDouble(c -> Math.hypot(c.x() - x, c.z() - z)).min().orElseThrow();
    }

    @Test
    void oneBesideTheBody() {
        rig.start("portal", Map.of());
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        var built = portals(rig.world);
        assertEquals(1, built.size());
        assertTrue(level(built.iterator().next(), 0, 0) < 8);
        assertEquals(Rig.OVERWORLD, rig.dimensions.get("bot"), "it was not asked to go through");
        assertEquals(1, ((List<?>) rig.state().get("portals")).size());
    }

    @Test
    void whereItWasAsked() {
        rig.start("portal", Map.of("at", pos(30, 64, 3)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        assertTrue(level(portals(rig.world).iterator().next(), 30, 3) < 6);
    }

    @Test
    void oneThatStandsThereIsUsed() {
        Rig.portal(rig.world, 20);
        rig.start("portal", Map.of("at", pos(22, 64, 0)));
        play();
        assertEquals("DONE", rig.status());
        assertEquals(1, portals(rig.world).size(), "no second one");
    }

    /** In the rock it is begun from the side one steps in from: from further off there is nothing to be seen of it. */
    @Test
    void itIsBuiltFromRightInFrontOfIt() {
        for (int x = 27; x <= 40; x++) for (int z = -9; z <= 15; z++) for (int y = 64; y <= 80; y++) rig.world.set(new Cell(x, y, z), "minecraft:stone");
        rig.start("portal", Map.of("at", pos(33, 64, 3)));
        var before = new ArrayList<Cell>();
        rig.building = () -> before.add(bot.pose().cell());
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        var portal = portals(rig.world).iterator().next();
        assertEquals(1.0, portal.stream().mapToDouble(c -> Math.sqrt(c.distanceSquared(before.getFirst()))).min().orElseThrow());
    }

    /** The game puts the other end beside the wish; its own is built, and the game's, which is nearer, taken away. */
    @Test
    void theOtherEndIsWhereItWasAsked() {
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", Map.of("pos", List.of(12, 64, 0), "dimension", Rig.NETHER)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        var here = portals(rig.world).iterator().next();
        var there = leadsTo(rig.world, here);
        assertNotNull(there);
        assertTrue(level(there, 12, 0) < 6, () -> there.toString());
        assertEquals(here, leadsTo(rig.nether, there), "and back");
    }

    /** The game's own end is right under the wish, far below the floor it was asked on: that is not the place. */
    @Test
    void theOtherEndIsOnTheFloorItWasAsked() {
        for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) rig.nether.set(new Cell(x, 83, z), "minecraft:netherrack");
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", Map.of("pos", List.of(3, 84, 0), "dimension", Rig.NETHER)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        var there = leadsTo(rig.world, portals(rig.world).iterator().next());
        assertEquals(84, there.stream().mapToInt(Cell::y).min().orElseThrow());
    }

    /** Lit ones are used when they are where it was asked, not on another floor over or under it. */
    @Test
    void oneOnAnotherFloorIsNotTheOneAskedFor() {
        for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) rig.world.set(new Cell(x, 83, z), "minecraft:stone");
        Rig.portal(rig.world, 3);
        rig.start("portal", Map.of("at", pos(0, 84, 0)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        assertEquals(2, portals(rig.world).size());
    }

    /** One that stood there before is somebody's: it stays, and the job says what is in the way. */
    @Test
    void anotherOnesPortalIsLeftStanding() {
        var old = new PortalSpot(new Cell(0, 64, 0), "x");
        old.inside().forEach(c -> rig.nether.set(c, "minecraft:nether_portal[axis=x]"));
        old.border().forEach(c -> rig.nether.set(c, "minecraft:obsidian"));
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", Map.of("pos", List.of(14, 64, 0), "dimension", Rig.NETHER)));
        play();
        assertEquals("FAILED", rig.status());
        assertEquals("portal_in_the_way", rig.state().get("reason"));
        assertTrue(portals(rig.nether).contains(Set.copyOf(old.inside())));
    }

    @Test
    void tooFarForALink() {
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", Map.of("pos", List.of(100, 64, 0), "dimension", Rig.NETHER)));
        play();
        assertEquals("FAILED", rig.status());
        assertEquals("too_far_to_link", rig.state().get("reason"));
        assertTrue(((String) rig.state().get("detail")).contains("800"), () -> "where it would have to be: " + rig.state().get("detail"));
        assertTrue(portals(rig.world).isEmpty(), "said before anything is built");
    }

    /** Two places of one world: up and down through two portals in the nether. */
    @Test
    void fromTheBottomToTheTop() {
        for (int x = 20; x <= 40; x++) for (int z = -10; z <= 10; z++) rig.world.set(new Cell(x, 250, z), "minecraft:stone");
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", pos(30, 251, 0)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        var up = new ArrayList<Set<Cell>>();
        for (var portal : portals(rig.nether)) up.add(leadsTo(rig.nether, portal));
        assertEquals(2, portals(rig.world).size());
        assertTrue(up.stream().anyMatch(p -> p.iterator().next().y() > 200), () -> "one leads to the top: " + up);
        assertTrue(up.stream().anyMatch(p -> p.iterator().next().y() < 100), () -> "one leads to the bottom: " + up);
        for (var portal : portals(rig.world)) assertNotNull(leadsTo(rig.world, portal), "the game makes no more");
        assertEquals(4, ((List<?>) rig.state().get("portals")).size(), "all of them are told");
    }

    /** Two back to back are easily taken for one another, by a player and in the {@link PortalBook}. */
    @ParameterizedTest
    @ValueSource(ints = {8, 9, 10, 11, 12, 13})
    void theTwoInTheNetherStandApart(int aside) {
        for (int x = 0; x <= 48; x++) for (int z = -10; z <= 10; z++) rig.world.set(new Cell(x, 250, z), "minecraft:stone");
        rig.aside = aside;
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", pos(32, 251, 0)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        var two = new ArrayList<>(portals(rig.nether));
        assertEquals(2, two.size());
        double apart = two.get(0).stream().flatMapToDouble(a -> two.get(1).stream().mapToDouble(b -> Math.sqrt(a.distanceSquared(b)))).min().orElseThrow();
        assertTrue(apart > PortalBook.SAME, () -> apart + " " + rig.state());
    }

    /** Nor does its end have to lead back to where one came from: the game looks no further in the overworld than 128 blocks. */
    @Test
    void anEndThatLeadsToNeitherIsReplaced() {
        for (int x = 20; x <= 44; x++) for (int z = -10; z <= 10; z++) rig.world.set(new Cell(x, 250, z), "minecraft:stone");
        rig.south = 16;
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", pos(32, 251, 0)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        assertEquals(2, portals(rig.world).size(), () -> portals(rig.world).stream().map(p -> new java.util.TreeSet<>(p).first()).toList() + " " + rig.state());
        var up = portals(rig.nether).stream().map(p -> leadsTo(rig.nether, p)).toList();
        assertEquals(2, up.size(), () -> portals(rig.nether) + " " + rig.state());
        for (var end : up) assertNotNull(end, "each leads to one of the two");
        assertEquals(2, new HashSet<>(up).size(), "and each to its own");
    }

    /** The game may put its end so far aside that no second one can stand anywhere: then a better one takes its place. */
    @Test
    void anEndTheGamePutTooFarAsideIsReplaced() {
        for (int x = 20; x <= 44; x++) for (int z = -10; z <= 10; z++) rig.world.set(new Cell(x, 250, z), "minecraft:stone");
        rig.aside = 15;
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", pos(32, 251, 0)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        assertEquals(2, portals(rig.world).size());
        assertEquals(2, portals(rig.nether).size(), "the game's own is gone");
        for (var portal : portals(rig.world)) assertNotNull(leadsTo(rig.world, portal), "the game makes no more");
        var up = portals(rig.nether).stream().map(p -> leadsTo(rig.nether, p).iterator().next().y()).toList();
        assertTrue(up.stream().anyMatch(y -> y > 200) && up.stream().anyMatch(y -> y < 100), () -> up.toString());
    }

    /** Where the second one of the nether has to stand there is only air: the bot bridges to it and lays the floor. */
    @Test
    void theSecondStandsOnAFloorOfItsOwnWhereThereIsNone() {
        for (Cell c : List.copyOf(rig.nether.cells())) if (c.x() > 12) rig.nether.set(c, "minecraft:air");
        for (int x = 20; x <= 40; x++) for (int z = -10; z <= 10; z++) rig.world.set(new Cell(x, 250, z), "minecraft:stone");
        Map<String, Object> asked = Map.of("at", pos(0, 64, 0), "to", pos(30, 251, 0));
        rig.start("portal", asked);
        play();
        assertEquals("short_of_materials", rig.state().get("reason"), "five blocks of dirt are no bridge");
        assertTrue(((String) rig.state().get("detail")).contains("cobblestone"), () -> rig.state().toString());

        rig.job = "p2";
        rig.dimensions.put("bot", Rig.OVERWORLD);
        bot.pose(new Pose(0.5, 64, 0.5, 0, 0, true));
        bot.inventory(new Inventory(Map.of("minecraft:obsidian", 40, "minecraft:flint_and_steel", 1, "minecraft:diamond_pickaxe", 1, "minecraft:cobblestone", 64), 30));
        rig.start("portal", asked);
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        assertEquals(2, portals(rig.nether).size());
        assertTrue(rig.nether.cells().stream().anyMatch(c -> c.x() > 12 && "minecraft:cobblestone".equals(rig.nether.state(c))), "it stands on something");
    }

    /** The rock under the lava sea has room enough, and lava over the way in. */
    @Test
    void neverUnderTheLavaSea() {
        for (Cell c : List.copyOf(rig.nether.cells())) rig.nether.set(c, "minecraft:air");
        for (int x = -40; x <= 40; x++) for (int z = -20; z <= 20; z++) for (int y = 14; y <= 31; y++) {
            rig.nether.set(new Cell(x, y, z), x <= 12 || y < 31 ? "minecraft:netherrack" : "minecraft:lava");
        }
        bot.inventory(new Inventory(Map.of("minecraft:obsidian", 40, "minecraft:flint_and_steel", 1, "minecraft:diamond_pickaxe", 1, "minecraft:cobblestone", 64), 30));
        for (int x = 20; x <= 40; x++) for (int z = -10; z <= 10; z++) rig.world.set(new Cell(x, 250, z), "minecraft:stone");
        rig.floor = 32;
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", pos(30, 251, 0)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        for (var portal : portals(rig.nether)) assertTrue(portal.stream().allMatch(c -> c.y() >= 32), () -> portal.toString());
    }

    /** On top of the nether's roof there is ground without end, and no way up to it. */
    @Test
    void neverOnTheRoofOfTheNether() {
        for (Cell c : List.copyOf(rig.nether.cells())) rig.nether.set(c, "minecraft:air");
        for (int x = -40; x <= 40; x++) for (int z = -40; z <= 40; z++) {
            if (x <= 12) rig.nether.set(new Cell(x, 117, z), "minecraft:netherrack");
            rig.nether.set(new Cell(x, 127, z), "minecraft:bedrock");
        }
        bot.inventory(new Inventory(Map.of("minecraft:obsidian", 40, "minecraft:flint_and_steel", 1, "minecraft:diamond_pickaxe", 1, "minecraft:cobblestone", 64), 30));
        for (int x = 20; x <= 40; x++) for (int z = -10; z <= 10; z++) rig.world.set(new Cell(x, 250, z), "minecraft:stone");
        rig.floor = 118;
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", pos(30, 251, 0)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        for (var portal : portals(rig.nether)) assertTrue(portal.stream().allMatch(c -> c.y() < 127), () -> portal.toString());
    }

    @Test
    void withoutEnoughForAllOfThemItSaysSoFirst() {
        carry(10);
        rig.start("portal", Map.of("at", pos(0, 64, 0), "to", Map.of("pos", List.of(3, 64, 0), "dimension", Rig.NETHER)));
        play();
        assertEquals("FAILED", rig.status());
        assertEquals("short_of_materials", rig.state().get("reason"));
        assertEquals("a portal at both ends takes 20 obsidian and a flint and steel; I carry 10 obsidian and a flint and steel", rig.state().get("detail"));
        assertTrue(portals(rig.world).isEmpty());
    }

    @Test
    void aCornerTakesABlockToo() {
        bot.inventory(new Inventory(Map.of("minecraft:obsidian", 10, "minecraft:flint_and_steel", 1), 30));
        rig.start("portal", Map.of());
        play();
        assertEquals("short_of_materials", rig.state().get("reason"));
        bot.inventory(new Inventory(Map.of("minecraft:obsidian", 11, "minecraft:flint_and_steel", 1), 30));
        rig.job = "p2";
        rig.start("portal", Map.of());
        play();
        assertEquals("DONE", rig.status(), "an eleventh obsidian will do");
    }

    @Test
    void aBuildThatFailsSaysWhy() {
        rig.buildFails = "gather_failed: no_source";
        rig.start("portal", Map.of());
        play();
        assertEquals("FAILED", rig.status());
        assertEquals("build_failed", rig.state().get("reason"));
        assertTrue(((String) rig.state().get("detail")).contains("gather_failed: no_source"));
    }

    /** What it could not do is named by its cell. */
    @Test
    void aBuildThatIsBlockedNamesTheCell() {
        rig.buildFails = "blocked";
        rig.start("portal", Map.of());
        play();
        assertTrue(((String) rig.state().get("detail")).endsWith("building the portal: blocked at 1,2,3: no_stance {no_line_of_sight=75}"), () -> rig.state().toString());
    }

    @Test
    void noPlaceForOne() {
        for (Cell c : List.copyOf(rig.world.cells())) rig.world.set(c, "minecraft:oak_planks");
        for (int x = -20; x <= 20; x++) for (int z = -20; z <= 20; z++) rig.world.set(new Cell(x, 63, z), "minecraft:oak_planks");
        rig.start("portal", Map.of());
        play();
        assertEquals("no_spot", rig.state().get("reason"), "a floor of planks is somebody's");
    }

    /** Whoever carries what a portal takes, and knows none, builds one on the way. */
    @Test
    void aWalkToTheNetherBuildsItsOwn() {
        rig.start("goto", Map.of("target", Map.of("dimension", Rig.NETHER)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        assertEquals(Rig.NETHER, rig.dimensions.get("bot"));
        assertEquals(1, portals(rig.world).size());
    }

    /** One it went through long ago, half an hour's walk away, is not what a player would go back to. */
    @Test
    void aWalkBuildsOneSoonerThanGoFarForAnother() {
        rig.portals.crossed(new PortalBook.Gate(Rig.OVERWORLD, new Cell(5000, 64, 0)), new PortalBook.Gate(Rig.NETHER, new Cell(625, 64, 0)));
        rig.start("goto", Map.of("target", Map.of("dimension", Rig.NETHER)));
        play();
        assertEquals("DONE", rig.status(), () -> rig.state().toString());
        assertEquals(1, portals(rig.world).size());
    }

    @Test
    void aWalkThatCannotBuildOneSaysWhy() {
        rig.buildFails = "gather_failed: no_source";
        rig.start("goto", Map.of("target", Map.of("dimension", Rig.NETHER)));
        play();
        assertEquals("FAILED", rig.status());
        assertTrue(rig.state().toString().contains("no_source"), () -> rig.state().toString());
    }

    @Test
    void theGuardTakesTheBodyFromTheWalkAndGivesItBack() {
        rig.start("portal", Map.of("at", pos(30, 64, 0))).ticks(2);
        assertEquals(Action.Status.RUNNING, bot.last().status());
        assertFalse(rig.hub.agendas().of("bot").isEmpty());
        play();
        assertEquals("DONE", rig.status());
    }
}
