package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Kind {@code run_device}: {@code {device, do, items?: {item: count}, into?: [x, y, z], least?, origin?, with?, rotation?, mirror?}}. The first
 * body runs a device that was built, as a player does: {@code on} and {@code off}, or the drawing's own words for them ({@code open}),
 * use its switch, unless it is so already; {@code load} puts what the body carries into its input; {@code empty} takes everything
 * out of its chests, and into the chest at {@code into} when there is one, in as many trips as that takes;
 * a chest less than {@code least} percent full is left alone. Without an {@code origin}
 * the nearest device of that name in the {@link DeviceBook} is meant.
 */
public final class RunDeviceJob implements Job {
    public static final String KIND = "run_device";
    private static final String ON = "on", OFF = "off", LOAD = "load", EMPTY = "empty";
    /** The same failure twice is the end. */
    private static final int TRIES = 2;
    /** A full inventory of what stacks to 64. */
    private static final int MOST = 2_304;

    /** How long coal burns: what burns as long goes to the fuel, and a log, say, is smelted. */
    private static final int COAL = 1_600;

    /** One thing to do at one block. */
    private record Turn(Cell cell, Function<Body, Action> act, Then then) {}

    /** What follows the action, done or failed with a reason; false when that counts as a failure. */
    private interface Then {
        boolean settled(boolean done, String why);
    }

    private final String id, name, word, does, dimension;
    private final WorldView world;
    private final DeviceBook book;
    /** What to move, null for everything there is. */
    private final Map<String, Integer> items;
    private final Cell into;
    private final int least;
    private Standing device;
    private final List<Body> bodies = new ArrayList<>();
    private final Map<String, Integer> moved = new TreeMap<>(), left = new TreeMap<>();

    private boolean suspended, used;
    private long now;
    /** The switch that was used last, until it was seen what that did. */
    private String clicked;
    /** Loading: what still goes into which part; null before anybody looked what is carried. */
    private TreeMap<String, Map<String, Integer>> loads;
    private Turn turn;
    private ToDevice task;
    private Supplier<ReachWorld> blocks;
    private int failures;
    /** Emptying: which chest, what was seen in it (null: nobody looked yet) and what is on its way to {@link #into}. */
    private int chest;
    private Map<String, Integer> inside;
    /** How full the fullest of them was when it was first looked into, in percent. */
    private int fullest;
    private boolean begun;
    private boolean full;
    private Map<String, Integer> before = Map.of();
    private final Map<String, Integer> load = new TreeMap<>();

    private JobStatus status = JobStatus.RUNNING;
    private String reason = "", detail = "";

    private RunDeviceJob(String id, Map<String, Object> payload, String dimension, WorldView world, DeviceBook book) {
        this.id = id;
        this.dimension = dimension;
        this.world = world;
        this.book = book;
        Device drawn = Devices.asked(payload);
        this.name = drawn.id();
        this.device = payload.containsKey("origin") ? Standing.read(payload) : null;
        this.word = JobPayload.text(payload, "do");
        List<String> can = drawn.controls().does();
        if (!can.contains(word)) throw JobPayload.bad("do: a " + name + " can " + String.join(", ", can) + ", not " + word);
        this.does = drawn.controls().words().getOrDefault(word, word);
        this.items = payload.containsKey("items") ? items(payload.get("items")) : null;
        this.into = payload.containsKey("into") ? JobPayload.cell(payload.get("into"), "into") : null;
        this.least = JobPayload.whole(payload.getOrDefault("least", 0), "least", 0, 100);
        if (least > 0 && !does.equals(EMPTY)) throw JobPayload.bad("least: only to empty it");
        if (into != null && !does.equals(EMPTY)) throw JobPayload.bad("into: only to empty it");
        if (items != null && !does.equals(EMPTY) && !does.equals(LOAD)) throw JobPayload.bad("items: only to load or empty it");
    }

    /** The job a request asks for; {@code bad_request: <field>} when it asks for something the device cannot do. */
    public static RunDeviceJob read(String id, Map<String, Object> payload, String dimension, WorldView world, DeviceBook book) {
        return new RunDeviceJob(id, payload, dimension, world, book);
    }

    /** A creative body flies there. {@code blocks}: the world as it is at the moment. */
    public RunDeviceJob flying(Supplier<ReachWorld> blocks) {
        this.blocks = blocks;
        return this;
    }

    private static Map<String, Integer> items(Object raw) {
        Map<String, Integer> out = new TreeMap<>();
        JobPayload.object(raw, "items").forEach((item, n) -> out.put(item, JobPayload.whole(n, "items." + item, 1, MOST)));
        if (out.isEmpty()) throw JobPayload.bad("items");
        return out;
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }
    @Override public void join(Body body) { bodies.add(body); }

