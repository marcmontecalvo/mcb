package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Keeps the bodies of one crew from running into each other. Each has the stretch of air it is in and is about to fly
 * through to itself; nobody takes a stretch that touches another's, so no two are ever in one place.
 */
final class Traffic {
    /** How far ahead of a flying body its stretch goes; what is beyond it is still anyone's. */
    private static final double AHEAD = 3;
    /** A shorter stretch than this is no use: a body flies half a block a tick. */
    private static final double LEAST = 1;
    private static final double WIDTH = 2 * Air.HALF_WIDTH;
    private static final double PIECE = .25;
    /** How near a click may pass by another body. */
    private static final double ROOM = .1;

    private record Stretch(Vec from, Vec to) {
    }

    private final Map<String, Stretch> taken = new HashMap<>();

    /** The body hovers here. */
    void hold(String body, Vec at) {
        taken.put(body, new Stretch(at, at));
    }

    void leave(String body) {
        taken.remove(body);
    }

    long others(String body) {
        return taken.size() - (taken.containsKey(body) ? 1 : 0);
    }

    /** Takes the next stretch of a straight flight; false, and the body is to stop where it is, when someone is there. */
    boolean advance(String body, Vec at, Vec to) {
        double length = at.distance(to);
        for (double ahead : new double[] {AHEAD, LEAST}) {
            Vec end = length <= ahead ? to : between(at, to, ahead / length);
            if (free(body, at, end)) {
                taken.put(body, new Stretch(at, end));
                return true;
            }
        }
        hold(body, at);
        return false;
    }

    /** Whether the body could fly this line as the others are now. One it is already inside of does not count: it has to get out. */
    boolean free(String body, Vec from, Vec to) {
        Stretch own = taken.get(body);
        for (Map.Entry<String, Stretch> other : taken.entrySet()) {
            if (!other.getKey().equals(body) && touch(from, to, other.getValue()) && (own == null
                    || !meets(other.getValue().from, other.getValue().to, own.from, WIDTH, Air.HEIGHT))) {
                return false;
            }
        }
        return true;
    }

    /** Whether a block in this cell would be where another body is or is about to be. */
    boolean fills(String body, Cell cell) {
        for (Map.Entry<String, Stretch> other : taken.entrySet()) {
            if (!other.getKey().equals(body) && crosses(other.getValue().from, other.getValue().to,
                    new Vec(cell.x() - Air.HALF_WIDTH, cell.y() - Air.HEIGHT, cell.z() - Air.HALF_WIDTH),
                    new Vec(cell.x() + 1 + Air.HALF_WIDTH, cell.y() + 1, cell.z() + 1 + Air.HALF_WIDTH))) {
                return true;
            }
        }
        return false;
    }

    /** Whether another body is between the eye and the middle of the cell: a click would meet it instead. */
    boolean hides(String body, Vec eye, Cell cell) {
        return hides(body, eye, cell, other -> true);
    }

    /** The same for only some of the others. */
    boolean hides(String body, Vec eye, Cell cell, Predicate<String> which) {
        Vec middle = new Vec(cell.x() + .5, cell.y() + .5, cell.z() + .5);
        for (Map.Entry<String, Stretch> other : taken.entrySet()) {
            Vec at = other.getValue().from;
            if (!other.getKey().equals(body) && which.test(other.getKey()) && crosses(eye, middle,
                    new Vec(at.x() - Air.HALF_WIDTH - ROOM, at.y() - ROOM, at.z() - Air.HALF_WIDTH - ROOM),
                    new Vec(at.x() + Air.HALF_WIDTH + ROOM, at.y() + Air.HEIGHT + ROOM,
                            at.z() + Air.HALF_WIDTH + ROOM))) {
                return true;
            }
        }
        return false;
    }

    private static boolean touch(Vec from, Vec to, Stretch other) {
        for (int axis = 0; axis < 3; axis++) {
            double size = axis == 1 ? Air.HEIGHT : WIDTH;
            if (Math.min(from.get(axis), to.get(axis)) - size >= Math.max(other.from.get(axis), other.to.get(axis))
                    || Math.max(from.get(axis), to.get(axis)) + size
                            <= Math.min(other.from.get(axis), other.to.get(axis))) {
                return false;
            }
        }
        // The shorter line in pieces, each grown by half of one: a little more than it takes up, never less.
        int pieces = (int) Math.ceil(other.from.distance(other.to) / PIECE);
        for (int i = 0; i <= pieces; i++) {
            Vec at = pieces == 0 ? other.from : between(other.from, other.to, (double) i / pieces);
            double more = pieces == 0 ? 0 : PIECE / 2;
            if (meets(from, to, at, WIDTH + more, Air.HEIGHT + more)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a body on the line comes as near as {@code width} and {@code height} to one at {@code at}. */
    private static boolean meets(Vec from, Vec to, Vec at, double width, double height) {
        return crosses(from, to, new Vec(at.x() - width, at.y() - height, at.z() - width),
                new Vec(at.x() + width, at.y() + height, at.z() + width));
    }

    /** Whether the line goes through the inside of the box. */
    private static boolean crosses(Vec from, Vec to, Vec min, Vec max) {
        double enter = 0;
        double leave = 1;
        for (int axis = 0; axis < 3; axis++) {
            double low = min.get(axis) + 1e-6;
            double high = max.get(axis) - 1e-6;
            double at = from.get(axis);
            double by = to.get(axis) - at;
            if (Math.abs(by) < 1e-12) {
                if (at <= low || at >= high) {
                    return false;
                }
                continue;
            }
            double first = (low - at) / by;
            double second = (high - at) / by;
            enter = Math.max(enter, Math.min(first, second));
            leave = Math.min(leave, Math.max(first, second));
            if (enter > leave) {
                return false;
            }
        }
        return true;
    }

    private static Vec between(Vec from, Vec to, double t) {
        return new Vec(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t,
                from.z() + (to.z() - from.z()) * t);
    }
}
