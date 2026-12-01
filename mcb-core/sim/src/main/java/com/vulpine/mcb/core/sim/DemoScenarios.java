package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * Built-in bench scenarios on {@link ClearBoxJob}; both stand on a stone floor at y=63 and
 * give every body an iron shovel and pickaxe.
 * <ul>
 *   <li>{@code clear-far}: three 4x2x4 dirt patches 28 blocks apart, bodies start one per
 *       patch: work divides, expect close to linear speedup (above linear for one body, which
 *       also pays for the walks between patches).</li>
 *   <li>{@code clear-queue}: a column of four dirt cells hanging in a bedrock mass directly above
 *       a dead-end standing cell. Reach is a straight 4.5 blocks and the ray must cross only
 *       passable cells, so the lowest cell is seen from that one spot only (every corridor
 *       cell is blocked by the ceiling, and nobody cuts a way through bedrock) and each next cell is hidden behind the one
 *       below it until that breaks. A second body behind the first could not help even if it
 *       stood close (line of sight ignores bodies, so a tunnel dug through dirt would let
 *       several bodies work its face; a column does not). The others fail {@code no_spot} on
 *       the hidden cells, wait out the per-cell skip and add nothing: expect no speedup.</li>
 * </ul>
 */
public final class DemoScenarios {
    private static final String DIRT = "minecraft:dirt";
    private static final String STONE = "minecraft:stone";
    private static final String BEDROCK = "minecraft:bedrock";
    private static final String AIR = "minecraft:air";
    private static final int FLOOR_Y = 63;
    private static final Map<String, Integer> TOOLS = Map.of("minecraft:iron_shovel", 1, "minecraft:iron_pickaxe", 1);

    private DemoScenarios() {}

    /** A scenario made from a world-and-job builder; the id of the one job is {@code clear}. */
    private record Demo(String name, long maxTicks, IntFunction<Simulation> builder) implements Scenario {
        @Override public Simulation build(int bodies) { return builder.apply(bodies); }
    }

    public static Scenario clearFar() { return new Demo("clear-far", 6000, bodies -> buildFar(null, bodies)); }

    public static Scenario clearQueue() { return new Demo("clear-queue", 6000, bodies -> buildQueue(null, bodies)); }

    /** {@link #clearFar()} under the given standing and reach rules. */
    public static Scenario clearFar(SimRules rules) {
        return new Demo("clear-far", 6000, bodies -> buildFar(rules, bodies));
    }

    /** {@link #clearQueue()} under the given standing and reach rules. */
    public static Scenario clearQueue(SimRules rules) {
        return new Demo("clear-queue", 6000, bodies -> buildQueue(rules, bodies));
    }

    public static List<String> names() { return List.of("clear-far", "clear-queue"); }

    /** The scenario called {@code name}; IllegalArgumentException for an unknown name. */
    public static Scenario named(String name) {
        return switch (name) {
            case "clear-far" -> clearFar();
            case "clear-queue" -> clearQueue();
            default -> throw new IllegalArgumentException("unknown scenario '" + name + "', known: " + names());
        };
    }

    /** As {@link #named(String)}, run under the given rules. */
    public static Scenario named(String name, SimRules rules) {
        return switch (name) {
            case "clear-far" -> clearFar(rules);
            case "clear-queue" -> clearQueue(rules);
            default -> throw new IllegalArgumentException("unknown scenario '" + name + "', known: " + names());
        };
    }

    /** The default rules when {@code rules} is null: the simulator's own choice, unchanged. */
    private static Simulation simulation(SimWorld world, SimRules rules) {
        return rules == null ? new Simulation(world) : new Simulation(world, SimCosts.measured(), rules);
    }

    private static SimWorld floor() {
        SimWorld w = new SimWorld();
        w.fill(new Box(new Cell(-10, FLOOR_Y, -10), new Cell(100, FLOOR_Y, 14)), STONE);
        return w;
    }

    private static Simulation buildFar(SimRules rules, int bodies) {
        SimWorld w = floor();
        List<Box> patches = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            int x = 10 + 28 * i;
            Box patch = new Box(new Cell(x, 64, 0), new Cell(x + 3, 65, 3));
            w.fill(patch, DIRT);
            patches.add(patch);
        }
        Simulation sim = simulation(w, rules);
        // Body i starts beside patch i mod 3; each lap of three steps further along z.
        for (int i = 0; i < bodies; i++) {
            sim.addBody("bot-" + (i + 1), new Cell(8 + 28 * (i % 3), 64, 1 + 2 * (i / 3)), TOOLS);
        }
        sim.start(new ClearBoxJob("clear", w, patches));
        return sim;
    }

    private static Simulation buildQueue(SimRules rules, int bodies) {
        SimWorld w = floor();
        w.fill(new Box(new Cell(30, 64, 2), new Cell(40, 70, 8)), BEDROCK);
        w.fill(new Box(new Cell(30, 64, 5), new Cell(37, 65, 5)), AIR);
        Box column = new Box(new Cell(37, 66, 5), new Cell(37, 69, 5));
        w.fill(column, DIRT);
        Simulation sim = simulation(w, rules);
        for (int i = 0; i < bodies; i++) sim.addBody("bot-" + (i + 1), new Cell(26, 64, 3 + i), TOOLS);
        sim.start(new ClearBoxJob("clear", w, List.of(column)));
        return sim;
    }
}
