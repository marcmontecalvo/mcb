package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** How an op's reply event settles a job body's action. */
public final class OpOutcomeTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static ActionHandle settle(String type, Map<String, Object> data) {
        var h = new ActionHandle();
        OpOutcome.settle(h, type, data);
        return h;
    }

    public static void main(String[] args) {
        check(OpOutcome.settles("break_done") && OpOutcome.settles("goto_failed"), "_done and _failed settle");
        check(!OpOutcome.settles("break_progress") && !OpOutcome.settles("job_started"), "other replies do not settle");

        var contents = List.of(
                Map.of("slot", 0, "item", "minecraft:stone", "count", 3),
                Map.of("slot", 1, "item", "minecraft:stone", "count", 4),
                Map.of("slot", 2, "item", "minecraft:dirt", "count", 1.0));
        var done = settle("container_done", Map.of("contents", contents));
        check(done.status() == Action.Status.DONE, "_done settles DONE");
        check(done.items().equals(Map.of("minecraft:stone", 7, "minecraft:dirt", 1)), "two rows of one item add up: " + done.items());

        var rows = new ArrayList<Object>(contents);
        rows.add("junk");
        rows.add(Map.of("item", "minecraft:gold"));
        rows.add(Map.of("item", 5, "count", 1));
        check(OpOutcome.contents(rows).size() == 2, "malformed rows are skipped");
        check(OpOutcome.contents(null).isEmpty() && OpOutcome.contents("x").isEmpty(), "no list: no items");
        check(settle("break_done", Map.of()).items().isEmpty(), "a reply without contents has no items");
        check(settle("break_done", Map.of("broken", "minecraft:stone")).detail().equals("broken=minecraft:stone"), "detail names the broken block");
        check(settle("place_done", Map.of("placed", "minecraft:oak_log")).detail().equals("placed=minecraft:oak_log"), "detail names the placed block");
        check(settle("x_done", Map.of()).detail().isEmpty(), "no detail fields: empty detail");

        var cancelled = settle("goto_failed", Map.of("reason", "cancelled:job_cancel"));
        check(cancelled.status() == Action.Status.FAILED, "_failed settles FAILED");
        check(cancelled.reason().equals("cancelled") && cancelled.detail().equals("job_cancel"), "code before the colon, detail after");

        var plain = settle("break_failed", Map.of("reason", "unreachable"));
        check(plain.reason().equals("unreachable") && plain.detail().isEmpty(), "plain reason");
        check(settle("break_failed", Map.of()).reason().equals("failed"), "no reason reads failed");
        check(settle("break_failed", Map.of("reason", ":odd")).reason().equals("failed"), "empty code reads failed");

        var occluded = settle("break_failed", Map.of("reason", "no_line_of_sight", "blocker", List.of(4, 65, -2),
                "blocker_state", "minecraft:oak_leaves"));
        check(occluded.reason().equals("no_line_of_sight") && occluded.blocker().equals(Optional.of(new Cell(4, 65, -2))),
                "the block the ray met first is named: " + occluded.blocker());
        check(settle("break_failed", Map.of("reason", "no_line_of_sight")).blocker().isEmpty(), "none named: no blocker");
        check(settle("break_failed", Map.of("reason", "no_line_of_sight", "blocker", List.of(1, 2))).blocker().isEmpty(),
                "a malformed blocker is none");

        var wrong = new LinkedHashMap<String, Object>();
        wrong.put("reason", "placed_wrong");
        wrong.put("placed", "minecraft:dirt");
        var w = settle("place_failed", wrong);
        check(w.reason().equals("placed_wrong") && w.detail().equals("placed=minecraft:dirt"), "placed goes into the detail");
        wrong.put("reason", "placed_wrong:why");
        check(settle("place_failed", wrong).detail().equals("why placed=minecraft:dirt"), "placed is appended to an existing detail");

        // A furnace reply: what it holds, as the slots a job reads.
        var slots = Map.<String, Object>of("input", Map.of("item", "minecraft:raw_iron", "count", 3), "fuel", Map.of("item", "none", "count", 0),
                "output", Map.of("item", "minecraft:iron_ingot", "count", 2.0), "lit", true, "cook_progress", 0.25);
        var smelting = settle("furnace_done", Map.of("action", "peek", "furnace", slots));
        check(smelting.status() == Action.Status.DONE && smelting.furnace().orElseThrow().equals(new FurnaceState(
                FurnaceState.Slot.of("minecraft:raw_iron", 3), FurnaceState.Slot.EMPTY,
                FurnaceState.Slot.of("minecraft:iron_ingot", 2), true, 0.25)), "a furnace reply carries its state: " + smelting.furnace());
        check(settle("break_done", Map.of()).furnace().isEmpty(), "other replies have no furnace");
        var refused = settle("furnace_failed", Map.of("reason", "not_fuel"));
        check(refused.reason().equals("not_fuel") && refused.furnace().isEmpty(), "a refused furnace order has no state");

        // A fight's reply: who died and where.
        var fought = settle("fight_done", Map.of("kills", 2, "killed", true, "at", List.of(3.5, 64.0, -2.25), "end", "clear"));
        check(fought.fight().orElseThrow().equals(new FightReport(2, true, new FightReport.At(3.5, 64.0, -2.25))), "a fight reply carries its report: " + fought.fight());
        var open = settle("fight_done", Map.of("kills", 0, "end", "clear"));
        check(open.fight().orElseThrow().equals(new FightReport(0, false, null)), "a fight with no one target");
        check(settle("break_done", Map.of()).fight().isEmpty(), "other replies have no fight");
        check(settle("fight_failed", Map.of("reason", "low_health", "kills", 1)).reason().equals("low_health"), "a lost fight names why");

        // A fight's tally rides the reply, done or failed.
        var tally = settle("fight_done", Map.of("kills", 1, "killed", true, "hits", 5, "crits", 2, "damage", 17.5, "shots", 3, "ticks", 120, "closest", 2.5)).fight().orElseThrow();
        check(tally.hits() == 5 && tally.crits() == 2 && tally.damage() == 17.5 && tally.shots() == 3 && tally.ticks() == 120 && tally.closest() == 2.5, "a fight reply carries its tally: " + tally);
        check(open.fight().orElseThrow().closest() == FightReport.NONE, "no closest reads none");
        var lost = settle("fight_failed", Map.of("reason", "low_health:3", "kills", 1, "hits", 4, "ticks", 80));
        check(lost.reason().equals("low_health") && lost.fight().orElseThrow().hits() == 4 && lost.fight().orElseThrow().reason().equals("low_health"), "a lost fight keeps its tally and reason: " + lost.fight());
        check(settle("fight_failed", Map.of("reason", "no_target")).fight().isEmpty(), "a fight that never began has no report");

        System.out.println("OpOutcomeTest ok (" + checks + " checks)");
    }
}
