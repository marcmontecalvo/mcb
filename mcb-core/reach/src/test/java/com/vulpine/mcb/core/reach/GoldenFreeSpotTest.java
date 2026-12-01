package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** gather_runner.free_spot as recorded in golden/reach/free_spot.json against FreeSpot.level, which comes first. */
class GoldenFreeSpotTest {
    @Test
    void freeSpotAgainstTheRecordedPython() {
        var file = GoldenReach.file("reach/free_spot.json");
        var worlds = GoldenSpotCases.worlds(file, false);
        var cases = GoldenReach.cases(file);
        var tally = new GoldenReach.Tally("free_spot", cases.size());
        for (int i = 0; i < cases.size(); i++) {
            var c = cases.get(i);
            var feet = GoldenReach.cell(c.get("position"));
            var center = c.get("center") == null ? feet : GoldenReach.cell(c.get("center"));
            var taken = GoldenReach.cellSet(c.get("skip"));
            Optional<Cell> java = FreeSpot.level(worlds.get((String) c.get("world")), center, feet, taken);
            Optional<Cell> python = c.get("result") == null ? Optional.empty() : Optional.of(GoldenReach.cell(c.get("result")));
            if (!java.equals(python)) tally.differ("free_spot", i, c.get("seed") + " java=" + java + " python=" + python);
        }
        System.out.println("free_spot agreement " + (cases.size() - tally.differing()) + "/" + cases.size());
        GoldenSpotCases.expect(tally, Map.of());
    }
}
