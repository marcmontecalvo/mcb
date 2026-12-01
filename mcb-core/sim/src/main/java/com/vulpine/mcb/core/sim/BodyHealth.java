package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.nav.Condition;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;

/** Player survival state, advanced once after movement. */
final class BodyHealth {
    private static final int MAX_AIR = 300;
    private Vitals vitals = Vitals.FULL;
    private double exhaustion;
    private int air = MAX_AIR;
    private int healTicks;

    Vitals vitals() { return vitals; }

    void set(Vitals value) {
        vitals = value;
        exhaustion = 0;
        healTicks = 0;
    }

    Condition condition(PlayerPhysics physics) {
        return new Condition(physics.vx(), physics.vz(), physics.inWater(), physics.eyeInWater(), air, MAX_AIR,
            vitals, FallDamage.Body.HEALTHY.withHealth(vitals.health()));
    }

    /** Work that costs food: a block broken, a blow struck. */
    void exhaust(double by) { exhaustion += by; }

    void eat(int nutrition, double saturation) {
        int food = Math.min(Vitals.MAX_FOOD, vitals.food() + nutrition);
        vitals = new Vitals(vitals.health(), vitals.maxHealth(), food, Math.min(food, vitals.saturation() + saturation));
    }

    void tick(PlayerPhysics player) {
        double damage = player.takeDamage();
        if (player.eyeInWater()) {
            if (--air == -20) {
                air = 0;
                damage += 2;
            }
        } else {
            air = Math.min(air + 4, MAX_AIR);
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
            vitals = new Vitals(hp, vitals.maxHealth(), food, saturation);
        }
    }
}
