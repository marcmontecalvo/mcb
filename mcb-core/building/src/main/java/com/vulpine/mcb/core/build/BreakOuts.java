package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The blocks the job has out, or is taking out, to let a shut-in body walk away ({@link BreakOut}). While one is held
 * the plan leaves its cell alone, so nobody puts it back in the body's face; once the body is out and nobody stands
 * behind it the hold ends, and the empty cell is open work like any other template cell that is missing.
 */
final class BreakOuts {
    static final class Hold {
        final String breaker;
        /** Where a body is still behind the blocks ({@link #behind}). */
        final Set<Cell> inside;
        /** In the order they come out. */
        final List<Cell> blocks;
        /** A cell outside that the way comes to. */
        final Cell exit;
        private boolean out;

        private Hold(String breaker, Set<Cell> inside, List<Cell> blocks, Cell exit) {
            this.breaker = breaker;
            this.inside = inside;
            this.blocks = blocks;
            this.exit = exit;
        }
    }

    private final Crew crew;
    private final Map<String, Hold> holds = new LinkedHashMap<>();
    /** Ways that did not work, and until when they are not tried again. */
    private final Map<Set<Cell>, Long> failed = new HashMap<>();
    /** The ways {@link #retry} has brought back on the ground as it still is. */
    private final Set<Set<Cell>> retried = new HashSet<>();
    /** The cells that are other than they were when {@link #retried} was last forgotten, and what each was then. */
    private final Map<Cell, String> since = new HashMap<>();
    private long version;

    BreakOuts(Crew crew) {
        this.crew = crew;
    }

    /** Bumps whenever blocks are to come out or to go back. */
    long version() {
        return version;
    }

    /** The blocks nobody places and no layer waits for. */
    Set<Cell> held() {
        Set<Cell> out = new HashSet<>();
        for (Hold h : holds.values()) out.addAll(h.blocks);
        return out;
    }

    boolean holds(Cell c) {
        return holds.values().stream().anyMatch(h -> h.blocks.contains(c));
    }

    boolean live() {
        return !holds.isEmpty();
    }

    /** As {@link #live()}, for one of these cells. */
    boolean live(Predicate<Cell> cells) {
        return held().stream().anyMatch(cells);
    }

    /** The break-out the body is on its way out by, or null. */
    Hold of(String body) {
        Hold h = holds.get(body);
        return h == null || h.out ? null : h;
    }

    /** Another's break-out that a body with its feet in {@code feet} is behind, or null. */
    Hold around(Cell feet) {
        return holds.values().stream().filter(h -> h.inside.contains(feet)).findFirst().orElse(null);
    }

    /** Where a body is still behind the blocks: the pocket, the cells at its head and the blocks' own cells. */
    static Set<Cell> behind(Set<Cell> pocket, List<Cell> blocks) {
        Set<Cell> out = new HashSet<>(blocks);
        for (Cell p : pocket) {
            out.add(p);
            out.add(p.offset(0, 1, 0));
        }
        return out;
    }

    void start(Body body, Set<Cell> pocket, BreakOut.Found found) {
        holds.put(body.id(), new Hold(body.id(), behind(pocket, found.blocks()), found.blocks(), found.exit()));
        version++;
        crew.ctx.hub().emit(crew.jobId, "job_break_out",
            Map.of("body", body.id(), "cells", found.blocks().stream().map(Cell::text).toList()));
    }

    /** These blocks were no way out when it came to it: not again for a while (or until {@link #retry}). */
    boolean givenUp(List<Cell> blocks, long tick) {
        Long until = failed.get(new HashSet<>(blocks));
        return until != null && tick < until;
    }

    /** Lets the body's blocks go back (or stay): the way did not work. */
    void abandon(String body, long tick) {
        Hold h = holds.remove(body);
        if (h == null) return;
        failed.put(new HashSet<>(h.blocks), tick + Deferrals.AVOID_TICKS);
        version++;
    }

    /** A block changed. One that is put back as it was, as a break-out's own are, changes nothing. */
    void changed(Cell c, String was, String now) {
        String first = since.putIfAbsent(c, was);
        if (Objects.equals(first == null ? was : first, now)) since.remove(c);
    }

    /**
     * Nothing else is left to happen: the ways still waiting out their time are tried again now. Each is brought back
     * once on the ground as it is, and once more whenever the ground has changed since; false when there is none to
     * bring back, so waiting or asking again would change nothing.
     */
    boolean retry(long tick) {
        if (!since.isEmpty()) {
            retried.clear();
            since.clear();
        }
        failed.values().removeIf(until -> tick >= until);
        List<Set<Cell>> waiting = failed.keySet().stream().filter(way -> !retried.contains(way)).toList();
        if (waiting.isEmpty()) return false;
        waiting.forEach(failed::remove);
        retried.addAll(waiting);
        version++;
        return true;
    }

    /** As {@link #abandon}, for every block that is out; false when none is. */
    boolean abandonAll(long tick) {
        if (holds.isEmpty()) return false;
        for (String body : List.copyOf(holds.keySet())) abandon(body, tick);
        return true;
    }

    /** The body left the job: its blocks go back once nobody is behind them. */
    void gone(String body) {
        Hold h = holds.get(body);
        if (h != null) h.out = true;
    }

    /** Ends the break-outs whose body is out with nobody behind it, and those a block would not come out of. */
    void review(long tick) {
        if (holds.isEmpty()) return;
        for (Hold h : new ArrayList<>(holds.values())) {
            Body b = crew.members().get(h.breaker);
            if (!h.out && b != null && b.pose().onGround() && !h.inside.contains(b.pose().cell())) h.out = true;
            if (h.out) {
                if (crew.members().values().stream().noneMatch(m -> h.inside.contains(m.pose().cell()))) {
                    holds.remove(h.breaker);
                    version++;
                }
            } else if (h.blocks.stream().anyMatch(c -> crew.board.verdict(c) == Verdict.OK && crew.deferrals.deferred(c, tick))) {
                abandon(h.breaker, tick);
            }
        }
    }
}
