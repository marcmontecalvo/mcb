package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.CellLists;
import com.vulpine.mcb.core.supply.Furnaces;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Base64;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How far a build is, as plain data, for a later job of the same request to go on from ({@link BuildJob#saved}). What is
 * built is not in it: the world shows that. It holds what the world does not show: whose the temporary blocks are, the
 * ground the crew dug out, which chests were filled once (a hopper may have emptied them since), which fires were lit (they
 * may have gone out) and which plants bone meal does not help, what cooks in the furnaces, and that the site was ready. Ticks are saved as ages: a server counts them from its start.
 */
final class SavedBuild {
    private static final int VERSION = 1;

    private SavedBuild() {}

    static Map<String, Object> of(BuildJob job, long tick) {
        Crew crew = job.crew();
        BuildBoard board = crew.board;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", VERSION);
        out.put("site_ready", job.siteReady());
        out.put("elapsed", job.elapsed());
        Map<String, Object> ages = new LinkedHashMap<>();
        job.milestones().forEach((name, at) -> ages.put(name, tick - at));
        out.put("milestones", ages);
        Map<Cell, String> scaffolds = new LinkedHashMap<>();
        board.scaffolds().forEach((c, mark) -> scaffolds.put(c, States.parse(mark.state()).name()));
        out.put("scaffolds", CellLists.byState(scaffolds));
        out.put("site_scaffolds", CellLists.flat(crew.siteScaffolds()));
        out.put("holes", CellLists.byState(crew.restores.save()));
        out.put("laid", bits(board.laid()));
        out.put("lit", bits(board.litFires()));
        out.put("barren", CellLists.flat(crew.barren()));
        out.put("contents", board.contents().save());
        out.put("animals", crew.herd.stock().save());
        Furnaces furnaces = crew.ledger().furnaces();
        out.put("furnaces", CellLists.flat(furnaces.cells()));
        List<Object> batches = new ArrayList<>();
        for (Batch b : furnaces.batches()) {
            if (!b.cooking()) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cell", CellLists.flat(List.of(b.cell)));
            m.put("recipe", b.recipeId);
            m.put("result", b.result);
            m.put("ingredient", b.ingredient);
            m.put("fuel", b.fuel);
            m.put("count", b.count);
            m.put("left", Math.max(0, b.readyTick - tick));
            batches.add(m);
        }
        out.put("batches", batches);
        out.put("boxes", CellLists.flat(crew.ledger().containerCells()));
        List<Object> stock = new ArrayList<>();
        for (CrewStock.Container c : crew.ledger().containers()) {
            if (c.known()) stock.add(Map.of("cell", CellLists.flat(List.of(c.cell())), "items", new LinkedHashMap<>(c.keyed())));
        }
        out.put("stock", stock);
        out.put("crafting_table", CellLists.flat(crew.ledger().station(Recipe.Station.CRAFTING_TABLE).stream().toList()));
        return out;
    }

    /** The part no tick is needed for, before anybody joins. Throws {@code bad_saved: <what>} for a record it cannot read. */
    static void restore(Map<String, Object> saved, Crew crew, String jobId) {
        if (CellLists.whole(saved.get("version"), "version") != VERSION) throw CellLists.bad("version");
        BuildBoard board = crew.board;
        CellLists.states(saved.get("scaffolds"), "scaffolds").forEach((c, state) -> board.restoreScaffold(c, state, jobId));
        for (Cell c : CellLists.cells(saved.get("site_scaffolds"), "site_scaffolds")) {
            if (board.scaffolds().containsKey(c)) crew.siteScaffold(c);
        }
        crew.restores.restore(CellLists.states(saved.get("holes"), "holes"));
        board.restoreLaid(bits(saved, "laid"));
        board.restoreLit(bits(saved, "lit"));
        crew.restoreBarren(CellLists.cells(saved.get("barren"), "barren"));
        board.contents().restore(CellLists.map(saved.get("contents"), "contents"),
            c -> board.verdict(c) == Verdict.OK || board.verdict(c) == Verdict.UNKNOWN);
        if (saved.get("animals") != null) crew.herd.stock().restore(CellLists.map(saved.get("animals"), "animals"));
        CellLists.cells(saved.get("furnaces"), "furnaces").forEach(crew.ledger().furnaces()::note);
        if (saved.get("boxes") != null) CellLists.cells(saved.get("boxes"), "boxes").forEach(crew.ledger()::addContainer);
        // and what is in them, for a crew that no longer knows
        if (saved.get("stock") != null) for (Object o : CellLists.list(saved.get("stock"), "stock")) {
            Map<String, Object> m = CellLists.map(o, "stock");
            Map<String, Integer> items = new LinkedHashMap<>();
            CellLists.map(m.get("items"), "stock").forEach((item, n) -> items.put(item, CellLists.whole(n, "stock")));
            Cell box = CellLists.cells(m.get("cell"), "stock").getFirst();
            // the crew may remember it itself, and better
            if (crew.ledger().container(box).filter(CrewStock.Container::known).isEmpty()) crew.ledger().observe(box, items, 0, jobId);
        }
        CellLists.cells(saved.get("crafting_table"), "crafting_table")
            .forEach(c -> crew.ledger().noteStation(Recipe.Station.CRAFTING_TABLE, c));
    }

    private static String bits(BitSet set) {
        return Base64.getEncoder().encodeToString(set.toByteArray());
    }

    /** None for an absent entry. */
    private static BitSet bits(Map<String, Object> saved, String what) {
        if (saved.get(what) == null) return new BitSet();
        try {
            return BitSet.valueOf(Base64.getDecoder().decode(CellLists.text(saved.get(what), what)));
        } catch (IllegalArgumentException e) {
            throw CellLists.bad(what);
        }
    }

    /** What cooks in the furnaces, from the job's first tick on. A recipe the game has no more is left in its furnace. */
    static void restoreBatches(Map<String, Object> saved, Crew crew, long tick) {
        for (Object o : CellLists.list(saved.get("batches"), "batches")) {
            Map<String, Object> m = CellLists.map(o, "batches");
            String id = CellLists.text(m.get("recipe"), "batches");
            for (Recipe r : crew.ledger().recipes().producing(CellLists.text(m.get("result"), "batches"))) {
                if (!r.id().equals(id)) continue;
                Batch b = crew.ledger().furnaces().open(CellLists.cells(m.get("cell"), "batches").getFirst(), r,
                    CellLists.text(m.get("ingredient"), "batches"), CellLists.text(m.get("fuel"), "batches"), null, tick);
                b.count = CellLists.whole(m.get("count"), "batches");
                b.readyTick = tick + CellLists.number(m.get("left"), "batches");
                b.busy = false;
                break;
            }
        }
    }
}
