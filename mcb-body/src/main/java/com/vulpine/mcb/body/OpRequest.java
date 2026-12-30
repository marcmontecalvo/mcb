package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.EscapeOrder;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.combat.Profiles;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The bridge request each {@link Body} call becomes (docs/BODY_ACTION_OPS.md): the other half of {@link OpOutcome}.
 * The bridge's ops name items with their namespace, a body call need not. Pure: tested by {@code OpRequestTest}.
 */
final class OpRequest {
    private OpRequest() {}

    /** {@link Body#BARE_HAND} names no item, so it goes as it is. */
    static JsonObject breakBlock(Cell c, String tool) {
        if (!Body.BARE_HAND.equals(tool)) return with(at(c), "tool", tool);
        var request = at(c);
        request.addProperty("tool", tool);
        return request;
    }

    static JsonObject placeBlock(Cell c, String state) {
        var request = at(c);
        request.addProperty("state", state);
        return request;
    }

    /** From one exact item, by its key; null for the block's own. */
    static JsonObject placeBlock(Cell c, String state, String item) {
        return with(placeBlock(c, state), "item", item);
    }

    static JsonObject useBlock(Cell c, String item) {
        return with(at(c), "item", item);
    }

    /** An empty {@code items} on DEPOSIT is the op's own default (everything but tools, food and the first hotbar slots). */
    static JsonObject container(Cell c, Body.ContainerOp kind, Map<String, Integer> items) {
        var request = at(c);
        request.addProperty("action", kind.name().toLowerCase(Locale.ROOT));
        if (kind != Body.ContainerOp.PEEK && !items.isEmpty()) request.add("items", rows(items));
        return request;
    }

    /** No {@code slots}: only a look. */
    static JsonObject fill(Cell c, List<SlotItem> slots) {
        var request = at(c);
        var rows = new JsonArray();
        for (var s : slots) {
            var row = new JsonObject();
            row.addProperty("slot", s.slot());
            row.addProperty("item", s.key());
            row.addProperty("count", s.count());
            rows.add(row);
        }
        request.add("slots", rows);
        return request;
    }

    static JsonObject furnish(Fixture want) {
        var request = at(want.cell());
        request.add("fixture", new Gson().toJsonTree(BodyFixture.row(want)));
        return request;
    }

    static JsonObject hatch(Animal want, Cell spot) {
        var request = at(spot);
        request.addProperty("type", want.type());
        return with(request, "item", want.item());
    }

    /** A null text only reads the sign. */
    static JsonObject write(Cell c, boolean front, SignText text) {
        var request = at(c);
        request.addProperty("front", front);
        if (text != null) request.add("text", new Gson().toJsonTree(BodySign.row(text)));
        return request;
    }

    static JsonObject drop(Map<String, Integer> items, Cell toward) {
        var request = at(toward);
        request.add("items", rows(items));
        return request;
    }

    private static JsonArray rows(Map<String, Integer> items) {
        var byId = new TreeMap<String, Integer>();
        items.forEach((item, count) -> byId.merge(ItemIds.namespaced(item), count, Integer::sum));
        var rows = new JsonArray();
        byId.forEach((item, count) -> {
            var row = new JsonObject();
            row.addProperty("item", item);
            row.addProperty("count", count);
            rows.add(row);
        });
        return rows;
    }

    static JsonObject craft(String recipe, int times, Cell table) {
        return craft(recipe, times, table, Map.of());
    }

    static JsonObject craft(String recipe, int times, Cell table, Map<String, Integer> uses) {
        var request = new JsonObject();
        request.addProperty("recipe", recipe);
        request.addProperty("times", times);
        if (table != null) request.add("table", cell(table));
        if (uses != null && !uses.isEmpty()) request.add("uses", rows(uses));
        return request;
    }

    static JsonObject furnace(Cell c, FurnaceOrder order) {
        var request = at(c);
        switch (order.kind()) {
            case PEEK -> request.addProperty("action", "peek");
            case TAKE -> request.addProperty("action", "collect");
            case LOAD -> {
                request.addProperty("action", "load");
                with(request, "input", order.item()).addProperty("count", order.count());
            }
            case FUEL -> {
                request.addProperty("action", "load");
                with(request, "fuel", order.item()).addProperty("fuel_count", order.count());
            }
        }
        return request;
    }

    static JsonObject useEntity(String entity, String item) {
        var request = new JsonObject();
        request.addProperty("entity", entity);
        return with(request, "item", item);
    }

