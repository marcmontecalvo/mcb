package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class SimHumanTest {
    private static final String STONE = T.STONE;
    private static final String AIR = T.AIR;

    @Test
    void aScriptedPersonPlacesBreaksSwapsAndMoves() {
        Simulation sim = T.flat();
        SimHuman p = SimHuman.scripted("p", c(9, 1, 9));
        p.at(1).place(c(3, 1, 3), STONE).swap(c(3, 1, 3), "minecraft:oak_planks")
            .at(2).breakBlock(c(3, 1, 3))
            .at(3).moveTo(c(12, 1, 9));
        sim.addHuman(p);
        assertEquals("p", p.id());
        sim.step();
        assertEquals("minecraft:oak_planks", sim.world().state(c(3, 1, 3)));
        sim.step();
        assertEquals(AIR, sim.world().state(c(3, 1, 3)));
        assertEquals(c(9, 1, 9), p.feet());
        sim.step();
        assertEquals(c(12, 1, 9), p.feet());
        assertEquals("p", sim.occupant(c(12, 1, 9)).orElseThrow());
        assertTrue(sim.occupant(c(9, 1, 9)).isEmpty());
        assertEquals(List.of("1 place 3,1,3 done", "1 swap 3,1,3 done", "2 break 3,1,3 done", "3 move 12,1,9 done"), p.log());
    }

    @Test
    void aPersonLogsOutFliesAndGoesToOtherDimensions() {
        Simulation sim = T.flat();
        SimHuman p = SimHuman.scripted("Pia", c(9, 1, 9));
        p.at(1).logout().at(2).hoverAt(c(9, 5, 9)).at(3).enter("minecraft:the_nether", c(1, 1, 1));
        sim.addHuman(p);
        sim.addBody("bot", c(0, 1, 0));
        var players = sim.players();
        assertEquals(new Players.Player("Pia", SimHuman.OVERWORLD, 9.5, 1, 9.5, true), players.find("pia").orElseThrow());
        assertEquals(p.feet(), players.find("pia").orElseThrow().cell());
        sim.step();
        assertTrue(players.find("pia").isEmpty());
        assertTrue(sim.occupant(c(9, 1, 9)).isEmpty());
        assertEquals(1, sim.entitiesNear("", 0, 1, 0, 100).size(), "only the bot is left");
        sim.step();
        assertFalse(players.find("pia").orElseThrow().onGround());
        assertEquals("Pia", sim.occupant(c(9, 5, 9)).orElseThrow());
        sim.step();
        assertEquals("minecraft:the_nether", players.find("pia").orElseThrow().dimension());
        assertTrue(sim.occupant(c(1, 1, 1)).isEmpty());
        assertEquals("bot", players.find("bot").orElseThrow().name());
        assertEquals(.5, players.body("bot").orElseThrow().x());
        assertTrue(players.body("Pia").isEmpty());
        assertEquals(List.of("1 logout 9,1,9 done", "2 move 9,5,9 done", "3 move 1,1,1 done"), p.log());
    }

    @Test
    void placeOnlyGoesIntoAirOrReplaceableCells() {
        Simulation sim = T.flat();
        sim.world().set(c(3, 1, 3), "minecraft:short_grass");
        sim.world().set(c(4, 1, 3), "minecraft:dirt");
        SimHuman p = SimHuman.scripted("p", c(9, 1, 9));
        p.at(1).place(c(3, 1, 3), STONE).place(c(4, 1, 3), STONE).place(c(5, 1, 3), STONE);
        sim.addHuman(p);
        sim.step();
        assertEquals(STONE, sim.world().state(c(3, 1, 3)));
        assertEquals("minecraft:dirt", sim.world().state(c(4, 1, 3)));
        assertEquals(STONE, sim.world().state(c(5, 1, 3)));
        assertEquals("1 place 4,1,3 skipped occupied", p.log().get(1));
    }

    @Test
    void aPersonMovesOntoABodyBecausePeopleDoNotCare() {
        Simulation sim = T.flat();
        sim.addBody("a", c(2, 1, 2));
        SimHuman p = sim.addHuman(SimHuman.scripted("p", c(9, 1, 9)).at(1).moveTo(c(2, 1, 2)));
        sim.step();
        assertEquals(c(2, 1, 2), p.feet());
        assertEquals("1 move 2,1,2 done", p.log().get(0));
    }

    @Test
    void takeAndPutMoveItemsAndSkipMissingContainers() {
        Simulation sim = T.flat();
        sim.world().putContainer(c(2, 1, 0), "minecraft:chest", T.items(T.DIRT, 5));
        SimHuman p = SimHuman.scripted("p", c(9, 1, 9));
        p.at(1).take(c(2, 1, 0), T.items(T.DIRT, 8, "minecraft:diamond", 1))
            .put(c(2, 1, 0), T.items(STONE, 3))
            .take(c(5, 1, 5), T.items(T.DIRT, 1))
            .put(c(5, 1, 5), T.items(T.DIRT, 1));
        sim.addHuman(p);
        sim.step();
        SimInventory chest = sim.world().container(c(2, 1, 0)).orElseThrow();
        assertEquals(0, chest.count(T.DIRT));
        assertEquals(3, chest.count(STONE));
        assertEquals(List.of("1 take 2,1,0 done", "1 put 2,1,0 done", "1 take 5,1,5 skipped no_container",
            "1 put 5,1,5 skipped no_container"), p.log());
    }

    @Test
    void putDropsWhatDoesNotFit() {
        Simulation sim = T.flat();
        sim.world().putContainer(c(2, 1, 0), "minecraft:chest", Map.of());
        sim.addHuman(SimHuman.scripted("p", c(9, 1, 9)).at(1).put(c(2, 1, 0), T.items(STONE, 64 * 30)));
        sim.step();
        assertEquals(64 * 27, sim.world().container(c(2, 1, 0)).orElseThrow().count(STONE));
    }

    @Test
    void stepsOfOneTickRunInTheOrderAdded() {
        Simulation sim = T.flat();
        SimHuman p = SimHuman.scripted("p", c(9, 1, 9));
        p.at(1).swap(c(1, 1, 1), "minecraft:dirt").swap(c(1, 1, 1), STONE);
        sim.addHuman(p);
        sim.step();
        assertEquals(STONE, sim.world().state(c(1, 1, 1)));
    }

    @Test
    void stepsNeedATickFirst() {
        SimHuman p = SimHuman.scripted("p", c(0, 1, 0));
        assertThrows(IllegalStateException.class, () -> p.place(c(0, 1, 0), STONE));
        assertThrows(IllegalStateException.class, () -> p.breakBlock(c(0, 1, 0)));
        assertThrows(IllegalArgumentException.class, () -> p.at(0));
    }

    private static Map<Cell, String> template() {
        Map<Cell, String> t = new LinkedHashMap<>();
        for (int i = 0; i < 12; i++) t.put(c(10 + i, 1, 5), STONE);
        return t;
    }

    private static List<String> runHelpful(long seed, long every, int ticks) {
        Simulation sim = T.flat();
        SimHuman h = sim.addHuman(SimHuman.helpful("h", c(0, 1, 9), seed, template(), every));
        T.steps(sim, ticks);
        List<String> out = new ArrayList<>(h.log());
        template().keySet().forEach(cell -> out.add(cell.text() + "=" + sim.world().state(cell)));
        return out;
    }

    @Test
    void helpfulPlacesTemplateStatesEveryNTicksDeterministically() {
        List<String> a = runHelpful(7, 5, 30);
        assertEquals(a, runHelpful(7, 5, 30));
        assertEquals(6, a.stream().filter(l -> l.contains(" place ")).count());
        assertEquals(6, a.stream().filter(l -> l.endsWith("=" + STONE)).count());
        assertTrue(a.get(0).startsWith("5 place "), a.get(0));
        assertNotEquals(a, runHelpful(8, 5, 30));
    }

    @Test
    void helpfulOnlyPicksCellsThatDoNotMatchYet() {
        Simulation sim = T.flat();
        Map<Cell, String> t = new TreeMap<>(Map.of(c(10, 1, 5), STONE, c(11, 1, 5), STONE));
        sim.world().set(c(10, 1, 5), STONE);
        SimHuman h = sim.addHuman(SimHuman.helpful("h", c(0, 1, 9), 3, t, 1));
        T.steps(sim, 4);
        assertEquals(STONE, sim.world().state(c(11, 1, 5)));
        assertEquals(List.of("1 place 11,1,5 done"), h.log(), "once everything matches, nothing more happens");
    }

    @Test
    void helpfulIntoAWrongBlockIsSkippedLikeAnyPlace() {
        Simulation sim = T.flat();
        sim.world().set(c(10, 1, 5), T.DIRT);
        SimHuman h = sim.addHuman(SimHuman.helpful("h", c(0, 1, 9), 3, Map.of(c(10, 1, 5), STONE), 2));
        T.steps(sim, 2);
        assertEquals(List.of("2 place 10,1,5 skipped occupied"), h.log());
        assertEquals(T.DIRT, sim.world().state(c(10, 1, 5)));
    }

    @Test
    void clumsyPutsAWrongStateIntoATemplateCell() {
        Simulation sim = T.flat();
        List<String> wrong = List.of(STONE, "minecraft:dirt", "minecraft:oak_planks");
        Map<Cell, String> t = new LinkedHashMap<>();
        for (int i = 0; i < 6; i++) t.put(c(10 + i, 1, 5), i % 2 == 0 ? STONE : "minecraft:dirt");
        SimHuman h = sim.addHuman(SimHuman.clumsy("k", c(0, 1, 9), 11, t, wrong, 3));
        T.steps(sim, 30);
        assertEquals(10, h.log().size());
        for (String line : h.log()) {
            assertTrue(line.contains(" swap "), line);
        }
        t.forEach((cell, want) -> {
            String now = sim.world().state(cell);
            assertTrue(now.equals(AIR) || !now.equals(want), cell + " holds the template state " + now);
        });
        Simulation again = T.flat();
        SimHuman h2 = again.addHuman(SimHuman.clumsy("k", c(0, 1, 9), 11, t, wrong, 3));
        T.steps(again, 30);
        assertEquals(h.log(), h2.log());
    }

    @Test
    void clumsyWithOnlyTheRightStateLogsASkip() {
        Simulation sim = T.flat();
        SimHuman h = sim.addHuman(SimHuman.clumsy("k", c(0, 1, 9), 1, Map.of(c(10, 1, 5), STONE), List.of(STONE), 1));
        sim.step();
        assertEquals(List.of("1 swap 10,1,5 skipped no_wrong_state"), h.log());
        assertEquals(AIR, sim.world().state(c(10, 1, 5)));
    }

    @Test
    void randomPeopleNeedAPositiveInterval() {
        assertThrows(IllegalArgumentException.class, () -> SimHuman.helpful("h", c(0, 1, 0), 1, template(), 0));
        assertThrows(IllegalArgumentException.class, () -> SimHuman.clumsy("h", c(0, 1, 0), 1, template(), List.of("minecraft:dirt"), -1));
    }

    @Test
    void aRandomPersonWithNoTemplateDoesNothing() {
        Simulation sim = T.flat();
        SimHuman h = sim.addHuman(SimHuman.helpful("h", c(0, 1, 9), 1, Map.of(), 1));
        SimHuman k = sim.addHuman(SimHuman.clumsy("k", c(2, 1, 9), 1, Map.of(), List.of(STONE), 1));
        T.steps(sim, 3);
        assertTrue(h.log().isEmpty());
        assertTrue(k.log().isEmpty());
        assertFalse(h.feet().equals(k.feet()));
    }
}
