package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.companion.CompanionBook;
import com.vulpine.mcb.core.world.Cell;

import java.util.List;
import java.util.Map;

/**
 * CompanionKeeper: where a companion starts, what it remembers, how it comes back after a death, and when it dresses.
 * Ported from the Python Session (spawn_position, respawn, _keep_position, _dress) and the host's _recover.
 */
public final class CompanionKeeperTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static final Cell SPAWN = new Cell(100, 70, 100);

    private static JsonObject request(String name) {
        var r = new JsonObject();
        r.addProperty("name", name);
        r.addProperty("body_id", name + "-body");
        r.addProperty("replace", true);
        return r;
    }

    private static Cell positionOf(JsonObject r) {
        JsonArray p = r.getAsJsonArray("position");
        return new Cell((int) Math.floor(p.get(0).getAsDouble()), (int) Math.floor(p.get(1).getAsDouble()), (int) Math.floor(p.get(2).getAsDouble()));
    }

    private static CompanionKeeper.Step ready(CompanionKeeper keeper, String name, long tick, Cell feet) {
        return keeper.observe(name, tick, "ready", SPAWN, new CompanionKeeper.Stance(feet, 20.0, true, false));
    }

    private static CompanionKeeper.Step gone(CompanionKeeper keeper, String name, long tick, String state) {
        return keeper.observe(name, tick, state, SPAWN, null);
    }

    public static void main(String[] args) {
        // a first start with nothing saved: the world spawn, at the block's middle
        var book = new CompanionBook();
        var keeper = new CompanionKeeper(book);
        var first = keeper.prepare(request("Ada"), SPAWN);
        check(positionOf(first).equals(SPAWN), "starts at the world spawn");
        check(first.getAsJsonArray("position").get(0).getAsDouble() == 100.5
                && first.getAsJsonArray("position").get(2).getAsDouble() == 100.5, "the middle of the block");

        // no spawn and nothing saved: refused with the reason
        try {
            new CompanionKeeper(new CompanionBook()).prepare(request("Bea"), null);
            check(false, "no spawn spot is refused");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().startsWith("No saved position and no world spawn"), "the reason: " + expected.getMessage());
        }

        // the operator's spawn point (the lobby) wins over the world's
        var lobby = request("Cy");
        var point = new JsonArray(); point.add(5); point.add(60); point.add(-5);
        lobby.add("spawn_point", point);
        check(positionOf(keeper.prepare(lobby, SPAWN)).equals(new Cell(5, 60, -5)), "the lobby spawn point");

        // an explicit position is kept as it is
        var explicit = request("Di");
        var at = new JsonArray(); at.add(1.5); at.add(64.0); at.add(2.5);
        explicit.add("position", at);
        check(positionOf(keeper.prepare(explicit, SPAWN)).equals(new Cell(1, 64, 2)), "an explicit position");

        // the first ready stance is kept at once; a good one later is kept after the throttle only
        check(ready(keeper, "Ada", 10, new Cell(100, 70, 100)).respawn() == null, "ready needs no respawn");
        check(new Cell(100, 70, 100).equals(book.position("Ada")), "the spawn stance is kept at once");
        ready(keeper, "Ada", 20, new Cell(101, 70, 100));
        check(new Cell(100, 70, 100).equals(book.position("Ada")), "throttled");
        ready(keeper, "Ada", 300, new Cell(102, 70, 100));
        check(new Cell(102, 70, 100).equals(book.position("Ada")), "kept after the throttle");
        // a hurt, airborne or wet stance is not a place to come back to
        keeper.observe("Ada", 600, "ready", SPAWN, new CompanionKeeper.Stance(new Cell(110, 70, 100), 4.0, true, false));
        keeper.observe("Ada", 900, "ready", SPAWN, new CompanionKeeper.Stance(new Cell(111, 70, 100), 20.0, false, false));
        keeper.observe("Ada", 1200, "ready", SPAWN, new CompanionKeeper.Stance(new Cell(112, 70, 100), 20.0, true, true));
        check(new Cell(102, 70, 100).equals(book.position("Ada")), "only a healthy dry stance on the ground");

        // the next start is where it was kept
        var restarted = new CompanionKeeper(book).prepare(request("Ada"), SPAWN);
        check(positionOf(restarted).equals(new Cell(102, 70, 100)), "starts where it was kept");

        // a start that timed out at the kept position forgets it: the retry goes to the world spawn
        var timeout = new CompanionKeeper(book);
        timeout.prepare(request("Ada"), SPAWN);
        var step = gone(timeout, "Ada", 5, "spawn_timeout");
        check(step.respawn() == null, "a start that never was ready is the host's retry, not the keeper's");
        check(book.position("Ada") == null, "the saved position is forgotten");
        check(positionOf(timeout.prepare(request("Ada"), SPAWN)).equals(SPAWN), "the retry goes to the world spawn");

        // a death: back at the world spawn, with the place and the line
        var dying = new CompanionKeeper(book);
        dying.prepare(request("Ada"), SPAWN);
        ready(dying, "Ada", 10, new Cell(7, 64, 8));
        dying.died("Ada", new Cell(7, 64, 9));
        var back = gone(dying, "Ada", 50, "disconnected_or_dead");
        check(back.respawn() != null, "a death is respawned at once");
        check(positionOf(back.respawn().request()).equals(SPAWN), "back at the world spawn");
        check(back.respawn().request().get("replace").getAsBoolean(), "it replaces the dead body");
        check("Ada".equals(back.respawn().request().get("name").getAsString())
                && "Ada-body".equals(back.respawn().request().get("body_id").getAsString()), "the same identity");
        check(gone(dying, "Ada", 51, "disconnected_or_dead").respawn() == null, "not asked again before the retry delay");
        var arrived = ready(dying, "Ada", 80, SPAWN);
        check("I died at 7 64 9; my things are there (place 'death'). I'm back.".equals(arrived.say()), "the line: " + arrived.say());
        check(arrived.event() != null && "body_respawned".equals(arrived.event().get("type")), "the event");
        check(arrived.event().get("text").equals(arrived.say()), "the event carries the line for the host's chat log");
        check(ready(dying, "Ada", 81, SPAWN).say() == null, "said once");

        // a body that left without dying comes back where it was last good
        var left = new CompanionKeeper(book);
        left.prepare(request("Ada"), SPAWN);
        ready(left, "Ada", 10, new Cell(30, 64, 30));
        var away = gone(left, "Ada", 40, "dead");
        check(positionOf(away.respawn().request()).equals(new Cell(30, 64, 30)), "back where it was");
        check(away.say() == null, "nothing said before it is back");

        // kept in the nether it comes back there, over a restart too, and at home after a death
        var below = new CompanionBook();
        var traveller = new CompanionKeeper(below);
        check("minecraft:overworld".equals(traveller.prepare(request("Fay"), SPAWN).get("dimension").getAsString()), "starts in the overworld");
        traveller.observe("Fay", 10, "ready", SPAWN, new CompanionKeeper.Stance(new Cell(12, 80, 3), 20.0, true, false, "minecraft:the_nether"));
        var there = gone(traveller, "Fay", 40, "dead").respawn().request();
        check(positionOf(there).equals(new Cell(12, 80, 3)) && "minecraft:the_nether".equals(there.get("dimension").getAsString()), "back in the nether");
        var risen = new CompanionKeeper(below).prepare(request("Fay"), SPAWN);
        check(positionOf(risen).equals(new Cell(12, 80, 3)) && "minecraft:the_nether".equals(risen.get("dimension").getAsString()), "in the nether after a restart");
        var lostBelow = new CompanionKeeper(below);
        lostBelow.prepare(request("Fay"), SPAWN);
        lostBelow.observe("Fay", 10, "ready", SPAWN, new CompanionKeeper.Stance(new Cell(12, 80, 3), 20.0, true, false, "minecraft:the_nether"));
        lostBelow.died("Fay", new Cell(12, 80, 3));
        var home = gone(lostBelow, "Fay", 40, "dead").respawn().request();
        check(positionOf(home).equals(SPAWN) && "minecraft:overworld".equals(home.get("dimension").getAsString()), "at home after a death");

        // a respawn that times out is retried with a doubling delay, from the world spawn (the spot is forgotten)
        var retry = new CompanionKeeper(book);
        retry.prepare(request("Ada"), SPAWN);
        ready(retry, "Ada", 10, new Cell(30, 64, 30));
        check(gone(retry, "Ada", 40, "disconnected_or_dead").respawn() != null, "first try");
        check(gone(retry, "Ada", 50, "spawn_timeout").respawn() == null, "waits the first delay");
        var second = gone(retry, "Ada", 60, "spawn_timeout");
        check(second.respawn() != null && positionOf(second.respawn().request()).equals(SPAWN), "second try from the world spawn");
        check(gone(retry, "Ada", 99, "spawn_timeout").respawn() == null, "the delay doubled");
        check(gone(retry, "Ada", 100, "spawn_timeout").respawn() != null, "third try");
        check(second.event() != null && "companion_respawn_failed".equals(second.event().get("type")), "a failed try is told");

        // nowhere to go back to: reported, and tried again later
        var nowhere = new CompanionKeeper(new CompanionBook());
        var ghost = request("Eve");
        var spot = new JsonArray(); spot.add(1); spot.add(2); spot.add(3);
        ghost.add("spawn_point", spot);
        nowhere.prepare(ghost, null);
        nowhere.observe("Eve", 1, "ready", null, new CompanionKeeper.Stance(new Cell(1, 2, 3), 20.0, true, false));
        var lost = nowhere.observe("Eve", 5, "dead", null, null);
        check(positionOf(lost.respawn().request()).equals(new Cell(1, 2, 3)), "the kept stance when there is no world spawn");
        var cold = new CompanionKeeper(new CompanionBook());
        cold.prepare(explicit.deepCopy(), null);
        cold.observe("Di", 1, "ready", null, new CompanionKeeper.Stance(new Cell(1, 64, 2), 20.0, true, false));
        check(cold.observe("Di", 5, "dead", null, null).respawn() != null, "the kept stance is a way back");
        var noWhere = cold.observe("Di", 25, "spawn_timeout", null, null);  // that spot failed and is forgotten
        check(noWhere.respawn() == null && noWhere.event() != null
                && "no_spawn_position".equals(noWhere.event().get("reason")), "no spot: an event, no respawn");

        // a despawn keeps the last good cell at once
        var out = new CompanionKeeper(book);
        out.prepare(request("Ada"), SPAWN);
        ready(out, "Ada", 10, new Cell(40, 64, 40));
        ready(out, "Ada", 20, new Cell(41, 64, 40));
        out.despawning("Ada", 30);
        check(new Cell(41, 64, 40).equals(book.position("Ada")), "a despawn writes the last good cell");
        check(gone(out, "Ada", 31, "idle").respawn() == null, "a despawned body stays out");

        // an unknown name is nobody's
        check(keeper.observe("Nobody", 1, "dead", SPAWN, null).respawn() == null, "unknown name");
        out.despawning("Nobody", 1);

        // guard settings: the profile's, then the ones changed in play
        var defended = new CompanionKeeper(new CompanionBook());
        var withDefense = request("Fay");
        var base = new JsonObject(); base.addProperty("floor_health", 8); base.addProperty("threat_radius", 20);
        withDefense.add("defense", base);
        defended.prepare(withDefense, SPAWN);
        check(defended.defense("Fay").equals(Map.of("floor_health", 8.0, "threat_radius", 20.0)), "the profile's settings");
        defended.changed("Fay", Map.of("floor_health", 12.0));
        check(defended.defense("Fay").equals(Map.of("floor_health", 12.0, "threat_radius", 20.0)), "play changes win");
        check(new CompanionKeeper(defended.book()).defense("Fay").equals(Map.of("floor_health", 12.0)), "kept in the book");
        var typo = request("Gus");
        var bad = new JsonObject(); bad.addProperty("floor_helth", 8);
        typo.add("defense", bad);
        try {
            defended.prepare(typo, SPAWN);
            check(false, "an unknown setting fails");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().equals("unknown defense settings: floor_helth"), expected.getMessage());
        }
        var text = request("Hal");
        var words = new JsonObject(); words.addProperty("floor_health", "low");
        text.add("defense", words);
        try {
            defended.prepare(text, SPAWN);
            check(false, "a setting that is not a number fails");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("floor_health"), expected.getMessage());
        }

        // dressing: carried gear once per set of gear, never while the body is busy
        var dresser = new CompanionKeeper(new CompanionBook());
        dresser.prepare(request("Ian"), SPAWN);
        var helmet = List.of(new GearWatch.Row("3", "minecraft:iron_helmet"));
        check(!dresser.dress("Ian", helmet, List.of(), false), "busy: not now");
        check(dresser.dress("Ian", helmet, List.of(), true), "free: dress");
        check(!dresser.dress("Ian", helmet, List.of(), true), "once");
        dresser.dressRefused("Ian");
        check(dresser.dress("Ian", helmet, List.of(), true), "a refused wear is asked again");
        ready(dresser, "Ian", 1, SPAWN);
        check(!dresser.dress("Nobody", helmet, List.of(), true), "unknown name");

        System.out.println("CompanionKeeperTest: " + checks + " checks passed");
    }
}
