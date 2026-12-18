package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A body that waits says why in the log (job_idle), once per change, never once per tick. */
class JobIdleEventTest {
    private static final String STONE = "minecraft:cobblestone";

    /** One body, a cell it has no item for and no chest to fetch it from: it waits. */
    private SimBuild waiting() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-10, 64, -10), new Cell(10, 64, 10)), "minecraft:stone");
        SimBuild b = new SimBuild(w, BuildRig.template(Map.of(new Cell(0, 65, 0), STONE)), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(3, 65, 3), Map.of());
        b.start();
        return b;
    }

    private static List<JobEvent> idle(SimBuild b) {
        return b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_idle")).toList();
    }

    @Test
    void aBodyWithNothingToDoTellsWhyOnceWithTheCellsLeft() {
        SimBuild b = waiting();
        b.run(j -> false, 120);
        List<JobEvent> told = idle(b);
        assertFalse(told.isEmpty(), "an idle body says so");
        Map<String, Object> first = told.getFirst().data();
        assertEquals("b0", first.get("body"));
        assertTrue(first.get("why") instanceof String s && !s.isBlank(), String.valueOf(first));
        assertEquals(1, ((Number) first.get("cells")).intValue(), String.valueOf(first));
        // 120 ticks of waiting are a handful of lines, not a line a tick
        assertTrue(told.size() <= 6, told.size() + " lines: " + told);
    }

    @Test
    void noTwoLinesInARowSayTheSameThing() {
        SimBuild b = waiting();
        b.run(j -> false, 200);
        Map<String, Map<String, Object>> last = new HashMap<>();
        List<String> repeats = new ArrayList<>();
        for (JobEvent e : idle(b)) {
            String body = String.valueOf(e.data().get("body"));
            if (e.data().equals(last.put(body, e.data()))) repeats.add(String.valueOf(e.data()));
        }
        assertEquals(List.of(), repeats);
    }
}
