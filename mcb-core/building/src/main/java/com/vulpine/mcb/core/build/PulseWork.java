package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.reach.Pulses;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The pulses a finished machine needs ({@link Pulses}), given by the crew one after another: a body puts a block of redstone
 * beside the bulb or piston, or a redstone torch where one stands, and it comes out again like any other temporary block, once
 * it has done its work ({@link #holds}). Nothing is gone for: what the crew cannot give is told.
 */
final class PulseWork {
    private static final String TORCH = "minecraft:redstone_torch";
    private static final int TRIES = 2;
    /** Ticks the circuits have to come to rest: a piston that is on its way out by itself needs nothing. */
    private static final int REST = 30;
    /** So long a pulse is given to do its work. */
    private static final int WORKS_WITHIN = 20;

    private final Crew crew;
    private final Pulses pulses;
    private final ArrayDeque<Cell> due = new ArrayDeque<>();
    private String item;
    private Cell now;
    private int tries;
    private long restedAt = -1, stoodAt = -1;
    private boolean begun, over;
    /** The bulbs and pistons without their pulse in the end, and why. */
    private final Map<Cell, String> missed = new LinkedHashMap<>();

    PulseWork(Crew crew) {
        this.crew = crew;
        this.pulses = new Pulses(crew.board.template().cells(), crew.board.world());
    }

    /** The machine stands: true while a pulse is still to come, or to be taken away again. */
    boolean left(long tick) {
        if (over || !pulses.any()) return false;
        if (restedAt < 0) restedAt = tick + REST;
        if (tick < restedAt) return true;
        if (!begun) begin();
        while (now != null || !due.isEmpty()) {
            if (now == null) {
                now = due.poll();
                tries = 0;
                stoodAt = -1;
            }
            if (stoodAt < 0 && stands(now)) stoodAt = tick;
            if (crew.board.scaffolds().containsKey(now) || crew.scaffolding.holds(now) || stands(now)) return true;
            // the one the last pulse was given with still lies there
            if (crew.stock().getOrDefault(item, 0) == 0 && crew.fallen.open(tick)) return true;
            // it has been there and is gone again, or nobody got to it
            if (!pulses.wanted(now) || tries++ >= TRIES) now = null;
            else if (give(now, tick)) return true;
        }
        over = true;
        pulses.wanting().forEach((seen, powered) -> missed.put(powered, item == null ? "no_power" : pulses.placed(seen) ? "not_reached" : "no_room"));
        pulses.end();
        if (!missed.isEmpty()) crew.ctx.hub().emit(crew.jobId, "job_no_pulse", Map.of("cells", missed.keySet().stream().map(Cell::text).toList()));
        return false;
    }

    /** The world has it a tick before the board does: a piston that is out by then has all it needs but for this to go again. */
    private boolean stands(Cell spot) {
        String there = crew.board.world().state(spot);
        return there != null && States.parse(there).name().equals(item);
    }

    /** The cell whose power stays for now, or null: a torch is out in a tick, and a piston cut short leaves its blocks behind. */
    Cell holds(long tick) {
        return now != null && stands(now) && !pulses.done(now) && (stoodAt < 0 || tick - stoodAt < WORKS_WITHIN) ? now : null;
    }

    private void begin() {
        begun = true;
        if (pulses.wanting().isEmpty()) return;
        Map<String, Integer> stock = crew.stock();
        // whoever is nearest takes a block of redstone out again, and by hand it is lost
        boolean picks = crew.members().values().stream().allMatch(b -> b.inventory().counts().keySet().stream().anyMatch(i -> i.endsWith("_pickaxe")));
        if (picks && stock.getOrDefault(Pulses.POWER, 0) > 0) {
            item = Pulses.POWER;
            due.addAll(pulses.begin());
        } else if (stock.getOrDefault(TORCH, 0) > 0) {
            item = TORCH;
            due.addAll(pulses.begin((spot, powered) -> !spot.offset(0, -1, 0).equals(powered) && torchStands(spot)));
        }
    }

    /** On a whole block other than the one it is for, which it does not power, with nothing over it, which it would power too. */
    private boolean torchStands(Cell spot) {
        String floor = crew.board.world().state(spot.offset(0, -1, 0)), over = crew.board.world().state(spot.offset(0, 1, 0));
        return floor != null && over != null && BlockState.isAir(over) && crew.board.facts().of(States.parse(floor).name()).fullCube();
    }

    /** The nearest body that has nothing of its own to put up does it, or one that carries what it takes. */
    private boolean give(Cell spot, long tick) {
        List<Body> near = crew.members().values().stream().filter(b -> crew.scaffolding.of(b.id()) == null)
            .sorted(Comparator.comparing((Body b) -> b.inventory().count(item) == 0).thenComparingLong(b -> b.pose().cell().distanceSquared(spot))
                .thenComparing(Body::id)).toList();
        for (Body body : near) {
            if (Scaffolder.register(crew, new ScaffoldPlans.Plan(body.id(), pulses.powered(spot), List.of(spot), ScaffoldPlans.Kind.PULSE, item), tick)) return true;
        }
        return !near.isEmpty() && near.size() < crew.members().size();
    }

    Map<Cell, String> missed() {
        return missed;
    }

    /** What a pulse is given with is picked up again for the next one. */
    static boolean gives(String item) {
        return Pulses.POWER.equals(item) || TORCH.equals(item);
    }
}
