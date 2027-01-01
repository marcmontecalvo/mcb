package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Pose;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The node the planner starts from: the stance the body really rests on, not just the cell
 * under its centre. Each rule below exists because a run stood in that spot and every plan from
 * the naive start was refused ("unreachable, 0 expanded") until the build stalled.
 */
final class StartNode {
    /** Half the body width less a hair, so a hitbox edge exactly on a block line touches one column. */
    private static final double REACH = 0.3 - 1e-6;

    private StartNode() { }

    static Node of(Pose pose, Condition body, RouteGeometry g) {
        Node node = stance(pose, g);
        if (standable(g, node)) return node;
        int cx = (int) Math.floor(pose.x()), cz = (int) Math.floor(pose.z());
        Node feet = new Node(cx, Math.floor(pose.y()), cz);
        // Inside a ladder or scaffolding column the planner climbs from the feet cell; the water
        // surface a block lower would put the start inside the column's floor.
        if (g.climbable(point(feet))) return feet;
        // Only when no block holds the body: a body on a pond rim with its centre over the water
        // already returned the rim column above. The planner lifts a wet start itself.
        if (body.inWater()) return feet;
        return node;
    }

    private static Node stance(Pose pose, RouteGeometry g) {
        // Quarter-pixel heights: lily pads (3/32), carpet and slabs rest off the half-block lattice,
        // and rounding to the block left the start with no floor (trapped on a lily pad).
        double h = Math.rint(pose.y() * 64) / 64;
        int cx = (int) Math.floor(pose.x()), cz = (int) Math.floor(pose.z());
        Node centre = new Node(cx, h, cz);
        if (standable(g, centre)) return centre;

        Set<Node> touched = new LinkedHashSet<>();
        for (double ox : new double[] {-REACH, REACH}) {
            for (double oz : new double[] {-REACH, REACH}) {
                touched.add(new Node((int) Math.floor(pose.x() + ox), h, (int) Math.floor(pose.z() + oz)));
            }
        }
        touched.remove(centre);
        Optional<Node> rested = nearest(pose, g, touched, 0);
        if (rested.isPresent()) return rested.get();

        // A stair's low step is not a stance (its high half is in the body's column): plan from the
        // stair top, half a block up, a plain step.
        Node top = new Node(cx, h + 0.5, cz);
        if (standable(g, top)) return top;
        // Feet on a neighbour's low step with the centre over a stair's high half: the stance is
        // half a block down.
        Node low = new Node(cx, h - 0.5, cz);
        if (standable(g, low)) return low;
        // A sliver of a neighbouring stair's low step whose high half fills that column.
        Optional<Node> stair = nearest(pose, g, touched, 0.5);
        if (stair.isPresent()) return stair.get();
        // The low step with something over its high half, and the middle of the body over nothing: the floor beside, half a block down.
        Optional<Node> beneath = h - Math.floor(h) == 0.5 ? nearest(pose, g, touched, -0.5) : Optional.empty();
        if (beneath.isPresent()) return beneath.get();
        // On the rim of a hopper, with the bowl under the centre: its floor is the stance, a step down.
        Node bowl = new Node(cx, h - HOPPER_RIM, cz);
        if (h == Math.floor(h) && standable(g, bowl)) return bowl;
        // or the rim of the hopper beside, with the centre over a gap
        Optional<Node> beside = h == Math.floor(h) ? nearest(pose, g, touched, -HOPPER_RIM) : Optional.empty();
        if (beside.isPresent()) return beside.get();
        // On a hanging scaffold's bottom plate (2/16 up) the body rests at no floor of any column; the
        // planner stands it in the scaffold's own cell, at the cell's integer height.
        if (h - Math.floor(h) == PLATE) {
            touched.add(centre);
            Set<Node> cells = new LinkedHashSet<>();
            for (Node c : touched) cells.add(new Node(c.x(), Math.floor(h), c.z()));
            Optional<Node> plate = nearest(pose, cells, n -> hanging(g, n));
            if (plate.isPresent()) return plate.get();
        }
        // By a hair on the edge of a slab with a wall's post on it, the middle of the body over the floor a block lower: it
        // only has to step off (live tower, December 30: boxed in, it was sent home).
        Node under = new Node(cx, h - 1, cz);
        if (standable(g, under) && g.clear(pose.x(), pose.z(), h, h + 1.8)) return under;
        // On the edge of a floor outside its railing (iron bars, panes: a block high, unlike a fence), with the rail in
        // the only column that holds the body up: the planner lets it hop onto the rail.
        touched.add(centre);
        Optional<Node> railing = nearest(pose, touched, n -> standable(g, new Node(n.x(), n.y() + 1, n.z())));
        if (railing.isPresent()) return railing.get();
        // Between a wall and a chain hung as a railing: it is no way over the wall, and up on the chain in one hop.
        if (h == Math.floor(h)) return nearest(pose, g, touched, CHAIN).orElse(centre);
        // On a lantern, a pot, a pickle: nothing a body has room on by itself. It steps down to the floor beside, which need not be under it.
        if (h - Math.floor(h) == PLATE) return centre;
        Set<Node> round = new LinkedHashSet<>();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) round.add(new Node(cx + dx, Math.floor(h), cz + dz));
        return nearest(pose, g, round, 0).orElse(centre);
    }

    /** The top of a chain that lies on its side is 19/32 up. */
    private static final double CHAIN = 19.0 / 32;

    /** The floor of a hopper is 5/16 under its rim. */
    static final double HOPPER_RIM = 5.0 / 16;

    /** A scaffold's bottom plate is 2/16 above its cell. */
    private static final double PLATE = 2.0 / 16;

    /** Scaffolding with the bottom plate the world gave it ({@code bottom=true}); no state means no plate. */
    private static boolean hanging(RouteGeometry g, Node n) {
        return g.scaffoldPlate(point(n));
    }

    /** The standable column among {@code columns} (raised by {@code lift}) nearest the feet, ties by x then z. */
    private static Optional<Node> nearest(Pose pose, RouteGeometry g, Set<Node> columns, double lift) {
        Set<Node> raised = new LinkedHashSet<>();
        for (Node c : columns) raised.add(new Node(c.x(), c.y() + lift, c.z()));
        return nearest(pose, raised, n -> standable(g, n));
    }

    /** The node among {@code nodes} that {@code keep} accepts nearest the feet, ties by x then z. */
    private static Optional<Node> nearest(Pose pose, Set<Node> nodes, Predicate<Node> keep) {
        return nodes.stream()
            .filter(keep)
            .min(Comparator.comparingDouble((Node c) -> Math.hypot(c.x() + 0.5 - pose.x(), c.z() + 0.5 - pose.z()))
                .thenComparingInt(Node::x).thenComparingInt(Node::z));
    }

    private static boolean standable(RouteGeometry g, Node n) {
        return g.standable(point(n));
    }

    private static RouteMotor.Point point(Node n) {
        return new RouteMotor.Point(n.x(), n.y(), n.z());
    }
}
