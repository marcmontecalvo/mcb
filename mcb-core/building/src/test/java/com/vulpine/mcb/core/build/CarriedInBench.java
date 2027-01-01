package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.PlaceStatus;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * A big build by a survival crew with its whole bill of materials in shulker boxes beside the site. Not a test: run it with
 * {@code :building:carriedIn -Pplan=<file> -Pcrew=8 -Pticks=200000 [-Pbox=x,y,z,x,y,z]}; the box (template cells) builds a piece only.
 * Every 1,000 ticks it prints how far the crew is and what each body does. {@code -Dbench.save=<file>} keeps the state every 5,000
 * ticks in {@code <file>-<tick>}, {@code -Dbench.give=<item>=<n>} puts more into the boxes with room when it goes on, {@code -Dbench.from=<such a file>} goes on from there (same plan and box), and {@code -Dbench.trace=b0,b2}
 * prints what these bodies turn to, each time. {@code -Dbench.down=<n>} puts the plan so many blocks into the ground,
 * {@code -Dbench.kit=<item>=<n>} gives each body so many of an item more. With {@code -Dbench.built=<n>} the
 * lowest n layers stand from the start, to see how the crew does further up without the hours it takes to get there.
 */
final class CarriedInBench {
    private static final int FLOOR = 64;
    private static final Map<String, Integer> KIT = Map.of("minecraft:iron_pickaxe", 1, "minecraft:iron_axe", 1, "minecraft:iron_shovel", 1,
        "minecraft:iron_hoe", 1, "minecraft:shears", 1, "minecraft:cooked_beef", 64, "minecraft:scaffolding", 128, "minecraft:dirt", 64);

    private CarriedInBench() {}

    /** What each body begins with: the kit, and {@code -Dbench.kit=<item>=<n>} besides. */
    private static Map<String, Integer> kit() {
        Map<String, Integer> kit = new HashMap<>(KIT);
        String[] more = System.getProperty("bench.kit", "").split("=");
        if (more.length == 2) kit.put(more[0], Integer.parseInt(more[1]));
        return kit;
    }

    /** The tick in hand began then; {@code -Dbench.slow=<ms>} prints where the thread is while one takes longer. */
    private static volatile long stepping;

