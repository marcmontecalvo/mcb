package com.vulpine.mcb.body;

import com.vulpine.mcb.body.WindPush.Fate;
import com.vulpine.mcb.body.WindPush.Foe;
import com.vulpine.mcb.body.WindPush.Landing;
import com.vulpine.mcb.body.WindPush.Vec;
import com.vulpine.mcb.body.WindPush.World;
import java.util.List;
import java.util.Map;

/**
 * The wind charge thrown at a foe: the knock the game's burst gives, where to aim it, the lead, how far the foe flies and
 * into what, and when a swelling creeper is worth one (COMBAT_ABILITIES_2026-12-18 section 3.3).
 */
public final class WindPushTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static boolean near(double a, double b, double slack) { return Math.abs(a - b) <= slack; }

    /** The mobs' measures: half width, height, eye. */
    private static Foe creeper(double x, double z) { return new Foe(x, 0, z, 0, 0, .3, 1.7, 1.445, 0, 0, true); }

    private static Foe zombie(double x, double z) { return new Foe(x, 0, z, 0, 0, .3, 1.95, 1.74, 0, 0, true); }

    /** Level ground at 0 under a floor that ends at x = {@code edge}, {@code depth} deep past it (infinite: the void). */
    private static World ledge(double edge, double depth, double half, boolean lava) {
        return new World() {
            @Override public boolean free(double x, double y, double z) { return !(x - half < edge && y < 0) && y >= -depth; }
            @Override public boolean lava(double x, double y, double z) { return lava && x > edge && y < -.5; }
            @Override public double bottom() { return -100; }
        };
    }

    private static World flat() { return ledge(1e9, 1, .3, false); }

    private static void knock() {
        // ServerExplosion.hurtEntities with the wind charge's radius 1.2 and knockback 1.22, on a creeper's near side
        Vec v = WindPush.knock(new Vec(-.3, 1.2, 0), 0, 0, 0, 1.445, 0);
        check(near(v.x(), .457, .01) && near(v.y(), .373, .01) && near(v.z(), 0, 1e-9), "at 1.2 up: " + v);
        check(WindPush.knock(new Vec(-.3, 2.4, 0), 0, 0, 0, 1.445, 0).equals(Vec.ZERO), "past twice the radius: nothing");
        Vec half = WindPush.knock(new Vec(-.3, 1.2, 0), 0, 0, 0, 1.445, .5);
        check(near(half.x(), v.x() / 2, 1e-9) && near(half.y(), v.y() / 2, 1e-9), "resistance halves it: " + half);
        check(WindPush.knock(new Vec(-.3, 1.2, 0), 0, 0, 0, 1.445, 1).equals(Vec.ZERO), "full resistance: nothing");
        // the thrower standing 1.2 from the burst is knocked back itself, from 2.4 on it is not
        Vec self = WindPush.knock(new Vec(1.2, .9, 0), 0, 0, 0, 1.62, 0);
        check(self.x() < -.3 && self.x() > -.45, "the thrower's own share: " + self);
        check(WindPush.knock(new Vec(2.41, .9, 0), 0, 0, 0, 1.62, 0).equals(Vec.ZERO), "2.4 off: none");
    }

    /** A charge flying along +x that bursts {@code h} up the near side of something at the origin. */
    private static WindPush.Shot from(double h, Foe foe) {
        return new WindPush.Shot(new Vec(foe.x() - foe.half(), h, foe.z()), new Vec(foe.x(), foe.y(), foe.z()), 1, -90, 0);
    }

    private static void struck() {
        // the charge itself hits first, for a point: LivingEntity.knockback at .4 the way it flies and .4 up, then its burst
        Foe still = creeper(0, 0);
        Vec burst = WindPush.knock(new Vec(-.3, 1.2, 0), 0, 0, 0, 1.445, 0), all = WindPush.struck(from(1.2, still), still, 1);
        check(near(all.x(), burst.x() + .4, 1e-6) && near(all.y(), burst.y() + .4, 1e-6) && near(all.z(), 0, 1e-6), "the hit and the burst: " + all);
        // the hit goes along the charge's flight, on whatever side it lands
        Vec aside = WindPush.struck(new WindPush.Shot(new Vec(-.3, 1.2, 0), Vec.ZERO, 1, 0, 0), still, 1);
        check(near(aside.x(), burst.x(), 1e-6) && near(aside.z(), .4, 1e-6), "along the flight: " + aside);
        // it halves the foe's own step; a foe that was struck a moment ago takes the burst alone, on top of its step
        var walker = new Foe(0, 0, 0, -.2, 0, .3, 1.7, 1.445, 0, 0, true);
        check(near(WindPush.struck(from(1.2, walker), walker, 1).x(), all.x() - .2 * .546 / 2, 1e-3), "half its own step");
        var sore = new Foe(0, 0, 0, -.2, 0, .3, 1.7, 1.445, 0, 0, false);
        check(near(WindPush.struck(from(1.2, sore), sore, 1).x(), burst.x() - .2 * .546, 1e-3), "the burst alone");
        check(near(WindPush.struck(from(1.2, sore), sore, 1).y(), burst.y(), 1e-6), "and no hop");
        // one in the air (just knocked back by a blow) keeps its way and its rise, and the hit does not lift it
        var thrown = new Foe(0, .5, 0, .3, 0, .3, 1.7, 1.445, 0, 0, true, .2);
        Vec off = WindPush.struck(from(1.7, thrown), thrown, 1), push = WindPush.knock(new Vec(-.3, 1.7, 0), 0, .5, 0, 1.445, 0);
        check(near(off.x(), .3 * .91 / 2 + .4 + push.x(), 1e-3) && near(off.y(), .2 + push.y(), 1e-6), "in the air: " + off);
        // one that stands firm against blows still takes the burst; a lesser throw scales both and not its step
        var firm = new Foe(0, 0, 0, 0, 0, .3, 1.7, 1.445, 0, 1, true);
        check(WindPush.struck(from(1.2, firm), firm, 1).equals(burst), "firm: the burst alone");
        check(near(WindPush.struck(from(1.2, still), still, .8).x(), all.x() * .8, 1e-6), "four fifths of it");
    }

    private static void aim() {
        // of a creeper's near side, the height that carries it furthest over level ground
        Foe foe = creeper(0, 0);
        double h = WindPush.aimHeight(foe);
        double fly = WindPush.fly(flat(), 0, 0, 0, WindPush.struck(from(h, foe), foe, 1)).flew();
        check(h > .3 && h < 1.4, "a creeper is hit on the body, not at its feet: " + h);
        check(fly > 4.5 && fly < 6.5, "it flies about five blocks: " + fly);
        for (double other : new double[] {.1, .4, .7, 1, 1.5}) {
            double less = WindPush.fly(flat(), 0, 0, 0, WindPush.struck(from(other, foe), foe, 1)).flew();
            check(less <= fly + 1e-9, "no height beats the aim: " + other + " flies " + less);
        }
        check(WindPush.aimHeight(new Foe(0, 0, 0, 0, 0, .7, .9, .65, 0, 0, true)) < .8, "a spider low down");
    }

    private static void lead() {
        // standing still, both: the charge goes straight at the near side and is there in the ticks its speed takes
        var eye = new Vec(0, 1.62, 0);
        var shot = WindPush.aim(eye, Vec.ZERO, creeper(3, 0));
        check(shot != null && near(shot.burst().x(), 2.7, .01) && near(shot.burst().z(), 0, .01), "at the near side: " + shot);
        check(near(shot.ticks(), Math.hypot(2.7, 1.62 - shot.burst().y()) / 1.5, .05), "at 1.5 blocks a tick: " + shot);
        // on the diagonal the box's corner is nearer than its half width
        var corner = WindPush.aim(eye, Vec.ZERO, creeper(3, 3));
        check(near(corner.burst().x(), 2.7, .01) && near(corner.burst().z(), 2.7, .01), "the corner: " + corner);
        // the thrower's motion is added to the charge's and the foe walks on: flown out, it still meets the near side
        for (double[] m : new double[][] {{.28, 0, 0, 0}, {-.28, .1, 0, 0}, {0, 0, 0, .12}, {.2, -.2, -.23, .1}, {0, .28, .12, -.12}}) {
            var own = new Vec(m[0], 0, m[1]);
            var foe = new Foe(3, 0, 1, m[2], m[3], .3, 1.7, 1.445, 0, 0, true);
            var led = WindPush.aim(eye, own, foe);
            double t = led.ticks(), yaw = Math.toRadians(led.yaw()), pitch = Math.toRadians(led.pitch());
            double x = (-Math.sin(yaw) * Math.cos(pitch) * 1.5 + m[0]) * t, z = (Math.cos(yaw) * Math.cos(pitch) * 1.5 + m[1]) * t;
            double y = 1.62 - Math.sin(pitch) * 1.5 * t;
            check(near(x, led.burst().x(), .01) && near(y, led.burst().y(), .01) && near(z, led.burst().z(), .01), "it meets the aim: " + led);
            check(near(led.burst().x() - (3 + m[2] * t), led.burst().x() - led.at().x(), .01), "the foe where it will be: " + led);
        }
        check(WindPush.aim(eye, Vec.ZERO, new Foe(3, 0, 0, 2, 0, .3, 1.7, 1.445, 0, 0, true)) == null, "one faster than the charge is not met");
        // in the body's own box there is no near side: thrown at its middle
        check(WindPush.aim(eye, Vec.ZERO, creeper(.1, 0)) != null, "a foe on top of the body");
    }

    private static void flight() {
        Vec knock = new Vec(.45, .37, 0);
        Landing on = WindPush.fly(flat(), 0, 0, 0, knock);
        check(on.fate() == Fate.NONE && near(on.down(), 0, .1), "level ground: it lands beside " + on);
        // off a ledge: into the void, into lava, onto the floor of a deep shaft, onto that of a shallow one
        check(WindPush.fly(ledge(1, 1e9, .3, false), 0, 0, 0, knock).fate() == Fate.VOID, "the void");
        check(WindPush.fly(ledge(1, 3, .3, true), 0, 0, 0, knock).fate() == Fate.LAVA, "lava");
        Landing drop = WindPush.fly(ledge(1, 12, .3, false), 0, 0, 0, knock);
        check(drop.fate() == Fate.DROP && near(drop.down(), 12, .1), "a 12-block drop: " + drop);
        Landing ditch = WindPush.fly(ledge(1, 4, .3, false), 0, 0, 0, knock);
        check(ditch.fate() == Fate.NONE && near(ditch.down(), 4, .1), "a 4-block ditch is no end: " + ditch);
        // its whole box must leave the edge: one that comes to rest with a foot on it stays
        check(WindPush.fly(ledge(2.6, 1e9, .3, false), 0, 0, 0, knock).fate() == Fate.NONE, "it stops on the edge");
        // a wall in the way stops it short of the drop
        World walled = new World() {
            private final World open = ledge(1, 1e9, .3, false);
            @Override public boolean free(double x, double y, double z) { return open.free(x, y, z) && !(x + .3 > .8 && x - .3 < .9 && y < 3); }
            @Override public boolean lava(double x, double y, double z) { return false; }
            @Override public double bottom() { return open.bottom(); }
        };
        check(WindPush.fly(walled, 0, 0, 0, knock).fate() == Fate.NONE, "a wall holds it");
        check(near(WindPush.fly(flat(), 0, 0, 0, Vec.ZERO).flew(), 0, 1e-9), "no knock, no flight");
        check(WindPush.fly(flat(), 0, 9, 0, Vec.ZERO).down() > 8.9, "from the air it falls to the ground");
    }

    private static void hazards() {
        // thrown from 3 blocks at a zombie standing a block from the edge: over it, at the full knock and at four fifths of it
        var eye = new Vec(-3, 1.62, 0);
        var shot = WindPush.aim(eye, Vec.ZERO, zombie(0, 0));
        check(WindPush.fate(shot, zombie(0, 0), ledge(.6, 1e9, .3, false)) == Fate.VOID, "over the edge");
        check(WindPush.fate(shot, zombie(0, 0), ledge(9, 1e9, .3, false)) == Fate.NONE, "too far from it");
        // one standing still in the lava already burns there: a charge would only throw it out again
        World bath = new World() {
            @Override public boolean free(double x, double y, double z) { return y >= 0; }
            @Override public boolean lava(double x, double y, double z) { return Math.abs(x) < 1.5 && y < 1; }
            @Override public double bottom() { return -64; }
        };
        check(WindPush.fly(bath, 0, 0, 0, Vec.ZERO).fate() == Fate.LAVA, "standing in lava is lying in it");
        check(WindPush.fate(shot, zombie(0, 0), bath) == Fate.NONE, "one in the lava is left there");
        // one that only the full knock carries over is left alone
        double flies = WindPush.fly(flat(), 0, 0, 0, WindPush.struck(shot, zombie(0, 0), 1)).flew();
        check(WindPush.fate(shot, zombie(0, 0), ledge(flies - .35, 1e9, .3, false)) == Fate.NONE, "a hair's breadth is no push");
        // one walking in loses part of the knock to its own steps: over an edge that carries a standing one
        var walker = new Foe(0, 0, 0, -.22, 0, .3, 1.95, 1.74, 0, 0, true);
        var met = WindPush.aim(eye, Vec.ZERO, walker);
        double gets = WindPush.fly(flat(), 0, 0, 0, WindPush.struck(met, zombie(0, 0), WindPush.SURE)).flew();
        World brink = ledge(met.at().x() + gets - .35, 1e9, .3, false);
        check(WindPush.fate(met, zombie(0, 0), brink) == Fate.VOID, "standing, it is carried over");
        check(WindPush.fate(met, walker, brink) == Fate.NONE, "walking in, it is carried less far");
        // struck a moment ago it takes the burst alone and flies less than half as far
        var sore = new Foe(0, 0, 0, 0, 0, .3, 1.95, 1.74, 0, 0, false);
        check(WindPush.fate(shot, sore, ledge(2.6, 1e9, .3, false)) == Fate.NONE, "sore: too far for the burst");
        check(WindPush.fate(shot, zombie(0, 0), ledge(2.6, 1e9, .3, false)) == Fate.VOID, "with the hit it goes over");
        // a foe that resists the knock stays
        check(WindPush.fate(shot, new Foe(0, 0, 0, 0, 0, .3, 1.95, 1.74, 1, 1, true), ledge(.6, 1e9, .3, false)) == Fate.NONE, "it resists");
        // the thrower is not carried off its own ground: with an edge behind it and the burst near, it keeps the charge
        check(!WindPush.stands(new Vec(1.2, 1, 0), 0, 0, 0, 1.62, Vec.ZERO, backEdge(-.35)), "it would step off backwards");
        check(WindPush.stands(new Vec(1.2, 1, 0), 0, 0, 0, 1.62, Vec.ZERO, backEdge(-6)), "room behind it");
        check(WindPush.stands(new Vec(3, 1, 0), 0, 0, 0, 1.62, Vec.ZERO, backEdge(-.35)), "out of the burst nothing moves it");
    }

    /** Level ground that ends at x = {@code edge} on the near side. */
    private static World backEdge(double edge) {
        return new World() {
            @Override public boolean free(double x, double y, double z) { return !(x + .3 > edge && y < 0); }
            @Override public boolean lava(double x, double y, double z) { return false; }
            @Override public double bottom() { return -100; }
        };
    }

    private static void creepers() {
        check(WindPush.fuse(0) == 30 && WindPush.fuse(28) == 2 && WindPush.fuse(40) == 0, "the ticks left of a 30-tick fuse");
        check(WindPush.clear(false) == 6 && WindPush.clear(true) == 7.5, "out of the blast, or out of the range a fuse burns in");
        WindPush.Steps open = (x, z, y, h) -> 0;
        // in the open a fresh fuse is run from, one nearly out is not
        check(WindPush.outruns(.5, 0, .5, 3, .5, 6, 28 * .28, open), "28 ticks: it runs");
        check(!WindPush.outruns(.5, 0, .5, 3, .5, 6, 8 * .28, open), "8 ticks: it does not get there");
        check(WindPush.outruns(.5, 0, .5, 7, .5, 6, 0, open), "already there");
        // walled in on three sides with the creeper in the mouth, there is nowhere to go
        WindPush.Steps alcove = (x, z, y, h) -> {
            int nx = x + EscapeLogic.DX[h], nz = z + EscapeLogic.DZ[h];
            return nx >= 0 && nx <= 2 && nz == 0 ? 0 : null;
        };
        check(!WindPush.outruns(.5, 0, .5, 2.5, .5, 6, 28 * .28, alcove), "walled in");
        // a way out that is not straight away from it counts: round the corner of a wall
        WindPush.Steps corridor = (x, z, y, h) -> {
            int nx = x + EscapeLogic.DX[h], nz = z + EscapeLogic.DZ[h];
            return nx == 0 && nz >= 0 || nz == 0 && nx >= 0 && nx <= 3 ? 0 : null;
        };
        check(WindPush.outruns(.5, 0, .5, 2.5, .5, 6, 28 * .28, corridor), "down the side corridor");
        check(!WindPush.outruns(.5, 0, .5, 2.5, .5, 6, 14 * .28, corridor), "too far round for a short fuse");
        // drops and steps up are cells like the rest: their feet height goes on with the walk
        WindPush.Steps stairs = (x, z, y, h) -> EscapeLogic.DX[h] == -1 && EscapeLogic.DZ[h] == 0 && y == x ? -1 : null;
        check(WindPush.outruns(.5, 0, .5, 3, .5, 6, 28 * .28, stairs), "down the stairs");
    }

    private static void row() {
        var push = new WindPush.Flight(40, "minecraft:creeper", "blast", 2.46, 21, 5.13, 3, 64, 0);
        push.seen(43, 4, 65, 0, 3.4, false);
        push.seen(52, 5.04, 64, 0, 4.51, true);
        push.seen(60, 5.04, 64, 0, 4.9, true);
        check(!push.over(60) && push.over(40 + WindPush.Flight.WATCH), "watched for a while");
        check(push.row().toString().equals("{tick=40, type=minecraft:creeper, why=blast, gap=2.5, fuse=21, reckoned=5.1, flew=2.0, down=0.0, end_gap=4.9}"),
                "a creeper pushed off: " + push.row());
        push.gone(61);
        check(push.over(61) && Boolean.TRUE.equals(push.row().get("gone")) && push.row().get("end_gap").equals(4.9), "gone from there: " + push.row());
        var off = new WindPush.Flight(5, "minecraft:zombie", Fate.VOID.why(), 2, -1, 4, 0, 64, 0);
        off.seen(20, 2, 40, 0, 24, false);
        check(!off.row().containsKey("fuse") && off.row().get("why").equals("void") && off.row().get("down").equals(24.0), "over the edge: " + off.row());
        check(List.of(Fate.LAVA.why(), Fate.DROP.why()).equals(List.of("lava", "drop")), "the fates' names");
        Map<String, Object> never = new WindPush.Flight(1, "t", "blast", 1, 3, 0, 0, 0, 0).row();
        check(never.get("flew").equals(0.0) && never.get("end_gap").equals(1.0), "not seen since: " + never);
    }

    public static void main(String[] args) {
        knock();
        struck();
        aim();
        lead();
        flight();
        hazards();
        creepers();
        row();
        System.out.println("WindPushTest ok");
    }
}
