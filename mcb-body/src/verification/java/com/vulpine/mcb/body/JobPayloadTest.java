package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Reading job requests: every malformed field is bad_request: field. */
public final class JobPayloadTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    static void bad(Runnable call, String field) {
        try { call.run(); }
        catch (IllegalArgumentException e) {
            check(e.getMessage().equals("bad_request: " + field), "message for " + field + ": " + e.getMessage());
            return;
        }
        check(false, "expected bad_request: " + field);
    }

    public static void main(String[] args) {
        check(JobPayload.id(Map.of("k", "job-1.a:b_C"), "k").equals("job-1.a:b_C"), "a plain id");
        bad(() -> JobPayload.id(Map.of(), "k"), "k");
        bad(() -> JobPayload.id(Map.of("k", 3), "k"), "k");
        bad(() -> JobPayload.id(Map.of("k", "has space"), "k"), "k");
        bad(() -> JobPayload.id(Map.of("k", ""), "k"), "k");
        bad(() -> JobPayload.id(Map.of("k", "x".repeat(81)), "k"), "k");
        check(JobPayload.id(Map.of("k", "x".repeat(80)), "k").length() == 80, "80 chars is the limit");

        check(JobPayload.text(Map.of("k", "any text [x=1]"), "k").equals("any text [x=1]"), "text");
        bad(() -> JobPayload.text(Map.of("k", ""), "k"), "k");
        bad(() -> JobPayload.text(Map.of("k", "x".repeat(513)), "k"), "k");

        check(JobPayload.ids(Map.of(), "b").isEmpty(), "absent ids are empty");
        check(JobPayload.ids(Map.of("b", List.of("a", "b")), "b").equals(List.of("a", "b")), "ids in order");
        bad(() -> JobPayload.ids(Map.of("b", "a"), "b"), "b");
        bad(() -> JobPayload.ids(Map.of("b", List.of("a", "a")), "b"), "b");
        bad(() -> JobPayload.ids(Map.of("b", List.of(1)), "b"), "b");
        bad(() -> JobPayload.ids(Map.of("b", List.of("a b")), "b"), "b");
        var many = new ArrayList<String>();
        for (int i = 0; i < 65; i++) many.add("b" + i);
        bad(() -> JobPayload.ids(Map.of("b", many), "b"), "b");

        check(JobPayload.cell(List.of(1, 2.0, -3), "p").equals(new Cell(1, 2, -3)), "whole numbers, ints or doubles");
        bad(() -> JobPayload.cell(List.of(1, 2), "p"), "p");
        bad(() -> JobPayload.cell(List.of(1, 2.5, 3), "p"), "p");
        bad(() -> JobPayload.cell(List.of(1, "2", 3), "p"), "p");
        bad(() -> JobPayload.cell("x", "p"), "p");
        bad(() -> JobPayload.cell(List.of(30_000_001, 0, 0), "p"), "p");
        bad(() -> JobPayload.cell(List.of(Double.NaN, 0, 0), "p"), "p");

        check(JobPayload.object(Map.of("a", 1), "o").get("a").equals(1), "object");
        bad(() -> JobPayload.object(List.of(), "o"), "o");
        check(JobPayload.list(List.of(1, 2), "l", 2).size() == 2, "list at the cap");
        bad(() -> JobPayload.list(List.of(1, 2, 3), "l", 2), "l");
        bad(() -> JobPayload.list(Map.of(), "l", 2), "l");
        check(JobPayload.cellList(new Cell(4, 5, 6)).equals(List.of(4, 5, 6)), "cellList");

        System.out.println("JobPayloadTest ok (" + checks + " checks)");
    }
}
