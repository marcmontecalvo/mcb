package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Pose;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * What a run measured, filled in as bodies act and sampled once per tick.
 *
 * <p>Sampling rule (phase 6): for every body that is in a running job, the tick is exactly one of
 * walking (a goTo ran this tick, also when it only waited: that adds a blocked tick), acting (a
 * break or eat ran this tick, or an instant action - place, use, container, craft, equip - was
 * made this tick and no goTo or timed op ran) or idle. So an instant action costs one acting
 * tick only when nothing else was running, and a goTo requested right after it still reads as
 * walking.
 */
final class Metrics {
    /** Two bodies closer than this many blocks count for the "within 2" tally. */
    static final double CLOSE = 2.0;

    private static final class Counters {
        long walking, acting, idle, blocked;
        double walked;
        int actions;
        final TreeMap<String, Integer> failures = new TreeMap<>();
    }

    private final Map<String, Counters> bodies = new LinkedHashMap<>();
    private double closest = Double.POSITIVE_INFINITY;
    private long ticksWithin2;

    void register(String bodyId) {
        bodies.put(bodyId, new Counters());
    }

    void action(String bodyId) {
        bodies.get(bodyId).actions++;
    }

    void failed(String bodyId, String reason) {
        bodies.get(bodyId).failures.merge(reason, 1, Integer::sum);
    }

    void walked(String bodyId, double blocks) {
        bodies.get(bodyId).walked += blocks;
    }

    /** Called once per step after every body has moved. */
    void sample(long tick, Collection<SimBody> all, Predicate<String> inJob) {
        for (SimBody b : all) {
            if (!inJob.test(b.id())) continue;
            Counters c = bodies.get(b.id());
            SimBody.Activity a = b.activityAt(tick);
            switch (a) {
                case WALKING -> c.walking++;
                case BLOCKED -> {
                    c.walking++;
                    c.blocked++;
                }
                case ACTING -> c.acting++;
                case IDLE -> c.idle++;
            }
        }
        List<Pose> poses = all.stream().map(SimBody::pose).toList();
        boolean close = false;
        for (int i = 0; i < poses.size(); i++) {
            for (int j = i + 1; j < poses.size(); j++) {
                double d = distance(poses.get(i), poses.get(j));
                closest = Math.min(closest, d);
                close |= d < CLOSE;
            }
        }
        if (close) ticksWithin2++;
    }

    double closest() {
        return closest;
    }

    long ticksWithin2() {
        return ticksWithin2;
    }

    Map<String, SimResult.BodyStats> stats() {
        Map<String, SimResult.BodyStats> out = new LinkedHashMap<>();
        bodies.forEach((id, c) -> out.put(id, new SimResult.BodyStats(
            c.walking, c.acting, c.idle, c.blocked, c.walked, c.actions, new TreeMap<>(c.failures))));
        return out;
    }

    private static double distance(Pose a, Pose b) {
        double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
