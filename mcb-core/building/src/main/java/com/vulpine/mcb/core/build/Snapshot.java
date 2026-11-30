package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Diff;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The job's snapshot in the shape of API.md: JSON values only (maps, lists, strings, numbers). The hub
 * takes one after every tick, so it reads what the job already holds and never evaluates the rules.
 */
final class Snapshot {
    private Snapshot() {}

    static Map<String, Object> of(BuildJob job) {
        Crew crew = job.crew();
        BuildBoard board = crew.board;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("phase", job.phase() == null ? Phase.STRUCTURE.text() : job.phase().text());
        m.put("stop", job.stop());
        Diff.Progress p = board.progress();
        m.put("done", p.correct());
        m.put("total", job.total());
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("correct", p.correct());
        counts.put("wrong", p.wrong());
        counts.put("missing", p.missing());
        counts.put("unknown", p.unknown());
        m.put("counts", counts);
        m.put("milestones", new LinkedHashMap<>(job.milestones()));
        Map<String, Object> bodies = new LinkedHashMap<>();
        job.stats().forEach((id, s) -> bodies.put(id, s.snapshot()));
        m.put("bodies", bodies);
        m.put("shortfall", new LinkedHashMap<>(crew.ledger().shortfall()));
        List<Object> foreign = new ArrayList<>();
        board.foreign().forEach((c, state) -> foreign.add(Map.of("cell", c.text(), "state", state)));
        m.put("foreign", foreign);
        List<Object> scaffolds = new ArrayList<>();
        board.scaffolds().forEach((Cell c, ScaffoldMark s) ->
            scaffolds.add(Map.of("cell", c.text(), "owner", s.owner(), "state", s.state())));
        m.put("scaffolds", scaffolds);
        m.put("deferred", crew.deferrals.snapshot(job.now()));
        m.put("no_stance_refusals", crew.deferrals.refusalTotals(job.now()));
        m.put("stall_reason", job.stallReason());
        m.put("long_stops", job.longStops());
        m.put("plans", crew.plans());
        return m;
    }
}