    private static void watch(Thread main) {
        long slow = Long.getLong("bench.slow", 0) * 1_000_000;
        if (slow == 0) return;
        Thread w = new Thread(() -> {
            while (main.isAlive()) {
                long since = stepping;
                if (since != 0 && System.nanoTime() - since > slow) {
                    System.out.println("SLOW " + (System.nanoTime() - since) / 1_000_000 + " " + Arrays.stream(main.getStackTrace()).limit(40)
                        .map(e -> e.getClassName().replaceAll(".*\\.", "") + "." + e.getMethodName() + ":" + e.getLineNumber()).toList());
                }
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        w.setDaemon(true);
        w.start();
    }

    public static void main(String[] args) {
        Template whole = Template.load(Path.of(args[0]), new Cell(0, FLOOR - Integer.getInteger("bench.down", 0), 0), 0, false);
        int bodies = Integer.parseInt(args[1]);
        long limit = Long.parseLong(args[2]);
        Template template = args.length > 3 && !args[3].isBlank() ? piece(whole, args[3]) : whole;
        SimWorld world = new SimWorld().drops(Boolean.getBoolean("bench.direct") ? SimWorld.DropMode.DIRECT : SimWorld.DropMode.ENTITIES);
        world.rest(c -> c.y() < FLOOR - 1 ? "minecraft:dirt" : c.y() == FLOOR - 1 ? "minecraft:grass_block[snowy=false]" : "minecraft:air");
        Saved from = System.getProperty("bench.from") == null ? null : Saved.read(Path.of(System.getProperty("bench.from")));
        String[] give = System.getProperty("bench.give", "").split("=");
        if (from != null && give.length == 2) {
            int left = Integer.parseInt(give[1]);
            for (HashMap<String, Integer> box : from.stock) { // into the slots that are free, a stack of 64 each
                int slots = 27 - box.entrySet().stream().mapToInt(e -> Math.ceilDiv(e.getValue(), ItemFacts.vanilla().stackSize(e.getKey()))).sum(), n = Math.min(left, 64 * Math.max(0, slots));
                if (n > 0) box.merge(give[0], n, Integer::sum);
                left -= n;
            }
        }
        int built = Integer.getInteger("bench.built", 0);
        if (built > 0) template.cells().forEach((c, state) -> {
            if (c.y() < template.origin().y() + built) world.set(c, state);
        });
        List<Cell> boxes = from == null ? boxes(world, template) : from.stand(world);
        SimBuild b = new SimBuild(world, template, BuildOptions.defaults(), boxes);
        Cell low = template.origin();
        if (from == null) for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(low.x() - 8, FLOOR, low.z() + 2 * i), kit());
        else {
            from.bodies.forEach((id, at) -> {
                String slab = world.state(cell(at)); // the simulator starts nobody on one: it is put under the body again
                boolean onSlab = slab != null && (slab.contains("_slab[type=bottom") || slab.contains("cauldron"));
                if (onSlab) world.set(cell(at), "minecraft:air");
                Cell under = cell(at).offset(0, -1, 0);
                String gate = world.state(under); // half a block into the cell over it, like a slab in that cell
                boolean onGate = gate != null && gate.contains("fence_gate") && gate.contains("open=false");
                if (onGate) world.set(under, "minecraft:stone");
                boolean stands = b.sim.rules().standable(world, cell(at)) && b.sim.bodies().stream().noneMatch(x -> x.feet().distanceSquared(cell(at)) <= 2);
                if (!stands) System.out.println("MOVED " + id + " from " + cell(at) + " on " + world.state(cell(at).offset(0, -1, 0)) + " in " + world.state(cell(at)));
                b.add(id, stands ? cell(at) : new Cell(low.x() - 20, FLOOR, low.z() + 2 * from.bodies.headMap(id).size()), from.bags.get(id));
                if (onSlab) {
                    world.set(cell(at), slab);
                    b.sim.body(id).setPose(cell(at).x() + 0.5, cell(at).y() + (slab.contains("cauldron") ? 0.25 : 0.5), cell(at).z() + 0.5);
                }
                if (onGate) {
                    world.set(under, gate);
                    b.sim.body(id).setPose(cell(at).x() + 0.5, cell(at).y() + 0.5, cell(at).z() + 0.5);
                }
            });
            // bench.pose=b1:93.5,68.5,127.5;...: exactly where a live body stood
            for (String one : System.getProperty("bench.pose", "").split(";")) if (!one.isEmpty()) {
                double[] at = Arrays.stream(one.substring(3).split(",")).mapToDouble(Double::parseDouble).toArray();
                b.sim.body(one.substring(0, 2)).setPose(at[0], at[1], at[2]);
            }
            b.job.goOn(from.progress);
        }
        String walk = System.getProperty("bench.goto", ""); // b9:83,250,28 : that walk alone, tick by tick
        if (!walk.isEmpty()) {
            walked(b, walk.substring(0, 2), Cell.parse(walk.substring(3)));
            return;
        }
        b.start();
        if (Boolean.getBoolean("bench.cleanup")) { // the clean-up at once, as after a long standstill
            b.run(2);
            giveUp(b.job);
        }
        // a crew that goes on remembers its boxes: unread, ten bots took all loads on trust and went by other rules than live
        if (from != null) for (Cell c : boxes) b.job.crew().ledger().stock().observe(c, b.sim.world().container(c).orElseThrow().snapshot().counts(), 0, "b0");
        Set<String> traced = Set.of(System.getProperty("bench.trace", "").split(","));
        Map<String, String> was = new HashMap<>();
        Map<String, Map<String, Integer>> bags = new HashMap<>();
        Set<String> paths = Set.of(System.getProperty("bench.path", "").split(","));
        if (Boolean.getBoolean("bench.placed")) b.sim.onNavigation((id, e) -> { // the walks that put up more than a few blocks
            String detail = String.valueOf(e.fields().get("detail"));
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("placed=(\\d+)").matcher(detail);
            if (e.name().equals("walk_finished") && m.find() && Integer.parseInt(m.group(1)) > 9) System.out.println("PLACED " + id + " " + b.job.stats().get(id).task + " " + e.fields());
        });
        if (!paths.contains("")) b.sim.onNavigation((id, e) -> { if (paths.contains(id)) System.out.println("NAV " + id + " " + e); });
        String digs = System.getProperty("bench.dig", ""); // b9:83,250,28 : that body digs in for the block there, and nobody does anything else
        if (!digs.isEmpty()) {
            dugIn(b, digs.substring(0, 2), Cell.parse(digs.substring(3)));
            return;
        }
        System.out.println("START total " + b.job.snapshot().get("total") + " boxes " + boxes.size() + " bodies " + bodies);
        Set<String> told = Set.of(System.getProperty("bench.events", "").split(",")); // these kinds of events are printed
        long[] heard = {0};
        watch(Thread.currentThread());
        long began = System.nanoTime(), slowest = 0, spent = 0;
        Object last = null;
        long moved = 0;
        Map<String, Cell> steps = new HashMap<>();
        int dug = 0;
        for (long t = 0; t < limit && !b.job.status().terminal(); t++) {
            long s = System.nanoTime();
            stepping = s;
            b.sim.step();
            stepping = 0;
            long took = System.nanoTime() - s;
            slowest = Math.max(slowest, took);
            spent += took;
            if (!traced.contains("")) {
                b.job.stats().forEach((id, st) -> {
                    if (!traced.contains(id)) return;
                    String now = st.state + " " + st.task;
                    if (b.sim.body(id) != null) {
                        Cell feet = b.sim.body(id).feet(), before = steps.put(id, feet);
                        if (before != null && before.distanceSquared(feet) > 6) System.out.println("JUMP " + b.sim.tick() + " " + id + " " + before.text() + " to " + feet.text() + " health " + b.sim.body(id).vitals().health());
                    }
                    if (!now.equals(was.put(id, now))) System.out.println("TR " + b.sim.tick() + " " + id + " at " + at(b, id) + " " + now + " " + st.failed);
                    if (st.state.equals("fetching") && b.sim.body(id) != null) {
                        Map<String, Integer> bag = new TreeMap<>(b.sim.body(id).inventory().counts());
                        Map<String, Integer> before = bags.put(id, bag);
                        if (before != null && !bag.equals(before)) {
                            Map<String, Integer> diff = new TreeMap<>(bag);
                            before.forEach((item, k) -> diff.merge(item, -k, Integer::sum));
                            diff.values().removeIf(k -> k == 0);
                            System.out.println("BAG " + b.sim.tick() + " " + id + " at " + at(b, id).text() + " " + diff);
                        }
                    } else bags.remove(id);
                });
            }
            for (String id : System.getProperty("bench.path", "").split(",")) {
                if (!id.isEmpty() && b.sim.body(id) != null && !String.valueOf(at(b, id)).equals(was.put("path " + id, String.valueOf(at(b, id))))) {
                    System.out.println("AT " + b.sim.tick() + " " + id + " " + at(b, id).text());
                }
            }
            String[] ask = System.getProperty("bench.ask", "").split(",");
            if (ask.length == 2 && Long.parseLong(ask[0]) == t) asked(b, b.sim.body(ask[1]));
            if (t == 2) walks(b);
            if (t == 2 && Boolean.getBoolean("bench.houses")) houses(b);
            if (t == 1 && System.getProperty("bench.look") != null) {
                for (String at : System.getProperty("bench.look").split(";")) looked(b, at);
            }
            if (System.getProperty("bench.save") != null && t > 0 && t % 5000 == 0) Saved.of(b, template, boxes).write(Path.of(System.getProperty("bench.save") + "-" + t));
            if (!told.contains("")) for (var e : b.sim.hub().events(heard[0])) {
                heard[0] = Math.max(heard[0], e.seq());
                if (told.contains(e.type())) System.out.println("EV " + t + " " + e.type() + " " + e.data());
            }
            for (String id : System.getProperty("bench.tasks", "").split(",")) if (!id.isEmpty()) { // what the body does, as it changes
                String now = b.job.stats().get(id).task + " failed " + b.job.stats().get(id).failed;
                if (!now.equals(tasks.put(id, now))) System.out.println("TASK " + t + " " + id + " " + at(b, id).text() + " " + now);
            }
            if (Boolean.getBoolean("bench.raised")) { // who puts scaffolds up, and while it does what
                Map<Cell, ?> up = b.job.board().scaffolds();
                for (Cell c : up.keySet()) if (raised.add(c) && t > 0) {
                    Cell by = c;
                    String id = b.sim.bodies().stream().min(java.util.Comparator.comparingLong(x -> x.feet().distanceSquared(by))).orElseThrow().id();
                    String why = id + " " + b.job.stats().get(id).task;
                    raisedBy.merge(why, 1, Integer::sum);
                }
                if (t % 1000 == 999) {
                    raisedBy.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(12).forEach(e -> System.out.println("RAISED " + e.getValue() + " " + e.getKey()));
                    raisedBy.clear();
                }
            }
            String[] legs = System.getProperty("bench.legs", "").split(":"); // tick:x,y,z:x,y,z the way the crew knows from one to the other
            if (legs.length == 3 && Long.parseLong(legs[0]) == t) {
                Cell one = Cell.parse(legs[1]), other = Cell.parse(legs[2]);
                System.out.println("LEGS " + new BoxWays(b.job.crew()).legs(one, other) + " out from it " + b.job.crew().waysOut.from(other.offset(1, 0, 0), Map.of())
                    + " known " + b.job.crew().siteWalks.known(other.offset(1, 0, 0)));
                StringBuilder floors = new StringBuilder();
                for (int y = 60; y < 325; y++) floors.append(y).append(':').append(b.job.crew().siteWalks.level(y).size()).append(' ');
                System.out.println("LEGS floors " + floors);
                for (Cell box : b.job.crew().ledger().containerCells()) {
                    List<Cell> way = new BoxWays(b.job.crew()).legs(one, box);
                    System.out.println("LEGS box " + box.text() + " " + way.size() + " stands " + b.job.crew().reach().world().standable(box.offset(1, 0, 0)));
                }
            }
            if (t % 1000 != 0) continue;
            Map<String, Object> now = b.job.snapshot();
            int broken = b.job.stats().values().stream().mapToInt(st -> st.broken).sum(); // ground is dug out long before a block goes in
            if (!now.get("done").equals(last) || broken != dug) moved = t;
            last = now.get("done");
            dug = broken;
            System.out.printf("T %d %s %s of %s, broken %d, scaffolds %d, wall %d s, ms mean %.1f most %.0f, short %s%n", t, now.get("phase"), last,
                now.get("total"), broken, b.job.board().scaffolds().size(), (System.nanoTime() - began) / 1_000_000_000L, spent / 1e6 / (t % 1000 == 0 && t > 0 ? 1000 : 1),
                slowest / 1e6, now.get("shortfall"));
            slowest = spent = 0;
            if (Boolean.getBoolean("bench.pool")) pooled(b);
            if (t % 5000 == 0 || t - moved >= 2000) {
                ((Map<?, ?>) now.get("bodies")).forEach((id, body) -> System.out.println("   " + id + " at " + at(b, id.toString()) + " " + body));
                System.out.println("   deferred " + ((List<?>) now.get("deferred")).stream().limit(12).toList());
                List<Cell> dig = b.job.board().cells(Verdict.BREAK);
                System.out.println("   to break " + dig.size() + " " + dig.stream().limit(2000).map(Cell::text).toList());
            }
            if (t - moved >= 12_000) {
                System.out.println("STILL for 12,000 ticks");
                break;
            }
        }
        System.out.println("END " + b.job.status() + " " + b.job.snapshot().get("stop") + " tick " + b.sim.tick() + " done " + b.job.snapshot().get("done")
            + " of " + b.job.snapshot().get("total"));
        StageBench.left(b.job, world).entrySet().stream().limit(Integer.getInteger("bench.left", 200)).forEach(e -> System.out.println("LEFT " + e.getKey() + " " + e.getValue()));
    }

    private static void walked(SimBuild b, String id, Cell to) {
        SimBody body = b.sim.body(id);
        b.sim.onNavigation((who, e) -> { if (who.equals(id)) System.out.println("WALK " + e); });
        var walk = body.goTo(com.vulpine.mcb.core.body.Goal.standOn(java.util.Set.of(to)), b.job.crew().walkRules(0));
        for (int t = 0; t < 400 && walk.status() == com.vulpine.mcb.core.body.Action.Status.RUNNING; t++) {
            b.sim.step();
            System.out.println("WALK " + t + " " + body.pose() + " health " + body.vitals().health());
        }
        System.out.println("WALK " + walk.status() + " " + walk.reason());
    }

    private static void giveUp(BuildJob job) {
        try {
            var abandon = BuildJob.class.getDeclaredMethod("abandon");
            abandon.setAccessible(true);
            abandon.invoke(job);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final Map<String, String> tasks = new java.util.HashMap<>();
    private static final java.util.Set<Cell> raised = new java.util.HashSet<>();
    private static final Map<String, Integer> raisedBy = new java.util.HashMap<>();

    /** For the cells of {@code -Dbench.walks=x,y,z;x,y,z}: the steps there from where the first body is, and the crew's way out from there. */
    private static void walks(SimBuild b) {
        Crew crew = b.job.crew();
        Cell from = b.sim.bodies().getFirst().feet();
        for (String one : System.getProperty("bench.walks", "").split(";")) if (!one.isEmpty()) {
            Cell c = Cell.parse(one);
            List<Cell> out = crew.waysOut.from(c, Map.of());
            System.out.println("WALKS " + one + " " + crew.siteWalks.walk(from, c) + " stands " + crew.reach().world().standable(c) + " out " + (out == null ? null : out.size() + " by "
                + out.stream().filter(x -> crew.board.scaffolds().containsKey(x) || crew.board.scaffolds().containsKey(x.offset(0, -1, 0))).map(Cell::text).limit(12).toList() + " to " + out.getLast().text())
                + " state " + crew.board.world().state(c));
        }
    }

    /** {@code -Dbench.houses=true}: what hangs together of the places without a way out, from the lowest cell on, with the work and the bodies in it. */
    private static void houses(SimBuild b) {
        Crew crew = b.job.crew();
        for (var body : b.sim.bodies()) crew.waysOut.from(body.feet(), Map.of());
        for (BuildTask t : crew.work(b.sim.tick()).pool().tasks()) for (int dy = 0; dy >= -2; dy--) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Cell c = t.cell().offset(dx, dy, dz);
            if (crew.reach().world().standable(c)) crew.waysOut.from(c, Map.of());
        }
        java.util.Set<Cell> shut = java.util.Set.copyOf(crew.waysOut.pockets()), left = new java.util.HashSet<>(shut);
        System.out.println("HOUSES " + shut.size());
        for (Cell c : shut.stream().sorted(java.util.Comparator.comparingInt(Cell::y).thenComparing(java.util.Comparator.naturalOrder())).toList()) {
            if (!left.contains(c)) continue;
            java.util.Set<Cell> seen = new java.util.HashSet<>();
            crew.reach().beyond(List.of(c), Map.of(), java.util.Set.of(), 400_000, x -> {
                seen.add(x);
                return false;
            });
            left.removeAll(seen);
            if (seen.size() < 200) continue;
            long work = crew.work(b.sim.tick()).pool().tasks().stream().filter(t -> java.util.stream.StreamSupport.stream(new Box(t.cell().offset(-3, -3, -3), t.cell().offset(3, 3, 3)).spliterator(), false).anyMatch(seen::contains)).count();
            System.out.println("HOUSE from " + c.text() + " cells " + seen.size() + " y " + seen.stream().mapToInt(Cell::y).min().getAsInt() + ".." + seen.stream().mapToInt(Cell::y).max().getAsInt()
                + " work " + work + " bodies " + b.sim.bodies().stream().filter(x -> seen.contains(x.feet())).map(x -> x.id()).toList());
        }
    }

    private static void dugIn(SimBuild b, String id, Cell target) {
        SimBody body = b.sim.body(id);
        var place = b.job.crew().whole().place(target);
        BuildTask t = new BuildTask(BuildTask.Kind.PLACE, target, place.state(), null, Map.of(), null, false, 0, false, true, false, false);
        Scout.Dig dig = b.job.crew().digIns.make(id, body.feet(), t, 0);
        System.out.println("DIG " + (dig == null ? null : dig.goal()));
        Crew crew = b.job.crew();
        BreakOuts.Hold in = crew.breakOuts.of(id);
        System.out.println("DIG way in " + (in == null ? null : in.in + " out " + in.blocks));
        for (Cell c : new Box(target.offset(-3, -1, -4), target.offset(3, 4, 4))) {
            String state = crew.board.world().state(c);
            if (!com.vulpine.mcb.core.world.BlockState.isAir(String.valueOf(state))) System.out.println("DIG   " + c.text() + " " + state + (WayIn.comesOut(crew, body, c, 0) ? " comes out" : " stays")
                + (crew.openings.removable(c) ? "" : ", not removable") + (crew.guarded().contains(c) ? ", guarded" : "") + (crew.openings.held().contains(c) ? ", held" : ""));
        }
        var from = body.pose();
        String only = System.getProperty("bench.stand", ""); // x,y,z;x,y,z : these one after the other, each from where the body began
        for (String one : only.split(";")) {
            body.setPose(from.x(), from.y(), from.z());
            var walk = body.goTo(one.isEmpty() ? dig.goal() : com.vulpine.mcb.core.body.Goal.standOn(java.util.Set.of(Cell.parse(one))), dig.rules());
            Cell was = null;
            for (int i = 0; i < 4000 && walk.status() == com.vulpine.mcb.core.body.Action.Status.RUNNING; i++) {
                b.sim.step();
                if (!body.feet().equals(was)) System.out.println("DIG " + i + " at " + (was = body.feet()).text());
            }
            System.out.println("DIG " + one + " " + walk.status() + " " + walk.reason() + " " + walk.detail() + " broke " + walk.broken());
        }
    }

    private static Cell at(SimBuild b, String id) {
        SimBody body = b.sim.body(id);
        return body == null ? null : body.feet();
    }

    /** From where round a cell it can be done, whether or not a body can stand there: {@code -Dbench.look=x,y,z;x,y,z}. */
    private static void looked(SimBuild b, String at) {
        int[] c = Arrays.stream(at.split(",")).mapToInt(Integer::parseInt).toArray();
        Cell target = new Cell(c[0], c[1], c[2]);
        Crew crew = b.job.crew();
        var place = crew.whole().place(target);
        System.out.println("LOOK " + at + " " + (place == null ? "no place" : place.status() + "/" + place.gate() + " " + place.state()) + " now " + crew.board.world().state(target));
        if (place == null) return;
        BuildTask t = new BuildTask(BuildTask.Kind.PLACE, target, place.state(), null, Map.of(), null, false, 0, false, true, false, false);
        Map<String, Integer> why = new TreeMap<>();
        for (Cell feet : new Box(target.offset(-5, -7, -5), target.offset(5, 5, 5))) {
            String no = crew.reach().check(feet, t);
            why.merge(String.valueOf(no), 1, Integer::sum);
            Cell over = feet.offset(0, 1, 0);
            String once = no == null ? no : crew.reach().with(Map.of(feet, com.vulpine.mcb.core.world.BlockState.AIR, over, com.vulpine.mcb.core.world.BlockState.AIR)).check(feet, t);
            if (no != null && once == null) System.out.println("LOOK    with its two cells open from " + feet.text() + " in " + crew.board.world().state(feet) + " head in " + crew.board.world().state(over)
                + " over " + crew.board.world().state(feet.offset(0, -1, 0)) + ", now " + no);
            if (no != null) continue;
            System.out.println("LOOK    from " + feet.text() + " in " + crew.board.world().state(feet) + " over " + crew.board.world().state(feet.offset(0, -1, 0))
                + " stands " + crew.reach().world().standable(feet) + " walk " + crew.siteWalks.walk(new Cell(40, FLOOR, -14), feet));
        }
        System.out.println("LOOK    " + why);
        for (int[] d : new int[][] {{1, 0, 0}, {1, -1, 0}, {1, 1, 0}, {2, 0, 0}}) {
            Cell feet = target.offset(d[0], d[1], d[2]), over = feet.offset(0, 1, 0);
            String air = com.vulpine.mcb.core.world.BlockState.AIR;
            System.out.println("LOOK    beside " + feet.text() + " " + crew.board.world().state(feet) + " scaffold " + crew.board.scaffolds().get(feet) + " now " + crew.reach().check(feet, t) + " in air "
                + crew.reach().with(Map.of(feet, air, over, air)).check(feet, t));
        }
        List<Cell> up = Scaffolder.cells(crew, t, crew.reach(), crew.board.world(), new Cell(40, FLOOR, -14), any -> true, b.job.now());
        System.out.println("LOOK    tower " + up.stream().map(Cell::text).toList());
        for (int y = target.y() + 2; y >= FLOOR - 1; y--) {
            StringBuilder row = new StringBuilder("LOOK    y" + y + " ");
            for (int z = target.z() - 2; z <= target.z() + 2; z++) {
                for (int x = target.x() - 4; x <= target.x() + 4; x++) {
                    String now = crew.board.world().state(new Cell(x, y, z));
                    row.append(now == null || now.contains("air") ? "." : now.contains("leaves") ? "l" : now.contains("log") ? "L" : now.contains("scaff") ? "s" : "#");
                }
                row.append("  ");
            }
            System.out.println(row);
        }
    }

    /** What is ready, for whom, and how high: {@code -Dbench.pool=true}, every 1,000 ticks. */
    private static void pooled(SimBuild b) {
        Crew crew = b.job.crew();
        long now = b.job.now();
        Crew.Work work = crew.work(now);
        Assignment a = crew.supplies.assignment(work, now);
        List<BuildTask> open = work.pool().tasks().stream().filter(t -> !crew.deferrals.deferred(t.cell(), now)).toList();
        List<BuildTask> layer = open.stream().filter(t -> !t.reachOnly()).toList();
        List<BuildTask> riders = open.stream().filter(t -> t.reachOnly() && LocalOrder.layerOk(work, t)).toList();
        System.out.println("POOL " + work.pool().tasks().size() + " open " + open.size() + " layer " + layer.size() + " riders " + riders.size()
            + " zones with layer " + layer.stream().map(BuildTask::zone).distinct().count() + " zones left " + work.zones().size());
        Map<String, Integer> standing = new TreeMap<>();
        Set<Cell> offered = new java.util.HashSet<>();
        for (BuildTask t : work.pool().tasks()) offered.add(t.cell());
        for (Cell c : crew.board.scaffolds().keySet()) {
            String why = offered.contains(c) ? crew.deferrals.deferred(c, now) ? "put off" : crew.scaffoldBusy(c, null) ? "offered, in use" : "offered"
                : crew.heldScaffolds(now).contains(c) ? "held for a walk" : crew.waysOutLeft.kept().contains(c) ? "a way out that stays"
                : crew.guarded().contains(c) ? "guarded" : crew.scaffoldBusy(c, null) ? "in use" : "not offered";
            standing.merge(why, 1, Integer::sum);
        }
        System.out.println("POOL scaffolds " + standing);
        Map<Integer, Integer> heights = new TreeMap<>();
        layer.forEach(t -> heights.merge(t.cell().y(), 1, Integer::sum));
        System.out.println("POOL layer by height " + heights);
        Map<Integer, Integer> above = new TreeMap<>();
        riders.forEach(t -> above.merge(t.cell().y(), 1, Integer::sum));
        System.out.println("POOL riders by height " + above);
        Map<Integer, Map<String, Integer>> statuses = new TreeMap<>();
        for (var p : work.plan().places()) statuses.computeIfAbsent(p.cell().y() / 32 * 32, k -> new TreeMap<>()).merge(p.status() + (p.glazing() ? " glass" : ""), 1, Integer::sum);
        statuses.forEach((y, m) -> System.out.println("POOL from height " + y + " " + m));
        for (SimBody body : b.sim.bodies()) {
            List<BuildTask> mine = layer.stream().filter(t -> crew.supplies.mine(a, t, body.id())).toList();
            long can = mine.stream().filter(t -> LocalOrder.affordable(t, body.inventory())).count();
            long ride = riders.stream().filter(t -> crew.supplies.mine(a, t, body.id()) && LocalOrder.affordable(t, body.inventory())).count();
            System.out.println("POOL " + body.id() + " layer mine " + mine.size() + " affordable " + can + " riders affordable " + ride
                + " zones " + mine.stream().map(BuildTask::zone).distinct().count() + " free slots " + body.inventory().freeSlots()
                + " kinds " + body.inventory().counts().size() + " items " + body.inventory().counts().values().stream().mapToInt(Integer::intValue).sum());
        }
    }

    /** What a body has to do at this tick: {@code -Dbench.ask=<tick>,<body>}. */
    private static void asked(SimBuild b, SimBody body) {
        Crew crew = b.job.crew();
        long now = b.job.now();
        Crew.Work work = crew.work(now);
        Assignment a = crew.supplies.assignment(work, now);
        System.out.println("ASK " + body.id() + " at " + body.pose() + " bag " + body.inventory().counts() + " free " + body.inventory().freeSlots());
        List<BuildTask> open = work.pool().tasks().stream().filter(t -> !crew.deferrals.deferred(t.cell(), now) && !crew.guarded().contains(t.cell())).toList();
        List<BuildTask> mine = open.stream().filter(t -> crew.supplies.mine(a, t, body.id())).toList();
        List<BuildTask> can = mine.stream().filter(t -> LocalOrder.affordable(t, body.inventory())).toList();
        System.out.println("ASK pool " + work.pool().tasks().size() + " open " + open.size() + " mine " + mine.size() + " affordable " + can.size()
            + " layer " + can.stream().filter(t -> LocalOrder.layerOk(work, t)).count() + " not riders " + can.stream().filter(t -> !t.reachOnly()).count());
        open.stream().filter(t -> !t.reachOnly()).limit(25).forEach(t -> System.out.println("ASK open " + t.kind() + " " + t.cell().text() + " " + t.item() + " due " + a.due(t.cell()) + " zone " + t.zone()));
        System.out.println("ASK fetches " + a.fetches(body.id()).stream().limit(12).toList() + " of " + a.fetches(body.id()).size() + " later " + a.carriesLater(body.id()));
        System.out.println("ASK load " + crew.supplies.load(body, a, false, now) + " ahead " + crew.supplies.load(body, a, true, now));
        Set<Cell> ready = new java.util.HashSet<>();
        open.stream().filter(t -> LocalOrder.layerOk(work, t)).forEach(t -> ready.add(t.cell()));
        List<Assignment.Want> next = a.fetches(body.id()).stream().filter(w -> !w.later()).toList();
        Map<String, Integer> lacks = new TreeMap<>();
        next.stream().filter(w -> ready.contains(w.cell())).forEach(w -> w.cost().forEach((item, n) -> lacks.merge(item, n, Integer::sum)));
        System.out.println("ASK round " + crew.supplies.round(body, a, ready, now) + " fetches " + next.size() + " ready " + next.stream().filter(w -> ready.contains(w.cell())).count() + " lacks " + lacks);
        System.out.println("ASK boxes hold " + lacks.keySet().stream().map(i -> i + " " + crew.ledger().stored().getOrDefault(i, 0)).toList());
        Map<String, Integer> unpaid = new TreeMap<>();
        a.unpaid(body.id()).stream().filter(w -> ready.contains(w.cell())).forEach(w -> w.cost().forEach((item, n) -> unpaid.merge(item, n, Integer::sum)));
        System.out.println("ASK unpaid " + unpaid);
        WorkReach.Spots found = crew.reach().spots(body.feet(), can.stream().filter(t -> !t.reachOnly()).limit(60).toList(), Set.of());
        System.out.println("ASK spots " + found.complete() + " " + found.spots().stream().map(x -> x.stand().text() + " walk " + x.walk() + " covers " + x.covers().size()).toList());
        System.out.println("ASK marooned " + new Egress(crew).shut(body.feet()));
        for (Cell c : new Box(body.feet().offset(-2, -1, -2), body.feet().offset(2, -1, 2))) {
            String under = crew.board.world().state(c);
            System.out.println("ASK floor " + c.text() + " " + under + " of the plan " + crew.board.template().cells().get(c) + " " + crew.board.verdict(c) + " by the job " + crew.board.placedByJob(c)
                + " harvests " + crew.reach().harvests(under, body.inventory().counts().keySet()) + " breakable " + BreakOut.breakable(crew, body, c, now)
                + " leads " + (crew.waysOut.from(body.feet(), Map.of(c, "minecraft:air")) != null) + " falls " + crew.reach().dropOut(body.feet(), Map.of(c, "minecraft:air"), new Egress(crew).past(body.feet()), 20));
        }
        System.out.println("ASK way out " + crew.waysOut.from(body.feet(), Map.of()));
        Set<Cell> pocket = new Egress(crew).trap(body.feet());
        System.out.println("ASK pocket " + pocket + (pocket == null ? "" : " break-out " + BreakOut.find(crew, new Egress(crew), body, pocket, false, now)));
        for (int y = 3; y >= -3; y--) for (int z = -4; z <= 4; z++) {
            StringBuilder row = new StringBuilder("ASK    y" + (body.feet().y() + y) + " z" + (body.feet().z() + z) + " ");
            for (int x = -5; x <= 5; x++) row.append(String.format("%-14.14s", com.vulpine.mcb.core.build.rules.States.parse(world(crew, body.feet().offset(x, y, z))).name().replace("minecraft:", "")));
            System.out.println(row);
        }
        Map<String, Integer> why = new TreeMap<>();
        work.plan().places().forEach(c -> why.merge(c.status() + "/" + c.gate(), 1, Integer::sum));
        System.out.println("ASK plan " + why);
        Map<String, Integer> pours = new TreeMap<>();
        work.plan().pours().forEach(c -> pours.merge(c.status().toString(), 1, Integer::sum));
        crew.members().values().forEach(m -> m.inventory().counts().forEach((item, n) -> { if (item.contains("bucket")) System.out.println("ASK bag " + m.id() + " at " + m.pose().cell() + " " + item + " " + n + " shut " + new Egress(crew).shut(m.pose().cell())); }));
        open.stream().filter(t -> t.kind() == BuildTask.Kind.USE || t.item() != null && t.item().contains("bucket")).limit(6).forEach(t -> System.out.println("ASK use " + t + " due " + a.due(t.cell())
            + " spots from " + body.feet() + " " + crew.reach().spots(body.feet(), List.of(t), Set.of()).spots().size()));
        System.out.println("ASK pours " + pours + " scoops " + work.plan().scoops() + " buckets " + crew.stock().entrySet().stream().filter(e -> e.getKey().contains("bucket")).toList()
            + " short " + work.plan().shortfall());
        work.plan().pours().stream().filter(c -> !c.status().toString().startsWith("WAIT")).limit(12).forEach(c -> System.out.println("ASK pour " + c));
        // where the open work lies together, who is to do it, how it gets the block, and whether a stand is known
        Map<Cell, List<BuildTask>> parts = new HashMap<>();
        open.stream().filter(t -> LocalOrder.layerOk(work, t)).forEach(t -> parts.computeIfAbsent(new Cell(t.cell().x() >> 4, t.cell().y() >> 4, t.cell().z() >> 4), k -> new ArrayList<>()).add(t));
        System.out.println("ASK parts " + parts.size() + " with " + parts.values().stream().mapToInt(List::size).sum());
        parts.entrySet().stream().sorted(java.util.Comparator.comparingInt(e -> -e.getValue().size())).limit(30).forEach(e -> {
            Map<String, Integer> who = new TreeMap<>(), what = new TreeMap<>();
            e.getValue().forEach(t -> who.merge(a.due(t.cell()) == null ? "nobody" : a.due(t.cell()).body() + " " + a.due(t.cell()).how(), 1, Integer::sum));
            e.getValue().forEach(t -> what.merge(String.valueOf(t.item()), 1, Integer::sum));
            WorkReach.Spots s = crew.reach().spots(e.getValue().getFirst().cell(), e.getValue().stream().limit(40).toList(), Set.of());
            System.out.println("ASK part " + e.getKey().x() * 16 + "," + e.getKey().y() * 16 + "," + e.getKey().z() * 16 + " " + e.getValue().size() + " " + who + " " + what);
        });
        // zones by what waits above their layer, and what of the layer is still to come
        Map<Object, List<PlaceCell>> zones = new HashMap<>();
        work.plan().places().forEach(c -> { if (c.structure()) zones.computeIfAbsent(c.zone(), k -> new ArrayList<>()).add(c); });
        zones.entrySet().stream().sorted(java.util.Comparator.comparingLong((Map.Entry<Object, List<PlaceCell>> e) ->
            -e.getValue().stream().filter(c -> c.status() == PlaceStatus.ABOVE_LAYER).count())).limit(24).forEach(e -> {
                List<PlaceCell> of = e.getValue();
                Map<String, Integer> how = new TreeMap<>();
                of.forEach(c -> how.merge(c.status() + (c.gate() == null ? "" : "/" + c.gate()), 1, Integer::sum));
                List<PlaceCell> low = of.stream().filter(c -> c.status() != PlaceStatus.ABOVE_LAYER && !c.status().toString().endsWith("HELD"))
                    .sorted(java.util.Comparator.comparingInt((PlaceCell c) -> c.cell().y()).thenComparing(PlaceCell::cell)).limit(3).toList();
                int above = of.stream().filter(c -> c.status() == PlaceStatus.ABOVE_LAYER).mapToInt(c -> c.cell().y()).min().orElse(0);
                System.out.println("ASK zone " + e.getKey() + " " + how + " above from y" + above + " low " + low.stream().map(c -> c.cell().text() + " " + c.status() + (crew.deferrals.deferred(c.cell(), now) ? " deferred" : "")
                    + (crew.claims().owner(Scout.cover(c.cell()), now).map(o -> " walked to by " + o).orElse("")) + " due " + a.due(c.cell())).toList());
            });
        work.pool().tasks().stream().collect(java.util.stream.Collectors.groupingBy(t -> t.kind() + (crew.deferrals.deferred(t.cell(), now) ? " deferred" : ""), java.util.stream.Collectors.counting()))
            .forEach((k, n) -> System.out.println("ASK pool " + k + " " + n));
    }

    private static String world(Crew crew, Cell c) {
        return String.valueOf(crew.board.world().state(c));
    }

    private static Cell cell(int[] at) {
        return new Cell(at[0], at[1], at[2]);
    }

    /** The world round the site, the chests, the bodies with their bags, and the job's own record. */
    private record Saved(HashMap<String, List<int[]>> blocks, ArrayList<int[]> boxes, ArrayList<HashMap<String, Integer>> stock,
                         TreeMap<String, int[]> bodies, HashMap<String, HashMap<String, Integer>> bags, HashMap<String, Object> progress) implements Serializable {
        static Saved of(SimBuild b, Template t, List<Cell> boxes) {
            HashMap<String, List<int[]>> blocks = new HashMap<>();
            for (Cell c : t.bounds().grow(12)) {
                String s = b.sim.world().state(c);
                if (c.y() >= Math.min(FLOOR - 1, t.origin().y()) && s != null) blocks.computeIfAbsent(s, k -> new ArrayList<>()).add(new int[] {c.x(), c.y(), c.z()});
            }
            ArrayList<HashMap<String, Integer>> stock = new ArrayList<>();
            for (Cell c : boxes) stock.add(new HashMap<>(b.sim.world().container(c).orElseThrow().snapshot().counts()));
            TreeMap<String, int[]> bodies = new TreeMap<>();
            HashMap<String, HashMap<String, Integer>> bags = new HashMap<>();
            for (SimBody body : b.sim.bodies()) {
                bodies.put(body.id(), new int[] {body.feet().x(), body.feet().y(), body.feet().z()});
                bags.put(body.id(), new HashMap<>(body.inventory().counts()));
            }
            return new Saved(blocks, new ArrayList<>(boxes.stream().map(c -> new int[] {c.x(), c.y(), c.z()}).toList()), stock, bodies, bags,
                new HashMap<>(b.job.saved().orElseThrow().progress()));
        }

        List<Cell> stand(SimWorld world) {
            blocks.forEach((state, cells) -> cells.forEach(c -> world.set(cell(c), state)));
            for (int i = 0; i < boxes.size(); i++) world.putContainer(cell(boxes.get(i)), "minecraft:shulker_box[facing=up]", stock.get(i));
            return boxes.stream().map(CarriedInBench::cell).toList();
        }

        void write(Path file) {
            try (var out = new ObjectOutputStream(new GZIPOutputStream(Files.newOutputStream(file)))) {
                out.writeObject(this);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** From JSON: a site copied from a running game, moved to where the bench has it. */
        static Saved read(Path file) {
            if (file.toString().endsWith(".json")) {
                try (var in = Files.newBufferedReader(file)) {
                    return new com.google.gson.Gson().fromJson(in, Saved.class);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            try (var in = new ObjectInputStream(new GZIPInputStream(Files.newInputStream(file)))) {
                return (Saved) in.readObject();
            } catch (IOException | ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }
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
