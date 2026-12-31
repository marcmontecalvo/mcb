package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * One body's walk, start to finish, inside the server tick: plan on the live world, follow
 * through the motors, replan when the motor or the world says so, decide arrival. Call
 * {@link #tick} once per server tick before the motors tick; forward block changes in the
 * body's surroundings to {@link #onChange}.
 */
public final class Navigator implements WorldChanges {
    /** Plan -> follow -> plan can all happen in one tick; this only bounds a pathological loop. */
    private static final int HOPS_PER_TICK = 4;

    private final Env env;
    private final Planning planning;
    private final Healing healing;
    private final Breathing breathing;
    private final Following following;
    private final Flying flying;
    private final Prefetching prefetching;
    private final Reflex reflex;
    private Walk walk;
    private long now;

    /** Over the reach unit: the live adapter mcb-body uses. */
    public Navigator(String bodyId, NavPorts ports) {
        this(bodyId, ports, new ReachSurroundings(ports.terrain()));
    }

    private Navigator(String bodyId, NavPorts ports, ReachSurroundings surroundings) {
        this(bodyId, ports, surroundings, surroundings);
    }

    /** Tests give fakes for the reach seams. */
    Navigator(String bodyId, NavPorts ports, Stances stances, Sight sight) {
        if (bodyId.isEmpty()) throw new IllegalArgumentException("navigator needs a body id");
        this.env = new Env(bodyId, Objects.requireNonNull(ports, "ports"), stances, sight);
        this.healing = new Healing(env);
        this.breathing = new Breathing(env);
        this.flying = new Flying(env);
        this.planning = new Planning(env, healing, breathing, flying);
        this.prefetching = new Prefetching(env, planning);
        this.following = new Following(env, breathing, prefetching, flying);
        this.reflex = new Reflex(env);
    }

    public String bodyId() {
        return env.bodyId;
    }

    /** The running walk's rules; {@link WalkRules#OPEN} when idle. */
    public WalkRules rules() {
        return busy() ? walk.rules : WalkRules.OPEN;
    }

    /**
     * The cell the running walk heads for (the stand its route ends on, or a near goal's centre): what a viewing aid
     * marks as where the body is going. Empty when idle or before the first plan has a stand.
     */
    public Optional<Cell> stance() {
        return busy() ? walk.stance() : Optional.empty();
    }

    /** The block the running walk is for (a reach goal's target); empty when idle or when the walk is only a place to be. */
    public Optional<Cell> workBlock() {
        return busy() ? walk.workBlock() : Optional.empty();
    }

    /** {@link #goTo(Goal, WalkRules)} with nothing added. */
    public GoToAction goTo(Goal goal) {
        return goTo(goal, WalkRules.OPEN);
    }

    /**
     * Starts a walk under the caller's rules, which hold for that walk only; a running one ends FAILED
     * cancelled. The first tick picks the spot and plans.
     */
    public GoToAction goTo(Goal goal, WalkRules rules) {
        Walk next = new Walk(goal, outOfPortals(rules), env.history);
        cancel();
        walk = next;
        env.purpose = rules.purpose();
        return walk.action;
    }

    /** A body that stands in a portal walks out of it, and no walk breaks one it goes through. */
    private WalkRules outOfPortals(WalkRules rules) {
        var world = env.ports.terrain().world();
        if (world == null) return rules;
        Set<Cell> portals = new TreeSet<>(rules.portals());
        Cell feet = env.ports.body().pose().cell();
        for (Cell c : List.of(feet, feet.offset(0, 1, 0))) portals.addAll(PortalFrame.joined(c, world::state));
        return portals.isEmpty() ? rules : rules.withPortals(portals).alsoProtecting(PortalFrame.kept(portals, world::state));
    }

    /**
     * Sends the running walk to another place: the same action ends there. Taken at the next tick the body can turn (a
     * search, an edit, a jump and a landing finish first). A walking body keeps its feet moving: it walks its route on
     * to where that comes nearest the new place while the way from there is searched, and stops to plan only when the
     * place is behind it. False, and nothing changes, unless a walk to a near goal is running.
     */
    public boolean redirect(Goal.Near goal) {
        if (!busy() || !(walk.goal instanceof Goal.Near)) return false;
        walk.next = Objects.requireNonNull(goal, "goal");
        return true;
    }

    /** Ends the running walk FAILED cancelled and stops the motor; nothing if idle. */
    public void cancel() {
        if (busy()) settle(walk, GoToAction.CANCELLED, env.ports.body().pose());
    }

    /** A walk is RUNNING. */
    public boolean busy() {
        return walk != null && walk.running();
    }

    /** Nodes the running walk's own search has expanded so far; 0 while its estimate is still being priced or none runs. */
    int expanded() {
        return walk == null || walk.planner == null ? 0 : walk.planner.expanded();
    }

    public void tick(long tick) {
        now = tick;
        Walk w = walk;
        if (w == null || !w.running()) {
            env.changes.clear();
            return;
        }
        Frame f = new Frame(env, w.rules, tick);
        w.observe(f.body);
        if (w.phase == Walk.Phase.START) begin(w, f);
        if (w.ending == null) run(w, f);
        // The walk's own phases had their turn; what the tick leaves the planner goes to the route past this one.
        prefetching.tick(w, f);
        env.changes.clear();
        w.freed = false;
        if (w.ending != null) settle(w, w.ending, f.pose);
    }

    /** Starts the clocks, or ends the walk where it stands. */
    private void begin(Walk w, Frame f) {
        w.startTick = f.tick;
        if (env.settled(w.goal, f)) {
            w.arrive();
            return;
        }
        w.clock.start(f.tick, f.pose);
        w.phase = Walk.Phase.PLAN;
    }

    private void run(Walk w, Frame f) {
        if (w.next != null && w.canTurn(f)) turn(w, f);
        w.ends.renew(env, f.tick);
        // Editing or gap-jumping in place, and waiting for a plan, are not "stuck". Waiting for a landing is:
        // a body that never comes down is a real stall.
        w.clock.pauseStuck((w.phase == Walk.Phase.PLAN && !w.airborne) || w.kind == Walk.Kind.STEP || w.kind == Walk.Kind.LEAP);
        // Waiting for health, refilling/surfacing for breath, and fighting off attacks are nobody's stall, and a flight has a clock of its own.
        if (w.phase == Walk.Phase.HEAL || w.phase == Walk.Phase.BREATHE || w.phase == Walk.Phase.FIGHT || w.phase == Walk.Phase.FLY) w.clock.hold(f.tick);
        Cell focus = w.ends.focus();
        String why = w.clock.update(f.tick, f.pose, focus, focus == null ? 0 : f.pose.distanceTo(focus));
        if (!why.isEmpty()) {
            w.fail(w.clockEnd(why));
            return;
        }
        if (reflex.check(w, f)) return;
        for (int hop = 0; hop < HOPS_PER_TICK && w.ending == null; hop++) {
            w.again = false;
            switch (w.phase) {
                case PLAN -> planning.tick(w, f);
                case FOLLOW -> following.tick(w, f);
                case REFLEX -> reflex.tick(w);
                case HEAL -> healing.tick(w, f);
                case BREATHE -> breathing.tick(w, f);
                case FIGHT -> reflex.fightTick(w, f);
                case FLY -> flying.tick(w, f);
                case START -> throw new IllegalStateException("walk not started");
            }
            if (!w.again) return;
        }
    }

    /**
     * Heads for the next place. A way there found within this tick is walked at once. A longer search does not stop a
     * walking body: it walks on to where its route comes nearest the new place, the way on searched meanwhile
     * ({@link Prefetching}). It stops to plan only when that place is another one altogether or its route ends further from it than the body is, or when it does not walk.
     */
    private void turn(Walk w, Frame f) {
        boolean walking = w.kind == Walk.Kind.ROUTE;
        Cell was = w.destination().centre();
        w.head(f.tick);
        if (walking && !env.settled(w.goal, f) && w.ends.read(env, w, f)) {
            if (planning.atOnce(w, f) || following.turnAhead(w, f) || following.goesOn(w, f, was)) return;
        }
        if (walking || w.kind == Walk.Kind.TIDE) env.ports.motor().cancel("redirected");
        w.replan();
    }

    /** Ends the walk: stop what the motor is doing, give the stand back on failure, tell the log. */
    private void settle(Walk w, String reason, Pose end) {
        w.ending = reason;
        w.dropPrefetch(reason.isEmpty() ? "arrived" : reason);
        prefetching.report(w);
        if (w.kind != Walk.Kind.NONE) w.halt(env.ports.motor(), reason.isEmpty() ? "arrived" : reason);
        reflex.stop(w, reason.isEmpty() ? "arrived" : reason);
        if (!reason.isEmpty()) w.ends.release(env);
        NavOutcome outcome = w.outcome(end, now, reason.isEmpty() && w.ends.claims() ? env.stances.served(w.goal, end) : Set.of());
        w.action.settle(outcome);
        // Not "goto_done": that is the body op's reply, and one walk may serve a job rather than the op.
        env.emit("walk_finished", "ok", outcome.arrived(), "why", reason.isEmpty() ? "arrived" : reason, "detail", outcome.text());
        env.purpose = "";
    }

    /**
     * Lifts excluded edges and dropped stands the change touches at once; a change next to the route still to walk
     * is held until the next tick, which re-reads the route steps it touches and plans again only if one no longer
     * holds (or the change freed something this walk had given up on).
     */
    @Override
    public void onChange(Cell c, String oldState, String newState) {
        if (doorSwing(oldState, newState)) return;
        // An unload makes the cell unknown, which is no new block: why an edge failed or a stand dropped still holds.
        // The body's memory hears every block change, walking or not: a bridge built while it stood still counts.
        if (newState != null) env.history.lift(c);
        if (walk == null || !walk.running()) return;
        env.changes.add(c);
        if (newState == null) return;
        boolean edge = walk.edges.lift(c), stand = walk.ends.lift(c);
        if (edge || stand) walk.freed = true;
    }

    /**
     * A door or gate the motor opened is not a change to the route: facts already read it as an
     * open passage, and replanning for it would cancel the walk at every door.
     */
    private static boolean doorSwing(String oldState, String newState) {
        if (oldState == null || newState == null) return false;
        BlockState a = BlockState.parse(oldState), b = BlockState.parse(newState);
        if (!a.name().equals(b.name()) || !(a.name().endsWith("_door") || a.name().endsWith("_fence_gate"))) return false;
        Map<String, String> pa = new java.util.TreeMap<>(a.properties()), pb = new java.util.TreeMap<>(b.properties());
        for (String k : new String[] {"open", "powered"}) {
            pa.remove(k);
            pb.remove(k);
        }
        return pa.equals(pb);
    }
}
