package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.arena.ArenaFail;
import com.vulpine.mcb.arena.ArenaRequests;
import com.vulpine.mcb.arena.ArenaStage;
import com.vulpine.mcb.core.arena.series.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** A lobby match's server without Minecraft: the ops it asks for, their refusals, and where its records go. */
public final class ArenaStageTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static final Consumer<JsonObject> NOTHING = request -> { };

    public static void main(String[] args) throws Exception {
        ops();
        refusals();
        records();
        System.out.println("ArenaStageTest ok");
    }

    private static void ops() {
        var asked = new ArrayList<JsonObject>();
        var stage = new ArenaStage(Path.of("x"), name -> name.equals("duel") ? "built" : null, asked::add, asked::add, r -> r);
        check("built".equals(stage.arena("duel")) && stage.arena("hall") == null, "an arena's state is the runtime's");
        stage.build("hall");
        stage.clear("hall");
        var build = ArenaRequests.parseBuild(asked.get(0));
        check(build.name().equals("hall") && build.origin() == null, "a design is built in the first free slot, under its own name");
        var remove = ArenaRequests.parseRemove(asked.get(1));
        check(remove.name().equals("hall") && remove.restore(), "clearing an arena takes its blocks away");
    }

    private static void refused(Runnable ask, String label) {
        try {
            ask.run();
        } catch (Field.Refused refused) {
            check(refused.getMessage().equals("busy: 4 jobs are running") && refused.issues().equals(List.of("one")), label);
            return;
        }
        throw new AssertionError(label + ": not refused");
    }

    private static void refusals() {
        Consumer<JsonObject> busy = request -> { throw new ArenaFail("busy", "4 jobs are running", List.of("one")); };
        var stage = new ArenaStage(Path.of("x"), name -> null, busy, busy, r -> { busy.accept(r); return r; });
        refused(() -> stage.build("hall"), "a build the runtime refuses");
        refused(() -> stage.clear("hall"), "a clearing the runtime refuses");
        refused(() -> stage.series(new JsonObject()), "a match the arena would not take");
    }

    private static void records() throws Exception {
        var world = Files.createTempDirectory("arena-stage");
        check(ArenaStage.folder(null, world).equals(world.resolve("mcb_matches")), "without the property records go beside the world");
        check(ArenaStage.folder(" ", world).equals(world.resolve("mcb_matches")), "a blank property is none");
        var folder = ArenaStage.folder(world.resolve("runs").toString(), world);
        check(folder.equals(world.resolve("runs")), "-Dmcb.arena.matches names the folder");
        var id = ArenaStage.matchId(Instant.parse("2026-12-29T04:14:45Z"));
        check(id.equals("lobby-20261229T041445Z"), "a match is called after when it began: " + id);
        var stage = new ArenaStage(folder, name -> null, NOTHING, NOTHING, r -> r);
        var record = JsonParser.parseString("{\"arena\":\"duel\",\"runs\":[{\"outcome\":\"won\"}]}").getAsJsonObject();
        var file = stage.keep(id, record);
        check(file.equals(folder.resolve(id + ".json").toString()), "the record's file is told");
        check(JsonParser.parseString(Files.readString(Path.of(file))).equals(record), "the record is written whole");
        var blocked = Files.writeString(world.resolve("file"), "");
        check(new ArenaStage(blocked, name -> null, NOTHING, NOTHING, r -> r).keep(id, record) == null, "a record that cannot be written is null");
    }
}
