package com.vulpine.mcb.core.build.order;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.Diff;
import com.vulpine.mcb.core.build.rules.ItemCount;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Port of build_order_sim.simulate (the oracle that recorded golden/order sequences): the template on
 * flat ground, one next_actions batch at a time through the adapter, a body that teleports to the
 * cheapest stance in reach of each batch's first act. The board is fed by the world's changes, so the
 * replay also runs the incremental board path.
 */
final class OrderSim {
    static final double EYE = 1.62;
    static final int SWING = 3;
    static final int SEARCH = 5;
    static final List<String> TOOLS = List.of("iron_axe", "iron_shovel", "iron_hoe", "iron_pickaxe");
    static final List<String> SCAFFOLD_ITEMS =
        List.of(ItemIds.SCAFFOLDING, ItemIds.DIRT,"minecraft:cobblestone", "minecraft:netherrack");

    record Result(int cells, int placed, int missing, List<Cell> stances, int floatingStances, int scaffolds, int batches,
                  int calls, String stop, List<Cell> placements, JsonArray batchLog, long planNanos) {}

    private final Template template;
    private final BlockFacts facts;
    private final Ground world;

    OrderSim(Template template, BlockFacts facts) {
        this.template = template;
        this.facts = facts;
        this.world = new Ground(template.origin().y() - 1, "minecraft:dirt");
    }

    Result run(int maxBatches) {
        LinkedHashMap<String, Integer> inv = inventory();
        Set<Cell> scaffolds = new HashSet<>();
        Set<Cell> skipped = new HashSet<>();
        Set<Cell> want = new HashSet<>();
        template.cells().forEach((p, s) -> {
            if (!States.AIR.contains(States.parse(s).name())) want.add(p);
        });
        BuildBoard board = new BuildBoard(template, facts, world, BuildBoard.watchBox(template, 1));
        world.listener = board;
        PlaceRules rules = new PlaceRules(board);
        Cell body = template.origin().offset(-3, 0, -3);
        List<Cell> stances = new ArrayList<>(List.of(body));
        List<Cell> placements = new ArrayList<>();
        JsonArray log = new JsonArray();
        Map<Cell, Integer> tries = new HashMap<>();
        Cell last = null;
        int batches = 0, calls = 0, floating = 0, scaffoldActs = 0;
        long planNanos = 0;
        String stop = "max_batches";
        for (int b = 0; b < maxBatches; b++) {
            long t0 = System.nanoTime();
            Plan plan = rules.plan(Stock.of(inv), skipped, scaffolds);
            planNanos += System.nanoTime() - t0;
            List<Act> acts = NextActionsAdapter.fromPlan(board, plan, inv, 32, scaffolds, body, last, false);
            JsonObject entry = new JsonObject();
            entry.addProperty("call", calls++);
            entry.add("near", Act.pos(body));
            entry.add("focus", last == null ? com.google.gson.JsonNull.INSTANCE : Act.pos(last));
            JsonArray logged = new JsonArray();
            entry.add("actions", logged);
            log.add(entry);
            if (acts.isEmpty()) {
                stop = "done";
                break;
            }
            if (acts.get(0) instanceof Act.Need need) {
                List<String> shortItems = new ArrayList<>(new TreeSet<>(need.items().keySet()));
                shortItems.removeIf(i -> inv.getOrDefault(i, 0) >= need.items().get(i));
                stop = "need_materials " + (shortItems.isEmpty() ? "[]" : "['" + String.join("', '", shortItems) + "']");
                for (Act a : acts) logged.add(a.json());
                break;
            }
            batches++;
            Cell target = acts.get(0).pos();
            Set<Cell> reserved = new HashSet<>();
            for (Cell p : want) if (!Objects.equals(world.state(p), template.cells().get(p))) reserved.add(p);
            if (!inReach(body, target) || !standable(body, reserved)) {
                Set<Cell> avoid = tries.getOrDefault(target, 0) > 0 ? Set.of(body) : Set.of();
                Stance s = stance(target, body, reserved, avoid);
                body = s.feet;
                stances.add(body);
                if (s.floating) floating++;
            }
            int done = 0;
            for (Act act : acts) {
                JsonObject j = act.json();
                boolean apply = inReach(body, act.pos()) && !act.pos().equals(body) && !act.pos().equals(body.offset(0, 1, 0));
                j.addProperty("applied", apply);
                logged.add(j);
                if (!apply) continue;
                apply(act, inv);
                done++;
                if (act instanceof Act.Scaffold) scaffoldActs++;
                if (act instanceof Act.Place) {
                    last = act.pos();
                    placements.add(act.pos());
                }
            }
            if (done == 0) {
                int n = tries.merge(target, 1, Integer::sum);
                if (n >= 3) skipped.add(target);
            }
        }
        Diff.Progress counts = Diff.progress(template, world, false);
        return new Result(want.size(), counts.correct(), counts.missing(), stances, floating, scaffoldActs, batches, calls,
            stop, placements, log, planNanos);
    }

