package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.consume.Hunger;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.supply.Items;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Picks the first step of a plan one body can do now, and says why it cannot do the others. */
final class StepChooser {
    private static final String FURNACE = "minecraft:furnace";
    /** How long what failed or was someone else's is left before it is asked for again. */
    static final long RETRY_TICKS = 20;
    private static final int SCAFFOLD_KEEP = 64;

    enum Why {
        /** An earlier step provides what it starts from. */
        NEEDS_EARLIER,
        /** Something outside the body ends it. */
        WAIT,
        /** It failed a moment ago. */
        FAILED,
        /** Not to be had from here; perhaps from elsewhere. */
        MISSING,
        /** Not to be had at all. */
        NONE,
        FULL
    }

    record Block(GatherStep step, String key, Why why, String reason, long until) {}
    record Choice(Task task, String key, GatherStep step, List<Block> blocks) {}
    private record Retry(Why why, String reason, long until) {}

    private final GatherJob job;
    private final GatherOps ops;
    private final Search search;
    private final Hunger hunger;
    private final ToolPolicy tools;
    private final Map<String, Retry> retries = new HashMap<>();

    StepChooser(GatherJob job, GatherOps ops, Search search, Hunger hunger) {
        this.job = job;
        this.ops = ops;
        this.search = search;
        this.hunger = hunger;
        this.tools = new ToolPolicy(job.pack);
    }

    void reset() { retries.clear(); }
    void succeeded(String key) { retries.remove(key); }
    /**
     * Left for a moment, to be asked again. What another owner holds is a wait that owner ends; a walk held up is not a
     * wait anyone declared, so it rests as a failure does (and is judged by the stall rule) without being one.
     */
    void deferred(String key, String reason, long tick) {
        retries.put(key, new Retry(Action.hindered(reason) ? Why.FAILED : Why.WAIT, reason, tick + RETRY_TICKS));
    }
    void failed(String key, String reason, long tick) { retries.put(key, new Retry(Why.FAILED, reason, tick + RETRY_TICKS)); }

    /** Why this work is left for a moment; null when it may be tried. */
    Block resting(GatherStep step, String key, long tick) {
        var retry = retries.get(key);
        return retry != null && tick < retry.until() ? new Block(step, key, retry.why(), retry.reason(), retry.until()) : null;
    }

    Choice choose(List<GatherStep> steps, Map<String, Integer> wants, long tick) {
        var blocks = new ArrayList<Block>();
        String equip = null;
        for (GatherStep step : steps) {
            if (step instanceof GatherStep.Equip gear) {
                equip = gear.item();
                continue;
            }
            Block block = blocked(step, equip, tick);
            Choice choice = block != null ? null : start(step, equip, wants, blocks, tick);
            if (choice != null) return choice;
            if (block != null) blocks.add(block);
            equip = null;
        }
        return new Choice(null, null, null, blocks);
    }

    private Block blocked(GatherStep step, String equip, long tick) {
        String key = StepRules.key(step);
        var held = ops.body.inventory();
        // The worn tool it would wear is in hand, but the plan has this work after the replacement.
        if (step.hold().awaits() != null) return new Block(step, key, Why.NEEDS_EARLIER, "awaiting_replacement", tick);
        if (!StepRules.canStart(step, held, job.pack, tools, equip) || !hasStation(step)) {
            return new Block(step, key, Why.NEEDS_EARLIER, "missing_input", tick);
        }
        Block rest = resting(step, key, tick);
        if (rest != null) return rest;
        if (step instanceof GatherStep.Gather mine && mine.itemCount() > 0 && helped(mine) >= mine.itemCount()) {
            return new Block(step, key, Why.WAIT, "help_coming", tick + RETRY_TICKS);
        }
        String none = search.unfindable(key);
        if (none != null) return new Block(step, key, Why.NONE, none, tick);
        if (search.missing(key)) return new Block(step, key, Why.MISSING, "searching", tick);
        if (!StepRules.room(step, held, job.pack.items())) return new Block(step, key, Why.FULL, "inventory_full", tick);
        if (step instanceof GatherStep.Hunt) {
            var fit = hunger.fitness(tick);
            if (fit == Hunger.Fitness.HEALING) return new Block(step, key, Why.WAIT, "healing", tick + RETRY_TICKS);
            if (fit == Hunger.Fitness.WEAK) return new Block(step, key, Why.NONE, "low_health", tick);
        }
        return null;
    }

    private boolean hasStation(GatherStep step) {
        String name = switch (step) {
            case GatherStep.Craft craft -> craft.station();
            case GatherStep.Smelt smelt -> smelt.station();
            default -> null;
        };
        if (name == null) return true;
        var station = Station.valueOf(name.toUpperCase(Locale.ROOT));
        return station == Station.INVENTORY || job.stations(ops.body).contains(station);
    }

