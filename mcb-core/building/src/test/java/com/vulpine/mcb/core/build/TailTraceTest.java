package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Who each walk of the house's structure goes for: at every walk start, the open cells near its stand with the body
 * due to do them and whose ground they lie on, and how the ground's work stands per body. Written to
 * {@code -PbenchDir}/tail_N.txt.
 */
@Tag("bench")
class TailTraceTest {
    @Test
    void structure() throws Exception {
        for (int n : new int[] {2, 3}) trace(n);
    }

    private void trace(int bodies) throws Exception {
        Field work = Crew.class.getDeclaredField("work");
        work.setAccessible(true);
        Field assigned = Supplies.class.getDeclaredField("assignment");
        assigned.setAccessible(true);
        StringBuilder out = new StringBuilder();
        Map<String, String> lastTask = new HashMap<>();
        PhaseRun.Out r = PhaseRun.run(PhaseRun.Setup.of(PhaseRun.What.STRUCTURE, bodies), (sim, job) -> {
            Crew crew = job.crew();
            Crew.Work w;
            Assignment a;
            try {
                w = (Crew.Work) work.get(crew);
                a = (Assignment) assigned.get(crew.supplies);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
            if (w == null || a == null) return;
            for (SimBody b : sim.bodies()) {
                WorkerStats s = job.stats().get(b.id());
                String task = String.valueOf(s.task);
                if (task.equals(lastTask.put(b.id(), task)) || !task.startsWith("walk ")) continue;
                String[] p = task.split(" ")[1].split(",");
                Cell stand = new Cell(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
                out.append(sim.tick()).append(' ').append(b.id()).append(" at ").append(b.feet().text())
                    .append(" -> ").append(task).append(" dist=")
                    .append(String.format("%.1f", Math.sqrt(b.feet().distanceSquared(stand)))).append('\n');
                for (BuildTask t : w.pool().tasks()) {
                    if (t.cell().distanceSquared(stand) > 25) continue;
                    Assignment.Due d = a.due(t.cell());
                    out.append("    ").append(t.kind()).append(' ').append(t.cell().text()).append(" due=")
                        .append(d == null ? "-" : d.body() + ":" + d.how()).append(" ground=")
                        .append(crew.supplies.owner(t.cell())).append(" layerOk=").append(LocalOrder.layerOk(w, t)).append('\n');
                }
                Map<String, Integer> ground = new TreeMap<>(), due = new TreeMap<>(), near = new TreeMap<>();
                for (Map.Entry<Column, Integer> e : w.left().entrySet()) {
                    ground.merge(String.valueOf(crew.supplies.owner(new Cell(e.getKey().x(), 64, e.getKey().z()))), e.getValue(), Integer::sum);
                }
                for (BuildTask t : w.pool().tasks()) {
                    if (!LocalOrder.layerOk(w, t)) continue;
                    Assignment.Due d = a.due(t.cell());
                    due.merge(d == null ? "-" : d.body(), 1, Integer::sum);
                    String best = null;
                    long bd = Long.MAX_VALUE;
                    for (SimBody o : sim.bodies()) {
                        long dd = o.feet().distanceSquared(t.cell());
                        if (dd < bd) {
                            bd = dd;
                            best = o.id();
                        }
                    }
                    near.merge(best, 1, Integer::sum);
                }
                out.append("    left by ground ").append(ground).append(" ready by due ").append(due)
                    .append(" ready by nearest body ").append(near).append('\n');
            }
        });
        String dir = System.getProperty("mcb.bench.dir", "build/bench");
        Files.createDirectories(Path.of(dir));
        Files.writeString(Path.of(dir, "tail_" + bodies + ".txt"), "ticks=" + r.length() + "\n" + out);
    }
}
