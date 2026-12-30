package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import java.util.Comparator;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.shapes.Shapes;

/**
 * The mace blow at the end of a lift the body flew itself (a Riptide rise or an elytra dive): the body falls with the mace
 * out, drifts at the target, swings on the last tick in reach ({@link SmashLogic}), and, when no blow landed and the drop would
 * hurt, pours a water bucket on the ground ({@link Cushion}). The fight's own smash does the same from a wind-charge launch.
 */
final class AirStrike {
    private final LivingEntity target;
    private double lineX, lineZ;
    private boolean struck, poured;
    private double dealt, fell;
    private int forward, sinceBlow;
    private final StringBuilder trace = new StringBuilder();

    private AirStrike(LivingEntity target, double lineX, double lineZ) {
        this.target = target; this.lineX = lineX; this.lineZ = lineZ;
    }

    /** The mob a request names ("mob": an entity id) nearest to (x, z), or null when it names none; fails when none is there. */
    static AirStrike of(ServerPlayer player, JsonObject request, double x, double z) {
        if (!request.has("mob")) return null;
        var id = request.get("mob").getAsString();
        var found = player.level().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(80), e ->
                e != player && e.isAlive() && net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals(id))
                .stream().min(Comparator.comparingDouble(e -> Math.hypot(e.getX() - x, e.getZ() - z)));
        if (found.isEmpty()) throw new BodyActions.Fail("no_mob");
        return new AirStrike(found.get(), 0, 1);
    }

    /** The blow on a mob the fight already holds: the same fall, aimed at it. */
    static AirStrike on(LivingEntity target, double lineX, double lineZ) {
        return new AirStrike(target, lineX, lineZ);
    }

    boolean struck() { return struck; }
    double dealt() { return dealt; }
    double fell() { return fell; }
    boolean poured() { return poured; }
    int forward() { return forward; }
    LivingEntity target() { return target; }

    /** What the blow did, for the op's result. */
    void report(java.util.Map<String, Object> out) {
        out.put("struck", struck);
        out.put("dealt", Math.round(dealt * 10) / 10.0);
        out.put("fell", Math.round(fell * 10) / 10.0);
        out.put("poured", poured);
        out.put("mob_alive", target.isAlive());
        out.put("strike_trace", trace.toString());
    }

    /** One tick of the fall; true once the body stands again, or its blow is struck and no second one can follow. */
    boolean step(ServerPlayer player) {
        if (!DiveTask.MACE.equals(BodyEntity.heldId(player)) && !poured) BodyBuild.selectItem(player, DiveTask.MACE);
        if (poured && player.isInWater()) { forward = 0; return true; }
        var view = view(player);
        var act = SmashLogic.decide(view, SmashLogic.immune(struck, ++sinceBlow));
        if (trace.length() < 3000) trace.append(String.format("c%.1f g%.1f l%.1f vy%.2f f%.1f y%.1f %s%s; ", view.clear(), view.gap(), view.lateral(), view.vy(), view.fall(), view.feet(),
                act.move().name().charAt(0), act.strike() ? "!" : ""));
        if (act.wield() == SmashLogic.Wield.MELEE) { forward = 0; return true; }
        player.setSprinting(false);
        var eye = player.getEyePosition();
        var at = target.getBoundingBox().getCenter();
        BodyBuild.aim(player, FightLogic.yaw(lineX, lineZ), PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
        forward = act.move() == SmashLogic.Move.DRIFT ? 1 : 0;
        if (act.strike() && player.isWithinEntityInteractionRange(target, 0)) {
            float before = target.getHealth();
            if (!struck) fell = player.fallDistance;
            BodyEntity.strike(player, target);
            dealt += FightLogic.dealt(before, target.getHealth());
            struck = true;
            sinceBlow = 0;
        }
        pour(player, view);
        return false;
    }

    /** The water bucket on the ground below, when no blow landed and the whole drop would take the body under the floor. */
    private void pour(ServerPlayer player, SmashLogic.View view) {
        if (poured) return;
        boolean bucket = BodyEntity.carried(player, Cushion.BUCKET) != null;
        boolean deadly = FightLogic.unsurvivable(Cushion.unsurvivableFall(player.fallDistance, view.clear()), LiveSense.fallBody(player));
        if (!Cushion.place(struck, SmashLogic.coming(view), bucket, view.vy(), view.clear(), deadly)) return;
        BodyBuild.selectItem(player, Cushion.BUCKET);
        BodyBuild.aim(player, player.getYRot(), 90f);
        if (player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction()) poured = true;
    }

    private SmashLogic.View view(ServerPlayer player) {
        double dx = target.getX() - player.getX(), dz = target.getZ() - player.getZ(), flat = Math.hypot(dx, dz);
        if (flat > 1e-6) { lineX = dx / flat; lineZ = dz / flat; }
        double gap = dx * lineX + dz * lineZ, lateral = -dx * lineZ + dz * lineX;
        boolean chasing = target instanceof net.minecraft.world.entity.Mob mob && mob.getTarget() == player;
        boolean archer = target instanceof net.minecraft.world.entity.monster.RangedAttackMob
                && target.getMainHandItem().getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem;
        double intent = CritForecast.intent(chasing, archer, gap, 0, target.getAttributeValue(Attributes.MOVEMENT_SPEED));
        var motion = player.getDeltaMovement();
        return new SmashLogic.View(player.onGround(), player.getY() - target.getY(), clearance(player), player.fallDistance, motion.y, gap,
                target.getBbWidth() / 2, lateral, 0, intent, intent, target.onGround(),
                motion.x * lineX + motion.z * lineZ, target.getBbHeight(), player.entityInteractionRange(), 0);
    }

    private static double clearance(ServerPlayer player) {
        var box = player.getBoundingBox();
        var under = player.level().getBlockCollisions(player, box.expandTowards(0, -SmashLogic.LOOK_DOWN, 0));
        double solid = -Shapes.collide(Direction.Axis.Y, box, under, -SmashLogic.LOOK_DOWN);
        return SmashLogic.clearance(solid, d -> player.level().containsAnyLiquid(box.move(0, -d, 0)));
    }
}
