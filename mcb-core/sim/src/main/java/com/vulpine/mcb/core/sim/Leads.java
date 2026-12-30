package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.WideWay;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** What a player does with animals beside hunting them: leading, luring, breeding, dyeing and taming; and building golems. */
final class Leads {
    /** A lead snaps at 12 blocks, and food in a hand is followed for 10. Two that were fed find each other within 8. */
    private static final double SNAPS = 12, TEMPTS = 10, MATES = 8;
    private static final double CLOSE = 2;
    private static final int SEARCH = 16;
    private static final int[] LEVELS = {0, 1, -1};

    private Leads() {}

    static boolean holds(SimAnimal animal, SimBody holder) {
        return distance(animal, holder) <= SNAPS && holder.sim().bodies().contains(holder);
    }

    private static double distance(SimAnimal animal, SimBody body) {
        var p = body.pose();
        return Math.sqrt(square(animal.at().x() - p.x()) + square(animal.at().y() - p.y()) + square(animal.at().z() - p.z()));
    }

    private static double square(double d) {
        return d * d;
    }

    /** The body whose food it follows, or null. */
    static SimBody tempted(Simulation sim, SimAnimal animal) {
        List<String> feed = new Animal(animal.type(), animal.feet(), null).feed();
        if (feed.isEmpty()) return null;
        for (SimBody b : sim.bodies()) if (b.held() != null && feed.contains(b.held()) && distance(animal, b) <= TEMPTS) return b;
        return null;
    }

    /** The next cell on its way to the body; null when it is close enough or there is no way. */
    static Cell toward(Simulation sim, SimAnimal animal, SimBody ahead) {
        if (distance(animal, ahead) <= CLOSE) return null;
        Cell from = animal.feet();
        Map<Cell, Cell> first = new HashMap<>();
        ArrayDeque<Cell> open = new ArrayDeque<>(List.of(from));
        first.put(from, from);
        Cell goal = ahead.feet();
        while (!open.isEmpty()) {
            Cell c = open.poll();
            if (!c.equals(from) && Math.abs(c.x() - goal.x()) + Math.abs(c.z() - goal.z()) <= 1 && Math.abs(c.y() - goal.y()) <= 1) return first.get(c);
            for (Face f : Face.values()) {
                if (!f.horizontal()) continue;
                for (int dy : LEVELS) {
                    Cell n = f.step(c).offset(0, dy, 0);
                    if (first.containsKey(n) || Math.abs(n.x() - from.x()) > SEARCH || Math.abs(n.z() - from.z()) > SEARCH) continue;
                    if (!sim.rules().standable(sim.world(), n) || animal.wide() && !WideWay.roomy(sim.reachWorld(), n)) continue;
                    first.put(n, c.equals(from) ? n : first.get(c));
                    open.add(n);
                }
            }
        }
        return null;
    }

    /** One of these uses: a lead, its food, a dye, a bone. The item is spent. */
    static boolean used(SimBody b, SimAnimal animal, String item) {
        Animal kind = new Animal(animal.type(), animal.feet(), item);
        if (item.equals(Animal.LEAD)) {
            if (animal.holder() != null || !kind.led()) return false;
            animal.lead(b);
            return true;
        }
        if (kind.feed().contains(item)) return animal.fed();
        boolean dyes = item.endsWith("_dye") && animal.type().equals("minecraft:sheep");
        if (!dyes && !(item.equals("minecraft:bone") && animal.type().equals("minecraft:wolf"))) return false;
        if (!kind.treat(animal.entity())) return false;
        animal.treated(item);
        return true;
    }

    /** Two of a kind that were fed and stand near each other have a young one. */
    static void breed(Simulation sim) {
        for (SimAnimal a : sim.animals()) {
            if (!a.loves()) continue;
            Optional<SimAnimal> mate = sim.animals().stream().filter(o -> o != a && o.loves() && o.type().equals(a.type())
                && Math.hypot(o.at().x() - a.at().x(), o.at().z() - a.at().z()) <= MATES).findFirst();
            if (mate.isEmpty()) continue;
            a.bred();
            mate.get().bred();
            sim.hatched(a.type(), a.feet()).baby();
        }
    }

    /** A carved pumpkin on the right blocks wakes a golem: they are gone and it stands there. */
    static void golem(Simulation sim, Cell head) {
        if (!"minecraft:carved_pumpkin".equals(BlockState.name(sim.world().state(head)))) return;
        for (Face way : Face.values()) {
            if (!way.horizontal()) continue;
            Cell foot = head.offset(-2 * way.dx, 0, -2 * way.dz);
            for (String type : List.of(Animal.SNOW_GOLEM, Animal.IRON_GOLEM)) {
                Map<Cell, String> blocks = new Animal(type, foot, null).blocks(foot, way.dx, way.dz);
                if (!blocks.entrySet().stream().allMatch(e -> BlockState.name(e.getValue()).equals(name(sim.world().state(e.getKey()))))) continue;
                blocks.keySet().forEach(c -> sim.world().set(c, BlockState.AIR));
                sim.hatched(type, foot);
                return;
            }
        }
    }

    private static String name(String state) {
        return state == null ? "" : BlockState.name(state);
    }
}
