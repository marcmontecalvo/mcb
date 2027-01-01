package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Diff;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The job's snapshot in the shape of API.md: JSON values only (maps, lists, strings, numbers). The hub
 * takes one after every tick, so it reads what the job already holds and never evaluates the rules.
 */
final class Snapshot {
    private static final int CELL_SAMPLE = 512;
    private static final int STOP_SAMPLE = 128;
    private Snapshot() {}

    /** Each blocked cell with the block that is there and why it stays. */
    static List<Object> blocked(Map<Cell, String> cells, WorldView world) {
        List<Object> out = new ArrayList<>();
        cells.entrySet().stream().limit(CELL_SAMPLE).forEach(e -> {
            String state = world.state(e.getKey());
            out.add(Map.of("cell", e.getKey().text(), "block", state == null ? "unknown" : BlockState.name(state), "reason", e.getValue()));
        });
        return out;
    }

    static Map<String, Object> of(BuildJob job) {
        Crew crew = job.crew();
        BuildBoard board = crew.board;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("phase", job.phase() == null ? Phase.STRUCTURE.text() : job.phase().text());
        m.put("stop", job.stop());
        m.put("elapsed_ticks", job.elapsed());
        Diff.Progress p = board.progress();
        m.put("done", p.correct());
        m.put("total", job.total());
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("correct", p.correct());
        counts.put("wrong", p.wrong());
        counts.put("missing", p.missing());
        counts.put("unknown", p.unknown());
        // of the missing ones, those that wait for a special item only the owner can bring
        counts.put("left_out", crew.leftOut().size());
        m.put("counts", counts);
        m.put("milestones", new LinkedHashMap<>(job.milestones()));
        Map<String, Object> bodies = new LinkedHashMap<>();
        job.stats().forEach((id, s) -> bodies.put(id, s.snapshot()));
        m.put("bodies", bodies);
        // which part of the build each body has, in words a player understands
        m.put("parts", crew.supplies.parts());
        m.put("shortfall", job.shortfall());
        // what only the owner can bring: all of it, what is not in its place yet, and what cannot stand without it
        m.put("special_items", crew.specials.wanted());
        List<SpecialItems.Missing> missing = crew.specials.missing();
        m.put("special_left", missing.stream().limit(CELL_SAMPLE)
            .map(s -> Map.of("cell", s.cell().text(), "item", s.item(), "count", s.count())).toList());
        m.put("special_left_count", missing.size());
        m.put("special_held", crew.heldBySpecials().stream().limit(CELL_SAMPLE).map(Cell::text).toList());
        // chests no body could use and none has read since: what they hold is unknown, so it is no shortfall
        m.put("unreachable_chests", crew.supplies.unreachableChests().stream().map(Cell::text).toList());
        m.put("waits", crew.waits.snapshot());
        m.put("held", job.held());
        crew.ledger().station(Recipe.Station.CRAFTING_TABLE).ifPresent(c -> m.put("crafting_table", List.of(c.x(), c.y(), c.z())));
        // the crew's furnaces: a stage keeps them, so the job that resumes it smelts in them again
        m.put("furnaces", crew.ledger().furnaces().cells().stream().map(c -> List.of(c.x(), c.y(), c.z())).toList());
        // what keeps the site from being ready and why: a job that ends site_blocked must say which cells
        Map<Cell, String> blocked = job.siteBlocked();
        m.put("site_blocked", blocked(blocked, board.world()));
        m.put("site_blocked_count", blocked.size());
        // why a plant is not grown or a portal not open: a job that ends blocked on it must say so
        m.put("not_tended", crew.notTended().entrySet().stream().limit(CELL_SAMPLE)
            .map(e -> Map.of("cell", e.getKey().text(), "reason", e.getValue())).toList());
        // a copper bulb that stays dark, a piston that has not got hold of its blocks
        m.put("not_pulsed", crew.pulses.missed().entrySet().stream().limit(CELL_SAMPLE)
            .map(e -> Map.of("cell", e.getKey().text(), "reason", e.getValue())).toList());
        m.put("bent_rails", crew.rails.bent().stream().limit(CELL_SAMPLE).map(Cell::text).toList());
        List<Object> foreign = new ArrayList<>();
        board.foreign().entrySet().stream().limit(CELL_SAMPLE)
            .forEach(e -> foreign.add(Map.of("cell", e.getKey().text(), "state", e.getValue())));
        m.put("foreign", foreign);
        m.put("foreign_count", board.foreign().size());
        List<Object> scaffolds = new ArrayList<>();
        // a resumed job takes over exactly these, so a driver must not save a stage whose list was cut
        board.scaffolds().entrySet().stream().limit(BuildJob.MAX_SCAFFOLDS).forEach(e ->
            scaffolds.add(Map.of("cell", e.getKey().text(), "owner", e.getValue().owner(), "state", e.getValue().state())));
        m.put("scaffolds", scaffolds);
        m.put("scaffolds_count", board.scaffolds().size());
        m.put("leftover", List.copyOf(job.leftover()));
        // which picture a painting shows is chance: told, never hung again and again
        m.put("other_pictures", board.contents().otherPictures().entrySet().stream().limit(CELL_SAMPLE).map(e ->
            Map.of("cell", e.getKey().cell().text(), "wanted", e.getKey().variant(), "hangs", String.valueOf(e.getValue().variant()))).toList());
        // how many animals and golems came, and those nobody could bring, which the owner may
        m.put("animals", crew.herd.stock().there());
        m.put("animals_left", crew.herd.stock().left().stream().limit(CELL_SAMPLE).toList());
        m.put("unrestored", List.copyOf(job.unrestored()));
        var deferred = crew.deferrals.snapshot(job.now());
        m.put("deferred", deferred.stream().limit(CELL_SAMPLE).toList());
        m.put("deferred_count", deferred.size());
        m.put("no_stance_refusals", crew.deferrals.refusalTotals(job.now()));
        m.put("stall_reason", job.stallReason());
        m.put("worker_errors", List.copyOf(job.workerErrors()));
        var stops = job.longStops();
        m.put("long_stops", stops.stream().skip(Math.max(0, stops.size() - STOP_SAMPLE)).toList());
        m.put("plans", crew.plans());
        m.put("restless", crew.board.restless(RESTLESS).entrySet().stream()
            .map(e -> Map.of("cell", e.getKey().text(), "times", e.getValue(), "state", String.valueOf(crew.board.world().state(e.getKey())))).toList());
        m.put("front", front(crew));
        return m;
    }

    /** So many of the cells that change most are told. */
    private static final int RESTLESS = 5;

    /** Heights that are told together, and how many of them, from the one under the front of the work up. */
    private static final int BAND = 8, BANDS = 5;

    /** On a wide site, what the cells of the structure round the front of the work wait for: lowest height of each band to status to count. */
    private static Map<String, Object> front(Crew crew) {
        Map<String, Object> out = new java.util.TreeMap<>();
        Crew.Work work = crew.wide() ? crew.known() : null;
        if (work == null) return out;
        int low = Math.floorDiv(crew.supplies.front(), BAND) * BAND - BAND;
        Map<Integer, Map<String, Integer>> bands = new java.util.TreeMap<>();
        for (var p : work.plan().places()) {
            int band = Math.floorDiv(p.cell().y(), BAND) * BAND;
            if (!p.structure() || band < low || band >= low + BAND * BANDS) continue;
            bands.computeIfAbsent(band, k -> new java.util.TreeMap<>()).merge(p.status().name().toLowerCase(java.util.Locale.ROOT), 1, Integer::sum);
        }
        bands.forEach((band, n) -> out.put(String.valueOf(band), n));
        return out;
    }
}
