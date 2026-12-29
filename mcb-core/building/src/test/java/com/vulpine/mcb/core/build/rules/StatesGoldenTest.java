package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** Every column of every row of states/states.json against the Java rules (138 rows). */
class StatesGoldenTest {
    private static final JsonObject GOLDEN = Golden.files().json("states/states.json").getAsJsonObject();
    private static final BlockFacts FACTS = Facts.vanilla();

    private static String str(JsonElement e) {
        return e.isJsonNull() ? null : e.getAsString();
    }

    private static List<String> strings(JsonArray a) {
        List<String> out = new ArrayList<>();
        a.forEach(e -> out.add(e.getAsString()));
        return out;
    }

    private static List<String> sorted(Iterable<String> s) {
        return new ArrayList<>(new TreeSet<>(strings(s)));
    }

    private static List<String> strings(Iterable<String> s) {
        List<String> out = new ArrayList<>();
        s.forEach(out::add);
        return out;
    }

    private static List<String> ordered(Map<String, Integer> m) {
        List<String> out = new ArrayList<>();
        m.forEach((k, v) -> out.add(k + "=" + v));
        return out;
    }

    private static List<String> ordered(JsonObject o) {
        List<String> out = new ArrayList<>();
        o.entrySet().forEach(e -> out.add(e.getKey() + "=" + e.getValue().getAsInt()));
        return out;
    }

    @Test
    void constants() {
        JsonObject c = GOLDEN.getAsJsonObject("constants");
        assertEquals(new TreeSet<>(strings(c.getAsJsonArray("AIR"))), new TreeSet<>(States.AIR));
        assertEquals(new TreeSet<>(strings(c.getAsJsonArray("FLUIDS"))), new TreeSet<>(States.FLUIDS));
        assertEquals(new TreeSet<>(strings(c.getAsJsonArray("WATER_PLANTS"))), new TreeSet<>(States.WATER_PLANTS));
        assertEquals(new TreeSet<>(strings(c.getAsJsonArray("REPLACEABLE"))), new TreeSet<>(States.REPLACEABLE));
        assertEquals(c.get("POT").getAsString(), Materials.POT);
        assertEquals(strings(c.getAsJsonArray("DETAIL_WORDS")), States.DETAIL_WORDS);
        assertEquals(new TreeSet<>(strings(c.getAsJsonArray("TOOL_BASES"))), new TreeSet<>(Materials.TOOL_BASES));
        JsonObject uses = c.getAsJsonObject("TOOL_USES");
        assertEquals(uses.size(), Materials.TOOL_USES.size());
        uses.entrySet().forEach(e -> assertEquals(e.getValue().getAsString(), Materials.TOOL_USES.get(e.getKey())));
        assertEquals(c.get("ZONE").getAsInt(), Zones.ZONE);
        assertEquals(c.get("WORK_REACH").getAsDouble(), Zones.WORK_REACH);
        JsonArray ignore = c.getAsJsonArray("DEFAULT_IGNORE");
        assertEquals(ignore.size(), States.DEFAULT_IGNORE.size());
        for (int i = 0; i < ignore.size(); i++) {
            JsonArray rule = ignore.get(i).getAsJsonArray();
            assertEquals(rule.get(0).getAsString(), States.DEFAULT_IGNORE.get(i).suffix());
            assertEquals(new TreeSet<>(strings(rule.get(1).getAsJsonArray())),
                new TreeSet<>(States.DEFAULT_IGNORE.get(i).properties()));
        }
    }

    @Test
    void everyRowEveryColumn() {
        JsonArray rows = GOLDEN.getAsJsonArray("rows");
        assertEquals(138, rows.size());
        for (JsonElement e : rows) check(e.getAsJsonObject());
    }

    private static TreeSet<String> inUse(String ident) {
        var out = new TreeSet<String>();
        States.IN_USE.stream().filter(u -> ident.endsWith(u.suffix())).forEach(u -> out.addAll(u.properties()));
        return out;
    }

