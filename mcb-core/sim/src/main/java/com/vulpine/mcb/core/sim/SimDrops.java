package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Item entities have pickup delay, fall through open space, and keep the remainder when a bag fills. */
final class SimDrops {
    private static final int PICKUP_DELAY = 10;
    private static final int DESPAWN = 6000;
    private final List<Drop> drops = new ArrayList<>();
    private long nextId;

    private static final class Drop {
        final long id;
        final String item;
        final double x, z;
        double y, dy;
        int count, age;

        Drop(long id, Cell from, String item, int count) {
            this.id = id;
            this.item = item;
            this.count = count;
            x = from.x() + .5;
            y = from.y() + .5;
            z = from.z() + .5;
        }

        Cell cell() { return new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)); }

        SimWorld.ItemEntity snapshot() { return new SimWorld.ItemEntity(id, item, count, x, y, z); }
    }

    void spawn(Cell cell, Map<String, Integer> loot) {
        loot.forEach((item, n) -> {
            if (n > 0) drops.add(new Drop(++nextId, cell, item, n));
        });
    }

    List<SimWorld.ItemEntity> items() { return drops.stream().map(Drop::snapshot).toList(); }

    void tick(SimWorld world, Iterable<SimBody> bodies) {
        for (var it = drops.iterator(); it.hasNext();) {
            Drop drop = it.next();
            if (++drop.age == DESPAWN || drop.y < -64) {
                it.remove();
                continue;
            }
            fall(world, drop);
            if (drop.age < PICKUP_DELAY) continue;
            for (SimBody body : bodies) {
                if (!near(body.pose(), drop)) continue;
                drop.count -= body.items().add(drop.item, drop.count);
                if (drop.count == 0) {
                    it.remove();
                    break;
                }
            }
        }
    }

    private static void fall(SimWorld world, Drop drop) {
        Cell cell = drop.cell();
        double floor = world.itemFloor(cell);
        drop.dy = (drop.dy - .04) * .98;
        if (Double.isNaN(floor)) floor = world.itemFloor(cell.offset(0, -1, 0));
        drop.y += drop.dy;
        if (drop.y <= floor) {
            drop.y = floor;
            drop.dy = 0;
        }
    }

    private static boolean near(Pose pose, Drop drop) {
        return Math.abs(pose.x() - drop.x) < 1.3 && Math.abs(pose.z() - drop.z) < 1.3
            && drop.y >= pose.y() - .25 && drop.y <= pose.y() + 2;
    }
}
