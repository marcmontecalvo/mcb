package com.vulpine.mcb.core.sim;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.physics.Aabb;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * A hostile melee mob (a zombie). It walks straight at the nearest body within its follow range over ground it can
 * stand on, strikes it once in reach and again every cooldown, and dies of the blows the pack's health allows, leaving
 * the pack's drops. It does not path round walls, burn, call for help or fall.
 */
public final class SimMob extends SimCreature {
    /** Zombie: 0.6 wide, 1.95 tall; follow range 35 blocks; 3 damage a hit (normal difficulty); a hit every 20 ticks. */
    private static final double WIDTH = .6, HEIGHT = 1.95, FOLLOW_RANGE = 35, ATTACK_DAMAGE = 3;
    private static final int ATTACK_COOLDOWN = 20;
    /** Blocks a tick: a little under a walking player's. */
    private static final double WALK = .2;
    private static final double EYES = .9, TOUCH = 1e-6;
    private static final int[] LEVELS = {0, 1, -1};

    private final String id;
    private final String type;
    private final JsonObject facts;
    private final Random random;
    private double x, y, z, health;
    private int cooldown;

    SimMob(String id, String type, Cell feet, long seed) {
        this.id = id;
        this.type = ItemIds.namespaced(type);
        facts = PackLoot.animal(this.type);
        if (facts == null || facts.get("passive").getAsBoolean() || !Hostiles.isHostile(this.type)) {
            throw new IllegalArgumentException("not a hostile mob: " + type);
        }
        x = feet.x() + .5;
        y = feet.y();
        z = feet.z() + .5;
        health = facts.get("health").getAsDouble();
        random = new Random(seed);
    }

    @Override public String id() { return id; }

    @Override public String type() { return type; }

    @Override public double health() { return health; }

    @Override public Cell feet() { return new Cell((int) Math.floor(x), (int) Math.floor(y + TOUCH), (int) Math.floor(z)); }

    @Override
    void tick(Simulation sim, long tick) {
        if (cooldown > 0) cooldown--;
        SimBody prey = nearest(sim);
        if (prey == null) return;
        var p = prey.pose();
        double dx = p.x() - x, dz = p.z() - z, gap = Math.hypot(dx, dz);
        if (gap <= reach() && Math.abs(p.y() - y) < HEIGHT) {
            if (cooldown == 0) {
                prey.health().hurt(ATTACK_DAMAGE);
                cooldown = ATTACK_COOLDOWN;
            }
            return;
        }
        walk(sim, dx / gap * WALK, dz / gap * WALK);
    }

    /** The melee goal's reach: the squared distance to the prey is within (2 x width) squared plus its width. */
    private static double reach() { return Math.sqrt(4 * WIDTH * WIDTH + PlayerPhysics.WIDTH); }

    private SimBody nearest(Simulation sim) {
        SimBody best = null;
        double near = FOLLOW_RANGE;
        for (SimBody body : sim.bodies()) {
            var p = body.pose();
            double d = Math.sqrt(squared(p.x() - x) + squared(p.y() - y) + squared(p.z() - z));
            if (d > near || body.vitals().health() <= 0) continue;
            near = d;
            best = body;
        }
        return best;
    }

    /** A step along the way when the ground there holds it (one up or down allowed); else it stands. */
    private void walk(Simulation sim, double dx, double dz) {
        Cell over = new Cell((int) Math.floor(x + dx), feet().y(), (int) Math.floor(z + dz));
        if (over.equals(feet())) {
            x += dx;
            z += dz;
            return;
        }
        for (int dy : LEVELS) {
            Cell cell = over.offset(0, dy, 0);
            if (sim.occupant(cell).isPresent() || !sim.rules().standable(sim.world(), cell)) continue;
            x += dx;
            z += dz;
            y = cell.y();
            return;
        }
    }

    private static double squared(double d) { return d * d; }

    @Override Aabb box() { return Aabb.at(x, y, z, WIDTH, HEIGHT); }

    @Override Vec eye() { return new Vec(x, y + HEIGHT * EYES, z); }

    @Override Vec at() { return new Vec(x, y, z); }

    @Override
    Entity entity() { return new Entity(id, type, x, y, z, WIDTH, HEIGHT, null, false, false, Set.of()); }

    @Override
    boolean hit(double damage) {
        health -= damage;
        return health <= 0;
    }

    @Override
    Map<String, Integer> killed() { return PackLoot.roll(facts.getAsJsonArray("killed_by_player"), random); }
}
