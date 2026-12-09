package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.body.Breath;
import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.nav.Condition;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import java.util.ArrayList;
import java.util.List;

/** Player survival state, advanced once after movement. */
final class BodyHealth {
    private static final int MAX_AIR = Breath.MAX_AIR;
    private Vitals vitals = Vitals.FULL;
    private double exhaustion;
    private int air = MAX_AIR;
    private double oxygenBonus;
    private double airDebt;
    private int healTicks;
    private int regenTicks;

    Vitals vitals() { return vitals; }

    int air() { return air; }

    void setAir(int value) {
        air = Math.clamp(value, 0, MAX_AIR);
        airDebt = 0;
    }

    void setOxygenBonus(double bonus) {
        oxygenBonus = Math.max(0.0, bonus);
        airDebt = 0;
    }

    void set(Vitals value) {
        vitals = value;
        regenTicks = 0;
        exhaustion = 0;
        healTicks = 0;
    }

    Condition condition(PlayerPhysics physics) {
        Breath.Body breath = Breath.Body.from(air, MAX_AIR, oxygenBonus, vitals);
        return new Condition(physics.vx(), physics.vz(), physics.inWater(), physics.eyeInWater(), air, MAX_AIR,
            vitals, FallDamage.Body.HEALTHY.withHealth(vitals.health()), breath);
    }

    /** Work that costs food: a block broken, a blow struck. */
    void exhaust(double by) { exhaustion += by; }

    void eat(int nutrition, double saturation) {
        int food = Math.min(Vitals.MAX_FOOD, vitals.food() + nutrition);
        vitals = new Vitals(vitals.health(), vitals.maxHealth(), food, Math.min(food, vitals.saturation() + saturation), vitals.effects());
    }

    /** Health at once, up to the most it may be; negative for a harming potion, which cannot kill by itself here. */
    void heal(double by) {
        double hp = Math.max(0, Math.min(vitals.maxHealth(), vitals.health() + by));
        vitals = new Vitals(hp, vitals.maxHealth(), vitals.food(), vitals.saturation(), vitals.effects());
    }

    /** A blow taken from a mob: health off at once, to nothing at the least. */
    void hurt(double by) {
        double hp = Math.max(0, vitals.health() - by);
        vitals = new Vitals(hp, vitals.maxHealth(), vitals.food(), vitals.saturation(), vitals.effects());
    }

    /** Puts an effect on, replacing one of the same id unless that is the stronger or longer one (as the game does). */
    void affect(Vitals.Effect effect) {
        var now = new ArrayList<Vitals.Effect>();
        boolean kept = false;
        for (var held : vitals.effects()) {
            if (!held.id().equals(effect.id())) {
                now.add(held);
                continue;
            }
            kept = true;
            boolean weaker = effect.amplifier() < held.amplifier()
                || effect.amplifier() == held.amplifier() && !effect.lasts(held.ticksLeft()) && held.ticksLeft() >= 0;
            now.add(weaker ? held : effect);
        }
        if (!kept) now.add(effect);
        vitals = vitals.withEffects(now);
    }

    /** Milk: every effect off. */
    void clearEffects() {
        vitals = vitals.withEffects(List.of());
    }

    /** One tick of every timed effect: it counts down and goes when spent; regeneration heals as it runs. */
    private void age() {
        if (vitals.effects().isEmpty()) return;
        var now = new ArrayList<Vitals.Effect>();
        double hp = vitals.health();
        for (var e : vitals.effects()) {
            if (e.id().equals("minecraft:regeneration") && hp > 0 && hp < vitals.maxHealth() && ++regenTicks >= Math.max(1, 50 >> e.amplifier())) {
                hp = Math.min(vitals.maxHealth(), hp + 1);
                regenTicks = 0;
            }
            if (e.ticksLeft() < 0) now.add(e);
            else if (e.ticksLeft() > 1) now.add(new Vitals.Effect(e.id(), e.amplifier(), e.ticksLeft() - 1));
        }
        vitals = new Vitals(hp, vitals.maxHealth(), vitals.food(), vitals.saturation(), now);
    }

    void tick(PlayerPhysics player) {
        age();
        double damage = player.takeDamage();
        boolean refillEffect = vitals.effect("minecraft:water_breathing") != null
            || vitals.effect("minecraft:conduit_power") != null;
        boolean pauseEffect = vitals.effect("minecraft:breath_of_the_nautilus") != null;
        if (!player.eyeInWater() || refillEffect) {
            air = Math.min(air + Breath.REFILL_PER_TICK, MAX_AIR);
            airDebt = 0;
        } else if (!pauseEffect) {
            airDebt += 1.0 / (1.0 + oxygenBonus);
            while (airDebt >= 1.0 - 1e-9) {
                airDebt -= 1.0;
                if (--air == -20) {
                    air = 0;
                    damage += 2;
                }
            }
        }
        double hp = Math.max(0, vitals.health() - damage);
        double saturation = vitals.saturation();
        int food = vitals.food();
        exhaustion += player.takeSprinted() * .1 + player.takeSwum() * .01;
        if (player.takeJumped()) exhaustion += player.sprinting() ? .2 : .05;
        if (exhaustion >= 4) {
            exhaustion -= 4;
            if (saturation > 0) saturation = Math.max(0, saturation - 1);
            else food = Math.max(0, food - 1);
        }
        if (hp > 0 && hp < vitals.maxHealth() && food >= 18) {
            boolean fast = food == Vitals.MAX_FOOD && saturation > 0;
            if (++healTicks >= (fast ? 10 : 80)) {
                double spent = fast ? Math.min(saturation, 6) : 6;
                hp = Math.min(vitals.maxHealth(), hp + spent / 6);
                exhaustion += spent;
                healTicks = 0;
            }
        } else if (food == 0 && hp > 1) {
            if (++healTicks >= 80) {
                hp = Math.max(1, hp - 1);
                healTicks = 0;
            }
        } else {
            healTicks = 0;
        }
        if (hp != vitals.health() || food != vitals.food() || saturation != vitals.saturation()) {
            vitals = new Vitals(hp, vitals.maxHealth(), food, saturation, vitals.effects());
        }
    }
}
