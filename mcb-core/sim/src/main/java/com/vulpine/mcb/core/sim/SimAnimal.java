package com.vulpine.mcb.core.sim;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.physics.Aabb;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * A passive animal. It wanders from cell to cell over walkable ground (seeded), runs for a while when hit, falls when
 * its footing goes, dies of the pack's health and leaves the pack's drops.
 */
public final class SimAnimal extends SimCreature {
    private static final Face[] DIRECTIONS = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};
    private static final int[] LEVELS = {0, 1, -1};
    private static final String SHEARS = "minecraft:shears", WOOL = "minecraft:white_wool";
    /** Blocks a tick: a stroll and a panicked run. */
    private static final double STROLL = .1, RUN = .2;
    private static final int STROLL_EVERY = 20, PANIC = 100, LOVE = 600, RESTS = 6000;
    /** Ticks after a hit in which only a harder one counts, and only by the difference. */
    private static final int UNHURT = 10;
    private static final double FALL = .35, TOUCH = 1e-6;
    /** Width and height of the kinds with their own size. */
    private static final Map<String, double[]> SIZES = Map.of("minecraft:sheep", new double[] {.9, 1.3}, "minecraft:pig", new double[] {.9, .9},
        "minecraft:chicken", new double[] {.4, .7}, "minecraft:rabbit", new double[] {.49, .6}, "minecraft:horse", new double[] {1.4, 1.6});
    private static final double[] SIZE = {.9, 1.4};
    private static final double EYES = .9;

    private final String id;
    private final String type;
    private final JsonObject facts;
    private final Random random;
    private double x, y, z, health, lastHit;
    private Cell to;
    private Face heading;
    private boolean sheared, baby;
    private int panic, unhurt;
    /** Ticks left in which it looks for a mate, and until it can again. */
    private int love, rests;
    /** Whose lead it is on; null for nobody's. */
    private SimBody holder;
    private final Set<String> treated = new TreeSet<>();

    SimAnimal(String id, String type, Cell feet, long seed) {
        this(id, ItemIds.namespaced(type), feet, seed, PackLoot.animal(ItemIds.namespaced(type)));
        if (facts == null || !facts.get("passive").getAsBoolean()) {
            throw new IllegalArgumentException("not a passive animal: " + type);
        }
    }

    /** One of any kind: a golem or a squid stays where it is and drops nothing. */
    static SimAnimal any(String id, String type, Cell feet, long seed) {
        JsonObject known = PackLoot.animal(type);
        return new SimAnimal(id, type, feet, seed, known != null && known.get("passive").getAsBoolean() ? known : null);
    }

    private SimAnimal(String id, String type, Cell feet, long seed, JsonObject facts) {
        this.id = id;
        this.type = type;
        this.facts = facts;
        x = feet.x() + .5;
        y = feet.y();
        z = feet.z() + .5;
        health = facts == null ? 10 : facts.get("health").getAsDouble();
        random = new Random(seed);
        if (type.equals("minecraft:sheep")) treated.add("minecraft:white_dye"); // as most are
    }

    public String id() { return id; }
    public String type() { return type; }
    public boolean sheared() { return sheared; }
    public double health() { return health; }

    /** The cell its feet are in. */
    public Cell feet() { return new Cell((int) Math.floor(x), (int) Math.floor(y + TOUCH), (int) Math.floor(z)); }

    /** What was used on it: a dye, or the bone it was tamed with. */
    void treated(String item) {
        treated.removeIf(t -> t.endsWith("_dye") && item.endsWith("_dye"));
        treated.add(item.endsWith("_dye") ? item : Entity.TAMED);
    }

    SimBody holder() { return holder; }

    void lead(SimBody by) {
        holder = by;
        to = null;
    }

    boolean grown() { return !baby; }

    /** Fed: it looks for a mate. False when it bred just now, or is not grown. */
    boolean fed() {
        if (baby || rests > 0 || love > 0) return false;
        love = LOVE;
        return true;
    }

    boolean loves() { return love > 0; }

    void bred() {
        love = 0;
        rests = RESTS;
    }

    /** Scenario setup: not grown yet. */
    public SimAnimal baby() {
        baby = true;
        return this;
    }

    void tick(Simulation sim, long tick) {
        if (panic > 0) panic--;
        if (unhurt > 0) unhurt--;
        if (love > 0) love--;
        if (rests > 0) rests--;
        if (facts == null) return;
        if (holder != null && !Leads.holds(this, holder)) {
            sim.world().drop(feet(), Map.of(Animal.LEAD, 1), holder.items());
            holder = null;
        }
        SimBody ahead = holder != null ? holder : Leads.tempted(sim, this);
        if (ahead != null && to == null && !falls(sim.world())) to = Leads.toward(sim, this, ahead);
        if (ahead != null) {
            if (to != null) walk(RUN);
            return;
        }
        if (to == null && falls(sim.world())) return;
        if (to == null && (panic > 0 || tick % STROLL_EVERY == 0)) to = next(sim);
        if (to != null) walk(panic > 0 ? RUN : STROLL);
    }

    private boolean falls(SimWorld world) {
        Cell feet = feet();
        boolean above = y > feet.y() + TOUCH;
        String under = world.state(feet.offset(0, -1, 0));
        if (!above && (under == null || !BlockState.isAir(under))) return false;
        y = Math.max(above ? feet.y() : feet.y() - 1, y - FALL);
        return true;
    }

    /** The cell it heads for: on when it runs and can, else a random way, a step up or down included. */
    private Cell next(Simulation sim) {
        List<Face> ways = new ArrayList<>();
        if (panic > 0 && heading != null) ways.add(heading);
        ways.add(DIRECTIONS[random.nextInt(DIRECTIONS.length)]);
        if (panic > 0) ways.addAll(List.of(DIRECTIONS));
        for (Face way : ways) {
            for (int dy : LEVELS) {
                Cell cell = way.step(feet()).offset(0, dy, 0);
                if (sim.occupant(cell).isPresent() || !sim.rules().standable(sim.world(), cell)) continue;
                heading = way;
                return cell;
            }
        }
        heading = null;
        return null;
    }

    private void walk(double speed) {
        double dx = to.x() + .5 - x, dz = to.z() + .5 - z, left = Math.hypot(dx, dz);
        y = Math.max(y, to.y());
        if (left > speed) {
            x += dx / left * speed;
            z += dz / left * speed;
            return;
        }
        x = to.x() + .5;
        z = to.z() + .5;
        y = to.y();
        to = null;
    }

    private double[] size() { return SIZES.getOrDefault(type, SIZE); }

    Aabb box() { return Aabb.at(x, y, z, size()[0], size()[1]); }

    boolean wide() { return size()[0] > 1; }

    /** Where a line of sight to it ends. */
    Vec eye() { return new Vec(x, y + size()[1] * EYES, z); }

    Vec at() { return new Vec(x, y, z); }

    Entity entity() {
        Set<String> traits = new TreeSet<>(treated);
        if (baby) traits.add(Entity.BABY);
        if (holder != null) traits.add(Entity.LEASHED);
        if (!sheared && !baby && given(SHEARS) != null) traits.add(Entity.SHEARABLE);
        return new Entity(id, type, x, y, z, size()[0], size()[1], null, false, false, traits);
    }

    /** A blow; true when it died of it. */
    boolean hit(double damage) {
        double counts = unhurt > 0 ? Math.max(0, damage - lastHit) : damage;
        if (counts > 0) {
            lastHit = damage;
            if (unhurt == 0) unhurt = UNHURT;
            health -= counts;
            panic = PANIC;
        }
        return health <= 0;
    }

    Map<String, Integer> killed() {
        if (baby || facts == null) return Map.of();
        var drops = PackLoot.roll(facts.getAsJsonArray("killed_by_player"), random);
        if (sheared) drops.remove(WOOL);
        return drops;
    }

    /** The row of what this item takes from the animal, or null. */
    private JsonObject given(String item) {
        if (facts == null) return null;
        for (var row : facts.getAsJsonArray("interactions")) {
            var interaction = row.getAsJsonObject();
            if (interaction.get("item").getAsString().equals(item)) return interaction;
        }
        return null;
    }

    /** What using the item on it gives now; empty when nothing. */
    Map<String, Integer> use(String item) {
        JsonObject row = given(item);
        if (row == null || baby || SHEARS.equals(item) && sheared) return Map.of();
        if (SHEARS.equals(item)) sheared = true;
        var rows = new JsonArray();
        rows.add(row);
        return PackLoot.roll(rows, random);
    }
}
