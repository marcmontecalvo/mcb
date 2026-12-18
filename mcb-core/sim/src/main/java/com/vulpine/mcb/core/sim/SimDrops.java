package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.sim.physics.Aabb;
import com.vulpine.mcb.core.sim.physics.ItemPhysics;
import com.vulpine.mcb.core.sim.physics.PhysicsWorld;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * Item entities as the game has them: they pop out of where they spawn, move by {@link ItemPhysics}, merge with their
 * like, are taken by a body whose wide box touches them once their pickup delay is over (the remainder stays when a bag
 * fills), burn in lava and go after five minutes.
 */
final class SimDrops {
    private static final int PICKUP_DELAY = 10, THROWN_DELAY = 40;
    /** A player's item pickup box: its own box this much wider and taller. */
    private static final double REACH = 1, REACH_UP = .5;
    private static final double SPREAD = .25;
    /** Two stacks this far apart merge; a moving one looks every second tick, a resting one every fortieth. */
    private static final double MERGE = .5;
    private static final int MERGE_MOVING = 2, MERGE_RESTING = 40;
    private static final int LAVA_HITS = 2;
    private static final double VOID = -128;

    private final Set<Stack> stacks = new LinkedHashSet<>();
    private final Random random = new Random(0);
    private int despawnTicks = DropView.VANILLA_DESPAWN;
    private long nextId;

    int despawnTicks() { return despawnTicks; }

    void despawnTicks(int ticks) {
        despawnTicks = ticks <= 0 || ticks == DropView.NEVER_DESPAWN ? DropView.NEVER_DESPAWN : ticks;
    }

    private static final class Stack {
        final long id;
        final String item;
        /** How worn a tool is; 0 for anything else. */
        final int wear;
        final ItemPhysics body;
        int count, age, delay = PICKUP_DELAY, burnt;

        Stack(long id, String item, int count, int wear, ItemPhysics body) {
            this.id = id;
            this.item = item;
            this.count = count;
            this.wear = wear;
            this.body = body;
        }

        boolean full() { return count >= ItemFacts.vanilla().stackSize(item); }

        boolean mergesWith(Stack other) {
            return other != this && other.item.equals(item) && count + other.count <= ItemFacts.vanilla().stackSize(item);
        }

        Drop seen(int despawnTicks) {
            int left = despawnTicks == DropView.NEVER_DESPAWN ? Drop.UNLIMITED_LIFETIME : Math.max(0, despawnTicks - age);
            return new Drop("drop-" + id, item, count, body.x(), body.y(), body.z(), body.onGround(), left, body.inWater());
        }
    }

    /** Pops loot out of a cell, split into stacks. */
    void spawn(PhysicsWorld world, Cell cell, Map<String, Integer> loot) {
        // in item order: the order of the map is not part of a run
        new TreeMap<>(loot).forEach((item, n) -> {
            int size = ItemFacts.vanilla().stackSize(item);
            for (int left = n; left > 0; left -= size) spawn(world, cell, item, Math.min(left, size), 0);
        });
    }

    /** Pops everything a container held out of its cell, worn tools still worn. */
    void spill(PhysicsWorld world, Cell cell, SimInventory contents) {
        contents.stacks().forEach(s -> spawn(world, cell, s.item(), s.count(), s.wear()));
    }

    private void spawn(PhysicsWorld world, Cell cell, String item, int count, int wear) {
        double x = cell.x() + .5 + offset(), z = cell.z() + .5 + offset();
        double y = cell.y() + .5 + offset() - ItemPhysics.SIZE / 2;
        stacks.add(new Stack(++nextId, item, count, wear, new ItemPhysics(world, x, y, z, random)));
    }

    private double offset() { return random.nextDouble(-SPREAD, SPREAD); }

    /** A body throws a stack forward from its eyes, as a player's drop key does. */
    void thrown(PhysicsWorld world, double[] eye, double yaw, double pitch, SimInventory.Stack stack) {
        var body = new ItemPhysics(world, eye[0], eye[1] - .3, eye[2], random);
        body.thrown(yaw, pitch);
        var thrown = new Stack(++nextId, stack.item(), stack.count(), stack.wear(), body);
        thrown.delay = THROWN_DELAY;
        stacks.add(thrown);
    }

    List<Drop> seen() { return stacks.stream().map(s -> s.seen(despawnTicks)).toList(); }

    void tick(Iterable<SimBody> bodies) {
        for (Stack s : List.copyOf(stacks)) {
            if (!stacks.contains(s)) continue;  // merged into another this tick
            Cell from = cell(s);
            s.delay = Math.max(0, s.delay - 1);
            s.body.tick(++s.age);
            if ((despawnTicks != DropView.NEVER_DESPAWN && s.age >= despawnTicks) || s.body.y() < VOID || burns(s)) {
                stacks.remove(s);
                continue;
            }
            if (s.age % (from.equals(cell(s)) ? MERGE_RESTING : MERGE_MOVING) == 0) merge(s);
            if (stacks.contains(s) && s.delay == 0) pickUp(s, bodies);
        }
    }

    private boolean burns(Stack s) {
        return s.body.inLava() && !s.item.contains("netherite") && !s.item.equals("minecraft:ancient_debris") && ++s.burnt >= LAVA_HITS;
    }

    private void merge(Stack s) {
        if (s.full()) return;
        Aabb around = s.body.box().inflate(MERGE, 0);
        for (Stack other : List.copyOf(stacks)) {
            if (!s.mergesWith(other) || !around.intersects(other.body.box())) continue;
            boolean kept = other.count < s.count;
            Stack into = kept ? s : other, gone = kept ? other : s;
            into.count += gone.count;
            into.delay = Math.max(into.delay, gone.delay);
            into.age = Math.min(into.age, gone.age);
            stacks.remove(gone);
            if (!kept) return;
        }
    }

    private void pickUp(Stack s, Iterable<SimBody> bodies) {
        for (SimBody body : bodies) {
            Aabb reach = Aabb.at(body.pose().x(), body.pose().y(), body.pose().z(), PlayerPhysics.WIDTH, PlayerPhysics.HEIGHT).inflate(REACH, REACH_UP);
            if (!reach.intersects(s.body.box())) continue;
            s.count -= body.items().add(s.item, s.count, s.wear);
            if (s.count > 0) continue;
            stacks.remove(s);
            return;
        }
    }

    private static Cell cell(Stack s) {
        return new Cell((int) Math.floor(s.body.x()), (int) Math.floor(s.body.y()), (int) Math.floor(s.body.z()));
    }
}
