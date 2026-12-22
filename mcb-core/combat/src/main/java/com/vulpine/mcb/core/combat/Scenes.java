package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.WindLift;
import com.vulpine.mcb.core.body.FightOrder.Lift;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds the {@link Scene} a fight is planned in from what the companion layer can see. One builder serves every
 * place a fight is planned: the guard, the defender's guard layer and a commanded attack.
 */
public final class Scenes {
    private static final String RESISTANCE = "minecraft:resistance", SLOW_FALLING = "minecraft:slow_falling";
    /** A body stands this tall: its head clears the cell above its feet cell unaided, the rise has to clear the rest. */
    private static final double BODY_HEIGHT = 1.8;
    private static final double EPS = 1e-9;

    private Scenes() {}

    /**
     * The body as a fall finds it, from its vitals. The armor's enchantments are not in the vitals: a body that does not
     * report them is priced as if none protected it. The live body checks the exact fall again as it drops.
     */
    public static FallDamage.Body fallBody(Vitals vitals) {
        return fallBody(vitals, 0);
    }

    /** As {@link #fallBody(Vitals)}, in armor whose enchantments give {@code protection} points against a fall (see {@link FallDamage#protection}). */
    public static FallDamage.Body fallBody(Vitals vitals, int protection) {
        int resistance = 0;
        boolean slow = false;
        for (Vitals.Effect effect : vitals.effects()) {
            if (RESISTANCE.equals(effect.id())) resistance = Math.max(resistance, effect.amplifier() + 1);
            if (SLOW_FALLING.equals(effect.id())) slow = true;
        }
        return new FallDamage.Body(vitals.health(), vitals.absorption(), FallDamage.SAFE_FALL, 1, protection, resistance, slow);
    }

    /** Whether a smash can be planned at all: a mace and a wind charge to lift the body, or a water bucket for a dive or Riptide. */
    public static boolean wanted(Inventory inventory) {
        return inventory.counts().getOrDefault(Weapons.MACE, 0) > 0
                && (inventory.counts().getOrDefault(WIND_CHARGE, 0) > 0 || inventory.counts().getOrDefault(WATER_BUCKET, 0) > 0);
    }

    /** The item that lifts the body. */
    public static final String WIND_CHARGE = "minecraft:wind_charge";

    /** As {@link #base(WorldView, Cell, Vitals, double, Burrow.Knowledge, WindLift)}, with the committed lift table. */
    public static Scene base(WorldView world, Cell self, Vitals vitals, double healthFloor, Burrow.Knowledge knowledge) {
        return base(world, self, vitals, healthFloor, knowledge, WindLift.vanilla());
    }

    /**
     * The part of a scene that does not depend on the target: the launches of {@code table} the column over a body at
     * {@code self} is clear for (the cells its head passes through, from the second above its feet to the one the highest
     * point reaches; an unknown cell counts as blocked), its own fall and the health a miss may not take it below. Add the target and the teammates the splash would reach with {@link Scene#at}.
     */
    public static Scene base(WorldView world, Cell self, Vitals vitals, double healthFloor, Burrow.Knowledge knowledge, WindLift table) {
        return scene(world, self, vitals, healthFloor, knowledge, table, List.of(), 0);
    }

    public static final String WATER_BUCKET = "minecraft:water_bucket", ROCKET = "minecraft:firework_rocket", TRIDENT = "minecraft:trident", NETHER = "minecraft:the_nether";

    /**
     * What the body is in that its inventory does not say.
     *
     * @param dimension the dimension id: water cannot be placed in the Nether, so a bucket is no cushion there
     * @param elytra whether an elytra is worn or carried
     * @param wet whether the body is in water or rain, which a Riptide throw needs
     * @param fallProtection the worn armor's enchantment points against a fall (Feather Falling, Protection)
     */
    public record Gear(String dimension, boolean elytra, boolean wet, int fallProtection) {
        public Gear(String dimension, boolean elytra, boolean wet) {
            this(dimension, elytra, wet, 0);
        }
    }

