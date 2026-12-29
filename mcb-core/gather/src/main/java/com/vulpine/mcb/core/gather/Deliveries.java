package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.gather.StepChooser.Block;
import com.vulpine.mcb.core.gather.StepChooser.Choice;
import com.vulpine.mcb.core.gather.StepChooser.Why;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Supplier;

/** One body's trips to the job's chest: what it owes there, what it puts away and what it takes of the help. */
final class Deliveries {
    static final String CHEST = "minecraft:chest";
    private static final String DELIVER = "deliver", ROOM = "make_room", HELP = "fetch_help", PLACE = "station:delivery", COME_HOME = "come_home";
    static final String THROW = "throw_away";
    private static final Choice NOTHING = new Choice(null, null, null, List.of());

    private final GatherJob job;
    private final GatherOps ops;
    private final StepChooser chooser;
    private final Map<String, Integer> delivered = new LinkedHashMap<>();
    /** What the body held when it joined. */
    private final Map<String, Integer> brought;
    private Map<String, Integer> wanted = Map.of();
    /** Ore taken along that the body still has: no want, but kept, and delivered with the wants. */
    private final Map<String, Integer> grabbed = new TreeMap<>();

    Deliveries(GatherJob job, GatherOps ops, StepChooser chooser) {
        this.job = job;
        this.ops = ops;
        this.chooser = chooser;
        brought = Map.copyOf(ops.body.inventory().counts());
    }

    void assign(Map<String, Integer> share) {
        wanted = share;
        delivered.clear();
    }

    /** The share, less what was delivered of it. */
    /** All the body was given to bring, delivered or not. */
    Map<String, Integer> share() { return wanted; }

    Map<String, Integer> owed() { return job.wants.shortage(wanted, delivered); }

    private boolean helps() { return job.pool.helps(ops.body.id()); }

    /** Whether what the body gathers belongs in a chest. */
    boolean required() { return job.request.deliver() || helps(); }

    /** The share not yet delivered. */
    Map<String, Integer> remaining() {
        if (!helps()) return owed();
        var quota = new LinkedHashMap<>(job.pool.quotaOf(ops.body.id()));
        quota.values().removeIf(n -> n <= 0);
        return quota;
    }

    /** Puts these items into the chest, or places the one held when there is none. */
    Choice deliver(Map<String, Integer> items, long tick) {
        Cell chest = job.chest.current(due(), tick);
        if (chest == null && job.chest.outOfSight()) {
            Block rest = chooser.resting(null, COME_HOME, tick);
            if (rest != null) return new Choice(null, null, null, List.of(rest));
            return new Choice(new ComeHome(ops, job.chest.base(), job.rules()), COME_HOME, null, List.of());
        }
        if (chest == null) return placeChest(items.getOrDefault(CHEST, 0), tick);
        // Sized again where it is handed over: a share divided anew on the way is what is delivered, not the old one.
        return trip(helps() ? Delivery.Why.BRING_HELP : Delivery.Why.DELIVER, DELIVER, chest, this::due, tick);
    }

    /**
     * What the body hands over: for a helper the part of its quota it holds, otherwise everything it holds of the
     * job's wants, whoever's share it was.
     */
    private Map<String, Integer> due() {
        var counts = ops.body.inventory().counts();
        if (helps()) return job.wants.share(remaining(), counts).items();
        var all = new LinkedHashMap<String, Integer>();
        job.request.wants().keySet().forEach(want -> all.put(want, Integer.MAX_VALUE));
        var items = new LinkedHashMap<>(job.wants.share(all, counts).items());
        grabbed.forEach((item, n) -> {
            int held = Math.min(n, counts.getOrDefault(item, 0));
            if (held > 0) items.putIfAbsent(item, held);
        });
        return items;
    }

    void grabbed(String item, int count) {
        if (count > 0) grabbed.merge(item, count, Integer::sum);
    }

    /** Puts away what the job has no use for; where there is no chest, throws away what came in unwanted. */
    Choice makeRoom(Map<String, Integer> open, List<GatherStep> steps, long tick) {
        var surplus = chooser.surplus(remaining(), steps);
        Cell chest = job.chest.current(surplus, tick);
        if (chest == null) {
            var place = placeChest(open.getOrDefault(CHEST, 0), tick);
            return place.equals(NOTHING) ? throwAway(steps, tick) : place;
        }
        return surplus.isEmpty() ? NOTHING : trip(Delivery.Why.MAKE_ROOM, ROOM, chest, () -> surplus, tick);
    }

    private Choice throwAway(List<GatherStep> steps, long tick) {
        // Ore taken along goes only when nothing else that is no use is left to go: the wants come before it.
        return unwanted(steps).isEmpty() ? throwing(() -> uselessWithOre(steps), tick) : throwing(() -> unwanted(steps), tick);
    }

    /** Throws away what was dug through and is of no use, never ore, so that ore has room; nothing when there is none. */
    Choice roomForOre(List<GatherStep> steps, long tick) { return throwing(() -> unwanted(steps), tick); }

