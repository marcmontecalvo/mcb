package com.vulpine.mcb.body;

import com.vulpine.mcb.body.WindPush.Fate;
import com.vulpine.mcb.body.WindPush.Foe;
import com.vulpine.mcb.body.WindPush.Shot;
import com.vulpine.mcb.body.WindPush.Vec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The body's wind-charge pushes in one fight or escape (rules and numbers in {@link WindPush}): it looks for a foe worth a
 * charge, throws, and follows what the push did for the result. A lit creeper gets one when the body has no way to run out
 * of its blast; any other foe when the push surely ends it in the void, lava or a deep drop.
 */
final class WindPusher {
    /** Rows kept in the {@code push_log}. */
    private static final int LOG = 8;
    /** Blocks to a foe worth a charge for a hazard: the throw scatters, and past this it often bursts beside it. */
    private static final double THROW = 4.5;
    /** Blocks a tick the body runs from a blast, sprint-jumping and walking. */
    private static final double RUN = .28, WALK = .216;
    /** Blocks round a burst in which it works doors, gates and buttons: a hazard push is not worth opening one. */
    private static final int WORKS = 2;
    /** Ticks of its damage cooldown above which a hurt foe takes no knock from another blow. */
    private static final int SORE = 10;
    /** Blocks from another player at which a foe is still that player's trouble. */
    private static final double NEAR = 4;

    private record Watched(LivingEntity foe, WindPush.Flight flight) {}

    private final Function<ServerPlayer, RouteGeometry.Reader> reader;
    private final List<Watched> pushed = new ArrayList<>();
    private int pushes;

    WindPusher(Function<ServerPlayer, RouteGeometry.Reader> reader) { this.reader = reader; }

    /** Follows the foes pushed so far; every tick of the task. */
    void watch(ServerPlayer player, int tick) {
        for (var w : pushed) {
            if (w.flight.over(tick)) continue;
            if (!w.foe.isAlive() || w.foe.isRemoved()) w.flight.gone(tick);
            else w.flight.seen(tick, w.foe.getX(), w.foe.getY(), w.foe.getZ(), gap(player, w.foe), w.foe.onGround());
        }
    }

    /**
     * Throws a charge at the first of {@code foes} worth one; true when it went, and the body then looks at that foe with
     * the charge in hand for the rest of the tick.
     *
     * @param hazards which foes may be knocked into the void, lava or a drop: where nothing lies to be picked up
     */
    boolean push(ServerPlayer player, int tick, List<? extends LivingEntity> foes, Predicate<LivingEntity> hazards) {
        var charge = BodyEntity.carried(player, WindLogic.CHARGE);
        if (charge == null || player.getCooldowns().isOnCooldown(charge)) return false;
        for (var living : foes) {
            boolean lit = living instanceof Creeper c && CombatLogic.lit(c.getSwellDir(), c.getSwelling(0));
            if (!lit && (!hazards.test(living) || !throwable(living) || gap(player, living) > THROW)) continue;
            if (!player.hasLineOfSight(living)) continue;
            var foe = foe(living);
            var shot = WindPush.aim(vec(player.getEyePosition()), known(player), foe);
            if (shot == null || !clear(player, living, shot)) continue;
            int fuse = living instanceof Creeper c && lit ? WindPush.fuse((int) Math.round(c.getSwelling(1) * (WindPush.FUSE - 2))) : -1;
            String why;
            if (lit) {
                if (shot.ticks() >= fuse || outruns(player, (Creeper) living, fuse)) continue;
                why = "blast";
            } else {
                var fate = WindPush.fate(shot, foe, world(living));
                if (!hurts(living, fate) || works(player, shot)) continue;
                why = fate.why();
            }
            var sent = WindPush.sent(shot, foe, world(living), 1);
            if (!safe(player, living, foe, shot, sent)) continue;
            if (!thrown(player, shot)) return false;
            pushes++;
            if (pushed.size() < LOG)
                pushed.add(new Watched(living, new WindPush.Flight(tick, BodyEntity.typeId(living), why, gap(player, living), fuse,
                        sent.flew(), living.getX(), living.getY(), living.getZ())));
            return true;
        }
        return false;
    }

