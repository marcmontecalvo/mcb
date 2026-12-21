package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.arena.kit.GiveEntry;
import com.vulpine.mcb.core.arena.kit.StoredKit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The recorded lobby states, and the menu in the JSON shape they were recorded in. */
final class LobbyJson {
    private LobbyJson() {}

    static final JsonObject FILE = Golden.files().json("arena/lobby_menu.json.gz").getAsJsonObject();

    static List<JsonObject> cases() {
        var out = new ArrayList<JsonObject>();
        for (var e : FILE.getAsJsonArray("cases")) out.add(e.getAsJsonObject());
        return out;
    }

    static List<StoredKit> kits(JsonObject c) {
        var out = new ArrayList<StoredKit>();
        for (var e : FILE.getAsJsonArray("kits").get(c.get("kits").getAsInt()).getAsJsonArray()) {
            var kit = e.getAsJsonObject();
            var items = new ArrayList<GiveEntry>();
            for (var i : kit.getAsJsonArray("items")) {
                var item = i.getAsJsonObject();
                items.add(new GiveEntry(item.get("item").getAsString(), item.has("count") ? item.get("count").getAsInt() : 1, Map.of(), null));
            }
            out.add(new StoredKit(kit.get("id").getAsString(), kit.get("name").getAsString(), "", items, false, null, null));
        }
        return out;
    }

    static Map<String, Object> values(JsonElement e) {
        var out = new LinkedHashMap<String, Object>();
        if (e.isJsonNull()) return out;
        for (var entry : e.getAsJsonObject().entrySet()) {
            var p = entry.getValue().getAsJsonPrimitive();
            out.put(entry.getKey(), p.isBoolean() ? (Object) p.getAsBoolean() : p.isNumber() ? (Object) p.getAsInt() : p.getAsString());
        }
        return out;
    }

    // ---- what was recorded, with the fields it leaves out filled in

    static JsonObject recorded(JsonObject menu) {
        var out = menu.deepCopy();
        for (var entry : out.getAsJsonObject("screens").entrySet()) {
            var screen = entry.getValue().getAsJsonObject();
            for (var part : List.of("body", "inputs", "buttons")) if (!screen.has(part)) screen.add(part, new JsonArray());
            if (!screen.has("columns")) screen.addProperty("columns", Menu.DEFAULT_COLUMNS);
            if (!screen.has("exit")) screen.add("exit", button(Menu.DEFAULT_EXIT));
            screen.getAsJsonArray("body").forEach(LobbyJson::plain);
            screen.getAsJsonArray("buttons").forEach(LobbyJson::plain);
            plain(screen.get("exit"));
        }
        return out;
    }

    static JsonArray recordedLines(JsonArray lines) {
        var out = lines.deepCopy();
        out.forEach(LobbyJson::plain);
        return out;
    }

    private static void plain(JsonElement e) {
        if (!e.getAsJsonObject().has("color")) e.getAsJsonObject().addProperty("color", "white");
    }

    // ---- what Java draws

    static JsonObject menu(Menu menu) {
        var screens = new JsonObject();
        menu.screens().forEach((id, screen) -> screens.add(id, screen(screen)));
        var out = new JsonObject();
        out.addProperty("home", menu.home());
        out.add("screens", screens);
        return out;
    }

    private static JsonObject screen(Menu.Screen screen) {
        var out = new JsonObject();
        out.addProperty("title", screen.title());
        out.add("body", lines(screen.body()));
        var inputs = new JsonArray();
        for (var input : screen.inputs()) inputs.add(input(input));
        out.add("inputs", inputs);
        var buttons = new JsonArray();
        for (var button : screen.buttons()) buttons.add(button(button));
        out.add("buttons", buttons);
        out.addProperty("columns", screen.columns());
        out.add("exit", button(screen.exit()));
        return out;
    }

    static JsonArray lines(List<Menu.Line> lines) {
        var out = new JsonArray();
        for (var line : lines) {
            var o = new JsonObject();
            o.addProperty("text", line.text());
            o.addProperty("color", line.color());
            if (line.bold()) o.addProperty("bold", true);
            out.add(o);
        }
        return out;
    }

    private static JsonObject input(Menu.Input input) {
        var out = new JsonObject();
        out.addProperty("key", input.key());
        out.addProperty("label", input.label());
        switch (input) {
            case Menu.Dropdown d -> {
                out.addProperty("kind", "dropdown");
                var options = new JsonArray();
                for (var option : d.options()) {
                    var o = new JsonObject();
                    o.addProperty("id", option.id());
                    o.addProperty("label", option.label());
                    options.add(o);
                }
                out.add("options", options);
                out.addProperty("initial", d.initial());
            }
            case Menu.Toggle t -> {
                out.addProperty("kind", "toggle");
                out.addProperty("initial", t.initial());
            }
            case Menu.Text t -> {
                out.addProperty("kind", "text");
                out.addProperty("initial", t.initial());
                out.addProperty("max_length", t.maxLength());
            }
            case Menu.Slider s -> {
                out.addProperty("kind", "slider");
                out.addProperty("min", s.min());
                out.addProperty("max", s.max());
                out.addProperty("step", s.step());
                out.addProperty("initial", s.initial());
            }
        }
        return out;
    }

    private static JsonObject button(Menu.Button button) {
        var out = new JsonObject();
        out.addProperty("label", button.label());
        if (button.tooltip() != null) out.addProperty("tooltip", button.tooltip());
        out.addProperty("color", button.color());
        if (button.width() > 0) out.addProperty("width", button.width());
        switch (button.kind()) {
            case GO -> out.addProperty("go", button.target());
            case CLOSE -> out.addProperty("close", true);
            case ACTION -> out.add("action", payload(button.payload()));
            case SUBMIT -> out.add("submit", payload(button.payload()));
        }
        return out;
    }

    static JsonObject payload(Map<String, Object> values) {
        var out = new JsonObject();
        values.forEach((key, value) -> {
            switch (value) {
                case Boolean b -> out.addProperty(key, b);
                case Number n -> out.addProperty(key, n);
                default -> out.addProperty(key, value.toString());
            }
        });
        return out;
    }
}
