package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.body.WindLift;
import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.combat.BossPlan;
import com.vulpine.mcb.core.combat.CrystalCage;
import com.vulpine.mcb.core.combat.Burrow;
import com.vulpine.mcb.core.combat.DefensePolicy;
import com.vulpine.mcb.core.combat.Directive;
import com.vulpine.mcb.core.combat.Marks;
import com.vulpine.mcb.core.combat.MatchView;
import com.vulpine.mcb.core.combat.Medic;
import com.vulpine.mcb.core.combat.Pack;
import com.vulpine.mcb.core.combat.Pearls;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.combat.Profiles;
import com.vulpine.mcb.core.combat.Pursuit;
import com.vulpine.mcb.core.combat.Scene;
import com.vulpine.mcb.core.combat.Scenes;
import com.vulpine.mcb.core.combat.Squad;
import com.vulpine.mcb.core.combat.Tactics;
import com.vulpine.mcb.core.combat.TargetPicker;
import com.vulpine.mcb.core.combat.TargetPicker.Found;
import com.vulpine.mcb.core.combat.TargetPicker.Look;
import com.vulpine.mcb.core.combat.TargetPicker.Person;
import com.vulpine.mcb.core.combat.TargetPicker.Sighting;
import com.vulpine.mcb.core.combat.TargetPicker.Target;
import com.vulpine.mcb.core.combat.TargetPicker.Victim;
import com.vulpine.mcb.core.combat.Tally;
import com.vulpine.mcb.core.combat.TeamBook;
import com.vulpine.mcb.core.combat.UsePicker.Foe;
import com.vulpine.mcb.core.combat.Weapons;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.Players;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Kind {@code attack}: {@code {target?: {mob: type} | {player: name} | {arena: name | true}, weapon?: item}}. With no
 * target it is the nearest hostile. The one body fights its target, broken into short fights, looking again between them
 * (who is nearest, whether the match goes on, what the team order says) and eating, drinking or splashing what the moment
 * calls for ({@link Medic}). It ends DONE with how it went ({@code outcome}: killed, lost, invulnerable, low_health, or how
 * a match ended) and the fights' tally; CANCELLED when the body's fight was cancelled; FAILED when it will not or
 * cannot fight the target.
 *
 * <p>The body does one thing at a time: the job holds at most one action, and looks again only once it has settled.
 * Time is the job's tick.
 */
public final class AttackJob implements Job {
    public static final String KIND = "attack";

    /** Where the job asks about arenas and the matches in them. */
    public interface Arenas {
        boolean known(String name);

        /** The arena the body stands in; null: in none. */
        String at(String bodyId);

        /** The running match of the arena; null: it runs none. */
        MatchView match(String name);
    }

    /** A fight longer than this at a target farther away is first walked toward. */
    static final double CHASE_DISTANCE = 24;
    private static final String PEARL = "minecraft:ender_pearl";
    /** Ticks after a failed pearl hop before another is thrown: the walk goes on meanwhile. */
    private static final long HOP_RETRY_TICKS = 200;
    /** A body with a Riptide kit walks into a pool within this many blocks, at most this many times per job. */
    private static final int WADE_RADIUS = 12;
    private static final int WADE_TRIES = 3;
    /** Two looks farther apart than this say nothing of how the foe moves. */
    private static final long CLOSING_WINDOW_TICKS = 100;
    static final int FIGHT_TICKS = 200;
    static final int PLAYER_LOOK_TICKS = 60;
    static final int TEAM_LOOK_TICKS = 60;
    /** How often a fighting bot looks whether a mate needs it. */
    static final int MATE_CHECK_TICKS = 10;
    static final int FIGHT_RADIUS_MAX = 32;
    static final int WALK_RADIUS = 6;
    static final int RETRY_WALK_RADIUS = 2;
    static final int WAIT_TICKS = 20;
    private static final String THE_END = "minecraft:the_end";
    /** After a walk back to the island's middle, the next one is this much later: one that found no way is not asked again at once. */
    private static final int MIDDLE_RETRY_TICKS = 200;
    /** An arena walk that has not arrived by now is cancelled (4 s). */
    static final int ARENA_WALK_TICKS = 80;
    /** ...and one that has not set off by now, its way still being planned (12 s). */
    static final int ARENA_PLAN_TICKS = 240;
    /** Blocks from where it stood at which a walk has set off. */
    private static final double SET_OFF = 1.5;
    static final int DEFEND_WAIT_TICKS = 10;
    /** A place to come at a player from is no farther above or below them than this. */
    private static final double SIDE_DROP = 5;
    static final double REGROUP_RADIUS = 6;
    /** The medic walks this near a hurt mate: inside its throw. */
    static final int MEDIC_WALK_RADIUS = 3;
    static final double PROTECT_FOLLOW = 10;
    static final double PROTECT_ENGAGE = 12;
    static final int HOLD_LEASH = 12;
    static final double HOLD_RETURN = 12;
    static final double FLANK_MIN_DIST = 6;
    static final double FLANK_OFFSET = 5.0;
    /** How far off a mob is found that the owner said to attack. */
    static final double SIGHT = com.vulpine.mcb.core.companion.Target.SIGHT;
    /** How near everything counts that has a part in the fight. */
    static final double SENSE_RADIUS = 8;
    /** A roster person this close to an entity of no body is that entity. */
    static final double NAME_RADIUS = 1.5;
    static final String STEP = "job_step";
    /** A teammate this close to the foe is the foe's own entry in the match, not a mate in the splash. */
    static final double FOE_OWN_SPOT = 0.75;
    /** What the planner knows of blocks, shared by every fight. */
    private static final String TOTEM = "minecraft:totem_of_undying";
    /** How far off a dropped totem is fetched between waves. */
    private static final double LOOT_RADIUS = 32;
    private static final Burrow.Knowledge KNOWLEDGE = Burrow.Knowledge.vanilla();

    private enum Pending { USE, WALK, FIGHT, HOP, CLIMB, DIG }

    private final String id;
    private final JobContext context;
    private final WalkRules rules;
    private final Players players;
    private final TeamBook team;
    private final Arenas arenas;
    private final Supplier<List<Person>> roster;
    private final ItemFacts facts;
    private final Function<String, DefensePolicy> policy;

    private final Target target;
    private final boolean playerTarget;
    private final String mobTarget;
    private final String arenaAsked;
    private final boolean arenaHere;
    private final String weapon;
    /** The operator ordered a planned boss fight (BossPlan): only then is a wither or a dragon fought at all. */
    private final boolean boss;
    private boolean bossWon; // the boss is dead; only its withering is left to outlive
    /** The tick a planned boss was first seen (-1 before): a wither is waited out from then, see {@link BossPlan#holding}. */
    private long bossSeenAt = -1;
    /** A boss fight broken off for health: the tick the recovery began (-1 when not recovering). */
    private long bossRecoveringSince = -1;
    /** A boss fight pauses to heal at most this long; a body that cannot heal in that time ends the job low on health. */
    private static final int BOSS_RECOVER_TICKS = 2400;
    /** Failed fights per end crystal: one at CRYSTAL_TRIES (killed, or behind bars no arrow passes) is left alone. */
    private final Map<String, Integer> crystalTries = new HashMap<>();
    private static final int CRYSTAL_TRIES = 2;
    /** End crystals no arrow had a clear way to, and those whose stand was walked to (once each). */
    private final Set<String> crystalsHidden = new HashSet<>();
    private final Set<String> crystalStands = new HashSet<>();
    private long noMiddleUntil;
    /** End crystals the body stood in the blast of and walked away from (once each). */
    private final Set<String> crystalsCleared = new HashSet<>();
    /** End crystals behind iron bars, by uuid, kept once seen: a cage with one side broken open is still climbed down from. */
    private final Map<String, Caged> cages = new HashMap<>();
    /** The cage being climbed to or dug into, while that action runs. */
    private Caged caged;
    /** Climbs and bars that failed before a caged crystal is left alone. */
    private static final int CAGE_TRIES = 2;
    /** Climbs to one cage in all, those a hit knocked the body off again included. */
    private static final int CAGE_CLIMBS = 4;
    /** The share of full health that is enough for any climb: with poor boots no health outlives the fall for certain. */
    private static final double CLIMB_FULL = 0.9;
    /** How often a walk to a perched dragon looks whether it still sits there. */
    private static final int PERCH_LOOK_TICKS = 5;
    /** The health lost on that walk that ends it, so the body heals or backs off instead of walking on. */
    private static final double PERCH_WALK_HURT = 4;
    private boolean perchWalk;
    private double perchWalkHealth;
    private static final String IRON_BARS = "minecraft:iron_bars";
    /** A recovering body rejoins a boss fight once it is back to this fraction of its health. */
    private static final double BOSS_REJOIN = 0.75;

