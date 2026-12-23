package com.vulpine.mcb.body;

import com.google.gson.JsonParser;

public final class TrialLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static TrialLogic.Trial parse(String json) {
        return TrialLogic.parse(JsonParser.parseString(json).getAsJsonObject());
    }

    private static void rejects(String json, String reason) {
        try { parse(json); }
        catch (BodyActions.Fail fail) { check(fail.getMessage().equals(reason), json + " -> " + fail.getMessage()); return; }
        throw new AssertionError("accepted " + json);
    }

    public static void main(String[] args) {
        var none = parse("{}");
        check(none.clear() == 0 && !none.clearInventory() && !none.heal() && none.time() == null, "defaults do nothing");
        check(none.give().isEmpty() && none.summon().isEmpty(), "nothing given or summoned");
        check(!none.wear() && parse("{\"wear\":true}").wear(), "wear puts the kit's gear on before the summon");
        rejects("{\"wear\":1}", "bad_request");

        var full = parse("{\"clear\":32,\"clear_inventory\":true,\"heal\":true,\"time\":18000,"
                + "\"give\":[{\"item\":\"minecraft:iron_sword\",\"count\":1},{\"item\":\"minecraft:arrow\",\"count\":64}],"
                + "\"summon\":[{\"type\":\"minecraft:zombie\",\"offset\":[8,0,-2],\"helmet\":true},"
                + "{\"type\":\"minecraft:pig\",\"offset\":[-3,0,0]}]}");
        check(full.clear() == 32 && full.clearInventory() && full.heal() && full.time() == 18000, "flags and time");
        check(full.give().size() == 2 && full.give().get(1).item().equals("minecraft:arrow")
                && full.give().get(1).count() == 64, "items in order");
        var zombie = full.summon().get(0);
        check(zombie.type().equals("minecraft:zombie") && zombie.dx() == 8 && zombie.dy() == 0 && zombie.dz() == -2
                && zombie.helmet(), "summon with offset and a helmet (undead do not burn by day)");
        check(!full.summon().get(1).helmet(), "helmet off by default");
        check(!full.surface() && !none.surface(), "the body stays where it is by default");
        check(parse("{\"surface\":true}").surface(), "surface: the scene starts on open ground");
        rejects("{\"surface\":\"yes\"}", "bad_request");

        // where a summon stands: on its column's ground with surface, else level with the body
        check(TrialLogic.summonY(true, 71, 0, 77) == 77, "surface: the summon column's ground");
        check(TrialLogic.summonY(true, 71, 2, 77) == 79, "surface: dy above that ground");
        check(TrialLogic.summonY(false, 71, 0, 77) == 71, "no surface: the body's feet level");
        check(TrialLogic.summonY(false, 71, -1, 77) == 70, "no surface: dy from the feet");

        // distance instead of an offset: anywhere about that far, in sight, on ground level with the body
        var seen = parse("{\"summon\":[{\"type\":\"minecraft:skeleton\",\"distance\":8}]}").summon().get(0);
        check(seen.distance() == 8 && seen.dx() == 0 && seen.dz() == 0, "a distance summon has no offset");
        check(full.summon().get(0).distance() == null, "an offset summon has no distance");
        rejects("{\"summon\":[{\"type\":\"minecraft:zombie\",\"distance\":8,\"offset\":[8,0,0]}]}", "bad_request");
        rejects("{\"summon\":[{\"type\":\"minecraft:zombie\",\"distance\":1}]}", "bad_request");
        rejects("{\"summon\":[{\"type\":\"minecraft:zombie\",\"distance\":33}]}", "bad_request");
        var ring = TrialLogic.ring(8);
        check(ring.get(0)[0] == 8 && ring.get(0)[1] == 0, "east first, where an offset summon stood");
        var keys = new java.util.HashSet<Long>();
        for (int[] c : ring) {
            check(keys.add(((long) c[0] << 32) ^ (c[1] & 0xffffffffL)), "no cell twice");
            double r = Math.hypot(c[0], c[1]);
            check(r >= 5.5 && r <= 10.5, "every cell within two blocks of the distance: " + r);
        }
        check(ring.size() >= 48, "several rings of headings: " + ring.size());
        check(Math.abs(Math.hypot(ring.get(15)[0], ring.get(15)[1]) - 8) <= 0.75, "the exact distance all round first");
        check(TrialLogic.ring(2).stream().allMatch(c -> Math.hypot(c[0], c[1]) >= 1.5), "never on the body");
        check(TrialLogic.level(71, 71) && TrialLogic.level(71, 72) && TrialLogic.level(71, 70), "a step is level");
        check(!TrialLogic.level(71, 73) && !TrialLogic.level(71, 69), "a rise or a drop is not");

        // structured fields only: never a command string
        rejects("{\"clear\":-1}", "bad_request"); rejects("{\"clear\":49}", "bad_request");
        rejects("{\"time\":24000}", "bad_request"); rejects("{\"time\":-1}", "bad_request");
        rejects("{\"heal\":1}", "bad_request"); rejects("{\"give\":{}}", "bad_request");
        rejects("{\"give\":[{\"item\":\"minecraft:stone\",\"count\":0}]}", "bad_request");
        rejects("{\"give\":[{\"item\":\"minecraft:stone\",\"count\":257}]}", "bad_request");
        rejects("{\"give\":[{\"item\":\"stone; op me\",\"count\":1}]}", "bad_request");
        rejects("{\"give\":[{\"item\":\"minecraft:stone\"}]}", "bad_request");
        // an item may carry enchantments by id and level (a trident's Loyalty)
        var loyal = TrialLogic.parse(JsonParser.parseString(
                "{\"give\":[{\"item\":\"minecraft:trident\",\"count\":1,"
                + "\"enchantments\":{\"minecraft:loyalty\":3}}]}").getAsJsonObject());
        check(loyal.give().get(0).enchantments().equals(java.util.Map.of("minecraft:loyalty", 3)), "loyalty III");
        check(full.give().get(0).enchantments().isEmpty(), "no enchantments by default");
        rejects("{\"give\":[{\"item\":\"minecraft:trident\",\"count\":1,\"enchantments\":{\"minecraft:loyalty\":0}}]}",
                "bad_request");
        rejects("{\"give\":[{\"item\":\"minecraft:trident\",\"count\":1,\"enchantments\":{\"minecraft:loyalty\":11}}]}",
                "bad_request");
        rejects("{\"give\":[{\"item\":\"minecraft:trident\",\"count\":1,\"enchantments\":{\"loyalty; op\":1}}]}",
                "bad_request");
        rejects("{\"give\":[{\"item\":\"minecraft:trident\",\"count\":1,\"enchantments\":[1]}]}", "bad_request");
        rejects("{\"give\":[{\"item\":\"minecraft:trident\",\"count\":1,\"enchantments\":{\"a:a\":1,\"a:b\":1,"
                + "\"a:c\":1,\"a:d\":1,\"a:e\":1}}]}", "bad_request");
        // a potion item may name its potion (the registry id; BodyTrial refuses an unknown one as unknown_potion)
        var potions = parse("{\"give\":[{\"item\":\"minecraft:splash_potion\",\"count\":2,"
                + "\"potion\":\"minecraft:strong_healing\"},{\"item\":\"minecraft:potion\",\"count\":1}]}");
        check("minecraft:strong_healing".equals(potions.give().get(0).potion()) && potions.give().get(0).count() == 2,
                "a give with a potion parses");
        check(potions.give().get(1).potion() == null && full.give().get(0).potion() == null, "the potion is optional");
        rejects("{\"give\":[{\"item\":\"minecraft:potion\",\"count\":1,\"potion\":\"heal; op me\"}]}", "bad_request");
        rejects("{\"give\":[{\"item\":\"minecraft:potion\",\"count\":1,\"potion\":7}]}", "bad_request");
        rejects("{\"give\":[{\"item\":\"minecraft:potion\",\"count\":1,\"potion\":\"healing\"}]}", "bad_request");
        rejects("{\"summon\":[{\"type\":\"minecraft:zombie\",\"offset\":[33,0,0]}]}", "bad_request");
        rejects("{\"summon\":[{\"type\":\"minecraft:zombie\",\"offset\":[1,0]}]}", "bad_request");
        rejects("{\"summon\":[{\"type\":\"minecraft:zombie\",\"offset\":[1.5,0,0]}]}", "bad_request");
        rejects("{\"summon\":[{\"type\":\"minecraft:zombie\"}]}", "bad_request");
        rejects("{\"summon\":[{\"type\":\"minecraft:zombie\",\"offset\":[1,0,0],\"nbt\":\"{}\"}]}", "bad_request");
        rejects("{\"command\":\"/op Marc\"}", "bad_request");
        // a boss turns the world over: never summoned by a trial
        rejects("{\"summon\":[{\"type\":\"minecraft:ender_dragon\",\"offset\":[0,10,0]}]}", "not_allowed");
        rejects("{\"summon\":[{\"type\":\"minecraft:wither\",\"offset\":[0,0,5]}]}", "not_allowed");
        var many = new StringBuilder("{\"summon\":[");
        for (int i = 0; i < 9; i++) many.append(i == 0 ? "" : ",").append("{\"type\":\"minecraft:zombie\",\"offset\":[1,0,0]}");
        rejects(many.append("]}").toString(), "bad_request");
        kitPolicy();
        scenes();
        System.out.println("TrialLogicTest ok");
    }

    /** Where the scene is built in the model world: a cell is "x,y,z"; what stood there is "was:x,y,z". */
    private static String key(int x, int y, int z) { return x + "," + y + "," + z; }

    private static String was(String key) { return "was:" + key; }

    private static java.util.Map<String, String> built(java.util.List<TrialScene.Edit> plan) {
        var out = new java.util.HashMap<String, String>();
        for (var e : plan) out.put(key(e.dx(), e.dy(), e.dz()), e.block());
        return out;
    }

    private static void scenes() {
        // the ladder's scene names and the wind push's two: all accepted, the built ones marked
        check(TrialScene.KNOWN.size() == 14 && TrialScene.KNOWN.containsAll(java.util.List.of(
                "flat", "step-4", "pool", "alcove", "nether-flat", "fortress", "end-island", "end-city",
                "water-box", "pit", "warden-box", "end-fight", "corridor", "lava-ring")), "every scene name of the design is known");
        check(TrialScene.BUILT.equals(java.util.List.of("flat", "step-4", "pool", "alcove", "corridor", "lava-ring", "pit")), "the built scenes");
        for (var name : TrialScene.BUILT) {
            check(parse("{\"scene\":\"" + name + "\"}").scene().equals(name), name + " parses");
        }
        check(parse("{}").scene() == null, "no scene field, no scene work");
        check("none".equals(parse("{\"scene\":\"none\"}").scene()), "none restores the last scene and builds nothing");
        for (var name : TrialScene.KNOWN) {
            if (!TrialScene.BUILT.contains(name)) rejects("{\"scene\":\"" + name + "\"}", "scene_not_built_yet");
        }
        rejects("{\"scene\":\"moat\"}", "bad_request");
        rejects("{\"scene\":\"flat; op me\"}", "bad_request");
        rejects("{\"scene\":4}", "bad_request");
        // a dimension past the overworld is named but not built: refused with a reason, never ignored
        parse("{\"dimension\":\"overworld\"}");
        for (var dimension : new String[] {"the_nether", "the_end"}) {
            rejects("{\"dimension\":\"" + dimension + "\"}", "scene_not_built_yet");
        }
        // weather and difficulty are applied the operator's way (the server's own commands): every name is built
        check(parse("{}").weather() == null && parse("{}").difficulty() == null, "unstaged weather and difficulty stay alone");
        for (var weather : new String[] {"clear", "rain", "thunder"}) {
            check(weather.equals(parse("{\"weather\":\"" + weather + "\"}").weather()), weather + " is staged");
        }
        for (var difficulty : new String[] {"normal", "hard"}) {
            check(difficulty.equals(parse("{\"difficulty\":\"" + difficulty + "\"}").difficulty()), difficulty + " is staged");
        }
        check("difficulty hard".equals(TrialLogic.command("difficulty", "hard")), "the difficulty command");
        check("difficulty normal".equals(TrialLogic.command("difficulty", "normal")), "the difficulty command, normal");
        check(("weather rain " + TrialLogic.WEATHER_TICKS).equals(TrialLogic.command("weather", "rain")), "rain is held for the cell");
        check(("weather thunder " + TrialLogic.WEATHER_TICKS).equals(TrialLogic.command("weather", "thunder")), "thunder too");
        check(("weather clear " + TrialLogic.WEATHER_TICKS).equals(TrialLogic.command("weather", "clear")), "so is clear");
        for (var bad : new String[][] {{"difficulty", "peaceful"}, {"weather", "snow"}, {"gamemode", "creative"},
                {"weather", "rain; op x"}}) {
            try { TrialLogic.command(bad[0], bad[1]); throw new AssertionError("built a command for " + bad[0] + " " + bad[1]); }
            catch (BodyActions.Fail fail) { check(fail.getMessage().equals("bad_request"), fail.getMessage()); }
        }
        // natural spawning: a stray slime must not join (or end) the fight that is measured
        check(parse("{}").naturalSpawns() == null, "unstaged natural spawning stays alone");
        check("off".equals(parse("{\"natural_spawns\":\"off\"}").naturalSpawns()), "natural spawning off");
        check("on".equals(parse("{\"natural_spawns\":\"on\"}").naturalSpawns()), "natural spawning back on");
        check("gamerule spawn_mobs false".equals(TrialLogic.command("natural_spawns", "off")), "the rule, off");
        check("gamerule spawn_mobs true".equals(TrialLogic.command("natural_spawns", "on")), "the rule, on");
        rejects("{\"natural_spawns\":\"false\"}", "bad_request");
        rejects("{\"natural_spawns\":true}", "bad_request");
        rejects("{\"dimension\":\"mars\"}", "bad_request");
        rejects("{\"weather\":\"snow\"}", "bad_request");
        rejects("{\"difficulty\":\"peaceful\"}", "bad_request");
        rejects("{\"dimension\":3}", "bad_request");
        // the Python harness stages an empty summon list for the crew's other bots
        check(parse("{\"summon\":[],\"scene\":\"flat\"}").summon().isEmpty(), "an empty summon list is fine");

        // a boss scene only on the play instance
        check(TrialLogic.bossSceneRefusal("play") == null, "the play instance may stage a boss scene");
        check(TrialLogic.bossSceneRefusal("play-boss") == null, "a play-prefixed instance may stage a boss scene");
        for (var other : new String[] {"lab", "arena", "abil", "display", "playground", "", null}) {
            check("not_allowed".equals(TrialLogic.bossSceneRefusal(other)), "boss scene refused on " + other);
        }

        // a boss scene request names its boss; only the wither has a scene so far, and it fights in the pit
        var witherReq = new com.google.gson.JsonObject();
        witherReq.addProperty("boss", "minecraft:wither");
        witherReq.addProperty("op", "boss_scene");
        check("pit".equals(TrialLogic.bossSceneName(witherReq)), "the wither fights in the pit");
        var dragonReq = new com.google.gson.JsonObject();
        dragonReq.addProperty("boss", "minecraft:ender_dragon");
        check("end-island".equals(TrialLogic.bossSceneName(dragonReq)), "the dragon fights on its own island");
        // the natural dragon loads some ticks after the body arrives: only then can it be told dead from unloaded
        check(TrialLogic.dragonStep(true, false, TrialLogic.DRAGON_LOAD_TICKS - 1, false).equals("wait"), "its crystals may still be loading");
        check(TrialLogic.dragonStep(true, false, TrialLogic.DRAGON_LOAD_TICKS, false).equals("ready"), "a live dragon is ready");
        check(TrialLogic.dragonStep(false, false, 9999, false).equals("wait"), "a new End brings its own dragon");
        check(TrialLogic.dragonStep(false, true, TrialLogic.DRAGON_LOAD_TICKS - 1, false).equals("wait"), "it may still be loading");
        check(TrialLogic.dragonStep(false, true, TrialLogic.DRAGON_LOAD_TICKS, false).equals("respawn"), "a killed dragon is called back");
        check(TrialLogic.dragonStep(false, true, 9999, true).equals("wait"), "the call is made once");
        // the game writes a dragon's kill down only when its death has run, 200 ticks after the last hit: one cleared away
        // before that was never killed, and the next dragon comes without the pillars being built again
        check(!TrialLogic.dragonDying(200f, false), "a living dragon stays in its End");
        check(TrialLogic.dragonDying(1f, true), "one flying to the portal to die is as good as dead");
        check(TrialLogic.dragonDying(0f, false), "so is one already dying");
        // a body that died in the End respawns at the world's spawn, far from where the fight took it from
        check(TrialLogic.homeward(true, true).equals("back"), "a body still in the End goes back where it came from");
        check(TrialLogic.homeward(false, true).equals("back"), "so does one that died there and respawned elsewhere");
        check(TrialLogic.homeward(true, false).equals("spawn"), "from the End with nothing remembered: the overworld's spawn");
        check(TrialLogic.homeward(false, false).equals("stay"), "no visit, not in the End: left where it is");
        // the call takes one crystal on each side of the exit portal: a second one on a side outlives the call
        check(TrialLogic.emptyRims(java.util.List.of()).size() == 4, "an empty portal takes four crystals");
        var left = TrialLogic.emptyRims(java.util.List.of(new double[]{3.5, .5}, new double[]{12.5, -39.5}));
        check(left.size() == 3 && left.stream().noneMatch(side -> side[0] == 3), "a side that has its crystal gets no second one");
        check(TrialLogic.onRim(3.5, .5) && TrialLogic.onRim(.5, -2.5), "the portal's own crystals");
        check(!TrialLogic.onRim(12.5, -39.5) && !TrialLogic.onRim(.5, .5), "a pillar's crystal is not the portal's");
        // the pillars stand every 36 degrees at 42 blocks: the body arrives between two of them, on the outermost ground
        var spot = TrialLogic.islandSpot((x, z) -> Math.hypot(x, z) < 50 ? 60 : -64);
        check(spot != null && spot[1] == 60 && Math.hypot(spot[0], spot[2]) > 47 && Math.hypot(spot[0], spot[2]) < 50, "the island's edge");
        for (int k = 0; k < 10; k++) {
            double turn = Math.toRadians(36 * k);
            check(Math.hypot(spot[0] - 42 * Math.cos(turn), spot[2] - 42 * Math.sin(turn)) > 10, "clear of pillar " + k);
        }
        check(TrialLogic.islandSpot((x, z) -> -64) == null, "no island, no spot");
        var zombieReq = new com.google.gson.JsonObject();
        zombieReq.addProperty("boss", "minecraft:zombie");
        try { TrialLogic.bossSceneName(zombieReq); throw new AssertionError("not a boss"); }
        catch (BodyActions.Fail fail) { check(fail.getMessage().equals("bad_request"), fail.getMessage()); }
        try { TrialLogic.bossSceneName(new com.google.gson.JsonObject()); throw new AssertionError("no boss"); }
        catch (BodyActions.Fail fail) { check(fail.getMessage().equals("bad_request"), fail.getMessage()); }
        witherReq.addProperty("summon", "x");
        try { TrialLogic.bossSceneName(witherReq); throw new AssertionError("unknown key"); }
        catch (BodyActions.Fail fail) { check(fail.getMessage().equals("bad_request"), fail.getMessage()); }
        // the pit is a hollow beside the body with a bedrock floor: the rim is level with the body, the middle is below
        var pit = built(TrialScene.plan("pit"));
        check("minecraft:air".equals(pit.get(key(8, -1, 0))), "the pit is open at its middle");
        check("minecraft:bedrock".equals(pit.get(key(8, -3, 0))), "the pit has a bedrock floor");
        check("minecraft:grass_block".equals(pit.get(key(0, -1, 0))), "the body stands on the rim");

        // the pit's ground runs on well past the box: a bot backing off the boss must not walk off a floating island
        for (int d : new int[] {-TrialScene.BOSS_GROUND, TrialScene.BOSS_GROUND}) {
            check("minecraft:grass_block".equals(pit.get(key(d, -1, 0))), "the pit scene has ground out to " + d + " west and east");
            check("minecraft:grass_block".equals(pit.get(key(0, -1, d))), "the pit scene has ground out to " + d + " north and south");
        }
        // the blasts dig past the grass: all the ground down to the floor is the scene's, so the restore fills the craters
        for (int[] at : new int[][] {{0, 0}, {-20, 5}, {30, -30}, {TrialScene.BOSS_GROUND, TrialScene.BOSS_GROUND}}) {
            for (int dy = -3; dy <= -2; dy++)
                check("minecraft:dirt".equals(pit.get(key(at[0], dy, at[1]))), "dirt under the pit's ground at " + at[0] + " " + dy + " " + at[1]);
            check("minecraft:bedrock".equals(pit.get(key(at[0], -4, at[1]))), "a floor no blast breaks at " + at[0] + " " + at[1]);
        }
        // a body in a hollow when the ground comes back is lifted to the first height with room for it
        check(TrialLogic.lift(up -> true, 12) == 0, "a body with room stays put");
        check(TrialLogic.lift(up -> up >= 2, 12) == 2, "a buried body rises to the first free height");
        check(TrialLogic.lift(up -> false, 12) == 0, "no room anywhere: left where it is");
        check(TrialScene.BOSS_GROUND >= 40, "the ground reaches the boss's safe distance plus the retreat margin twice over");

        // every preset: cells distinct by construction, the body's two cells stay free, floor under the body
        for (var name : TrialScene.BUILT) {
            var plan = TrialScene.plan(name);
            var cells = built(plan);
            check(cells.size() == plan.size(), name + ": no cell edited twice");
            check(!plan.isEmpty() && plan.size() <= (name.equals("pit") ? 40000 : 16000), name + ": a bounded plan " + plan.size());
            for (var e : plan) {
                int reach = name.equals("pit") ? TrialScene.BOSS_GROUND : TrialScene.RADIUS;
                check(Math.abs(e.dx()) <= reach && Math.abs(e.dz()) <= reach
                        && e.dy() >= -4 && e.dy() < TrialScene.HEIGHT, name + ": inside the box " + e);
                check(e.block().startsWith("minecraft:"), name + ": a registry id " + e.block());
            }
            check("minecraft:air".equals(cells.get(key(0, 0, 0))) && "minecraft:air".equals(cells.get(key(0, 1, 0))),
                    name + ": the body has room to stand");
            check("minecraft:grass_block".equals(cells.get(key(0, -1, 0))), name + ": level ground under the body");
            check(plan.equals(TrialScene.plan(name)), name + ": the same plan every time");
        }
        // the presets differ from flat only by their features
        var flat = built(TrialScene.plan("flat"));
        check(flat.values().stream().allMatch(b -> b.equals("minecraft:air") || b.equals("minecraft:grass_block")),
                "flat is grass under air");
        var step = built(TrialScene.plan("step-4"));
        check("minecraft:stone".equals(step.get(key(5, 3, 0))) && "minecraft:air".equals(step.get(key(5, 4, 0))),
                "step-4: a stone step four high east of the body");
        check("minecraft:stone".equals(step.get(key(5, 3, 9))) && "minecraft:air".equals(step.get(key(-5, 3, 0))),
                "step-4: across the width, none on the body's side");
        var pool = built(TrialScene.plan("pool"));
        check("minecraft:water".equals(pool.get(key(5, -1, 0))) && "minecraft:water".equals(pool.get(key(5, -2, 0)))
                && "minecraft:stone".equals(pool.get(key(5, -3, 0))), "pool: a 3x3 water pool two deep");
        check("minecraft:stone".equals(pool.get(key(7, -2, 0))) && "minecraft:grass_block".equals(pool.get(key(7, -1, 0))),
                "pool: stone walls so the water holds");
        var alcove = built(TrialScene.plan("alcove"));
        check("minecraft:stone".equals(alcove.get(key(0, 2, 0))) && "minecraft:air".equals(alcove.get(key(0, 1, 0))),
                "alcove: a roof two blocks above the floor over the body");
        check("minecraft:stone".equals(alcove.get(key(2, 0, 2))) && "minecraft:stone".equals(alcove.get(key(-2, 1, -2))),
                "alcove: pillars at the corners");
        var corridor = built(TrialScene.plan("corridor"));
        for (int dx = 0; dx <= TrialScene.RADIUS; dx++) {
            check("minecraft:grass_block".equals(corridor.get(key(dx, -1, 0))) && "minecraft:air".equals(corridor.get(key(dx, 0, 0)))
                    && "minecraft:air".equals(corridor.get(key(dx, 7, 0))), "corridor: an open lane east of the body at " + dx);
            check("minecraft:stone".equals(corridor.get(key(dx, 2, 1))) && "minecraft:stone".equals(corridor.get(key(dx, 0, -1))),
                    "corridor: walled three high on both sides at " + dx);
        }
        check("minecraft:stone".equals(corridor.get(key(-1, 0, 0))) && "minecraft:stone".equals(corridor.get(key(-1, 2, 0))),
                "corridor: closed at the body's back");
        var lava = built(TrialScene.plan("lava-ring"));
        for (int d = -TrialScene.RADIUS; d <= TrialScene.RADIUS; d++) {
            boolean ring = Math.abs(d) >= 5 && Math.abs(d) <= 7;
            for (var at : new String[] {key(d, -1, 0), key(0, -1, d)}) {
                check((ring ? "minecraft:lava" : "minecraft:grass_block").equals(lava.get(at)), "lava-ring: lava 5 to 7 off, all round: " + at);
            }
            if (ring) check("minecraft:stone".equals(lava.get(key(d, -2, 0))), "lava-ring: a stone bed under it");
        }
        check("minecraft:lava".equals(lava.get(key(6, -1, 6))) && "minecraft:grass_block".equals(lava.get(key(4, -1, 4))), "lava-ring: a square ring");
        try { TrialScene.plan("fortress"); throw new AssertionError("planned an unbuilt scene"); }
        catch (BodyActions.Fail fail) { check(fail.getMessage().equals("scene_not_built_yet"), fail.getMessage()); }

        ledger();
        ground();
    }

    /** A trial puts back the ground its fight dug: a shaft left open is a hole the next fight falls into. */
    private static void ground() {
        var cells = TrialScene.ground();
        var keys = new java.util.LinkedHashSet<String>();
        for (var c : cells) check(keys.add(key(c.dx(), c.dy(), c.dz())), "twice " + c);
        for (int dy = -1; dy >= -4; dy--) check(keys.contains(key(0, dy, 0)), "the shaft under the feet, " + dy);
        check(keys.contains(key(20, -3, -20)), "a hole where the fight drifted to");
        check(keys.contains(key(3, 2, 0)), "a block the body placed over the ground");
        // the scene and the ground are one claim: what the scene built and what the fight dug both come back
        var world = new java.util.HashMap<String, String>();
        var plan = TrialScene.plan("alcove");
        var claim = new java.util.ArrayList<String>(keys);
        for (var e : plan) claim.add(key(e.dx(), e.dy(), e.dz()));
        var ledger = new TrialScene.Ledger<String, String>();
        ledger.claim("bot", claim, k -> world.getOrDefault(k, was(k)));
        for (var e : plan) world.put(key(e.dx(), e.dy(), e.dz()), e.block());
        for (int dy = -1; dy >= -3; dy--) world.put(key(0, dy, 0), "minecraft:air");
        for (var back : ledger.release("bot").entrySet()) world.put(back.getKey(), back.getValue());
        for (var k : world.keySet()) check(world.get(k).equals(was(k)), "restored " + k);
    }

    /** Build then restore on a model world: the ledger returns every cell to what stood there. */
    private static void ledger() {
        var world = new java.util.HashMap<String, String>();
        var plan = TrialScene.plan("alcove");
        var cells = new java.util.ArrayList<String>();
        for (var e : plan) cells.add(key(e.dx(), e.dy(), e.dz()));
        var ledger = new TrialScene.Ledger<String, String>();
        java.util.function.Function<String, String> read = k -> world.getOrDefault(k, was(k));
        ledger.claim("bot", cells, read);
        for (var e : plan) world.put(key(e.dx(), e.dy(), e.dz()), e.block());
        check(ledger.has("bot") && world.get(key(0, 2, 0)).equals("minecraft:stone"), "the scene is built");
        for (var back : ledger.release("bot").entrySet()) world.put(back.getKey(), back.getValue());
        check(!ledger.has("bot"), "released");
        for (var k : cells) check(world.get(k).equals(was(k)), "restored " + k);
        check(ledger.release("bot").isEmpty(), "a second release has nothing to give back");

        // two bots whose scenes overlap: the shared cells come back only when the last scene goes
        var shared = java.util.List.of("a", "b", "c");
        var other = java.util.List.of("b", "c", "d");
        var w = new java.util.HashMap<String, String>(java.util.Map.of("a", "A", "b", "B", "c", "C", "d", "D"));
        var l = new TrialScene.Ledger<String, String>();
        l.claim("one", shared, w::get);
        for (var k : shared) w.put(k, "one");
        l.claim("two", other, w::get);
        for (var k : other) w.put(k, "two");
        for (var back : l.release("one").entrySet()) w.put(back.getKey(), back.getValue());
        check(w.get("a").equals("A") && w.get("b").equals("two") && w.get("c").equals("two"),
                "the shared cells stay built for the bot still using them: " + w);
        for (var back : l.release("two").entrySet()) w.put(back.getKey(), back.getValue());
        check(w.equals(java.util.Map.of("a", "A", "b", "B", "c", "C", "d", "D")), "all back to the original: " + w);
        // claiming twice for one owner is a bug in the caller, not a silent leak
        l.claim("one", shared, w::get);
        try { l.claim("one", shared, w::get); throw new AssertionError("double claim"); }
        catch (IllegalStateException expected) { check(expected.getMessage().contains("one"), expected.getMessage()); }
        // a cell listed twice is one cell
        var dup = new TrialScene.Ledger<String, String>();
        dup.claim("x", java.util.List.of("a", "a"), w::get);
        check(dup.release("x").size() == 1, "a repeated cell is restored once");
    }

    private static void acceptsKit(String json) {
        KitGive.check(parse(json).give(), com.vulpine.mcb.core.arena.kit.Limits.GIVE_LIST);
    }

    private static void rejectsKit(String json, String reason) {
        try {
            KitGive.check(parse(json).give(), com.vulpine.mcb.core.arena.kit.Limits.GIVE_LIST);
        } catch (BodyActions.Fail fail) {
            check(fail.getMessage().equals(reason), json + " -> " + fail.getMessage() + " (expected " + reason + ")");
            return;
        }
        throw new AssertionError("accepted illegal arena kit " + json);
    }

    private static void kitPolicy() {
        // Built-in starter classes + copper tier + legacy DEFAULT_KIT must all pass
        acceptsKit("{\"give\":["
                + "{\"item\":\"minecraft:iron_sword\",\"count\":1,\"enchantments\":{\"minecraft:sharpness\":2}},"
                + "{\"item\":\"minecraft:iron_helmet\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:iron_chestplate\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:iron_leggings\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:iron_boots\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:shield\",\"count\":1},"
                + "{\"item\":\"minecraft:cooked_beef\",\"count\":16},"
                + "{\"item\":\"minecraft:golden_apple\",\"count\":2},"
                + "{\"item\":\"minecraft:splash_potion\",\"count\":2,\"potion\":\"minecraft:strong_healing\"}"
                + "]}");
        acceptsKit("{\"give\":["
                + "{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":{\"minecraft:power\":2,\"minecraft:punch\":1}},"
                + "{\"item\":\"minecraft:arrow\",\"count\":64},"
                + "{\"item\":\"minecraft:stone_sword\",\"count\":1},"
                + "{\"item\":\"minecraft:chainmail_helmet\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:chainmail_chestplate\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:chainmail_leggings\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:chainmail_boots\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1,\"minecraft:feather_falling\":1}},"
                + "{\"item\":\"minecraft:cooked_beef\",\"count\":16},"
                + "{\"item\":\"minecraft:potion\",\"count\":1,\"potion\":\"minecraft:swiftness\"}"
                + "]}");
        acceptsKit("{\"give\":["
                + "{\"item\":\"minecraft:iron_axe\",\"count\":1},"
                + "{\"item\":\"minecraft:diamond_chestplate\",\"count\":1,\"enchantments\":{\"minecraft:protection\":2}},"
                + "{\"item\":\"minecraft:iron_helmet\",\"count\":1,\"enchantments\":{\"minecraft:protection\":2}},"
                + "{\"item\":\"minecraft:iron_leggings\",\"count\":1,\"enchantments\":{\"minecraft:protection\":2}},"
                + "{\"item\":\"minecraft:iron_boots\",\"count\":1,\"enchantments\":{\"minecraft:protection\":2}},"
                + "{\"item\":\"minecraft:shield\",\"count\":1,\"enchantments\":{\"minecraft:unbreaking\":2}},"
                + "{\"item\":\"minecraft:cooked_beef\",\"count\":16},"
                + "{\"item\":\"minecraft:golden_apple\",\"count\":3},"
                + "{\"item\":\"minecraft:potion\",\"count\":1,\"potion\":\"minecraft:regeneration\"}"
                + "]}");
        acceptsKit("{\"give\":["
                + "{\"item\":\"minecraft:iron_sword\",\"count\":1,\"enchantments\":{\"minecraft:knockback\":1}},"
                + "{\"item\":\"minecraft:crossbow\",\"count\":1,\"enchantments\":{\"minecraft:quick_charge\":1}},"
                + "{\"item\":\"minecraft:arrow\",\"count\":32},"
                + "{\"item\":\"minecraft:trident\",\"count\":1,\"enchantments\":{\"minecraft:loyalty\":2}},"
                + "{\"item\":\"minecraft:chainmail_helmet\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:chainmail_chestplate\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:chainmail_leggings\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:chainmail_boots\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}},"
                + "{\"item\":\"minecraft:cooked_beef\",\"count\":16},"
                + "{\"item\":\"minecraft:potion\",\"count\":2,\"potion\":\"minecraft:swiftness\"},"
                + "{\"item\":\"minecraft:splash_potion\",\"count\":2,\"potion\":\"minecraft:strong_healing\"}"
                + "]}");
        // Copper tier + legacy DEFAULT_KIT (5 weapons + shield + armor + food + 14 potions)
        acceptsKit("{\"give\":["
                + "{\"item\":\"minecraft:copper_sword\",\"count\":1},"
                + "{\"item\":\"minecraft:copper_chestplate\",\"count\":1}"
                + "]}");
        acceptsKit("{\"give\":["
                + "{\"item\":\"minecraft:iron_sword\",\"count\":1},"
                + "{\"item\":\"minecraft:iron_axe\",\"count\":1},"
                + "{\"item\":\"minecraft:iron_spear\",\"count\":1},"
                + "{\"item\":\"minecraft:bow\",\"count\":1},"
                + "{\"item\":\"minecraft:arrow\",\"count\":64},"
                + "{\"item\":\"minecraft:trident\",\"count\":1,\"enchantments\":{\"minecraft:loyalty\":3}},"
                + "{\"item\":\"minecraft:shield\",\"count\":1},"
                + "{\"item\":\"minecraft:iron_helmet\",\"count\":1},"
                + "{\"item\":\"minecraft:iron_chestplate\",\"count\":1},"
                + "{\"item\":\"minecraft:iron_leggings\",\"count\":1},"
                + "{\"item\":\"minecraft:iron_boots\",\"count\":1},"
                + "{\"item\":\"minecraft:cooked_beef\",\"count\":16},"
                + "{\"item\":\"minecraft:golden_apple\",\"count\":2},"
                + "{\"item\":\"minecraft:potion\",\"count\":6,\"potion\":\"minecraft:strong_healing\"},"
                + "{\"item\":\"minecraft:splash_potion\",\"count\":8,\"potion\":\"minecraft:strong_healing\"}"
                + "]}");

        // Illegal enchantment levels (including above vanilla max and level <= 10 that TrialLogic allows)
        rejectsKit("{\"give\":[{\"item\":\"minecraft:iron_sword\",\"count\":1,\"enchantments\":{\"minecraft:sharpness\":6}}]}", "illegal_enchantment_level");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:iron_helmet\",\"count\":1,\"enchantments\":{\"minecraft:protection\":5}}]}", "illegal_enchantment_level");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:trident\",\"count\":1,\"enchantments\":{\"minecraft:loyalty\":4}}]}", "illegal_enchantment_level");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":{\"minecraft:flame\":2}}]}", "illegal_enchantment_level");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":{\"minecraft:power\":6}}]}", "illegal_enchantment_level");
        rejects("{\"give\":[{\"item\":\"minecraft:iron_sword\",\"count\":1,\"enchantments\":{\"minecraft:sharpness\":100}}]}", "bad_request");

        // Inapplicable enchantments
        rejectsKit("{\"give\":[{\"item\":\"minecraft:iron_sword\",\"count\":1,\"enchantments\":{\"minecraft:power\":2}}]}", "incompatible_enchantment");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":{\"minecraft:sharpness\":2}}]}", "incompatible_enchantment");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:iron_sword\",\"count\":1,\"enchantments\":{\"minecraft:protection\":1}}]}", "incompatible_enchantment");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:iron_axe\",\"count\":1,\"enchantments\":{\"minecraft:loyalty\":1}}]}", "incompatible_enchantment");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:iron_helmet\",\"count\":1,\"enchantments\":{\"minecraft:feather_falling\":1}}]}", "incompatible_enchantment");

        // Conflicting enchantments
        rejectsKit("{\"give\":[{\"item\":\"minecraft:iron_sword\",\"count\":1,\"enchantments\":{\"minecraft:sharpness\":2,\"minecraft:smite\":2}}]}", "conflicting_enchantments");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:iron_chestplate\",\"count\":1,\"enchantments\":{\"minecraft:protection\":2,\"minecraft:blast_protection\":2}}]}", "conflicting_enchantments");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:crossbow\",\"count\":1,\"enchantments\":{\"minecraft:multishot\":1,\"minecraft:piercing\":1}}]}", "conflicting_enchantments");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:trident\",\"count\":1,\"enchantments\":{\"minecraft:loyalty\":1,\"minecraft:riptide\":1}}]}", "conflicting_enchantments");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":{\"minecraft:infinity\":1,\"minecraft:mending\":1}}]}", "conflicting_enchantments");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:mace\",\"count\":1,\"enchantments\":{\"minecraft:density\":2,\"minecraft:breach\":2}}]}", "conflicting_enchantments");

        // Disallowed / creative / grief items
        for (String badItem : new String[] {
                "minecraft:enchanted_golden_apple", "minecraft:lava_bucket", "minecraft:powder_snow_bucket",
                "minecraft:chorus_fruit", "minecraft:tnt",
                "minecraft:end_crystal", "minecraft:command_block", "minecraft:bedrock",
                "minecraft:flint_and_steel"
        }) {
            rejectsKit("{\"give\":[{\"item\":\"" + badItem + "\",\"count\":1}]}", "item_not_allowed");
        }

        // Potion requirements & allowlist
        rejectsKit("{\"give\":[{\"item\":\"minecraft:potion\",\"count\":1}]}", "potion_required");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:splash_potion\",\"count\":1}]}", "potion_required");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:lingering_potion\",\"count\":1}]}", "potion_required");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:tipped_arrow\",\"count\":8}]}", "potion_required");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:potion\",\"count\":1,\"potion\":\"minecraft:invisibility\"}]}", "potion_not_allowed");

        // Cap violations
        rejectsKit("{\"give\":[{\"item\":\"minecraft:golden_apple\",\"count\":9}]}", "kit_cap_exceeded");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:totem_of_undying\",\"count\":2}]}", "kit_cap_exceeded");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:shield\",\"count\":2}]}", "kit_cap_exceeded");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:iron_helmet\",\"count\":1},{\"item\":\"minecraft:diamond_helmet\",\"count\":1}]}", "kit_cap_exceeded");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:arrow\",\"count\":129}]}", "kit_cap_exceeded");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:cooked_beef\",\"count\":65}]}", "kit_cap_exceeded");
        rejectsKit("{\"give\":[{\"item\":\"minecraft:splash_potion\",\"count\":17,\"potion\":\"minecraft:strong_healing\"}]}", "kit_cap_exceeded");
        rejectsKit("{\"give\":["
                + "{\"item\":\"minecraft:wooden_sword\",\"count\":1},"
                + "{\"item\":\"minecraft:stone_sword\",\"count\":1},"
                + "{\"item\":\"minecraft:iron_sword\",\"count\":1},"
                + "{\"item\":\"minecraft:diamond_sword\",\"count\":1},"
                + "{\"item\":\"minecraft:netherite_sword\",\"count\":1},"
                + "{\"item\":\"minecraft:iron_axe\",\"count\":1},"
                + "{\"item\":\"minecraft:bow\",\"count\":1}"
                + "]}", "kit_cap_exceeded");
    }
}
