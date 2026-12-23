package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

/**
 * The trial op's request (pure, checked by TrialLogicTest): set the scene for a combat
 * trial on the play server. It clears the area and the inventory, gives items, heals,
 * sets the time and summons mobs at offsets from the body. It takes structured fields
 * only, never a command string. Docs: docs/COMBAT.md, "Measuring a fight".
 */
final class TrialLogic {
    private TrialLogic() {}

    static final int MAX_CLEAR = 48, MAX_COUNT = 256, MAX_GIVE = 36, MAX_SUMMON = 8, MAX_OFFSET = 32;
    static final Set<String> FIELDS = Set.of("clear", "clear_inventory", "heal", "time", "give", "summon", "surface",
            "wear", "scene", "dimension", "weather", "difficulty", "natural_spawns");
    /**
     * Staging the ladder names. Only the first dimension is built, the rest are refused as not built yet. Every
     * weather and difficulty is built: the host applies it the operator's way (command(), run through the server).
     */
    static final List<String> DIMENSIONS = List.of("overworld", "the_nether", "the_end"),
            WEATHERS = List.of("clear", "rain", "thunder"), DIFFICULTIES = List.of("normal", "hard"),
            NATURAL_SPAWNS = List.of("off", "on");
    static final String NOT_BUILT = "scene_not_built_yet";
    /** How long a staged weather is held (the command's ticks, its largest): a trial's weather outlasts the cell. */
    static final int WEATHER_TICKS = 1_000_000;

    /**
     * The server command that stages a weather, a difficulty or natural spawning, as an operator types it. Built from a fixed word
     * list only, never from the request's text, so no request can run any other command.
     */
    static String command(String field, String value) {
        if (field.equals("difficulty") && DIFFICULTIES.contains(value)) return "difficulty " + value;
        if (field.equals("natural_spawns") && NATURAL_SPAWNS.contains(value)) return "gamerule spawn_mobs " + value.equals("on");
        if (field.equals("weather") && WEATHERS.contains(value)) return "weather " + value + " " + WEATHER_TICKS;
        throw bad();
    }

    /** The play instance (or a play-named copy of it) alone may stage a boss scene (the lab and arena servers never): null allows it. */
    static String bossSceneRefusal(String instance) {
        return instance != null && ("play".equals(instance) || instance.startsWith("play-")) ? null : "not_allowed";
    }
    /**
     * How far up a body is moved to have room to stand: the first height with room, at most {@code max}. Ground put
     * back over a hollow buries whoever is in it. 0 when nothing has room: moving it blindly helps nobody.
     */
    static int lift(IntPredicate room, int max) {
        for (int up = 0; up <= max; up++) if (room.test(up)) return up;
        return 0;
    }

    /**
     * The scene a boss_scene request stages: the wither's pit is built, the dragon is fought on the End's own island.
     * A request names its boss and nothing else beyond the envelope.
     */
    static String bossSceneName(com.google.gson.JsonObject request) {
        for (String key : request.keySet()) if (!ENVELOPE.contains(key) && !key.equals("boss")) throw bad();
        if (!request.has("boss") || !request.get("boss").isJsonPrimitive()) throw bad();
        String boss = request.get("boss").getAsString();
        if (!BOSSES.contains(boss)) throw bad();
        return boss.equals("minecraft:wither") ? "pit" : END_ISLAND;
    }

    static final String END_ISLAND = "end-island";
    /** Entities load some ticks after their chunks: before this, a missing dragon or crystal may just not be there yet. */
    static final int DRAGON_LOAD_TICKS = 100;

    /**
     * What the dragon scene does next: "ready" with a live dragon, "respawn" to call a killed one back (once), else
     * "wait": a new End brings its own dragon, and a called one takes its time.
     */
    static String dragonStep(boolean alive, boolean killedBefore, int ticksHere, boolean called) {
        if (ticksHere < DRAGON_LOAD_TICKS) return "wait";
        if (alive) return "ready";
        return killedBefore && !called ? "respawn" : "wait";
    }

    /**
     * Whether a dragon's fight is over though it is still in the world: a last hit leaves it 1 health to fly to the
     * portal with, and its death there takes 200 ticks more before the game counts it killed.
     */
    static boolean dragonDying(float health, boolean dyingPhase) {
        return health <= 0 || dyingPhase;
    }

    /**
     * Where a body goes when its dragon fight is over: "back" to where the fight took it from, also when it died in the
     * End and respawned at the world's spawn; "spawn", the overworld's, from the End with nothing remembered; else "stay".
     */
    static String homeward(boolean inEnd, boolean remembered) {
        return remembered ? "back" : inEnd ? "spawn" : "stay";
    }

    /** The blocks from the middle of the exit portal to the four crystals that call the dragon back. */
    private static final int[][] RIMS = {{3, 0}, {-3, 0}, {0, 3}, {0, -3}};

    /**
     * The sides of the exit portal still without a crystal, given where the End's crystals stand (x, z): the call uses
     * up one a side, so a second one there would outlive it and stand beside the fight.
     */
    static List<int[]> emptyRims(List<double[]> crystals) {
        return java.util.Arrays.stream(RIMS)
                .filter(side -> crystals.stream().noneMatch(at -> onSide(side, at[0], at[1]))).toList();
    }