    private Body body;
    /** The body's player name: how matches and the roster list it (the fleet's "default" body plays as MCBot). */
    private String me;
    private String arena;
    private String label;
    private boolean started;
    /** The guard has the body: nothing is driven for it. */
    private boolean suspended;
    private Medic medic;
    /** The dropped totems already gone for. */
    private final Set<String> fetched = new HashSet<>();
    private final Pursuit pursuit = new Pursuit();
    private final Tally tally;
    /** The body died during this job, a won fight's withering included. */
    private boolean died;

    private JobStatus status = JobStatus.RUNNING;
    private String stage = "attacking", detail = "", reason = "", outcome = "";
    private MatchView lastView;
    private long tick;

    private String chosen, flanked;
    /** What the squad's rules said at the last look; its call is held on to. */
    private Squad.Plan squad = Squad.Plan.NONE;
    /** The hurt mate this bot last went to (or was told of): it breaks off one fight for it, not every one. */
    private String peeling;
    /** The fight in flight was broken off for a mate: its end is not the job's. */
    private boolean brokenOff;
    private Long pickedAt;

    private Action pending;
    private Pending kind;
    private long pendingSince;
    private long noHopUntil;
    private int wades;
    /** The gap to the foe at the last look and the tick of it (-1 before any): its closing speed prices the pearl hop. */
    private double gap;
    private long gapAt = -1;
    private boolean wallCancelled, waitAfter, waitingStage;
    /** The far foe's place a walk was taken for (null: not a walk to one), where it began, and the tick the body set off (-1: not yet). */
    private Point walkedFor;
    private Pose walkFrom;
    private long setOffAt = -1;
    private boolean farWalk;
    private long waitUntil;
    /** What is left of the pause after a fight once the walk after it is over. */
    private int owed;
    private Plan fight;

    /** What the fight in flight is, for what is done with its report. */
    private record Plan(Victim found, String weapon, FightOrder order, double distance, int floor, int base, String style) {}

    /** A caged crystal: where its climb began, and what went wrong so far. */
    private static final class Caged {
        final CrystalCage cage;
        final double groundY;
        int failed;
        int climbs;

        Caged(CrystalCage cage, double groundY) {
            this.cage = cage;
            this.groundY = groundY;
        }
    }

    private AttackJob(JobRequest request, JobContext context, Players players, TeamBook team, Arenas arenas,
            Supplier<List<Person>> roster, ItemFacts facts, Function<String, DefensePolicy> policy) {
        this.id = request.id();
        this.context = context;
        this.rules = Walker.rules(id, context, context::dimension).withPurpose(WalkPurpose.ATTACK);
        this.players = players;
        this.team = team;
        this.arenas = arenas;
        this.roster = roster;
        this.facts = facts;
        this.policy = policy;
        this.tally = new Tally(id);
        Map<String, Object> payload = request.payload();
        Object asked = payload.get("target");
        Map<String, Object> to = asked == null ? Map.of() : JobPayload.object(asked, "target");
        int named = (to.containsKey("mob") ? 1 : 0) + (to.containsKey("player") ? 1 : 0) + (to.containsKey("arena") ? 1 : 0);
        if (named > 1 || !Set.of("mob", "player", "arena").containsAll(to.keySet())) throw JobPayload.bad("target");
        String mob = to.containsKey("mob") ? JobPayload.text(to, "mob") : null;
        String player = to.containsKey("player") ? JobPayload.text(to, "player") : null;
        if ((mob != null && mob.isBlank()) || (player != null && player.isBlank())) throw JobPayload.bad("target");
        boolean here = false;
        String arenaName = null;
        if (to.containsKey("arena")) {
            Object a = to.get("arena");
            if (Boolean.TRUE.equals(a)) here = true;
            else if (a instanceof String s && !s.isBlank()) arenaName = s;
            else throw JobPayload.bad("target");
        }
        this.mobTarget = mob;
        this.playerTarget = player != null;
        this.arenaAsked = arenaName;
        this.arenaHere = here;
        this.target = player != null ? new Target.Player(player) : mob != null ? new Target.Mob(mob) : new Target.NearestHostile();
        this.weapon = payload.containsKey("weapon") ? JobPayload.text(payload, "weapon") : null;
        if (weapon != null && weapon.isBlank()) throw JobPayload.bad("weapon");
        this.boss = payload.containsKey("boss") && Boolean.TRUE.equals(payload.get("boss"));
        this.label = player != null ? player : mob != null ? bare(mob) : arenaName != null ? arenaName : "hostile";
    }

    public static JobFactory factory(Players players, TeamBook team, Arenas arenas, Supplier<List<Person>> roster, ItemFacts facts,
            Function<String, DefensePolicy> policy) {
        return (request, context) -> new AttackJob(request, context, players, team, arenas, roster, facts, policy);
    }

    @Override public String id() { return id; }

    @Override public String kind() { return KIND; }

    @Override public JobStatus status() { return status; }

    /**
     * The one body fights; a second one is refused rather than ignored.
     *
     * @throws IllegalStateException the job already has its body
     */
    @Override
    public void join(Body joined) {
        if (body != null) throw new IllegalStateException("an attack has one body: " + body.id());
        body = joined;
    }

    @Override
    public void leave(String bodyId) {
        if (body == null || !body.id().equals(bodyId)) return;
        if (pending != null && pending.status().terminal() && kind == Pending.FIGHT && fight != null) {
            Action done = pending;
            Plan was = fight;
            pending = null;
            kind = null;
            fight = null;
            recordFightStep(was, done);
        }
        end(JobStatus.FAILED, "no_bodies", "the body left the attack on " + label, false);
        body = null;
    }