    /** Writes the tally into an op's result; nothing when nothing was pushed. */
    void report(Map<String, Object> out) {
        if (pushes == 0) return;
        out.put("pushes", pushes);
        out.put("push_log", pushed.stream().map(w -> w.flight.row()).toList());
    }

    /** Takes the charge, looks and throws, all in this tick; an item in use (a draw, a raised shield) is let go first. */
    private static boolean thrown(ServerPlayer player, Shot shot) {
        if (player.isUsingItem()) player.stopUsingItem();
        BodyBuild.selectItem(player, WindLogic.CHARGE);
        BodyBuild.aim(player, shot.yaw(), shot.pitch());
        return player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction();
    }

    /** A foe a burst moves the way it is reckoned: afoot on the ground, not one that teleports off, turns the charge back or sits fast. */
    private static boolean throwable(LivingEntity foe) {
        if (!foe.onGround() || foe.isNoGravity() || foe.isPassenger() || foe.isVehicle()) return false;
        if (foe instanceof Player p && (p.isCreative() || p.isSpectator())) return false;
        String type = BodyEntity.typeId(foe);
        return !type.equals("minecraft:enderman") && !type.equals("minecraft:shulker")
                && !foe.getType().builtInRegistryHolder().is(EntityTypeTags.DEFLECTS_PROJECTILES);
    }

    /** Whether a fate harms this foe: a blaze bathes in lava, a golem shrugs off a fall. */
    private static boolean hurts(LivingEntity foe, Fate fate) {
        return switch (fate) {
            case NONE -> false;
            case VOID -> true;
            case LAVA -> !foe.fireImmune();
            case DROP -> !foe.getType().builtInRegistryHolder().is(EntityTypeTags.FALL_DAMAGE_IMMUNE);
        };
    }

    /** Whether the body gets out of the blast on foot before the fuse runs down. */
    private boolean outruns(ServerPlayer player, Creeper creeper, int fuse) {
        var pose = BodyEntity.pose(player);
        return EscapeTask.outruns(new RouteGeometry(reader.apply(player)), pose, creeper.getX(), creeper.getZ(),
                WindPush.clear(creeper.isPowered()), fuse * (EscapeLogic.sprint(pose.food()) ? RUN : WALK));
    }

