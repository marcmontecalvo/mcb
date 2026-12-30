package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.body.WindLift;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.combat.Burrow;
import com.vulpine.mcb.core.combat.DefensePolicy;
import com.vulpine.mcb.core.combat.Glides;
import com.vulpine.mcb.core.combat.Guard;
import com.vulpine.mcb.core.combat.GuardAction.Kind;
import com.vulpine.mcb.core.combat.GuardAction;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.combat.Scene;
import com.vulpine.mcb.core.combat.Scenes;
import com.vulpine.mcb.core.combat.Tactics;
import com.vulpine.mcb.core.combat.TargetPicker.Person;
import com.vulpine.mcb.core.combat.TargetPicker.Sighting;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Chores;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.Urgency;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The auto-defence loop, one for the server: each tick it looks at every body, and for a body with something to fear it
 * posts a {@code defend} stop on its agenda ({@link Urgency#DANGER}). The stop takes the body from its job, or from any
 * other stop, defends it step by step with a {@link Defender}, and ends when the way is clear.
 * A body in a job that fights for itself (an arena attack) is left to it.
 *
 * <p>The loyal-trident flag is read from the body's inventory at each decision ({@link Tactics#loyal}): a carried trident
 * with Loyalty is thrown, as in {@link AttackJob}, and one without is swung.
 * The body's own name is not needed: its own entity is left out of the sightings by body id.
 */
public final class GuardLayer {
    /** How long a stopped body rests from defending, in ticks. */
    public static final long REST_TICKS = 200;
    /** A defence has no set length: its job gives back at once what only this body held. */
    private static final long DEFENCE_TICKS = 1200;
    /** Weapons stocked further than this from the base are not counted on. */
    public static final double BASE_EXTENT = 16;
    /** A mob's eyes are this far up its height: the game's default ({@code EntityDimensions.eyeHeight}). */
    static final double MOB_EYE = 0.85;
    /** So many of the hostiles still around are told as a defence ends. */
    private static final int LEFT = 3;

    /** Where a body's base is and what is stocked there. */
    public interface Bases {
        /** The base place, or null. */
        Point base(String bodyId);

        /** The weapons in the containers at the base; read only when something is in sight. */
        List<Guard.Stocked> weapons(String bodyId, Point base);
    }

    /** The world's clock. */
    @FunctionalInterface
    public interface Sky {
        long timeOfDay(Body body);
    }

    /** Where the defence's events go. */
    @FunctionalInterface
    public interface Events {
        void emit(String bodyId, String type, Map<String, Object> data);
    }

    private static final class State {
        /** The body this state defends; a new body for the id (a respawn) starts afresh. */
        Body body;
        /** Made the first tick the body is seen. */
        Defender defender;
        DefensePolicy policy = DefensePolicy.DEFAULT;
        boolean enabled = true;
        long restUntil;
        /** The {@code defend} stop; null before the first. */
        StopTicket stop;
        /** The defence that runs in it; null while there is none. */
        Defence defence;
        Kind kind;
        String reason;
        String job;
        int steps;
    }

    private final JobHub hub;
    private final Function<Body, WorldFeed> feeds;
    private final Supplier<List<Person>> roster;
    private final ItemFacts facts;
    private final Burrow.Knowledge knowledge;
    private final Bases bases;
    private final Sky sky;
    private final Events events;
    private final Map<String, State> states = new HashMap<>();
    /** The bodies of this tick. */
    private final Map<String, Body> present = new HashMap<>();
    private Set<String> settling = Set.of();
    /** Null: the bodies stay up at night. */
    private Sleeper sleeper;
    /** Null: a body with nothing to do stands about. */
    private Handyman handyman;
    private final Meals meals;
    private long now;

    public GuardLayer(JobHub hub, Function<Body, WorldFeed> feeds, Supplier<List<Person>> roster, ItemFacts facts,
                      Burrow.Knowledge knowledge, Bases bases, Sky sky, Events events) {
        this.hub = Objects.requireNonNull(hub, "hub");
        this.feeds = Objects.requireNonNull(feeds, "feeds");
        this.roster = Objects.requireNonNull(roster, "roster");
        this.facts = Objects.requireNonNull(facts, "facts");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.bases = Objects.requireNonNull(bases, "bases");
        this.sky = Objects.requireNonNull(sky, "sky");
        this.events = Objects.requireNonNull(events, "events");
        this.meals = new Meals(hub, facts);
    }

    /** From now on a body with nothing to fear goes to bed at night ({@link Sleeper}). */
    public void nights(Sleeper.Nights nights) {
        sleeper = new Sleeper(hub, feeds, knowledge, nights, events);
    }

    /** From now on a body with nothing to do looks after what is near it ({@link Handyman}). */
    public void chores(Chores chores) {
        handyman = new Handyman(hub, chores, events);
    }

    /** The body does a chore it took on by itself. */
    public boolean onChore(String bodyId) {
        return handyman != null && handyman.holds(bodyId);
    }

    /** The body sleeps, or is on its way to bed or packing one up. */
    public boolean sleeping(String bodyId) {
        return sleeper != null && sleeper.holds(bodyId);
    }

    // --- settings ------------------------------------------------------------------------

    public DefensePolicy policy(String bodyId) {
        State s = states.get(bodyId);
        return s == null ? DefensePolicy.DEFAULT : s.policy;
    }

    public void policy(String bodyId, DefensePolicy policy) {
        stateOf(bodyId).policy = Objects.requireNonNull(policy, "policy");
    }

    /** Whether the guard acts for the body; on until switched off. */
    public boolean enabled(String bodyId) {
        State s = states.get(bodyId);
        return s == null || s.enabled;
    }

    public void enabled(String bodyId, boolean on) {
        stateOf(bodyId).enabled = on;
    }

    /** {@code defending}: the reason of the step being defended, or null; {@code resting_ticks}; {@code policy}. */
    public Map<String, Object> snapshot(String bodyId) {
        State s = states.get(bodyId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("defending", s != null && s.defence != null ? s.reason : null);
        out.put("resting_ticks", s == null ? 0L : Math.max(0L, s.restUntil - now));
        out.put("policy", (s == null ? DefensePolicy.DEFAULT : s.policy).toMap());
        return out;
    }

    /** The operator's stop: ends a defence in progress and lets the body rest. Nothing to stop is no rest. */
    public void stop(String bodyId, long tick) {
        if (sleeper != null) sleeper.stop(bodyId);
        if (handyman != null) handyman.stop(bodyId, tick);
        meals.drop(bodyId);
        State s = states.get(bodyId);
        if (s == null || s.defence == null) return;
        s.stop.cancel();
        s.restUntil = tick + REST_TICKS;
    }

    // --- the loop ------------------------------------------------------------------------

    /** One tick over the bodies, all of them ready to act. */
    public void tick(long tick, Collection<? extends Body> bodies) {
        tick(tick, bodies, Set.of());
    }

    /**
     * One tick over the bodies. A body that is in neither the world nor this list has died or was retired; one a
     * teleport has just set down is in both, and in {@code settling} until it takes orders again.
     */
    public void tick(long tick, Collection<? extends Body> bodies, Set<String> settling) {
        now = tick;
        this.settling = Set.copyOf(settling);
        present.clear();
        for (Body body : bodies) present.put(body.id(), body);
        Set<String> here = new HashSet<>();
        for (Body body : bodies) {
            here.add(body.id());
            State s = stateFor(body);
            if (s.stop != null && s.stop.state() == StopTicket.State.PENDING) s.stop.cancel(); // it left the ground meanwhile: look afresh
            if (settling.contains(body.id())) continue; // it would refuse whatever is asked of it
            if (s.stop == null || s.stop.state().terminal()) begin(body, s, tick); // else the stop goes on by itself
        }
        for (Map.Entry<String, State> e : states.entrySet()) {
            if (!here.contains(e.getKey())) gone(e.getKey(), e.getValue());
        }
    }

    /** A body that is no longer here (died, retired): its defence ends as a death. Its stop ends when the body leaves the hub. */
    private void gone(String id, State s) {
        if (s.defence != null) s.defence.died();
        s.body = null;
        s.defender = null;
        if (sleeper != null) sleeper.gone(id);
        if (handyman != null) handyman.gone(id);
        meals.gone(id);
    }

    /** One defence, from the threat that began it until the way is clear. */
    private final class Defence extends Turn {
        private final Body body;
        private final State s;
        private final Defender defender;
        /** The body died in it. It keeps the stop until it leaves the hub: a dead body is not given back to its job. */
        private boolean dead;
        /** Its last step has ended and been told; the next is decided once the body is ready for one. */
        private boolean between;

        Defence(Body body, State s, GuardAction first, long tick) {
            super(tick);
            this.body = body;
            this.s = s;
            this.defender = s.defender;
            s.defence = this;
            s.job = hub.jobOf(body.id()).orElse(null);
            s.steps = 0;
            step(first, tick);
        }

        private void step(GuardAction action, long tick) {
            if (action.kind() != s.kind) announce(body.id(), s, action);
            s.reason = action.reason();
            s.kind = action.kind();
            defender.start(action, tick);
        }

        @Override
        boolean goesOn(long tick) {
            if (dead) return !(present.get(body.id()) == body && body.vitals().health() > 0 && !settling.contains(body.id()));
            if (body.vitals().health() <= 0) {
                died();
                return true;
            }
            if (!between) {
                Map<String, Object> outcome = defender.tick(tick);
                if (outcome == null) return true;
                emitStep(body.id(), s, outcome);
                between = true;
            }
            if (settling.contains(body.id())) return true;
            between = false;
            GuardAction next = decide(body, s, tick);
            if (next.kind() == Kind.NONE) {
                List<Map<String, Object>> left = left(body, s, tick);
                defender.forgetDefence();
                end(body.id(), s, "clear", left);
                return false;
            }
            step(next, tick);
            return true;
        }

        void died() {
            if (dead) return;
            dead = true;
            Map<String, Object> outcome = defender.flushSettled(now);
            if (outcome != null) emitStep(body.id(), s, outcome);
            defender.cancel();
            end(body.id(), s, "died");
        }

        @Override
        void dropped(String why) {
            if (gone(why)) {
                died();
            } else if (!dead) {
                defender.cancel();
                end(body.id(), s, why.equals(CANCELLED) ? "stopped" : why);
            }
        }
    }

    private void begin(Body body, State s, long tick) {
        String id = body.id();
        if (!s.enabled || tick < s.restUntil || body.aloft()) return; // what flies lands before it fights or eats
        Optional<String> job = hub.jobOf(id);
        if (job.isPresent() && !hub.guarded(id)) {
            if (sleeper != null) sleeper.wake(id, "new_order");
            if (handyman != null) handyman.drop(id, "new_order");
            return;
        }
        GuardAction next = decide(body, s, tick);
        if (next.kind() == Kind.NONE) {
            s.defender.forgetDefence();
            if (!sleeping(id) && !onChore(id) && meals.tick(body, tick)) return;
            // a chore that is begun is ended before bed
            if (sleeper != null && !onChore(id)) sleeper.tick(body, tick);
            if (handyman != null && !sleeping(id)) handyman.tick(body, tick);
            return;
        }
        s.stop = hub.agendas().attach(body).post(new StopRequest("defend", "guard", "guard", Urgency.DANGER, StopRequest.NO_DEADLINE,
            DEFENCE_TICKS, (defended, now) -> new Defence(body, s, next, now)));
    }

    private void announce(String id, State s, GuardAction next) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("action", next.kind().name().toLowerCase());
        data.put("reason", next.reason());
        data.put("job", s.job);
        // what it reacts to and where, so a log shows whether the threat could reach the body at all
        if (next.threats() != null && !next.threats().isEmpty()) {
            Guard.Threat t = next.threats().get(0);
            data.put("threat", Map.of("type", t.type(), "at", List.of(round(t.position().x()), round(t.position().y()),
                round(t.position().z())), "distance", round(t.distance())));
            data.put("threats", next.threats().size());
        }
        Pose pose = s.body.pose();
        data.put("at", List.of(round(pose.x()), round(pose.y()), round(pose.z())));
        events.emit(id, "defense", data);
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private void emitStep(String id, State s, Map<String, Object> outcome) {
        s.steps++;
        Map<String, Object> step = new LinkedHashMap<>(outcome);
        step.put("job", s.job);
        events.emit(id, "defense_step", step);
    }

    /** The hostiles still around as a defence ends, nearest first: what the log needs to tell a won fight from one let go. */
    private List<Map<String, Object>> left(Body body, State s, long tick) {
        Pose pose = body.pose();
        Point at = new Point(pose.x(), pose.y(), pose.z());
        List<Entity> all = new ArrayList<>(feeds.apply(body).entities().near(pose.x(), pose.y(), pose.z(), Guard.FIGHT_RADIUS_MAX));
        Set<String> visible = new HashSet<>();
        for (Entity e : inSight(body, all)) visible.add(e.uuid());
        Set<String> fought = s.defender.foughtFoes(tick);
        return sightings(all).stream().filter(Sighting::hostile).sorted(Comparator.comparingDouble(e -> e.at().dist(at))).limit(LEFT)
            .map(e -> Map.<String, Object>of("type", e.type(), "distance", round(e.at().dist(at)),
                "seen", visible.contains(e.uuid()), "fought", fought.contains(e.uuid()))).toList();
    }

    private void end(String id, State s, String how) {
        end(id, s, how, List.of());
    }

    private void end(String id, State s, String how, List<Map<String, Object>> left) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("end", how);
        data.put("steps", s.steps);
        data.put("job", s.job);
        if (!left.isEmpty()) data.put("left", left);
        events.emit(id, "defense_end", data);
        s.defence = null;
        s.kind = null;
        s.reason = null;
    }

    // --- the decision --------------------------------------------------------------------

    private GuardAction decide(Body body, State s, long tick) {
        Pose pose = body.pose();
        Point at = new Point(pose.x(), pose.y(), pose.z());
        List<Entity> near = inSight(body, near(body, s));
        List<Sighting> seen = sightings(near);
        Inventory inventory = body.inventory();
        Point base = bases.base(body.id());
        List<Guard.Stocked> weapons = List.of();
        boolean loyal = Tactics.loyal(inventory);
        Set<String> fought = s.defender.foughtFoes(tick);
        Guard.Flight flight = s.defender.flight(tick); // before what is out of reach: a bite puts the mob back in reach
        if (base != null && !Guard.threats(seen, at, s.policy, inventory, loyal, fought).isEmpty()) {
            weapons = weaponsNear(body.id(), base, s);
        }
        boolean night = sky.timeOfDay(body) % 24000 >= 12000;
        Scene scene = scene(body, pose, inventory, s);
        Glides.Setup glide = glide(body, pose, inventory);
        Guard.Situation situation = new Guard.Situation(body.vitals(), at, seen, inventory, null, base, weapons, true, night,
            s.defender.canHeal(), s.defender.outOfReach(tick), loyal, scene, glide, fought, hub.ward(body.id()).orElse(null),
            helpless(near), flight);
        GuardAction action = Guard.decide(situation, s.policy);
        // the burrow is planned only when it is the choice, as the Python guard did: a plan per tick is wasted work
        if (action.kind() == Kind.BURROW && !s.defender.canBurrow()) {
            situation = new Guard.Situation(situation.vitals(), at, seen, inventory, null, base, weapons, false, night,
                situation.canHeal(), situation.outOfReach(), loyal, scene, glide, fought, situation.ward(), situation.helpless(), flight);
            action = Guard.decide(situation, s.policy);
        }
        return action;
    }

    /**
     * Whether and how high the body could glide off: wings and charges held, and the open sky over its head. The column is
     * read only when the items are held (the read is not free).
     */
    private Glides.Setup glide(Body body, Pose pose, Inventory inventory) {
        if (!body.winged() || inventory.count("minecraft:wind_charge") < Glides.MIN_CHARGES) return Glides.Setup.NONE;
        Cell self = new Cell((int) Math.floor(pose.x()), (int) Math.floor(pose.y() + 1e-6), (int) Math.floor(pose.z()));
        return new Glides.Setup(true, Scenes.room(feeds.apply(body).world(), self, knowledge, Glides.SKY_ROOM));
    }

    /**
     * What a wind-charge smash needs that does not depend on the foe: room above the body and its own fall. The column is
     * read only when a mace and a charge are held (the check is not free); the guard adds each threat and the allies near it.
     */
    private Scene scene(Body body, Pose pose, Inventory inventory, State s) {
        if (!Scenes.wanted(inventory)) return Scene.NONE;
        Cell self = new Cell((int) Math.floor(pose.x()), (int) Math.floor(pose.y() + 1e-6), (int) Math.floor(pose.z()));
        WorldFeed feed = feeds.apply(body);
        Scenes.Gear gear = new Scenes.Gear(feed.dimension(), body.winged(), body.wet(), body.fallProtection());
        return Scenes.base(feed.world(), self, body.vitals(), s.policy.floorHealth(), knowledge, WindLift.vanilla(), inventory, gear);
    }

    private List<Guard.Stocked> weaponsNear(String id, Point base, State s) {
        List<Guard.Stocked> out = new ArrayList<>();
        for (Guard.Stocked w : bases.weapons(id, base)) {
            Cell chest = new Cell((int) Math.floor(w.at().x()), (int) Math.floor(w.at().y()), (int) Math.floor(w.at().z()));
            if (s.defender.spentChests().contains(chest) || w.at().dist(base) > BASE_EXTENT) continue;
            out.add(w);
        }
        return out;
    }

    /** How far to look: what bears on the body itself, and all that is near its ward. */
    private double sense(Body body, DefensePolicy policy) {
        double own = Math.max(Math.max(policy.threatRadius(), policy.allyRadius()), Math.max(Guard.ARCHER_RANGE, Guard.FOUGHT_RANGE));
        Pose pose = body.pose();
        return hub.ward(body.id()).map(w -> new Point(w.x(), w.y(), w.z()).dist(new Point(pose.x(), pose.y(), pose.z())) + policy.threatRadius())
            .filter(d -> d > own && d <= Target.SIGHT).orElse(own);
    }

    private List<Entity> near(Body body, State s) {
        Pose pose = body.pose();
        List<Entity> out = new ArrayList<>();
        for (Entity e : feeds.apply(body).entities().near(pose.x(), pose.y(), pose.z(), sense(body, s.policy))) {
            if (!body.id().equals(e.bodyId())) out.add(e);
        }
        return out;
    }

    /**
     * What the body can see of {@code near}: a mob only with nothing solid between its eyes and the body's, as the Python
     * guard read the observation's visible entities and the fight op targets only what is in sight. A spider in a cave
     * under the floor is no threat to react to. People and other bots are kept wherever they are: a player's name shows
     * through walls, and a team knows where its own are.
     */
    private List<Entity> inSight(Body body, List<Entity> near) {
        ReachWorld world = null;
        Vec eye = ReachCheck.eye(body.pose());
        List<Entity> out = new ArrayList<>(near.size());
        for (Entity e : near) {
            if (!e.player() && e.bodyId() == null) {
                if (world == null) world = new ReachWorld(feeds.apply(body).world(), knowledge.shapes(), knowledge.blocks());
                if (!world.sees(eye, new Vec(e.x(), e.y() + e.height() * MOB_EYE, e.z()))) continue;
            }
            out.add(e);
        }
        return out;
    }

    /** The other bodies near that hold nothing to fight with or are at their health floor; a person's bag is not known. */
    private Set<String> helpless(List<Entity> near) {
        Set<String> out = new HashSet<>();
        for (Entity e : near) {
            Body mate = e.bodyId() == null ? null : present.get(e.bodyId());
            if (mate != null && (!Tactics.armed(mate.inventory()) || mate.vitals().health() <= policy(mate.id()).floorHealth())) out.add(e.uuid());
        }
        return out;
    }

    private List<Sighting> sightings(List<Entity> near) {
        List<Person> people = roster.get();
        List<Sighting> out = new ArrayList<>();
        for (Entity e : near) {
            Point at = new Point(e.x(), e.y(), e.z());
            out.add(new Sighting(e.uuid(), e.type(), nameOf(e, at, people), at, e.armor(), e.health(), e.has(Entity.ANGRY)));
        }
        return out;
    }

    /** A player's name: the person of the roster standing where the entity does. */
    private static String nameOf(Entity e, Point at, List<Person> people) {
        if ((!e.player() && e.bodyId() == null) || people == null) return null;
        Person best = null;
        double gap = AttackJob.NAME_RADIUS;
        for (Person p : people) {
            double d = p.at().dist(at);
            if (d <= gap) {
                best = p;
                gap = d;
            }
        }
        return best == null ? null : best.name();
    }

    // --- per body ------------------------------------------------------------------------

    private State stateOf(String bodyId) {
        return states.computeIfAbsent(bodyId, id -> new State());
    }

    private State stateFor(Body body) {
        State s = stateOf(body.id());
        if (s.body != body) { // first seen, or respawned as a new body: the old one's defence died with it
            hub.agendas().attach(body); // a stop of the old body ends here
            if (s.defence != null) s.defence.died();
            s.body = body;
            s.defender = null;
        }
        if (s.defender == null) {
            Defender.Around around = new Defender.Around() {
                @Override public DefensePolicy policy() { return s.policy; }
                @Override public List<Entity> seen() { return near(body, s); }
                @Override public WorldView world() { return feeds.apply(body).world(); }
                @Override public boolean night() { return sky.timeOfDay(body) % 24000 >= 12000; }
            };
            s.defender = new Defender(body, facts, knowledge, around);
        }
        return s;
    }
}