    private Choice start(GatherStep step, String equip, Map<String, Integer> wants, List<Block> blocks, long tick) {
        if (step instanceof GatherStep.Smelt smelt) return smelt(smelt, wants, blocks, tick);
        var rules = job.rules();
        int radius = job.request.visionRadius();
        Task task = switch (step) {
            case GatherStep.Gather mine -> new MineBlocks(ops, job, StepRules.part(mine, mine.itemCount() - helped(mine)), rules);
            case GatherStep.Hunt hunt when hunger.fitness(tick) == Hunger.Fitness.EAT -> new Eat(ops, hunger, hunger.held(), tick);
            case GatherStep.Hunt hunt -> new HuntAnimals(ops, job.context, hunt.entityType(), hunt.item(), hunt.weapon(), false,
                hunt.count(), hunt.itemCount(), radius, rules);
            case GatherStep.Shear shear -> new HuntAnimals(ops, job.context, shear.entityType(), shear.item(),
                equip == null ? "minecraft:shears" : equip, true, shear.count(), shear.itemCount(), radius, rules);
            case GatherStep.Craft craft -> new CraftItems(ops, craft, job.pack, job.supply, rules, job.context.drops());
            case GatherStep.PlaceStation place -> station(Station.valueOf(place.kind().toUpperCase(Locale.ROOT)));
            case GatherStep.Transform transform -> new TransformBlocks(ops, transform, job.context, job.supply, tools, rules);
            case GatherStep.Smelt smelt -> throw new IllegalStateException("smelting starts at a furnace");
            case GatherStep.Equip gear -> throw new IllegalStateException("equipping is part of the step it serves");
        };
        return new Choice(task, StepRules.key(step), step, blocks);
    }

    /** What others are still bringing of this step, when they bring it for this body. */
    private int helped(GatherStep.Gather mine) {
        return job.help.helps(ops.body.id()) ? 0 : job.help.outstanding(mine.item());
    }

    private GatherStation station(Station kind) {
        return GatherStation.shared(ops, job.supply, job.pack, kind.block(), () -> kind == Station.FURNACE
            ? job.furnaces.any(job.now()) : job.supply.station(kind), job.rules());
    }

    private Choice smelt(GatherStep.Smelt step, Map<String, Integer> wants, List<Block> blocks, long tick) {
        String key = StepRules.key(step);
        Cell feet = ops.body.pose().cell();
        var free = job.furnaces.free(feet, tick);
        if (free.isPresent()) {
            return new Choice(new LoadFurnace(ops, step, free.get(), job.furnaces, job.pack, job.rules()), key, step, blocks);
        }
        var ready = job.furnaces.ready(null, tick);
        if (ready.isPresent()) return new Choice(collect(ready.get()), "collect", step, blocks);
        var place = new GatherStep.PlaceStation("furnace");
        String placeKey = StepRules.key(place);
        if (ops.body.inventory().has(FURNACE, wants.getOrDefault(FURNACE, 0) + 1) && resting(place, placeKey, tick) == null) {
            return new Choice(GatherStation.shared(ops, job.supply, job.pack, FURNACE, Optional::empty, job.rules()), placeKey, place, blocks);
        }
        var batches = job.furnaces.batches();
        var cooking = FurnaceBook.cooking(batches, tick);
        var unemptied = FurnaceBook.unemptied(batches, tick);
        if (cooking.isPresent()) {
            blocks.add(new Block(step, key, Why.WAIT, "furnace_cooking", Math.max(tick + 1, Math.min(cooking.get().readyTick, tick + RETRY_TICKS))));
        } else if (unemptied.isPresent()) {
            // Cooked, but the last try to fetch it failed: no wait that passes by itself, so the stall clock runs on
            // (house-large run 20261207T002756705445Z waited "furnace_cooking" for half an hour between failed walks).
            blocks.add(new Block(step, key, Why.FAILED, "furnace_not_emptied", unemptied.get().retryTick));
        } else {
            blocks.add(new Block(step, key, Why.WAIT, "furnace_claimed", tick + RETRY_TICKS));
        }
        return null;
    }

    Task collect(Batch batch) {
        return new CollectFurnace(ops, batch, job.furnaces, job.pack.recipes().get(batch.recipeId).cookTicks(), job.rules());
    }

    /** What may be put away: nothing the job wants, works with or was told to keep, no tools and no food. */
    Map<String, Integer> surplus(Map<String, Integer> wants, List<GatherStep> steps) {
        var keep = new HashMap<String, Integer>();
        wants.keySet().forEach(want -> job.planner.members(want).forEach(item -> keep.put(item, 1)));
        for (GatherStep step : steps) {
            StepRules.outputs(step).forEach(item -> keep.put(item, 1));
            StepRules.inputs(step, job.pack).forEach(item -> keep.put(item, 1));
        }
        job.request.keep().forEach(item -> keep.put(item, 1));
        for (String item : Set.of(FURNACE, Deliveries.CHEST, "minecraft:crafting_table")) keep.put(item, 1);
        var held = ops.body.inventory().counts();
        var extra = SupplyRules.junk(held, keep, job.pack.items(), false);
        var carried = new HashMap<String, Integer>();
        Items.SCAFFOLD_ITEMS.forEach(item -> carried.put(item, SCAFFOLD_KEEP));
        held.keySet().stream().filter(item -> item.endsWith("_log")).forEach(item -> carried.put(item, job.request.kit().carryLogs()));
        carried.forEach((item, most) -> {
            int spare = held.getOrDefault(item, 0) - most;
            if (spare > 0 && !keep.containsKey(item)) extra.put(item, spare);
            else extra.remove(item);
        });
        return extra;
    }
}