    private LinkedHashMap<String, Integer> inventory() {
        LinkedHashMap<String, Integer> inv = new LinkedHashMap<>();
        for (String t : TOOLS) inv.put("minecraft:" + t, 1);
        for (String state : template.cells().values()) {
            ItemCount got = Materials.itemForState(state, facts);
            if (got != null) inv.put(got.item(), 100_000);
            String ident = States.parse(state).name();
            if (ident.startsWith("minecraft:potted_")) inv.put("minecraft:" + ident.substring("minecraft:potted_".length()), 100_000);
        }
        for (String item : SCAFFOLD_ITEMS) inv.put(item, 100_000);
        inv.put("minecraft:dirt", 100_000);
        return inv;
    }

    private void apply(Act act, Map<String, Integer> inv) {
        String item = null;
        int count = 1;
        switch (act) {
            case Act.Break b -> world.set(b.pos(), BlockState.AIR);
            case Act.Use u -> {
                String cur = world.state(u.pos());
                if (cur.equals(Materials.POT) && u.item() != null) {
                    world.set(u.pos(), "minecraft:potted_" + u.item().substring("minecraft:".length()));
                } else if (cur.contains("open=")) {
                    String flip = cur.replace("open=false", "open=TRUE").replace("open=true", "open=false");
                    world.set(u.pos(), flip.replace("open=TRUE", "open=true"));
                }
                item = u.item();
            }
            case Act.Scaffold s -> {
                world.set(s.pos(), s.item());
                item = s.item();
            }
            case Act.Place p -> {
                BlockState st = States.parse(p.state());
                if ("foot".equals(st.property("part"))) {
                    int[] v = Dirs.of(st.property("facing"));
                    world.set(p.pos().offset(v[0], v[1], v[2]), p.state().replace("part=foot", "part=head"));
                }
                world.set(p.pos(), p.state());
                if ("lower".equals(st.property("half"))) world.set(p.pos().offset(0, 1, 0), p.state().replace("half=lower", "half=upper"));
                item = p.item();
                count = p.count();
            }
            case Act.Need n -> throw new IllegalStateException("need is not applied");
        }
        if (item != null && inv.containsKey(item)) inv.merge(item, -count, Integer::sum);
    }

    private boolean solid(Cell p) {
        String s = world.state(p);
        return States.isSolid(s, facts) || States.isScaffolding(s);
    }

    private boolean standable(Cell feet, Set<Cell> reserved) {
        Cell head = feet.offset(0, 1, 0);
        return solid(feet.offset(0, -1, 0)) && !solid(feet) && !solid(head) && !reserved.contains(feet) && !reserved.contains(head);
    }

    static boolean inReach(Cell feet, Cell cell) {
        double dx = feet.x() + 0.5 - (cell.x() + 0.5), dy = feet.y() + EYE - (cell.y() + 0.5), dz = feet.z() + 0.5 - (cell.z() + 0.5);
        return Math.sqrt(dx * dx + dy * dy + dz * dz) <= 4.5;
    }

