package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Hostiles;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * The escape op: sprint-jump away from every hostile within the radius, new spawns
 * included, until none is within ``clear``; a creeper about to blow that it cannot run from it pushes off with a wind
 * charge (WindPusher). Unlike a walk away (a route to one spot), it
 * steers each tick: the safe heading with the least hostile pressure (EscapeLogic).
 * Ends done ("clear" or "timeout" in the result), or fails "cornered" when no heading is
 * safe for CORNERED_TICKS or the body gets nowhere (EscapeLogic.Headway). Docs: docs/COMBAT.md, "Escaping".
 */
final class EscapeTask implements BodyEntity.Task {
    /** A jump clears about 1.25 blocks above the 1.8-block body. */
    private static final double JUMP_ROOM = 1.3;
    private static final String PEARL = "minecraft:ender_pearl";
    /** The pearl of an escape is thrown once. */
    private boolean pearled;

    private final long sequence;
    private final EscapeLogic.Params params;
    private final Function<ServerPlayer, RouteGeometry.Reader> reader;
    private final double startX, startZ;
    private int ticks, clearTicks, corneredTicks, jumps, heading = -1;
    private final EscapeLogic.Headway headway = new EscapeLogic.Headway();
    private double nearest = Double.POSITIVE_INFINITY;
    private String end = "clear";
    /** Set by step for controls. */
    private boolean forward, jump, sprint;
    /** The body's feet a tick ago (BodyEntity.tellMove). */
    private Vec3 lastPos;
    /** The mobs knocked off with wind charges. */
    private final WindPusher pusher;
    /** The glide lift-off while it runs, the one that ended (for the result), and why a lift did not start or gave up. */
    private GlideBoostTask lift, lifted;
    private String liftWhy;

    private EscapeTask(long sequence, EscapeLogic.Params params, Function<ServerPlayer, RouteGeometry.Reader> reader,
                       double x, double z) {
        this.sequence = sequence; this.params = params; this.reader = reader; this.startX = x; this.startZ = z;
        this.pusher = new WindPusher(reader);
    }

    static EscapeTask start(ServerPlayer player, JsonObject request, long sequence,
                            Function<ServerPlayer, RouteGeometry.Reader> reader) {
        var task = new EscapeTask(sequence, EscapeLogic.parse(request), reader, player.getX(), player.getZ());
        if (task.params.glide()) task.liftOff(player);
        return task;
    }

    /**
     * The glide escape: lift off on wind charges thrown low behind the body (GlideBoostTask), heading away from the
     * nearest hostile. A body without wings or charges just runs (the choice only asks when it holds both), and a
     * lift that gives up (too low, a roof) hands over to the run on the ground.
     */
    private void liftOff(ServerPlayer player) {
        LivingEntity nearestFoe = null;
        for (Entity e : player.level().getEntities(player, player.getBoundingBox().inflate(params.radius(), FightLogic.MAX_DY, params.radius()))) {
            if (!(e instanceof LivingEntity living) || !living.isAlive() || !Hostiles.isHostile(BodyEntity.typeId(e))) continue;
            if (nearestFoe == null || player.distanceToSqr(e) < player.distanceToSqr(nearestFoe)) nearestFoe = living;
        }
        var lifting = new JsonObject();
        if (nearestFoe != null) lifting.addProperty("yaw", FightLogic.yaw(player.getX() - nearestFoe.getX(), player.getZ() - nearestFoe.getZ()));
        try {
            lift = GlideBoostTask.start(player, lifting, sequence);
        } catch (BodyActions.Fail fail) {
            liftWhy = fail.getMessage();
        }
    }

    @Override public String name() { return "escape"; }
    @Override public long requestSequence() { return sequence; }

