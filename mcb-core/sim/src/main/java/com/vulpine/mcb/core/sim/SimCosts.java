package com.vulpine.mcb.core.sim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.BlockState;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Tick costs of body actions, from the one-bot live baseline (resource {@code calibration.json},
 * derived from scratchpad sim_calibration.json; {@link #source()} names the runs). Every cost
 * the simulator charges comes from here: no other class holds a tick constant.
 *
 * <p>Break ticks: a measured {@code block|toolclass} (or {@code block|*}) entry wins; otherwise
 * the vanilla mining time from the game's own hardness and tool speed plus
 * {@link #breakOverheadTicks} (the measured entries are vanilla + 6: dirt with an iron shovel 3 -> 9,
 * oak log with an iron axe 10 -> 16).
 */
public record SimCosts(
    String source,
    double walkBlocksPerTick,
    double climbBlocksPerTick,
    Map<String, Integer> breakTicks,
    int breakOverheadTicks,
    int placeTicks,
    int useTicks,
    int containerTicks,
    int craftTicks,
    int equipTicks,
    int eatTicks,
    double reach,
    long blockedReplanTicks,
    long blockedFailTicks) {

    public SimCosts {
        breakTicks = Collections.unmodifiableMap(new TreeMap<>(breakTicks));
        if (walkBlocksPerTick <= 0 || climbBlocksPerTick <= 0) throw new IllegalArgumentException("speeds must be positive");
    }

    private static SimCosts measured;

    /** The calibrated costs (loaded once from the resource). */
    public static synchronized SimCosts measured() {
        if (measured == null) measured = load("calibration.json");
        return measured;
    }

    static SimCosts load(String resource) {
        try (InputStream in = SimCosts.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("missing resource " + resource);
            JsonObject o = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            return new SimCosts(
                o.get("source").getAsString(),
                o.get("walk_blocks_per_tick").getAsDouble(),
                o.get("climb_blocks_per_tick").getAsDouble(),
                ints(o.getAsJsonObject("break_ticks")),
                o.get("break_overhead_ticks").getAsInt(),
                o.get("place_ticks").getAsInt(),
                o.get("use_ticks").getAsInt(),
                o.get("container_ticks").getAsInt(),
                o.get("craft_ticks").getAsInt(),
                o.get("equip_ticks").getAsInt(),
                o.get("eat_ticks").getAsInt(),
                o.get("reach").getAsDouble(),
                o.get("blocked_replan_ticks").getAsLong(),
                o.get("blocked_fail_ticks").getAsLong());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, Integer> ints(JsonObject o) {
        Map<String, Integer> m = new TreeMap<>();
        for (var e : o.entrySet()) if (!e.getKey().startsWith("_")) m.put(e.getKey(), e.getValue().getAsInt());
        return m;
    }

    /**
     * Ticks to break {@code block} holding {@code tool} (an item id such as
     * {@code minecraft:iron_shovel}, or null for the hand); -1 when the block is unbreakable.
     */
    public int breakTicks(String block, String tool) {
        Integer t = breakTicks.get(block + "|" + SimItems.toolClass(tool));
        if (t == null) t = breakTicks.get(block + "|*");
        if (t != null) return t;
        double h = BlockFacts.vanilla().of(ItemIds.namespaced(block)).hardness();
        if (h < 0) return -1;
        if (h == 0) return 1;
        boolean harvests = SimItems.mines(tool, block) || !SimItems.needsTool(block);
        double perTick = SimItems.speed(tool, block) / h / (harvests ? 30.0 : 100.0);
        return (perTick >= 1 ? 0 : (int) Math.ceil(1 / perTick)) + breakOverheadTicks;
    }

    /**
     * Ticks on this footing: what the game adds for a body that floats or stands in water comes on top of
     * {@link #breakTicks(String, String)}; -1 when the block is unbreakable.
     */
    public int breakTicks(String state, String tool, boolean onGround, boolean inWater, BlockTable blocks) {
        int usual = breakTicks(BlockState.name(state), tool);
        if (usual < 0 || onGround && !inWater) return usual;
        return usual + blocks.breakTicks(state, tool, onGround, inWater) - blocks.breakTicks(state, tool, true, false);
    }

    /** Same costs with another walking speed (for sensitivity tests). */
    public SimCosts withWalkSpeed(double blocksPerTick) {
        return new SimCosts(source, blocksPerTick, climbBlocksPerTick, breakTicks, breakOverheadTicks, placeTicks, useTicks,
            containerTicks, craftTicks, equipTicks, eatTicks, reach, blockedReplanTicks, blockedFailTicks);
    }
}
