package com.vulpine.mcb.body;

/**
 * A Riptide trident thrown at a foe too far to walk to in a hurry: from water, or anywhere in the rain, it carries the body
 * into the foe, whom the spin strikes on contact. This looks for the throw that hits, by flying each one tick by tick
 * over the terrain with the game's own numbers, and leaves alone one whose miss would end in lava or a long fall.
 */
public final class Surge {
    /** Nearer than this a body is there on foot before it has drawn. */
    public static final double NEAR = 6;
    /** Ticks the trident is drawn before it is let go; the game asks for 10. */
    public static final int DRAW = 11;
    /** Ticks the body spins, and strikes what it touches. */
    private static final int SPIN = 20;
    /** How long a throw that hits nobody is followed, and how far it may come down from its top. */
    private static final int LONGEST = 80;
    private static final double MISS_FALL = 6;
    private static final int STEEPEST = -50, LOWEST = 20;
    /** The box of a spinning body, half its width and its height, and how much of it has to meet the foe up and down. */
    private static final double HALF = .3, TALL = .6, SURE = .25;
    private static final double LIFT = 1.2, GRAVITY = .08, FALL_DRAG = .98, AIR_DRAG = .91, WATER_DRAG = .8, WATER_TOP = 8 / 9.0;
    /** Pieces a tick's move is looked at in, blocks. */
    private static final double PIECE = .4;

    /** The body: its feet, its speed along the line to the foe and up, and whether it stands on the ground. */
    public record From(double x, double y, double z, double along, double vy, boolean grounded) { }

    /**
     * The foe, seen along the unit line (ux, uz) to it.
     *
     * @param gap   blocks from the body's middle to its middle
     * @param rise  its feet over the body's
     * @param half  half its width
     * @param step  blocks a tick it moves off along the line, less than 0 when it comes in
     */
    public record Foe(double ux, double uz, double gap, double rise, double half, double height, double step) { }

    /** The look that hits, degrees down, and the ticks to the hit. */
    public record Throw(double pitch, int ticks) { }

    private Surge() { }

    /** The quickest throw that hits, or null for none. */
    public static Throw plan(RouteGeometry geometry, From from, Foe foe, int level) {
        if (level <= 0 || foe.gap < NEAR) return null;
        Throw best = null;
        double off = Double.POSITIVE_INFINITY;
        for (int pitch = STEEPEST; pitch <= LOWEST; pitch++) {
            var flight = new Flight(geometry, from, foe, pitch, level);
            int hit = flight.hit();
            if (hit < 0 || best != null && hit > best.ticks || best != null && hit == best.ticks && flight.off >= off) continue;
            if (!new Flight(geometry, from, foe, pitch, level).missIsSafe()) continue;
            best = new Throw(pitch, hit);
            off = flight.off;
        }
        return best;
    }

    /** One throw in the air. */
    private static final class Flight {
        private final RouteGeometry geometry;
        private final From from;
        private final Foe foe;
        private double at, y, v, vy, top;
        /** How far the body's middle passes over or under the foe's where they meet. */
        private double off;

        Flight(RouteGeometry geometry, From from, Foe foe, double pitch, int level) {
            this.geometry = geometry;
            this.from = from;
            this.foe = foe;
            double strength = 3 * (1 + level) / 4.0, rad = Math.toRadians(pitch);
            v = from.along + Math.cos(rad) * strength;
            vy = from.vy - Math.sin(rad) * strength;
            y = from.y;
            if (from.grounded) y += open(0, y, LIFT) ? LIFT : 0;
            top = y;
        }

        /** The ticks to the hit, or -1: a wall, or past it. */
        int hit() {
            for (int tick = 1; tick <= SPIN; tick++) {
                double x0 = at, y0 = y, mark = foe.gap + foe.step * tick;
                if (!move()) return -1;
                int pieces = pieces(at - x0, y - y0);
                for (int i = 0; i <= pieces; i++) {
                    double x = x0 + (at - x0) * i / pieces, feet = y0 + (y - y0) * i / pieces - from.y;
                    if (Math.abs(mark - x) > foe.half + HALF) continue;
                    if (Math.min(feet + TALL, foe.rise + foe.height) - Math.max(feet, foe.rise) < Math.min(SURE, foe.height / 2)) continue;
                    off = Math.abs(feet + TALL / 2 - foe.rise - foe.height / 2);
                    return tick;
                }
                if (at > mark + foe.half + HALF) return -1;
            }
            return -1;
        }

        /** Whether it comes down somewhere a body may, when the foe is not there. */
        boolean missIsSafe() {
            for (int tick = 0; tick < LONGEST; tick++) {
                boolean free = move();
                double x = x(at), z = z(at);
                if (geometry.touchesHazard(x, z, y, y + TALL)) return false;
                if (wet() && vy <= 0) return true;
                top = Math.max(top, y);
                if (!free && vy <= 0 && geometry.footing(x, z, y, y - 1).corners() > 0) return top - y <= MISS_FALL;
                if (top - y > MISS_FALL && !waterUnder(x, z)) return false;
            }
            return false;
        }

        private boolean waterUnder(double x, double z) {
            for (double down = y; down > y - MISS_FALL * 2; down--) if (geometry.wetAt(x, down, z)) return true;
            return false;
        }

        /** One tick of the game's travel; false when a block stopped the body, which then goes on along what is open. */
        private boolean move() {
            boolean water = wet();
            double dx = v, dy = vy;
            int pieces = pieces(dx, dy);
            boolean free = true;
            for (int i = 0; i < pieces; i++) {
                if (open(at, y + dy / pieces, 0)) y += dy / pieces;
                else { dy = vy = 0; free = false; }
                if (open(at + dx / pieces, y, 0)) at += dx / pieces;
                else { dx = v = 0; free = false; }
            }
            v *= water ? WATER_DRAG : AIR_DRAG;
            vy = water ? vy * WATER_DRAG - GRAVITY / 16 : (vy - GRAVITY) * FALL_DRAG;
            return free;
        }

        /** Whether the body fits at that place of the line, and in the room over it. */
        private boolean open(double along, double feet, double over) {
            return !geometry.blocked(x(along), z(along), feet, feet + TALL + over);
        }

        private boolean wet() { return geometry.wetAt(x(at), y, z(at)) && y - Math.floor(y) < WATER_TOP; }

        private double x(double along) { return from.x + foe.ux * along; }

        private double z(double along) { return from.z + foe.uz * along; }

        private static int pieces(double dx, double dy) {
            return Math.max(1, (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) / PIECE));
        }
    }
}
