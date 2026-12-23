package com.vulpine.mcb.body;

import com.google.gson.JsonParser;
import com.vulpine.mcb.arena.ArenaMatchView;
import com.vulpine.mcb.arena.ArenaRecord;
import com.vulpine.mcb.arena.ArenaRegistry;
import com.vulpine.mcb.core.arena.plan.PlanJson;
import com.vulpine.mcb.core.combat.Point;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A match's status read as a MatchView, and the arena a position is in. No server needed. */
public final class ArenaMatchViewTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static void rejects(Runnable run, String label) {
        try { run.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("accepted: " + label);
    }

    private static Map<String, Object> person(String uuid, String name, Boolean alive, String team, List<Double> at) {
        var p = new LinkedHashMap<String, Object>();
        p.put("uuid", uuid);
        p.put("name", name);
        p.put("alive", alive);
        if (team != null) p.put("team", team);
        if (at != null) p.put("position", at);
        return p;
    }

    public static void main(String[] args) throws Exception {
        waves();
        teams();
        missing();
        here();
        System.out.println("ArenaMatchViewTest ok");
    }

    private static void waves() {
        var status = new LinkedHashMap<String, Object>();
        status.put("mode", "waves");
        status.put("state", "running");
        status.put("wave_index", 2);
        status.put("waves", 5);
        var mob = new LinkedHashMap<String, Object>();
        mob.put("uuid", "m1");
        mob.put("type", "minecraft:zombie");
        mob.put("position", List.of(1.5, 64.0, -2.25));
        mob.put("health", 20.0);
        status.put("wave_mobs", List.of(mob));
        var hurt = person("p3", "Kim", true, null, List.of(1.0, 64.0, 0.0));
        hurt.put("health", 7.5);
        status.put("participants", List.of(person("p1", "Alex", true, null, List.of(0.0, 64.0, 0.0)),
                person("p2", "Sam", false, null, null), hurt));
        var view = ArenaMatchView.of(status);
        check(view.mode().equals("waves") && view.state().equals("running"), "mode and state");
        check(view.waveIndex() == 2 && view.waves() == 5, "wave clock");
        check(view.waveMobs().size() == 1, "one wave mob");
        var m = view.waveMobs().get(0);
        check(m.uuid().equals("m1") && m.type().equals("minecraft:zombie") && m.name() == null, "mob row");
        check(m.at().equals(new Point(1.5, 64.0, -2.25)) && m.health() == 20.0, "mob position and health");
        check(view.participants().size() == 3, "every participant");
        check(view.participants().get(2).health() == 7.5, "a participant's health");
        check(view.participants().get(0).health() == 20.0, "a participant whose health is not reported is unhurt");
        var alex = view.participants().get(0);
        check(alex.name().equals("Alex") && alex.alive() && alex.team() == null && alex.at().equals(new Point(0, 64, 0)),
                "a live participant");
        var sam = view.participants().get(1);
        check(!sam.alive() && sam.at() == null, "an offline participant has no position");
        check(view.teamMobs().isEmpty(), "no team mobs in a waves match");
    }

    private static void teams() {
        var status = new LinkedHashMap<String, Object>();
        status.put("mode", "teams");
        status.put("state", "won");
        status.put("participants", List.of(person("p1", "Alex", true, "red", List.of(0.0, 64.0, 0.0))));
        var ally = new LinkedHashMap<String, Object>();
        ally.put("uuid", "t1");
        ally.put("team", "blue");
        ally.put("type", "minecraft:iron_golem");
        ally.put("name", "Rex");
        ally.put("position", List.of(4.0, 65.0, 4.0));
        ally.put("health", 100.0);
        var plain = new LinkedHashMap<String, Object>(ally);
        plain.remove("name");
        plain.put("uuid", "t2");
        var list = new ArrayList<Map<String, Object>>(List.of(ally, plain));
        status.put("team_mobs", list);
        var view = ArenaMatchView.of(status);
        check(view.state().equals("won") && view.waveIndex() == 0 && view.waves() == 0 && view.waveMobs().isEmpty(),
                "a match with no wave clock has no waves");
        check(view.participants().get(0).team().equals("red"), "the team");
        check(view.teamMobs().size() == 2, "both team mobs");
        var rex = view.teamMobs().get(0);
        check(rex.team().equals("blue") && rex.name().equals("Rex") && rex.alive() && rex.health() == 100.0
                && rex.at().equals(new Point(4, 65, 4)), "a named team mob; the status lists only the live");
        check(view.teamMobs().get(1).name() == null, "an unnamed team mob");
    }

    private static void missing() {
        rejects(() -> ArenaMatchView.of(Map.of("state", "running", "participants", List.of())), "no mode");
        rejects(() -> ArenaMatchView.of(Map.of("mode", "waves", "participants", List.of())), "no state");
        rejects(() -> ArenaMatchView.of(Map.of("mode", "waves", "state", "running")), "no participants");
        rejects(() -> ArenaMatchView.of(Map.of("mode", "waves", "state", "running",
                "participants", List.of(Map.of("uuid", "p1", "name", "Alex")))), "a participant with no alive flag");
    }

    private static void here() throws Exception {
        var dir = Files.createTempDirectory("arena-view");
        var registry = ArenaRegistry.load(dir.resolve("mcb_arenas.json"));
        var plan = PlanJson.parse(JsonParser.parseString(ArenaLogicTest.PLAN).getAsJsonObject());
        registry.add(ArenaRecord.of(plan, "vault", "minecraft:overworld", new int[] {0, 64, 0}));
        check("vault".equals(ArenaMatchView.arenaHere(registry, "minecraft:overworld", 3.5, 66, 3.5)), "inside");
        check(ArenaMatchView.arenaHere(registry, "minecraft:overworld", 8.5, 66, 3.5) == null, "outside");
        check(ArenaMatchView.arenaHere(registry, "minecraft:the_nether", 3.5, 66, 3.5) == null, "another dimension");
    }
}