    private void check(JsonObject r) {
        String state = r.get("state").getAsString();
        String at = "row " + state;
        BlockState bs = States.parse(state);
        String ident = r.get("ident").getAsString();
        assertEquals(ident, bs.name(), at);
        r.getAsJsonObject("properties").entrySet()
            .forEach(p -> assertEquals(p.getValue().getAsString(), bs.property(p.getKey()), at));
        assertEquals(r.getAsJsonObject("properties").size(), bs.properties().size(), at);

        JsonObject f = r.getAsJsonObject("facts");
        BlockFacts.Fact fact = FACTS.of(ident);
        assertEquals(f.has("item") ? str(f.get("item")) : null, fact.item(), at);
        assertEquals(f.has("gravity") && f.get("gravity").getAsBoolean(), fact.gravity(), at);
        assertEquals(f.has("needs_support") ? str(f.get("needs_support")) : null, fact.needsSupport(), at);
        assertEquals(!f.has("full_cube") || f.get("full_cube").getAsBoolean(), fact.fullCube(), at);

        // Python put these down as they are drawn and never lit or fed one. StatesTest and MaterialsTest cover them.
        boolean tended = Tend.tended(bs);
        assertEquals(r.get("is_air").getAsBoolean(), States.AIR.contains(ident), at + " is_air");
        assertEquals(r.get("is_fluid").getAsBoolean(), States.FLUIDS.contains(ident), at + " is_fluid");
        assertEquals(r.get("is_replaceable").getAsBoolean(), States.REPLACEABLE.contains(ident), at + " replaceable");
        assertEquals(r.get("is_wet").getAsBoolean(), States.isWet(state), at + " is_wet");
        assertEquals(r.get("is_door").getAsBoolean(), States.isDoor(state), at + " is_door");
        assertEquals(r.get("is_glazing").getAsBoolean(), States.isGlazing(state), at + " is_glazing");
        assertEquals(r.get("is_scaffolding").getAsBoolean(), States.isScaffolding(state), at + " is_scaffolding");
        assertEquals(r.get("is_solid").getAsBoolean(), States.isSolid(state, FACTS), at + " is_solid");
        assertEquals(r.get("sturdy_up").getAsBoolean(), States.sturdyUp(state, FACTS), at + " sturdy_up");
        assertEquals(r.get("template_passable").getAsBoolean(), States.templatePassable(state, FACTS), at + " passable");
        assertEquals(r.get("template_passable_no_facts").getAsBoolean(),
            States.templatePassable(state, BlockFacts.empty()), at + " passable without facts");

        String kind = States.supportKind(bs, FACTS);
        assertEquals(str(r.get("support_kind")), kind, at + " support_kind");
        Cell sup = kind == null ? null : States.supportCell(kind, bs, new Cell(0, 0, 0));
        JsonElement off = r.get("support_cell_offset");
        assertEquals(off.isJsonNull() ? null : new Cell(off.getAsJsonArray().get(0).getAsInt(),
            off.getAsJsonArray().get(1).getAsInt(), off.getAsJsonArray().get(2).getAsInt()), sup, at + " support cell");
        assertEquals(r.get("gravity").getAsBoolean(), fact.gravity(), at);
        assertEquals(str(r.get("needs_support_fact")), fact.needsSupport(), at);

        if (!tended) {
            ItemCount item = Materials.itemForState(state, FACTS);
            JsonElement want = r.get("item_for_state");
            if (want.isJsonNull()) {
                assertEquals(null, item, at + " item_for_state");
            } else {
                assertEquals(want.getAsJsonArray().get(0).getAsString(), item.item(), at);
                assertEquals(want.getAsJsonArray().get(1).getAsInt(), item.count(), at);
            }
            assertEquals(ordered(r.getAsJsonObject("cost")), ordered(Materials.cost(state, FACTS)), at + " cost");
            StateMaterials sm = Materials.stateMaterials(state, FACTS);
            JsonObject wantSm = r.getAsJsonObject("state_materials");
            assertEquals(ordered(wantSm.getAsJsonObject("items")), ordered(sm.items()), at + " state_materials");
            JsonElement flag = wantSm.get("flag");
            if (flag.isJsonNull()) {
                assertEquals(null, sm.flag(), at + " flag");
            } else {
                assertEquals(flag.getAsJsonObject().get("reason").getAsString(), sm.flag().reason(), at);
                assertEquals(flag.getAsJsonObject().get("how").getAsString(), sm.flag().how(), at);
            }

            assertEquals(r.get("is_structure").getAsBoolean(), States.isStructure(state), at + " is_structure");
            assertEquals(r.get("is_detail").getAsBoolean(), States.isDetail(state), at + " is_detail");
            // Python asked for the bend and the slope of a rail, which no click gives
            boolean bends = ident.endsWith("rail") && !bs.property("shape").matches("north_south|east_west");
            if (!bends) assertEquals(r.get("place_state").getAsString(), States.placeState(state), at + " place_state");
        }
        var ignored = new TreeSet<>(strings(r.getAsJsonArray("ignored_properties")));
        // Python filled nothing: what use changes (#106) came later. StatesTest covers it.
        ignored.addAll(inUse(ident));
        assertEquals(ignored, new TreeSet<>(States.ignoredFor(state)), at + " ignored");
        assertTrue(States.same(state, state), at + " same_as_self");

        // Python wanted a piston's arm built, which only power puts there (#111). StatesTest covers it.
        boolean arm = ident.equals("minecraft:piston_head");
        // Python never poured: it left water, lava and waterlogging alone. StatesTest covers those targets.
        boolean poured = States.isWet(state);
        for (JsonElement c : r.getAsJsonArray("classify_vs_current")) {
            if (poured || tended || arm) {
                break;
            }
            JsonArray row = c.getAsJsonArray();
            String current = str(row.get(0));
            // Python dug out the grass that spreads over dirt by itself (#108). StatesTest covers it.
            if (ident.equals("minecraft:dirt") && current != null && current.startsWith("minecraft:grass_block")) continue;
            assertEquals(Verdict.valueOf(row.get(1).getAsString().toUpperCase()),
                States.classify(state, current, false), at + " vs " + current);
            assertEquals(Verdict.valueOf(row.get(2).getAsString().toUpperCase()),
                States.classify(state, current, true), at + " keep_existing vs " + current);
        }
        for (JsonElement c : r.getAsJsonObject("classify_vs_other_property_values").getAsJsonArray("rows")) {
            if (arm) break;
            JsonArray row = c.getAsJsonArray();
            String current = row.get(2).getAsString();
            // Python called an open barrel, a lit furnace and the first half of a double chest wrong.
            boolean firstHalf = ident.endsWith("chest") && "single".equals(States.parse(current).property("type"));
            if (inUse(ident).contains(row.get(0).getAsString()) || firstHalf) {
                assertTrue(States.same(state, current), at + " same " + current);
                assertEquals(Verdict.OK, States.classify(state, current, false), at + " classify " + current);
                continue;
            }
            // Python took a rail out that lay another way than drawn, and laid it the same way again (#111): the order of the rails sees to it now
            if (ident.endsWith("rail") && row.get(0).getAsString().equals("shape")) {
                assertTrue(States.same(state, current), at + " same " + current);
                continue;
            }
            assertEquals(row.get(3).getAsBoolean(), States.same(state, current), at + " same " + current);
            if (!poured && !tended) {
                assertEquals(Verdict.valueOf(row.get(4).getAsString().toUpperCase()),
                    States.classify(state, current, false), at + " classify " + current);
            }
        }
        for (JsonElement c : r.getAsJsonObject("use_item").getAsJsonArray("rows")) {
            JsonArray row = c.getAsJsonArray();
            UseFix fix = States.useItem(state, row.get(0).getAsString());
            assertEquals(row.get(1).getAsBoolean(), fix.fixes(), at + " use vs " + row.get(0));
            assertEquals(str(row.get(2)), fix.item(), at + " use item vs " + row.get(0));
        }

        JsonObject cg = r.getAsJsonObject("click_gives");
        JsonArray fractions = cg.getAsJsonArray("fractions");
        for (Map.Entry<String, JsonElement> face : cg.getAsJsonObject("faces").entrySet()) {
            for (int i = 0; i < fractions.size(); i++) {
                assertEquals(face.getValue().getAsJsonArray().get(i).getAsBoolean(),
                    ClickFace.gives(state, face.getKey(), fractions.get(i).getAsDouble()),
                    at + " click " + face.getKey() + " " + fractions.get(i));
            }
        }
        JsonElement half = r.get("half_of_double_vs");
        if (!half.isJsonNull()) {
            for (Map.Entry<String, JsonElement> e : half.getAsJsonObject().entrySet()) {
                assertEquals(e.getValue().getAsBoolean(), States.halfOfDouble(state, e.getKey()), at + " half of " + e.getKey());
            }
        }
    }
}