    @Override
    public void leave(String bodyId) {
        if (bodies.isEmpty()) return;
        boolean first = bodies.getFirst().id().equals(bodyId);
        if (first && task != null) task.cancel();
        bodies.removeIf(b -> b.id().equals(bodyId));
        if (first) {
            task = null;
            suspended = false;
            load.clear(); // it went with that body
            full = false;
            loads = null;
        }
    }

    @Override
    public void suspend(String bodyId, String why) {
        if (bodies.isEmpty() || !bodies.getFirst().id().equals(bodyId)) return;
        // what the hands have just done counts, or nobody would know that they carry it
        if (task != null && task.act() != null && task.act().status().terminal()) step(now);
        suspended = true;
        if (task != null) task.cancel();
        task = null;
    }

    @Override
    public void resume(String bodyId) {
        if (bodies.isEmpty() || !bodies.getFirst().id().equals(bodyId)) return;
        suspended = false;
        // some of it may be gone by now; what is left is taken to its chest first
        Map<String, Integer> has = counts();
        load.replaceAll((item, n) -> Math.min(n, has.getOrDefault(item, 0)));
        load.values().removeIf(n -> n == 0);
        full = !load.isEmpty();
        inside = null; // others may have been at the chest
    }

    /** What the body has in its bag for the chest at {@code into}. */
    Map<String, Integer> carried() {
        return Map.copyOf(load);
    }

    @Override
    public void cancel(String why) {
        end(JobStatus.CANCELLED, why, "");
    }

    @Override
    public void tick(long tick) {
        now = tick;
        if (status.terminal()) return;
        if (bodies.isEmpty()) {
            fail("no_bodies", "nobody is left to do it");
            return;
        }
        if (suspended) return;
        Body body = bodies.getFirst();
        if (device == null) device = book.nearest(dimension, name, body.pose().cell());
        if (device == null) {
            fail("unknown_device", book.unknown(dimension, name));
            return;
        }
        if (task == null) {
            turn = switch (does) {
                case ON, OFF -> flip(body);
                case LOAD -> fill(body);
                default -> empty(body);
            };
            if (turn == null) return; // it has ended
            task = new ToDevice(body, turn.cell, device, blocks, turn.act);
        }
        step(tick);
    }

    private void step(long tick) {
        switch (task.tick(tick)) {
            case RUNNING -> { }
            case DONE -> settled(true);
            case FAILED -> settled(false);
        }
    }

    private void settled(boolean done) {
        String why = task.reason();
        boolean well = task.act() != null && turn.then.settled(done, why);
        task = null;
        if (!well) failed(why.isEmpty() ? "nothing_moved" : why, "cannot " + word + " at " + turn.cell.text());
    }

    private void failed(String why, String text) {
        if (++failures >= TRIES) fail(why, text);
    }

    // --- the switch

    private Turn flip(Body body) {
        Device.Controls controls = device.device().controls();
        if (controls.shows() != null && gone(device.at(controls.shows().part()))) return null;
        if (clicked != null) {
            if (!right(clicked)) failed("does_not_switch", "the switch at " + device.at(clicked).text() + " changed nothing");
            clicked = null;
            if (status.terminal()) return null;
        }
        // with a code each lever has its own place; else any one of them does it
        boolean settled = controls.code().isEmpty() && controls.switches().stream().anyMatch(this::right);
        List<String> wrong = controls.switches().stream().filter(part -> !settled && !right(part))
                .sorted(Comparator.comparingDouble(part -> body.pose().distanceTo(device.at(part)))).toList();
        if (wrong.isEmpty()) {
            end(JobStatus.DONE, "", device.device().title() + " at " + device.origin().text() + (used ? " is " + word : " was " + word + " already"));
            return null;
        }
        String part = wrong.get(failures % wrong.size());
        Cell cell = device.at(part);
        if (gone(cell)) return null;
        // from afar there is no telling how it stands: look again before the hand moves
        return new Turn(cell, b -> {
            if (right(part)) {
                ActionHandle nothing = new ActionHandle();
                nothing.done("");
                return nothing;
            }
            used = true;
            clicked = part;
            return b.useBlock(cell, null);
        }, (done, why) -> done);
    }

