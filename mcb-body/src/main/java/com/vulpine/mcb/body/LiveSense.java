package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.body.Breath;
import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.nav.BodySense;
import com.vulpine.mcb.core.nav.Condition;
import com.vulpine.mcb.core.nav.Frost;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import java.util.List;
import java.util.function.Function;

/**
 * nav's {@link BodySense} and {@link EntityView} over one live body: what the navigator reads of the player each
 * tick (pose, velocity and water state, inventory) and the living things around it. A body whose player is gone
 * reads still at its last pose with nothing around; the host stops its walk (body_not_ready) the same tick.
 */
final class LiveSense implements BodySense, EntityView {
    private final BodyRuntime runtime;
    /** Which body a player is (null for a real player): nav tells bodies it can ask to move from players it must not. */
    private final Function<ServerPlayer, String> bodyIdOf;
    private Pose lastPose = new Pose(0, 0, 0, 0, 0, false);

    LiveSense(BodyRuntime runtime, Function<ServerPlayer, String> bodyIdOf) {
        this.runtime = runtime;
        this.bodyIdOf = bodyIdOf;
    }

    @Override
    public Pose pose() {
        var p = runtime.player();
        if (p != null) lastPose = new Pose(p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot(), p.onGround());
        return lastPose;
    }

    @Override
    public Condition condition() {
        var p = runtime.player();
        if (p == null) return Condition.STILL;
        var v = p.getDeltaMovement();
        return new Condition(v.x, v.z, p.isInWater(), p.isUnderWater(), p.getAirSupply(), p.getMaxAirSupply(),
                LiveBody.vitals(p), fallBody(p), breathBody(p)).withFrost(frost(p));
    }

    /** Freeze ticks and leather as the game counts them: boots stand on powder snow, any leather piece stops the freezing. */
    static Frost frost(ServerPlayer p) {
        boolean boots = p.getItemBySlot(EquipmentSlot.FEET).is(Items.LEATHER_BOOTS);
        return new Frost(p.getTicksFrozen(), boots, boots || !p.canFreeze(), p.isInPowderSnow);
    }

    /** Underwater oxygen state read from live air, OXYGEN_BONUS attribute, and breathing effects. */
    static Breath.Body breathBody(ServerPlayer p) {
        var oxygenBonus = p.getAttribute(Attributes.OXYGEN_BONUS);
        return Breath.Body.from(p.getAirSupply(), p.getMaxAirSupply(),
                oxygenBonus != null ? oxygenBonus.getValue() : 0.0, LiveBody.vitals(p));
    }

    /**
     * What decides a fall's cost, read from the live player so the planner and the motors price drops exactly as the
     * game will: the same attribute values, the fall-damage enchantment protection over the worn armour (the game's own
     * EnchantmentHelper query against the fall damage source), and the resistance / slow-falling effects.
     */
    static FallDamage.Body fallBody(ServerPlayer p) {
        var resistance = p.getEffect(MobEffects.RESISTANCE);
        int protection = p.level() instanceof ServerLevel level
                ? (int) EnchantmentHelper.getDamageProtection(level, p, level.damageSources().fall()) : 0;
        return new FallDamage.Body(p.getHealth(), p.getAbsorptionAmount(),
                p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE), p.getAttributeValue(Attributes.FALL_DAMAGE_MULTIPLIER),
                protection, resistance == null ? 0 : resistance.getAmplifier() + 1, p.hasEffect(MobEffects.SLOW_FALLING));
    }

    @Override
    public Inventory inventory() {
        return LiveBody.inventory(runtime.player());
    }

    @Override
    public FlightPlanner.Wings wings() {
        var p = runtime.player();
        return p == null ? FlightPlanner.Wings.NONE : LiveFlight.wings(p);
    }

    @Override
    public List<Entity> near(double x, double y, double z, double radius) {
        var self = runtime.player();
        if (self == null) return List.of();
        return new LiveEntities(self.level(), bodyIdOf).near(x, y, z, radius, self);
    }
}