    @Override public String step(ServerPlayer player) {
        if (lift != null) {
            ticks++;
            String over = lift.step(player);
            if (over == null) return null;
            if (!"done".equals(over)) liftWhy = over;
            lifted = lift;
            lift = null;
            return null;
        }
        ticks++;
        jump = false;
        lastPos = BodyEntity.tellMove(player, lastPos);
        var mobs = new ArrayList<double[]>();
        var foes = new ArrayList<LivingEntity>();
        nearest = Double.POSITIVE_INFINITY;
        var box = player.getBoundingBox().inflate(params.radius(), FightLogic.MAX_DY, params.radius());
        for (Entity e : player.level().getEntities(player, box)) {
            if (!(e instanceof LivingEntity living) || !living.isAlive()) continue;
            if (!Hostiles.isHostile(BodyEntity.typeId(e))) continue;
            double d = Math.sqrt(player.distanceToSqr(e));
            if (d > params.radius()) continue;
            mobs.add(new double[] {e.getX(), e.getZ()});
            foes.add(living);
            nearest = Math.min(nearest, d);
        }
        clearTicks = nearest > params.clear() ? clearTicks + 1 : 0;
        boolean stalled = headway.stalled(player.getX(), player.getZ(), ticks);
        String over = EscapeLogic.end(ticks, params.maxTicks(), clearTicks, stalled ? EscapeLogic.CORNERED_TICKS : corneredTicks);
        if (over != null) {
            forward = false;
            if (over.equals("cornered")) return over;
            end = over;
            return "done";
        }
        if (params.pearl() && !pearled && footing(player) && throwPearl(player, foes)) { pearled = true; forward = false; return null; }
        pusher.watch(player, ticks);
        if (pusher.push(player, ticks, foes, foe -> true)) { forward = false; return null; }
        if (!footing(player)) {  // mid-jump: hold the heading taken off on
            forward = heading >= 0;
            if (forward) BodyBuild.aim(player, FightLogic.yaw(EscapeLogic.DX[heading], EscapeLogic.DZ[heading]), 0);
            return null;
        }

        var steer = steer(player, new RouteGeometry(reader.apply(player)), mobs, heading);
        heading = steer.heading();
        if (heading < 0) { corneredTicks++; forward = false; sprint = false; return null; }
        corneredTicks = 0;
        forward = true;
        sprint = steer.sprint();
        jump = steer.jump();
        if (jump) jumps++;
        return null;
    }

    /** After the pearl is thrown the landing is a teleport: the settling that follows is its own arrival, not a lost body. */
    @Override public boolean teleports() { return pearled; }

    private static boolean footing(ServerPlayer player) {
        return EscapeLogic.footing(player.onGround(), player.isInWater(), player.isInPowderSnow, player.onClimbable());
    }

    /**
     * Throws a held ender pearl away from the nearest foe once it is close ({@link PearlThrow}): select it, turn the
     * look to the farthest throw, use it. The pearl lands the body well ahead of a chaser that keeps up; the run
     * goes on from there.
     */
    private boolean throwPearl(ServerPlayer player, java.util.List<LivingEntity> foes) {
        var pearl = BodyEntity.carried(player, PEARL);
        if (pearl == null || foes.isEmpty()) return false;
        LivingEntity nearestFoe = null;
        for (var foe : foes) if (nearestFoe == null || player.distanceToSqr(foe) < player.distanceToSqr(nearestFoe)) nearestFoe = foe;
        if (!PearlThrow.due(nearest, pearl.getCount(), player.getCooldowns().isOnCooldown(pearl))) return false;
        var shot = PearlThrow.aim(player.getX(), player.getZ(), nearestFoe.getX(), nearestFoe.getZ());
        if (shot == null) return false;
        // The open-ground aim is blind to terrain: a pearl that strikes a wall lands the body inside it. Fly the
        // throw against the real blocks and take a look that comes down on safe ground ahead of every foe.
        var landing = PearlLanding.choose(player, foes, shot.yaw(), com.vulpine.mcb.core.combat.Pearls.MIN_GAIN);
        if (landing == null) return false;
        shot = new PearlThrow.Shot(landing.yaw(), landing.pitch());
        if (player.isUsingItem()) player.stopUsingItem();
        BodyBuild.selectItem(player, PEARL);
        BodyBuild.aim(player, shot.yaw(), shot.pitch());
        return player.gameMode.useItem(player, player.level(), player.getMainHandItem(),
                net.minecraft.world.InteractionHand.MAIN_HAND).consumesAction();
    }