    /** Whether a crystal at (x, z) is one of the exit portal's, not a pillar's. */
    static boolean onRim(double x, double z) {
        return java.util.Arrays.stream(RIMS).anyMatch(side -> onSide(side, x, z));
    }

    private static boolean onSide(int[] side, double x, double z) {
        return Math.abs(x - side[0] - .5) < 1 && Math.abs(z - side[1] - .5) < 1;
    }

    private static final int ISLAND_FAR = 64, ISLAND_NEAR = 44, ISLAND_LOW = 30;

    /**
     * Where a body arrives on the End's island: the outermost ground half way between two pillars (they stand every
     * 36 degrees), so none is overhead. {@code height} gives a column's first free y; null when there is no ground.
     */
    static int[] islandSpot(java.util.function.IntBinaryOperator height) {
        double turn = Math.toRadians(18);
        for (int radius = ISLAND_FAR; radius >= ISLAND_NEAR; radius--) {
            int x = (int) Math.round(radius * Math.cos(turn)), z = (int) Math.round(radius * Math.sin(turn));
            int y = height.applyAsInt(x, z);
            if (y > ISLAND_LOW) return new int[]{x, y, z};
        }
        return null;
    }

    /** Every request carries these (bridge.py envelope); anything else unknown is refused. */
    static final Set<String> ENVELOPE = Set.of("schema_version", "run_id", "episode_id", "body_id", "sequence", "op");
    /** Bosses turn the world over: a trial never summons one. */
    static final Set<String> BOSSES = Set.of("minecraft:ender_dragon", "minecraft:wither");
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    static final int MAX_ENCHANTMENTS = 4, MAX_LEVEL = 10;
    /**
     * An item, how many, its enchantments (id to level; a trident's Loyalty) and, for a potion item, its potion id
     * (null for none). BodyTrial refuses a potion id the registry does not know.
     */
    record Give(String item, int count, java.util.Map<String, Integer> enchantments, String potion) {}
    /** An offset summon stands at (dx, dy, dz); a distance summon (offset 0) at a cell BodyTrial picks from ring(). */
    record Summon(String type, int dx, int dy, int dz, boolean helmet, Integer distance) {}
    /**
     * surface: the body moves to the top of its column first and summons stand on their columns' ground.
     * wear: the given armor and shield go on (the wear op's choice) before anything is summoned.
     * scene: a TrialScene.BUILT preset built around the body (the body's last scene is put back first), or
     * "none" to put the last one back and build nothing; null leaves scenes alone.
     * weather, difficulty: a WEATHERS / DIFFICULTIES name set before anything is summoned; null leaves the world's.
     * naturalSpawns: "off" keeps the world from adding mobs to the fight, "on" puts it back; null leaves the rule.
     */
    record Trial(int clear, boolean clearInventory, boolean heal, Integer time, List<Give> give, List<Summon> summon,
                 boolean surface, boolean wear, String scene, String weather, String difficulty,
                 String naturalSpawns) {}

    /**
     * The feet y of a summon: dy above its column's ground (the first free cell over the top block) with
     * surface, else dy from the body's feet. The caller still checks the mob has room there.
     */
    static int summonY(boolean surface, int feetY, int dy, int groundY) {
        return (surface ? groundY : feetY) + dy;
    }

    static final int MIN_DISTANCE = 2, HEADINGS = 16;

    /**
     * The cells a distance summon may stand on, best first: the exact distance all round before one block nearer or
     * farther, then two; on each ring east first (where an offset summon stood), then turning both ways. Rounded to
     * whole cells, no cell twice, none on the body.
     */
    static List<int[]> ring(int distance) {
        var cells = new ArrayList<int[]>();
        var taken = new java.util.HashSet<Long>();
        for (int step : new int[] {0, -1, 1, -2, 2}) {
            int r = distance + step;
            if (r < MIN_DISTANCE) continue;
            for (int i = 0; i <= HEADINGS / 2; i++) {
                for (int k : i == 0 || i == HEADINGS / 2 ? new int[] {i} : new int[] {i, -i}) {
                    double a = k * 2 * Math.PI / HEADINGS;
                    int dx = (int) Math.round(r * Math.cos(a)), dz = (int) Math.round(r * Math.sin(a));
                    if (Math.hypot(dx, dz) < 1.5 || !taken.add(((long) dx << 32) ^ (dz & 0xffffffffL))) continue;
                    cells.add(new int[] {dx, dz});
                }
            }
        }
        return cells;
    }

    /** A summon's ground is level with the body's feet within a step: no rise to hide behind, no drop to fall off. */
    static boolean level(int feetY, int groundY) {
        return Math.abs(groundY - feetY) <= 1;
    }

    private static BodyActions.Fail bad() { return new BodyActions.Fail("bad_request"); }

