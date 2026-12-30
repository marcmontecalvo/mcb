package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.creative.Airways;
import com.vulpine.mcb.core.creative.FlyThenUse;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.WalkThenAct;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Bodies go to the levers and buttons of a build, one body to a machine, use each and see whether anything of its machine
 * reacts. A lever is put back at once. It tells that a switch does something, not that it does the right thing.
 */
final class SwitchTrials {
    /** Ticks in which something has to react, and in which it comes to rest again: a stone button stays in for 20. */
    private static final int WATCH = 60;
    /** The same failure twice is the end of it. */
    private static final int TRIES = 2;

    /** One body at one machine. */
    private final class Trial {
        final Body body;
        final Deque<Cell> switches;
        final List<Cell> parts;
        /** The switch in hand; it stays that until it is back as it was. */
        Cell at;
        String was;
        boolean used, suspended;
        int failures, since = -1;
        final Map<Cell, String> before = new HashMap<>();
        boolean reacted;
        Task task;

        Trial(Body body, Circuits.Operated machine) {
            this.body = body;
            this.switches = new ArrayDeque<>(machine.switches());
            this.parts = machine.parts();
        }

        /** False when this machine is done. */
        boolean tick(long tick) {
            if (since >= 0) {
                watch();
                return true;
            }
            if (suspended) return true;
            if (at == null) {
                at = switches.poll();
                if (at == null) return false;
                was = world.state(at);
                used = false;
                reacted = false;
                failures = 0;
            }
            if (task == null) {
                Cell cell = at;
                Function<Body, Action> use = b -> {
                    before.clear();
                    for (Cell part : parts) if (!part.equals(cell)) before.put(part, String.valueOf(world.state(part)));
                    return b.useBlock(cell, null);
                };
                task = body.creative() ? new FlyThenUse(body, cell, blocks, use).by(airways) : new WalkThenAct(body, Goal.reachToUse(cell, Set.of()), rules, use);
            }
            Task.Status now = task.tick(tick);
            if (now == Task.Status.RUNNING) return true;
            String why = task.reason();
            task = null;
            if (now == Task.Status.DONE) {
                since = 0;
                failures = 0;
                watch(); // the click may have changed it at once
            } else if (++failures >= TRIES) {
                if (used) left.add(at);
                else unreached.put(at, why);
                at = null;
            }
            return true;
        }

        private void watch() {
            if (!used && !reacted) reacted = before.entrySet().stream().anyMatch(e -> !e.getValue().equals(String.valueOf(world.state(e.getKey()))));
            if (since++ < WATCH) return;
            since = -1;
            if (!used) {
                used = true;
                tried++;
                if (reacted) react++;
                else dead.add(at);
                // a lever goes back; a button has come out by itself
                if (Circuits.lever(BlockState.name(was))) return;
            }
            at = null;
        }
    }

    private final WorldView world;
    private final WalkRules rules;
    private final Supplier<ReachWorld> blocks;
    private final Airways airways;
    private final Deque<Circuits.Operated> machines;
    private final Map<String, Trial> trials = new LinkedHashMap<>();
    private int tried, react;
    private final List<Cell> dead = new ArrayList<>(), left = new ArrayList<>();
    private final Map<Cell, String> unreached = new LinkedHashMap<>();

    /**
     * @param plan the cells of the build: nobody digs or builds in them on the way
     * @param blocks the world as a flying body reads it
     * @param airways the ways through the build for one
     */
    SwitchTrials(List<Circuits.Operated> machines, Set<Cell> plan, WorldView world, Supplier<ReachWorld> blocks, Airways airways) {
        this.machines = new ArrayDeque<>(machines);
        this.rules = WalkRules.OPEN.withProtected(plan);
        this.world = world;
        this.blocks = blocks;
        this.airways = airways;
    }

    /** One tick of all of them; false when every switch had its turn. */
    boolean tick(List<Body> bodies, Set<String> suspended, long tick) {
        for (Body body : bodies) {
            if (!trials.containsKey(body.id()) && !machines.isEmpty() && !suspended.contains(body.id())) trials.put(body.id(), new Trial(body, machines.poll()));
        }
        for (Iterator<Trial> it = trials.values().iterator(); it.hasNext();) {
            Trial trial = it.next();
            boolean held = suspended.contains(trial.body.id());
            if (held && !trial.suspended) trial.task = null;
            trial.suspended = held;
            if (!trial.tick(tick)) it.remove();
        }
        return !trials.isEmpty() || !machines.isEmpty();
    }

    /** What a body that leaves had still to do goes to the next one that is free; its own switch from the start. */
    void leave(String bodyId) {
        Trial gone = trials.remove(bodyId);
        if (gone == null) return;
        if (gone.task != null) gone.task.cancel();
        List<Cell> rest = new ArrayList<>(gone.switches);
        if (gone.at != null && gone.since < 0 && !gone.used) rest.addFirst(gone.at);
        else if (gone.at != null && Circuits.lever(BlockState.name(gone.was))) left.add(gone.at);
        if (!rest.isEmpty()) machines.addFirst(new Circuits.Operated(rest, gone.parts));
    }

    void cancel() {
        trials.values().forEach(t -> {
            if (t.task != null) t.task.cancel();
        });
    }

    Map<String, Object> report() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("used", tried);
        out.put("react", react);
        out.put("dead", dead.stream().sorted().map(Circuits::list).toList());
        out.put("unreached", unreached.entrySet().stream().map(e -> Map.<String, Object>of("pos", Circuits.list(e.getKey()), "why", e.getValue())).toList());
        out.put("not_put_back", left.stream().sorted().map(Circuits::list).toList());
        out.put("machines_left", machines.size() + trials.size());
        return out;
    }
}