    private Choice throwing(Supplier<Map<String, Integer>> items, long tick) {
        if (items.get().isEmpty()) return NOTHING;
        Block rest = chooser.resting(null, THROW, tick);
        if (rest != null) return new Choice(null, null, null, List.of(rest));
        return new Choice(new ThrowAway(ops, items, job::reach, job.rules()), THROW, null, List.of());
    }

    /** What came in with the work and is of no use to any body of the job, where its going makes room; no ore taken along. */
    Map<String, Integer> unwanted(List<GatherStep> steps) {
        var out = uselessWithOre(steps);
        out.keySet().removeAll(grabbed.keySet());
        return out;
    }

    private Map<String, Integer> uselessWithOre(List<GatherStep> steps) {
        var wants = new LinkedHashMap<>(job.request.wants());
        wants.putAll(remaining());
        var items = job.pack.items();
        var held = ops.body.inventory().counts();
        var out = new TreeMap<String, Integer>();
        chooser.surplus(wants, steps).forEach((item, n) -> {
            int count = held.get(item), gained = Math.min(n, count - brought.getOrDefault(item, 0));
            if (gained > 0 && items.slots(Map.of(item, count - gained)) < items.slots(Map.of(item, count))) out.put(item, gained);
        });
        return out;
    }

    /** Takes what helpers brought of what the plan would gather. */
    Choice fetchHelp(List<GatherStep> steps, long tick) {
        if (helps()) return NOTHING;
        var gathered = steps.stream().filter(GatherStep.Gather.class::isInstance).map(s -> ((GatherStep.Gather) s).item()).toList();
        Cell chest = job.help.holding(gathered).orElse(null);
        if (chest == null) return NOTHING;
        var ask = new LinkedHashMap<String, Integer>();
        for (GatherStep planned : steps) {
            if (planned instanceof GatherStep.Gather mine && job.help.credit(chest, mine.item()) > 0) {
                ask.merge(mine.item(), mine.itemCount(), Integer::sum);
            }
        }
        if (ask.isEmpty()) return NOTHING;
        return trip(Delivery.Why.FETCH_HELP, HELP, chest, () -> {
            // Another body may have fetched some of it since.
            var still = new LinkedHashMap<String, Integer>();
            ask.forEach((item, n) -> still.put(item, Math.min(n, job.help.credit(chest, item))));
            return still;
        }, tick);
    }

    private Choice trip(Delivery.Why why, String key, Cell chest, Supplier<Map<String, Integer>> items, long tick) {
        Block rest = chooser.resting(null, key, tick);
        if (rest != null) return new Choice(null, null, null, List.of(rest));
        return new Choice(new Delivery(ops, job.supply, why, chest, items, job.rules()), key, null, List.of());
    }

    private Choice placeChest(int owed, long tick) {
        if (ops.body.inventory().count(CHEST) <= owed) return NOTHING;
        Block rest = chooser.resting(null, PLACE, tick);
        if (rest != null) return new Choice(null, null, null, List.of(rest));
        var station = GatherStation.shared(ops, job.supply, job.pack, CHEST, () -> Optional.ofNullable(job.chest.chosen()), job.rules());
        // What is delivered goes to the base; a chest to make room with stands where the body works.
        if (required()) station.by(job.chest.base(), tried -> job.chest.spot(job.reach(), ops.body.pose().cell(), tried));
        return new Choice(station, PLACE, null, List.of());
    }

    /** Books what a trip moved and gives up a chest that cannot serve; true when anything was moved. */
    boolean settle(Delivery trip, long tick) {
        var moved = trip.moved();
        Cell chest = trip.cell();
        if (!moved.isEmpty()) book(trip.why(), chest, moved);
        String reason = trip.reason();
        if (reason.isEmpty() || trip.deferred()) return !moved.isEmpty();
        boolean unreachable = !trip.arrived() && !chest.equals(job.request.container());
        if (trip.why() == Delivery.Why.FETCH_HELP) {
            if (!reason.equals("inventory_full")) job.help.lost(chest);
        } else if (unreachable || reason.equals("delivery_container_full") || reason.equals("not_a_container")) {
            job.chest.refuse(chest, reason, tick);
        }
        return !moved.isEmpty();
    }

    private void book(Delivery.Why why, Cell chest, Map<String, Integer> moved) {
        if (why != Delivery.Why.FETCH_HELP) moved.forEach((item, n) -> grabbed.computeIfPresent(item, (i, had) -> had > n ? had - n : null));
        switch (why) {
            case FETCH_HELP -> job.help.fetched(chest, moved);
            case BRING_HELP -> {
                job.help.delivered(chest, moved);
                job.pool.helped(ops.body.id(), moved);
            }
            case DELIVER -> {
                moved.forEach((item, n) -> delivered.merge(item, n, Integer::sum));
                job.chest.deliveredInto(chest);
                job.delivered(moved);
            }
            case MAKE_ROOM -> { }
        }
    }
}