    /**
     * As {@link #base(WorldView, Cell, Vitals, double, Burrow.Knowledge, WindLift)}, and the dive and Riptide launches
     * the body carries the gear for. Both end in a fall that a miss would take whole, so each is offered only with a water
     * bucket to pour under it, outside the Nether, and with the open sky over the body that the climb needs: indoors and in
     * caves there is none.
     */
    public static Scene base(WorldView world, Cell self, Vitals vitals, double healthFloor, Burrow.Knowledge knowledge, WindLift table, Inventory inventory, Gear gear) {
        List<Scene.Launch> extra = new ArrayList<>();
        boolean cushion = inventory.count(WATER_BUCKET) > 0 && !NETHER.equals(gear.dimension());
        if (cushion) {
            if (gear.elytra() && inventory.count(ROCKET) > 0) {
                double peak = Weapons.divePeak(room(world, self, knowledge, Weapons.DIVE_MAX));
                if (peak > 0) extra.add(new Scene.Launch(Lift.DIVE, peak));
            }
            int level = riptideLevel(inventory);
            if (gear.wet() && level > 0) {
                double peak = Weapons.riptidePeak(level);
                if (clear(world, self, peak, knowledge)) extra.add(new Scene.Launch(Lift.RIPTIDE, peak));
            }
        }
        return scene(world, self, vitals, healthFloor, knowledge, table, extra, gear.fallProtection());
    }

    /**
     * Whether a dry body should walk into water before the fight: it carries the whole Riptide kit (a Riptide trident, the
     * mace it opens a smash for and the bucket for the landing) outside the Nether, and a Riptide throw goes nowhere on dry
     * land. {@link #base(WorldView, Cell, Vitals, double, Burrow.Knowledge, WindLift, Inventory, Gear)} offers the launch only
     * to a body already wet, so without this step nothing ever puts a diver in the pool.
     */
    public static boolean wading(Inventory inventory, Gear gear) {
        return !gear.wet() && !NETHER.equals(gear.dimension()) && inventory.count(WATER_BUCKET) > 0 && inventory.count(Weapons.MACE) > 0 && riptideLevel(inventory) > 0;
    }

    /**
     * The water surface nearest {@code self} within {@code radius} blocks: a water cell, from two below the body's feet to
     * its feet, with air over it (a roofed or buried pool has no room to launch from). Null when there is none or the world
     * there is not loaded.
     */
    public static Cell nearestWater(WorldView world, Cell self, int radius) {
        Cell best = null;
        long bestDistance = Long.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                long distance = (long) dx * dx + (long) dz * dz;
                if (distance > (long) radius * radius || distance >= bestDistance) continue;
                for (int y = self.y(); y >= self.y() - 2; y--) {
                    Cell at = new Cell(self.x() + dx, y, self.z() + dz);
                    if (!water(world.state(at)) || !air(world.state(new Cell(at.x(), y + 1, at.z())))) continue;
                    best = at;
                    bestDistance = distance;
                    break;
                }
            }
        }
        return best;
    }

    private static boolean water(String state) {
        return state != null && (state.startsWith("minecraft:water") || state.startsWith("minecraft:flowing_water"));
    }

    private static boolean air(String state) {
        return state != null && (state.equals("minecraft:air") || state.equals("minecraft:cave_air"));
    }

    private static int riptideLevel(Inventory inventory) {
        int best = 0;
        for (Inventory.Stack stack : inventory.stacks()) {
            if (TRIDENT.equals(stack.item())) best = Math.max(best, stack.level(Weapons.RIPTIDE));
        }
        return best;
    }

    private static Scene scene(WorldView world, Cell self, Vitals vitals, double healthFloor, Burrow.Knowledge knowledge, WindLift table, List<Scene.Launch> extra, int fallProtection) {
        List<Scene.Launch> launches = new ArrayList<>();
        for (Lift lift : Lift.values()) {
            if (lift.wind() && clear(world, self, table.peak(lift), knowledge)) launches.add(new Scene.Launch(lift, table.peak(lift)));
        }
        launches.addAll(extra);
        return new Scene(launches, fallBody(vitals, fallProtection), healthFloor, new Point(self.x() + 0.5, self.y(), self.z() + 0.5), null, List.of());
    }

    /** The open blocks over the body's head, counted from the second above its feet, up to {@code cap}: an unknown cell ends them. */
    public static double room(WorldView view, Cell self, Burrow.Knowledge knowledge, double cap) {
        ReachWorld world = new ReachWorld(view, knowledge.shapes(), knowledge.blocks());
        int room = 0;
        for (int y = self.y() + 2; room < cap + 1; y++, room++) {
            Cell at = new Cell(self.x(), y, self.z());
            if (world.state(at) == null || !world.collision(at).isEmpty()) break;
        }
        return Math.min(room, cap);
    }

    private static boolean clear(WorldView view, Cell self, double peak, Burrow.Knowledge knowledge) {
        ReachWorld world = new ReachWorld(view, knowledge.shapes(), knowledge.blocks());
        int top = self.y() + (int) Math.floor(peak + BODY_HEIGHT - EPS);
        for (int y = self.y() + 2; y <= top; y++) {
            Cell at = new Cell(self.x(), y, self.z());
            if (world.state(at) == null || !world.collision(at).isEmpty()) return false;
        }
        return true;
    }
}
