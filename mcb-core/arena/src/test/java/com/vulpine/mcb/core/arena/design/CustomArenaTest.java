package com.vulpine.mcb.core.arena.design;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanJson;
import com.vulpine.mcb.core.arena.plan.PlanValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The custom arena: the form's numbers in, the plan the Python designer made out, and never one the validator refuses. */
class CustomArenaTest {
    private static JsonObject golden() {
        return Golden.files().json("arena/custom.json.gz").getAsJsonObject();
    }

    private static JsonObject params(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static Plan plan(String text) {
        return Designs.build(Designs.CUSTOM, params(text));
    }

    private static String refusal(String text) {
        DesignException error = assertThrows(DesignException.class, () -> plan(text), text);
        assertEquals("bad_params", error.reason(), text);
        return error.detail();
    }

    /** What the Python refused and this takes: teams over twelve, and rooms too small for them or for mobs twelve blocks off. */
    private static final List<String> LIFTED = List.of("per_team must be", "depth is too small", "width is too small for mob spawns");

    /**
     * What is drawn, before {@link StartPads} adds the other teams. Where the validator took the Python's plan, the plan is the same. Where it refused it (a dark corner, or a gallery
     * that saw no pad or spawn), only lamps were added, the spectator moved, or cover taken away.
     */
    @Test
    void everyFormMakesThePlanOrTheRefusalThePythonMade() {
        int same = 0, mended = 0, refusals = 0, lifted = 0;
        for (JsonElement e : golden().getAsJsonArray("cases")) {
            JsonObject c = e.getAsJsonObject();
            JsonObject form = c.getAsJsonObject("params").deepCopy();
            if (!form.has("per_team")) form.addProperty("per_team", 2);  // the form's usual then
            String params = form.toString();
            if (c.has("error") && LIFTED.stream().anyMatch(c.get("error").getAsString()::startsWith) && takes(params)) {
                assertEquals(List.of(), PlanValidator.validate(plan(params)), params);
                lifted++;
                continue;
            }
            if (c.has("error")) {
                assertEquals(c.get("error").getAsString().replace("1..12", "1..32"), refusal(params), params);
                refusals++;
                continue;
            }
            Plan python = PlanJson.parse(c.getAsJsonObject("plan")), java = Designs.drawn(Designs.CUSTOM, params(params));
            assertEquals(List.of(), PlanValidator.validate(java), params);
            if (PlanValidator.validate(python).isEmpty()) {
                assertEquals(python, java, params);
                same++;
            } else {
                assertEquals(python.teams(), java.teams(), params);
                assertEquals(python.mobSpawns(), java.mobSpawns(), params);
                mended++;
            }
        }
        assertEquals(List.of(73, 18, 45), List.of(same, mended, refusals + lifted));
        assertTrue(lifted > 0);
    }

    private static boolean takes(String params) {
        try {
            plan(params);
            return true;
        } catch (DesignException refused) {
            return false;
        }
    }

    /** Forms across every size, team, mob count and cover: whatever the form can make, the mod will build. */
    @Test
    void whateverTheFormMakesPassesTheValidator() {
        Random random = new Random(7);
        List<String> forms = new ArrayList<>();
        for (String cover : CustomSpec.COVERS) {
            for (int depth : new int[] {16, 40}) {
                for (int height : new int[] {11, 24}) {
                    forms.add(form(cover, 60, depth, height, 1, 0));
                    forms.add(form(cover, 20, depth, height, 1, 0));
                }
            }
        }
        for (int i = 0; i < 400; i++) {
            forms.add(form(CustomSpec.COVERS.get(random.nextInt(4)), 20 + random.nextInt(41), 16 + random.nextInt(25),
                    11 + random.nextInt(14), 1 + random.nextInt(32), random.nextInt(3) == 0 ? 0 : random.nextInt(61)));
        }
        AtomicInteger made = new AtomicInteger();
        List<String> refused = forms.parallelStream().map(form -> {
            Plan plan;
            try {
                plan = plan(form);
            } catch (DesignException tooSmall) {
                assertEquals("bad_params", tooSmall.reason(), form);
                return "";
            }
            made.incrementAndGet();
            List<String> problems = PlanValidator.validate(plan);
            return problems.isEmpty() ? "" : form + ": " + problems;
        }).filter(line -> !line.isEmpty()).toList();
        assertEquals(List.of(), refused);
        assertTrue(made.get() > 200, made + " plans made");
    }

    private static String form(String cover, int width, int depth, int height, int perTeam, int mobs) {
        return String.format("{\"name\":\"s%d_%d_%d_%d_%d\",\"width\":%d,\"depth\":%d,\"height\":%d,\"per_team\":%d,\"mobs\":%d,"
                + "\"cover\":\"%s\"}", width, depth, height, perTeam, mobs, width, depth, height, perTeam, mobs, cover);
    }

    @Test
    void theFormsOptionsAreTheOnesThePythonGave() {
        JsonObject want = golden().getAsJsonObject("options").deepCopy();
        want.getAsJsonObject("limits").add("per_team", JsonParser.parseString("[1,32]"));  // was 12 a team, two unless asked
        want.getAsJsonObject("defaults").addProperty("per_team", 8);
        assertEquals(want.toString(), CustomSpec.options().toString());
    }

    @Test
    void theSeedMovesTheCoverAndTheNameIsTheDefaultSeed() {
        String form = "{\"name\":\"pit\",\"cover\":\"mixed\",\"width\":60,\"depth\":40";
        assertEquals(plan(form + "}"), plan(form + "}"));
        assertNotEquals(plan(form + ",\"seed\":1}").fills(), plan(form + ",\"seed\":2}").fills());
    }

    @Test
    void aFieldTheFormDoesNotHaveIsRefused() {
        assertEquals("custom has no parameter colour", refusal("{\"name\":\"pit\",\"colour\":\"red\"}"));
    }

    @Test
    void everyBuiltInArenaNameIsReserved() {
        for (String name : Designs.NAMES) {
            assertTrue(refusal("{\"name\":\"" + name + "\"}").contains("built-in arena name"), name);
        }
        assertTrue(refusal("{\"name\":\"lobby\"}").contains("built-in arena name"));
    }

    @Test
    void aCustomArenaIsNotOneOfTheShippedDesigns() {
        assertTrue(!Designs.NAMES.contains(Designs.CUSTOM), "it has no plan file of its own");
        assertTrue(Designs.description(Designs.CUSTOM).length() > 10);
    }
}
