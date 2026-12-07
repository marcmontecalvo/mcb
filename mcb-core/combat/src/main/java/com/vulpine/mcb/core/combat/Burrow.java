package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.DropTable;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Loot;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Hiding from mobs in a hole: dig three blocks straight down, dropping into each, and place a block over the head.
 * The plan reads the ground (refusing what cannot be seen or would flood or cave in); {@link #digIn} and
 * {@link #digOut} run it on a body.
 */
public final class Burrow {
    private static final String M = "minecraft:";
    /** How deep the hole goes. */
    public static final int DEPTH = 3;
    /** A hole that takes longer than this to dig is not worth it. */
    public static final int BURROW_MAX_TICKS = 100;
    /** How long the body has to fall into a cell it dug. */
    public static final int DROP_WAIT_TICKS = 20;
    /** What the feet cell may hold and still need no clearing. */
    public static final Set<String> OPEN = Set.of(M + "air", M + "cave_air", M + "void_air");
    /** Blocks that seal the hole, in the order a player reaches for them. */
    public static final List<String> SEALS = List.of(M + "dirt", M + "cobblestone", M + "cobbled_deepslate", M + "netherrack");
    /** Full blocks that are no wall: a station, a store, a bomb. */
    public static final Set<String> NOT_SEALS = Set.of(
            M + "crafting_table", M + "furnace", M + "blast_furnace", M + "smoker", M + "chest", M + "trapped_chest", M + "barrel",
            M + "shulker_box", M + "ender_chest", M + "tnt");
    /** A tool material: its mining speed and the drop tier it harvests at. */
    public record Material(double speed, String tier) {
    }

    /** Tool materials, weakest first: a later one wins only by being strictly faster. */
    public static final Map<String, Material> MATERIALS = materials();

    private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

    private Burrow() {
    }

    private static Map<String, Material> materials() {
        Map<String, Material> m = new LinkedHashMap<>();
        m.put("wooden", new Material(2.0, "wood"));
        m.put("golden", new Material(12.0, "wood"));
        m.put("stone", new Material(4.0, "stone"));
        m.put("copper", new Material(5.0, "stone"));
        m.put("iron", new Material(6.0, "iron"));
        m.put("diamond", new Material(8.0, "diamond"));
        m.put("netherite", new Material(9.0, "netherite"));
        return Collections.unmodifiableMap(m);
    }

    /** What the plan needs to know about blocks: their facts, their shapes and what they drop. */
    public record Knowledge(BlockTable blocks, BlockShapes shapes, DropTable drops) {
        public static Knowledge vanilla() {
            return new Knowledge(BlockTable.vanilla(), ShapeTable.vanilla(), GamePack.vanilla().drops());
        }
    }

    /**
     * The burrow from the feet.
     *
     * @param digs cells to break, top first; the body drops into each
     * @param tools the tool for each dig (null: by hand)
     * @param seal the cell above the head, filled last
     * @param item the block placed as the seal
     * @param sealTool to break the seal again (null: by hand)
     * @param feet where the body stands once dug in
     * @param ticks estimated digging time
     * @param clear broken first, with no drop: what fills the feet cell (snow, grass, a carpet) has no collision but
     *     blocks the view of the block below
     */
    public record Plan(List<Cell> digs, List<String> tools, Cell seal, String item, String sealTool, Cell feet, double ticks,
                       List<Cell> clear) {
        public Plan {
            digs = List.copyOf(digs);
            tools = Collections.unmodifiableList(new ArrayList<>(tools));
            clear = List.copyOf(clear);
        }
    }

    /** A plan, or why there is none here. */
    public record Outcome(Plan plan, String refusal) {
        public boolean ok() {
            return plan != null;
        }
    }

    private static Outcome refuse(String why) {
        return new Outcome(null, why);
    }

    /** The burrow from {@code feet} by the vanilla block facts. */
    public static Outcome plan(WorldView world, Cell feet, Inventory inventory) {
        return plan(world, feet, inventory, Knowledge.vanilla());
    }

    /** The burrow from {@code feet}, or why there is none here. A cell that is not loaded is never dug blind. */
    public static Outcome plan(WorldView world, Cell feet, Inventory inventory, Knowledge k) {
        List<Cell> digs = new ArrayList<>();
        for (int i = 1; i <= DEPTH; i++) digs.add(feet.offset(0, -i, 0));
        List<Cell> pocket = List.of(feet.offset(0, -DEPTH, 0), feet.offset(0, -DEPTH + 1, 0));
        Cell floor = feet.offset(0, -DEPTH - 1, 0);
        Cell seal = digs.get(0);
        List<Cell> needed = new ArrayList<>(digs);
        needed.add(floor);
        for (Cell p : List.of(pocket.get(0), pocket.get(1), seal)) for (int[] s : SIDES) needed.add(p.offset(s[0], s[1], s[2]));
        needed.add(feet);
        for (Cell p : needed) {
            if (world.state(p) == null) return refuse("unknown ground: cannot see what is under or beside the hole");
        }
        for (Cell p : needed) {
            String state = world.state(p);
            if (!k.blocks().known(state)) return refuse("unknown block: " + BlockState.name(state));
        }
        for (Cell p : digs) if (!solid(world.state(p), k)) return refuse("open floor: a cave or fluid under the hole");
        if (!solid(world.state(floor), k)) return refuse("open floor: a cave or fluid under the hole");
        for (Cell p : pocket) {
            for (int[] s : SIDES) {
                if (!solid(world.state(p.offset(s[0], s[1], s[2])), k)) return refuse("open wall: a side of the hole is open or wet");
            }
        }
        boolean beside = false;
        for (int[] s : SIDES) beside |= solid(world.state(seal.offset(s[0], s[1], s[2])), k);
        if (!beside) return refuse("no seal: nothing beside the top of the hole to place a block against");
        String here = world.state(feet);
        if (k.blocks().fluid(here) != BlockTable.Fluid.NONE) return refuse("standing in water: a hole here would flood");
        List<Cell> clear = OPEN.contains(BlockState.name(here)) ? List.of() : List.of(feet);
        List<String> tools = new ArrayList<>();
        List<String> drops = new ArrayList<>();
        double total = 0;
        List<Cell> work = new ArrayList<>(clear);
        work.addAll(digs);
        for (Cell p : work) {
            String state = world.state(p);
            Dig dig = dig(state, inventory, k);
            total += dig.ticks();
            if (clear.contains(p)) continue;  // its tool is picked again by the break op; its drop is no seal
            tools.add(dig.tool());
            if (dig.tier() != null) {
                for (Loot l : k.drops().of(BlockState.name(state), dig.tier())) drops.add(l.item());
            }
        }
        if (total > BURROW_MAX_TICKS) return refuse("too slow to dig here (" + whole(total) + " ticks with the tools held)");
        String item = sealItem(inventory, drops, k);
        if (item == null) return refuse("no seal: no block to close the hole with");
        Dig back = dig(item, inventory, k);
        return new Outcome(new Plan(digs, tools, seal, item, back.tool(), digs.get(digs.size() - 1), total, clear), null);
    }

    private static String whole(double ticks) {
        return Double.isInfinite(ticks) ? "inf" : String.format("%.0f", ticks);
    }

    /** Collision to stand against and no fluid in it (a waterlogged block holds water). */
    private static boolean solid(String state, Knowledge k) {
        return !k.shapes().collision(state).isEmpty() && k.blocks().fluid(state) == BlockTable.Fluid.NONE;
    }

    /** Ticks, the tool held for it (null: by hand) and the drop tier it reaches (null: it cannot be broken). */
    private record Dig(double ticks, String tool, String tier) {
    }

    /** What it takes to break {@code state} with the best tool held. */
    private static Dig dig(String state, Inventory inventory, Knowledge k) {
        double hardness = k.blocks().hardness(state);
        if (hardness < 0) return new Dig(Double.POSITIVE_INFINITY, null, null);
        double bestSpeed = 0;
        String bestTool = null;
        String bestTier = null;
        for (String kind : k.blocks().toolKinds(state)) {
            for (Map.Entry<String, Material> e : MATERIALS.entrySet()) {
                String tool = M + e.getKey() + "_" + kind;
                if (inventory.count(tool) > 0 && (bestTool == null || e.getValue().speed() > bestSpeed)) {
                    bestSpeed = e.getValue().speed();
                    bestTool = tool;
                    bestTier = e.getValue().tier();
                }
            }
        }
        if (bestTool != null) return new Dig(hardness * 30 / bestSpeed, bestTool, bestTier);
        return new Dig(hardness * (k.blocks().harvestable(state, null) ? 30 : 100), null, "hand");
    }

    private static boolean sealable(String item, Knowledge k) {
        return k.blocks().known(item) && !NOT_SEALS.contains(item) && k.blocks().fullCube(item) && !k.blocks().gravity(item)
                && k.blocks().hardness(item) >= 0;
    }

    /** A preferred block held, else the first held block that will do, else the first the digging drops. */
    private static String sealItem(Inventory inventory, List<String> drops, Knowledge k) {
        List<String> held = inventory.counts().entrySet().stream()
                .filter(e -> e.getValue() > 0 && sealable(e.getKey(), k)).map(Map.Entry::getKey).sorted().toList();
        for (String item : SEALS) if (held.contains(item)) return item;
        if (!held.isEmpty()) return held.get(0);
        for (String d : drops) if (sealable(d, k)) return d;
        return null;
    }

    /** Dig down and seal the hole: the plan's clear cells, each dig and a drop into it, then the seal. */
    public static Task digIn(Body body, Plan plan) {
        List<Step> steps = new ArrayList<>();
        for (Cell c : plan.clear()) steps.add(new Step(c, null, null, false));
        for (int i = 0; i < plan.digs().size(); i++) steps.add(new Step(plan.digs().get(i), plan.tools().get(i), null, true));
        steps.add(new Step(plan.seal(), null, plan.item(), false));
        return new Steps(body, steps);
    }

    /** Break the seal again. */
    public static Task digOut(Body body, Plan plan) {
        return new Steps(body, List.of(new Step(plan.seal(), plan.sealTool(), null, false)));
    }

    /** One body action: break {@code cell} with {@code tool}, or place {@code place} there; a dig waits for the drop. */
    private record Step(Cell cell, String tool, String place, boolean drops) {
    }

    /** Runs steps in order, starting each as the one before ends, in the same tick. */
    private static final class Steps implements Task {
        private final Body body;
        private final List<Step> steps;
        private int index;
        private Action action;
        private int waited = -1;
        private Status status = Status.RUNNING;
        private String reason = "";

        Steps(Body body, List<Step> steps) {
            this.body = body;
            this.steps = steps;
        }

        @Override
        public Status tick(long tick) {
            while (status == Status.RUNNING) {
                if (waited >= 0) {
                    if (waited >= DROP_WAIT_TICKS) return end(Status.FAILED, "did_not_drop");
                    if (body.pose().y() > steps.get(index).cell().y()) {
                        waited++;
                        return status;
                    }
                    waited = -1;
                    index++;
                    continue;
                }
                if (action == null) {
                    if (index == steps.size()) return end(Status.DONE, "");
                    Step s = steps.get(index);
                    action = s.place() != null ? body.placeBlock(s.cell(), s.place()) : body.breakBlock(s.cell(), s.tool());
                }
                switch (action.status()) {
                    case RUNNING -> {
                        return status;
                    }
                    case FAILED -> {
                        return end(Status.FAILED, action.reason());
                    }
                    case DONE -> {
                        action = null;
                        if (steps.get(index).drops()) waited = 0;
                        else index++;
                    }
                }
            }
            return status;
        }

        @Override
        public String reason() {
            return reason;
        }

        @Override
        public void cancel() {
            if (status != Status.RUNNING) return;
            if (action != null && action.status() == Action.Status.RUNNING) body.cancel();
            end(Status.FAILED, "cancelled");
        }

        private Status end(Status to, String why) {
            status = to;
            reason = why;
            return status;
        }
    }
}
