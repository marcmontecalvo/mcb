package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.companion.PlaceBook;
import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** places, place_set, place_remove: a body's place book over the bridge, and the home and death it records itself. */
public final class PlaceOpsTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static final String OW = "minecraft:overworld";
    private record Sent(String type, Map<String, Object> data) {}

    private static Sent run(PlaceBook book, String body, String dimension, Cell feet, String request, long sequence) {
        var sent = new ArrayList<Sent>();
        JsonObject json = JsonParser.parseString(request).getAsJsonObject();
        PlaceOps.run(json.get("op").getAsString(), json, sequence, book, body, dimension, feet,
                (type, data) -> sent.add(new Sent(type, data)));
        check(sent.size() == 1, "one reply");
        return sent.getFirst();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listed(Sent s) { return (List<Map<String, Object>>) s.data().get("places"); }

    public static void main(String[] args) {
        var book = new PlaceBook();
        Cell feet = new Cell(10, 64, -3);

        var empty = run(book, "alex", OW, feet, "{\"op\":\"places\"}", 1);
        check(empty.type().equals("places_done") && listed(empty).isEmpty() && empty.data().get("request_sequence").equals(1L), "no places yet");

        var set = run(book, "alex", OW, feet, "{\"op\":\"place_set\",\"name\":\"farm\"}", 2);
        check(set.type().equals("place_set_done"), set.type());
        @SuppressWarnings("unchecked") var stored = (Map<String, Object>) set.data().get("place");
        check(stored.get("name").equals("farm") && stored.get("kind").equals("place") && stored.get("provenance").equals("named")
            && stored.get("position").equals(List.of(10, 64, -3)), "defaults to the feet: " + stored);

        run(book, "alex", OW, feet, "{\"op\":\"place_set\",\"name\":\"mine\",\"pos\":[1,2,3]}", 3);
        check(book.find("bea", OW, "mine").cell().equals(new Cell(1, 2, 3)), "a given position, shared by every body");

        var home = run(book, "alex", OW, feet, "{\"op\":\"place_set\",\"name\":\"home\"}", 4);
        @SuppressWarnings("unchecked") var h = (Map<String, Object>) home.data().get("place");
        check(h.get("kind").equals("home") && book.find("bea", OW, "home") == null, "home is the body's own");

        var list = listed(run(book, "alex", OW, feet, "{\"op\":\"places\"}", 5));
        check(list.stream().map(m -> m.get("name")).toList().equals(List.of("farm", "home", "mine")), "listed by name: " + list);
        check(listed(run(book, "alex", "minecraft:the_nether", feet, "{\"op\":\"places\"}", 6)).isEmpty(), "per dimension");

        var removed = run(book, "alex", OW, feet, "{\"op\":\"place_remove\",\"name\":\"farm\"}", 7);
        check(removed.type().equals("place_remove_done") && removed.data().get("removed").equals(true) && book.find("alex", OW, "farm") == null, "removed");
        check(run(book, "alex", OW, feet, "{\"op\":\"place_remove\",\"name\":\"farm\"}", 8).data().get("removed").equals(false), "nothing to remove");

        var bad = run(book, "alex", OW, feet, "{\"op\":\"place_set\",\"name\":\" \"}", 9);
        check(bad.type().equals("place_set_failed") && bad.data().get("reason").equals("bad_request") && bad.data().get("detail").equals("name"), bad.data().toString());
        var far = run(book, "alex", OW, feet, "{\"op\":\"place_set\",\"name\":\"x\",\"pos\":[99999999,0,0]}", 10);
        check(far.type().equals("place_set_failed") && far.data().get("detail").equals("pos"), far.data().toString());
        var shape = run(book, "alex", OW, feet, "{\"op\":\"place_set\",\"name\":\"x\",\"pos\":[1,2]}", 11);
        check(shape.type().equals("place_set_failed") && shape.data().get("detail").equals("pos"), "a position of two numbers");
        var noName = run(book, "alex", OW, feet, "{\"op\":\"place_set\"}", 12);
        check(noName.type().equals("place_set_failed") && noName.data().get("detail").equals("name"), noName.data().toString());

        // what the body records itself
        var fresh = new PlaceBook();
        check(PlaceOps.recordHome(fresh, "alex", OW, feet), "the first appearance sets a home");
        check(fresh.find("alex", OW, "home").provenance().equals("spawn"), "provenance spawn");
        check(!PlaceOps.recordHome(fresh, "alex", OW, new Cell(0, 0, 0)) && fresh.find("alex", OW, "home").cell().equals(feet), "a home is not replaced");
        check(PlaceOps.recordHome(fresh, "alex", "minecraft:the_nether", feet), "another dimension has no home yet");
        PlaceOps.recordDeath(fresh, "alex", OW, new Cell(5, 5, 5));
        PlaceOps.recordDeath(fresh, "alex", OW, new Cell(6, 6, 6));
        check(fresh.find("alex", OW, "death").cell().equals(new Cell(6, 6, 6)) && fresh.find("alex", OW, "death").provenance().equals("died"), "a death replaces the last");

        check(BodyRuntime.JOB_SAFE_OPS.containsAll(List.of("places", "place_set", "place_remove")), "a body in a job still answers place ops");
        System.out.println("PlaceOpsTest ok (" + checks + " checks)");
    }
}
