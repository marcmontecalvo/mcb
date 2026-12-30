package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.combat.Profiles;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Pure decisions of the per-tick fight op (no Minecraft types), checked by FightLogicTest. */
final class FightLogic {
    private FightLogic() {}

    static final int DEFAULT_RADIUS = 12, DEFAULT_FLOOR = 6, DEFAULT_MAX_TICKS = 600, DEFAULT_LEASH = 6;
    static final double AVOID_DISTANCE = 3.5;
    static final double MAX_DY = 6;
    /** Candidate feet offsets for the next cell: level, one-block step up (jump), then drops up to 3. */
    static final int[] STEP_OFFSETS = {0, 1, -1, -2, -3};
    static final int MAX_DROP = 3;
    /** Why a smash is given up rather than launched when its fall would leave the body under the health floor. */
    static final String UNSURVIVABLE = "unsurvivable_drop";

    /**
     * Blocks of a missed smash's fall that hurt: only what lies below the launch. The game takes back the rise of a wind
     * charge's own burst (LivingEntity.causeFallDamage), so a miss on level ground costs nothing.
     */
    static double missDrop(double feetY, double targetY) {
        return Math.max(0, feetY - targetY);
    }

    /** True when a fall of {@code blocks} onto a plain block would leave the body under the health floor. */
    static boolean unsurvivable(double blocks, FallDamage.Body body) {
        return !FallDamage.leaves(body, FallDamage.damage(blocks, null, body));
    }

    /**
     * Validated request. anchor is null when absent (no leash). neverEngage is the set the order carried (Profiles'
     * one copy): the types the fight never picks and ends for when one closes in.
     */
    record Params(String entity, int radius, int floor, int maxTicks, double[] anchor, int leash, String weapon,
                  Set<String> neverEngage, List<UUID> pack, List<UUID> rivals) {}

    /** A candidate living entity. distance is 3D, dy is target minus body. */
    record Mob(String uuid, String type, double distance, double dy, boolean lineOfSight) {}

    /**
     * The candidate as the fight looks at it, target at (x, y, z). While the body is on its own launch it looks from the
     * ground it left ({@code launchedFrom}, else null): the rise is the attack, not a retreat, and must not put the
     * target out of the fight's radius or its height band.
     */
    static Mob seen(String uuid, String type, double x, double y, double z, double[] body, Double launchedFrom, boolean lineOfSight) {
        double dx = x - body[0], dy = y - (launchedFrom == null ? body[1] : launchedFrom), dz = z - body[2];
        return new Mob(uuid, type, Math.sqrt(dx * dx + dy * dy + dz * dz), dy, lineOfSight);
    }

