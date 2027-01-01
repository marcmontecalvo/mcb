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
        /** Who has been sent back out of it. */
        private final Set<String> sent = new HashSet<>();
        /** The feet cells of a way in ({@link WayIn}), from outside to where it ends; null for a way out. */
        final List<Cell> in;
        /** Its breaker is no longer of the crew. */
        private boolean left;

        private Hold(String breaker, Set<Cell> inside, List<Cell> blocks, Cell exit, List<Cell> in) {
            this.in = in;
            this.breaker = breaker;
            this.inside = inside;
            this.blocks = blocks;
            this.exit = exit;
        }

        /** Its breaker got out by it. */
        boolean out() {
            return out;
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
        for (Closing way : closing) out.addAll(way.waiting(crew));
        return out;
    }

    boolean holds(Cell c) {
        return holds.values().stream().anyMatch(h -> h.blocks.contains(c)) || closing.stream().anyMatch(way -> way.waiting(crew).contains(c));
    }

    /**
     * A way in that leads through more than one layer is closed from the inside outwards: a teammate who came by put the outer block back first, and the inner
     * one was dug in for again and again. {@code depth}: how far in along the way each block lay.
     */
    private record Closing(Map<Cell, Integer> depth, long until) {
        static Closing of(Hold h, long until) {
            Map<Cell, Integer> depth = new HashMap<>();
            for (Cell c : h.blocks) {
                int in = 0;
                while (in < h.in.size() - 1 && !over(h.in.get(in), c)) in++;
                depth.put(c, in);
            }
            return new Closing(depth, until);
        }

        private static boolean over(Cell feet, Cell c) {
            return feet.x() == c.x() && feet.z() == c.z() && c.y() >= feet.y() && c.y() <= feet.y() + 2;
        }

        private boolean missing(Crew crew, Cell c) {
            return crew.board.verdict(c) == Verdict.PLACE;
        }

        /** Those with one further in still to come. */
        Set<Cell> waiting(Crew crew) {
            int inmost = depth.entrySet().stream().filter(e -> missing(crew, e.getKey())).mapToInt(Map.Entry::getValue).max().orElse(0);
            Set<Cell> out = new HashSet<>();
            depth.forEach((c, in) -> { if (in < inmost && missing(crew, c)) out.add(c); });
            return out;
        }

        /** All are back, or one is not got at any more: then they go in as they can. */
        boolean over(Crew crew, long tick) {
            return tick >= until || depth.keySet().stream().noneMatch(c -> missing(crew, c)) || depth.keySet().stream().anyMatch(c -> missing(crew, c) && crew.deferrals.deferred(c, tick));
        }
    }

    private final List<Closing> closing = new ArrayList<>();
    /** So long the outer blocks of a way wait for the inner ones. */
    private static final int CLOSES = 600;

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
        return h == null || h.out || h.left ? null : h;
    }

    /** Another's break-out that a body with its feet in {@code feet} is behind, or null. */
    Hold around(Cell feet) {
        return holds.values().stream().filter(h -> h.in == null && h.inside.contains(feet)).findFirst().orElse(null);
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
        holds.put(body.id(), new Hold(body.id(), behind(pocket, found.blocks()), found.blocks(), found.exit(), null));
        opened.addAll(found.blocks());
        version++;
        crew.ctx.hub().emit(crew.jobId, "job_break_out",
            Map.of("body", body.id(), "cells", found.blocks().stream().map(Cell::text).toList()));
    }

    /** The body opens a way in, and the blocks stay out until it has come back out by it. */
    void startIn(Body body, WayIn.Found found) {
        List<Cell> route = found.route();
        holds.put(body.id(), new Hold(body.id(), behind(Set.copyOf(route.subList(1, route.size())), found.blocks()), found.blocks(), route.getLast(), route));
        found.blocks().forEach(opened::add);
        version++;
        crew.ctx.hub().emit(crew.jobId, "job_way_in",
            Map.of("body", body.id(), "from", route.getFirst().text(), "to", route.getLast().text(), "cells", found.blocks().stream().map(Cell::text).toList()));
    }

    /** What came out for a way in or out. */
    private final Set<Cell> opened = new HashSet<>();

    /** The body came in by a way it opened, and is still in there. */
    boolean in(String body, Cell feet) {
        Hold h = holds.get(body);
        return h != null && h.in != null && h.out && (h.exit.equals(feet) || h.inside.contains(feet));
    }

    /**
     * The body has nothing left to do where a way in leads, its own or one it followed a teammate by, and has not been sent out again yet: the mouth of the way
     * and the cells beside that, where somebody stands already, to one of which it goes now. It stood in there, the blocks went back to the plan, and the crew walked from stand to stand for them, where none might place one with
     * somebody behind it.
     */
    List<Cell> mouth(String body, Cell feet) {
        for (Hold h : holds.values()) {
            if (h.in == null || !h.out || feet.equals(h.in.getFirst()) || !(h.breaker.equals(body) ? within(h) : h.inside.contains(feet))) continue;
            if (h.sent.contains(body)) continue;
            Cell first = h.in.getFirst();
            List<Cell> out = new ArrayList<>(List.of(first));
            for (int[] d : Openings.FACES) {
                Cell beside = first.offset(d[0], 0, d[2]);
                if (d[1] == 0 && !h.inside.contains(beside) && crew.reach().world().standable(beside)) out.add(beside);
            }
            return out;
        }
        return List.of();
    }

    /** It is on its way back out. */
    void sent(String body, Cell feet) {
        for (Hold h : holds.values()) if (h.in != null && (h.breaker.equals(body) || h.inside.contains(feet))) h.sent.add(body);
    }

    /** So far from its way in a body is that left by another. */
    private static final int ELSEWHERE = 8;

    /** Who came in by the way is in the room it leads to, or still on it. */
    private boolean within(Hold h) {
        Body b = crew.members().get(h.breaker);
        if (h.in == null || b == null) return false;
        Cell at = b.pose().cell();
        return !at.equals(h.in.getFirst()) && h.in.stream().anyMatch(c -> c.distanceSquared(at) <= ELSEWHERE * ELSEWHERE);
    }

    /** The block came out for a way in or out, or goes back after it: that changes nothing for what was not got at. */
    boolean opened(Cell c) {
        return opened.contains(c);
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
        if (closing.stream().anyMatch(way -> way.depth().containsKey(c))) version++;
    }

    /** The ground is other than it was when {@link #retry} was last asked. */
    boolean groundChanged() {
        return !since.isEmpty();
    }

    /**
     * Nothing else is left to happen: the ways still waiting out their time are tried again now. Each is brought back
     * once on the ground as it is, and once more whenever the ground has changed since; false when there is none to
     * bring back, so waiting or asking again would change nothing.
     */
    boolean retry(long tick) {
        if (groundChanged()) {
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

    /** The body left the job: {@link #review} says what becomes of its break-out. */
    void gone(String body) {
        Hold h = holds.get(body);
        if (h != null) h.left = true;
    }

    /**
     * The breaker left the job. With the way open, its blocks go back once nobody is behind them. With a block still in,
     * one who is shut in behind it and can break it goes on with the break-out; when none can, it is over, and each
     * looks for a way of its own.
     */
    private void handOver(Hold h, long tick) {
        h.left = false;
        List<Cell> in = h.blocks.stream().filter(c -> crew.board.verdict(c) != Verdict.PLACE).toList();
        List<Body> behind = crew.members().values().stream().filter(m -> h.inside.contains(m.pose().cell())).toList();
        if (h.in != null || in.isEmpty() || behind.isEmpty()) {
            h.out = true;
            return;
        }
        holds.remove(h.breaker);
        version++;
        behind.stream().filter(m -> !holds.containsKey(m.id()) && in.stream().allMatch(c -> takes(m, c, tick))).findFirst()
            .ifPresent(m -> holds.put(m.id(), new Hold(m.id(), h.inside, h.blocks, h.exit, null)));
    }

    /** The body may and can break the block, now or once whoever stands on it has made room. */
    private boolean takes(Body body, Cell c, long tick) {
        boolean stoodOn = crew.members().values().stream().anyMatch(m -> m.pose().cell().offset(0, -1, 0).equals(c));
        return stoodOn ? BreakOut.ours(crew.board, c) && crew.reach().harvests(crew.board.world().state(c), body.inventory().counts().keySet())
            : BreakOut.breakable(crew, body, c, tick);
    }

    /** Ends the break-outs whose body is out with nobody behind it, and those a block would not come out of. */
    void review(long tick) {
        if (closing.removeIf(way -> way.over(crew, tick))) version++;
        if (holds.isEmpty()) return;
        for (Hold h : List.copyOf(holds.values())) if (h.left && !h.out) handOver(h, tick);
        for (Hold h : new ArrayList<>(holds.values())) {
            Body b = crew.members().get(h.breaker);
            if (!h.out && b != null && b.pose().onGround() && (h.in == null ? !h.inside.contains(b.pose().cell()) : b.pose().cell().equals(h.exit))) h.out = true;
            if (h.out) {
                if (!within(h) && crew.members().values().stream().noneMatch(m -> h.inside.contains(m.pose().cell()))) {
                    holds.remove(h.breaker);
                    if (h.in != null) closing.add(Closing.of(h, tick + CLOSES));
                    version++;
                }
            } else if (h.blocks.stream().anyMatch(c -> crew.board.verdict(c) == Verdict.OK && crew.deferrals.deferred(c, tick))) {
                abandon(h.breaker, tick);
            }
        }
    }
}
