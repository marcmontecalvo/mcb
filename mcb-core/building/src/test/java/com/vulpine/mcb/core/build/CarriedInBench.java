package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A big build by a survival crew with its whole bill of materials in shulker boxes beside the site. Not a test: run it with
 * {@code :building:carriedIn -Pplan=<file> -Pcrew=8 -Pticks=200000 [-Pbox=x,y,z,x,y,z]}; the box (template cells) builds a piece only.
 * Every 1,000 ticks it prints how far the crew is and what each body does.
 */
final class CarriedInBench {
    private static final int FLOOR = 64;
    private static final Map<String, Integer> KIT = Map.of("minecraft:iron_pickaxe", 1, "minecraft:iron_axe", 1, "minecraft:iron_shovel", 1,
        "minecraft:iron_hoe", 1, "minecraft:shears", 1, "minecraft:cooked_beef", 64, "minecraft:scaffolding", 128, "minecraft:dirt", 64);

    private CarriedInBench() {}

    public static void main(String[] args) {
        Template whole = Template.load(Path.of(args[0]), new Cell(0, FLOOR, 0), 0, false);
        int bodies = Integer.parseInt(args[1]);
        long limit = Long.parseLong(args[2]);
        Template template = args.length > 3 && !args[3].isBlank() ? piece(whole, args[3]) : whole;
        SimWorld world = new SimWorld();
        world.rest(c -> c.y() < FLOOR - 1 ? "minecraft:dirt" : c.y() == FLOOR - 1 ? "minecraft:grass_block[snowy=false]" : "minecraft:air");
        List<Cell> boxes = boxes(world, template);
        SimBuild b = new SimBuild(world, template, BuildOptions.defaults(), boxes);
        Cell low = template.origin();
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(low.x() - 8, FLOOR, low.z() + 2 * i), KIT);
        b.start();
        System.out.println("START total " + b.job.snapshot().get("total") + " boxes " + boxes.size() + " bodies " + bodies);
        long began = System.nanoTime(), slowest = 0, spent = 0;
        Object last = null;
        long moved = 0;
        for (long t = 0; t < limit && !b.job.status().terminal(); t++) {
            long s = System.nanoTime();
            b.sim.step();
            long took = System.nanoTime() - s;
            slowest = Math.max(slowest, took);
            spent += took;
            if (t % 1000 != 0) continue;
            Map<String, Object> now = b.job.snapshot();
            if (!now.get("done").equals(last)) moved = t;
            last = now.get("done");
            System.out.printf("T %d %s %s of %s, scaffolds %d, wall %d s, ms mean %.1f most %.0f, short %s%n", t, now.get("phase"), last,
                now.get("total"), b.job.board().scaffolds().size(), (System.nanoTime() - began) / 1_000_000_000L, spent / 1e6 / (t % 1000 == 0 && t > 0 ? 1000 : 1),
                slowest / 1e6, now.get("shortfall"));
            slowest = spent = 0;
            if (t % 5000 == 0 || t - moved >= 2000) {
                ((Map<?, ?>) now.get("bodies")).forEach((id, body) -> System.out.println("   " + id + " at " + at(b, id.toString()) + " " + body));
                System.out.println("   deferred " + ((List<?>) now.get("deferred")).stream().limit(12).toList());
            }
            if (t - moved >= 12_000) {
                System.out.println("STILL for 12,000 ticks");
                break;
            }
        }
        System.out.println("END " + b.job.status() + " " + b.job.snapshot().get("stop") + " tick " + b.sim.tick() + " done " + b.job.snapshot().get("done")
            + " of " + b.job.snapshot().get("total"));
        StageBench.left(b.job, world).entrySet().stream().limit(200).forEach(e -> System.out.println("LEFT " + e.getKey() + " " + e.getValue()));
    }

    private static Cell at(SimBuild b, String id) {
        SimBody body = b.sim.body(id);
        return body == null ? null : body.feet();
    }

    private static Template piece(Template whole, String corners) {
        int[] c = Arrays.stream(corners.split(",")).mapToInt(Integer::parseInt).toArray();
        Cell o = whole.origin();
        Box box = new Box(o.offset(c[0], c[1], c[2]), o.offset(c[3], c[4], c[5]));
        Map<Cell, String> cells = new LinkedHashMap<>();
        whole.cells().forEach((cell, state) -> { if (box.contains(cell)) cells.put(cell, state); });
        return com.vulpine.mcb.core.build.testing.BuildRig.template(cells, whole.data());
    }

    /** The bill of materials and a tenth of spare dirt, in shulker boxes in rows west of the site with a walkway between them. */
    private static List<Cell> boxes(SimWorld world, Template template) {
        Map<String, Integer> bill = new TreeMap<>();
        template.buildable().cells().values().forEach(s -> Materials.cost(s, Facts.vanilla()).forEach((item, n) -> bill.merge(item, n, Integer::sum)));
        bill.computeIfPresent("minecraft:water_bucket", (k, n) -> Math.min(n, 8));
        bill.merge("minecraft:scaffolding", 1024, Integer::sum);
        bill.merge("minecraft:dirt", 1024, Integer::sum);
        List<Map<String, Integer>> loads = new ArrayList<>();
        Map<String, Integer> load = new TreeMap<>();
        int slots = 0;
        for (var e : bill.entrySet()) {
            int size = ItemFacts.vanilla().stackSize(e.getKey());
            for (int left = e.getValue(); left > 0; left -= size) {
                if (slots == 27) {
                    loads.add(load);
                    load = new TreeMap<>();
                    slots = 0;
                }
                load.merge(e.getKey(), Math.min(left, size), Integer::sum);
                slots++;
            }
        }
        loads.add(load);
        List<Cell> out = new ArrayList<>();
        Cell low = template.origin();
        for (int i = 0; i < loads.size(); i++) {
            Cell c = new Cell(low.x() - 12 - 3 * (i / 16), FLOOR, low.z() + 2 * (i % 16));
            world.putContainer(c, "minecraft:shulker_box[facing=up]", loads.get(i));
            out.add(c);
        }
        return out;
    }
}
