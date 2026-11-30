package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Reading job requests: every malformed field is {@code bad_request: field}. */
class JobPayloadTest {
    private static void bad(String field, Executable call) {
        assertEquals("bad_request: " + field, assertThrows(IllegalArgumentException.class, call).getMessage());
    }

    @Test
    void ids() {
        assertEquals("job-1.a:b_C", JobPayload.id(Map.of("k", "job-1.a:b_C"), "k"));
        bad("k", () -> JobPayload.id(Map.of(), "k"));
        bad("k", () -> JobPayload.id(Map.of("k", 3), "k"));
        bad("k", () -> JobPayload.id(Map.of("k", "has space"), "k"));
        bad("k", () -> JobPayload.id(Map.of("k", ""), "k"));
        bad("k", () -> JobPayload.id(Map.of("k", "x".repeat(81)), "k"));
        assertEquals(80, JobPayload.id(Map.of("k", "x".repeat(80)), "k").length());
    }

    @Test
    void text() {
        assertEquals("any text [x=1]", JobPayload.text(Map.of("k", "any text [x=1]"), "k"));
        bad("k", () -> JobPayload.text(Map.of("k", ""), "k"));
        bad("k", () -> JobPayload.text(Map.of("k", "x".repeat(513)), "k"));
    }

    @Test
    void idLists() {
        assertTrue(JobPayload.ids(Map.of(), "b").isEmpty());
        assertEquals(List.of("a", "b"), JobPayload.ids(Map.of("b", List.of("a", "b")), "b"));
        bad("b", () -> JobPayload.ids(Map.of("b", "a"), "b"));
        bad("b", () -> JobPayload.ids(Map.of("b", List.of("a", "a")), "b"));
        bad("b", () -> JobPayload.ids(Map.of("b", List.of(1)), "b"));
        bad("b", () -> JobPayload.ids(Map.of("b", List.of("a b")), "b"));
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 65; i++) many.add("b" + i);
        bad("b", () -> JobPayload.ids(Map.of("b", many), "b"));
    }

    @Test
    void cells() {
        assertEquals(new Cell(1, 2, -3), JobPayload.cell(List.of(1, 2.0, -3), "p"));
        bad("p", () -> JobPayload.cell(List.of(1, 2), "p"));
        bad("p", () -> JobPayload.cell(List.of(1, 2.5, 3), "p"));
        bad("p", () -> JobPayload.cell(List.of(1, "2", 3), "p"));
        bad("p", () -> JobPayload.cell("x", "p"));
        bad("p", () -> JobPayload.cell(List.of(30_000_001, 0, 0), "p"));
        bad("p", () -> JobPayload.cell(List.of(Double.NaN, 0, 0), "p"));
        assertEquals(List.of(4, 5, 6), JobPayload.cellList(new Cell(4, 5, 6)));
    }

    @Test
    void numbersInARange() {
        assertEquals(2.5, JobPayload.number(2.5, "r", 0, 8));
        assertEquals(8.0, JobPayload.number(8, "r", 0, 8));
        bad("r", () -> JobPayload.number(8.1, "r", 0, 8));
        bad("r", () -> JobPayload.number(-0.1, "r", 0, 8));
        bad("r", () -> JobPayload.number(Double.NaN, "r", 0, 8));
        bad("r", () -> JobPayload.number("2", "r", 0, 8));
        assertEquals(7, JobPayload.whole(7.0, "n", 0, 9));
        bad("n", () -> JobPayload.whole(7.5, "n", 0, 9));
        bad("n", () -> JobPayload.whole(10, "n", 0, 9));
        bad("n", () -> JobPayload.whole(null, "n", 0, 9));
    }

    @Test
    void objectsAndLists() {
        assertEquals(1, JobPayload.object(Map.of("a", 1), "o").get("a"));
        bad("o", () -> JobPayload.object(List.of(), "o"));
        assertEquals(2, JobPayload.list(List.of(1, 2), "l", 2).size());
        bad("l", () -> JobPayload.list(List.of(1, 2, 3), "l", 2));
        bad("l", () -> JobPayload.list(Map.of(), "l", 2));
    }
}