    /**
     * The body died; the leave follows. What it was doing has failed with the death, so that end is told first (a fight's
     * step, a heal's step), and then the death itself as a {@code died} step: what killed it ({@code killed_by}, null when
     * nothing is known) and what it was {@code during} ({@code fight}, {@code drink}, {@code throw}, {@code eat},
     * {@code walk}, {@code climb}, {@code dig}, or {@code wait} with nothing in hand). A fight step that already names the killer tells the death on
     * its own.
     */
    @Override
    public void died(String bodyId, String killedBy) {
        if (body == null || !body.id().equals(bodyId)) return;
        died = true;
        Action done = pending;
        Pending what = kind;
        String during = what == null ? "wait" : what.name().toLowerCase(Locale.ROOT);
        if (what == Pending.USE) during = medic.use() == null ? "eat" : String.valueOf(medic.use().summary().get("action"));
        boolean told = false;
        if (done != null && done.status().terminal()) {
            pending = null;
            kind = null;
            switch (what) {
                case USE -> {
                    Map<String, Object> step = medic.settle(done, tick);
                    if (step != null) step(step);
                }
                case FIGHT -> {
                    Plan was = fight;
                    fight = null;
                    String named = recordFightStep(was, done).details().killedBy();
                    told = named != null && !named.isEmpty();
                }
                case WALK, HOP, CLIMB, DIG -> { }
            }
        }
        if (!told) {
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("action", "died");
            step.put("ok", false);
            step.put("reason", "died");
            step.put("killed_by", killedBy);
            step.put("during", during);
            step(step);
        }
        // the boss is dead: a withering that outlasts it costs the body, not the win
        if (bossWon) over(TargetPicker.KILLED);
    }

    @Override
    public void cancel(String why) {
        end(JobStatus.CANCELLED, why, "stopped attacking " + label, true);
    }

    /**
     * The guard has the body: the action and the medic's use are forgotten (the hub cancels the body's action after this,
     * and that cancel is no end of the job), the target is let go. The tally stays.
     */
    @Override
    public void suspend(String bodyId, String why) {
        if (body == null || !body.id().equals(bodyId) || suspended) return;
        suspended = true;
        pending = null;
        kind = null;
        fight = null;
        caged = null;
        wallCancelled = false;
        waitingStage = false;
        waitUntil = 0;
        owed = 0;
        chosen = null;
        pickedAt = null;
        if (medic != null) medic.forget();
        if (me != null) team.release(me);
    }

    /** The next tick looks afresh: who to fight, what to use, where to go. */
    @Override
    public void resume(String bodyId) {
        if (body == null || !body.id().equals(bodyId)) return;
        suspended = false;
    }