    /** One steering decision; heading -1 when no heading is safe (cornered). */
    record Steer(int heading, boolean sprint, boolean jump) {}

    /**
     * Turns a grounded body to the safe heading with the least pressure from {@code mobs} ({x, z} each;
     * EscapeLogic.heading, keeping {@code current} on a tie) and says whether to sprint and jump: a step
     * up always jumps, a sprint jumps over level ground with headroom where it comes down safely (SafeHop). Shared by
     * escape and the fight's flee from a swelling creeper.
     */
    static Steer steer(ServerPlayer player, RouteGeometry geometry, java.util.List<double[]> mobs, int current) {
        return turn(player, look(player, geometry, mobs, current));
    }

    /** Turns the body to a steer taken with {@link #look}. */
    static Steer turn(ServerPlayer player, Steer steer) {
        if (steer.heading() >= 0)
            BodyBuild.aim(player, FightLogic.yaw(EscapeLogic.DX[steer.heading()], EscapeLogic.DZ[steer.heading()]), 0);
        return steer;
    }

    /** The steer a grounded body would take, without turning to it. */
    static Steer look(ServerPlayer player, RouteGeometry geometry, java.util.List<double[]> mobs, int current) {
        return look(BodyEntity.pose(player), geometry, mobs, current);
    }

    static Steer look(RouteMotor.Pose pose, RouteGeometry geometry, java.util.List<double[]> mobs, int current) {
        return look(pose, geometry, safe -> EscapeLogic.heading(pose.x(), pose.z(), mobs, safe, current));
    }

    /** The steer out of damaging clouds: the shortest safe way ({@link CloudLogic#wayOut}). */
    static Steer out(ServerPlayer player, RouteGeometry geometry, java.util.List<CloudLogic.Cloud> clouds, int current) {
        return look(BodyEntity.pose(player), geometry,
                safe -> CloudLogic.wayOut(player.getX(), player.getZ(), clouds, safe, current));
    }

    /** The steer along the heading {@code choose} picks from the safe ones (-1: none). */
    static Steer look(RouteMotor.Pose pose, RouteGeometry geometry, java.util.function.ToIntFunction<boolean[]> choose) {
        int bx = (int) Math.floor(pose.x()), bz = (int) Math.floor(pose.z());
        double y = Math.rint(pose.y() * 2) / 2;
        boolean sprint = EscapeLogic.sprint(pose.food());
        boolean[] safe = new boolean[8], fast = new boolean[8];  // fast: a sprint jump that way comes down safely
        int[] rise = new int[8];
        for (int h = 0; h < 8; h++) {
            Integer offset = nextCell(geometry, pose, bx, bz, y, h);
            safe[h] = offset != null;
            if (offset == null) continue;
            rise[h] = offset;
            var hops = SafeHop.hops(geometry, pose, EscapeLogic.DX[h], EscapeLogic.DZ[h], true, false);
            fast[h] = sprint && hops.contains(CritForecast.Hop.SPRINT);
            // a step up needs a jump at some pace
            if (offset > 0) safe[h] = fast[h] || hops.contains(CritForecast.Hop.WALK);
        }
        int heading = choose.applyAsInt(safe);
        if (heading < 0) return new Steer(-1, false, false);
        if (rise[heading] > 0) return new Steer(heading, fast[heading], true);
        // a sprint jump gains only over level ground with headroom, a cell and more ahead
        int dx = EscapeLogic.DX[heading], dz = EscapeLogic.DZ[heading];
        boolean room = headroom(geometry, pose.x(), pose.z(), y) && headroom(geometry, bx + dx + .5, bz + dz + .5, y);
        boolean level = rise[heading] == 0
                && geometry.standable(new RouteMotor.Point(bx + 2 * dx, y, bz + 2 * dz));
        return new Steer(heading, sprint, fast[heading] && EscapeLogic.jump(true, sprint, room, level));
    }

