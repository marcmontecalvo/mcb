package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.arena.ArenaFail;
import com.vulpine.mcb.arena.ArenaKits;
import com.vulpine.mcb.arena.ArenaRequests;
import com.vulpine.mcb.core.arena.kit.KitLibrary;
import com.vulpine.mcb.core.arena.kit.Limits;
import com.vulpine.mcb.core.arena.kit.RolePresets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** The arena kit ops and the kits/roles config of arena_start and arena_kit: requests, the library ops, the plan. */
public final class ArenaKitsTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }

    private static ArenaFail rejects(Runnable run, String reason, String label) {
        try { run.run(); }
        catch (ArenaFail fail) {
            check(fail.reason.equals(reason), label + " -> " + fail.reason + ": " + fail.getMessage());
            return fail;
        }
        throw new AssertionError("accepted: " + label);
    }

    private static final String SWORD = "[{\"item\":\"minecraft:iron_sword\",\"count\":1}]";
    private static final String START = "{\"name\":\"vault\",\"mode\":\"teams\",";

    public static void main(String[] args) throws Exception {
        startRequests();
        kitRequests();
        kitsRequests();
        library();
        plan();
        openLibrary();
        giveLimits();
        System.out.println("ArenaKitsTest ok");
    }

    private static void startRequests() {
        var plain = ArenaRequests.parseStart(json(START + "\"teams\":{\"red\":[\"A\"],\"blue\":[\"B\"]}}"));
        check(plain.kits() == null && plain.roles() == null, "a match without kits or roles has neither");

        var both = ArenaRequests.parseStart(json(START + "\"teams\":{\"red\":[\"A\"],\"blue\":[\"B\"]},"
                + "\"kits\":{\"mode\":\"everyone_random\",\"reroll_on_respawn\":true,\"pool\":[\"fighter\",\"tank\"],\"seed\":7},"
                + "\"roles\":{\"preset\":\"raid\",\"players\":{\"A\":\"medic\"}}}"));
        check(both.kits().mode().equals("everyone_random") && both.kits().rerollOnRespawn(), "the kits config is read");
        check(both.kits().seed() == 7L && both.kits().pool().equals(List.of("fighter", "tank")), "the seed and pool are read");
        check(both.roles().preset().equals("raid") && both.roles().players().get("A").equals("medic"), "the roles are read");

        rejects(() -> ArenaRequests.parseStart(json(START + "\"kits\":{\"kit\":\"fighter\"}}")), "bad_request",
                "the kits config needs a mode");
        rejects(() -> ArenaRequests.parseStart(json(START + "\"kits\":{\"mode\":\"uniform\",\"flavour\":1}}")),
                "bad_request", "an unknown kits field is refused");
        rejects(() -> ArenaRequests.parseStart(json(START + "\"roles\":{\"players\":{\"A\":\"jester\"}}}")),
                "invalid_roles", "an unknown role is refused with the core's code");
        rejects(() -> ArenaRequests.parseStart(json(START + "\"kits\":\"fighter\"}")), "bad_request",
                "kits must be an object");
    }

    private static void kitRequests() {
        var raw = ArenaRequests.parseKit(json("{\"players\":[\"A\"],\"kit\":{\"give\":[]}}"));
        check(raw.kit() != null && raw.kits() == null && raw.roles() == null, "a raw kit still parses");

        var config = ArenaRequests.parseKit(json("{\"players\":[\"A\",\"B\"],\"kits\":{\"mode\":\"uniform\",\"kit\":\"fighter\"}}"));
        check(config.kit() == null && config.kits().kit().equals("fighter"), "a kits config stands without a raw kit");

        var roles = ArenaRequests.parseKit(json("{\"players\":[\"A\"],\"roles\":{\"players\":{\"A\":\"striker\"}}}"));
        check(roles.roles().players().get("A").equals("striker"), "a roles config stands without a raw kit");

        rejects(() -> ArenaRequests.parseKit(json("{\"players\":[\"A\"]}")), "bad_request", "a kit needs a kit, kits or roles");
        rejects(() -> ArenaRequests.parseKit(json("{\"players\":[\"A\"],\"kit\":{\"give\":[]},"
                + "\"kits\":{\"mode\":\"uniform\",\"kit\":\"fighter\"}}")), "bad_request", "a raw kit and a kits config do not mix");
        rejects(() -> ArenaRequests.parseKit(json("{\"players\":[\"A\"],\"kit\":{\"fly\":true}}")), "bad_request",
                "an unknown raw kit field is refused");
    }

    private static void kitsRequests() {
        check(ArenaRequests.parseKits(json("{\"action\":\"list\"}")).action().equals("list"), "list needs nothing else");
        var list = ArenaRequests.parseKits(json("{\"action\":\"list\",\"catalog\":true,\"include_compiled\":false}"));
        check(list.catalog() && !list.includeCompiled(), "list reads catalog and include_compiled");
        check(ArenaRequests.parseKits(json("{\"action\":\"list\"}")).includeCompiled(), "the give list is included by default");
        check(ArenaRequests.parseKits(json("{\"action\":\"get\",\"id\":\"fighter\"}")).id().equals("fighter"), "get reads the id");
        check(ArenaRequests.parseKits(json("{\"action\":\"catalog\"}")).action().equals("catalog"), "catalog needs nothing else");
        check(ArenaRequests.parseKits(json("{\"action\":\"create\",\"kit\":{\"name\":\"X\",\"items\":[]}}")).kit() != null,
                "create reads the kit");
        check(ArenaRequests.parseKits(json("{\"action\":\"check\",\"kit\":{\"name\":\"X\",\"items\":[]}}")).kit() != null,
                "check reads the kit");
        check(ArenaRequests.parseKits(json("{\"action\":\"update\",\"id\":\"x\",\"kit\":{}}")).id().equals("x"), "update reads id and kit");
        var dup = ArenaRequests.parseKits(json("{\"action\":\"duplicate\",\"id\":\"fighter\",\"name\":\"Mine\",\"new_id\":\"mine\","
                + "\"description\":\"d\",\"tweak\":{\"remove_items\":[\"minecraft:shield\"]}}"));
        check(dup.name().equals("Mine") && dup.newId().equals("mine") && dup.description().equals("d"), "duplicate reads its names");
        check(dup.tweak().removeItems().equals(List.of("minecraft:shield")), "duplicate reads the tweak");
        check(ArenaRequests.parseKits(json("{\"action\":\"duplicate\",\"id\":\"fighter\"}")).tweak().isEmpty(),
                "no tweak is an empty tweak");

        rejects(() -> ArenaRequests.parseKits(json("{}")), "bad_request", "an action is required");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"burn\"}")), "bad_request", "an unknown action is refused");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"get\"}")), "bad_request", "get needs an id");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"delete\"}")), "bad_request", "delete needs an id");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"create\"}")), "bad_request", "create needs a kit");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"check\",\"kit\":[]}")), "bad_request", "the kit is an object");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"update\",\"kit\":{}}")), "bad_request", "update needs an id");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"list\",\"id\":\"x\"}")), "bad_request", "list takes no id");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"list\",\"colour\":1}")), "bad_request", "an unknown field is refused");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"duplicate\",\"id\":\"fighter\",\"tweak\":[]}")),
                "bad_request", "a bad tweak is a bad request");
        rejects(() -> ArenaRequests.parseKits(json("{\"action\":\"list\",\"catalog\":\"yes\"}")), "bad_request",
                "catalog is true or false");
    }

    private static KitLibrary library(Path dir) {
        return new KitLibrary(dir.resolve("kits.json"));
    }

    private static JsonObject op(KitLibrary lib, String request) {
        var data = ArenaKits.run(lib, ArenaRequests.parseKits(json(request)));
        var out = new JsonObject();
        var gson = new com.google.gson.Gson();
        data.forEach((k, v) -> out.add(k, gson.toJsonTree(v)));
        return out;
    }

    private static void library() throws Exception {
        var dir = Files.createTempDirectory("arena-kits");
        var lib = library(dir);

        var list = op(lib, "{\"action\":\"list\"}");
        check(list.getAsJsonArray("kits").size() == 10 && !list.has("catalog"), "ten built-in kits, no catalog unless asked");
        check(list.getAsJsonArray("kits").get(0).getAsJsonObject().has("compiled"), "the give list is in each kit");
        var slim = op(lib, "{\"action\":\"list\",\"catalog\":true,\"include_compiled\":false}");
        check(slim.has("catalog") && !slim.getAsJsonArray("kits").get(0).getAsJsonObject().has("compiled"),
                "catalog on request, give list off on request");
        check(op(lib, "{\"action\":\"catalog\"}").getAsJsonObject("catalog").has("items"), "the catalog action returns the catalog");

        var created = op(lib, "{\"action\":\"create\",\"kit\":{\"name\":\"Mine\",\"items\":" + SWORD + "}}").getAsJsonObject("kit");
        check(created.get("id").getAsString().equals("mine") && !created.get("builtin").getAsBoolean(), "create saves a custom kit");
        check(op(lib, "{\"action\":\"get\",\"id\":\"mine\"}").getAsJsonObject("kit").get("name").getAsString().equals("Mine"),
                "get reads it back");
        check(op(lib, "{\"action\":\"list\"}").getAsJsonArray("kits").size() == 11, "the list holds the new kit");

        var updated = op(lib, "{\"action\":\"update\",\"id\":\"mine\",\"kit\":{\"name\":\"Mine 2\",\"items\":" + SWORD + "}}");
        check(updated.getAsJsonObject("kit").get("name").getAsString().equals("Mine 2"), "update changes the kit");

        var copy = op(lib, "{\"action\":\"duplicate\",\"id\":\"mine\",\"name\":\"Copy\",\"new_id\":\"copy\"}");
        check(copy.getAsJsonObject("kit").get("id").getAsString().equals("copy"), "duplicate saves the copy");
        var tweaked = op(lib, "{\"action\":\"duplicate\",\"id\":\"mine\",\"name\":\"Axe\",\"tweak\":{\"replace_items\":"
                + "{\"minecraft:iron_sword\":{\"item\":\"minecraft:iron_axe\",\"count\":1}}}}").getAsJsonObject("kit");
        check(tweaked.getAsJsonArray("items").get(0).getAsJsonObject().get("item").getAsString().equals("minecraft:iron_axe"),
                "a duplicate applies the tweak");

        var checkOut = op(lib, "{\"action\":\"check\",\"kit\":{\"name\":\"Probe\",\"items\":" + SWORD + "}}");
        check(checkOut.get("valid").getAsBoolean() && checkOut.has("power") && checkOut.has("compiled")
                && checkOut.getAsJsonObject("kit").get("name").getAsString().equals("Probe"), "check reports power and the give list");
        check(op(lib, "{\"action\":\"list\"}").getAsJsonArray("kits").size() == 13, "check saves nothing");

        check(op(lib, "{\"action\":\"delete\",\"id\":\"copy\"}").get("deleted").getAsString().equals("copy"), "delete names the kit");

        var illegal = "{\"name\":\"Bad\",\"items\":[{\"item\":\"minecraft:iron_sword\",\"count\":1,"
                + "\"enchantments\":{\"minecraft:sharpness\":9}}]}";
        var refused = rejects(() -> op(lib, "{\"action\":\"create\",\"kit\":" + illegal + "}"), "invalid_kit",
                "an illegal enchantment is refused with the mod's reason");
        check(!refused.issues.isEmpty(), "the refusal lists every problem");
        rejects(() -> op(lib, "{\"action\":\"check\",\"kit\":" + illegal + "}"), "invalid_kit", "check refuses it too");
        rejects(() -> op(lib, "{\"action\":\"update\",\"id\":\"fighter\",\"kit\":{\"name\":\"X\",\"items\":" + SWORD + "}}"),
                "readonly_builtin", "a built-in kit cannot be changed");
        rejects(() -> op(lib, "{\"action\":\"delete\",\"id\":\"fighter\"}"), "readonly_builtin", "a built-in kit cannot be deleted");
        rejects(() -> op(lib, "{\"action\":\"get\",\"id\":\"ghost\"}"), "not_found", "an unknown kit is not found");
        rejects(() -> op(lib, "{\"action\":\"create\",\"kit\":{\"id\":\"mine\",\"name\":\"Again\",\"items\":" + SWORD + "}}"),
                "duplicate_id", "an id in use is refused");
    }

    private static void plan() throws Exception {
        var dir = Files.createTempDirectory("arena-kits-plan");
        var lib = library(dir);
        var teams = Map.<String, List<String>>of();
        var players = List.of("Alice", "Bob", "Cleo");

        var kits = json("{\"mode\":\"everyone_random\",\"reroll_on_respawn\":true,\"seed\":42}");
        var request = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"participants\":[\"Alice\",\"Bob\",\"Cleo\"],\"kits\":" + kits + "}")).kits();
        var plan = ArenaKits.plan(lib, request, null, players, teams);
        check(plan != null && plan.players().containsAll(players), "everyone in the match is in the plan");
        check(plan.giveFor("Alice") != null && !plan.giveFor("Alice").isEmpty(), "a rolled player has a give list");
        check(plan.toJson().get("seed").getAsLong() == 42L, "the plan reports the seed");
        var again = ArenaKits.plan(lib, request, null, players, teams);
        check(again.kitIdFor("Bob").equals(plan.kitIdFor("Bob")), "the same seed rolls the same kits");
        check(plan.reroll(lib, "Alice", 1) != null, "a returning player is rerolled");

        check(ArenaKits.plan(lib, null, null, players, teams) == null, "no kits and no roles is no plan");

        var roles = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"participants\":[\"Alice\"],\"roles\":{\"preset\":\"raid\",\"players\":{\"Alice\":\"medic\"}}}")).roles();
        var rolePlan = ArenaKits.plan(lib, null, roles, players, teams);
        check(rolePlan.kitIdFor("Alice").equals("role:medic") && !rolePlan.giveFor("Alice").isEmpty(),
                "a role preset from the bundled presets dresses the player");
        check(rolePlan.giveFor("Bob") == null, "a player with no role and no kits is left alone");

        var stranger = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"participants\":[\"Alice\"],\"roles\":{\"preset\":\"raid\",\"players\":{\"Zed\":\"medic\"}}}")).roles();
        rejects(() -> ArenaKits.plan(lib, null, stranger, players, teams), "unknown_player", "a role for someone not in the match");
        var ghost = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"participants\":[\"Alice\"],\"roles\":{\"preset\":\"nope\",\"players\":{\"Alice\":\"medic\"}}}")).roles();
        rejects(() -> ArenaKits.plan(lib, null, ghost, players, teams), "unknown_preset", "an unknown preset");
        var missing = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"participants\":[\"Alice\"],\"kits\":{\"mode\":\"uniform\",\"kit\":\"ghost\"}}")).kits();
        rejects(() -> ArenaKits.plan(lib, missing, null, players, teams), "not_found", "a uniform kit that does not exist");
        var oddMode = ArenaRequests.parseStart(json("{\"name\":\"v\",\"mode\":\"waves\",\"waves\":[{\"mobs\":{\"minecraft:zombie\":1}}],"
                + "\"participants\":[\"Alice\"],\"kits\":{\"mode\":\"nope\"}}")).kits();
        rejects(() -> ArenaKits.plan(lib, oddMode, null, players, teams), "invalid_mode", "an unknown kit mode");

        RolePresets.Source custom = ref -> "{\"roles\":{\"medic\":[{\"item\":\"minecraft:iron_sword\",\"count\":1}]}}";
        check(ArenaKits.plan(lib, null, roles, players, teams, custom).giveFor("Alice").size() == 1, "a plan can read another source");
    }

    private static void openLibrary() throws Exception {
        var dir = Files.createTempDirectory("arena-kits-open");
        var world = dir.resolve("world");
        Files.createDirectories(world);
        var viaProperty = ArenaKits.open(dir.resolve("custom.json").toString(), world);
        check(viaProperty.path().equals(dir.resolve("custom.json")), "-Dmcb.arena.kits names the store");
        var fallback = ArenaKits.open(null, world);
        check(fallback.path().equals(world.resolve("mcb_arena_kits.json")), "without the property the store is in the world");
        check(ArenaKits.open("  ", world).path().equals(world.resolve("mcb_arena_kits.json")), "a blank property is none");
    }

    private static void giveLimits() {
        var ok = TrialLogic.parse(json("{\"give\":[{\"item\":\"minecraft:iron_sword\",\"count\":1}]}")).give();
        KitGive.check(ok, Limits.GIVE_LIST);
        var many = TrialLogic.parse(json("{\"give\":[{\"item\":\"minecraft:arrow\",\"count\":64},"
                + "{\"item\":\"minecraft:arrow\",\"count\":64},{\"item\":\"minecraft:arrow\",\"count\":64}]}")).give();
        try {
            KitGive.check(many, Limits.GIVE_LIST);
            throw new AssertionError("192 arrows passed the give list limits");
        } catch (BodyActions.Fail fail) {
            check(fail.getMessage().equals("kit_cap_exceeded"), "the first issue's code is the reason");
        }
        KitGive.check(many, Limits.ROLE_PRESET);
        check(KitGive.entries(ok).get(0).item().equals("minecraft:iron_sword"), "gives convert to kit entries");
    }
}
