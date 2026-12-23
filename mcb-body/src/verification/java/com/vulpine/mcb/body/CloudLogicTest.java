package com.vulpine.mcb.body;

import com.vulpine.mcb.body.CloudLogic.Cloud;
import java.util.List;

/** When a body stands in a damaging cloud, and where the clouds it has to leave are. */
public final class CloudLogicTest {
    private static void check(boolean yes, String label) {
        if (!yes) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        Cloud breath = new Cloud(10, 64, 10, 3);

        check(CloudLogic.touches(10, 64, 10, breath, 0), "the middle of a cloud is inside it");
        check(CloudLogic.touches(13.2, 64, 10, breath, 0), "the body's own half width reaches into the cloud");
        check(!CloudLogic.touches(13.5, 64, 10, breath, 0), "past the edge is outside");
        check(CloudLogic.touches(13.5, 64, 10, breath, 0.5), "a margin widens the edge");

        check(CloudLogic.touches(10, 63, 10, breath, 0), "a cloud at chest height still hurts");
        check(!CloudLogic.touches(10, 60, 10, breath, 0), "a cloud overhead does not");
        check(!CloudLogic.touches(10, 65, 10, breath, 0), "a cloud under the feet does not");

        check(CloudLogic.leaving(10, 64, 10, List.of(), false).isEmpty(), "no clouds, nothing to leave");
        check(CloudLogic.leaving(20, 64, 10, List.of(breath), false).isEmpty(), "a cloud elsewhere is ignored");
        check(CloudLogic.leaving(10, 64, 10, List.of(breath), false).size() == 1, "standing in one starts the escape");

        double edge = 10 + 3 + CloudLogic.HALF_WIDTH + CloudLogic.CLEAR / 2;
        check(CloudLogic.leaving(edge, 64, 10, List.of(breath), false).isEmpty(), "just outside does not start it");
        check(CloudLogic.leaving(edge, 64, 10, List.of(breath), true).size() == 1,
                "but one already leaving goes on until it is clear, since a cloud can grow");

        Cloud next = new Cloud(15, 64, 10, 3);
        List<double[]> centres = CloudLogic.leaving(12.5, 64, 10, List.of(breath, next), false);
        check(centres.size() == 2, "both of two overlapping clouds are left");
        Cloud beside = new Cloud(17, 64, 10, 3);
        check(CloudLogic.leaving(12, 64, 10, List.of(breath, beside), false).size() == 2,
                "a neighbour within reach counts, so the way out of one is not into the other");

        boolean[] safe = {true, true, true, true, true, true, true, true};
        List<double[]> dead = CloudLogic.leaving(10, 64, 10, List.of(breath), false);
        check(EscapeLogic.heading(10, 10, dead, safe, -1) >= 0, "dead centre still has a way out");
        System.out.println("CloudLogicTest ok");
    }
}
