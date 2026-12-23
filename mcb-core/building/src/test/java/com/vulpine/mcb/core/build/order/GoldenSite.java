package com.vulpine.mcb.core.build.order;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.sim.GoldenWorlds;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/** A recorded site, its board, and one {@link PlaceRules} kept through whatever a test does to them. */
public final class GoldenSite {
    public final SimWorld world;
    public final Template template;
    public final BuildBoard board;
    public final PlaceRules kept;
    public final Map<String, Integer> items = new HashMap<>();
    public final Set<Cell> deferred = new HashSet<>();
    public final Set<Cell> scaffolds = new HashSet<>();
    public Predicate<Cell> unloaded;
    private final List<String> kinds;

    public GoldenSite(String file) {
        this(file, c -> false);
    }

    public GoldenSite(String file, Predicate<Cell> unloaded) {
        JsonObject golden = OrderGoldens.load(file);
        JsonObject in = golden.getAsJsonArray("snapshots_zones").get(0).getAsJsonObject().getAsJsonObject("input");
        this.unloaded = unloaded;
        world = GoldenWorlds.fromJson(in.get("world"));
        template = OrderGoldens.template(golden);
        WorldView seen = c -> this.unloaded.test(c) ? null : world.state(c);
        board = new BuildBoard(template, Facts.vanilla(), seen, BuildBoard.watchBox(template, 1));
        world.watch(board.watch(), board);
        items.putAll(OrderGoldens.inventory(in.getAsJsonObject("inventory")));
        kinds = new ArrayList<>(items.keySet());
        kept = new PlaceRules(board);
    }

    public static List<String> files() {
        return OrderGoldens.FILES;
    }

    public Stock stock() {
        return Stock.of(Map.copyOf(items));
    }

    public Plan plan() {
        return kept.plan(stock(), Set.copyOf(deferred), Set.copyOf(scaffolds));
    }

    public void place(int i) {
        world.set(board.cell(i), board.target(i));
    }

    /**
     * One thing that happens on a site: blocks placed or broken anywhere, cells put off and taken up again, items
     * coming and going, a scaffold.
     *
     * @return what it was
     */
    public String step(Random random, Plan plan) {
        int i = random.nextInt(board.size());
        Cell c = board.cell(i);
        int what = random.nextInt(20);
        if (what < 9 && plan.placeList().openCount() > 0) {
            PlaceList list = plan.placeList();
            // A few at once: bodies place in the same tick.
            for (int n = random.nextInt(4); n >= 0; n--) {
                place(board.index(list.get(list.openRank(random.nextInt(list.openCount()))).cell()));
            }
            return "placed what the plan has open";
        }
        if (what < 11) {
            place(i);
            return "placed " + c;
        }
        if (what < 14) {
            world.set(c, "minecraft:air");
            return "broke " + c;
        }
        if (what == 14) {
            world.set(c.offset(random.nextInt(3) - 1, random.nextInt(3) - 1, random.nextInt(3) - 1), "minecraft:stone");
            return "put stone by " + c;
        }
        if (what == 15) {
            deferred.add(c);
            return "put off " + c;
        }
        if (what == 16) {
            deferred.clear();
            return "took up what was put off";
        }
        if (what == 17 && !kinds.isEmpty()) {
            String item = kinds.get(random.nextInt(kinds.size()));
            items.put(item, 0);
            return "ran out of " + item;
        }
        if (what == 18 && !kinds.isEmpty()) {
            String item = kinds.get(random.nextInt(kinds.size()));
            items.put(item, 1 + random.nextInt(500));
            return "fetched " + item;
        }
        Cell side = c.offset(random.nextInt(3) - 1, 0, random.nextInt(3) - 1);
        world.set(side, "minecraft:dirt");
        scaffolds.add(side);
        return "scaffold at " + side;
    }
}