    /** The switch stands as it has to for what is asked. */
    private boolean right(String part) {
        Device.Controls controls = device.device().controls();
        boolean on = does.equals(ON) && (controls.code().isEmpty() || controls.code().contains(part));
        Device.Controls.Shows shows = controls.shows() != null ? controls.shows() : new Device.Controls.Shows(part, "powered");
        String now = world.state(device.at(shows.part()));
        return now != null && String.valueOf(on).equals(BlockState.property(now, shows.property()));
    }

    // --- the input

    private Turn fill(Body body) {
        if (loads == null && !plan(body)) return null;
        if (loads.isEmpty()) {
            if (moved.isEmpty()) fail("container_full", "it is full");
            else end(JobStatus.DONE, "", "put in " + listed(moved) + (left.isEmpty() ? "" : ", it is full"));
            return null;
        }
        String part = loads.firstEntry().getKey();
        Map<String, Integer> asked = loads.firstEntry().getValue();
        Cell cell = device.at(part);
        if (gone(cell)) return null;
        return moving(cell, Body.ContainerOp.DEPOSIT, asked, (done, why) -> {
            Map<String, Integer> put = less(before, counts()), rest = less(ItemKey.byId(asked), put);
            add(moved, put);
            asked.clear();
            asked.putAll(rest);
            if (!done && !why.equals("container_full")) return false;
            add(left, rest);
            loads.remove(part);
            return true;
        });
    }

    /** Decides what goes where; false when the body carries nothing of it, which ends the job. */
    private boolean plan(Body body) {
        Device.Controls controls = device.device().controls();
        Map<String, Integer> asked = new TreeMap<>();
        if (items != null) asked.putAll(items);
        else if (device.device().holds().containsKey(controls.input())) device.device().holds().get(controls.input()).forEach(slot -> asked.put(slot.key(), MOST));
        String none = asked.isEmpty() ? "nothing but my tools and food" : "no " + String.join(", ", asked.keySet());
        if (asked.isEmpty()) body.inventory().counts().keySet().stream().filter(RunDeviceJob::spare).forEach(item -> asked.put(item, MOST));
        Inventory bag = body.inventory().keyed(asked.keySet());
        loads = new TreeMap<>();
        asked.forEach((item, n) -> {
            int take = Math.min(n, bag.count(item));
            String to = controls.fuel() != null && GamePack.vanilla().items().fuelTicks(item) >= COAL ? controls.fuel() : controls.input();
            if (take > 0) loads.computeIfAbsent(to, part -> new TreeMap<>()).put(item, take);
        });
        if (loads.isEmpty()) fail("not_carried", "I carry " + none);
        return !loads.isEmpty();
    }

    /** Not what a body needs for itself: tools, armor and buckets do not stack, and food is eaten. */
    private static boolean spare(String item) {
        ItemFacts facts = GamePack.vanilla().items();
        return facts.stackSize(item) > 1 && facts.nutrition(item) == 0;
    }

    // --- the outputs

    private Turn empty(Body body) {
        if (full) return store(body);
        List<String> chests = device.device().controls().outputs();
        if (chest == chests.size()) {
            if (!load.isEmpty()) return store(body);
            if (into != null && !moved.isEmpty()) book.takenTo(dimension, device, into);
            end(JobStatus.DONE, "", !moved.isEmpty() ? "took out " + listed(moved) : least > 0 ? "not full yet" : "nothing in it");
            return null;
        }
        Cell cell = device.at(chests.get(chest));
        if (gone(cell)) return null;
        if (inside == null) {
            return new Turn(cell, b -> b.container(cell, Body.ContainerOp.PEEK, Map.of()), (done, why) -> {
                if (!done) return false;
                Map<String, Integer> contents = task.act().items();
                int full = begun ? 100 : percent(cell, contents);
                fullest = begun ? fullest : Math.max(fullest, full);
                begun = full >= least; // the same chest is looked into again after each load
                inside = begun ? wanted(contents) : Map.of();
                return true;
            });
        }
        if (inside.isEmpty()) {
            inside = null;
            begun = false;
            chest++;
            return empty(body);
        }
        Map<String, Integer> asked = new TreeMap<>(inside);
        asked.replaceAll((item, n) -> Math.min(n, MOST));
        return moving(cell, Body.ContainerOp.WITHDRAW, asked, (done, why) -> {
            Map<String, Integer> got = less(counts(), before);
            add(moved, got);
            if (into != null) add(load, got);
            Map<String, Integer> rest = less(ItemKey.byId(inside), got);
            inside = null; // look again: it may go on filling
            if (done) return !got.isEmpty();
            if (!why.equals("inventory_full")) return false;
            if (!load.isEmpty()) full = true;
            else if (moved.isEmpty()) fail(why, "I have no room for what is in it");
            else {
                add(left, rest);
                end(JobStatus.DONE, "", "took out " + listed(moved) + "; I have no room for " + listed(left));
            }
            return true;
        });
    }

