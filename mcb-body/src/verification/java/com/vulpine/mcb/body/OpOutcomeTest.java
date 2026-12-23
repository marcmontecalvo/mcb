package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.EscapeReport;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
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

        // A fill says slot by slot what the block holds, also when one slot could not be filled.
        var inside = List.of(Map.of("slot", 3, "item", "minecraft:dirt", "count", 5),
                Map.of("slot", 0, "item", "minecraft:potion", "count", 1, "data", "{\"a\":1}"), Map.of("item", "minecraft:junk", "count", 1));
        var held = List.of(new SlotItem(3, "minecraft:dirt", 5), new SlotItem(0, "minecraft:potion{\"a\":1}", 1));
        var filled = settle("fill_done", Map.of("inside", inside));
        check(filled.status() == Action.Status.DONE && filled.inside().equals(Optional.of(held)), "a fill's slots: " + filled.inside());
        var partly = settle("fill_failed", Map.of("reason", "missing_item", "inside", inside));
        check(partly.reason().equals("missing_item") && partly.inside().equals(Optional.of(held)), "a failed fill still says what is in");
        check(settle("fill_done", Map.of("inside", List.of())).inside().equals(Optional.of(List.of())), "an empty block was seen to be empty");
        check(settle("fill_failed", Map.of("reason", "cannot_open")).inside().isEmpty(), "a block that did not open was not seen into");

        // A furnish says what hangs there, also when it stopped short.
        var stand = new com.vulpine.mcb.core.item.Fixture("minecraft:armor_stand", new com.vulpine.mcb.core.world.Cell(1, 2, -3), null, null, 0, null, 90,
                Map.of("head", "minecraft:iron_helmet"), List.of());
        var cart = new com.vulpine.mcb.core.item.Fixture("minecraft:chest_minecart", stand.cell(), null, null, 0, null, 0, Map.of(),
                List.of(new com.vulpine.mcb.core.item.SlotItem(4, "minecraft:coal", 7)));
        var frame = new com.vulpine.mcb.core.item.Fixture("minecraft:item_frame", stand.cell(), "up", "minecraft:clock", 5, null, 0, Map.of(), List.of());
        for (var there : List.of(stand, cart, frame))
            check(settle("furnish_done", Map.of("fixture", BodyFixture.row(there))).fixture().equals(Optional.of(there)), "a furnish's " + there.type());
        var part = settle("furnish_failed", Map.of("reason", "missing_item", "fixture", BodyFixture.row(stand)));
        check(part.reason().equals("missing_item") && part.fixture().equals(Optional.of(stand)), "a failed furnish still says what is there");
        check(settle("furnish_failed", Map.of("reason", "no_room")).fixture().isEmpty(), "nothing went up");
        // A write says what is on the sign, also when it stopped short.
        var says = new SignText(new SignText.Side(List.of("", "Ores"), "orange", true), null, false);
        check(settle("write_done", Map.of("sign", BodySign.row(says))).sign().equals(Optional.of(says)), "a write's sign");
        var short_ = settle("write_failed", Map.of("reason", "missing_item", "sign", BodySign.row(says.wax())));
        check(short_.reason().equals("missing_item") && short_.sign().equals(Optional.of(says.wax())), "a failed write still says what is on it");
        check(settle("write_failed", Map.of("reason", "not_a_sign")).sign().isEmpty(), "no sign, nothing read");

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
        var clearDetails = new FightReport.Details(null, "clear", 0, 0, 0, Map.of(), Map.of(), null, Map.of(), List.of());
        var fought = settle("fight_done", Map.of("kills", 2, "killed", true, "at", List.of(3.5, 64.0, -2.25), "end", "clear"));
        check(fought.fight().orElseThrow().equals(new FightReport(2, true, new FightReport.At(3.5, 64.0, -2.25), 0, 0, 0, 0, 0, FightReport.NONE, "", clearDetails)), "a fight reply carries its report: " + fought.fight());
        var open = settle("fight_done", Map.of("kills", 0, "end", "clear"));
        check(open.fight().orElseThrow().equals(new FightReport(0, false, null, 0, 0, 0, 0, 0, FightReport.NONE, "", clearDetails)), "a fight with no one target");
        check(settle("break_done", Map.of()).fight().isEmpty(), "other replies have no fight");
        check(settle("fight_failed", Map.of("reason", "low_health", "kills", 1)).reason().equals("low_health"), "a lost fight names why");

        // A fight's tally rides the reply, done or failed.
        var tally = settle("fight_done", Map.of("kills", 1, "killed", true, "hits", 5, "crits", 2, "damage", 17.5, "shots", 3, "ticks", 120, "closest", 2.5)).fight().orElseThrow();
        check(tally.hits() == 5 && tally.crits() == 2 && tally.damage() == 17.5 && tally.shots() == 3 && tally.ticks() == 120 && tally.closest() == 2.5, "a fight reply carries its tally: " + tally);
        check(open.fight().orElseThrow().closest() == FightReport.NONE, "no closest reads none");
        var lost = settle("fight_failed", Map.of("reason", "low_health:3", "kills", 1, "hits", 4, "ticks", 80));
        check(lost.reason().equals("low_health") && lost.fight().orElseThrow().hits() == 4 && lost.fight().orElseThrow().reason().equals("low_health"), "a lost fight keeps its tally and reason: " + lost.fight());
        check(settle("fight_failed", Map.of("reason", "no_target")).fight().isEmpty(), "a fight that never began has no report");

        // A mace fight's smash tally rides the reply.
        var smashed = settle("fight_done", Map.of("kills", 1, "killed", true, "smashes", 2, "smash_damage", 41.5,
                "fall_taken", 3.0, "smash_given_up", "no_charge", "smash_log", List.of(Map.of("rise", 12.1)))).fight().orElseThrow().details();
        check(smashed.smashes() == 2 && smashed.smashDamage() == 41.5 && smashed.fallTaken() == 3.0
                && smashed.smashGivenUp().equals("no_charge") && smashed.smashLog().equals(List.of(Map.of("rise", 12.1))), "a smash tally is carried: " + smashed);
        var flown = settle("fight_done", Map.of("kills", 0, "fly_log", List.of(Map.of("ended", "missed", "struck", false)))).fight().orElseThrow().details();
        check(flown.flyLog().equals(List.of(Map.of("ended", "missed", "struck", false))), "a flight log is carried: " + flown);
        var unsmashed = open.fight().orElseThrow().details();
        check(unsmashed.smashes() == 0 && unsmashed.smashDamage() == 0 && unsmashed.fallTaken() == 0
                && unsmashed.smashGivenUp().isEmpty(), "no smash keys read as none: " + unsmashed);

        // So does a tally of the foes pushed off with wind charges, in a fight and in an escape.
        var push = Map.<String, Object>of("tick", 12, "why", "blast", "flew", 2.1);
        var pushed = settle("fight_done", Map.of("kills", 0, "pushes", 1, "push_log", List.of(push))).fight().orElseThrow().details();
        check(pushed.pushes() == 1 && pushed.pushLog().equals(List.of(push)), "a push tally is carried: " + pushed);
        check(unsmashed.pushes() == 0 && unsmashed.pushLog().isEmpty(), "no push keys read as none: " + unsmashed);
        var ran = settle("escape_done", Map.of("end", "clear", "ticks", 35, "jumps", 5, "pushes", 2, "push_log", List.of(push))).escape().orElseThrow();
        check(ran.pushes() == 2 && ran.pushLog().equals(List.of(push)), "an escape's too: " + ran);

        // An escape counts the pearl it threw, the glide it lifted into and its pushes the same way.
        var fled = settle("escape_done", Map.of("end", "clear", "ticks", 9, "pearled", true, "glided", true, "pushes", 2)).escape().orElseThrow();
        check(fled.moves().equals(Map.of("pearl_escape", 1, "glide_escape", 1, "wind_push", 2)), "escape moves are counted: " + fled);
        var walked = settle("escape_done", Map.of("end", "clear", "ticks", 9, "pearled", false, "glided", false)).escape().orElseThrow();
        check(walked.moves().isEmpty(), "an escape that used nothing counts nothing: " + walked);

        // The movement abilities a fight used ride the reply as a count by name.
        var moved = settle("fight_done", Map.of("kills", 1, "lunges", 4, "lunges_held", 2, "launches", 1, "dives", 1, "riptides", 2, "throws", 3, "throw_returns", 2, "smashes", 5, "smash_damage", 41.6)).fight().orElseThrow().details();
        check(moved.moves().equals(Map.of("lunges", 4, "lunges_held", 2, "launches", 1, "dives", 1, "riptides", 2, "throws", 3, "throw_returns", 2, "smashes", 5, "smash_damage", 42)), "movement counts are carried: " + moved);
        check(unsmashed.moves().isEmpty(), "no movement keys read as none: " + unsmashed);
        var movedStep = new java.util.LinkedHashMap<String, Object>();
        settle("fight_done", Map.of("kills", 1, "lunges", 4)).fight().orElseThrow().putStepFields(movedStep);
        check(movedStep.get("moves").equals(Map.of("lunges", 4)), "movement counts reach the step: " + movedStep);

        // Full fight telemetry and fatal died reports (even with only killed_by/hurt_by).
        var chargeRow = new LinkedHashMap<String, Object>();
        chargeRow.put("tick", 24);
        chargeRow.put("eye", 3.6);
        chargeRow.put("dealt", 9.0);
        chargeRow.put("speed", 6.1);
        chargeRow.put("after", null);
        var fullFightData = new LinkedHashMap<String, Object>();
        fullFightData.put("kills", 3);
        fullFightData.put("killed", true);
        fullFightData.put("hits", 7);
        fullFightData.put("crits", 2);
        fullFightData.put("damage", 29.5);
        fullFightData.put("shots", 1);
        fullFightData.put("ticks", 140);
        fullFightData.put("closest", 1.9);
        fullFightData.put("health", 13.5);
        fullFightData.put("end", "clear");
        fullFightData.put("flees", 2);
        fullFightData.put("raises", 4);
        fullFightData.put("block_ticks", 55);
        fullFightData.put("kill_types", Map.of("minecraft:evoker", 1, "minecraft:vex", 2));
        fullFightData.put("hurt_by", Map.of("minecraft:evoker_fangs", 6.5));
        fullFightData.put("lance", Map.of("charge", 14, "melee", 9));
        fullFightData.put("charge_log", List.of(chargeRow));
        var fullFight = settle("fight_done", fullFightData).fight().orElseThrow();
        check(Double.valueOf(13.5).equals(fullFight.details().health()) && fullFight.details().end().equals("clear"), "fight_done health and end");
        check(fullFight.details().flees() == 2 && fullFight.details().raises() == 4 && fullFight.details().blockTicks() == 55, "fight_done flees/raises/block_ticks");
        check(fullFight.details().killTypes().equals(Map.of("minecraft:evoker", 1, "minecraft:vex", 2)), "fight_done kill_types");
        check(fullFight.details().hurtBy().equals(Map.of("minecraft:evoker_fangs", 6.5)), "fight_done hurt_by");
        check(fullFight.details().lance().equals(Map.of("charge", 14, "melee", 9)), "fight_done lance");
        check(fullFight.details().chargeLog().size() == 1 && fullFight.details().chargeLog().getFirst().containsKey("after")
                && fullFight.details().chargeLog().getFirst().get("after") == null, "fight_done charge_log keeps null value");

        var diedOnlyHurt = settle("fight_failed", Map.of("reason", "died", "killed_by", "minecraft:evoker_fangs",
                "hurt_by", Map.of("minecraft:evoker_fangs", 14.0, "minecraft:vex", 6.0)));
        var diedReport = diedOnlyHurt.fight().orElseThrow();
        check(diedOnlyHurt.reason().equals("died") && "minecraft:evoker_fangs".equals(diedReport.details().killedBy()), "died settles fight report with killed_by");
        check(diedReport.details().hurtBy().equals(Map.of("minecraft:evoker_fangs", 14.0, "minecraft:vex", 6.0)), "died settles hurt_by");

        var failedFullData = new LinkedHashMap<>(fullFightData);
        failedFullData.remove("end");
        failedFullData.put("reason", "died");
        failedFullData.put("killed_by", "minecraft:vex");
        failedFullData.put("health", 0.0);
        var failedFull = settle("fight_failed", failedFullData).fight().orElseThrow();
        check(failedFull.details().end().isEmpty() && Double.valueOf(0.0).equals(failedFull.details().health()), "fight_failed omits end and keeps health=0");
        check("minecraft:vex".equals(failedFull.details().killedBy()) && failedFull.details().raises() == 4 && failedFull.details().flees() == 2, "fight_failed keeps full details");

        // Escape replies: done and cornered failure, plus refusal without counters.
        var escaped = settle("escape_done", Map.of("end", "clear", "ticks", 35, "jumps", 5, "distance", 16.5, "nearest", 20.0, "health", 12.0));
        check(escaped.status() == Action.Status.DONE && escaped.escape().orElseThrow().equals(new EscapeReport("clear", 35, 5, 16.5, 20.0, 12.0)), "escape_done report");

        var cornered = settle("escape_failed", Map.of("reason", "cornered", "ticks", 40, "jumps", 2, "distance", 4.5, "nearest", 2.1, "health", 8.5));
        check(cornered.status() == Action.Status.FAILED && cornered.reason().equals("cornered"), "cornered status/reason");
        check(cornered.escape().orElseThrow().equals(new EscapeReport("", 40, 2, 4.5, 2.1, 8.5)), "escape_failed cornered report");
        check(settle("escape_failed", Map.of("reason", "busy")).escape().isEmpty(), "escape_failed without ticks/jumps has no report");

        System.out.println("OpOutcomeTest ok (" + checks + " checks)");
    }
}
