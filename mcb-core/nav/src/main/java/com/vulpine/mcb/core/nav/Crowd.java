package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.body.RouteReflex;
import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Other bodies, people, animals and other bodies' claimed standing cells, as planner costs.
 * They are costs, not walls: a corridor another bot merely crosses stays usable (Python banned
 * such an edge for up to 6400 ticks and left a bot with no way through). So is the ground round a
 * hostile the reflex backs away from: a player walks round a creeper rather than up to it and back.
 * The other hostiles are fought where they are met, and cost nothing.
 */
final class Crowd {
    /** Ticks it costs to wait for or walk around a body standing in a stance. */
    static final double BODY_COST = 40.0;
    /** Ticks for a stand another body has claimed: it will probably be there, but may not. */
    static final double CLAIM_COST = 20.0;
    /** Ticks a step through dragon's breath is worth going round for: it hurts a body in armor for 3 a second. */
    static final double CLOUD_COST = 40.0;
    /** Ticks each step costs where a walk is stopped to back away and plan again: going round a creeper is some three more. */
    static final double BACK_OFF_COST = 20.0;
    /** Blocks round a mob that are looked at; the reflex decides how near is near. */
    private static final int SHUN = 5;
    private static final int CLAIM_RADIUS = 16, CLAIM_HEIGHT = 4;
    /** A passing body is cleared by this much beside the swept box before it counts as in the way. */
    private static final double MARGIN = 0.3;
    private static final double BODY_HEIGHT = 1.8;

    private final List<Entity> bodies;
    private final Set<Cell> occupied;
    private final Set<Cell> claimed;
    private final Set<Cell> clouds;
    private final Set<Cell> shunned;

    private Crowd(List<Entity> bodies, Set<Cell> occupied, Set<Cell> claimed, Set<Cell> clouds, Set<Cell> shunned) {
        this.clouds = clouds;
        this.shunned = shunned;
        this.bodies = bodies;
        this.occupied = occupied;
        this.claimed = claimed;
    }

    static Crowd of(List<Entity> entities, ClaimTable claims, String bodyId, long tick, Cell around) {
        List<Entity> bodies = new ArrayList<>();
        Set<Cell> occupied = new TreeSet<>();
        Set<Cell> clouds = new TreeSet<>();
        Set<Cell> shunned = new TreeSet<>();
        for (Entity e : entities) {
            if (Entity.HARMFUL_CLOUD.equals(e.type())) {
                cloud(e, clouds);
                continue;
            }
            if (Hostiles.isHostile(e.type())) {
                if (Reflex.BACK_OFF.contains(e.type())) round(e, shunned);
                continue;
            }
            bodies.add(e);
            cover(e, occupied);
        }
        Set<Cell> claimed = claims(claims, bodyId, tick);
        claimed.removeIf(c -> !near(c, around));
        return new Crowd(List.copyOf(bodies), Set.copyOf(occupied), Set.copyOf(claimed), Set.copyOf(clouds), Set.copyOf(shunned));
    }

    /** The standing cells other bodies have claimed, however far. */
    static Set<Cell> claims(ClaimTable claims, String bodyId, long tick) {
        Set<Cell> theirs = new TreeSet<>();
        claims.ofKind(ClaimKey.STAND, tick).forEach((key, owner) -> {
            if (!owner.equals(bodyId)) theirs.add(Cell.parse(key.value()));
        });
        return theirs;
    }

    /** A claim further off than this is no obstacle to the walk's next steps. */
    private static boolean near(Cell c, Cell around) {
        return Math.abs(c.x() - around.x()) <= CLAIM_RADIUS && Math.abs(c.z() - around.z()) <= CLAIM_RADIUS
            && Math.abs(c.y() - around.y()) <= CLAIM_HEIGHT;
    }