    private static int integer(JsonElement e, int min, int max) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw bad();
        double v = e.getAsDouble();
        if (v != Math.rint(v) || v < min || v > max) throw bad();
        return (int) v;
    }

    private static boolean flag(JsonObject o, String key) {
        if (!o.has(key)) return false;
        var e = o.get(key);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) throw bad();
        return e.getAsBoolean();
    }

    private static String id(JsonElement e) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw bad();
        String s = e.getAsString();
        if (!ID.matcher(s).matches()) throw bad();
        return s;
    }

    private static JsonArray array(JsonObject o, String key, int max) {
        if (!o.has(key)) return new JsonArray();
        var e = o.get(key);
        if (!e.isJsonArray() || e.getAsJsonArray().size() > max) throw bad();
        return e.getAsJsonArray();
    }

    private static JsonObject entry(JsonElement e, Set<String> fields) {
        if (!e.isJsonObject()) throw bad();
        var o = e.getAsJsonObject();
        for (var key : o.keySet()) if (!fields.contains(key)) throw bad();
        return o;
    }

    static Trial parse(JsonObject request) {
        for (var key : request.keySet())
            if (!FIELDS.contains(key) && !ENVELOPE.contains(key)) throw bad();
        int clear = request.has("clear") ? integer(request.get("clear"), 0, MAX_CLEAR) : 0;
        Integer time = request.has("time") ? integer(request.get("time"), 0, 23999) : null;
        var give = new ArrayList<Give>();
        for (var e : array(request, "give", MAX_GIVE)) {
            var o = entry(e, Set.of("item", "count", "enchantments", "potion"));
            var enchantments = new java.util.TreeMap<String, Integer>();
            if (o.has("enchantments")) {
                var map = o.get("enchantments");
                if (!map.isJsonObject() || map.getAsJsonObject().size() > MAX_ENCHANTMENTS) throw bad();
                for (var level : map.getAsJsonObject().entrySet()) {
                    if (!ID.matcher(level.getKey()).matches()) throw bad();
                    enchantments.put(level.getKey(), integer(level.getValue(), 1, MAX_LEVEL));
                }
            }
            give.add(new Give(id(o.get("item")), integer(o.get("count"), 1, MAX_COUNT),
                    java.util.Map.copyOf(enchantments), o.has("potion") ? id(o.get("potion")) : null));
        }
        var summon = new ArrayList<Summon>();
        for (var e : array(request, "summon", MAX_SUMMON)) {
            var o = entry(e, Set.of("type", "offset", "distance", "helmet"));
            String type = id(o.get("type"));
            if (o.has("distance") == o.has("offset")) throw bad();  // exactly one way to place it
            if (BOSSES.contains(type)) throw new BodyActions.Fail("not_allowed");
            if (o.has("distance")) {
                int distance = integer(o.get("distance"), MIN_DISTANCE, MAX_OFFSET);
                summon.add(new Summon(type, 0, 0, 0, flag(o, "helmet"), distance));
                continue;
            }
            var offset = o.get("offset");
            if (!offset.isJsonArray() || offset.getAsJsonArray().size() != 3) throw bad();
            var xyz = offset.getAsJsonArray();
            int dx = integer(xyz.get(0), -MAX_OFFSET, MAX_OFFSET), dy = integer(xyz.get(1), -MAX_OFFSET, MAX_OFFSET),
                    dz = integer(xyz.get(2), -MAX_OFFSET, MAX_OFFSET);
            summon.add(new Summon(type, dx, dy, dz, flag(o, "helmet"), null));
        }
        String scene = scene(request);
        staging(request, "dimension", DIMENSIONS);
        String weather = named(request, "weather", WEATHERS), difficulty = named(request, "difficulty", DIFFICULTIES),
                naturalSpawns = named(request, "natural_spawns", NATURAL_SPAWNS);
        return new Trial(clear, flag(request, "clear_inventory"), flag(request, "heal"), time, List.copyOf(give),
                List.copyOf(summon), flag(request, "surface"), flag(request, "wear"), scene, weather, difficulty,
                naturalSpawns);
    }

    private static String text(JsonObject o, String key) {
        var e = o.get(key);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw bad();
        return e.getAsString();
    }

    /** The scene field: a known name (an unbuilt one is refused with its reason), "none", or null when absent. */
    private static String scene(JsonObject request) {
        if (!request.has("scene")) return null;
        String name = text(request, "scene");
        if (name.equals(TrialScene.NONE) || TrialScene.BUILT.contains(name)) return name;
        throw TrialScene.KNOWN.contains(name) ? new BodyActions.Fail(NOT_BUILT) : bad();
    }

    /** A staging field that is built for every name: the name, or null when absent; an unknown name is refused. */
    private static String named(JsonObject request, String key, List<String> allowed) {
        if (!request.has(key)) return null;
        String name = text(request, key);
        if (!allowed.contains(name)) throw bad();
        return name;
    }

    /** A staging field: one of the allowed names, and only the first (the world as it is) is built so far. */
    private static void staging(JsonObject request, String key, List<String> allowed) {
        if (!request.has(key)) return;
        int at = allowed.indexOf(text(request, key));
        if (at < 0) throw bad();
        if (at > 0) throw new BodyActions.Fail(NOT_BUILT);
    }
}