    static double cost(Cell a, Cell b) {
        long dx = a.x() - b.x(), dz = a.z() - b.z();
        return Math.sqrt((double) (dx * dx + dz * dz)) + Math.abs(a.y() - b.y());
    }

    private record Stance(Cell feet, boolean floating) {}

    private Stance stance(Cell target, Cell body, Set<Cell> reserved, Set<Cell> avoid) {
        Cell best = null, floating = null;
        double bestCost = 0, floatingCost = 0;
        for (int x = target.x() - SEARCH; x <= target.x() + SEARCH; x++) {
            for (int z = target.z() - SEARCH; z <= target.z() + SEARCH; z++) {
                for (int y = target.y() - SEARCH; y <= target.y() + SEARCH; y++) {
                    Cell feet = new Cell(x, y, z), head = feet.offset(0, 1, 0);
                    if (avoid.contains(feet) || !inReach(feet, target)) continue;
                    if (feet.equals(target) || head.equals(target)) continue;
                    double c = cost(body, feet);
                    if (standable(feet, reserved)) {
                        if (best == null || c < bestCost || c == bestCost && feet.compareTo(best) < 0) {
                            best = feet;
                            bestCost = c;
                        }
                    } else if (!reserved.contains(feet) && !reserved.contains(head) && !solid(feet) && !solid(head)
                        && y > world.groundY) {
                        if (floating == null || c < floatingCost || c == floatingCost && feet.compareTo(floating) < 0) {
                            floating = feet;
                            floatingCost = c;
                        }
                    }
                }
            }
        }
        if (best != null) return new Stance(best, false);
        if (floating != null) return new Stance(floating, true);
        throw new IllegalStateException("no stance for " + target);
    }

    /** Walks, distance, climb, descent and swings over the stance list (build_order_sim.measure). */
    static Map<String, Double> measure(List<Cell> stances) {
        double walks = 0, distance = 0, climb = 0, descent = 0, swings = 0;
        for (int i = 1; i < stances.size(); i++) {
            Cell a = stances.get(i - 1), b = stances.get(i);
            walks++;
            distance += cost(a, b);
            climb += Math.max(0, b.y() - a.y());
            descent += Math.max(0, a.y() - b.y());
            if (Math.abs(b.y() - a.y()) >= SWING) swings++;
        }
        return Map.of("walks", walks, "walk_distance", Math.round(distance * 10) / 10.0, "climb", climb,
            "descent", descent, "swings", swings);
    }

    /** Flat ground: ground at and below groundY, air above, plus what was set; changes go to the board. */
    static final class Ground implements com.vulpine.mcb.core.world.WorldView {
        final int groundY;
        final String ground;
        final Map<Cell, String> cells = new HashMap<>();
        com.vulpine.mcb.core.world.WorldChanges listener;

        Ground(int groundY, String ground) {
            this.groundY = groundY;
            this.ground = ground;
        }

        @Override
        public String state(Cell c) {
            String s = cells.get(c);
            return s != null ? s : c.y() <= groundY ? ground : BlockState.AIR;
        }

        void set(Cell c, String s) {
            String was = state(c);
            cells.put(c, s);
            if (listener != null && !was.equals(s)) listener.onChange(c, was, s);
        }
    }

    /** Facing names to unit vectors (build_plan._VEC). */
    static final class Dirs {
        private Dirs() {}

        static int[] of(String facing) {
            return switch (facing) {
                case "north" -> new int[] {0, 0, -1};
                case "south" -> new int[] {0, 0, 1};
                case "west" -> new int[] {-1, 0, 0};
                case "east" -> new int[] {1, 0, 0};
                case "up" -> new int[] {0, 1, 0};
                default -> new int[] {0, -1, 0};
            };
        }
    }
}
