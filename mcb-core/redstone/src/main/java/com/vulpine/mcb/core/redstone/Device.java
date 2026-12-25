package com.vulpine.mcb.core.redstone;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.build.rules.Placement;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * One redstone device: its drawing, layer by layer from the bottom, and how to tell that it works ({@link Trial}). It is
 * drawn switched off, so that nothing in it runs while it is built.
 *
 * @param states the drawing's blocks by x, then z, then y, as a build file has them
 * @param parts  the cells that have a name, in the drawing
 * @param holds  what is in a part's slots
 * @param controls how it is run, once it stands
 * @param with   the items it is made for, by the name the drawing has for them ({@code $item})
 */
public record Device(String id, String title, String about, Cell size, List<String> states, Map<String, Cell> parts,
                     Map<String, List<SlotItem>> holds, List<Step> trial, Map<String, String> with, Controls controls) {
    /** A sorter counts on how full a hopper is, and that is worked out for items that stack this high. */
    private static final int STACK = 64;
    /** A drawing's marks for what needs no entry in its key: air, and whatever is there already. */
    private static final char AIR = '.', AS_IS = ' ';

    /**
     * One thing to try: use {@code use} or fill {@code put}'s slots (both null: only watch), then see for {@code ticks} what the parts do.
     *
     * @param settle ticks after the use in which a part may still show the old value; of a slow step, what it takes to come to
     *               rest after it has happened
     * @param slow   it waits for something to grow, up to {@code ticks}, and ends once what can be seen from outside has happened
     */
    public record Step(String say, String use, Put put, int settle, int ticks, List<Expect> expect, boolean slow) {}

    /**
     * The parts somebody runs it by ({@link RunDeviceJob}).
     *
     * @param switches levers or buttons; any one of them does it, unless there is a {@code code}
     * @param code     the levers that are on when it is on, with all the others off; empty when it has no code
     * @param shows    where one sees whether it is on, or null when that is the switch itself
     * @param fuel     where what burns is loaded, or null
     * @param input    what it is loaded through, or null
     * @param outputs  the chests with what comes out
     * @param words    other words for on and off: a door is opened
     */
    public record Controls(List<String> switches, List<String> code, Shows shows, String input, String fuel, List<String> outputs,
                           Map<String, String> words, List<String> does) {
        /** A property of a part's block that is {@code true} while the device is on. */
        public record Shows(String part, String property) {}

        /** All its parts. */
        List<String> parts() {
            List<String> all = new ArrayList<>(switches);
            if (shows != null) all.add(shows.part);
            if (input != null) all.add(input);
            if (fuel != null) all.add(fuel);
            all.addAll(outputs);
            return all;
        }
    }

    /** What to put into a part's slots. */
    public record Put(String part, List<SlotItem> slots) {}

    /**
     * What one part should show in a step. {@code shows} is a property of its block, or null for the block itself.
     *
     * @param stays  the value it has all the time
     * @param ends   the value it has at the end
     * @param turns  how often the value changes
     * @param every  the ticks from one change to the next
     * @param drops  an item thrown out near the part, {@code count} times in all
     * @param holds  all that is in the part at the end, by item
     * @param least  the same, when more may be in it
     */
    public record Expect(String part, String shows, String stays, String ends, Range turns, Range every, String drops, Range count, Map<String, Integer> holds, Map<String, Integer> least) {
        /** Somebody has to open the part to tell. */
        boolean inside() {
            return holds != null || least != null;
        }
    }

    public record Range(int low, int high) {
        boolean has(int n) {
            return n >= low && n <= high;
        }

        @Override
        public String toString() {
            return low == high ? String.valueOf(low) : low + " to " + high;
        }
    }

    /** @throws IllegalArgumentException when the drawing contradicts itself */
    /** Whether it goes on making something by itself that is to be fetched: a step of its trial waits for it to grow. */
    public boolean farm() {
        return !controls.outputs().isEmpty() && trial.stream().anyMatch(Step::slow);
    }

    public static Device parse(String id, String json) {
        return parse(id, json, Map.of());
    }

    /** The same for other items than the drawing's own; each has to be one that stacks to 64, and none may be there twice. */
    public static Device parse(String id, String json, Map<String, String> asked) {
        Map<String, String> with = new TreeMap<>();
        JsonObject own = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("with");
        if (own != null) own.entrySet().forEach(e -> with.put(e.getKey(), e.getValue().getAsString()));
        asked.forEach((name, item) -> {
            require(with.containsKey(name), id, "takes no " + name + ", only " + with.keySet());
            with.put(name, item.contains(":") ? item : "minecraft:" + item);
        });
        for (String item : with.values()) {
            require(GamePack.vanilla().items().stackSize(item) == STACK, id, item + " does not stack to " + STACK);
        }
        require(Set.copyOf(with.values()).size() == with.size(), id, "the same item twice: " + with);
        String drawn = json;
        for (var e : with.entrySet()) drawn = drawn.replace("\"$" + e.getKey() + "\"", "\"" + e.getValue() + "\"");
        JsonObject file = JsonParser.parseString(drawn).getAsJsonObject();
        JsonObject key = file.getAsJsonObject("key");
        JsonArray layers = file.getAsJsonArray("layers");
        int sz = layers.get(0).getAsJsonArray().size(), sx = layers.get(0).getAsJsonArray().get(0).getAsString().length();
        List<String> states = new ArrayList<>();
        for (JsonElement layer : layers) {
            require(layer.getAsJsonArray().size() == sz, id, "layers of different depth");
            for (JsonElement row : layer.getAsJsonArray()) {
                require(row.getAsString().length() == sx, id, "rows of different length: " + row);
                for (char mark : row.getAsString().toCharArray()) {
                    require(mark == AIR || mark == AS_IS || key.has(String.valueOf(mark)), id, "no key for " + mark);
                    states.add(mark == AIR ? BlockState.AIR : mark == AS_IS ? Template.AS_IS : BlockState.canonical(key.get(String.valueOf(mark)).getAsString()));
                }
            }
        }
        Cell size = new Cell(sx, layers.size(), sz);
        Map<String, Cell> parts = new LinkedHashMap<>();
        for (var part : file.getAsJsonObject("parts").entrySet()) {
            JsonArray at = part.getValue().getAsJsonArray();
            Cell c = new Cell(at.get(0).getAsInt(), at.get(1).getAsInt(), at.get(2).getAsInt());
            require(c.x() >= 0 && c.x() < sx && c.y() >= 0 && c.y() < size.y() && c.z() >= 0 && c.z() < sz, id, part.getKey() + " is outside the drawing");
            parts.put(part.getKey(), c);
        }
        Map<String, List<SlotItem>> holds = new LinkedHashMap<>();
        if (file.has("holds")) {
            for (var part : file.getAsJsonObject("holds").entrySet()) {
                known(parts, id, part.getKey());
                holds.put(part.getKey(), slots(part.getValue().getAsJsonArray()));
            }
        }
        List<Step> trial = new ArrayList<>();
        for (JsonElement e : file.getAsJsonArray("trial")) trial.add(step(id, e.getAsJsonObject(), parts));
        return new Device(id, file.get("title").getAsString(), file.get("about").getAsString(), size, List.copyOf(states), parts, holds, List.copyOf(trial), with,
                controls(id, file.has("controls") ? file.getAsJsonObject("controls") : new JsonObject(), parts, part -> states.get(index(size, parts.get(part)))));
    }

    private static Controls controls(String id, JsonObject row, Map<String, Cell> parts, Function<String, String> block) {
        List<String> switches = names(row, "switches"), outputs = names(row, "outputs"), does = new ArrayList<>();
        String input = text(row, "input");
        Map<String, String> words = new TreeMap<>();
        if (row.has("words")) row.getAsJsonObject("words").entrySet().forEach(e -> words.put(e.getKey(), e.getValue().getAsString()));
        JsonObject seen = row.getAsJsonObject("shows");
        Controls.Shows shows = seen == null ? null : new Controls.Shows(text(seen, "part"), text(seen, "property"));
        Controls out = new Controls(switches, names(row, "code"), shows, input, text(row, "fuel"), outputs, words, does);
        require(switches.containsAll(out.code), id, "a code of other parts than its switches");
        require(out.fuel == null || input != null, id, "fuel, but no input");
        out.parts().forEach(part -> known(parts, id, part));
        if (!switches.isEmpty()) does.add("on");
        // a button comes out by itself, and only a block that shows it can tell that the device stays on
        if (!switches.isEmpty() && (shows != null || switches.stream().allMatch(part -> BlockState.name(block.apply(part)).equals("minecraft:lever")))) does.add("off");
        words.forEach((word, means) -> require(does.contains(means), id, word + " means " + means + ", which it cannot do"));
        does.addAll(words.keySet());
        if (input != null) does.add("load");
        if (!outputs.isEmpty()) does.add("empty");
        return out;
    }

    private static List<String> names(JsonObject row, String name) {
        List<String> out = new ArrayList<>();
        if (row.has(name)) row.getAsJsonArray(name).forEach(e -> out.add(e.getAsString()));
        return out;
    }

    private static int index(Cell size, Cell c) {
        return (c.y() * size.z() + c.z()) * size.x() + c.x();
    }

    /** The block the drawing has for a part. */
    public String block(String part) {
        return states.get(index(size, parts.get(part)));
    }

    private static Step step(String id, JsonObject row, Map<String, Cell> parts) {
        String use = text(row, "use");
        if (use != null) known(parts, id, use);
        Put put = null;
        if (row.has("put")) {
            require(use == null && row.getAsJsonObject("put").size() == 1, id, "a step does one thing: " + row.get("say"));
            var into = row.getAsJsonObject("put").entrySet().iterator().next();
            known(parts, id, into.getKey());
            put = new Put(into.getKey(), slots(into.getValue().getAsJsonArray()));
        }
        List<Expect> expect = new ArrayList<>();
        for (JsonElement e : row.getAsJsonArray("expect")) {
            JsonObject o = e.getAsJsonObject();
            known(parts, id, text(o, "part"));
            Expect one = new Expect(text(o, "part"), text(o, "shows"), text(o, "stays"), text(o, "ends"), range(o, "turns"), range(o, "every"),
                    text(o, "drops"), range(o, "count"), holds(o, "holds"), holds(o, "holds_least"));
            require(one.stays != null || one.ends != null || one.turns != null || one.inside() || one.drops != null && one.count != null, id, "nothing expected of " + one.part);
            expect.add(one);
        }
        return new Step(row.get("say").getAsString(), use, put, row.has("settle") ? row.get("settle").getAsInt() : 0, row.get("ticks").getAsInt(), expect, row.has("slow") && row.get("slow").getAsBoolean());
    }

    /** Where its parts are when it stands at {@code origin}, turned and mirrored as its {@link #build} would be. */
    public Function<String, Cell> at(Cell origin, int rotation, boolean mirror) {
        Placement place = new Placement(origin, size.x(), size.y(), size.z(), rotation / 90, mirror);
        return name -> {
            Cell c = parts.get(name);
            return place.world(c.x(), c.y(), c.z());
        };
    }

    /** The build file of it (docs/KNOWLEDGE_PACK_FORMAT.md), as plain Java. */
    public Map<String, Object> build() {
        List<String> palette = new ArrayList<>(List.of(BlockState.AIR));
        ByteBuffer blocks = ByteBuffer.allocate(states.size() * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (String state : states) {
            if (!palette.contains(state)) palette.add(state);
            blocks.putShort((short) palette.indexOf(state));
        }
        List<String> items = new ArrayList<>();
        List<Object> data = new ArrayList<>();
        holds.forEach((part, slots) -> {
            Cell c = parts.get(part);
            List<Object> rows = new ArrayList<>();
            for (SlotItem slot : slots) {
                if (!items.contains(slot.key())) items.add(slot.key());
                rows.add(List.of(slot.slot(), items.indexOf(slot.key()), slot.count()));
            }
            data.add(Map.of("cell", index(size, c), "slots", rows));
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema", 1);
        out.put("name", title);
        out.put("source", "device:" + id);
        out.put("size", List.of(size.x(), size.y(), size.z()));
        out.put("palette", palette);
        out.put("blocks", Base64.getEncoder().encodeToString(blocks.array()));
        out.put("items", items);
        out.put("data", data);
        return out;
    }

    /** One slot after the other, from the first. */
    private static List<SlotItem> slots(JsonArray rows) {
        List<SlotItem> out = new ArrayList<>();
        for (JsonElement e : rows) out.add(new SlotItem(out.size(), e.getAsJsonObject().get("item").getAsString(), e.getAsJsonObject().get("count").getAsInt()));
        return out;
    }

    private static Map<String, Integer> holds(JsonObject row, String name) {
        if (!row.has(name)) return null;
        Map<String, Integer> out = new TreeMap<>();
        row.getAsJsonObject(name).entrySet().forEach(e -> out.put(e.getKey(), e.getValue().getAsInt()));
        return out;
    }

    private static String text(JsonObject row, String name) {
        return row.has(name) ? row.get(name).getAsString() : null;
    }

    private static Range range(JsonObject row, String name) {
        if (!row.has(name)) return null;
        JsonArray two = row.getAsJsonArray(name);
        return new Range(two.get(0).getAsInt(), two.get(1).getAsInt());
    }

    private static void known(Map<String, Cell> parts, String id, String part) {
        require(parts.containsKey(part), id, "no part " + part);
    }

    private static void require(boolean right, String id, String why) {
        if (!right) throw new IllegalArgumentException("device " + id + ": " + why);
    }
}
