package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The scene presets of a trial (pure, checked by TrialLogicTest): the blocks a preset sets around the body,
 * relative to its feet, and the ledger that puts every cell back as it was. The mob ladder's design
 * (docs/design/MOB_LADDER_2026-12-18.md section 5) names the scenes; the {@link #BUILT} ones are built here, the
 * rest are known names that the host refuses with {@code scene_not_built_yet} until the slice that needs one builds it.
 */
final class TrialScene {
    private TrialScene() {}

    static final String NONE = "none";
    static final List<String> KNOWN = List.of("flat", "step-4", "pool", "alcove", "nether-flat", "fortress",
            "end-island", "end-city", "water-box", "pit", "warden-box", "end-fight", "corridor", "lava-ring");
    static final List<String> BUILT = List.of("flat", "step-4", "pool", "alcove", "corridor", "lava-ring", "pit");

    /** Every preset covers this many cells either side of the body and this many above its feet. */
    static final int RADIUS = 14, HEIGHT = 8;
    /** The pit scene lays ground this far out: a boss fight has bots backing 19 blocks off, and a floating island drops them. */
    static final int BOSS_GROUND = 45;

    private static final String AIR = "minecraft:air", GRASS = "minecraft:grass_block", DIRT = "minecraft:dirt", STONE = "minecraft:stone", BEDROCK = "minecraft:bedrock",
            WATER = "minecraft:water", LAVA = "minecraft:lava";

    /** One cell set: (dx, dy, dz) from the body's feet cell to the block's registry id (default state). */
    record Edit(int dx, int dy, int dz, String block) {}

    private static long pack(int dx, int dy, int dz) {
        return ((long) (dx + 64) << 16) | ((long) (dy + 64) << 8) | (dz + 64);
    }

    /** The edits of a built preset, the same list every call; an unbuilt name is {@code scene_not_built_yet}. */
    static List<Edit> plan(String name) {
        if (!BUILT.contains(name)) throw new BodyActions.Fail("scene_not_built_yet");
        var cells = new LinkedHashMap<Long, Edit>();
        // flat ground under open air, the base of every preset: trees, hills and holes in the box are gone
        for (int dx = -RADIUS; dx <= RADIUS; dx++)
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                put(cells, dx, -1, dz, GRASS);
                for (int dy = 0; dy < HEIGHT; dy++) put(cells, dx, dy, dz, AIR);
            }
        switch (name) {
            case "step-4" -> {  // a step four blocks high from three east of the body to the edge
                for (int dx = 3; dx <= RADIUS; dx++)
                    for (int dz = -RADIUS; dz <= RADIUS; dz++)
                        for (int dy = 0; dy < 4; dy++) put(cells, dx, dy, dz, STONE);
            }
            case "pool" -> {  // a 3x3 pool, two deep, in a stone shell so the water holds
                for (int dx = 3; dx <= 7; dx++)
                    for (int dz = -2; dz <= 2; dz++) {
                        boolean inside = dx >= 4 && dx <= 6 && dz >= -1 && dz <= 1;
                        put(cells, dx, -3, dz, STONE);
                        put(cells, dx, -2, dz, inside ? WATER : STONE);
                        if (inside) put(cells, dx, -1, dz, WATER);
                    }
            }
            case "alcove" -> {  // a roof two above the floor on four pillars: a 2-high place over the body
                for (int dx = -2; dx <= 2; dx++)
                    for (int dz = -2; dz <= 2; dz++) put(cells, dx, 2, dz, STONE);
                for (int sx : new int[] {-2, 2})
                    for (int sz : new int[] {-2, 2})
                        for (int dy = 0; dy < 2; dy++) put(cells, sx, dy, sz, STONE);
            }
            case "corridor" -> {  // a lane one wide east of the body, walled three high and closed at its back: no way round, no step back
                for (int dy = 0; dy < 3; dy++) {
                    put(cells, -1, dy, 0, STONE);
                    for (int dx = -1; dx <= RADIUS; dx++)
                        for (int side : new int[] {-1, 1}) put(cells, dx, dy, side, STONE);
                }
            }
            case "lava-ring" -> {  // lava level with the ground, three wide, all round the body from five cells off, on a stone bed
                for (int dx = -7; dx <= 7; dx++)
                    for (int dz = -7; dz <= 7; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) < 5) continue;
                        put(cells, dx, -2, dz, STONE);
                        put(cells, dx, -1, dz, LAVA);
                    }
            }
            case "pit" -> {
                // the ground down to an unbreakable floor, laid whole: the blasts dig past the grass, and only a
                // scene cell is put back after the fight (a crater left open is a hole the next fight falls into)
                for (int dx = -BOSS_GROUND; dx <= BOSS_GROUND; dx++)
                    for (int dz = -BOSS_GROUND; dz <= BOSS_GROUND; dz++) {
                        put(cells, dx, -4, dz, BEDROCK);
                        put(cells, dx, -3, dz, DIRT);
                        put(cells, dx, -2, dz, DIRT);
                        if (Math.max(Math.abs(dx), Math.abs(dz)) > RADIUS) put(cells, dx, -1, dz, GRASS);
                    }
                // the bedrock-floored hollow the wither is built in, east of the body
                for (int dx = 1; dx <= RADIUS; dx++)
                    for (int dz = -7; dz <= 7; dz++) {
                        put(cells, dx, -4, dz, BEDROCK);  // the wither's blasts break stone: a floor it cannot break, two thick
                        put(cells, dx, -3, dz, BEDROCK);
                        put(cells, dx, -2, dz, AIR);
                        put(cells, dx, -1, dz, AIR);
                    }
            }
            default -> {}  // flat
        }
        return List.copyOf(cells.values());
    }

    /** How far from the feet, and how far under them, a fight changes the ground: burrows, shelters, scaffolds. */
    static final int GROUND = 24, GROUND_DOWN = 6;

    /** A cell relative to the body's feet. */
    record Offset(int dx, int dy, int dz) {}

    /**
     * The cells a trial puts back whatever its scene builds. Before this, a burrow dug in one trial stayed open and
     * the next fight at the same spot was fought from the bottom of it.
     */
    static List<Offset> ground() {
        int side = 2 * GROUND + 1;
        var out = new ArrayList<Offset>(side * side * (GROUND_DOWN + HEIGHT));
        for (int dy = -GROUND_DOWN; dy < HEIGHT; dy++)
            for (int dx = -GROUND; dx <= GROUND; dx++)
                for (int dz = -GROUND; dz <= GROUND; dz++) out.add(new Offset(dx, dy, dz));
        return List.copyOf(out);
    }

    private static void put(Map<Long, Edit> cells, int dx, int dy, int dz, String block) {
        cells.put(pack(dx, dy, dz), new Edit(dx, dy, dz, block));
    }

    /**
     * What a scene overwrote, per owner (a body): each cell remembers its state from before the first scene that
     * touched it and comes back only when the last scene over it is released, so two bots whose scenes overlap
     * leave the world as it was. K is a cell, S what stood there.
     */
    static final class Ledger<K, S> {
        private final Map<K, S> original = new HashMap<>();
        private final Map<K, Integer> users = new HashMap<>();
        private final Map<String, List<K>> owned = new HashMap<>();

        boolean has(String owner) { return owned.containsKey(owner); }

        /** Records the cells before the owner builds over them. An owner releases its scene before it claims again. */
        void claim(String owner, Collection<K> cells, Function<K, S> read) {
            if (owned.containsKey(owner)) throw new IllegalStateException(owner + " still has a scene to release");
            var distinct = new ArrayList<>(new LinkedHashSet<>(cells));
            for (var cell : distinct) {
                if (users.merge(cell, 1, Integer::sum) == 1) original.put(cell, read.apply(cell));
            }
            owned.put(owner, distinct);
        }

        /** The cells to write back now (those no other scene still covers) and what each held; none for no scene. */
        Map<K, S> release(String owner) {
            var cells = owned.remove(owner);
            var back = new LinkedHashMap<K, S>();
            if (cells == null) return back;
            for (var cell : cells) {
                if (users.merge(cell, -1, Integer::sum) > 0) continue;
                users.remove(cell);
                back.put(cell, original.remove(cell));
            }
            return back;
        }
    }
}
