package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.EscapeOrder;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.combat.Burrow;
import com.vulpine.mcb.core.combat.DefensePolicy;
import com.vulpine.mcb.core.combat.Guard;
import com.vulpine.mcb.core.combat.GuardAction;
import com.vulpine.mcb.core.combat.Marks;
import com.vulpine.mcb.core.combat.Medic;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.combat.UsePicker;
import com.vulpine.mcb.core.combat.UsePicker.Foe;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Carries out what the guard decided ({@link GuardAction}) for one body, one step at a time: the port of the Python
 * companion's {@code defend}, which blocked on each body op. Here nothing blocks: {@link #start} begins a step and
 * {@link #tick} is polled once per tick until it returns the step's outcome; the guard then decides again.
 *
 * <p>A step first puts on armor carried, then lets the {@link Medic} eat, drink or throw what the moment calls for: a
 * use that ends well is the step. Else it does the action's own work (fight, flee, regroup, shelter, arm, burrow, rest).
 * What a defence learns outlasts a step and is dropped by {@link #forgetDefence} when the defence is over: the chests
 * found empty and the spot where a burrow failed. A foe the body found no walk to stays out of reach for
 * {@link #OUT_OF_REACH_TICKS}. A threat that a walk or a run got no farther from is remembered ({@link #flight}), so the
 * guard tries something else. Time is in ticks.
 */
public final class Defender {
    /** How a fight gives up on its own; the guard decides again after. */
    public static final Set<String> FIGHT_ENDS = Set.of("low_health", "avoid", "timeout", "unreachable", "died",
            "pressed");
    public static final int FIGHT_TICKS = 200;
    /** A foe the body found no walk to is fought from range only for this long (30 s). */
    public static final long OUT_OF_REACH_TICKS = 600;
    /** A foe is remembered as fought for this long after it was last near in a fight (30 s). */
    public static final long FOUGHT_TICKS = 600;
    /** A threat the body could not get away from is not run from again here for this long (30 s). */
    public static final long CORNERED_TICKS = 600;
    /** A mob the body got away from this many times, and met again, stands in its job's way. */
    public static final int GETAWAYS = 2;
    /** A getaway is remembered for this long (60 s). */
    public static final long GETAWAY_TICKS = 1200;
    /** A body this far from where it was cornered stands on new ground, with new ways out. */
    public static final double CORNER_SIZE = 4.0;
    /** Getting away gains at least this many blocks on the threat. */
    public static final double MIN_GAIN = 2.0;
    /** A step that did little lets this many ticks pass, so the mob comes. */
    public static final int DEFEND_WAIT_TICKS = 10;
    public static final int FLEE_DISTANCE = 12;
    public static final double FLEE_RADIUS = 3.0;
    public static final int[] FLEE_TURNS = {0, 45, -45, 90, -90};
    /** Every walk of a defence, tagged so: away from the threat, to the group or to the gear chest. */
    private static final WalkRules WALK = WalkRules.OPEN.withPurpose(WalkPurpose.DEFEND);
    public static final double REGROUP_NEAR = 3.0;
    public static final double BASE_NEAR = 2.0;
    public static final double STATION_REACH = 3.5;
    /** A burrow is left when health is this far above the floor. */
    public static final int HEAL_MARGIN = 4;
    public static final int BURROW_WAIT_TICKS = 20;
    private static final int MAIN_SLOTS = 36;
    private static final FightReport NOTHING = new FightReport(0, false, null);

    /** What the defender reads about the moment, per call. */
    public interface Around {
        DefensePolicy policy();

        /** The entities near the body, itself included (the medic keeps splashes off the players among them). */
        List<Entity> seen();

        /** What the body knows of the ground, for a burrow. */
        WorldView world();

        boolean night();
    }

    private enum Stage {
        IDLE, DRESS, USE, FIGHT, ESCAPE, FLEE, WALK, ARM_WALK, ARM_TAKE, DIG_IN, HOLD, HOLD_USE, DIG_OUT, REST_USE, WAIT, DONE
    }

    private final Body body;
    private final ItemFacts facts;
    private final Burrow.Knowledge knowledge;
    private final Around around;
    private final Medic medic;
    private final Map<String, Long> outOfReach = new LinkedHashMap<>();
    private final Map<String, Long> fought = new LinkedHashMap<>();
    /** Where a threat was not got away from, and the most health the body has had since. */
    private record Corner(Point at, double health, long until) {
    }

    /** The defences that ended with the body away from a threat. */
    private record Getaway(int times, long until) {
    }

    private final Map<String, Getaway> gotAway = new LinkedHashMap<>();
    /** The threats run or walked from in this defence. */
    private final Set<String> fled = new LinkedHashSet<>();
    private final Map<String, Corner> walkedInVain = new LinkedHashMap<>();
    private final Map<String, Corner> ranInVain = new LinkedHashMap<>();
    private final Set<Cell> spentChests = new LinkedHashSet<>();
    private Cell burrowFailed;
    private String dressedFor;

    private Stage stage = Stage.IDLE;
    private GuardAction action;
    private Map<String, Object> outcome;
    private Map<String, Object> ready;
    private Action pending;
    private Task task;
    private long until;
    private FightOrder order;
    private boolean retried;
    private int turn;
    private double fleeHeading;
    private Cell fleeFrom;
    private Cell chest;
    private Burrow.Plan plan;
    private Cell burrowAt;
    private long holdAt;
    /** The latest tick seen. */
    private long last;

    public Defender(Body body, ItemFacts facts, Burrow.Knowledge knowledge, Around around) {
        this.body = Objects.requireNonNull(body, "body");
        this.facts = Objects.requireNonNull(facts, "facts");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.around = Objects.requireNonNull(around, "around");
        this.medic = new Medic(body, facts, new Marks());
    }

    // --- what outlasts a step ----------------------------------------------------------

    /** The uuids still out of reach at {@code now}; the ones whose time is up are forgotten. */
    public Set<String> outOfReach(long now) {
        outOfReach.values().removeIf(expiry -> expiry <= now);
        return Set.copyOf(outOfReach.keySet());
    }

    /** The uuids fought lately at {@code now}. It outlasts the defence: a summoner that backed off is still the same fight. */
    public Set<String> foughtFoes(long now) {
        fought.values().removeIf(expiry -> expiry <= now);
        return Set.copyOf(fought.keySet());
    }

    /**
     * What getting away has not worked on where the body stands. It outlasts the defence, or the next one would run from the
     * same mob again. It ends with time, on new ground, and when the body is hurt: a mob thought out of reach then is not.
     */
    public Guard.Flight flight(long now) {
        prune(walkedInVain, now);
        prune(ranInVain, now);
        gotAway.values().removeIf(g -> g.until() <= now);
        Set<String> back = new LinkedHashSet<>();
        gotAway.forEach((uuid, g) -> {
            if (g.times() >= GETAWAYS) back.add(uuid);
        });
        return walkedInVain.isEmpty() && ranInVain.isEmpty() && back.isEmpty() ? Guard.Flight.NONE
                : new Guard.Flight(walkedInVain.keySet(), ranInVain.keySet(), back);
    }

    private void prune(Map<String, Corner> corners, long now) {
        if (corners.isEmpty()) return;
        Point me = here();
        double health = body.vitals().health();
        corners.entrySet().removeIf(e -> {
            Corner c = e.getValue();
            boolean hurt = health < c.health();
            if (hurt) outOfReach.remove(e.getKey());
            return hurt || c.until() <= now || c.at().dist(me) > CORNER_SIZE;
        });
        corners.replaceAll((uuid, c) -> new Corner(c.at(), health, c.until()));
    }

    /** Notes in {@code corners} each threat of this step that is still about and no farther off than when the step began. */
    private void judge(Map<String, Corner> corners, long now) {
        Point me = here();
        for (Entity e : around.seen()) {
            for (Guard.Threat t : action.threats()) {
                if (!t.uuid().equals(e.uuid())) continue;
                if (new Point(e.x(), e.y(), e.z()).dist(me) >= t.distance() + MIN_GAIN) continue;
                corners.put(t.uuid(), new Corner(me, body.vitals().health(), now + CORNERED_TICKS));
                outcome.put("no_gain", true);
            }
        }
    }

    /** The chests found empty or out of reach in this defence. */
    public Set<Cell> spentChests() {
        return Collections.unmodifiableSet(spentChests);
    }

    /** Where a burrow failed in this defence, or null. */
    public Cell burrowFailed() {
        return burrowFailed;
    }

    /** This defence is over: what failed may work next time, and what was run from counts as got away from. */
    public void forgetDefence() {
        spentChests.clear();
        burrowFailed = null;
        for (String uuid : fled) {
            gotAway.merge(uuid, new Getaway(1, last + GETAWAY_TICKS), (was, one) -> new Getaway(was.times() + 1, one.until()));
        }
        fled.clear();
    }

    /** A step is running (or finished and not yet read). */
    public boolean busy() {
        return stage != Stage.IDLE || ready != null;
    }

    /** Healed (or unable to heal), and armed or day: a burrow may be left. */
    public boolean mayLeave() {
        boolean healed = body.vitals().health() >= Math.min(20, around.policy().floorHealth() + HEAL_MARGIN);
        boolean armed = Guard.bestWeapon(body.inventory()) != null;
        return (healed || !canHeal()) && (armed || !around.night());
    }

    /** Health can come back: the food bar regenerates, or food or a healing potion is held. */
    public boolean canHeal() {
        if (body.vitals().food() >= UsePicker.REGEN_FOOD) return true;
        Inventory inventory = body.inventory();
        for (Map.Entry<String, Integer> e : inventory.counts().entrySet()) {
            if (e.getValue() > 0 && facts.isFood(e.getKey())) return true;
        }
        return UsePicker.canHeal(UsePicker.Held.of(inventory, facts));
    }

    /** A burrow can be planned where the body stands, and has not already failed here. */
    public boolean canBurrow() {
        Cell feet = feet();
        if (feet.equals(burrowFailed)) return false;
        return Burrow.plan(around.world(), feet, body.inventory(), knowledge).ok();
    }

    // --- one step ----------------------------------------------------------------------

    /** Begins one step of {@code next}; whatever step ran before is cancelled. The first work starts at once. */
    public void start(GuardAction next, long now) {
        if (next.kind() == GuardAction.Kind.NONE) throw new IllegalArgumentException("no action to defend with");
        cancel();
        last = now;
        action = next;
        outcome = new LinkedHashMap<>();
        outcome.put("action", next.kind().name().toLowerCase());
        retried = false;
        if (needsDressing()) {
            pending = body.wear();
            stage = Stage.DRESS;
        } else {
            stage = Stage.USE;
        }
        ready = advance(now);
    }

    /** Advances the step: null while it runs, else its outcome (once). */
    public Map<String, Object> tick(long now) {
        last = now;
        if (ready != null) {
            Map<String, Object> out = ready;
            ready = null;
            return out;
        }
        return advance(now);
    }

    /** Flushes a ready or newly settled step before death ends the defence, starting no follow-up work. */
    Map<String, Object> flushSettled(long now) {
        if (ready != null) {
            Map<String, Object> out = ready;
            ready = null;
            return out;
        }
        if (pending == null || !pending.status().terminal()) return null;
        return switch (stage) {
            case FIGHT -> {
                recordFight(pending);
                yield finish();
            }
            case ESCAPE -> {
                recordEscape(pending);
                yield finish();
            }
            case USE -> {
                if (pending.status() != Action.Status.DONE) yield null;
                Map<String, Object> step = medic.settle(pending, now);
                if (step == null) {
                    step = outcome;
                    step.put("ok", true);
                }
                yield finish(step);
            }
            default -> null;
        };
    }

    /** Stops whatever is pending: the body's action, the task, a use. The step has no outcome. */
    public void cancel() {
        if (pending != null && !pending.status().terminal()) body.cancel();
        if (task != null) task.cancel();
        if (stage == Stage.USE || stage == Stage.HOLD_USE || stage == Stage.REST_USE) medic.forget();
        pending = null;
        task = null;
        stage = Stage.IDLE;
        ready = null;
    }

    /** Gear carried that a wear might put on, once per change in what is carried. */
    private boolean needsDressing() {
        List<String> gear = new ArrayList<>();
        for (Inventory.Stack s : body.inventory().stacks()) {
            if (s.slot() >= 0 && s.slot() < MAIN_SLOTS && isGear(s.item())) gear.add(s.slot() + ":" + s.item());
        }
        if (gear.isEmpty()) return false;
        String signature = String.join(",", gear);
        if (signature.equals(dressedFor)) return false;
        dressedFor = signature;
        return true;
    }

    private static boolean isGear(String item) {
        return item.equals("minecraft:shield") || item.endsWith("_helmet") || item.endsWith("_chestplate")
                || item.endsWith("_leggings") || item.endsWith("_boots");
    }

    private Map<String, Object> advance(long now) {
        while (true) {
            switch (stage) {
                case IDLE -> {
                    return null;
                }
                case DONE -> {
                    return finish();
                }
                case DRESS -> {
                    if (!pending.status().terminal()) return null;
                    if (pending.status() == Action.Status.FAILED) dressedFor = null; // asked again next step
                    pending = null;
                    stage = Stage.USE;
                }
                case USE -> {
                    if (pending == null && !startUse(now)) {
                        act(now);
                        continue;
                    }
                    if (!pending.status().terminal()) return null;
                    boolean ok = pending.status() == Action.Status.DONE;
                    Map<String, Object> step = medic.settle(pending, now);
                    pending = null;
                    if (ok) {
                        Map<String, Object> out = step;
                        if (out == null) {
                            out = outcome;
                            out.put("ok", true);
                        }
                        return finish(out);
                    }
                    act(now);
                }
                case FIGHT -> {
                    joined(now);
                    if (!pending.status().terminal()) return null;
                    Map<String, Object> out = fought(now);
                    if (out != null) return out;
                }
                case ESCAPE -> {
                    if (!pending.status().terminal()) return null;
                    String reason = recordEscape(pending);
                    boolean ok = Boolean.TRUE.equals(outcome.get("ok"));
                    pending = null;
                    if (ok || !"cornered".equals(reason)) {
                        if (ok && !"clear".equals(outcome.get("end"))) judge(ranInVain, now);
                        return finish();
                    }
                    flee(now); // the route planner sees past what the escape scan could not
                }
                case FLEE -> {
                    if (!pending.status().terminal()) return null;
                    boolean arrived = pending.status() == Action.Status.DONE;
                    pending = null;
                    if (arrived) {
                        judge(fledInVain(), now);
                        return finish();
                    }
                    turn++;
                    nextTurn(now);
                }
                case WALK -> {
                    if (!pending.status().terminal()) return null;
                    boolean arrived = pending.status() == Action.Status.DONE;
                    boolean stopped = stopped(pending);
                    pending = null;
                    if (arrived) return finish();
                    if (!stopped) judge(walkedInVain, now);
                    rest(now);
                }
                case ARM_WALK -> {
                    if (!pending.status().terminal()) return null;
                    boolean arrived = pending.status() == Action.Status.DONE;
                    pending = null;
                    if (!arrived) {
                        spentChests.add(chest);
                        return finish();
                    }
                    pending = body.container(chest, Body.ContainerOp.WITHDRAW, Map.of(action.item(), 1));
                    stage = Stage.ARM_TAKE;
                }
                case ARM_TAKE -> {
                    if (!pending.status().terminal()) return null;
                    if (pending.status() == Action.Status.FAILED) spentChests.add(chest);
                    pending = null;
                    return finish();
                }
                case DIG_IN -> {
                    Task.Status status = task.tick(now);
                    if (status == Task.Status.RUNNING) return null;
                    task = null;
                    if (status == Task.Status.FAILED) {
                        burrowFailed = burrowAt;
                        return finish();
                    }
                    stage = Stage.HOLD;
                    holdAt = now;
                }
                case HOLD -> {
                    if (now < holdAt) return null;
                    if (mayLeave()) {
                        task = Burrow.digOut(body, plan);
                        stage = Stage.DIG_OUT;
                        continue;
                    }
                    Action use = medic.recover(now);
                    if (use == null) {
                        holdAt = now + BURROW_WAIT_TICKS;
                        return null;
                    }
                    pending = use;
                    stage = Stage.HOLD_USE;
                }
                case HOLD_USE -> {
                    if (!pending.status().terminal()) return null;
                    medic.settle(pending, now);
                    pending = null;
                    holdAt = now + BURROW_WAIT_TICKS;
                    stage = Stage.HOLD;
                    return null;
                }
                case DIG_OUT -> {
                    if (task.tick(now) == Task.Status.RUNNING) return null;
                    task = null;
                    return finish(); // out or not, the guard looks again
                }
                case REST_USE -> {
                    if (!pending.status().terminal()) return null;
                    medic.settle(pending, now);
                    pending = null;
                    pause(now, DEFEND_WAIT_TICKS);
                }
                case WAIT -> {
                    if (now < until) return null;
                    return finish();
                }
            }
        }
    }

    private Map<String, Object> finish() {
        return finish(outcome);
    }

    private Map<String, Object> finish(Map<String, Object> out) {
        stage = Stage.IDLE;
        pending = null;
        task = null;
        return out;
    }

    private void pause(long now, int ticks) {
        until = now + ticks;
        stage = Stage.WAIT;
    }

    /** Starts the use the moment calls for; false when nothing suits. */
    private boolean startUse(long now) {
        List<Point> friends = Medic.friends(around.seen(), null, Set.of(), body.id());
        pending = medic.consume(foes(), friends, now);
        return pending != null;
    }

    /** The threats this defence answers. */
    private List<Foe> foes() {
        List<Foe> foes = new ArrayList<>();
        for (Guard.Threat t : action.threats()) foes.add(new Foe(t.uuid(), t.type(), t.position(), t.distance(), null));
        return foes;
    }

    // --- the action's own work -----------------------------------------------------------

    private void act(long now) {
        if (action.kind() == GuardAction.Kind.ESCAPE || action.kind() == GuardAction.Kind.WALK_AWAY) {
            for (Guard.Threat t : action.threats()) fled.add(t.uuid());
        }
        switch (action.kind()) {
            case FIGHT -> startFight(now);
            case ESCAPE -> {
                pending = body.escape(action.glide() ? EscapeOrder.GLIDED : action.pearl() ? EscapeOrder.PEARLED : EscapeOrder.DEFAULT);
                stage = Stage.ESCAPE;
            }
            case WALK_AWAY -> flee(now);
            case REGROUP -> regroup(now);
            case SHELTER -> shelter(now);
            case ARM -> arm();
            case BURROW -> burrow();
            case NONE -> throw new IllegalStateException("no action");
        }
    }

    private void startFight(long now) {
        if (action.tactic() == null) throw new IllegalStateException("a fight needs a tactic: " + action);
        DefensePolicy policy = around.policy();
        // at the floor the guard fights only when cornered: there is nothing to break off to
        int floor = body.vitals().health() <= policy.floorHealth() ? 0 : medic.fightFloor(foes(), (int) policy.floorHealth());
        int radius = Guard.fightRadius(action.threats(), policy);
        Cell anchor = action.anchor() == null ? null : cell(action.anchor());
        int leash = action.leash() == null ? FightOrder.DEFAULT_LEASH : (int) action.leash().doubleValue();
        order = new FightOrder(action.target(), action.item(), action.tactic(), radius, floor, FIGHT_TICKS, anchor, leash, false);
        pending = body.fight(order);
        stage = Stage.FIGHT;
        outcome.put("weapon", action.item());
        for (Guard.Threat t : action.threats()) {
            fought.put(t.uuid(), now + FOUGHT_TICKS);
            if (t.uuid().equals(action.target())) outcome.put("target_type", t.type());
        }
    }

    /** Whoever is within the threat radius while the fight goes on is part of it, also one that was not there as it began. */
    private void joined(long now) {
        Point at = here();
        for (Entity e : around.seen()) {
            boolean hostile = Hostiles.isHostile(e.type()) || e.has(Entity.ANGRY) && Hostiles.WHEN_ANGRY.contains(e.type());
            if (!hostile || Math.abs(e.y() - at.y()) > Guard.THREAT_DY) continue;
            if (new Point(e.x(), e.y(), e.z()).dist(at) <= around.policy().threatRadius()) fought.put(e.uuid(), now + FOUGHT_TICKS);
        }
    }

    /** The fight's action has ended: retried on a refusal of the target, else its outcome (or a short wait first). */
    private Map<String, Object> fought(long now) {
        Action done = pending;
        boolean ok = done.status() == Action.Status.DONE;
        String reason = ok || done.reason() == null ? "" : done.reason();
        if (!ok && order.entity() != null && !retried && (reason.equals("not_allowed") || reason.equals("not_found"))) {
            retried = true; // the body will fight the nearest instead
            order = new FightOrder(null, order.weapon(), order.tactic(), order.radius(), order.floor(), order.maxTicks(),
                    order.anchor(), order.leash(), order.allowPlayer());
            pending = body.fight(order);
            return null;
        }
        FightReport report = recordFight(done);
        pending = null;
        // a fight begun in a corner is fought on: it moved the body and cost it health, and neither is a way out
        ranInVain.replaceAll((uuid, c) -> new Corner(here(), body.vitals().health(), now + CORNERED_TICKS));
        if (!ok && FIGHT_ENDS.contains(reason)) {
            // no walk to it (a ledge): from range only, for a while
            if (reason.equals("unreachable") && action.target() != null) outOfReach.put(action.target(), now + OUT_OF_REACH_TICKS);
            return finish();
        }
        int left = DEFEND_WAIT_TICKS - (ok ? report.ticks() : 0); // a failed fight spent nothing, as in Python
        if (left > 0) { // nothing in reach yet: let the mob come
            pause(now, left);
            return null;
        }
        return finish();
    }

    private FightReport recordFight(Action done) {
        boolean ok = done.status() == Action.Status.DONE;
        String reason = ok || done.reason() == null ? "" : done.reason();
        FightReport report = done.fight().orElse(NOTHING);
        outcome.put("ok", ok);
        outcome.put("reason", reason);
        outcome.put("style", order.tactic().style().name().toLowerCase());
        report.putStepFields(outcome);
        return report;
    }

    private String recordEscape(Action done) {
        boolean ok = done.status() == Action.Status.DONE;
        String reason = ok || done.reason() == null ? "" : done.reason();
        outcome.put("ok", ok);
        outcome.put("reason", reason);
        done.escape().ifPresent(e -> e.putStepFields(outcome));
        return reason;
    }

    /** Walks FLEE_DISTANCE straight away from the threats' centre, else off to a side. */
    private void flee(long now) {
        fleeFrom = feet();
        double dx = 1.0, dz = 0.0;
        List<Guard.Threat> threats = action.threats();
        if (!threats.isEmpty()) {
            double cx = 0, cz = 0;
            for (Guard.Threat t : threats) {
                cx += t.position().x();
                cz += t.position().z();
            }
            cx /= threats.size();
            cz /= threats.size();
            double ax = fleeFrom.x() + 0.5 - cx, az = fleeFrom.z() + 0.5 - cz;
            if (Math.hypot(ax, az) >= 1e-6) {
                dx = ax;
                dz = az;
            }
        }
        fleeHeading = Math.atan2(dz, dx);
        turn = 0;
        nextTurn(now);
    }

    private void nextTurn(long now) {
        while (turn < FLEE_TURNS.length) {
            double angle = fleeHeading + Math.toRadians(FLEE_TURNS[turn]);
            Cell goal = new Cell(fleeFrom.x() + (int) Math.rint(FLEE_DISTANCE * Math.cos(angle)), fleeFrom.y(),
                    fleeFrom.z() + (int) Math.rint(FLEE_DISTANCE * Math.sin(angle)));
            pending = body.goTo(Goal.near(goal, FLEE_RADIUS), WALK);
            stage = Stage.FLEE;
            if (pending.status() != Action.Status.FAILED) return;
            turn++;
        }
        pending = null;
        judge(fledInVain(), now);
        // cornered and hurt: a hole started late still beats standing in the open
        if (action.kind() == GuardAction.Kind.ESCAPE && canBurrow()
                && body.vitals().health() <= around.policy().floorHealth()) {
            burrow();
            return;
        }
        pause(now, DEFEND_WAIT_TICKS);
    }

    /** Where a flight on foot that failed is noted: a sprint's own, or a calm walk's. */
    private Map<String, Corner> fledInVain() {
        return action.kind() == GuardAction.Kind.ESCAPE ? ranInVain : walkedInVain;
    }

    private void regroup(long now) {
        Pose pose = body.pose();
        Point me = new Point(pose.x(), pose.y(), pose.z());
        Point where = action.where();
        if (me.dist(where) > REGROUP_NEAR) {
            walk(Goal.near(cell(where), REGROUP_NEAR), now);
        } else {
            rest(now);
        }
    }

    private void shelter(long now) {
        Pose pose = body.pose();
        Point me = new Point(pose.x(), pose.y(), pose.z());
        if (me.dist(action.where()) > BASE_NEAR) {
            walk(Goal.near(cell(action.where()), BASE_NEAR), now);
        } else {
            rest(now);
        }
    }

    /** Starts a walk; one the body refuses at once is a rest instead. */
    private void walk(Goal goal, long now) {
        pending = body.goTo(goal, WALK);
        stage = Stage.WALK;
        if (pending.status() == Action.Status.FAILED) {
            if (!stopped(pending)) judge(walkedInVain, now);
            pending = null;
            rest(now);
        }
    }

    /** Nothing to move for: eat if hungry or hurt, and let a few ticks pass. */
    private void rest(long now) {
        Action use = medic.recover(now);
        if (use == null) {
            pause(now, DEFEND_WAIT_TICKS);
            return;
        }
        pending = use;
        stage = Stage.REST_USE;
    }

    private void arm() {
        chest = cell(action.where());
        pending = body.goTo(Goal.reachToUse(chest).within(STATION_REACH), WALK);
        stage = Stage.ARM_WALK;
    }

    /** Digs in and seals, waits until healed (and armed or day), digs out. */
    private void burrow() {
        burrowAt = feet();
        if (burrowAt.equals(burrowFailed)) {
            stage = Stage.DONE;
            return;
        }
        Burrow.Outcome planned = Burrow.plan(around.world(), burrowAt, body.inventory(), knowledge);
        if (!planned.ok()) {
            burrowFailed = burrowAt;
            stage = Stage.DONE;
            return;
        }
        plan = planned.plan();
        task = Burrow.digIn(body, plan);
        stage = Stage.DIG_IN;
    }

    /** Broken off from outside, which says nothing about the way. */
    private static boolean stopped(Action done) {
        return done.reason() != null && done.reason().startsWith("cancelled");
    }

    private Point here() {
        Pose pose = body.pose();
        return new Point(pose.x(), pose.y(), pose.z());
    }

    private Cell feet() {
        Pose pose = body.pose();
        return new Cell((int) Math.floor(pose.x()), (int) Math.floor(pose.y()), (int) Math.floor(pose.z()));
    }

    private static Cell cell(Point p) {
        return new Cell((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()));
    }
}
