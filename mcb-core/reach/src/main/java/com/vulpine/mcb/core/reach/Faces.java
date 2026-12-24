package com.vulpine.mcb.core.reach;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Face geometry on cell-local boxes. */
final class Faces {
    private static final double EPS = 1e-6;

    private Faces() {}

    /**
     * Do the boxes reaching the cell's face cover the square [lo,hi] x [lo,hi] of it? Exact by
     * coordinate compression: every elementary rectangle of the square must lie in some box.
     */
    static boolean covers(List<Box3> boxes, Face face, double lo, double hi) {
        return covers(boxes, face, lo, hi, lo, hi);
    }

    /** What a block that needs this kind of support asks of the face (vanilla {@code SupportType}). */
    static boolean supports(List<Box3> boxes, Face face, BlockShapes.Support support) {
        double rim = 2 / 16.0;
        return switch (support) {
            case FULL -> covers(boxes, face, 0, 1);
            case CENTER -> covers(boxes, face, 7 / 16.0, 9 / 16.0);
            case RIGID -> covers(boxes, face, 0, 1, 0, rim) && covers(boxes, face, 0, 1, 1 - rim, 1)
                && covers(boxes, face, 0, rim, 0, 1) && covers(boxes, face, 1 - rim, 1, 0, 1);
        };
    }

    private static boolean covers(List<Box3> boxes, Face face, double loU, double hiU, double loV, double hiV) {
        int axis = face.axis(), u = axis == 0 ? 1 : 0, v = axis == 2 ? 1 : 2;
        var flush = new ArrayList<Box3>();
        for (Box3 b : boxes) {
            if (face.sign() > 0 ? Math.abs(b.max(axis) - 1) < EPS : Math.abs(b.min(axis)) < EPS) flush.add(b);
        }
        if (flush.isEmpty()) return false;
        var us = cuts(flush, u, loU, hiU);
        var vs = cuts(flush, v, loV, hiV);
        for (int i = 0; i + 1 < us.size(); i++) {
            for (int j = 0; j + 1 < vs.size(); j++) {
                double mu = (us.get(i) + us.get(i + 1)) / 2, mv = (vs.get(j) + vs.get(j + 1)) / 2;
                boolean in = false;
                for (Box3 b : flush) {
                    if (b.min(u) - EPS <= mu && mu <= b.max(u) + EPS && b.min(v) - EPS <= mv && mv <= b.max(v) + EPS) {
                        in = true;
                        break;
                    }
                }
                if (!in) return false;
            }
        }
        return true;
    }

    private static List<Double> cuts(List<Box3> boxes, int axis, double lo, double hi) {
        var set = new TreeSet<Double>();
        set.add(lo);
        set.add(hi);
        for (Box3 b : boxes) {
            if (b.min(axis) > lo && b.min(axis) < hi) set.add(b.min(axis));
            if (b.max(axis) > lo && b.max(axis) < hi) set.add(b.max(axis));
        }
        return new ArrayList<>(set);
    }
}