    /** Whether a jump from feet height y at (x, z) clears what is overhead. */
    static boolean headroom(RouteGeometry geometry, double x, double z, double y) {
        return geometry.clear(x, z, y + 1.8, y + 1.8 + JUMP_ROOM);
    }

    /**
     * The feet offset of the safe cell one step along {@code heading} from column (bx, bz) (level first, a step up,
     * then drops), or null. Checked facing that heading, as the body will run it.
     */
    static Integer nextCell(RouteGeometry geometry, RouteMotor.Pose pose, int bx, int bz, double y, int heading) {
        int dx = EscapeLogic.DX[heading], dz = EscapeLogic.DZ[heading], cx = bx + dx, cz = bz + dz;
        boolean diagonal = dx != 0 && dz != 0;
        pose = new RouteMotor.Pose(pose.x(), pose.y(), pose.z(), pose.vx(), pose.vz(), FightLogic.yaw(dx, dz),
                pose.grounded(), pose.food(), pose.inWater());
        for (int offset : FightLogic.STEP_OFFSETS) {
            var cell = new RouteMotor.Point(cx, y + offset, cz);
            if (!geometry.standable(cell)) continue;
            boolean ok = diagonal
                    ? offset == 0 && geometry.safeDiagonal(pose, cell, y, .6, false, FightLogic.MAX_DROP)
                    : geometry.safe(pose, cell, y, .6, offset > 0, FightLogic.MAX_DROP);
            if (ok) return offset;
        }
        return null;
    }

    /**
     * Whether the body gets {@code safe} blocks off a foe at (fx, fz) within {@code run} blocks of running over cells it
     * can step on, from the ground under it when it is in a hop.
     */
    static boolean outruns(RouteGeometry geometry, RouteMotor.Pose pose, double fx, double fz, double safe, double run) {
        double under = geometry.footing(pose.x(), pose.z(), pose.y(), pose.y() - FightLogic.MAX_DROP).floor();
        double feet = Math.rint((Double.isNaN(under) ? pose.y() : under) * 2) / 2;
        int bx = (int) Math.floor(pose.x()), bz = (int) Math.floor(pose.z());
        var from = new RouteMotor.Pose(pose.x(), feet, pose.z(), pose.vx(), pose.vz(), pose.yaw(), true, pose.food());
        return WindPush.outruns(pose.x(), feet, pose.z(), fx, fz, safe, run, (x, z, y, heading) -> {
            // each further step is checked from the cell it is taken from, not from where the body stands now
            var at = x == bx && z == bz ? from
                    : new RouteMotor.Pose(x + .5, y, z + .5, 0, 0, pose.yaw(), true, pose.food());
            return nextCell(geometry, at, x, z, y, heading);
        });
    }

    @Override public BodyRuntime.Controls controls(ServerPlayer player, int tick) {
        if (lift != null) return lift.controls(player, tick);
        if (!forward && !jump) return null;
        return new BodyRuntime.Controls("native-escape", tick, tick, tick + 2, 2, forward ? 1 : 0, 0, 0, 0, jump,
                false, sprint && forward, false, false, false, false, player.getInventory().getSelectedSlot());
    }

    @Override public Map<String, Object> result(ServerPlayer player) {
        var out = new LinkedHashMap<String, Object>();
        out.put("end", end);
        out.put("ticks", ticks);
        out.put("jumps", jumps);
        out.put("distance", Math.hypot(player.getX() - startX, player.getZ() - startZ));
        out.put("nearest", Double.isFinite(nearest) ? nearest : null);
        out.put("health", player.getHealth());
        if (params.pearl()) out.put("pearled", pearled);
        if (params.glide()) {
            out.put("glided", lifted != null && liftWhy == null);
            if (liftWhy != null) out.put("glide_why", liftWhy);
            if (lifted != null) out.put("glide", lifted.result(player));
        }
        pusher.report(out);
        return out;
    }

    @Override public Map<String, Object> failure(ServerPlayer player) {
        var out = result(player);
        out.remove("end");
        return out;
    }
}
