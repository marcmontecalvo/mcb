package com.vulpine.mcb.lab;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The in-game viewing aid, as points (pure; {@link NaturalRun} sends them as dust). Each body publishes the stance it
 * heads for and the block it works on as tags on its player ({@code mcb_mark_stance=x,y,z}, {@code mcb_mark_block=x,y,z};
 * mcb-body's BodyMarks writes them): the lab reads the convention, not the class, and stays independent of that mod.
 * A green ring and a short beam at each stance, a yellow outline round each block; with no stance published anywhere, the
 * session's own goal.
 */
final class NaturalMarks {
    static final String STANCE = "mcb_mark_stance=", BLOCK = "mcb_mark_block=";
    static final Marks NONE = new Marks(null, null);
    static final double STANCE_RADIUS = 0.6;
    private static final int RING_POINTS = 24, STANCE_BEAM = 4, GOAL_BEAM = 24;

    record Cell(int x, int y, int z) { }

    /** Either cell may be null. */
    record Marks(Cell stance, Cell block) { }

    /** The session's goal: its centre and the radius that counts as arrived. */
    record Goal(double x, double y, double z, double radius) { }

    /** One dust point: green ({@code goal}) for a stance or the goal, yellow for a block's outline. */
    record Dot(double x, double y, double z, boolean goal) { }

    private NaturalMarks() { }

    /** What one player publishes; anything that is not a well-formed mark tag is ignored. */
    static Marks parse(Collection<String> tags) {
        Cell stance = null, block = null;
        for (String tag : tags) {
            if (tag.startsWith(STANCE)) stance = cell(tag.substring(STANCE.length()), stance);
            else if (tag.startsWith(BLOCK)) block = cell(tag.substring(BLOCK.length()), block);
        }
        return stance == null && block == null ? NONE : new Marks(stance, block);
    }

    private static Cell cell(String text, Cell otherwise) {
        String[] part = text.split(",", -1);
        if (part.length != 3) return otherwise;
        try {
            return new Cell(Integer.parseInt(part[0]), Integer.parseInt(part[1]), Integer.parseInt(part[2]));
        } catch (NumberFormatException bad) {
            return otherwise;
        }
    }

    /** The points to draw for these bodies' marks; {@code goal} (may be null) is shown while no body has a stance. */
    static List<Dot> dots(List<Marks> bodies, Goal goal) {
        var out = new ArrayList<Dot>();
        boolean stanced = false;
        for (var marks : bodies) {
            if (marks.stance() != null) {
                stanced = true;
                var s = marks.stance();
                ring(out, s.x() + 0.5, s.y(), s.z() + 0.5, STANCE_RADIUS, STANCE_BEAM);
            }
            if (marks.block() != null) outline(out, marks.block());
        }
        if (!stanced && goal != null) ring(out, goal.x(), goal.y(), goal.z(), goal.radius(), GOAL_BEAM);
        return out;
    }

    private static void ring(List<Dot> out, double x, double y, double z, double radius, int beam) {
        for (int k = 0; k < RING_POINTS; k++) {
            double angle = Math.PI * 2 * k / RING_POINTS;
            out.add(new Dot(x + Math.cos(angle) * radius, y + 0.2, z + Math.sin(angle) * radius, true));
        }
        for (int h = 0; h < beam; h += 2) out.add(new Dot(x, y + h, z, true));
    }

    /** The twelve edges of the block, four points each. */
    private static void outline(List<Dot> out, Cell block) {
        for (int e = 0; e < 12; e++) {
            for (int k = 0; k <= 3; k++) {
                double t = k / 3.0;
                double[] p = switch (e / 4) {
                    case 0 -> new double[] {t, e % 2, (e / 2) % 2};
                    case 1 -> new double[] {e % 2, t, (e / 2) % 2};
                    default -> new double[] {e % 2, (e / 2) % 2, t};
                };
                out.add(new Dot(block.x() + p[0], block.y() + p[1], block.z() + p[2], false));
            }
        }
    }
}