    static JsonObject fight(FightOrder order) {
        var request = new JsonObject();
        if (order.entity() != null) request.addProperty("entity", order.entity());
        with(request, "weapon", order.weapon());
        request.addProperty("radius", order.radius());
        request.addProperty("floor", order.floor());
        request.addProperty("max_ticks", order.maxTicks());
        var tactic = new JsonObject();
        tactic.addProperty("style", order.tactic().style().name().toLowerCase(Locale.ROOT));
        tactic.addProperty("crit", order.tactic().crit());
        tactic.addProperty("sweep", order.tactic().sweep());
        if (order.tactic().standsOff()) {
            var keep = new JsonArray();
            keep.add(order.tactic().keepMin());
            keep.add(order.tactic().keepMax());
            tactic.add("keep", keep);
        }
        with(tactic, "melee", order.tactic().melee());
        if (order.tactic().lift() != null) tactic.addProperty("lift", order.tactic().lift().name().toLowerCase(Locale.ROOT));
        tactic.addProperty("no_gaze", order.tactic().noGaze());
        request.add("tactic", tactic);
        if (order.anchor() != null) {
            request.add("anchor", cell(order.anchor()));
            request.addProperty("leash", order.leash());
        }
        if (order.allowPlayer()) request.addProperty("allow_player", true);
        others(request, "pack", order.group().pack());
        others(request, "rivals", order.group().rivals());
        var never = neverEngage();
        if (order.allow() != null) {
            var kept = new JsonArray();
            never.forEach(t -> { if (!order.allow().equals(t.getAsString())) kept.add(t); });
            never = kept;
        }
        request.add(FightLogic.NEVER_ENGAGE, never);
        return request;
    }

    private static void others(JsonObject request, String key, List<String> uuids) {
        if (uuids.isEmpty()) return;
        var out = new JsonArray();
        uuids.forEach(out::add);
        request.add(key, out);
    }

    /**
     * What every fight is told never to engage: Profiles' one set. Added here, where the order becomes the op's request,
     * because the orders are built in units (navigation, gathering) that cannot see Profiles.
     */
    static JsonArray neverEngage() {
        var types = new JsonArray();
        Profiles.neverEngagedTypes().forEach(types::add);
        return types;
    }

    static JsonObject drink(String potion) {
        var request = new JsonObject();
        request.addProperty("potion", potion);
        return request;
    }

    static JsonObject throwPotion(String potion, String item, ThrowAt target) {
        var request = new JsonObject();
        request.addProperty("potion", potion);
        request.addProperty("item", item);
        switch (target.kind()) {
            case SELF -> request.addProperty("at", "self");
            case ENTITY -> {
                var at = new JsonObject();
                at.addProperty("entity", target.entity());
                request.add("at", at);
            }
            case POINT -> {
                var xyz = new JsonArray();
                xyz.add(target.x());
                xyz.add(target.y());
                xyz.add(target.z());
                var at = new JsonObject();
                at.add("position", xyz);
                request.add("at", at);
            }
        }
        return request;
    }

    static JsonObject escape(EscapeOrder order) {
        var request = new JsonObject();
        request.addProperty("radius", order.radius());
        request.addProperty("clear", order.clear());
        request.addProperty("max_ticks", order.maxTicks());
        if (order.pearl()) request.addProperty("pearl", true);
        if (order.glide()) request.addProperty("glide", true);
        return request;
    }

    static JsonObject sleep(Cell head) {
        return at(head);
    }

    static JsonObject pearlClose(double x, double z) {
        var request = new JsonObject();
        request.addProperty("x", x);
        request.addProperty("z", z);
        return request;
    }

    /** An op on one item; null leaves the choice to the op. */
    /**
     * The block an op works on: the {@code pos} of a break, place, use, container or furnace op and the {@code table} of a
     * craft at a station. A drop's {@code pos} is only a direction, so it and every op with no block give none.
     */
    static java.util.Optional<Cell> workBlock(String op, JsonObject request) {
        String key = switch (op) {
            case "break_block", "place_block", "use_block", "container", "fill", "write", "furnish", "hatch", "furnace", "sleep" -> "pos";
            case "craft" -> "table";
            default -> null;
        };
        if (key == null || !request.has(key) || !request.get(key).isJsonArray()) return java.util.Optional.empty();
        var a = request.getAsJsonArray(key);
        return java.util.Optional.of(new Cell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()));
    }

    static JsonObject item(String item) {
        return with(new JsonObject(), "item", item);
    }

    private static JsonObject with(JsonObject request, String key, String item) {
        if (item != null) request.addProperty(key, ItemIds.namespaced(item));
        return request;
    }

    private static JsonObject at(Cell c) {
        var request = new JsonObject();
        request.add("pos", cell(c));
        return request;
    }

    private static JsonArray cell(Cell c) {
        var a = new JsonArray();
        a.add(c.x());
        a.add(c.y());
        a.add(c.z());
        return a;
    }
}