    /** Feet and head level, so a stance fails when its feet or its head cell would be inside someone. */
    private static void cover(Entity e, Set<Cell> into) {
        int x0 = (int) Math.floor(e.x() - e.width() / 2), x1 = (int) Math.floor(e.x() + e.width() / 2 - 1e-9);
        int z0 = (int) Math.floor(e.z() - e.width() / 2), z1 = (int) Math.floor(e.z() + e.width() / 2 - 1e-9);
        int feet = (int) Math.floor(e.y());
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                into.add(new Cell(x, feet, z));
                into.add(new Cell(x, feet + 1, z));
            }
        }
    }

    /** The stances whose feet or body would be in the cloud. */
    private static void cloud(Entity e, Set<Cell> into) {
        double reach = e.width() / 2 + 0.3;
        int feet = (int) Math.floor(e.y());
        for (int x = (int) Math.floor(e.x() - reach); x <= Math.floor(e.x() + reach); x++) {
            for (int z = (int) Math.floor(e.z() - reach); z <= Math.floor(e.z() + reach); z++) {
                if (Math.hypot(x + 0.5 - e.x(), z + 0.5 - e.z()) > reach) continue;
                into.add(new Cell(x, feet, z));
                into.add(new Cell(x, feet - 1, z));
            }
        }
    }

    /** The stances from which the reflex would back away from this mob. */
    private static void round(Entity e, Set<Cell> into) {
        for (int x = (int) Math.floor(e.x()) - SHUN; x <= Math.floor(e.x()) + SHUN; x++) {
            for (int y = (int) Math.floor(e.y()) - SHUN; y <= Math.floor(e.y()) + SHUN; y++) {
                for (int z = (int) Math.floor(e.z()) - SHUN; z <= Math.floor(e.z()) + SHUN; z++) {
                    double dx = x + 0.5 - e.x(), dy = y - e.y(), dz = z + 0.5 - e.z();
                    if (RouteReflex.close(e.type(), Math.sqrt(dx * dx + dy * dy + dz * dz))) into.add(new Cell(x, y, z));
                }
            }
        }
    }

    /** Whether a body standing there would be in a harmful cloud. */
    boolean inCloud(Node n) {
        return clouds.contains(new Cell(n.x(), (int) Math.floor(n.y() + 1e-6), n.z()));
    }

    /** Extra ticks per stance (planner key = the cell the feet are in). */
    Map<Long, Double> stanceCosts() {
        Map<Long, Double> costs = new HashMap<>();
        for (Cell c : occupied) {
            // The cell itself as feet, and the one below it, whose head would be in it.
            costs.merge(key(c), BODY_COST, Math::max);
            costs.merge(key(c.offset(0, -1, 0)), BODY_COST, Math::max);
        }
        for (Cell c : shunned) costs.merge(key(c), BACK_OFF_COST, Math::max);
        for (Cell c : clouds) costs.merge(key(c), CLOUD_COST, Math::max);
        for (Cell c : claimed) costs.merge(key(c), CLAIM_COST, Math::max);
        return Map.copyOf(costs);
    }

    Set<Cell> occupied() {
        return occupied;
    }

    Set<Cell> claimed() {
        return claimed;
    }

    /**
     * Some body's box is in the way of the walk between two nodes. Used to tell "a body was in
     * the way" (do not blame the edge) from "the edge is bad" (exclude it).
     */
    boolean blocks(Node a, Node b) {
        return !blockers(a, b).isEmpty();
    }

    /** The bodies whose box is in the way of the walk between two nodes; none merely beside it. */
    List<Entity> blockers(Node a, Node b) {
        double x0 = Math.min(a.x(), b.x()) + 0.5 - 0.3, x1 = Math.max(a.x(), b.x()) + 0.5 + 0.3;
        double z0 = Math.min(a.z(), b.z()) + 0.5 - 0.3, z1 = Math.max(a.z(), b.z()) + 0.5 + 0.3;
        double y0 = Math.min(a.y(), b.y()), y1 = Math.max(a.y(), b.y()) + BODY_HEIGHT;
        List<Entity> in = new ArrayList<>();
        for (Entity e : bodies) {
            double r = e.width() / 2 + MARGIN;
            if (e.x() + r > x0 && e.x() - r < x1 && e.z() + r > z0 && e.z() - r < z1
                && e.y() + e.height() > y0 && e.y() < y1) in.add(e);
        }
        return in;
    }

    /**
     * A farm animal nobody owns: a player shoves it out of a gap with a hit. Never a person, one of our bodies, a pet,
     * a name-tagged animal, a villager or golem, or an animal that hits back or brings its friends (wolf, llama, bee).
     */
    static boolean clearable(Entity e) {
        return e.bodyId() == null && !e.player() && !e.named() && !e.has(Entity.TAMED) && FARM_ANIMALS.contains(e.type());
    }

    private static final Set<String> FARM_ANIMALS = Set.of("minecraft:cow", "minecraft:mooshroom", "minecraft:sheep",
        "minecraft:pig", "minecraft:chicken", "minecraft:rabbit", "minecraft:goat", "minecraft:horse",
        "minecraft:donkey", "minecraft:mule");

    private static long key(Cell c) {
        return RoutePlanner.key(c.x(), c.y(), c.z());
    }
}
