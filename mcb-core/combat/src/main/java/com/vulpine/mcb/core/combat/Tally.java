package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.FightReport;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** What an attack job did, across the fights (and defences) it was split into. */
public final class Tally {
    private final String job;
    private int kills;
    private int hits;
    private int crits;
    private double damage;
    private int fights;
    private int shots;
    private final Map<String, Integer> killTypes = new TreeMap<>();
    private final Map<String, Double> hurtBy = new TreeMap<>();
    private Double healthEnd;

    public Tally(String job) {
        this.job = job;
    }

    /** The tally of {@code job}: the one already running, or a fresh one. */
    public static Tally forJob(Tally previous, String job) {
        if (previous != null && java.util.Objects.equals(previous.job, job)) return previous;
        return new Tally(job);
    }

    /** Counts one fight. */
    public void add(FightReport report) {
        fights++;
        kills += report.kills();
        report.details().killTypes().forEach((type, n) -> killTypes.merge(type, n, Integer::sum));
        hits += report.hits();
        crits += report.crits();
        damage = tenth(damage + report.damage());
        shots += report.shots();
        report.details().hurtBy().forEach((by, amount) -> hurtBy.merge(by, amount, Double::sum));
        if (report.details().health() != null) healthEnd = report.details().health();
    }

    public String job() {
        return job;
    }

    public int kills() {
        return kills;
    }

    public int hits() {
        return hits;
    }

    public int crits() {
        return crits;
    }

    public double damage() {
        return damage;
    }

    public int fights() {
        return fights;
    }

    private static double tenth(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /**
     * The job's result, as the reply carries it. {@code damage} is what the body dealt; {@code damage_taken} is what it
     * took, by source in {@code hurt_by}; {@code health_end} is its health when the last fight that read it ended.
     * {@code kills} counts everything that died, {@code kill_types} (there when a fight named them) says what.
     */
    public Map<String, Object> result(String outcome, String target) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("outcome", outcome);
        out.put("target", target);
        out.put("kills", kills);
        if (!killTypes.isEmpty()) out.put("kill_types", new LinkedHashMap<>(killTypes));
        out.put("hits", hits);
        out.put("damage", damage);
        out.put("crits", crits);
        out.put("fights", fights);
        out.put("shots", shots);
        out.put("damage_taken", tenth(hurtBy.values().stream().mapToDouble(Double::doubleValue).sum()));
        Map<String, Double> by = new LinkedHashMap<>();
        hurtBy.forEach((source, amount) -> by.put(source, tenth(amount)));
        out.put("hurt_by", by);
        out.put("health_end", healthEnd);
        return out;
    }
}
