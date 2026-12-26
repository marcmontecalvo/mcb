package com.vulpine.mcb.gametest;

import com.vulpine.mcb.core.redstone.Device;
import com.vulpine.mcb.core.redstone.Devices;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

/** Fires the railgun: how fast its slug is, how straight it flies, how soon it can fire again, and that the gun stands after it. */
public final class RailgunShots {
    /** Four guns side by side, so many blocks apart. */
    private static final int GUNS = 4, APART = 15, HIGH = 41, LONG = 44;
    private static final int CHARGES = 120;
    /** Blocks a tick. */
    private static final double FAST = 95;
    /** Of the way, to the side: on average, and the widest of all. Which wall each charge comes to lie at is chance. */
    private static final double STRAIGHT = 0.0015, WIDE = 0.006;
    /** Somebody hammers on the button: far oftener than it can fire, and at no beat that fits the gun's own. */
    private static final int HAMMER = 23;

    /** One slug before it moves. {@code aside} is how far it goes to the side for each block ahead. */
    private record Shot(int tick, double speed, double aside, int fuse) {}

    private static final class Gun {
        final Cell low, high;
        final Function<String, Cell> at;
        final Vec3 ahead, slug;
        final List<Shot> shots = new ArrayList<>();
        String stood;

        Gun(Device drawn, Cell origin, int rotation) {
            at = drawn.at(origin, rotation, false);
            low = origin;
            high = rotation % 180 == 0 ? origin.offset(LONG, HIGH, APART - 2) : origin.offset(APART - 2, HIGH, LONG);
            Cell from = at.apply("breech"), to = at.apply("muzzle");
            ahead = new Vec3(to.x() - from.x(), 0, to.z() - from.z()).normalize();
            slug = middle(from);
        }

        static Vec3 middle(Cell c) {
            return new Vec3(c.x() + .5, c.y(), c.z() + .5);
        }
    }

    private static void fires(GameTestHelper game, int rotation, int until, int least) {
        Device drawn = Devices.get("railgun", Map.of());
        Yard yard = new Yard(game);
        List<Gun> guns = new ArrayList<>();
        for (int i = 0; i < GUNS; i++) {
            // the slug flies away from the gun: the longer way to the wall is before it
            int back = 1 + i;
            Cell origin = switch (rotation) {
                case 0 -> new Cell(back, 1, 1 + APART * i);
                case 90 -> new Cell(1 + APART * i, 1, back);
                case 180 -> new Cell(22 - i, 1, 1 + APART * i);
                default -> new Cell(1 + APART * i, 1, 22 - i);
            };
            yard.build(DeviceTests.drawn(drawn, origin, rotation));
            guns.add(new Gun(drawn, origin, rotation));
        }
        game.onEachTick(() -> {
            int tick = (int) game.getTick();
            for (Gun gun : guns) {
                if (tick == 10) gun.stood = yard.drawn(gun.low, gun.high);
                if (tick >= 20 && tick % HAMMER == 0 && tick < until - 200) game.useBlock(Yard.pos(gun.at.apply("button")));
            }
            List<PrimedTnt> lit = new ArrayList<>();
            game.getLevel().getEntities(EntityTypeTest.forClass(PrimedTnt.class), t -> true, lit);
            for (Gun gun : guns) {
                int charges = 0;
                Cell chamber = gun.at.apply("chamber");
                for (PrimedTnt tnt : lit) {
                    Vec3 is = game.relativeVec(tnt.position());
                    if (is.distanceTo(Gun.middle(chamber)) < 1 && is.y < chamber.y() + 1 && tnt.getFuse() == 2) {
                        charges++;
                        later(tnt);
                    }
                    if (is.distanceTo(gun.slug) < .1 && tnt.getDeltaMovement().length() > 1) {
                        Vec3 v = tnt.getDeltaMovement();
                        double speed = v.dot(gun.ahead);
                        gun.shots.add(new Shot(tick, speed, (v.z * gun.ahead.x - v.x * gun.ahead.z) / speed, tnt.getFuse()));
                    }
                }
                if (charges > 0 && charges != CHARGES) game.fail(charges + " charges, not " + CHARGES + ", at tick " + tick);
            }
            if (tick < until) return;
            double slowest = 999, widest = 0, middle = 0;
            int all = 0, soonest = 999;
            for (Gun gun : guns) {
                same(game, gun.stood, yard.drawn(gun.low, gun.high));
                game.assertTrue(gun.shots.size() >= least, gun.shots.size() + " shots, not " + least);
                for (int i = 0; i < gun.shots.size(); i++) {
                    Shot shot = gun.shots.get(i);
                    all++;
                    slowest = Math.min(slowest, shot.speed);
                    widest = Math.max(widest, Math.abs(shot.aside));
                    middle += Math.abs(shot.aside);
                    if (i > 0) soonest = Math.min(soonest, shot.tick - gun.shots.get(i - 1).tick);
                }
            }
            System.out.printf("RAILGUN turned %d: %d shots, %.1f blocks a tick at least, %.5f aside at most and %.5f on average, again after %d ticks, %s%n",
                    rotation, all, slowest, widest, middle / all, soonest, guns.getFirst().shots.getFirst());
            game.assertTrue(slowest >= FAST, "only " + slowest + " blocks a tick");
            game.assertTrue(middle / all <= STRAIGHT && widest <= WIDE, middle / all + " aside for each block ahead, " + widest + " at most");
            game.succeed();
        });
    }

    /**
     * The game moves the slug in the very tick it is hit in, so nobody sees its speed. Shortly before, this puts the same charge in
     * anew: it has its turn after the slug then, and the slug still lies there with the whole push when the tick is over.
     */
    private static void later(PrimedTnt tnt) {
        PrimedTnt same = new PrimedTnt(tnt.level(), tnt.getX(), tnt.getY(), tnt.getZ(), null);
        same.setDeltaMovement(tnt.getDeltaMovement());
        same.setFuse(tnt.getFuse());
        tnt.level().addFreshEntity(same);
        tnt.discard();
    }

    private static void same(GameTestHelper game, String stood, String stands) {
        if (stood.equals(stands)) return;
        List<String> was = List.of(stood.split("\n")), is = List.of(stands.split("\n"));
        List<String> gone = was.stream().filter(b -> !is.contains(b)).toList();
        game.fail("the gun is not as it was: " + gone.size() + " blocks, " + gone.stream().limit(5).toList());
    }

    @GameTest(structure = "mcb-gametest:tower", maxTicks = 1_100)
    public void east(GameTestHelper game) {
        fires(game, 0, 1_000, 5);
    }

    @GameTest(structure = "mcb-gametest:tower", maxTicks = 1_100)
    public void south(GameTestHelper game) {
        fires(game, 90, 1_000, 5);
    }

    @GameTest(structure = "mcb-gametest:tower", maxTicks = 1_100)
    public void west(GameTestHelper game) {
        fires(game, 180, 1_000, 5);
    }

    @GameTest(structure = "mcb-gametest:tower", maxTicks = 1_100)
    public void north(GameTestHelper game) {
        fires(game, 270, 1_000, 5);
    }
}