    /** How much of the chest or barrel is taken, counted in slots. */
    private int percent(Cell cell, Map<String, Integer> contents) {
        String type = BlockState.property(String.valueOf(world.state(cell)), "type");
        int slots = type == null || type.equals("single") ? 27 : 54, taken = 0;
        ItemFacts facts = GamePack.vanilla().items();
        for (var e : contents.entrySet()) taken += Math.ceilDiv(e.getValue(), Math.max(1, facts.stackSize(ItemKey.id(e.getKey()))));
        return Math.min(100, 100 * taken / slots);
    }

    /** Takes what was fetched to the chest it is meant for. */
    private Turn store(Body body) {
        return moving(into, Body.ContainerOp.DEPOSIT, load, (done, why) -> {
            Map<String, Integer> rest = less(load, less(before, counts()));
            load.clear();
            if (done) {
                full = false;
                return true;
            }
            load.putAll(rest);
            if (!why.equals("container_full")) return false;
            add(left, rest);
            fail(why, "the chest at " + into.text() + " is full; I still carry " + listed(rest));
            return true;
        });
    }

    /** What of a chest's contents was asked for. */
    private Map<String, Integer> wanted(Map<String, Integer> contents) {
        Map<String, Integer> out = new TreeMap<>(contents);
        if (items == null) return out;
        out.clear();
        items.forEach((asked, n) -> {
            int more = n - moved.getOrDefault(ItemKey.id(asked), 0);
            for (var e : contents.entrySet()) {
                int take = Math.min(more, e.getValue());
                if (take <= 0 || !ItemKey.serves(e.getKey(), asked)) continue;
                out.merge(e.getKey(), take, Integer::sum);
                more -= take;
            }
        });
        return out;
    }

    /** A move of items, with the bag as it was right before it in {@link #before}. */
    private Turn moving(Cell cell, Body.ContainerOp op, Map<String, Integer> what, Then then) {
        Map<String, Integer> asked = Map.copyOf(what);
        return new Turn(cell, b -> {
            before = counts();
            return b.container(cell, op, asked);
        }, then);
    }

    private Map<String, Integer> counts() {
        return new TreeMap<>(bodies.getFirst().inventory().counts());
    }

    // ---

    /**
     * Whether the block at {@code cell} is no longer that of the drawing, which ends the job; one that is not loaded may
     * well be there. A device with nothing left of what it is run by is forgotten.
     */
    private boolean gone(Cell cell) {
        Device.Controls controls = device.device().controls();
        for (String part : controls.parts()) {
            if (!device.at(part).equals(cell) || stands(part)) continue;
            if (controls.parts().stream().noneMatch(this::stands)) book.remove(dimension, device);
            fail("gone", "there is no " + BlockState.name(device.device().block(part)) + " at " + cell.text() + " any more");
            return true;
        }
        return false;
    }

    private boolean stands(String part) {
        String now = world.state(device.at(part));
        return now == null || BlockState.name(now).equals(BlockState.name(device.device().block(part)));
    }

    /** How much less of each item there is in {@code b} than in {@code a}. */
    private static Map<String, Integer> less(Map<String, Integer> a, Map<String, Integer> b) {
        Map<String, Integer> out = new TreeMap<>();
        a.forEach((item, n) -> {
            int by = n - b.getOrDefault(item, 0);
            if (by > 0) out.put(item, by);
        });
        return out;
    }

    private static void add(Map<String, Integer> to, Map<String, Integer> what) {
        what.forEach((item, n) -> to.merge(item, n, Integer::sum));
    }

    private static String listed(Map<String, Integer> what) {
        return what.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).collect(Collectors.joining(", "));
    }

    private void fail(String why, String text) {
        end(JobStatus.FAILED, why, text);
    }

    private void end(JobStatus to, String why, String text) {
        if (status.terminal()) return;
        status = to;
        reason = why;
        detail = text;
        if (task != null) task.cancel();
        task = null;
    }

    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("device", name);
        out.put("do", word);
        if (device != null) out.put("origin", JobPayload.cellList(device.origin()));
        out.put("stage", status.terminal() ? "ended" : "doing");
        out.put("detail", status.terminal() ? detail : word + " " + (device == null ? name : device));
        out.put("reason", reason);
        out.put("moved", moved);
        out.put("left", left);
        if (does.equals(EMPTY)) out.put("full", fullest);
        return out;
    }
}
