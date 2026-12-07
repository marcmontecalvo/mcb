package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.FightReport;
import java.util.LinkedHashMap;
import java.util.Map;

/** What an attack job did, across the fights (and defences) it was split into. */
public final class Tally {
    private final String job;
    private int kills;
    private int hits;
    private int crits;
    private double damage;
    private int fights;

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
        hits += report.hits();
        crits += report.crits();
        damage = Math.round((damage + report.damage()) * 10.0) / 10.0;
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

    /** The job's result, as the reply carries it. */
    public Map<String, Object> result(String outcome, String target) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("outcome", outcome);
        out.put("target", target);
        out.put("kills", kills);
        out.put("hits", hits);
        out.put("damage", damage);
        out.put("crits", crits);
        out.put("fights", fights);
        return out;
    }
}
