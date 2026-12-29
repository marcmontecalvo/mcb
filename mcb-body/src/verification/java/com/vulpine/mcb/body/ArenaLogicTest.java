package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.arena.ArenaAlliedMobs;
import com.vulpine.mcb.arena.ArenaBox;
import com.vulpine.mcb.arena.ArenaCursor;
import com.vulpine.mcb.arena.ArenaFail;
import com.vulpine.mcb.arena.ArenaLobbyStations;
import com.vulpine.mcb.arena.ArenaLogic;
import com.vulpine.mcb.arena.ArenaRecord;
import com.vulpine.mcb.arena.ArenaRegistry;
import com.vulpine.mcb.arena.ArenaRequests;
import com.vulpine.mcb.arena.ArenaRespawns;
import com.vulpine.mcb.core.arena.WaveSpec;
import com.vulpine.mcb.core.arena.design.Designs;
import com.vulpine.mcb.core.arena.plan.PlanJson;
import com.vulpine.mcb.core.arena.standings.Fit;
import com.vulpine.mcb.core.arena.standings.Line;
import com.vulpine.mcb.core.arena.standings.MatchBoard;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The arena runtime's pure rules: plan, bounds, protection, waves, teams, registry, build cursor, requests. */
public final class ArenaLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }

    private static void rejects(Runnable run, String reason, String label) {
        try { run.run(); }
        catch (ArenaFail fail) { check(fail.reason.equals(reason), label + " -> " + fail.getMessage()); return; }
        throw new AssertionError("accepted: " + label);
    }

    /** What an {@code arena_series} op takes from its request, and how its bots are dressed. */
    private static void series() {
        check(ArenaLogic.PROTOCOL >= 15 && ArenaLogic.isOperationName("arena_series"), "protocol 15: the mod plays the series");
        var bare = ArenaRequests.bare(json("{\"op\":\"arena_series\",\"request_id\":\"r1\",\"body_id\":\"b\",\"sequence\":4,"
                + "\"schema_version\":1,\"run_id\":\"r\",\"episode_id\":\"e\",\"do\":\"status\",\"id\":\"s1\"}"));
        check(bare.equals(json("{\"do\":\"status\",\"id\":\"s1\"}")), "the bridge's own fields are left out: " + bare);
        var kit = JsonParser.parseString("[\"stick\",{\"item\":\"minecraft:bow\",\"count\":1},\"minecraft:stick\"]").getAsJsonArray();
        check(ArenaRequests.seriesKit(kit, true).equals(json("{\"heal\":true,\"give\":" + kit + ",\"clear_inventory\":true,\"wear\":true}")),
                "a kit replaces what they carry");
        check(ArenaRequests.seriesKit(null, false).equals(json("{\"heal\":true}")), "without a kit they keep their own things");
        check(ArenaRequests.kitItems(kit).equals(java.util.Set.of("minecraft:stick", "minecraft:bow")), "full ids, each once");
        var told = ArenaFail.told("series_running: pit runs series s1", List.of("x"));
        check(told.reason.equals("series_running") && told.getMessage().contains("pit runs series s1"), "reason and detail: " + told.getMessage());
        check(ArenaFail.told("gone", List.of()).reason.equals("gone"), "a reason alone");
    }

    static final String PLAN = "{\"schema\":1,\"name\":\"vault\",\"size\":[8,6,8],"
            + "\"fills\":[{\"from\":[0,0,0],\"to\":[7,5,7],\"block\":\"minecraft:air\"},"
            + "{\"from\":[7,0,7],\"to\":[0,0,0],\"block\":\"minecraft:stone_bricks\"},"
            + "{\"from\":[3,5,3],\"to\":[3,5,3],\"block\":\"minecraft:lantern[hanging=true]\"}],"
            + "\"markers\":{\"teams\":{\"red\":{\"pads\":[[1,1,1],[2,1,1]],\"entry\":[0,1,1]},"
            + "\"blue\":{\"pads\":[[6,1,6]],\"entry\":[7,1,6]}},"
            + "\"mob_spawns\":[[1,1,6],[6,1,1]],\"spectator\":[4,5,4]},"
            + "\"capacity\":{\"teams\":2,\"per_team\":10,\"mobs\":15}}";

    public static void main(String[] args) throws Exception {
        box();
        plan();
        protection();
        derived();
        clock();
        game();
        tally();
        stats();
        misc();
        cursor();
        series();
        registry();
        requests();
        spawn();
        respawns();
        lobbyStations();
        alliedMobs();
        System.out.println("ArenaLogicTest ok");
    }

    private static void spawn() {
        // Outside adventure mode the game lifts a joining player to the top block above the world spawn: in the void
        // world that is the lobby's roof. A spawn inside a built arena (the lobby) is kept exactly.
        check(ArenaLogic.keepsSpawnExact("built"), "a spawn inside a built arena is kept exactly");
        check(!ArenaLogic.keepsSpawnExact(null), "a spawn outside every arena is the game's own");
        check(!ArenaLogic.keepsSpawnExact("building") && !ArenaLogic.keepsSpawnExact("incomplete")
                && !ArenaLogic.keepsSpawnExact("clearing"), "a half-built or clearing arena is no room to start in");
        // A player on the death screen is neither kitted, healed nor sent to a pad: healed, the game took them for
        // alive and ignored their respawn click; their team was out before the match began.
        ArenaLogic.requireAlive("Ann", false);
        rejects(() -> ArenaLogic.requireAlive("Ann", true), "participant_dead", "a dead participant is refused");
        // Out of a finished match: found live, the lobby menu opened over a player still on the death screen.
        check(ArenaLogic.wayOut(true, false, false, true) == ArenaLogic.WayOut.EXIT, "a player goes to the exit");
        check(ArenaLogic.wayOut(true, false, true, true) == ArenaLogic.WayOut.PAD, "a bot goes to a lobby pad");
        check(ArenaLogic.wayOut(true, false, true, false) == ArenaLogic.WayOut.EXIT, "without a lobby a bot goes to the exit");
        check(ArenaLogic.wayOut(true, true, false, true) == ArenaLogic.WayOut.RESPAWN, "a dead player respawns, no click needed");
        check(ArenaLogic.wayOut(true, true, true, true) == ArenaLogic.WayOut.STAY, "a dead bot rejoins by itself");
        check(ArenaLogic.wayOut(false, false, false, true) == ArenaLogic.WayOut.STAY
                && ArenaLogic.wayOut(false, true, false, true) == ArenaLogic.WayOut.STAY, "whoever left the arena is left alone");
        // Found live: the winner of a series walked the lobby with the match's sword, and killed another player there.
        check(ArenaLogic.handsInGear(ArenaLogic.WayOut.EXIT, true, false), "match gear stays behind when a player returns to the lobby");
        check(!ArenaLogic.handsInGear(ArenaLogic.WayOut.EXIT, true, true), "a match that dealt no kit leaves them what they brought");
        check(!ArenaLogic.handsInGear(ArenaLogic.WayOut.EXIT, false, false), "an exit elsewhere is not the lobby's business");
        check(!ArenaLogic.handsInGear(ArenaLogic.WayOut.PAD, true, false), "a bot is dressed by its host");
        check(!ArenaLogic.handsInGear(ArenaLogic.WayOut.RESPAWN, true, false), "the dead lost theirs already");
        check(ArenaLogic.lobbyTruce("lobby", "lobby", true, false), "nobody is hurt by another player in the lobby");
        check(!ArenaLogic.lobbyTruce("crossroads", "lobby", true, false) && !ArenaLogic.lobbyTruce(null, "lobby", true, false),
                "matches and the open world have their own rules");
        check(!ArenaLogic.lobbyTruce("lobby", "lobby", false, false), "a fall or a command still hurts");
        check(!ArenaLogic.lobbyTruce("lobby", "lobby", true, true), "a player may hurt themselves");
        check(ArenaLogic.strandedOnJoin("crossroads", "lobby", false, false), "someone who left mid-match forfeited it: they join in the lobby");
        check(!ArenaLogic.strandedOnJoin("lobby", "lobby", false, false) && !ArenaLogic.strandedOnJoin(null, "lobby", false, false),
                "the lobby and the open world are fine places to join");
        check(!ArenaLogic.strandedOnJoin("crossroads", "lobby", true, false), "a bot is put where its host wants it");
        check(!ArenaLogic.strandedOnJoin("crossroads", "lobby", false, true), "an operator building or watching stays in the arena");
        // Arena deaths never drop items on the floor: a keep_inventory match keeps what they carry across respawn,
        // every other arena or match death clears their inventory, and deaths outside every arena/match use vanilla.
        check(ArenaLogic.onPlayerDeath(false, false, false) == ArenaLogic.DeathInventory.DROP, "outside arena/match: vanilla drops");
        check(ArenaLogic.onPlayerDeath(false, false, true) == ArenaLogic.DeathInventory.DROP, "keep flag only applies in a match");
        check(ArenaLogic.onPlayerDeath(true, false, false) == ArenaLogic.DeathInventory.CLEAR, "in arena outside match: clear, no drop");
        check(ArenaLogic.onPlayerDeath(true, true, false) == ArenaLogic.DeathInventory.CLEAR, "kitted match: clear, no drop");
        check(ArenaLogic.onPlayerDeath(false, true, false) == ArenaLogic.DeathInventory.CLEAR, "participant outside bounds: clear, no drop");
        check(ArenaLogic.onPlayerDeath(true, true, true) == ArenaLogic.DeathInventory.KEEP, "keep_inventory match: keep, no drop");
        check(ArenaLogic.onPlayerDeath(false, true, true) == ArenaLogic.DeathInventory.KEEP, "keep_inventory participant: keep, no drop");
    }

    private static void box() {
        var box = ArenaBox.of(new int[] {10, 60, 10}, new int[] {5, 4, 5}); // 10..14, 60..63, 10..14
        check(box.contains(10, 60, 10) && box.contains(14, 63, 14), "both corner cells are inside");
        check(!box.contains(15, 60, 10) && !box.contains(9, 60, 10) && !box.contains(10, 64, 10)
                && !box.contains(10, 59, 10) && !box.contains(10, 60, 15) && !box.contains(10, 60, 9), "one past is outside");
        check(box.containsPoint(14.99, 63.5, 10.0) && !box.containsPoint(15.0, 61, 11) && !box.containsPoint(9.99, 61, 11),
                "an entity point is inside up to the far face of the last cell");
        check(box.inflate(2).contains(8, 58, 8) && !box.inflate(2).contains(7, 58, 8), "inflate grows every side");
        check(box.volume() == 100, "5 x 4 x 5");
        check(box.intersects(ArenaBox.of(new int[] {14, 63, 14}, new int[] {3, 3, 3})), "sharing a corner cell overlaps");
        check(!box.intersects(ArenaBox.of(new int[] {15, 60, 10}, new int[] {3, 3, 3})), "touching faces do not overlap");
        check(!box.intersects(ArenaBox.of(new int[] {10, 64, 10}, new int[] {3, 3, 3})), "above does not overlap");
        // chunks covered: x 10..14 is chunk 0; a box over x 14..17 spans chunks 0 and 1
        var wide = ArenaBox.of(new int[] {14, 0, -2}, new int[] {4, 2, 3});  // x 14..17, z -2..0
        var chunks = wide.chunks();
        check(chunks.length == 4, "2 x 2 chunks: " + chunks.length);
        check(java.util.Arrays.stream(chunks).anyMatch(c -> c == ArenaBox.chunkKey(1, -1)), "chunk (1,-1) is covered");
        check(ArenaBox.chunkKey(1, -1) == ((1L & 0xFFFFFFFFL) | ((-1L & 0xFFFFFFFFL) << 32)), "same packing as ChunkPos.asLong");
        check(ArenaBox.of(new int[] {0, 0, 0}, new int[] {1, 1, 1}).chunks().length == 1, "one cell, one chunk");
        // world height
        ArenaLogic.checkHeight(ArenaBox.of(new int[] {0, -64, 0}, new int[] {1, 384, 1}), -64, 319);
        rejects(() -> ArenaLogic.checkHeight(ArenaBox.of(new int[] {0, -65, 0}, new int[] {1, 2, 1}), -64, 319),
                "out_of_world", "below the world");
        rejects(() -> ArenaLogic.checkHeight(ArenaBox.of(new int[] {0, 300, 0}, new int[] {1, 21, 1}), -64, 319),
                "out_of_world", "above the world");
        rejects(() -> ArenaLogic.checkHeight(ArenaBox.of(new int[] {30_000_000, 0, 0}, new int[] {1, 1, 1}), -64, 319),
                "out_of_world", "past the world border");
    }

    /** A plan file the validator accepts: the duel design, as the plan file the lab sends. */
    static final String VALID_PLAN = PlanJson.toJson(Designs.build("duel"));

    /**
     * What a request does with a plan: the record the runtime keeps of it (markers as plain cells), and what the one
     * validator refuses. The parser's own rules (shape, caps) and the validator's are tested in core.arena.
     */
    private static void plan() {
        var plan = PlanJson.parse(json(PLAN));
        var record = ArenaRecord.of(plan, "vault", "minecraft:overworld", new int[] {100, 70, -20});
        check(record.size()[0] == 8 && record.size()[1] == 6 && record.size()[2] == 8, "size from the plan");
        check(record.teams().keySet().equals(java.util.Set.of("red", "blue")), "two teams");
        check(record.teams().get("red").pads().size() == 2 && record.teams().get("red").entry()[0] == 0, "red pads and entry");
        check(record.mobSpawns().size() == 2 && record.spectator()[1] == 5, "mob spawns and spectator");
        check(record.capacity().teams() == 2 && record.capacity().perTeam() == 10 && record.capacity().mobs() == 15, "capacity");
        check(record.box().contains(107, 75, -13) && record.state().equals("building"), "the box at the origin; building until placed");
        check(Arrays.equals(record.world(record.spectator()), new int[] {104, 75, -16}), "a marker in world coordinates");
        check(plan.totalCells() == 8 * 6 * 8 + 8 * 8 + 1, "cells to place: " + plan.totalCells());
        check(plan.fills().get(1).min().x() == 0 && plan.fills().get(1).max().x() == 7, "from and to are normalised to min and max");

        var bare = ArenaRecord.of(PlanJson.parse(json("{\"schema\":1,\"name\":\"a\",\"size\":[2,2,2],\"fills\":[]}")), "a",
                "minecraft:overworld", new int[] {0, 0, 0});
        check(bare.teams().isEmpty() && bare.mobSpawns().isEmpty() && bare.spectator() == null, "markers optional");

        // a plan file goes through the one validator: the tiny test plan is not sealed, has no light and so on
        rejects(() -> ArenaRequests.filePlan(json(PLAN)), "bad_plan", "an unsound plan file");
        check(ArenaRequests.filePlan(json(VALID_PLAN)).name().equals("duel"), "a sound plan file is accepted");
        rejects(() -> ArenaRequests.filePlan(json("{\"schema\":1,\"name\":\"a\",\"size\":[2,2],\"fills\":[]}")), "bad_plan", "bad shape");
        try {
            ArenaRequests.filePlan(json(PLAN));
        } catch (ArenaFail fail) {
            check(!fail.detail.isEmpty(), "the problems are named: " + fail.detail);
        }
    }

    private static void protection() {
        for (var id : List.of("minecraft:bucket", "minecraft:water_bucket", "minecraft:lava_bucket", "minecraft:powder_snow_bucket",
                "minecraft:pufferfish_bucket", "minecraft:flint_and_steel", "minecraft:fire_charge", "minecraft:bone_meal"))
            check(ArenaLogic.restrictedItem(id), id + " is restricted in an arena");
        for (var id : List.of("minecraft:milk_bucket", "minecraft:stick", "minecraft:iron_sword", "minecraft:bread",
                "minecraft:crossbow", "minecraft:bonemeal_extra", "minecraft:shield"))
            check(!ArenaLogic.restrictedItem(id), id + " is free");
        for (var id : List.of("minecraft:oak_boat", "minecraft:bamboo_raft", "minecraft:minecart", "minecraft:tnt_minecart",
                "minecraft:armor_stand", "minecraft:end_crystal"))
            check(ArenaLogic.entityItem(id), id + " puts an entity in the arena");
        for (var id : List.of("minecraft:stick", "minecraft:boat_part", "minecraft:minecart_rail", "minecraft:crystal"))
            check(!ArenaLogic.entityItem(id), id + " is no entity item");
        check(ArenaLogic.INTERACT_MARGIN >= 4, "an item used near the walls counts as used on the arena");
    }

    private static void derived() {
        check(ArenaLogic.derived("MOB_SUMMONED", "minecraft:vex", "minecraft:evoker"), "a vex from an evoker");
        check(!ArenaLogic.derived("MOB_SUMMONED", "minecraft:vex", "minecraft:zombie"), "a vex only from an evoker");
        check(!ArenaLogic.derived("NATURAL", "minecraft:vex", "minecraft:evoker"), "a natural spawn is never derived");
        check(!ArenaLogic.derived("COMMAND", "minecraft:vex", "minecraft:evoker"), "a command spawn is never derived");
        check(!ArenaLogic.derived("SPAWN_ITEM_USE", "minecraft:vex", "minecraft:evoker"), "a spawn egg is never derived");
        check(ArenaLogic.derived("REINFORCEMENT", "minecraft:zombie", "minecraft:husk"), "zombie reinforcement near a husk");
        check(ArenaLogic.derived("REINFORCEMENT", "minecraft:zombie", "minecraft:frostbite"), "zombie reinforcement near a frostbite");
        check(ArenaLogic.derived("REINFORCEMENT", "minecraft:zombie", "minecraft:zombie"), "zombie reinforcement near a zombie");
        check(!ArenaLogic.derived("REINFORCEMENT", "minecraft:zombie", "minecraft:skeleton"), "reinforcements come from zombies");
        check(ArenaLogic.derived("TRIGGERED", "minecraft:slime", "minecraft:slime"), "a split slime");
        check(ArenaLogic.derived("TRIGGERED", "minecraft:magma_cube", "minecraft:magma_cube"), "a split magma cube");
        check(!ArenaLogic.derived("TRIGGERED", "minecraft:slime", "minecraft:magma_cube"), "slimes split into slimes");
        check(ArenaLogic.derived("EVENT", "minecraft:pillager", "minecraft:ravager"), "a raid joins a wave of raiders");
        check(ArenaLogic.derived("PATROL", "minecraft:pillager", "minecraft:evoker"), "a patrol captain joins");
        check(!ArenaLogic.derived("EVENT", "minecraft:zombie", "minecraft:zombie"), "a siege zombie is no raider");
        check(ArenaLogic.derived("JOCKEY", "minecraft:skeleton", "minecraft:spider"), "a spider's skeleton rider");
        check(ArenaLogic.derived("JOCKEY", "minecraft:chicken", "minecraft:husk"), "a chicken jockey");
        check(ArenaLogic.DERIVED_RANGE >= 16, "the parent is looked for near the child");
        check(ArenaLogic.rule("minecraft:vex") != null && ArenaLogic.rule("minecraft:cow") == null, "rule lookup by child type");
    }

    private static void clock() {
        var clock = new ArenaLogic.WaveClock(List.of(3, 2));
        check(clock.waves() == 2 && clock.nextIn() == 3 && clock.index() == 0, "waiting for wave 0");
        check(clock.tick(0, true).kind() == ArenaLogic.Kind.NONE && clock.nextIn() == 2, "delay ticks down");
        check(clock.tick(0, true).kind() == ArenaLogic.Kind.NONE, "still waiting");
        var spawn = clock.tick(0, true);
        check(spawn.kind() == ArenaLogic.Kind.SPAWN && spawn.wave() == 0, "wave 0 spawns when its delay is up");
        check(clock.tick(5, true).kind() == ArenaLogic.Kind.NONE, "a live mob keeps the wave going");
        check(clock.tick(1, true).kind() == ArenaLogic.Kind.NONE, "even the last one");
        var cleared = clock.tick(0, true);
        check(cleared.kind() == ArenaLogic.Kind.CLEARED && cleared.wave() == 0, "the last death clears the wave");
        check(clock.index() == 1 && clock.nextIn() == 2, "wave 1 waits its own delay from the clear");
        check(clock.tick(0, true).kind() == ArenaLogic.Kind.NONE, "delay 2: one");
        check(clock.tick(0, true).kind() == ArenaLogic.Kind.SPAWN, "delay 2: two, spawn wave 1");
        check(clock.tick(0, true).kind() == ArenaLogic.Kind.CLEARED, "an empty wave is cleared at once");
        var won = clock.tick(0, true);
        check(won.kind() == ArenaLogic.Kind.WON && clock.finished(), "the last wave cleared wins");
        check(clock.tick(3, false).kind() == ArenaLogic.Kind.NONE, "nothing after the end");

        var zero = new ArenaLogic.WaveClock(List.of(0));
        check(zero.tick(0, true).kind() == ArenaLogic.Kind.SPAWN, "delay 0 spawns on the first tick");

        var lost = new ArenaLogic.WaveClock(List.of(5));
        check(lost.tick(0, false).kind() == ArenaLogic.Kind.LOST && lost.finished(), "everyone down while waiting loses");
        var lost2 = new ArenaLogic.WaveClock(List.of(0, 0));
        lost2.tick(0, true);
        check(lost2.tick(4, false).kind() == ArenaLogic.Kind.LOST, "everyone down mid-wave loses");
        check(lost2.tick(0, true).kind() == ArenaLogic.Kind.NONE, "a lost match stays lost");

        var both = new ArenaLogic.WaveClock(List.of(0));
        both.tick(0, true);
        check(both.tick(0, false).kind() == ArenaLogic.Kind.LOST, "the last mob and the last participant dying together is a loss");
        rejects(() -> new ArenaLogic.WaveClock(List.of()), "bad_request", "no waves");
        rejects(() -> new ArenaLogic.WaveClock(List.of(-1)), "bad_request", "negative delay");
        feed();
    }

    /** A wave bigger than the arena's mob cap: the cap comes at once, the rest as wave mobs fall, kinds mixed. */
    private static void feed() {
        var mobs = new java.util.LinkedHashMap<String, Integer>();
        mobs.put("minecraft:vindicator", 10);
        mobs.put("minecraft:witch", 10);
        mobs.put("minecraft:pillager", 10);
        var feed = new ArenaLogic.WaveFeed(mobs, 12);
        check(feed.total() == 30 && feed.pending() == 30, "nothing spawned yet: " + feed.pending());
        var first = feed.take(0);
        check(first.size() == 12 && feed.pending() == 18, "the cap comes at once: " + first.size());
        check(first.subList(0, 6).equals(List.of("minecraft:vindicator", "minecraft:witch", "minecraft:pillager",
                "minecraft:vindicator", "minecraft:witch", "minecraft:pillager")), "kinds take turns: " + first);
        check(feed.take(12).isEmpty() && feed.pending() == 18, "a full arena waits");
        check(feed.take(14).isEmpty(), "derived mobs over the cap hold reinforcements back too");
        check(feed.take(9).size() == 3 && feed.pending() == 15, "three fall, three come");
        var rest = new java.util.ArrayList<String>();
        while (feed.pending() > 0) rest.addAll(feed.take(0));
        check(rest.size() == 15 && feed.take(0).isEmpty(), "every mob of the wave comes once");
        var all = new java.util.ArrayList<>(first);
        all.add("minecraft:vindicator"); all.add("minecraft:witch"); all.add("minecraft:pillager");
        all.addAll(rest);
        for (var type : mobs.keySet())
            check(all.stream().filter(type::equals).count() == 10, type + " comes as often as asked");

        var uneven = new java.util.LinkedHashMap<String, Integer>();
        uneven.put("minecraft:zombie", 3);
        uneven.put("minecraft:skeleton", 1);
        check(new ArenaLogic.WaveFeed(uneven, 12).take(0).equals(List.of("minecraft:zombie", "minecraft:skeleton",
                "minecraft:zombie", "minecraft:zombie")), "a kind that runs out drops out of the turns");
        check(new ArenaLogic.WaveFeed(uneven, 64).take(0).size() == 4, "a wave under the cap comes whole");
        rejects(() -> new ArenaLogic.WaveFeed(uneven, 0), "over_capacity", "an arena without mob room takes no wave");
    }

    private static Map<String, Integer> sides(int red, int blue) {
        var out = new LinkedHashMap<String, Integer>();
        out.put("red", red); out.put("blue", blue);
        return out;
    }

    private static ArenaLogic.Step step(ArenaLogic.Kind kind) { return new ArenaLogic.Step(kind, 0); }

    /** How each game ends: co-op waves, team against team (waves or not), and the kill race. */
    private static void game() {
        check(ArenaLogic.MODES.equals(java.util.Set.of("waves", "teams", "race")), "three games");
        check(!ArenaLogic.sided("waves") && ArenaLogic.sided("teams") && ArenaLogic.sided("race"), "teams and the race start on team pads");
        check(ArenaLogic.pvp("teams") && !ArenaLogic.pvp("waves") && !ArenaLogic.pvp("race"),
                "players hurt each other only team against team");

        var none = sides(0, 0);
        check(ArenaLogic.decide("waves", step(ArenaLogic.Kind.SPAWN), none, none) == null, "co-op: a wave spawning plays on");
        var won = ArenaLogic.decide("waves", step(ArenaLogic.Kind.WON), none, none);
        check(won.won() && won.winner() == null && won.reason() == null, "co-op: the last wave cleared wins");
        var lost = ArenaLogic.decide("waves", step(ArenaLogic.Kind.LOST), none, none);
        check(!lost.won() && lost.reason().equals("participants_down"), "co-op: everyone down loses");

        check(ArenaLogic.decide("teams", null, sides(1, 2), none) == null, "teams, no waves: two sides alive play on");
        var blue = ArenaLogic.decide("teams", null, sides(0, 2), none);
        check(blue.won() && blue.winner().equals("blue"), "the last team standing wins");
        var draw = ArenaLogic.decide("teams", null, sides(0, 0), none);
        check(!draw.won() && draw.reason().equals("draw") && draw.winner() == null, "nobody left is a draw");
        check(ArenaLogic.decide("teams", step(ArenaLogic.Kind.WON), sides(1, 1), none) == null,
                "teams with waves: the waves running out ends nothing while two sides stand");
        check(ArenaLogic.decide("teams", step(ArenaLogic.Kind.CLEARED), sides(3, 1), none) == null, "a wave cleared plays on");
        var mobbed = ArenaLogic.decide("teams", step(ArenaLogic.Kind.LOST), sides(0, 0), none);
        check(!mobbed.won() && mobbed.reason().equals("draw"), "the mobs taking everyone is a draw");
        check(ArenaLogic.decide("teams", step(ArenaLogic.Kind.NONE), sides(0, 1), none).winner().equals("blue"),
                "the mobs can finish a team off");

        check(ArenaLogic.decide("race", step(ArenaLogic.Kind.CLEARED), sides(1, 1), sides(4, 2)) == null, "race: plays on between waves");
        check(ArenaLogic.decide("race", step(ArenaLogic.Kind.NONE), sides(0, 1), sides(4, 2)) == null,
                "race: a team out of fighters does not end it while another kills on");
        var race = ArenaLogic.decide("race", step(ArenaLogic.Kind.WON), sides(1, 1), sides(4, 2));
        check(race.won() && race.winner().equals("red") && race.reason() == null, "race: the most kills when the waves are done");
        var tie = ArenaLogic.decide("race", step(ArenaLogic.Kind.WON), sides(1, 1), sides(3, 3));
        check(!tie.won() && tie.reason().equals("draw"), "race: level kills are a draw");
        var down = ArenaLogic.decide("race", step(ArenaLogic.Kind.LOST), sides(0, 0), sides(1, 5));
        check(down.won() && down.winner().equals("blue") && down.reason().equals("participants_down"),
                "race: everyone down ends it, the kills so far decide");
        rejects(() -> ArenaLogic.decide("duel", null, none, none), "bad_request", "an unknown game");

        check(ArenaLogic.raceWinner(sides(2, 5)).equals("blue"), "the highest tally");
        check(ArenaLogic.raceWinner(sides(0, 0)).isEmpty() && ArenaLogic.raceWinner(sides(2, 2)).isEmpty(), "level is no winner");
        var three = new LinkedHashMap<String, Integer>();
        three.put("red", 4); three.put("blue", 4); three.put("green", 1);
        check(ArenaLogic.raceWinner(three).isEmpty(), "a tie at the top is a draw, whatever is below");
    }

    /** Who killed what: mobs per player and team, and players in a team match. */
    private static void tally() {
        var teamOf = new LinkedHashMap<String, String>();
        teamOf.put("Ann", "red"); teamOf.put("Bob", "blue"); teamOf.put("Cy", "red");
        var tally = new ArenaLogic.Tally(teamOf, List.of("red", "blue"));
        check(tally.byTeam().equals(sides(0, 0)), "every team starts at nothing, in plan order");
        check(tally.mob("Ann") && tally.mob("Ann") && tally.mob("Bob") && tally.mob("Cy"), "participants' mob kills count");
        check(!tally.mob("Zed") && !tally.mob(null), "a kill by anyone else (or no one) is nobody's");
        check(tally.mobs("Ann") == 2 && tally.mobs("Bob") == 1 && tally.mobs("Zed") == 0, "per player");
        check(tally.byTeam().equals(sides(3, 1)), "per team: its players' mob kills");
        check(tally.player("Bob", "Ann"), "Bob took Ann down");
        check(!tally.player("Cy", "Ann") && !tally.player("Ann", "Ann") && !tally.player("Zed", "Ann") && !tally.player(null, "Ann"),
                "a teammate, yourself, an outsider or no one scores nothing");
        check(tally.players("Bob") == 1 && tally.score("Bob") == 2 && tally.score("Ann") == 2, "score: mobs and players");
        check(tally.byTeam().equals(sides(3, 1)), "the race counts mobs only");
        var rows = tally.rows();
        check(rows.get("Ann").get("mobs").equals(2) && rows.get("Bob").get("players").equals(1)
                && rows.get("Cy").get("team").equals("red") && rows.keySet().equals(teamOf.keySet()), "rows for the reports");

        var coop = new LinkedHashMap<String, String>();
        coop.put("Ann", ""); coop.put("MCBot", "");
        var solo = new ArenaLogic.Tally(coop, List.of());
        check(solo.mob("MCBot") && solo.byTeam().isEmpty() && !solo.rows().get("Ann").containsKey("team"), "co-op: no teams");
        check(!solo.player("Ann", "MCBot"), "co-op: no player kills");

        check(ArenaLogic.objectiveName("vault").length() <= 16 && ArenaLogic.objectiveName("vault").startsWith("mcbk_"), "objective name fits");
        check(!ArenaLogic.objectiveName("vault").equals(ArenaLogic.objectiveName("hall")), "one per arena");
        check(ArenaLogic.seriesBoardName("vault").length() <= 16 && ArenaLogic.seriesBoardName("vault").startsWith("mcbs_")
                && !ArenaLogic.seriesBoardName("vault").equals(ArenaLogic.objectiveName("vault")), "the series board is its own objective");

        var holders = new java.util.HashSet<String>();
        for (int i = 0; i < Fit.BOARD_LINES; i++) holders.add(ArenaLogic.boardHolder(i));
        check(holders.size() == Fit.BOARD_LINES, "one holder per board line");
        check(holders.stream().noneMatch(name -> name.startsWith("#")), "a client draws no line whose holder starts with #");
    }

    /** Damage dealt and taken, healing done and downs, per participant. */
    private static void stats() {
        check(ArenaLogic.healthLost(20f, 13f, 0.5f, false) == 6.5f, "a hit costs the health and absorption it took");
        check(ArenaLogic.healthLost(8f, 0f, 0f, true) == 8f, "a killing blow costs what was left");
        check(ArenaLogic.healthLost(8f, 20f, 0f, true) == 8f, "also when dying refilled the health (Carpet's fake player)");
        check(ArenaLogic.healthLost(8f, 20f, 0f, false) == 0f, "a gain is not a loss");
        var teamOf = new LinkedHashMap<String, String>();
        teamOf.put("Ann", "red"); teamOf.put("Cy", "red"); teamOf.put("Bot", "blue");
        var tally = new ArenaLogic.Tally(teamOf, List.of("red", "blue"));
        tally.hurt("Ann", "Bot", false, 7.5);
        check(tally.dealt("Ann") == 7.5 && tally.taken("Bot") == 7.5, "a hit on an enemy: dealt by one, taken by the other");
        tally.hurt("Ann", null, true, 4);
        check(tally.dealt("Ann") == 11.5, "a hit on a wave mob is dealt too");
        tally.hurt("Ann", null, false, 6);
        check(tally.dealt("Ann") == 11.5, "a hit on anything else (a stray cow) is not");
        tally.hurt(null, "Cy", false, 3);
        tally.hurt("Cy", "Cy", false, 2);
        check(tally.taken("Cy") == 5 && tally.dealt("Cy") == 0, "a fall or your own potion is taken, never dealt");
        tally.hurt("Ann", "Cy", false, 1);
        check(tally.dealt("Ann") == 11.5 && tally.taken("Cy") == 6, "a teammate's hit is taken but not dealt");
        tally.hurt("Zed", "Ann", false, 2);
        check(tally.taken("Ann") == 2 && tally.dealt("Zed") == 0, "an outsider's hit is taken by a participant, dealt by nobody");

        tally.healed(null, "Ann", 3);
        check(tally.healing("Ann") == 3, "regeneration and food: the player's own healing");
        tally.healed("Ann", "Ann", 4);
        tally.healed("Ann", "Cy", 6);
        check(tally.healing("Ann") == 13 && tally.healing("Cy") == 0, "a potion on yourself or a teammate is the thrower's healing");
        tally.healed("Bot", "Ann", 5);
        tally.healed("", "Ann", 5);
        tally.healed("Ann", "Zed", 5);
        check(tally.healing("Bot") == 0 && tally.healing("Ann") == 13, "healing an enemy, an outsider's or a non-participant's: nobody's");

        tally.down("Bot"); tally.down("Bot"); tally.down("Zed");
        check(tally.deaths("Bot") == 2 && tally.deaths("Zed") == 0 && tally.deaths("Ann") == 0, "downs per participant");

        var rows = tally.rows();
        check(rows.get("Ann").get("damage_dealt").equals(11.5) && rows.get("Bot").get("damage_taken").equals(7.5)
                && rows.get("Ann").get("healing").equals(13.0) && rows.get("Bot").get("deaths").equals(2), "the rows carry it");
        tally.hurt("Cy", "Bot", false, 1.0 / 3);
        check(tally.rows().get("Cy").get("damage_dealt").equals(0.3), "reported to a tenth");
        var stats = tally.stats();
        check(stats.size() == 3 && stats.get(0).name().equals("Ann") && stats.get(2).team().equals("blue")
                && stats.get(2).deaths() == 2 && stats.get(0).dealt() == 11.5, "stats in participant order");
    }

    private static List<String> texts(List<Line> lines) {
        var out = new ArrayList<String>();
        for (var line : lines) out.add(line.text().strip() + "=" + line.value());
        return out;
    }

    /** The kill board a match with these respawns shows (what ArenaMatch.refreshBoard draws), fitted to the sidebar. */
    private static List<Line> killBoard(String mode, List<String> teams, List<MatchBoard.Player> players, ArenaRespawns.BoardSummary summary,
                                        Map<String, Integer> alliedAlive, Map<String, Integer> alliedKills) {
        return Fit.fit(MatchBoard.sections(mode, teams, players, null, summary == null ? null : summary.toBoard(), alliedAlive, alliedKills),
                Fit.BOARD_LINES);
    }

    private static void misc() {
        check(ArenaLogic.spawnMarker(0, 3) == 0 && ArenaLogic.spawnMarker(4, 3) == 1 && ArenaLogic.spawnMarker(5, 1) == 0,
                "mobs go round the spawn markers in turn");
        var offsets = ArenaLogic.searchOffsets();
        check(offsets.get(0)[0] == 0 && offsets.get(0)[1] == 0 && offsets.get(0)[2] == 0, "the marker itself first");
        check(offsets.size() > 20 && offsets.stream().noneMatch(o -> Math.abs(o[0]) > 2 || Math.abs(o[2]) > 2 || o[1] < 0 || o[1] > 2),
                "a few cells round and above");
        check(ArenaLogic.followRange(ArenaBox.of(new int[] {0, 0, 0}, new int[] {30, 10, 40})) == 67.0, "diagonal 50.99 -> 51, plus 16");
        check(ArenaLogic.followRange(ArenaBox.of(new int[] {0, 0, 0}, new int[] {256, 256, 256})) == 460.0, "big arena");
        check(ArenaLogic.followRange(ArenaBox.of(new int[] {0, 0, 0}, new int[] {1, 1, 1})) == 20.0, "never below 20");

        double[][] where = {{0, 0, 0}, {5, 0, 0}, {2, 0, 0}};
        check(ArenaLogic.nearest(4, 0, 0, where, new boolean[] {true, true, true}) == 1, "the closest participant");
        check(ArenaLogic.nearest(4, 0, 0, where, new boolean[] {true, false, true}) == 2, "a dead one is skipped");
        check(ArenaLogic.nearest(4, 0, 0, where, new boolean[] {false, false, false}) == -1, "nobody to target");

        var teams = ArenaLogic.assignTeams(List.of("red", "blue"), List.of("a", "b", "c", "d", "e"));
        check(teams.get("red").equals(List.of("a", "c", "e")) && teams.get("blue").equals(List.of("b", "d")), "round robin");
        rejects(() -> ArenaLogic.assignTeams(List.of("red"), List.of("a", "b")), "not_enough_teams", "one team is no match");
        rejects(() -> ArenaLogic.assignTeams(List.of("red", "blue"), List.of("a")), "not_enough_participants", "one player is no match");
        var explicit = new LinkedHashMap<String, List<String>>();
        explicit.put("red", List.of("a")); explicit.put("blue", List.of("b", "c"));
        ArenaLogic.checkTeams(explicit, java.util.Set.of("red", "blue"), Map.of("red", 2, "blue", 2), 2);
        rejects(() -> ArenaLogic.checkTeams(explicit, java.util.Set.of("red", "green"), Map.of("red", 2, "green", 2), 2),
                "unknown_team", "a team the arena lacks");
        rejects(() -> ArenaLogic.checkTeams(explicit, java.util.Set.of("red", "blue"), Map.of("red", 2, "blue", 0), 5),
                "not_enough_pads", "a team with no pad");
        rejects(() -> ArenaLogic.checkTeams(explicit, java.util.Set.of("red", "blue"), Map.of("red", 2, "blue", 2), 1),
                "over_capacity", "more than per_team");
        var dup = new LinkedHashMap<String, List<String>>();
        dup.put("red", List.of("a")); dup.put("blue", List.of("a"));
        rejects(() -> ArenaLogic.checkTeams(dup, java.util.Set.of("red", "blue"), Map.of("red", 2, "blue", 2), 2),
                "duplicate_participant", "one player on two teams");
        var lonely = new LinkedHashMap<String, List<String>>();
        lonely.put("red", List.of("a", "b")); lonely.put("blue", List.of());
        rejects(() -> ArenaLogic.checkTeams(lonely, java.util.Set.of("red", "blue"), Map.of("red", 2, "blue", 2), 2),
                "not_enough_teams", "a team with nobody");

        // a waves match puts its players on pads, all one side: each team's pads in plan order
        var padCounts = new LinkedHashMap<String, Integer>();
        padCounts.put("red", 2); padCounts.put("blue", 2);
        check(ArenaLogic.wavePads(padCounts, 3, 8).equals(List.of(new ArenaLogic.Pad("red", 0),
                new ArenaLogic.Pad("red", 1), new ArenaLogic.Pad("blue", 0))), "red's pads, then blue's");
        check(ArenaLogic.wavePads(padCounts, 1, 8).equals(List.of(new ArenaLogic.Pad("red", 0))), "one player, the first pad");
        check(ArenaLogic.wavePads(padCounts, 5, 8).get(4).equals(new ArenaLogic.Pad("red", 0)), "more players than pads share them");
        rejects(() -> ArenaLogic.wavePads(padCounts, 3, 2), "over_capacity", "more players than the arena takes");
        rejects(() -> ArenaLogic.wavePads(padCounts, 0, 8), "no_participants", "nobody to place");

        check(ArenaLogic.teamResult(Map.of("red", 2, "blue", 1)) == null, "two teams alive: play on");
        check(ArenaLogic.teamResult(Map.of("red", 0, "blue", 3)).equals("blue"), "one team left wins");
        check(ArenaLogic.teamResult(Map.of("red", 0, "blue", 0)).isEmpty(), "none left is a draw");
        check(ArenaLogic.teamResult(new LinkedHashMap<>(Map.of("red", 1, "blue", 0, "green", 0))).equals("red"), "three teams, one left");

        check(ArenaLogic.teamName("vault", "red").length() <= 16 && ArenaLogic.teamName("a-very-long-arena", "crimson").length() <= 16,
                "scoreboard team names fit");
        check(!ArenaLogic.teamName("vault", "red").equals(ArenaLogic.teamName("vault", "blue")), "one per team");
        check(!ArenaLogic.teamName("vault", "red").equals(ArenaLogic.teamName("vaulx", "red")), "one per arena");
        check(ArenaLogic.waveTag("vault").equals("mcb_arena:vault"), "the wave tag the spec names");
        check("vault".equals(ArenaLogic.arenaOfTag("mcb_arena:vault")) && ArenaLogic.arenaOfTag("mcb_trial") == null
                && ArenaLogic.arenaOfTag("mcb_arena:") == null, "tag parsing");
        check(ArenaLogic.percent(0, 0) == 100 && ArenaLogic.percent(1, 4) == 25 && ArenaLogic.percent(4, 4) == 100, "progress percent");
        check(ArenaLogic.isOperationName("arena_build") && ArenaLogic.isOperationName("arena_stop")
                && !ArenaLogic.isOperationName("trial") && !ArenaLogic.isOperationName("arena_bogus"), "the ops the runtime owns");
        check(ArenaLogic.isOperationName("arena_spawn") && ArenaLogic.isOperationName("arena_op")
                && ArenaLogic.isOperationName("arena_kit"), "the world's spawn, ops and kits");
        check(ArenaLogic.OPS.size() == 13 && ArenaLogic.isOperationName("arena_lobby") && !ArenaLogic.isOperationName("arena_lobby_view") && ArenaLogic.isOperationName("arena_plan")
                && ArenaLogic.isOperationName("arena_kits"), "thirteen ops, the lobby, the plan and the kit library among them");
    }

    private static void cursor() {
        var plan = PlanJson.parse(json("{\"schema\":1,\"name\":\"c\",\"size\":[3,2,2],\"fills\":["
                + "{\"from\":[0,0,0],\"to\":[2,1,1],\"block\":\"minecraft:air\"},"
                + "{\"from\":[1,0,0],\"to\":[1,0,0],\"block\":\"minecraft:stone\"}]}"));
        var cursor = new ArenaCursor(plan.fills());
        check(cursor.total() == 13 && cursor.placed() == 0 && !cursor.done(), "13 cells to place");
        var seen = new ArrayList<int[]>();
        int n = cursor.next(5, (x, y, z, fill) -> seen.add(new int[] {x, y, z, fill}));
        check(n == 5 && cursor.placed() == 5, "a batch of five");
        check(java.util.Arrays.equals(seen.get(0), new int[] {0, 0, 0, 0}) && java.util.Arrays.equals(seen.get(1), new int[] {1, 0, 0, 0})
                && java.util.Arrays.equals(seen.get(3), new int[] {0, 0, 1, 0}), "x runs fastest, then z");
        n = cursor.next(100, (x, y, z, fill) -> seen.add(new int[] {x, y, z, fill}));
        check(n == 8 && cursor.done() && cursor.placed() == 13, "the rest, no more than are left");
        check(seen.get(6)[1] == 1, "a layer at a time, bottom up");
        check(java.util.Arrays.equals(seen.get(12), new int[] {1, 0, 0, 1}), "the second fill comes after the first, tagged");
        check(cursor.next(5, (x, y, z, fill) -> { throw new AssertionError("nothing left"); }) == 0, "a done cursor yields nothing");
        check(ArenaLogic.percent(cursor.placed(), cursor.total()) == 100, "progress at the end");
        check(new ArenaCursor(List.of()).done() && new ArenaCursor(List.of()).total() == 0, "an empty plan is done");
        var cursor2 = new ArenaCursor(plan.fills());
        int[] counter = {0};
        while (!cursor2.done()) cursor2.next(1, (x, y, z, fill) -> counter[0]++);
        check(counter[0] == 13, "one at a time reaches the same total");
    }

    private static ArenaRecord record(String name, int[] origin, int[] size) {
        var plan = PlanJson.parse(json(PLAN));
        var record = ArenaRecord.of(plan, name, "minecraft:overworld", origin);
        check(record.size()[0] == plan.size().x(), "size from the plan");
        return record;
    }

    private static void registry() throws Exception {
        var dir = Files.createTempDirectory("arena-registry");
        var file = dir.resolve("mcb_arenas.json");
        var registry = ArenaRegistry.load(file);
        check(registry.all().isEmpty(), "a missing file is an empty registry");
        var a = record("a", new int[] {0, 64, 0}, new int[] {8, 6, 8});
        registry.add(a);
        rejects(() -> registry.add(record("a", new int[] {500, 64, 0}, new int[] {8, 6, 8})), "name_exists", "same name twice");
        rejects(() -> registry.add(record("b", new int[] {7, 64, 7}, new int[] {8, 6, 8})), "overlap", "overlapping another arena");
        check(registry.overlapping("minecraft:overworld", ArenaBox.of(new int[] {7, 64, 7}, new int[] {2, 2, 2})).equals("a"), "overlap names it");
        check(registry.overlapping("minecraft:the_nether", ArenaBox.of(new int[] {7, 64, 7}, new int[] {2, 2, 2})) == null,
                "another dimension never overlaps");
        check(registry.overlapping("minecraft:overworld", ArenaBox.of(new int[] {8, 64, 0}, new int[] {2, 2, 2})) == null, "next to it is fine");
        var c = record("c", new int[] {20, 64, 0}, new int[] {8, 6, 8});
        registry.add(c);
        check(registry.at("minecraft:overworld", 3, 66, 3) == a && registry.at("minecraft:overworld", 21, 64, 1) == c, "block lookup");
        check(registry.at("minecraft:overworld", 8, 66, 3) == null && registry.at("minecraft:overworld", 3, 70, 3) == null, "outside every arena");
        check(registry.at("minecraft:the_nether", 3, 66, 3) == null, "dimension matters");
        check(registry.atPoint("minecraft:overworld", 7.99, 69.9, 0.0) == a && registry.atPoint("minecraft:overworld", 8.0, 66, 0.0) == null,
                "point lookup uses the continuous box");
        check(registry.get("c") == c && registry.get("zzz") == null, "by name");
        a.setState("built");
        a.setForced(List.of(1L, 2L));
        registry.save();
        check(Files.exists(file) && !Files.exists(dir.resolve("mcb_arenas.json.tmp")), "saved atomically: no temp left");

        var again = ArenaRegistry.load(file);
        check(again.all().size() == 2, "both arenas survive a restart");
        var back = again.get("a");
        check(back.state().equals("built") && back.origin()[1] == 64 && back.size()[2] == 8, "state, origin and size");
        check(back.forced().equals(List.of(1L, 2L)), "the chunks it held forced");
        check(back.teams().get("red").pads().get(1)[0] == 2 && back.teams().get("blue").entry()[0] == 7, "team markers survive");
        check(back.mobSpawns().size() == 2 && back.spectator()[0] == 4, "mob spawns and spectator survive");
        check(back.capacity().perTeam() == 10, "capacity survives");
        check(back.world(new int[] {1, 1, 6})[0] == 1 && back.world(new int[] {1, 1, 6})[1] == 65 && back.world(new int[] {1, 1, 6})[2] == 6,
                "a marker in world coordinates");
        check(back.box().contains(7, 69, 7) && !back.box().contains(8, 69, 7), "the box from origin and size");
        check(again.at("minecraft:overworld", 3, 66, 3) != null, "protection is rebuilt from the file");
        check(again.remove("a") == back && again.get("a") == null, "remove returns the record");
        again.save();
        check(ArenaRegistry.load(file).all().size() == 1, "the removal persisted");
        check(again.remove("a") == null, "removing twice is a no-op");

        Files.writeString(file, "{not json");
        try { ArenaRegistry.load(file); throw new AssertionError("a corrupt file loaded"); }
        catch (IllegalStateException expected) { check(expected.getMessage().contains("mcb_arenas"), "names the file"); }
        Files.writeString(file, "{\"schema\":9,\"arenas\":[]}");
        try { ArenaRegistry.load(file); throw new AssertionError("a future schema loaded"); }
        catch (IllegalStateException expected) { check(expected.getMessage().contains("schema"), "refuses an unknown schema"); }
    }

    private static void requests() {
        var build = ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"origin\":[100,70,-20]}"));
        check(build.plan().name().equals("duel") && build.name().equals("duel"), "the arena is named for the plan");
        check(build.origin()[0] == 100 && build.origin()[2] == -20 && build.dimension().equals("minecraft:overworld"), "origin, default dimension");
        var named = ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"origin\":[1,2,3],\"name\":\"duel-2\",\"dimension\":\"minecraft:the_nether\"}"));
        check(named.name().equals("duel-2") && named.dimension().equals("minecraft:the_nether"), "name and dimension override");
        var atCell = ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"at\":[7,8,9]}"));
        check(Arrays.equals(atCell.origin(), new int[] {7, 8, 9}), "at is another word for origin");
        rejects(() -> ArenaRequests.parseBuild(json("{\"origin\":[1,2,3]}")), "bad_request", "no plan and no design");
        check(ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + "}")).origin() == null, "a plan file without a cell takes the next free slot");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"origin\":[1,2]}")), "bad_request", "origin arity");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"origin\":[1,2,\"x\"]}")), "bad_request", "origin type");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"origin\":[1,2,3],\"name\":\"No Way\"}")), "bad_request", "bad name");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"origin\":[1,2,3],\"bogus\":1}")), "bad_request", "unknown field");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"origin\":[1,2,3],\"dimension\":\"nether\"}")), "bad_request", "bad dimension");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":{\"schema\":3},\"origin\":[1,2,3]}")), "bad_plan", "a bad plan says so");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":" + PLAN + ",\"origin\":[1,2,3]}")), "bad_plan", "the validator judges every plan file");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"origin\":[1,2,3],\"at\":[1,2,3]}")), "bad_request", "origin and at");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"design\":\"duel\",\"origin\":[1,2,3]}")), "bad_request", "plan and design");
        rejects(() -> ArenaRequests.parseBuild(json("{\"plan\":" + VALID_PLAN + ",\"params\":{},\"origin\":[1,2,3]}")), "bad_request", "params go with a design");
        var envelope = ArenaRequests.parseBuild(json("{\"schema_version\":1,\"run_id\":\"r\",\"episode_id\":\"e\",\"body_id\":\"b\","
                + "\"sequence\":4,\"op\":\"arena_build\",\"request_id\":\"x\",\"plan\":" + VALID_PLAN + ",\"origin\":[0,0,0]}"));
        check(envelope.name().equals("duel"), "the bridge envelope fields are allowed");

        // a design: validated like a plan file, a slot when no cell is given, its parameters, its own refusals
        var design = ArenaRequests.parseBuild(json("{\"design\":\"vault\"}"));
        check(design.name().equals("vault") && design.origin() == null && design.plan().description() != null, "a design builds in the next free slot");
        var placed = ArenaRequests.parseBuild(json("{\"design\":\"hall\",\"params\":{\"pillars_per_row\":2},\"at\":[0,64,0],\"name\":\"h2\"}"));
        check(placed.name().equals("h2") && Arrays.equals(placed.origin(), new int[] {0, 64, 0}), "a design at a cell, under another name");
        check(placed.plan().fills().size() != ArenaRequests.parseBuild(json("{\"design\":\"hall\"}")).plan().fills().size(), "params change the plan");
        var pit = ArenaRequests.designPlan(ArenaRequests.parsePlan(json("{\"design\":\"custom\",\"params\":{\"name\":\"pit\",\"description\":\"Mine\"}}")));
        check(pit.name().equals("pit") && pit.description().equals("Mine"), "a custom arena keeps its own name and description");
        check(ArenaRequests.parseBuild(json("{\"design\":\"custom\",\"params\":{\"name\":\"pit\"}}")).name().equals("pit"), "a custom arena is built under its own name");
        rejects(() -> ArenaRequests.parseBuild(json("{\"design\":\"custom\",\"params\":{\"name\":\"duel\"}}")), "bad_params", "a custom arena may not take a built-in name");
        for (String name : Designs.NAMES) check(ArenaRequests.parseBuild(json("{\"design\":\"" + name + "\"}")).plan().name().equals(name), name + " builds");
        rejects(() -> ArenaRequests.parseBuild(json("{\"design\":\"castle\"}")), "unknown_design", "an unknown design");
        rejects(() -> ArenaRequests.parseBuild(json("{\"design\":\"vault\",\"params\":{\"moat\":1}}")), "bad_params", "an unknown parameter");
        rejects(() -> ArenaRequests.parseBuild(json("{\"design\":\"vault\",\"params\":[1]}")), "bad_request", "params is an object");
        rejects(() -> ArenaRequests.parseBuild(json("{\"design\":7}")), "bad_request", "design is text");
        var ask = ArenaRequests.parsePlan(json("{\"design\":\"duel\",\"params\":{\"central_dais\":false}}"));
        check(ask.design().equals("duel") && ask.params().get("central_dais").getAsBoolean() == false, "arena_plan's request");
        check(ArenaRequests.parsePlan(json("{\"design\":\"duel\"}")).params() == null, "params optional");
        rejects(() -> ArenaRequests.parsePlan(json("{\"design\":\"duel\",\"at\":[1,2,3]}")), "bad_request", "arena_plan takes no cell");
        rejects(() -> ArenaRequests.parsePlan(json("{}")), "bad_request", "arena_plan needs a design");

        check(ArenaRequests.parseName(json("{\"name\":\"vault\"}")).equals("vault"), "a name");
        rejects(() -> ArenaRequests.parseName(json("{}")), "bad_request", "name missing");
        rejects(() -> ArenaRequests.parseName(json("{\"name\":\"a b\"}")), "bad_request", "name chars");
        rejects(() -> ArenaRequests.parseName(json("{\"name\":\"a\",\"x\":1}")), "bad_request", "name takes nothing else");
        check(!ArenaRequests.parseRemove(json("{\"name\":\"a\"}")).restore() && ArenaRequests.parseRemove(json("{\"name\":\"a\",\"restore\":true}")).restore(),
                "restore is optional");
        rejects(() -> ArenaRequests.parseRemove(json("{\"name\":\"a\",\"restore\":\"yes\"}")), "bad_request", "restore is a flag");

        var waves = ArenaRequests.parseStart(json("{\"name\":\"vault\",\"mode\":\"waves\",\"waves\":["
                + "{\"mobs\":{\"minecraft:ravager\":5,\"minecraft:pillager\":3},\"delay_ticks\":100},{\"mobs\":{\"minecraft:witch\":1}}],"
                + "\"participants\":[\"Alice\",\"Bot_1\"]}"));
        check(waves.mode().equals("waves") && waves.waves().size() == 2, "two waves");
        check(waves.waves().get(0).delayTicks() == 100 && waves.waves().get(1).delayTicks() == 0, "delay defaults to none");
        check(waves.waves().get(0).mobs().keySet().iterator().next().equals("minecraft:ravager"), "mob order is kept");
        check(waves.waves().get(0).mobs().equals(java.util.Map.of("minecraft:ravager", 5, "minecraft:pillager", 3)), "mobs in a wave");
        check(waves.waves().get(0).mobCap() == null, "no mob_cap: the arena's capacity holds");
        var horde = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":["
                + "{\"mobs\":{\"minecraft:zombie\":64,\"minecraft:husk\":36},\"mob_cap\":100}]}"));
        check(horde.waves().get(0).mobCap() == 100, "a wave's mob_cap");
        check(WaveSpec.MAX_MOB_CAP == 128, "the most a wave may hold at once");
        check(ArenaLogic.PROTOCOL >= 12, "protocol 12: the series is {id, match, of}, the mod's");
        for (String cap : List.of("0", "129", "true", "\"50\"", "1.5"))
            rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":["
                    + "{\"mobs\":{\"minecraft:zombie\":1},\"mob_cap\":" + cap + "}]}")), "bad_request", "mob_cap " + cap);
        var fed = new ArenaLogic.WaveFeed(java.util.Map.of("minecraft:zombie", 40), 30);
        check(fed.take(0).size() == 30 && fed.pending() == 10, "a horde's cap comes at once, the rest as mobs fall");
        check(waves.participants().equals(List.of("Alice", "Bot_1")) && waves.teams() == null, "participants by name");
        var open = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}]}"));
        check(open.participants() == null, "no participants: everyone inside at the start");
        var teams = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\",\"participants\":[\"a\",\"b\"]}"));
        check(teams.mode().equals("teams") && teams.waves().isEmpty(), "teams mode takes no waves");
        var mapped = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\",\"teams\":{\"red\":[\"a\"],\"blue\":[\"b\"]}}"));
        check(mapped.teams().get("red").equals(List.of("a")) && mapped.participants().equals(List.of("a", "b")), "explicit teams");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\",\"teams\":{\"red\":[\"a\"]},\"participants\":[\"a\"]}")),
                "bad_request", "teams and participants together");
        var mobbed = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"teams\":{\"red\":[\"a\"],\"blue\":[\"b\"]}}"));
        check(mobbed.waves().size() == 1 && mobbed.teams().size() == 2, "team against team, with mob waves too");
        check(mobbed.exit() == null, "no exit: participants stay where the match ends");
        var race = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"race\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":2}}],"
                + "\"participants\":[\"a\",\"b\"],\"exit\":[0,101,-3]}"));
        check(race.mode().equals("race") && race.participants().size() == 2, "a kill race, teams dealt out");
        check(race.exit()[0] == 0 && race.exit()[1] == 101 && race.exit()[2] == -3, "the exit cell");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"race\",\"participants\":[\"a\",\"b\"]}")),
                "bad_request", "a race needs waves to race on");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"race\",\"waves\":[]}")), "bad_request", "empty race waves");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"exit\":[1,2]}")), "bad_request", "exit arity");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"teams\":{\"red\":[\"a\"],\"blue\":[\"b\"]}}")), "bad_request", "co-op has no teams");

        var spawn = ArenaRequests.parseSpawn(json("{\"position\":[0,102,-1]}"));
        check(spawn[0] == 0 && spawn[1] == 102 && spawn[2] == -1, "the world spawn cell");
        rejects(() -> ArenaRequests.parseSpawn(json("{}")), "bad_request", "spawn needs a position");
        rejects(() -> ArenaRequests.parseSpawn(json("{\"position\":[0,1,2],\"radius\":3}")), "bad_request", "spawn takes a position only");

        var op = ArenaRequests.parseOp(json("{\"player\":\"Ann_2\",\"operator\":true}"));
        check(op.player().equals("Ann_2") && op.op(), "op a player");
        check(!ArenaRequests.parseOp(json("{\"player\":\"Ann\",\"operator\":false}")).op(), "or take it away");
        rejects(() -> ArenaRequests.parseOp(json("{\"player\":\"no way\",\"operator\":true}")), "bad_request", "op: a player name");
        rejects(() -> ArenaRequests.parseOp(json("{\"player\":\"Ann\"}")), "bad_request", "op: say which");
        rejects(() -> ArenaRequests.parseOp(json("{\"player\":\"Ann\",\"operator\":\"yes\"}")), "bad_request", "op: a flag");

        var kit = ArenaRequests.parseKit(json("{\"players\":[\"Ann\",\"Bob\"],\"kit\":{\"give\":[{\"item\":\"minecraft:iron_sword\","
                + "\"count\":1}],\"clear_inventory\":true,\"heal\":true,\"wear\":true}}"));
        check(kit.players().equals(List.of("Ann", "Bob")) && kit.kit().getAsJsonArray("give").size() == 1, "a kit for two");
        rejects(() -> ArenaRequests.parseKit(json("{\"players\":[\"Ann\"],\"kit\":{\"summon\":[]}}")), "bad_request",
                "a kit gives, heals, clears and dresses; nothing else");
        rejects(() -> ArenaRequests.parseKit(json("{\"players\":[],\"kit\":{}}")), "bad_request", "a kit for nobody");
        rejects(() -> ArenaRequests.parseKit(json("{\"players\":[\"Ann\"]}")), "bad_request", "no kit");
        var parsed = TrialLogic.parse(kit.kit());
        check(parsed.give().size() == 1 && parsed.heal() && parsed.wear() && parsed.clearInventory(), "the kit reads as a trial's");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\"}")), "bad_request", "waves need waves");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[]}")), "bad_request", "empty waves");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"duel\"}")), "bad_request", "unknown mode");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\"}")), "bad_request", "no mode");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{}}]}")), "bad_request", "an empty wave");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"zombie\":1}}]}")), "bad_request", "mob id");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":0}}]}")), "bad_request", "count 0");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":999}}]}")), "bad_request", "count cap");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1},\"delay_ticks\":-1}]}")),
                "bad_request", "negative delay");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1},\"delay_ticks\":999999}]}")),
                "bad_request", "delay cap");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:ender_dragon\":1}}]}")),
                "not_allowed", "no dragon");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1},\"extra\":1}]}")),
                "bad_request", "wave fields");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],\"participants\":[\"a b\"]}")),
                "bad_request", "player name chars");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],\"participants\":[]}")),
                "bad_request", "empty participants");
        var series = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\",\"teams\":{\"red\":[\"a\"],\"blue\":[\"b\"]},"
                + "\"series\":{\"id\":\"20261220T101500Z\",\"match\":2,\"of\":5}}"));
        check(series.series().equals(new ArenaRequests.Series("20261220T101500Z", 2, 5)) && mapped.series() == null,
                "a match of a series, or none");
        check(!series.keepInventory(), "keep_inventory defaults to false");
        check(ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\",\"teams\":{\"red\":[\"a\"]},\"keep_inventory\":true}")).keepInventory(),
                "keep_inventory true");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\",\"teams\":{\"red\":[\"a\"]},\"keep_inventory\":\"yes\"}")),
                "bad_request", "keep_inventory must be boolean");
        for (var bad : List.of("{\"id\":\"s\",\"match\":0,\"of\":5}", "{\"id\":\"s\",\"match\":6,\"of\":5}", "{\"id\":\"s\",\"match\":1}",
                "{\"id\":\"s\",\"match\":1,\"of\":2,\"x\":1}", "{\"match\":1,\"of\":2}", "{\"id\":\"\",\"match\":1,\"of\":2}",
                "{\"id\":\"a b\",\"match\":1,\"of\":2}", "{\"id\":\"" + "s".repeat(65) + "\",\"match\":1,\"of\":2}", "{\"id\":7,\"match\":1,\"of\":2}",
                "{\"id\":\"s\",\"match\":1,\"of\":1001}", "3"))
            rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\",\"teams\":{\"red\":[\"a\"]},\"series\":" + bad + "}")),
                    "bad_request", "series " + bad);
        check(ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\",\"teams\":{\"red\":[\"a\"]},\"series\":{\"id\":\"A_b.c:1-2\",\"match\":1,\"of\":1000}}"))
                .series().of() == 1000, "an id of letters, digits and _ . : -; up to 1000 matches");

        check(!ArenaLogic.isOperationName("arena_board") && !ArenaLogic.isOperationName("arena_recap"),
                "no board ops: the lobby's board and the series' standings are the mod's own");

        var many = new StringBuilder("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[");
        for (int i = 0; i < 51; i++) many.append(i == 0 ? "" : ",").append("{\"mobs\":{\"minecraft:zombie\":1}}");
        rejects(() -> ArenaRequests.parseStart(json(many + "]}")), "bad_request", "wave count cap");

        // protocol 6: allied mob groups in arena_start (teams mode)
        check(ArenaLogic.PROTOCOL >= 6, "protocol 6 or later carries allied mobs");
        check(mapped.respawns().mode() == ArenaRespawns.Mode.ELIMINATION
                && mapped.respawns().count() == 0
                && mapped.respawns().delayTicks() == ArenaRespawns.DEFAULT_DELAY_TICKS,
                "respawns default to elimination with 0 extra respawns");
        var perPlayer = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},"
                + "\"respawn_mode\":\"player\",\"respawn_count\":2,\"respawn_delay_ticks\":40}"));
        check(perPlayer.respawns().mode() == ArenaRespawns.Mode.PLAYER
                && perPlayer.respawns().count() == 2
                && perPlayer.respawns().delayTicks() == 40, "player respawn config");
        var teamPool = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},"
                + "\"respawn_mode\":\"team\",\"respawn_count\":3}"));
        check(teamPool.respawns().mode() == ArenaRespawns.Mode.TEAM
                && teamPool.respawns().count() == 3
                && teamPool.respawns().delayTicks() == ArenaRespawns.DEFAULT_DELAY_TICKS, "team respawn config");
        var normalized = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},"
                + "\"respawn_mode\":\"team\",\"respawn_count\":0}"));
        check(normalized.respawns().mode() == ArenaRespawns.Mode.ELIMINATION && normalized.respawns().count() == 0,
                "zero respawn_count normalizes to elimination");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},\"respawn_mode\":\"bogus\",\"respawn_count\":1}")),
                "bad_request", "unknown respawn_mode");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},\"respawn_mode\":\"elimination\",\"respawn_count\":1}")),
                "bad_request", "elimination cannot have extra respawns");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},\"respawn_mode\":\"player\"}")),
                "bad_request", "player mode requires respawn_count");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},\"respawn_mode\":\"team\",\"respawn_count\":-1}")),
                "bad_request", "negative respawn_count");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},\"respawn_mode\":\"team\",\"respawn_count\":100}")),
                "bad_request", "over-max respawn_count");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},\"respawn_mode\":\"team\",\"respawn_count\":1,\"respawn_delay_ticks\":-1}")),
                "bad_request", "negative respawn_delay_ticks");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\","
                + "\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],\"respawn_mode\":\"player\",\"respawn_count\":1}")),
                "bad_request", "respawns belong to teams mode");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"race\","
                + "\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},"
                + "\"respawn_mode\":\"team\",\"respawn_count\":1}")),
                "bad_request", "race does not accept PvP respawns");
    }

    private static Map<String, List<String>> duelTeams(List<String> red, List<String> blue) {
        var map = new LinkedHashMap<String, List<String>>();
        map.put("red", red);
        map.put("blue", blue);
        return map;
    }

    private static void respawns() {
        // Config validation & normalization
        var elimCfg = ArenaRespawns.Config.of(ArenaRespawns.Mode.ELIMINATION, 0, 60);
        check(!elimCfg.enabled() && elimCfg.mode() == ArenaRespawns.Mode.ELIMINATION && elimCfg.count() == 0, "elimination config");
        var normCfg = ArenaRespawns.Config.of(ArenaRespawns.Mode.PLAYER, 0, 40);
        check(!normCfg.enabled() && normCfg.mode() == ArenaRespawns.Mode.ELIMINATION && normCfg.count() == 0 && normCfg.delayTicks() == 40,
                "0 respawns normalizes to elimination");
        rejects(() -> ArenaRespawns.Config.of(ArenaRespawns.Mode.ELIMINATION, 2, 60), "bad_request", "elimination with >0 respawns");
        rejects(() -> ArenaRespawns.Config.of(ArenaRespawns.Mode.TEAM, -1, 60), "bad_request", "negative count");
        rejects(() -> ArenaRespawns.Config.of(ArenaRespawns.Mode.TEAM, 1, -1), "bad_request", "negative delay");

        // 1) Elimination mode: death eliminates immediately; simultaneous wipe is draw
        var elim = new ArenaRespawns(ArenaRespawns.Config.ELIMINATION, duelTeams(List.of("Ann"), List.of("Bob")), java.util.Set.of());
        var d1 = elim.onDeath("Ann", 10, "Bob");
        check(!d1.reserved() && d1.state() == ArenaRespawns.ParticipantState.ELIMINATED && d1.respawnsLeft() == 0, "elimination death");
        check(elim.activeByTeam(Map.of("Ann", false, "Bob", true)).equals(sides(0, 1)), "red out, blue alive");
        check(ArenaLogic.decide("teams", null, elim.activeByTeam(Map.of("Ann", false, "Bob", true)), sides(0, 0)).winner().equals("blue"),
                "blue wins on elimination");
        var d2 = elim.onDeath("Bob", 10, "Ann");
        check(!d2.reserved() && elim.activeByTeam(Map.of("Ann", false, "Bob", false)).equals(sides(0, 0)), "simultaneous wipe in elimination");
        check(ArenaLogic.decide("teams", null, elim.activeByTeam(Map.of("Ann", false, "Bob", false)), sides(0, 0)).reason().equals("draw"),
                "simultaneous wipe draws");

        // 2) Per-participant respawns: identical for human and bot, countdown, re-entry, no double-spend
        var perPlayer = new ArenaRespawns(ArenaRespawns.Config.of(ArenaRespawns.Mode.PLAYER, 1, 60),
                duelTeams(List.of("Ann"), List.of("MCBot")), java.util.Set.of("MCBot"));
        var rAnn = perPlayer.onDeath("Ann", 20, "MCBot");
        check(rAnn.reserved() && rAnn.reservationId() == 1 && rAnn.returnAtTick() == 80 && rAnn.respawnsLeft() == 0, "Ann reserves personal respawn");
        // duplicate death call while already returning must not double-spend or create another reservation
        var dup = perPlayer.onDeath("Ann", 20, "MCBot");
        check(!dup.reserved() && dup.ignored(), "duplicate death while returning is ignored");
        // Red has 0 alive, 1 returning -> NOT eliminated!
        check(perPlayer.activeByTeam(Map.of("Ann", false, "MCBot", true)).equals(sides(1, 1)), "returning participant keeps team active");
        check(ArenaLogic.decide("teams", null, perPlayer.activeByTeam(Map.of("Ann", false, "MCBot", true)), sides(0, 0)) == null,
                "match plays on while Ann returns");
        check(perPlayer.ticksRemaining("Ann", 40) == 40 && perPlayer.secondsRemaining("Ann", 40) == 2, "countdown ticks and seconds");
        check(perPlayer.dueToReturn(79, Map.of("Ann", true, "MCBot", true)).isEmpty(), "not due before returnAtTick");
        check(perPlayer.dueToReturn(80, Map.of("Ann", false, "MCBot", true)).isEmpty(), "waits while still on death screen");
        check(perPlayer.dueToReturn(80, Map.of("Ann", true, "MCBot", true)).equals(List.of("Ann")), "due once countdown up and alive");
        var ret = perPlayer.completeReturn("Ann", 80, new int[] {1, 65, 1});
        check(ret != null && ret.reservationId() == 1 && perPlayer.state("Ann") == ArenaRespawns.ParticipantState.ALIVE
                && perPlayer.respawnsUsed("Ann") == 1 && perPlayer.respawnsLeft("Ann") == 0, "Ann returned to alive");
        // Second death: no respawns left -> eliminated
        var annOut = perPlayer.onDeath("Ann", 120, "MCBot");
        check(!annOut.reserved() && annOut.state() == ArenaRespawns.ParticipantState.ELIMINATED, "second death eliminates Ann");
        // Bot dies on same tick: bot still has its own 1 respawn -> Blue wins because Red has 0 alive & 0 returning while Blue has 1 returning!
        var rBot = perPlayer.onDeath("MCBot", 120, "Ann");
        check(rBot.reserved() && perPlayer.activeByTeam(Map.of("Ann", false, "MCBot", false)).equals(sides(0, 1)),
                "bot returning vs eliminated red");
        check(ArenaLogic.decide("teams", null, perPlayer.activeByTeam(Map.of("Ann", false, "MCBot", false)), sides(0, 0)).winner().equals("blue"),
                "blue wins with pending return when red is fully eliminated");

        // 3) Team-pool respawns: human and bot on same team die on same tick with 1 pooled respawn left -> ONLY ONE gets it
        var pool = new ArenaRespawns(ArenaRespawns.Config.of(ArenaRespawns.Mode.TEAM, 1, 60),
                duelTeams(List.of("Ann", "MCBot"), List.of("Bob", "MCBot2")), java.util.Set.of("MCBot", "MCBot2"));
        var first = pool.onDeath("Ann", 50, "Bob");
        var second = pool.onDeath("MCBot", 50, "MCBot2");
        check(first.reserved() && !second.reserved(), "only one of simultaneous deaths gets the single team respawn");
        check(pool.state("Ann") == ArenaRespawns.ParticipantState.RETURNING
                && pool.state("MCBot") == ArenaRespawns.ParticipantState.ELIMINATED, "Ann returns, MCBot eliminated");
        check(pool.teamRespawnsLeft("red") == 0 && pool.teamRespawnsLeft("blue") == 1, "red pool spent atomically, blue untouched");
        check(pool.activeByTeam(Map.of("Ann", false, "MCBot", false, "Bob", true, "MCBot2", true)).equals(sides(1, 2)),
                "red still has 1 returning");
        // Simultaneous wipe where BOTH sides still have a returning member plays on
        var blue1 = pool.onDeath("Bob", 60, "Ann");
        var blue2 = pool.onDeath("MCBot2", 60, "Ann");
        check(blue1.reserved() && !blue2.reserved(), "blue pool also reserves exactly once");
        check(pool.activeByTeam(Map.of("Ann", false, "MCBot", false, "Bob", false, "MCBot2", false)).equals(sides(1, 1)),
                "both sides have 1 returning -> plays on");

        // 4) Disconnects and forfeits without indefinite waits
        var disc = new ArenaRespawns(ArenaRespawns.Config.of(ArenaRespawns.Mode.TEAM, 1, 40),
                duelTeams(List.of("Ann", "MCBot"), List.of("Bob")), java.util.Set.of("MCBot"), 100);
        // Alive human disconnects -> forfeited immediately without spending team pool
        var discAlive = disc.onDisconnect("Ann", 10);
        check(discAlive != null && disc.state("Ann") == ArenaRespawns.ParticipantState.FORFEITED
                && disc.teamRespawnsLeft("red") == 1, "alive disconnect forfeits without spending pool");
        // Bot dies -> Carpet disconnects fake player while returning (must NOT forfeit immediately!)
        var botDied = disc.onDeath("MCBot", 20, "Bob");
        check(botDied.reserved() && disc.state("MCBot") == ArenaRespawns.ParticipantState.RETURNING, "bot reserves team respawn");
        check(disc.tickDisconnects(30, Map.of("MCBot", false, "Bob", true)).isEmpty(),
                "returning fake player offline during Carpet respawn is given grace");
        // Bot fails to come back before returnAtTick (60) + grace (100) = 160 -> cancelled cleanly
        var expired = disc.tickDisconnects(160, Map.of("MCBot", false, "Bob", true));
        check(expired.size() == 1 && expired.get(0).player().equals("MCBot") && expired.get(0).reason().equals("respawn_timeout"),
                "stale returning bot times out cleanly without indefinite wait");
        check(disc.state("MCBot") == ArenaRespawns.ParticipantState.FORFEITED, "timed out bot forfeited");
        check(disc.activeByTeam(Map.of("Ann", false, "MCBot", false, "Bob", true)).equals(sides(0, 1)), "red now eliminated");

        // Returning human disconnects -> cancelled immediately (no wait)
        var discHuman = new ArenaRespawns(ArenaRespawns.Config.of(ArenaRespawns.Mode.PLAYER, 1, 60),
                duelTeams(List.of("Ann"), List.of("Bob")), java.util.Set.of(), 100);
        discHuman.onDeath("Ann", 10, "Bob");
        var cancelled = discHuman.tickDisconnects(15, Map.of("Ann", false, "Bob", true));
        check(cancelled.size() == 1 && cancelled.get(0).player().equals("Ann") && cancelled.get(0).reason().equals("disconnected"),
                "returning human disconnecting cancels immediately");
        check(discHuman.state("Ann") == ArenaRespawns.ParticipantState.FORFEITED, "disconnected returning human forfeited");
        check(ArenaLogic.decide("teams", null, discHuman.activeByTeam(Map.of("Ann", false, "Bob", true)), sides(0, 0)).winner().equals("blue"),
                "blue wins immediately when returning Ann disconnects");

        // Explicit forfeit during pending return
        var forf = new ArenaRespawns(ArenaRespawns.Config.of(ArenaRespawns.Mode.PLAYER, 2, 60),
                duelTeams(List.of("Ann"), List.of("Bob")), java.util.Set.of());
        forf.onDeath("Ann", 10, "Bob");
        var fe = forf.forfeit("Ann", 20, "forfeited");
        check(fe != null && forf.state("Ann") == ArenaRespawns.ParticipantState.FORFEITED, "explicit forfeit cancels pending return");

        // 5) Board formatting with alive / returning / remaining counts
        var boardPool = new ArenaRespawns(ArenaRespawns.Config.of(ArenaRespawns.Mode.TEAM, 1, 60),
                duelTeams(List.of("Ann", "MCBot"), List.of("Bob", "MCBot2")), java.util.Set.of("MCBot", "MCBot2"));
        boardPool.onDeath("Ann", 50, "Bob");
        boardPool.onDeath("MCBot", 50, "Bob");
        boardPool.onDeath("MCBot2", 55, "Ann");
        var summary = boardPool.boardSummary(Map.of("Ann", false, "MCBot", false, "Bob", true, "MCBot2", false), 70);
        var boardLines = killBoard("teams", List.of("red", "blue"), List.of(
                new MatchBoard.Player("Ann", "red", 1, false, true, 0, 2),
                new MatchBoard.Player("MCBot", "red", 0, false, false, 0, 0),
                new MatchBoard.Player("Bob", "blue", 2, true, false, 0, 0),
                new MatchBoard.Player("MCBot2", "blue", 0, false, true, 0, 3)), summary, null, null);
        var rendered = texts(boardLines);
        check(rendered.get(0).equals("Red · 0 alive · 1 returning · 0 respawns left=1"), "red header shows alive, returning, respawns left: " + rendered);
        check(boardLines.get(1).color().equals("yellow") && !boardLines.get(1).struck() && rendered.get(1).contains("Ann") && rendered.get(1).contains("2s"),
                "returning player highlighted in yellow with countdown: " + rendered.get(1));
        check(boardLines.get(2).struck() && boardLines.get(2).color().equals("dark_gray"), "eliminated player struck through");
        check(rendered.get(3).equals("Blue · 1 alive · 1 returning · 0 respawns left=2"),
                "blue header matches alive/returning/respawns format: " + rendered.get(3));

        // 6) Pad selection and status/event recording
        check(ArenaRespawns.choosePadIndex(0, 3, 0) == 0 && ArenaRespawns.choosePadIndex(0, 3, 1) == 1
                && ArenaRespawns.choosePadIndex(2, 3, 2) == 1 && ArenaRespawns.choosePadIndex(0, 0, 1) == 0,
                "pad selection wraps cleanly");
        check(pool.events().size() >= 4, "deaths and reservations recorded in events: " + pool.events().size());
        var snap = pool.statusSnapshot(Map.of("Ann", false, "MCBot", false, "Bob", true, "MCBot2", false), 70);
        check(snap.get("mode").equals("team") && snap.get("count").equals(1), "status snapshot exposes respawn config");
        check(pool.returningByTeam().equals(sides(1, 1)) && pool.respawnsLeftByTeam().equals(sides(0, 0)),
                "returning and remaining maps per team");
        check(pool.anyReturning() && pool.padSlot("MCBot") == 1 && pool.padSlot("Unknown") == 0, "returning flag and pad slots");

        // the winner sent to the exit when the match ends is out of the arena, not eliminated
        var ended = new ArenaRespawns(ArenaRespawns.Config.ELIMINATION, duelTeams(List.of("Ann"), List.of("Bob")), java.util.Set.of(), 40);
        ended.onDeath("Ann", 50, "Bob");
        var endedTeams = (java.util.Map<?, ?>) ended.statusSnapshot(Map.of("Ann", false, "Bob", false), 70).get("teams");
        check(((java.util.Map<?, ?>) endedTeams.get("red")).get("eliminated").equals(1), "the dead player is eliminated: " + endedTeams);
        check(((java.util.Map<?, ?>) endedTeams.get("blue")).get("eliminated").equals(0)
                && ((java.util.Map<?, ?>) endedTeams.get("blue")).get("alive").equals(0), "the winner who left is not: " + endedTeams);

        // 7) Countdown polling, death-screen timeout, player-mode board, coop helper, edge cases
        rejects(() -> ArenaRespawns.Mode.parse(null), "bad_request", "null mode");
        rejects(() -> ArenaRespawns.Config.of(null, 0, 60), "bad_request", "null config mode");
        rejects(() -> ArenaRespawns.Config.of(ArenaRespawns.Mode.TEAM, 100, 60), "bad_request", "over max respawns");
        rejects(() -> ArenaRespawns.Config.of(ArenaRespawns.Mode.TEAM, 1, 1201), "bad_request", "over max delay");
        rejects(() -> new ArenaRespawns(ArenaRespawns.Config.ELIMINATION, duelTeams(List.of("Ann"), List.of("Bob")), java.util.Set.of(), -1),
                "bad_request", "negative grace ticks");

        var countdown = new ArenaRespawns(ArenaRespawns.Config.of(ArenaRespawns.Mode.PLAYER, 2, 60),
                duelTeams(List.of("Ann"), List.of("Bob")), java.util.Set.of(), 40);
        countdown.onDeath("Ann", 0, "Bob");
        check(countdown.pollCountdownSecond("Ann", 0) == 3 && countdown.pollCountdownSecond("Ann", 5) == -1
                && countdown.pollCountdownSecond("Ann", 20) == 2 && countdown.pollCountdownSecond("Ann", 40) == 1
                && countdown.pollCountdownSecond("Ann", 60) == -1, "countdown announcements fire once per second");
        // Human stays online on death screen past returnAtTick (60) + grace (40) = 100 -> respawn_timeout
        var stalled = countdown.tickDisconnects(100, Map.of("Ann", true, "Bob", true), Map.of("Ann", false, "Bob", true));
        check(stalled.size() == 1 && stalled.get(0).reason().equals("respawn_timeout") && stalled.get(0).hadPendingReturn(),
                "human stuck on death screen times out cleanly");
        check(countdown.completeReturn("Ann", 105, new int[] {0, 64, 0}) == null, "cannot complete cancelled return");
        check(countdown.onDisconnect("Ann", 105) == null && countdown.forfeit("Ann", 105, "quit") == null,
                "already forfeited participant returns null");
        // Player-mode board lines show per-player remaining respawns and (returning) when 0s left
        var pSummary = countdown.boardSummary(Map.of("Ann", false, "Bob", true), 105);
        var pLines = killBoard("teams", List.of("red", "blue"), List.of(
                new MatchBoard.Player("Ann", "red", 0, false, true, 1, 0),
                new MatchBoard.Player("Bob", "blue", 1, true, false, 2, 0)), pSummary, null, null);
        var pTexts = texts(pLines);
        check(pTexts.get(1).contains("Ann (returning)") && pTexts.get(3).contains("Bob · 2 left"),
                "player mode shows remaining respawns and returning label: " + pTexts);
        // Alive disconnect via tickDisconnects
        var aliveDisc = new ArenaRespawns(ArenaRespawns.Config.ELIMINATION, duelTeams(List.of("Ann"), List.of("Bob")), java.util.Set.of());
        var leftAlive = aliveDisc.tickDisconnects(10, Map.of("Ann", false, "Bob", true), Map.of("Ann", false, "Bob", true));
        check(leftAlive.size() == 1 && !leftAlive.get(0).hadPendingReturn() && aliveDisc.state("Ann") == ArenaRespawns.ParticipantState.FORFEITED,
                "alive disconnect detected on tick");
        // Coop helper
        var coopTracker = ArenaRespawns.coop(List.of("Ann", "MCBot"), java.util.Set.of("MCBot"));
        check(!coopTracker.config().enabled() && coopTracker.state("Ann") == ArenaRespawns.ParticipantState.ALIVE
                && !coopTracker.onDeath("Ann", 5, null).reserved(), "coop tracker runs elimination");
    }

    private static void lobbyStations() {
        // the full station checks live in ArenaLobbyMenuTest; here, each station's two cells map back to it
        check(ArenaLobbyStations.STATIONS.size() == 6, "6 lobby stations defined");
        int[] origin = new int[] {-12, 100, -12};
        check(ArenaLobbyStations.at(null, 0, 0, 0) == null, "null origin returns null");
        check(ArenaLobbyStations.at(origin, 0, 102, 0) == null, "non-station block returns null");
        for (var station : ArenaLobbyStations.STATIONS) {
            check(ArenaLobbyStations.at(origin, origin[0] + station.signX(), origin[1] + station.signY(), origin[2] + station.signZ()) == station,
                    "sign of " + station.id());
            if (station.hasButton())
                check(ArenaLobbyStations.at(origin, origin[0] + station.buttonX(), origin[1] + station.buttonY(),
                        origin[2] + station.buttonZ()) == station, "button of " + station.id());
        }
    }

    private static void alliedMobs() {
        // 1) Curated supported mob allowlist and daylight-burning undead set
        check(ArenaAlliedMobs.SUPPORTED_TYPES.size() == 16, "16 verified allied mob types");
        for (var mob : List.of("minecraft:zombie", "minecraft:husk", "minecraft:drowned", "minecraft:skeleton",
                "minecraft:stray", "minecraft:wither_skeleton", "minecraft:spider", "minecraft:cave_spider",
                "minecraft:pillager", "minecraft:vindicator", "minecraft:witch", "minecraft:iron_golem",
                "minecraft:wolf", "minecraft:piglin_brute", "minecraft:blaze", "minecraft:breeze")) {
            check(ArenaAlliedMobs.SUPPORTED_TYPES.contains(mob), "supported: " + mob);
        }
        check(ArenaAlliedMobs.needsDaylightHelmet("minecraft:zombie")
                && ArenaAlliedMobs.needsDaylightHelmet("minecraft:skeleton")
                && ArenaAlliedMobs.needsDaylightHelmet("minecraft:stray")
                && ArenaAlliedMobs.needsDaylightHelmet("minecraft:drowned"), "sunlight-burning undead get daylight safety");
        check(!ArenaAlliedMobs.needsDaylightHelmet("minecraft:husk")
                && !ArenaAlliedMobs.needsDaylightHelmet("minecraft:wither_skeleton")
                && !ArenaAlliedMobs.needsDaylightHelmet("minecraft:iron_golem"), "non-burning mobs need no fallback helmet");

        // 2) Wire parsing of team_mobs and team_mob_kits in arena_start (teams mode only)
        var mixed = ArenaRequests.parseStart(json("{\"name\":\"crossroads\",\"mode\":\"teams\","
                + "\"teams\":{\"red\":[\"Ann\",\"MCBot\"],\"blue\":[\"MCBot2\",\"MCBot3\"]},"
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:skeleton\",\"count\":2,\"name\":\"Red Archer\","
                + "\"kit\":{\"give\":[{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":{\"minecraft:power\":2}}],\"wear\":true},"
                + "\"overrides\":[{\"index\":0,\"name\":\"Captain\",\"kit\":{\"give\":[{\"item\":\"minecraft:iron_sword\",\"count\":1}]}}]}],"
                + "\"blue\":[{\"type\":\"minecraft:zombie\",\"count\":3}]},"
                + "\"team_mob_kits\":{\"red\":{\"give\":[{\"item\":\"minecraft:chainmail_chestplate\",\"count\":1}]},"
                + "\"blue\":{\"give\":[{\"item\":\"minecraft:iron_axe\",\"count\":1}],\"wear\":true}}}"));
        check(mixed.teamMobs().size() == 2 && mixed.teamMobKits().size() == 2, "parsed team_mobs and team_mob_kits");
        check(ArenaAlliedMobs.totalCount(mixed.teamMobs()) == 5, "total allied mobs across teams");

        // Kit and name precedence: override.kit > group.kit > team_mob_kits[team]
        var resolved = ArenaAlliedMobs.resolveMembers(mixed.teamMobs(), mixed.teamMobKits());
        check(resolved.size() == 5, "5 resolved allied mob members");
        check(resolved.get(0).team().equals("red")
                && "Captain".equals(resolved.get(0).customName())
                && resolved.get(0).effectiveKit().give().get(0).item().equals("minecraft:iron_sword"),
                "override kit and name beat group and team default");
        check(resolved.get(1).team().equals("red")
                && "Red Archer".equals(resolved.get(1).customName())
                && resolved.get(1).effectiveKit().give().get(0).item().equals("minecraft:bow"),
                "group kit and name beat team default");
        check(resolved.get(2).team().equals("blue")
                && resolved.get(2).customName() == null
                && resolved.get(2).effectiveKit().give().get(0).item().equals("minecraft:iron_axe"),
                "team default kit applies when group and override omit kit");

        // Mob-only start request (no teams or participants needed)
        var mobOnly = ArenaRequests.parseStart(json("{\"name\":\"crossroads\",\"mode\":\"teams\","
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:skeleton\",\"count\":2}],"
                + "\"blue\":[{\"type\":\"minecraft:zombie\",\"count\":3}]}}"));
        check(mobOnly.participants() == null && mobOnly.teams() == null && ArenaAlliedMobs.totalCount(mobOnly.teamMobs()) == 5,
                "mob-only start request parses cleanly");

        // Rejects unsupported/boss/passive mobs with unsupported_mob
        for (var badMob : List.of("minecraft:ender_dragon", "minecraft:villager", "minecraft:sheep", "minecraft:creeper")) {
            rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"c\",\"mode\":\"teams\","
                    + "\"team_mobs\":{\"red\":[{\"type\":\"" + badMob + "\",\"count\":1}]}}")),
                    "unsupported_mob", "reject unsupported mob " + badMob);
        }
        // Rejects non-teams modes and malformed fields
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\","
                + "\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:zombie\",\"count\":1}]}}")),
                "bad_request", "team_mobs rejected in waves mode");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"race\","
                + "\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"teams\":{\"red\":[\"Ann\"],\"blue\":[\"Bob\"]},"
                + "\"team_mob_kits\":{\"red\":{\"give\":[]}}}")),
                "bad_request", "team_mob_kits rejected in race mode");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"c\",\"mode\":\"teams\","
                + "\"team_mobs\":{\"red\":[{\"type\":\"zombie\",\"count\":1}]}}")),
                "bad_request", "non-namespaced type rejected");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"c\",\"mode\":\"teams\","
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:zombie\",\"count\":0}]}}")),
                "bad_request", "count 0 rejected");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"c\",\"mode\":\"teams\","
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:zombie\",\"count\":33}]}}")),
                "bad_request", "count > 32 rejected");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"c\",\"mode\":\"teams\","
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:zombie\",\"count\":1,\"extra\":1}]}}")),
                "bad_request", "unknown group field rejected");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"c\",\"mode\":\"teams\","
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:zombie\",\"count\":2,"
                + "\"overrides\":[{\"index\":0,\"name\":\"A\"},{\"index\":0,\"name\":\"B\"}]}]}}")),
                "bad_request", "duplicate override index rejected");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"c\",\"mode\":\"teams\","
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:zombie\",\"count\":2,"
                + "\"overrides\":[{\"index\":2,\"name\":\"OOB\"}]}]}}")),
                "bad_request", "out-of-range override index rejected");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"c\",\"mode\":\"teams\","
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:zombie\",\"count\":1,\"name\":\"\"}]}}")),
                "bad_request", "empty mob name rejected");
        rejects(() -> ArenaRequests.parseStart(json("{\"name\":\"c\",\"mode\":\"teams\","
                + "\"team_mobs\":{\"red\":[{\"type\":\"minecraft:zombie\",\"count\":1,\"kit\":{\"summon\":[]}}]}}")),
                "bad_request", "unknown kit field rejected");

        // 3) Capacity & active team checks (mixed and mob-only)
        var arenaTeams = java.util.Set.of("red", "blue", "green");
        var pads = Map.of("red", 4, "blue", 4, "green", 4);
        // Mob-only: 0 players, 2 teams with mobs -> valid!
        ArenaAlliedMobs.checkConfig(arenaTeams, Map.of(), mobOnly.teamMobs(), Map.of(), 10);
        ArenaLogic.checkTeams(Map.of(), arenaTeams, pads, 4, ArenaAlliedMobs.countByTeam(mobOnly.teamMobs()));
        // Mixed: red has 1 player only, blue has 3 zombies only -> 2 active teams -> valid!
        var redOnlyPlayer = new LinkedHashMap<String, List<String>>();
        redOnlyPlayer.put("red", List.of("Ann"));
        var blueMobs = ArenaAlliedMobs.parseTeamMobs(json("{\"blue\":[{\"type\":\"minecraft:zombie\",\"count\":3}]}"));
        ArenaAlliedMobs.checkConfig(arenaTeams, redOnlyPlayer, blueMobs, Map.of(), 10);
        ArenaLogic.checkTeams(redOnlyPlayer, arenaTeams, pads, 4, ArenaAlliedMobs.countByTeam(blueMobs));
        // Only 1 active team (red has player + mobs, blue empty) -> rejected!
        var redMobs = ArenaAlliedMobs.parseTeamMobs(json("{\"red\":[{\"type\":\"minecraft:skeleton\",\"count\":2}]}"));
        rejects(() -> ArenaAlliedMobs.checkConfig(arenaTeams, redOnlyPlayer, redMobs, Map.of(), 10),
                "not_enough_teams", "only one active team rejected");
        // Over capacity: total allied mobs > arena.capacity().mobs() -> over_capacity naming "mobs"
        try {
            ArenaAlliedMobs.checkConfig(arenaTeams, Map.of(), mobOnly.teamMobs(), Map.of(), 4);
            throw new AssertionError("accepted over capacity allied mobs");
        } catch (ArenaFail fail) {
            check(fail.reason.equals("over_capacity") && fail.detail.contains("mobs"),
                    "over_capacity names mobs: " + fail.getMessage());
        }
        // Unknown team in team_mobs or team_mob_kits
        var badTeamMobs = ArenaAlliedMobs.parseTeamMobs(json("{\"purple\":[{\"type\":\"minecraft:zombie\",\"count\":1}]}"));
        rejects(() -> ArenaAlliedMobs.checkConfig(arenaTeams, Map.of(), badTeamMobs, Map.of(), 10),
                "unknown_team", "unknown team in team_mobs");
        var badTeamKits = ArenaAlliedMobs.parseTeamMobKits(json("{\"purple\":{\"give\":[]}}"));
        rejects(() -> ArenaAlliedMobs.checkConfig(arenaTeams, Map.of(), mobOnly.teamMobs(), badTeamKits, 10),
                "unknown_team", "unknown team in team_mob_kits");

        // 4) Targeting and friendly-fire rules
        var P = ArenaAlliedMobs.Affiliation.PLAYER;
        var A = ArenaAlliedMobs.Affiliation.ALLIED_MOB;
        var W = ArenaAlliedMobs.Affiliation.WAVE_MOB;
        var O = ArenaAlliedMobs.Affiliation.OUTSIDER;
        // Allied mob targeting
        check(!ArenaAlliedMobs.canMobTarget(A, "red", P, "red"), "allied mob never targets allied player");
        check(!ArenaAlliedMobs.canMobTarget(A, "red", A, "red"), "allied mob never targets allied mob");
        check(ArenaAlliedMobs.canMobTarget(A, "red", P, "blue"), "allied mob targets enemy player");
        check(ArenaAlliedMobs.canMobTarget(A, "red", A, "blue"), "allied mob targets enemy allied mob");
        check(ArenaAlliedMobs.canMobTarget(A, "red", W, ""), "allied mob can target neutral wave mob");
        check(!ArenaAlliedMobs.canMobTarget(A, "red", O, ""), "allied mob never targets outsider");
        // Neutral wave mob targeting
        check(ArenaAlliedMobs.canMobTarget(W, "", P, "red"), "wave mob targets players");
        check(ArenaAlliedMobs.canMobTarget(W, "", A, "blue"), "wave mob targets allied mobs");
        check(!ArenaAlliedMobs.canMobTarget(W, "", O, ""), "wave mob never targets outsider");
        check(!ArenaAlliedMobs.canMobTarget(W, "", W, ""), "wave mob does not target wave mob");
        // Friendly-fire damage rules
        check(!ArenaAlliedMobs.allowsDamage("teams", P, "red", A, "red", false), "player cannot hurt allied mob");
        check(!ArenaAlliedMobs.allowsDamage("teams", A, "red", P, "red", false), "allied mob cannot hurt allied player");
        check(!ArenaAlliedMobs.allowsDamage("teams", A, "red", A, "red", false), "allied mob cannot hurt allied mob");
        check(!ArenaAlliedMobs.allowsDamage("teams", P, "red", P, "red", false), "player cannot hurt teammate");
        check(ArenaAlliedMobs.allowsDamage("teams", P, "red", A, "blue", false), "player can hurt enemy allied mob");
        check(ArenaAlliedMobs.allowsDamage("teams", A, "red", P, "blue", false), "allied mob can hurt enemy player");
        check(ArenaAlliedMobs.allowsDamage("teams", A, "red", A, "blue", false), "allied mob can hurt enemy allied mob");
        check(ArenaAlliedMobs.allowsDamage("teams", W, "", A, "red", false), "wave mob can hurt allied mob");
        check(ArenaAlliedMobs.allowsDamage("teams", A, "red", W, "", false), "allied mob can hurt wave mob");
        check(ArenaAlliedMobs.allowsDamage("teams", A, "red", A, "red", true), "self-damage allowed");

        // Retargeting picks enemy team before neutral wave mob, and wave mob picks nearest player or allied mob
        var candidates = List.of(
                new ArenaAlliedMobs.Combatant(0, P, "red", 1, 64, 0, true),
                new ArenaAlliedMobs.Combatant(1, A, "blue", 10, 64, 0, true),
                new ArenaAlliedMobs.Combatant(2, W, "", 3, 64, 0, true),
                new ArenaAlliedMobs.Combatant(3, P, "blue", 15, 64, 0, true));
        check(ArenaAlliedMobs.pickAlliedTarget("red", 0, 64, 0, candidates) == 1,
                "allied mob prefers enemy team combatant over neutral wave mob");
        var onlyWave = List.of(
                new ArenaAlliedMobs.Combatant(0, P, "red", 1, 64, 0, true),
                new ArenaAlliedMobs.Combatant(1, W, "", 5, 64, 0, true));
        check(ArenaAlliedMobs.pickAlliedTarget("red", 0, 64, 0, onlyWave) == 1,
                "allied mob falls back to wave mob when no enemy team target is live");
        check(ArenaAlliedMobs.pickWaveTarget(9, 64, 0, candidates) == 1,
                "wave mob picks nearest live combatant (player or allied mob)");

        // 5) Elimination & draws including allied mobs
        var activeWithAllies = ArenaAlliedMobs.mergeActive(sides(0, 1), sides(2, 0));
        check(activeWithAllies.equals(sides(2, 1)), "red stays active with 2 allied mobs even after players fall");
        check(ArenaLogic.decide("teams", null, activeWithAllies, sides(0, 0)) == null, "match plays on");
        var blueWins = ArenaLogic.decide("teams", null, ArenaAlliedMobs.mergeActive(sides(0, 0), sides(0, 1)), sides(0, 0));
        check(blueWins.won() && blueWins.winner().equals("blue"), "mob-only team can win");
        var mobDraw = ArenaLogic.decide("teams", null, ArenaAlliedMobs.mergeActive(sides(0, 0), sides(0, 0)), sides(0, 0));
        check(!mobDraw.won() && mobDraw.reason().equals("draw"), "simultaneous wipe of last mobs ends in draw");

        // 6) Sidebar board formatting for mixed and mob-only teams within 15 lines
        var mixedBoard = killBoard("teams", List.of("red", "blue"), List.of(
                new MatchBoard.Player("Ann", "red", 1, true)), null, sides(2, 3), sides(1, 2));
        var mixedTexts = texts(mixedBoard);
        check(mixedBoard.size() <= 15, "board stays within 15 lines");
        check(mixedTexts.get(0).contains("Red") && mixedTexts.get(0).contains("3 alive")
                && mixedTexts.get(0).contains("2 mobs") && mixedTexts.get(0).endsWith("=2"),
                "mixed team header combines alive players + mobs and total kills: " + mixedTexts);
        check(mixedTexts.get(2).contains("Blue") && mixedTexts.get(2).contains("3 mobs")
                && mixedTexts.get(2).endsWith("=2"),
                "mob-only team shows mob count and allied kills: " + mixedTexts);

        // Respawns + allied mobs combined on board, plus mobSearchOffsets & non-pvp allowsDamage
        var respAllied = new ArenaRespawns(ArenaRespawns.Config.of(ArenaRespawns.Mode.TEAM, 1, 60),
                duelTeams(List.of("Ann"), List.of()), java.util.Set.of());
        var respBoard = killBoard("teams", List.of("red", "blue"), List.of(
                new MatchBoard.Player("Ann", "red", 1, true, false, 1, 0)),
                respAllied.boardSummary(Map.of("Ann", true), 0), sides(1, 2), sides(0, 1));
        var respTexts = texts(respBoard);
        check(respTexts.get(0).contains("2 alive (1 mob)") && respTexts.get(0).contains("1 respawn left"),
                "respawns + allied mobs board header: " + respTexts);
        check(respTexts.get(2).contains("2 alive (2 mobs)"), "mob-only team under respawns mode: " + respTexts);
        check(ArenaAlliedMobs.mobSearchOffsets().size() > ArenaLogic.searchOffsets().size(),
                "mobSearchOffsets expands search ring for large groups");
        check(ArenaAlliedMobs.canMobTarget(O, "", P, "red"), "outsider mob unaffected by arena targeting guard");
        check(!ArenaAlliedMobs.allowsDamage("waves", P, "", P, "", false)
                && ArenaAlliedMobs.allowsDamage("waves", W, "", P, "", false),
                "non-pvp allowsDamage blocks player-player only");
    }
}
