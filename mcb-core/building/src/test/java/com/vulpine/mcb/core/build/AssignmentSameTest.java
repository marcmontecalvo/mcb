package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** The assignment gives every answer its plain form gives, over random sites: few and many bodies, short and full chests. */
class AssignmentSameTest {
    private static final List<String> ITEMS = List.of("stone", "oak_planks", "flower_pot", "poppy", "glass", "torch");
    private static final List<String> BODIES = List.of("ann", "ben", "cat");

    @Test
    void theSameAnswersAsThePlainForm() {
        Random random = new Random(103);
        for (int round = 0; round < 3000; round++) compare(random, "round " + round);
    }

    private static void compare(Random random, String round) {
        List<Assignment.Want> wants = new ArrayList<>();
        List<PlainAssignment.Want> plainWants = new ArrayList<>();
        List<Cell> cells = new ArrayList<>();
        Map<Cell, String> owners = new LinkedHashMap<>();
        int bodies = random.nextInt(BODIES.size() + 1);
        for (int i = random.nextInt(30); i > 0; i--) {
            Cell c = new Cell(i, 60 + i % 3, -i);
            Map<String, Integer> cost = items(random, 1 + random.nextInt(3), 2);
            boolean later = random.nextInt(4) == 0;
            cells.add(c);
            wants.add(new Assignment.Want(c, cost, later));
            plainWants.add(new PlainAssignment.Want(c, cost, later));
            int who = random.nextInt(BODIES.size() + 2);
            owners.put(c, who == BODIES.size() ? null : who > BODIES.size() ? "gone" : BODIES.get(who));
        }
        Map<String, Map<String, Integer>> purses = new LinkedHashMap<>();
        for (int b = 0; b < bodies; b++) purses.put(BODIES.get(b), items(random, random.nextInt(5), 8));
        Map<String, Integer> stored = items(random, random.nextInt(ITEMS.size() + 1), 12);
        boolean unopened = random.nextInt(4) == 0;
        Function<Cell, String> owner = owners::get;
        Assignment a = Assignment.of(wants, purses, owner, stored, unopened);
        PlainAssignment p = PlainAssignment.of(plainWants, purses, owner, stored, unopened);

        for (Cell c : cells) assertEquals(String.valueOf(p.due(c)), String.valueOf(a.due(c)), round);
        assertEquals(null, a.due(new Cell(99, 99, 99)), round);
        Map<String, Integer> cost = items(random, 2, 2);
        int room = 1 + random.nextInt(12);
        Predicate<Map<String, Integer>> fits = m -> m.values().stream().mapToInt(n -> n).sum() <= room;
        for (String id : List.of("ann", "ben", "cat", "gone", "null")) {
            assertEquals(plain(p.fetches(id)), cells(a.fetches(id)), round);
            assertEquals(plain(p.unpaid(id)), cells(a.unpaid(id)), round);
            assertEquals(plain(p.placeable(id)), cells(a.placeable(id)), round);
            for (String o : BODIES) assertEquals(plain(p.helping(id, o)), cells(a.helping(id, o)), round);
            assertEquals(plain(p.helping(id, "gone")), cells(a.helping(id, "gone")), round);
            assertEquals(p.queue(id), a.queue(id), round);
            assertEquals(p.spare(id), a.spare(id), round);
            assertEquals(p.gives(id), a.gives(id), round);
            assertEquals(p.carriesLater(id), a.carriesLater(id), round);
            assertEquals(p.canSpare(id, cost, stored), a.canSpare(id, cost, stored), round);
            for (boolean ahead : new boolean[] {true, false}) {
                assertEquals(p.load(id, ahead, fits).toString(), a.load(id, ahead, fits).toString(), round);
            }
        }
    }

    private static Map<String, Integer> items(Random random, int kinds, int most) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < kinds; i++) out.put(ITEMS.get(random.nextInt(ITEMS.size())), 1 + random.nextInt(most));
        return out;
    }

    private static List<Cell> cells(List<Assignment.Want> wants) {
        return wants.stream().map(Assignment.Want::cell).toList();
    }

    private static List<Cell> plain(List<PlainAssignment.Want> wants) {
        return wants.stream().map(PlainAssignment.Want::cell).toList();
    }
}