    /** An attack in an arena fights for its body itself: the guard stands down. */
    @Override
    public boolean guarded(String bodyId) {
        return !(arenaHere || arenaAsked != null || arena != null);
    }

    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stage", suspended && !status.terminal() ? "defending" : stage);
        out.put("detail", detail);
        out.put("reason", reason);
        out.putAll(tally.result(outcome, label));
        if (died) out.put("died", true);
        if (arena != null && lastView != null) {
            out.put("waves_cleared", lastView.waveIndex());
            out.put("waves", lastView.waves());
        }
        return out;
    }

    // --- the loop ---------------------------------------------------------------------

    @Override
    public void tick(long now) {
        if (status.terminal()) return;
        tick = now;
        if (body == null) {
            end(JobStatus.FAILED, "no_bodies", "nobody is left to attack " + label, false);
            return;
        }
        if (suspended) return;
        if (!started) {
            started = true;
            if (!begin()) return;
        }
        if (pending != null) {
            if (!pending.status().terminal()) {
                if (kind == Pending.WALK && arena != null && !wallCancelled && walkedLong()) {
                    wallCancelled = true;
                    body.cancel();
                } else if (kind == Pending.WALK && perchWalk && !wallCancelled && perchLost()) {
                    wallCancelled = true;
                    body.cancel();
                }
                if (kind == Pending.FIGHT && !brokenOff && mateInDanger()) {
                    brokenOff = true;
                    body.cancel();
                }
                return;
            }
            settle();
            return;
        }
        if (tick < waitUntil) return;
        look();
    }

    /**
     * Whether an arena walk is due another look: it has gone on a while, counted from when the body set off (with many bots
     * planning at once a long way takes seconds to plan, and one cut off then is planned for nothing), and it does not lead
     * to a player who is still there and still far off.
     */
    private boolean walkedLong() {
        Pose pose = body.pose();
        if (setOffAt < 0) {
            if (Math.hypot(pose.x() - walkFrom.x(), pose.z() - walkFrom.z()) >= SET_OFF) setOffAt = tick;
            return tick - pendingSince >= ARENA_PLAN_TICKS;
        }
        if ((tick - setOffAt) % WAIT_TICKS != 0 || tick - setOffAt < ARENA_WALK_TICKS) return false;
        if (walkedFor == null) return true;
        MatchView match = arenas.match(arena);
        if (match == null) return true;
        for (MatchView.Participant p : match.participants()) {
            if (p.alive() && p.at() != null && p.uuid().equals(chosen)) {
                return p.at().dist(walkedFor) > WALK_RADIUS || p.at().dist(new Point(pose.x(), pose.y(), pose.z())) <= CHASE_DISTANCE;
            }
        }
        return true;
    }

    /** The squad's plan now; a captain's order other than kite overrules what the squad would do by itself. */
    private Squad.Plan squadPlan(MatchView match, Directive directive) {
        boolean reflex = directive.mode() == Directive.Mode.AUTO || directive.mode() == Directive.Mode.KITE;
        return Squad.plan(match, me, reflex ? team.brief(me, tick) : null, squad.call(), chosen);
    }

    /**
     * A mate is near death and this bot is the one to help it, but fights something else; or the medic has a splash for one. Asked while the fight goes on, so
     * a squad fights its full slices and still helps at once; looking again every few seconds instead costs it a fifth of
     * its damage.
     */
    private boolean mateInDanger() {
        if (arena == null || (tick - pendingSince) % MATE_CHECK_TICKS != 0) return false;
        Squad.Plan now = squadPlan(arenas.match(arena), team.directive(me));
        if (now.heal() != null && now.heal().hurt() && medic.canSupport(now.heal(), tick)) return true;
        if (now.peel() == null || now.peel().equals(peeling)) {
            peeling = now.peel();
            return false;
        }
        return now.of(chosen) < Squad.PEEL_WEIGHT;
    }

    /** Names the arena and the medic, once the body is here. */
    private boolean begin() {
        medic = new Medic(body, facts, new Marks());
        me = players.body(body.id()).map(Players.Player::name).orElse(null);
        if (me == null) return fail("no_player", "I have no player in the world");
        if (arenaHere) {
            arena = arenas.at(body.id());
            if (arena == null) return fail("not_in_arena", "I am not in an arena");
            label = arena;
        } else if (arenaAsked != null) {
            arena = arenaAsked;
        }
        if (arena != null && !arenas.known(arena)) return fail("unknown_arena", "unknown_arena: " + arena);
        return true;
    }

    private boolean fail(String why, String text) {
        end(JobStatus.FAILED, why, text, false);
        return false;
    }

    private boolean withered() {
        return body.vitals().effect("minecraft:wither") != null;
    }

    /** The boss is dead, but its withering still kills: cure it, or heal through it, before calling it done. */
    private void waitOutWithering() {
        if (!withered()) {
            over(TargetPicker.KILLED);
            return;
        }
        stage = "recovering";
        detail = "the " + label + " is dead; curing its withering";
        Action healing = medic.recover(tick);
        if (healing != null) hold(healing, Pending.USE);
        else waitUntil = tick + WAIT_TICKS;
    }

    /** One look: who to fight, what to use, where to go, then the fight itself. */
    private void look() {
        if (bossWon) {
            waitOutWithering();
            return;
        }
        Pose pose = body.pose();
        Point here = new Point(pose.x(), pose.y(), pose.z());
        List<Entity> seen = sensed(pose);
        List<Person> people = playerTarget ? roster.get() : null;
        // a mob named by the owner, or any hostile one, is looked for as far as one is seen; a boss has its own sight
        boolean afar = arena == null && !playerTarget && !boss;
        Look view = new Look(here, sightings(afar ? sensed(pose, SIGHT) : seen, people));
        Directive directive = team.directive(me);
        MatchView match = null;
        TargetPicker.Pick pick;
        if (arena != null) {
            match = arenas.match(arena);
            lastView = match;
            Integer held = pickedAt == null ? null : (int) (tick - pickedAt);
            Map<String, String> claims = directive.mode() == Directive.Mode.SPLIT ? team.claimsFor(me, tick) : null;
            squad = squadPlan(match, directive);
            peeling = squad.peel();
            pick = TargetPicker.hunt(match, view, chosen, me, held, pursuit.blocked(tick), directive, claims, squad);
            if (pick instanceof TargetPicker.NoMatch) {
                fail("no_match", "arena " + arena + " runs no match");
                return;
            }
            if (pick instanceof TargetPicker.Waiting) {
                stage = "waiting";
                detail = arena + ": the next wave";
                Action recovered = medic.recover(tick);
                if (recovered == null) {
                    if (!fetchTotem(match, here)) waitUntil = tick + WAIT_TICKS;
                } else {
                    hold(recovered, Pending.USE);
                    waitingStage = true;
                }
                return;
            }
            if (pick instanceof TargetPicker.End over) {
                over(over.outcome());
                return;
            }
        } else {
            pick = TargetPicker.find(target, view, people, me, chosen);
            if (pick instanceof TargetPicker.End over) {
                over(over.outcome());
                return;
            }
        }
        Victim found = ((Found) pick).victim();
        if (arena == null) label = found.label();
        if (!playerTarget) {
            if (!found.uuid().equals(chosen)) pickedAt = tick;
            chosen = found.uuid();
        }
        if (found.uuid() != null) team.claim(me, found.uuid(), found.label(), arena, tick);
        List<Foe> foes = foes(seen, match, found);
        Set<String> enemies = new java.util.HashSet<>();
        for (Foe f : foes) if (TargetPicker.PLAYER.equals(f.type())) enemies.add(f.uuid());
        Action used = medic.consume(foes, Medic.friends(seen, found.uuid(), enemies, body.id()), tick);
        if (used != null) {
            hold(used, Pending.USE);
            return;
        }
        Action support = medic.support(squad.heal(), tick);
        if (support != null) {
            hold(support, Pending.USE);
            return;
        }
        if (squad.runTo() != null && here.dist(squad.runTo()) > REGROUP_RADIUS && here.dist(found.at()) > TargetPicker.PRESS_GAP
                && medic.canSupport(new Squad.Heal("", squad.runTo(), true), tick)) {
            approach(feet(squad.runTo()), MEDIC_WALK_RADIUS, false);
            return;
        }
        int base = arena != null ? 0 : (int) policy.apply(body.id()).floorHealth();
        boolean bossFight = boss && BossPlan.has(found.type());
        if (bossFight && (bossRecoveringSince >= 0 || body.vitals().health() <= base)) {
            if (recoverFromBoss(found, here)) return;
        } else if (body.vitals().health() <= base) {
            over(TargetPicker.LOW_HEALTH);
            return;
        }
        Cell anchor = null;
        Integer leash = null;
        switch (directive.mode()) {
            case REGROUP -> {
                Point rally = allyOr(match, directive);
                if (rally != null && here.dist(rally) > REGROUP_RADIUS) {
                    approach(feet(rally), WALK_RADIUS, false);
                    return;
                }
            }
            case PROTECT -> {
                Point ally = TargetPicker.allyPosition(match, directive.ally());
                if (ally != null && here.dist(ally) > PROTECT_FOLLOW && found.at().dist(ally) > PROTECT_ENGAGE) {
                    approach(feet(ally), WALK_RADIUS, false);
                    return;
                }
            }
            case HOLD -> {
                Point ally = TargetPicker.allyPosition(match, directive.ally());
                anchor = directive.position() != null ? directive.position() : ally != null ? feet(ally) : feet(here);
                leash = HOLD_LEASH;
                if (here.dist(new Point(anchor.x(), anchor.y(), anchor.z())) > HOLD_RETURN) {
                    approach(anchor, WALK_RADIUS, false);
                    return;
                }
            }
            case FLANK -> {
                if (!found.uuid().equals(flanked) && here.dist(found.at()) > FLANK_MIN_DIST) {
                    Cell goal = TargetPicker.flankGoal(found.at(), here, TargetPicker.teammatePositions(match, me), FLANK_OFFSET);
                    if (goal != null) {
                        flanked = found.uuid();
                        approach(goal, WALK_RADIUS, false);
                        return;
                    }
                }
            }
            default -> { }
        }
        int floor = medic.fightFloor(foes, base);
        Inventory inventory = body.inventory();
        boolean loyal = Tactics.loyal(inventory);
        Scene scene = scene(found, pose, match, inventory, floor);
        String named = weapon;
        if (named == null && directive.weapon() != null && Weapons.ALL.containsKey(directive.weapon())
                && Tactics.forcedTactic(directive.weapon(), found.foe(), inventory, loyal, scene).isPresent()) {
            named = directive.weapon();
        }
        List<Pack.Member> pack = pack(match, found);
        boolean kiting = directive.mode() == Directive.Mode.KITE && named == null;
        if (TargetPicker.PLAYER.equals(found.type()) && found.uuid() != null && !kiting) {
            kiting = kiting(found, here, inventory, named != null, pack);
        }
        Entity live = entity(seen, found.uuid());
        boolean perched = live != null && live.has(Entity.PERCHED);
        Tactics.Plan plan = plan(found, named, inventory, kiting, scene, perched);
        if (plan == null) return;
        if (directive.mode() == Directive.Mode.KITE && kiting && TargetPicker.PLAYER.equals(found.type())) plan = plan.kept();
        double distance = here.dist(found.at());
        stage = "attacking";
        detail = String.format(Locale.ROOT, "%s, %.0f blocks away", arena != null ? found.label() : label, distance)
            + (found.seen() ? "" : " (out of sight)");
        double closing = closing(distance);
        if (boss && BossPlan.has(found.type())) {
            if (bossSeenAt < 0) bossSeenAt = tick;
            if (BossPlan.holding(found.type(), tick - bossSeenAt)) {
                if (BossPlan.tooClose(found.type(), distance)) {
                    approach(clearOf(here, found.at()), 2, false);
                } else {
                    detail = "waiting out the " + label + " build, " + String.format(Locale.ROOT, "%.0f", distance) + " blocks away";
                    waitUntil = tick + WAIT_TICKS;
                }
                return;
            }
        }
        boolean stands = boss && BossPlan.standsGround(found.type(), perched);
        if ((stands || (boss && BossPlan.standsGround(found.type()) && atCage(seen, pose))) && snipeCrystal(seen, here, inventory, floor, base, directive, anchor, leash)) return;
        if (stands && backToTheMiddle(here)) return;
        if (stands && !BossPlan.inRange(found.type(), distance)) {
            detail = "waiting for the " + label + " to come in range, " + String.format(Locale.ROOT, "%.0f", distance) + " blocks away";
            waitUntil = tick + WAIT_TICKS;
            return;
        }
        boolean keepsAway = plan.tactic().style() == FightOrder.Style.KITE;
        if (keepsAway && distance > FIGHT_RADIUS_MAX) {
            detail = "letting " + found.label() + " come, " + String.format(Locale.ROOT, "%.0f", distance) + " blocks away";
            waitUntil = tick + WAIT_TICKS;
            return;
        }
        if (!stands && !keepsAway && (distance > CHASE_DISTANCE || (arena == null && !found.seen()))) {
            if (boss && perched) {
                approachPerch(found.at(), true);
                return;
            }
            if (hop(found, distance, closing, floor, inventory)) return;
            Cell side = ownSide(pack, found.at());
            approach(side == null ? feet(found.at()) : side, WALK_RADIUS, true);
            walkedFor = found.at();
            return;
        }
        if (!stands && wades < WADE_TRIES && Scenes.wading(inventory, new Scenes.Gear(context.dimension(), body.winged(), body.wet(), body.fallProtection()))) {
            Cell self = new Cell((int) Math.floor(pose.x()), (int) Math.floor(pose.y() + 1e-6), (int) Math.floor(pose.z()));
            Cell water = Scenes.nearestWater(context.world(), self, WADE_RADIUS);
            if (water != null) {
                wades++;
                detail = "wading into the water for a riptide launch";
                approach(water, 1, false);
                return;
            }
        }
        int maxTicks = TargetPicker.PLAYER.equals(found.type()) ? PLAYER_LOOK_TICKS : FIGHT_TICKS;
        if (directive.mode() != Directive.Mode.AUTO) maxTicks = Math.min(maxTicks, TEAM_LOOK_TICKS);
        int radius = stands ? (int) Math.ceil(BossPlan.DRAGON_BOW_RANGE) + 2
            : arena != null ? FIGHT_RADIUS_MAX
            : Math.min(FIGHT_RADIUS_MAX, Math.max((int) policy.apply(body.id()).threatRadius(), (int) Math.ceil(distance) + 2));
        boolean allowPlayer = playerTarget || TargetPicker.PLAYER.equals(found.type());
        FightOrder order = new FightOrder(found.uuid(), plan.weapon(), plan.tactic(), radius, floor, maxTicks, anchor,
            leash == null ? FightOrder.DEFAULT_LEASH : leash, allowPlayer);
        if (boss && BossPlan.has(found.type())) order = order.allowing(found.type());
        if (TargetPicker.PLAYER.equals(found.type())) {
            order = order.among(new FightOrder.Group(pack.stream().map(Pack.Member::id).filter(id -> !id.equals(body.id())).toList(),
                TargetPicker.rivals(match, me)));
        }
        fight = new Plan(found, plan.weapon(), order, distance, floor, base, plan.tactic().style().name().toLowerCase(Locale.ROOT));
        hold(body.fight(order), Pending.FIGHT);
    }

    /**
     * Shoots the nearest end crystal still worth an arrow whose blast cannot reach the body, for they heal the dragon;
     * one out of bow range, or that no arrow reached, is first walked to its stand, once. With only crystals beside the
     * body left it walks clear of the nearest, once, and never shoots one from inside its blast. A crystal behind bars comes
     * last: the body builds up to it, breaks one side open and shoots it from the ground. False with none to deal with.
     */
    private boolean snipeCrystal(List<Entity> seen, Point here, Inventory inventory, int floor, int base, Directive directive,
                                 Cell anchor, Integer leash) {
        Entity nearest = null;
        Entity beside = null;
        Entity opened = null;
        Entity barred = null;
        double distance = Double.MAX_VALUE;
        double besideDistance = Double.MAX_VALUE;
        double barredDistance = Double.MAX_VALUE;
        List<double[]> crystals = new ArrayList<>();
        for (Entity e : seen) {
            if (!BossPlan.END_CRYSTAL.equals(e.type())) continue;
            crystals.add(new double[] {e.x(), e.y(), e.z()});
            if (crystalTries.getOrDefault(e.uuid(), 0) >= CRYSTAL_TRIES) continue;
            double away = here.dist(new Point(e.x(), e.y(), e.z()));
            Caged cage = cageOf(e, here);
            if (cage != null && !cage.cage.open(context.world())) {
                if (away < barredDistance && cage.failed < CAGE_TRIES && cage.climbs < CAGE_CLIMBS && canOpen(cage, here, inventory)) {
                    barred = e;
                    barredDistance = away;
                }
                continue;
            }
            if (cage != null && !crystalStands.contains(e.uuid())) {
                opened = e;
                continue;
            }
            if (BossPlan.inBlast(away)) {
                if (away < besideDistance && !crystalsCleared.contains(e.uuid())) {
                    beside = e;
                    besideDistance = away;
                }
                continue;
            }
            if (away >= distance || (away > BossPlan.DRAGON_BOW_RANGE && crystalStands.contains(e.uuid()))) continue;
            nearest = e;
            distance = away;
        }
        if (nearest == null && beside == null && opened == null && barred == null) return false;
        Tactics.Plan shot = Tactics.rangedTactic(BossPlan.END_CRYSTAL, inventory, Tactics.loyal(inventory)).orElse(null);
        if (shot == null) return false;
        if (opened != null) {
            Caged cage = cages.get(opened.uuid());
            crystalStands.add(opened.uuid());
            detail = "walking to where the opened end crystal can be shot";
            Point ground = new Point(here.x(), cage.groundY, here.z());
            approach(crystalGround(cage.cage.stand(cage.groundY, crystals), ground), RETRY_WALK_RADIUS, false);
            return true;
        }
        if (nearest == null && beside == null) {
            return openCage(cages.get(barred.uuid()));
        }
        if (nearest == null) {
            crystalsCleared.add(beside.uuid());
            detail = String.format(Locale.ROOT, "walking clear of an end crystal, %.0f blocks away", besideDistance);
            approach(crystalGround(BossPlan.clearOf(new double[] {beside.x(), beside.y(), beside.z()}, here.x(), here.y(), here.z(),
                crystals), here), RETRY_WALK_RADIUS, false);
            return true;
        }
        if ((distance > BossPlan.DRAGON_BOW_RANGE || crystalsHidden.contains(nearest.uuid())) && crystalStands.add(nearest.uuid())) {
            double[] stand = BossPlan.crystalStand(nearest.x(), nearest.y(), nearest.z(), here.y(), crystals);
            detail = String.format(Locale.ROOT, "walking to where an end crystal can be shot, %.0f blocks away", distance);
            approach(crystalGround(stand, here), RETRY_WALK_RADIUS, false);
            return true;
        }
        Victim crystal = new Victim(nearest.uuid(), nearest.type(), new Point(nearest.x(), nearest.y(), nearest.z()), null, true);
        int maxTicks = directive.mode() == Directive.Mode.AUTO ? FIGHT_TICKS : TEAM_LOOK_TICKS;
        FightOrder order = new FightOrder(crystal.uuid(), shot.weapon(), shot.tactic(), (int) Math.ceil(BossPlan.DRAGON_BOW_RANGE) + 2,
            floor, maxTicks, anchor, leash == null ? FightOrder.DEFAULT_LEASH : leash, false)
            .allowing("minecraft:ender_dragon");
        detail = String.format(Locale.ROOT, "shooting an end crystal, %.0f blocks away", distance);
        fight = new Plan(crystal, shot.weapon(), order, distance, floor, base, shot.tactic().style().name().toLowerCase(Locale.ROOT));
        hold(body.fight(order), Pending.FIGHT);
        return true;
    }

    /** The cage round this crystal, remembered from when it was whole; null for one arrows reach. */
    private Caged cageOf(Entity crystal, Point here) {
        Caged known = cages.get(crystal.uuid());
        if (known != null) return known;
        CrystalCage cage = CrystalCage.around(context.world(), crystal.x(), crystal.y(), crystal.z());
        if (cage == null) return null;
        Caged found = new Caged(cage, here.y());
        cages.put(crystal.uuid(), found);
        return found;
    }

    /** Whether the body carries a tool that breaks the bars and the blocks to build up to them. */
    private boolean canOpen(Caged cage, Point here, Inventory inventory) {
        if (KNOWLEDGE.blocks().bestTool(IRON_BARS, inventory) == null) return false;
        int blocks = 0;
        for (Map.Entry<String, Integer> held : inventory.counts().entrySet()) {
            if (KNOWLEDGE.blocks().foothold(held.getKey())) blocks += held.getValue();
        }
        return blocks >= cage.cage.perch().y() - (int) Math.floor(here.y());
    }

    /**
     * One step at a caged crystal: up to the bars, or, up there, the next of them broken. The dragon knocks bodies off its
     * pillars, so one that would not outlive the fall heals first; false when nothing heals it now and the dragon is
     * the better use of the wait.
     */
    private boolean openCage(Caged cage) {
        if (onPerch(cage, body.pose())) {
            caged = cage;
            detail = "breaking the bars round an end crystal";
            hold(body.breakBlock(cage.cage.nextBars(context.world())), Pending.DIG);
            return true;
        }
        if (body.vitals().health() < climbHealth(cage)) {
            Action healing = medic.recover(tick);
            if (healing == null) return false;
            detail = "healing before the climb to an end crystal behind bars";
            hold(healing, Pending.USE);
            return true;
        }
        caged = cage;
        cage.climbs++;
        detail = "building up to an end crystal behind bars";
        hold(body.goTo(new Goal.StandOn(new TreeSet<>(Set.of(cage.cage.perch()))), rules), Pending.CLIMB);
        return true;
    }

    private static boolean onPerch(Caged cage, Pose pose) {
        return pose.onGround() && feet(new Point(pose.x(), pose.y() + 1e-6, pose.z())).equals(cage.cage.perch());
    }

    /** The health a climb to this cage starts with: what a fall from its top costs above the floor, or nearly all there is. */
    private double climbHealth(Caged cage) {
        double fall = FallDamage.damage(cage.cage.perch().y() - cage.groundY, null,
            new FallDamage.Body(20, 0, FallDamage.SAFE_FALL, 1, body.fallProtection(), 0, false));
        return Math.min(body.vitals().maxHealth() * CLIMB_FULL, fall + FallDamage.HEALTH_FLOOR);
    }

    /** Whether the body is in the middle of a cage: up at its bars, or with one open whose crystal is not shot yet. */
    private boolean atCage(List<Entity> seen, Pose pose) {
        for (Entity e : seen) {
            Caged cage = cages.get(e.uuid());
            if (cage == null || crystalTries.getOrDefault(e.uuid(), 0) >= CRYSTAL_TRIES) continue;
            if (cage.cage.open(context.world()) || (cage.failed < CAGE_TRIES && onPerch(cage, pose))) return true;
        }
        return false;
    }

    /** Walks to where the sword meets a perched dragon's head, and no nearer: its head and wings throw a body back. */
    /** With no crystal left to deal with, a body out by the rim walks back to where the dragon is fought from. */
    private boolean backToTheMiddle(Point here) {
        if (!THE_END.equals(context.dimension()) || tick < noMiddleUntil) return false;
        double[] stand = BossPlan.dragonStand(here.x(), here.z());
        if (stand == null) return false;
        noMiddleUntil = tick + MIDDLE_RETRY_TICKS;
        detail = "walking back to the middle of the island";
        approach(crystalGround(stand, here), RETRY_WALK_RADIUS, false);
        return true;
    }

    private void approachPerch(Point dragon, boolean far) {
        approach(feet(dragon), BossPlan.PERCH_REACH, far);
        perchWalk = true;
        perchWalkHealth = body.vitals().health();
    }

    /** Whether a walk to the perched dragon has lost its point: it took off or is gone, or the body was hurt on the way. */
    private boolean perchLost() {
        if ((tick - pendingSince) % PERCH_LOOK_TICKS != 0) return false;
        if (body.vitals().health() <= perchWalkHealth - PERCH_WALK_HURT) return true;
        Entity dragon = entity(sensed(body.pose()), chosen);
        return dragon == null || !dragon.has(Entity.PERCHED);
    }

    /** The ground at {x, z}: the End's island is a hill, and at the body's own height a stand may be inside the stone. */
    private Cell crystalGround(double[] stand, Point here) {
        return new ReachWorld(context.world(), KNOWLEDGE.shapes(), KNOWLEDGE.blocks())
            .surfaceNear(feet(new Point(stand[0], here.y(), stand[1])));
    }

    /**
     * What a mace smash needs to know of the fight: room to be lifted by a wind charge, the body's fall and who stands in
     * the splash. Nothing is read unless a mace and a charge are held (the check is not free) or the foe's place is unknown.
     */
    private Scene scene(Victim found, Pose pose, MatchView match, Inventory inventory, int floor) {
        if (!Scenes.wanted(inventory) || found.at() == null) return Scene.NONE;
        Cell self = new Cell((int) Math.floor(pose.x()), (int) Math.floor(pose.y() + 1e-6), (int) Math.floor(pose.z()));
        List<Point> mates = new ArrayList<>();
        for (Point mate : TargetPicker.teammatePositions(match, body.id())) {
            if (mate.dist(found.at()) >= FOE_OWN_SPOT) mates.add(mate);
        }
        Scenes.Gear gear = new Scenes.Gear(context.dimension(), body.winged(), body.wet(), body.fallProtection());
        return Scenes.base(context.world(), self, body.vitals(), floor, KNOWLEDGE, WindLift.vanilla(), inventory, gear)
                .at(found.at(), mates);
    }

    /** The plan for the foe, or null with the job failed. */
    private Tactics.Plan plan(Victim found, String named, Inventory inventory, boolean kiting, Scene scene, boolean perched) {
        boolean loyal = Tactics.loyal(inventory);
        if (Profiles.neverEngaged(found.type())) {
            if (!boss || !BossPlan.has(found.type())) {
                fail("too_dangerous", "I won't fight a " + label + ": it is too dangerous");
                return null;
            }
            Tactics.Plan planned = Tactics.bossTactic(found.foe(), found.health(), inventory, loyal, perched);
            if (planned.avoids()) {
                fail("no_weapon", "I have nothing to fight a " + label + " with");
                return null;
            }
            return planned;
        }
        if (named != null) {
            var forced = Tactics.forcedTactic(named, found.foe(), inventory, loyal, scene);
            if (forced.isEmpty()) {
                String item = bare(named);
                fail("no_weapon", inventory.count(named) > 0 ? "I have a " + item + " but no arrows for it"
                    : "I am not holding a " + item);
                return null;
            }
            return forced.get();
        }
        Tactics.Plan plan = Tactics.orderedTactic(found.foe(), inventory, loyal, kiting, scene);
        if (plan.avoids()) {
            fail("too_dangerous", "I won't fight a " + label + ": it is too dangerous");
            return null;
        }
        return plan;
    }

    /**
     * The team's bots running this player down with it, itself among them (a bot is told by its body's id, the others by
     * their uuid); empty for one that hunts alone or on a team told to play each for itself.
     */
    private List<Pack.Member> pack(MatchView match, Victim found) {
        Squad.Brief brief = TargetPicker.PLAYER.equals(found.type()) && found.uuid() != null ? team.brief(me, tick) : null;
        if (brief == null) return List.of();
        List<Pack.Member> out = new ArrayList<>();
        for (MatchView.Participant p : TargetPicker.pack(match, me, brief.claims(), found.uuid())) {
            out.add(new Pack.Member(p.name().equalsIgnoreCase(me) ? body.id() : p.uuid(), p.at().x(), p.at().z()));
        }
        return out;
    }

    /** Ground on this bot's own side of a player the pack is still far from; null: straight at them. */
    private Cell ownSide(List<Pack.Member> pack, Point at) {
        Pack.Quarry quarry = new Pack.Quarry(at.x(), at.z(), 0, 0);
        ReachWorld ground = null;
        for (double share : new double[] {1, 0.6, 0.3}) {
            double[] stand = Pack.stand(body.id(), pack, quarry, share);
            if (stand == null) return null;
            if (ground == null) ground = new ReachWorld(context.world(), KNOWLEDGE.shapes(), KNOWLEDGE.blocks());
            Cell cell = ground.surfaceNear(feet(new Point(stand[0], at.y(), stand[1])));
            if (Math.abs(cell.y() - at.y()) <= SIDE_DROP && ground.standable(cell)) return cell;
        }
        return null;
    }

    /**
     * Whether a player who runs is shot instead of chased: the gap holds across the looks and a ranged weapon is held. Of
     * a pack only the few farthest off shoot; were they all to stop for it, nobody would be left to pin the runner.
     */
    private boolean kiting(Victim found, Point here, Inventory inventory, boolean named, List<Pack.Member> pack) {
        pursuit.observe(found.uuid(), tick, here, found.at());
        if (!pursuit.cannotClose(Pursuit.ownSpeed(body.vitals().effects()))) {
            pursuit.clearBlock(found.uuid());
            return false;
        }
        if (!Pack.shoots(body.id(), pack, new Pack.Quarry(found.at().x(), found.at().z(), 0, 0))) return false;
        if (!named && Tactics.rangedTactic(found.foe(), inventory, Tactics.loyal(inventory)).isEmpty()) {
            pursuit.block(found.uuid(), tick);
            return false;
        }
        return true;
    }

    // --- what the body is doing ----------------------------------------------------------

    private void hold(Action action, Pending what) {
        pending = action;
        kind = what;
        pendingSince = tick;
        wallCancelled = false;
    }

    /**
     * A foe far out is crossed with an ender pearl when {@link Pearls#close} prices it under the walk at the
     * body's own pace: one is held, the body can pay its damage above the fight floor, the throw saves enough ticks.
     */
    private boolean hop(Victim found, double distance, double closing, int floor, Inventory inventory) {
        if (tick < noHopUntil) return false;
        double health = body.vitals().health();
        if (health - Pearls.DAMAGE <= floor) return false;
        double walk = Pursuit.ownSpeed(body.vitals().effects()) / 20.0;
        if (Pearls.close(distance, walk, closing, health, inventory.count(PEARL)) == null) return false;
        gapAt = -1;
        hold(body.pearlClose(found.at().x(), found.at().z()), Pending.HOP);
        return true;
    }

    /**
     * Blocks per tick the gap to the foe shrank since the last look (a foe coming at us gains, one going away is negative),
     * which a pearl's saving over the walk must allow for; 0 on the first look or after a long pause.
     */
    private double closing(double distance) {
        double closing = 0;
        long elapsed = tick - gapAt;
        if (gapAt >= 0 && elapsed > 0 && elapsed <= CLOSING_WINDOW_TICKS) closing = (gap - distance) / elapsed;
        gap = distance;
        gapAt = tick;
        return closing;
    }

    private void approach(Cell cell, int radius, boolean far) {
        farWalk = far;
        perchWalk = false;
        walkedFor = null;
        setOffAt = -1;
        walkFrom = body.pose();
        hold(body.goTo(Goal.near(cell, radius), rules), Pending.WALK);
        if (!far) owed = 0;
    }

    /** The settled action's end: what it says about the next look. */
    private void settle() {
        Action done = pending;
        Pending what = kind;
        pending = null;
        kind = null;
        switch (what) {
            case USE -> {
                Map<String, Object> step = medic.settle(done, tick);
                if (step != null) step(step);
                if (waitingStage) {
                    waitingStage = false;
                    waitUntil = tick + WAIT_TICKS;
                }
            }
            case WALK -> {
                boolean arrived = done.status() == Action.Status.DONE;
                if (!arrived && farWalk && !wallCancelled) waitUntil = tick + WAIT_TICKS;
                if (owed > 0) waitUntil = Math.max(waitUntil, tick + owed);
                owed = 0;
            }
            case FIGHT -> fought(done);
            case CLIMB, DIG -> {
                boolean ok = done.status() == Action.Status.DONE;
                if (!ok && done.reason() != null && done.reason().startsWith("cancelled")) {
                    // the body was not ready for it (a teleport is still settling): no word on the cage
                    if (what == Pending.CLIMB) caged.climbs--;
                    waitUntil = tick + WAIT_TICKS;
                } else if (!ok) {
                    caged.failed++;
                }
                caged = null;
                Map<String, Object> step = new LinkedHashMap<>();
                step.put("action", what == Pending.CLIMB ? "crystal_climb" : "crystal_bars");
                step.put("ok", ok);
                step.put("reason", ok || done.reason() == null ? "" : done.reason());
                step(step);
            }
            case HOP -> {
                // a refused or lost hop is walked from here; the pearl is not thrown at again at once
                boolean hopped = done.status() == Action.Status.DONE;
                if (!hopped) noHopUntil = tick + HOP_RETRY_TICKS;
                step(Map.of("action", "pearl_hop", "ok", hopped));
            }
        }
    }

    /** A fight is over: counted, said, and what it means for the job. */
    private void fought(Action done) {
        Plan was = fight;
        fight = null;
        FightReport report = recordFightStep(was, done);
        String why = done.reason() == null ? "" : done.reason();
        // a target that died in the tick the fight ran out of time is dead all the same
        boolean ok = done.status() == Action.Status.DONE || (report.killed() && !why.startsWith("cancelled"));
        if (ok) brokenOff = false;
        if (BossPlan.END_CRYSTAL.equals(was.found().type()) && !why.startsWith("cancelled") && !TargetPicker.LOW_HEALTH.equals(why)) {
            crystalTries.merge(was.found().uuid(), ok && report.killed() ? CRYSTAL_TRIES : 1, Integer::sum);
            if (why.startsWith("unreachable")) crystalsHidden.add(was.found().uuid());
            return;
        }
        int spent;
        boolean walk = false;
        if (ok) {
            if (report.killed() && arena == null) {
                if (boss && withered()) {
                    bossWon = true;
                    return;
                }
                over(TargetPicker.KILLED);
                return;
            }
            if (report.killed()) {
                chosen = null;
                return;
            }
            spent = report.ticks();
        } else {
            if (brokenOff) {
                brokenOff = false;
                return;
            }
            if (why.startsWith("cancelled")) {
                end(JobStatus.CANCELLED, why, "the fight was cancelled", false);
                return;
            }
            if (TargetPicker.LOW_HEALTH.equals(why)) {
                if (boss && bossRecoveringSince < 0) {
                    bossRecoveringSince = tick;
                    return;
                }
                if (was.floor() > was.base()) return;
                over(TargetPicker.LOW_HEALTH);
                return;
            }
            if (TargetPicker.INVULNERABLE.equals(why)) {
                over(TargetPicker.INVULNERABLE);
                return;
            }
            if (why.equals("not_allowed") || why.equals("bad_request")) {
                fail("not_allowed", "I may not attack " + label);
                return;
            }
            if (why.equals("pressed")) return;  // a foe closed in: pick again at once
            boolean timeout = why.equals("timeout");
            spent = timeout ? report.ticks() : 0;
            boolean flew = boss && BossPlan.standsGround(was.found().type()) && "snipe".equals(was.style());
            walk = !flew && (why.equals("unreachable") || (timeout && stalled(report, was.distance())));
        }
        owed = Math.max(0, DEFEND_WAIT_TICKS - spent);
        if (walk) {
            int pause = owed;
            if (boss && BossPlan.standsGround(was.found().type())) approachPerch(was.found().at(), false);
            else approach(feet(was.found().at()), RETRY_WALK_RADIUS, false);
            owed = pause;
        } else if (owed > 0) {
            waitUntil = tick + owed;
            owed = 0;
        }
    }

    private FightReport recordFightStep(Plan was, Action done) {
        FightReport report = done.fight().orElse(NOTHING);
        boolean ok = done.status() == Action.Status.DONE;
        String why = done.reason() == null ? "" : done.reason();
        tally.add(report);
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("action", "fight");
        step.put("weapon", was.weapon());
        step.put("target_type", was.found().type());
        step.put("ok", ok);
        step.put("reason", ok ? "" : why);
        step.put("style", was.style());
        report.putStepFields(step);
        step(step);
        return report;
    }

    private static final FightReport NOTHING = new FightReport(0, false, null, 0, 0, 0, 0, 0, FightReport.NONE, "");

    /** The look closed no gap, hit nothing and shot nothing. */
    private static boolean stalled(FightReport report, double distance) {
        return report.closest() != FightReport.NONE && report.hits() == 0 && report.shots() == 0 && report.closest() > distance - 1.0;
    }

    private void over(String how) {
        outcome = how;
        stage = "done";
        detail = how + ": " + label;
        end(JobStatus.DONE, "", detail, false);
    }

    private void end(JobStatus to, String why, String text, boolean stopBody) {
        if (status.terminal()) return;
        status = to;
        reason = why;
        detail = text;
        if (to != JobStatus.DONE) stage = "ended";
        if (stopBody && body != null && pending != null && !pending.status().terminal()) body.cancel();
        if (me != null) team.release(me);
    }

    private void step(Map<String, Object> step) {
        context.hub().emit(id, STEP, Map.of("id", id, "step", step));
    }

    // --- what is seen --------------------------------------------------------------------

    /**
     * With no foe alive, walks to the nearest totem of undying an evoker dropped, one no live mate stands nearer to.
     * Each is gone for once: one that cannot be reached is left.
     */
    private boolean fetchTotem(MatchView match, Point here) {
        Drop best = null;
        double bestGap = Double.POSITIVE_INFINITY;
        for (Drop d : context.drops().near(here.x(), here.y(), here.z(), LOOT_RADIUS)) {
            Point at = new Point(d.x(), d.y(), d.z());
            double gap = here.dist(at);
            if (!TOTEM.equals(d.item()) || !d.settled() || fetched.contains(d.uuid()) || gap >= bestGap) continue;
            boolean mates = match.participants().stream().anyMatch(p -> p.alive() && p.at() != null
                && !me.equalsIgnoreCase(p.name()) && p.at().dist(at) < gap);
            if (mates) continue;
            best = d;
            bestGap = gap;
        }
        if (best == null) return false;
        fetched.add(best.uuid());
        detail = "picking up a totem";
        approach(best.cell(), 0, false);
        return true;
    }

    private List<Entity> sensed(Pose pose) {
        return sensed(pose, boss ? BossPlan.sight(mobTarget) : SENSE_RADIUS);
    }

    private List<Entity> sensed(Pose pose, double radius) {
        List<Entity> out = new ArrayList<>();
        for (Entity e : context.entities().near(pose.x(), pose.y(), pose.z(), radius)) {
            if (!body.id().equals(e.bodyId())) out.add(e);
        }
        return out;
    }

    private List<Sighting> sightings(List<Entity> seen, List<Person> people) {
        List<Sighting> out = new ArrayList<>();
        for (Entity e : seen) out.add(new Sighting(e.uuid(), e.type(), nameOf(e, people), new Point(e.x(), e.y(), e.z()), e.armor(), e.health(), e.has(Entity.ANGRY)));
        return out;
    }

    /** A player's name: a body's from the players, else the person of the roster standing where the entity does. */
    private String nameOf(Entity e, List<Person> people) {
        if (e.bodyId() != null) return players.body(e.bodyId()).map(Players.Player::name).orElse(null);
        if (!e.player() || people == null) return null;
        Point at = new Point(e.x(), e.y(), e.z());
        Person best = null;
        double gap = NAME_RADIUS;
        for (Person p : people) {
            double d = p.at().dist(at);
            if (d <= gap) {
                best = p;
                gap = d;
            }
        }
        return best == null ? null : best.name();
    }

    /** The foes the medic weighs: the match's, or the hostiles in sight and the one being fought (a player, a boss). */
    private List<Foe> foes(List<Entity> seen, MatchView match, Victim found) {
        List<Foe> out = new ArrayList<>();
        if (arena != null) {
            for (TargetPicker.Row row : TargetPicker.foes(match, me)) {
                Entity e = entity(seen, row.uuid());
                out.add(e != null ? Foe.of(e) : new Foe(row.uuid(), row.type(), row.at(), 0, null));
            }
            return out;
        }
        for (Entity e : seen) {
            if (Profiles.HOSTILE.contains(e.type()) || (found.uuid() != null && e.uuid().equals(found.uuid()))) out.add(Foe.of(e));
        }
        return out;
    }

    private static Entity entity(List<Entity> seen, String uuid) {
        for (Entity e : seen) if (e.uuid().equals(uuid)) return e;
        return null;
    }

    private static Point allyOr(MatchView match, Directive directive) {
        Point ally = TargetPicker.allyPosition(match, directive.ally());
        if (ally != null) return ally;
        Cell at = directive.position();
        return at == null ? null : new Point(at.x(), at.y(), at.z());
    }

    /**
     * A boss fight broken off for health is not over: a player backs away, eats and heals, then goes back in. Walks clear
     * of the boss, uses what heals, and waits for health to come back to {@link #BOSS_REJOIN}; a body that cannot heal in
     * {@link #BOSS_RECOVER_TICKS} ends the job {@code low_health}.
     *
     * @return true while still recovering (the caller returns), false once it is fit to fight again
     */
    private boolean recoverFromBoss(Victim found, Point here) {
        Vitals vitals = body.vitals();
        if (bossRecoveringSince < 0) bossRecoveringSince = tick;
        if (vitals.health() >= vitals.maxHealth() * BOSS_REJOIN) {
            bossRecoveringSince = -1;
            return false;
        }
        if (tick - bossRecoveringSince > BOSS_RECOVER_TICKS) {
            over(TargetPicker.LOW_HEALTH);
            return true;
        }
        stage = "recovering";
        detail = "backing off the " + label + " to heal";
        Action healing = medic.recover(tick);
        if (healing != null) {
            hold(healing, Pending.USE);
            return true;
        }
        if (here.dist(found.at()) < BossPlan.SAFE_DISTANCE) {
            approach(clearOf(here, found.at()), 2, false);
        } else {
            waitUntil = tick + WAIT_TICKS;
        }
        return true;
    }

    /** A cell past a building boss's blast, straight back from it along the line from the boss to the body. */
    private static Cell clearOf(Point here, Point boss) {
        double dx = here.x() - boss.x();
        double dz = here.z() - boss.z();
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) {
            dx = -1;
            dz = 0;
            len = 1;
        }
        double want = BossPlan.SAFE_DISTANCE + 3;
        return feet(new Point(boss.x() + dx / len * want, here.y(), boss.z() + dz / len * want));
    }

    private static Cell feet(Point p) {
        return new Cell((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()));
    }

    private static String bare(String type) {
        return type.startsWith("minecraft:") ? type.substring("minecraft:".length()) : type;
    }
}