    private static int integer(JsonObject request, String key, int fallback, int min, int max) {
        if (!request.has(key)) return fallback;
        var element = request.get(key);
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) throw new BodyActions.Fail("bad_request");
        double value = element.getAsDouble();
        if (value != Math.rint(value) || value < min || value > max) throw new BodyActions.Fail("bad_request");
        return (int) value;
    }

    static Params parse(JsonObject request) {
        String entity = null, weapon = null;
        if (request.has("entity")) {
            var e = request.get("entity");
            if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw new BodyActions.Fail("bad_request");
            try { entity = java.util.UUID.fromString(e.getAsString()).toString(); }
            catch (IllegalArgumentException bad) { throw new BodyActions.Fail("bad_request"); }
        }
        if (request.has("weapon")) {
            var w = request.get("weapon");
            if (!w.isJsonPrimitive() || !w.getAsJsonPrimitive().isString() || w.getAsString().isBlank()) throw new BodyActions.Fail("bad_request");
            weapon = w.getAsString();
        }
        double[] anchor = null;
        if (request.has("anchor")) {
            var a = request.get("anchor");
            if (!a.isJsonArray() || a.getAsJsonArray().size() != 3) throw new BodyActions.Fail("bad_request");
            anchor = new double[3];
            for (int i = 0; i < 3; i++) {
                var n = a.getAsJsonArray().get(i);
                if (!n.isJsonPrimitive() || !n.getAsJsonPrimitive().isNumber() || !Double.isFinite(n.getAsDouble()))
                    throw new BodyActions.Fail("bad_request");
                anchor[i] = n.getAsDouble();
            }
        }
        return new Params(entity, integer(request, "radius", DEFAULT_RADIUS, 2, BOSS_REACH), integer(request, "floor", DEFAULT_FLOOR, 0, 19),
                integer(request, "max_ticks", DEFAULT_MAX_TICKS, 20, 2400), anchor, integer(request, "leash", DEFAULT_LEASH, 1, 32), weapon,
                neverEngage(request), uuids(request, "pack"), uuids(request, "rivals"));
    }

    /** The uuids listed under {@code key}; none when it is absent. */
    private static List<UUID> uuids(JsonObject request, String key) {
        if (!request.has(key)) return List.of();
        if (!request.get(key).isJsonArray()) throw new BodyActions.Fail("bad_request");
        var out = new java.util.ArrayList<UUID>();
        for (var e : request.getAsJsonArray(key)) {
            try { out.add(UUID.fromString(e.getAsString())); }
            catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException bad) { throw new BodyActions.Fail("bad_request"); }
        }
        return List.copyOf(out);
    }

    /**
     * The never-engaged types the order carries. Required: with no second list here, a request that left it out would
     * quietly fight a guardian, so it is refused instead.
     */
    static Set<String> neverEngage(JsonObject request) {
        if (!request.has(NEVER_ENGAGE) || !request.get(NEVER_ENGAGE).isJsonArray()) throw new BodyActions.Fail("bad_request");
        var out = new java.util.TreeSet<String>();
        for (var type : request.getAsJsonArray(NEVER_ENGAGE)) {
            if (!type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString() || type.getAsString().isBlank())
                throw new BodyActions.Fail("bad_request");
            out.add(type.getAsString());
        }
        return java.util.Collections.unmodifiableSet(out);
    }

    /** The request key the order carries the never-engaged types under. */
    static final String NEVER_ENGAGE = "never_engage";

    /**
     * Whether the request is a commanded attack that may name a player (absent: no). Python sets it only for an
     * attack job against a player; the auto-defence never does.
     */
    static boolean allowPlayer(JsonObject request) {
        if (!request.has("allow_player")) return false;
        var flag = request.get("allow_player");
        if (!flag.isJsonPrimitive() || !flag.getAsJsonPrimitive().isBoolean()) throw new BodyActions.Fail("bad_request");
        return flag.getAsBoolean();
    }

    /**
     * The creeper: kept at a distance by every style that would trade blows with it, but not never-engaged (the
     * owner's order fights it by hit-and-back), so it is the op's one type of its own and never in the carried set.
     */
    static final String CREEPER = "minecraft:creeper";

    /**
     * Types the fight engages on its own (of the neutral ones only those after the body are ever listed): the hostile set minus the creeper and what the order carries as never
     * engaged (Profiles' one set). A guardian is not picked as the next target once the current one dies.
     */
    static boolean fightable(String type, Set<String> neverEngage) {
        return (Hostiles.isHostile(type) || Hostiles.WHEN_ANGRY.contains(type)) && !avoidType(type, neverEngage);
    }

    /** Creeper or a never-engaged type: what the fight keeps off. */
    static boolean avoidType(String type, Set<String> neverEngage) {
        return CREEPER.equals(type) || neverEngage.contains(type);
    }

    /**
     * Whether a creeper or a never-engaged type is within AVOID_DISTANCE, which ends the fight. A hit-and-back fight
     * targets creepers ({@code creepersFought}), so for it only a never-engaged type ends the fight.
     */
    static boolean avoid(List<Mob> mobs, boolean creepersFought, Set<String> neverEngage) {
        for (var mob : mobs) {
            if (!avoidType(mob.type(), neverEngage) || mob.distance() > AVOID_DISTANCE) continue;
            if (creepersFought && CREEPER.equals(mob.type())) continue;
            return true;
        }
        return false;
    }

    /** End reason before acting this tick, or null to carry on. ticks counts this tick. */
    static String endReason(double health, int floor, int ticks, int maxTicks) {
        return endReason(health, floor, ticks, maxTicks, false);
    }

    /** As above; a body mid-flight (a dive or riptide launch) outlasts the clock so the strike it climbed for lands. */
    static String endReason(double health, int floor, int ticks, int maxTicks, boolean inFlight) {
        if (health <= floor) return "low_health";
        if (ticks > maxTicks && !inFlight) return "timeout";
        return null;
    }

    /** A fightable mob in view this near is pressing in: it is fought before a requested target out of reach (see {@link #pick}). */
    static final double PRESS = 3.0;
    static final double KEEP_FAR = 6.0;

    /**
     * The requested entity while present and within radius, else the nearest fightable mob in view; null when none.
     * A mob pressing in (PRESS) comes first while the requested one is out of reach: the axe in the body's face before
     * the archer across the room. Up to KEEP_FAR only one that fights hand to hand ({@link Profiles#presses}) does;
     * past it any fightable mob does.
     */
    static Mob pick(String requested, List<Mob> mobs, int radius, Set<String> neverEngage) {
        if (requested != null)
            for (var mob : mobs)
                if (mob.uuid().equals(requested) && mob.distance() <= radius) {
                    var pressing = mob.distance() > KEEP_FAR ? nearest(mobs, PRESS, neverEngage)
                            : mob.distance() > PRESS ? nearest(mobs.stream().filter(m -> Profiles.presses(m.type())).toList(), PRESS, neverEngage)
                            : null;
                    return pressing != null ? pressing : mob;
                }
        return nearest(mobs, Math.min(radius, MAX_REACH), neverEngage);
    }

    /**
     * The mobs to pick from when an evoker is the one asked for: without its vexes while their blow is a scratch
     * ({@code scratch}). Each one struck costs the draw, and the evoker sends three more.
     */
    static List<Mob> pastVexes(String requested, List<Mob> mobs, boolean scratch) {
        if (!scratch || requested == null
                || mobs.stream().noneMatch(m -> m.uuid().equals(requested) && "minecraft:evoker".equals(m.type()))) return mobs;
        return mobs.stream().filter(m -> !"minecraft:vex".equals(m.type())).toList();
    }

    private static Mob nearest(List<Mob> mobs, double radius, Set<String> neverEngage) {
        Mob best = null;
        for (var mob : mobs) {
            if (!fightable(mob.type(), neverEngage) || mob.distance() > radius || Math.abs(mob.dy()) > MAX_DY || !mob.lineOfSight()) continue;
            if (best == null || mob.distance() < best.distance()) best = mob;
        }
        return best;
    }

    /** How much nearer than the planner's own press range a foe must be, so the planner agrees when it is asked. */
    static final double PRESS_MARGIN = 0.5;

    /**
     * The foes that have closed in on a body shooting at {@code requested} from afar: mobs in sight that fight hand to
     * hand, nearer than it and within {@link Profiles#pressRange}. A ranged order has no melee plan (no crits, no
     * shield), so such a foe is the planner's to answer. None when the requested foe is gone or itself in the face.
     */
    static Set<String> pressing(String requested, List<Mob> mobs, Set<String> neverEngage) {
        Mob aim = null;
        for (Mob m : mobs) if (m.uuid().equals(requested)) aim = m;
        if (aim == null || aim.distance() <= PRESS) return Set.of();
        Set<String> out = new java.util.HashSet<>();
        for (Mob m : mobs) {
            if (m != aim && Profiles.presses(m.type()) && fightable(m.type(), neverEngage) && m.lineOfSight()
                    && Math.abs(m.dy()) <= MAX_DY && m.distance() < aim.distance()
                    && m.distance() <= Profiles.pressRange(m.type()) - PRESS_MARGIN) {
                out.add(m.uuid());
            }
        }
        return out;
    }

    /**
     * Whether, the requested foe dead, a caster the planner puts first ({@link Profiles#first}: the evoker) is in view
     * out of reach with no walker on the body. This order's weapon was chosen for the dead one, and chasing a caster by
     * hand lands next to nothing, so the fight is done and the planner picks the weapon for it.
     */
    static boolean casterLeft(List<Mob> mobs, int radius, Set<String> neverEngage) {
        boolean caster = false;
        for (Mob m : mobs) {
            if (!fightable(m.type(), neverEngage) || !m.lineOfSight() || Math.abs(m.dy()) > MAX_DY || m.distance() > radius) continue;
            if (Profiles.first(m.type())) {
                if (m.distance() <= PRESS) return false;
                caster = true;
            } else if (Profiles.presses(m.type()) && m.distance() <= Profiles.pressRange(m.type())) {
                return false;
            }
        }
        return caster;
    }

    /** Blocks off, in view, at which a foe the body has hit is still its own: about the range a mob follows from, so it is not done with the body either. */
    static final double UNFINISHED = 16;

    /**
     * The foe the body last hit, while it is in view within {@link #UNFINISHED}; null otherwise. A hit and the step back
     * after it can put the two further apart than the fight looks (on ice, 13 blocks): it goes back and finishes it.
     */
    static Mob unfinished(String struck, List<Mob> mobs, Set<String> neverEngage) {
        for (var mob : mobs)
            if (mob.uuid().equals(struck) && !neverEngage.contains(mob.type()) && mob.distance() <= UNFINISHED
                    && Math.abs(mob.dy()) <= MAX_DY && mob.lineOfSight()) return mob;
        return null;
    }

    /** Blocks past a stand-off band's far edge the fight still holds its target (a strafe, a step back). */
    static final int KEEP_MARGIN = 3;
    /** The op never scans a wider box than this: past it only the requested target is fought. */
    static final int MAX_REACH = 32;
    /** The radius bound of the request: a boss that flies is shot from where the body stands, far past the scan box. */
    static final int BOSS_REACH = 64;

    /**
     * The radius the fight looks in: the requested one, widened to the stand-off band's far edge plus KEEP_MARGIN.
     * A bow keeping 8 to 15 blocks off would otherwise back out of a radius of 12 and end the fight with the target
     * alive.
     */
    static int reach(int radius, double keepMax) {
        return radius > MAX_REACH ? radius : Math.min(MAX_REACH, Math.max(radius, (int) Math.ceil(keepMax) + KEEP_MARGIN));
    }

    /**
     * The feet y of the stance one cardinal step (dx, dz) from the stance at column (x, z), feet y, or null when it
     * cannot be walked. y is in half blocks (a slab is a stance), as the fight motor's own step reads it.
     */
    @FunctionalInterface
    interface Steps { Double next(int x, double y, int z, int dx, int dz); }

    /**
     * The feet y of a standable, safe stance in column (cx, cz) one step from {@code pose} at feet y (level, a step
     * up, a drop of up to MAX_DROP), inside the leash; null when there is none.
     */
    static Double stance(RouteGeometry geometry, RouteMotor.Pose pose, int cx, double y, int cz,
                         double[] anchor, int leash) {
        for (int offset : STEP_OFFSETS) {
            var cell = new RouteMotor.Point(cx, y + offset, cz);
            if (!withinLeash(anchor, leash, cx, cell.y(), cz)) continue;
            if (geometry.standable(cell) && geometry.safe(pose, cell, y, .6, offset > 0, MAX_DROP)) return y + offset;
        }
        return null;
    }

    /**
     * The step a body at {@code pose} takes toward (dx, dz): 0 no safe cell that way, 1 a walk, 2 a walk and a jump (a
     * step up). Checked facing the way it goes: a body backing off faces its target, not the ground it backs onto.
     */
    static int step(RouteGeometry geometry, RouteMotor.Pose pose, double dx, double dz, double[] anchor, int leash) {
        int[] dir = direction(dx, dz);
        double y = Math.rint(pose.y() * 2) / 2;
        var going = new RouteMotor.Pose(pose.x(), pose.y(), pose.z(), pose.vx(), pose.vz(), yaw(dx, dz), true, pose.food());
        Double next = stance(geometry, going, (int) Math.floor(pose.x()) + dir[0], y, (int) Math.floor(pose.z()) + dir[1], anchor, leash);
        return next == null ? 0 : next > y ? 2 : 1;
    }

    /**
     * The chase's steps over real terrain: a body standing at each cell's centre, facing the step (the safety
     * sweep samples along the pose's facing; a fixed facing checked every step as if it went south).
     */
    static Steps steps(RouteGeometry geometry, int food, double[] anchor, int leash) {
        return (x, y, z, dx, dz) -> stance(geometry,
                new RouteMotor.Pose(x + .5, y, z + .5, 0, 0, yaw(dx, dz), true, food), x + dx, y, z + dz, anchor, leash);
    }

    /** Open cells in a row along (dx, dz) from the feet, at most {@code most}. */
    static int room(double px, double py, double pz, int dx, int dz, int most, Steps steps) {
        int x = (int) Math.floor(px), z = (int) Math.floor(pz);
        double y = Math.rint(py * 2) / 2;
        for (int n = 0; n < most; n++) {
            Double next = steps.next(x, y, z, dx, dz);
            if (next == null) return n;
            x += dx; z += dz; y = next;
        }
        return most;
    }

    /**
     * Whether the straight walk from the stance at start {x, feet y, z} is open all the way to the target's column
     * (dominant axis first, as the fight steps), within `most` steps.
     */
    static boolean open(double[] start, double tx, double ty, double tz, int most, Steps steps) {
        int x = (int) start[0], z = (int) start[2], ex = (int) Math.floor(tx), ez = (int) Math.floor(tz);
        double y = start[1];
        for (int i = 0; x != ex || z != ez; i++) {
            if (i == most) return false;
            int[] dir = direction(tx - (x + .5), tz - (z + .5));
            Double next = steps.next(x, y, z, dir[0], dir[1]);
            if (next == null) return false;
            x += dir[0]; z += dir[1]; y = next;
        }
        return Math.abs(ty - y) <= 1.5;
    }

    /** Minecraft yaw (degrees) facing the step (dx, dz): 0 is +z (south), 90 is -x (west). */
    static float yaw(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    /** A chase path never leaves this square round its start (blocks each way). */
    static final int CHASE_SPAN = 16;
    /** Cells a chase search may expand. */
    static final int CHASE_NODES = 4096;
    private static final int[][] CARDINALS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * The shortest walk (breadth first, one cardinal step at a time, as the fight motor walks) from the feet cell
     * {@code start} to a cell whose centre is within {@code range} blocks across and 1.5 up or down of the target
     * (tx, ty, tz): the cells after the start, in order. Empty when the start is in range already; null when no such
     * cell is within CHASE_SPAN and maxNodes (a cliff: the caller says unreachable).
     */
    static List<double[]> chase(double[] start, double tx, double ty, double tz, double range, Steps steps,
                                int maxNodes) {
        return search(start, tx, ty, tz, range, steps, maxNodes).path();
    }

    /** A chase search: the path (as {@link #chase}) and how many cells it reached, the start included. */
    record Search(List<double[]> path, int expanded) { }

    static Search search(double[] start, double tx, double ty, double tz, double range, Steps steps, int maxNodes) {
        java.util.function.Predicate<double[]> goal = c -> Math.hypot(c[0] + .5 - tx, c[2] + .5 - tz) <= range
                && Math.abs(c[1] - ty) <= 1.5;
        if (goal.test(start)) return new Search(List.of(), 1);
        var parent = new java.util.HashMap<Long, double[]>();
        var queue = new java.util.ArrayDeque<double[]>();
        parent.put(cellKey(start), null);
        queue.add(start);
        while (!queue.isEmpty() && parent.size() <= maxNodes) {
            double[] at = queue.poll();
            for (int[] d : CARDINALS) {
                int x = (int) at[0], z = (int) at[2], nx = x + d[0], nz = z + d[1];
                if (Math.abs(nx - start[0]) > CHASE_SPAN || Math.abs(nz - start[2]) > CHASE_SPAN) continue;
                Double ny = steps.next(x, at[1], z, d[0], d[1]);
                if (ny == null) continue;
                double[] next = {nx, ny, nz};
                long key = cellKey(next);
                if (parent.containsKey(key)) continue;
                parent.put(key, at);
                if (goal.test(next)) {
                    var path = new java.util.ArrayList<double[]>();
                    for (double[] c = next; c != start; c = parent.get(cellKey(c))) path.add(c);
                    java.util.Collections.reverse(path);
                    return new Search(path, parent.size());
                }
                queue.add(next);
            }
        }
        return new Search(null, parent.size());
    }

    /** Ticks with no chase path before a target that is not coming closer is left "unreachable" (2 s). */
    static final int CHASE_GIVE_UP = 40;
    /** Blocks nearer than when the path was lost: the target is coming to the body (a zombie walking up). */
    static final double CLOSING = 1.0;

    /**
     * The fight's call on a target no chase path reaches, lost at tick {@code since} from {@code lostAt} blocks:
     * "closing" when it has come CLOSING nearer (wait on, from here), "unreachable" when CHASE_GIVE_UP ticks went by
     * without that, else null (hold still and let it come).
     */
    static String noPath(int since, double lostAt, int now, double distance) {
        if (distance <= lostAt - CLOSING) return "closing";
        return now - since >= CHASE_GIVE_UP ? "unreachable" : null;
    }

    /** A stance's key: column x and z, feet y in half blocks. */
    private static long cellKey(double[] c) {
        long x = (long) c[0] & 0x3ffffff, z = (long) c[2] & 0x3ffffff, y = Math.round(c[1] * 2) & 0xfff;
        return x << 38 | y << 26 | z;
    }

    /**
     * The fight's kills: each target that died with the body as its killer (vanilla kill credit), once, whether a
     * swing, a jab or an arrow that landed later killed it. The death itself is the count (AFTER_DEATH, routed to
     * the killer's body), never a health read: a Carpet player is back at full health when its die() returns, and a
     * creeper that blew up or a mob discarded never dies, so neither is a kill.
     */
    static final class Kills {
        private final java.util.Set<String> dead = new java.util.HashSet<>();
        private final java.util.Map<String, Integer> byType = new java.util.TreeMap<>();

        /** The target died with the body as its killer; true when this call counted it (once per target). */
        boolean died(String uuid, String type) {
            if (!dead.add(uuid)) return false;
            byType.merge(type, 1, Integer::sum);
            return true;
        }

        int count() { return dead.size(); }

        /** The kills by entity type (a trial of several kinds asks whether each kind died, not just how many). */
        java.util.Map<String, Integer> types() { return java.util.Map.copyOf(byType); }

        /** Whether this target was counted (null: no target named). */
        boolean has(String uuid) { return uuid != null && dead.contains(uuid); }
    }

    /**
     * The damage the body took in a fight, by the source that dealt it (the direct entity's type, an evoker's
     * fangs rather than the evoker, or the damage kind), read off the health each tick: a raid's losses say what
     * hurt. Health regained in between is not counted, so a fight that healed shows less than it took.
     */
    /** How a damage source is named in hurt_by / killed_by: the body's own (its splash) as {@code self:<id>}. */
    static String hurtKey(String id, boolean own) {
        if (id == null) return null;
        return own ? "self:" + id : id;
    }

    static final class Hurt {
        private final java.util.Map<String, Double> bySource = new java.util.TreeMap<>();
        private float health;
        private String last;

        Hurt(float health) { this.health = health; }

        /** This tick's health and the source of the last damage (null: unknown). */
        void seen(float now, String source) {
            double lost = dealt(health, now);
            health = now;
            if (lost <= 0) return;
            last = source == null ? "unknown" : source;
            bySource.merge(last, Math.round(lost * 10) / 10.0, Double::sum);
        }

        java.util.Map<String, Double> taken() { return java.util.Map.copyOf(bySource); }

        /** What dealt the last damage (null: none taken): for a body that died, what killed it. */
        String last() { return last; }
    }

    /** Damage the target took between two ticks: the health it lost, never negative, a kill counting what it had. */
    static double dealt(double before, double after) {
        return Math.max(0, before - Math.max(0, after));
    }

    /** Cardinal unit step (dominant axis) from the body toward the target: {sx, sz}. */
    static int[] direction(double dx, double dz) {
        return Math.abs(dx) >= Math.abs(dz) ? new int[]{dx >= 0 ? 1 : -1, 0} : new int[]{0, dz >= 0 ? 1 : -1};
    }

    /**
     * A hop up a step: the key stays held until the body's middle is over the next cell. Only the jump tick reads the
     * ground, so a body that lets go there gets up on its run-up alone, and one standing against the step comes down
     * where it was, hop after hop.
     *
     * @param alongX the step goes along x (else z)
     * @param from the cell it leaves, on that axis
     * @param forward the key: 1 facing the step, -1 backing up it
     */
    record Climb(boolean alongX, int from, int forward) {
        static Climb of(double x, double z, int[] direction, int forward) {
            boolean alongX = direction[0] != 0;
            return new Climb(alongX, (int) Math.floor(alongX ? x : z), forward);
        }

        /** Whether the body, at (x, z) in the air, still pushes. */
        boolean pushing(double x, double z) { return Math.floor(alongX ? x : z) == from; }
    }

    /** True when the cell centre is within leash of the anchor (always true without an anchor). */
    static boolean withinLeash(double[] anchor, int leash, int cellX, double cellY, int cellZ) {
        if (anchor == null) return true;
        double dx = cellX + .5 - anchor[0], dy = cellY - anchor[1], dz = cellZ + .5 - anchor[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz) <= leash;
    }

    /**
     * How a carried item ranks as the weapon of a plain fight: swords, then axes, by durability (ponytail: a proxy for
     * tier), then a mace, which on the ground is slow but beats fists; 0 for anything else.
     */
    static int weaponScore(boolean sword, boolean axe, boolean mace, int durability) {
        return sword ? 100_000 + durability : axe ? durability + 1 : mace ? 1 : 0;
    }

    /** The weapon to hold: the requested item while carried, else the best one; null means an empty hand. */
    static String desiredWeapon(String requested, boolean requestedCarried, String best) {
        return requested != null && requestedCarried ? requested : best;
    }

    static boolean needsReselect(String held, String desired) { return !Objects.equals(held, desired); }
}
