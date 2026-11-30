package com.vulpine.mcb.body;

import java.util.List;
import java.util.stream.IntStream;

/** The pure part of region_dump: cells go out in parts. */
public final class RegionDumpTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        check(RegionDump.parts(List.<Integer>of(), 3).equals(List.of(List.of())), "no items still ends in one empty part");
        check(RegionDump.parts(List.of(1, 2, 3), 3).equals(List.of(List.of(1, 2, 3))), "exactly one part");
        check(RegionDump.parts(List.of(1, 2, 3, 4, 5, 6, 7), 3).equals(List.of(List.of(1, 2, 3), List.of(4, 5, 6), List.of(7))), "consecutive runs");
        var big = IntStream.range(0, RegionDump.PART_CELLS * 2 + 1).boxed().toList();
        var parts = RegionDump.parts(big, RegionDump.PART_CELLS);
        check(parts.size() == 3 && parts.get(2).size() == 1 && parts.get(0).get(0) == 0 && parts.get(1).get(0) == RegionDump.PART_CELLS, "part size constant");
        System.out.println("RegionDumpTest ok (" + checks + " checks)");
    }
}