    /** Nothing in the charge's way: no block, and no one else for it to burst on. */
    private static boolean clear(ServerPlayer player, LivingEntity foe, Shot shot) {
        Vec3 eye = player.getEyePosition(), burst = new Vec3(shot.burst().x(), shot.burst().y(), shot.burst().z());
        if (player.level().clip(new ClipContext(eye, burst, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getType()
                != HitResult.Type.MISS) return false;
        for (var other : player.level().getEntities(player, new AABB(eye, burst).inflate(1)))
            if (other != foe && other.isPickable() && other.getBoundingBox().inflate(.3).clip(eye, burst).isPresent()) return false;
        return true;
    }

    /**
     * Whether the burst harms no one it should not: the body and any bystander in its reach keep safe ground under them,
     * and the foe is not sent to another player.
     */
    private static boolean safe(ServerPlayer player, LivingEntity living, Foe foe, Shot shot, WindPush.Landing sent) {
        var burst = shot.burst();
        if (!stands(player, burst)) return false;
        var knock = WindPush.struck(shot, foe, 1);
        double flat = Math.hypot(knock.x(), knock.z());
        double flew = flat == 0 ? 0 : sent.flew() / flat;
        double x = shot.at().x() + knock.x() * flew, z = shot.at().z() + knock.z() * flew;
        for (var other : player.level().getEntitiesOfClass(LivingEntity.class, living.getBoundingBox().inflate(16))) {
            if (other == player || other == living || !other.isAlive() || other.isSpectator()
                    || com.vulpine.mcb.core.body.Hostiles.isHostile(BodyEntity.typeId(other))) continue;
            if (!stands(other, burst)) return false;
            if (!(other instanceof Player)) continue;
            double to = Math.hypot(other.getX() - x, other.getZ() - z);
            double reach = living instanceof Creeper c ? WindPush.clear(c.isPowered()) : NEAR;
            if (to < reach && to < Math.hypot(other.getX() - living.getX(), other.getZ() - living.getZ())) return false;
        }
        return true;
    }

    private static boolean stands(LivingEntity who, Vec burst) {
        return WindPush.stands(burst, who.getX(), who.getY(), who.getZ(), who.getEyeHeight(), vec(who.getDeltaMovement()), world(who));
    }

    /** Whether the burst would work a door, a gate, a button or a lever. */
    private static boolean works(ServerPlayer player, Shot shot) {
        var at = BlockPos.containing(shot.burst().x(), shot.burst().y(), shot.burst().z());
        for (var pos : BlockPos.betweenClosed(at.offset(-WORKS, -WORKS, -WORKS), at.offset(WORKS, WORKS, WORKS))) {
            var state = player.level().getBlockState(pos);
            if (state.is(BlockTags.DOORS) || state.is(BlockTags.TRAPDOORS) || state.is(BlockTags.FENCE_GATES)
                    || state.is(BlockTags.BUTTONS) || state.is(Blocks.LEVER)) return true;
        }
        return false;
    }

    private static Foe foe(LivingEntity e) {
        double vx = e.getX() - e.xo, vz = e.getZ() - e.zo;
        if (e instanceof Player) { vx = e.getKnownMovement().x; vz = e.getKnownMovement().z; }
        return new Foe(e.getX(), e.getY(), e.getZ(), vx, vz, e.getBbWidth() / 2, e.getBbHeight(), e.getEyeHeight(),
                share(e, Attributes.EXPLOSION_KNOCKBACK_RESISTANCE), share(e, Attributes.KNOCKBACK_RESISTANCE),
                e.damageCooldownTime <= SORE && !e.isBlocking(), e.onGround() ? null : e.getY() - e.yo);
    }

    private static double share(LivingEntity e, Holder<Attribute> resistance) {
        return e.getAttributes().hasAttribute(resistance) ? e.getAttributeValue(resistance) : 0;
    }

    /** The ground as this one's own box meets it. */
    private static WindPush.World world(LivingEntity e) {
        var level = e.level();
        var box = e.getBoundingBox();
        double x0 = e.getX(), y0 = e.getY(), z0 = e.getZ();
        return new WindPush.World() {
            @Override public boolean free(double x, double y, double z) { return level.noCollision(e, box.move(x - x0, y - y0, z - z0)); }

            @Override public boolean lava(double x, double y, double z) {
                var at = box.move(x - x0, y - y0, z - z0);
                for (var pos : BlockPos.betweenClosed(BlockPos.containing(at.minX, at.minY, at.minZ), BlockPos.containing(at.maxX, at.maxY, at.maxZ))) {
                    var fluid = level.getFluidState(pos);
                    if (fluid.is(FluidTags.LAVA) && pos.getY() + fluid.getHeight(level, pos) > at.minY) return true;
                }
                return false;
            }

            @Override public double bottom() { return level.getMinY(); }
        };
    }

    /** The body's motion as the game adds it to what it throws: its last move, the rise only in the air. */
    private static Vec known(ServerPlayer player) {
        var motion = player.getKnownMovement();
        return new Vec(motion.x, player.onGround() ? 0 : motion.y, motion.z);
    }

    private static Vec vec(Vec3 v) { return new Vec(v.x, v.y, v.z); }

    private static double gap(ServerPlayer player, LivingEntity foe) {
        return Math.hypot(foe.getX() - player.getX(), foe.getZ() - player.getZ());
    }
}
