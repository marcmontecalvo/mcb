package com.vulpine.mcb.core.body;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How a fight ended; a failed fight carries what it counted up to the failure and why it ended.
 *
 * @param kills how many things died in it
 * @param killed the target the order named is dead
 * @param where it died, to look for what it dropped; null when nothing died or nobody saw where
 * @param hits blows that landed
 * @param crits of those, the critical ones
 * @param damage what they dealt, in health points
 * @param shots arrows loosed or things thrown
 * @param ticks how long the fight ran
 * @param closest the nearest a target came, in blocks; {@link #NONE} when none was seen
 * @param reason why a failed fight ended (a short code such as {@code low_health}); empty for one that finished
 * @param details extra fight telemetry (health, end, flees, shield raises, typed kills, damage taken, lance log, mace
 *        smashes with the damage they dealt, the fall taken, why a smash was given up, and a row for each launch, the foes
 *        pushed off with wind charges and a row for each push)
 */
public record FightReport(int kills, boolean killed, At where, int hits, int crits, double damage, int shots, int ticks,
        double closest, String reason, Details details) {
    /** {@code closest} of a fight that never saw a target. */
    public static final double NONE = -1;

    /** A point in the world. */
    public record At(double x, double y, double z) {}

    /** Extended fight telemetry carried into defense and job steps. */
    public record Details(Double health, String end, int flees, int raises, int blockTicks,
            Map<String, Integer> killTypes, Map<String, Double> hurtBy, String killedBy,
            Map<String, Integer> lance, List<Map<String, Object>> chargeLog,
            int smashes, double smashDamage, double fallTaken, String smashGivenUp, List<Map<String, Object>> smashLog,
            int pushes, List<Map<String, Object>> pushLog, Map<String, Integer> moves,
            List<Map<String, Object>> flyLog) {
        public static final Details NONE = new Details(null, "", 0, 0, 0, Map.of(), Map.of(), null, Map.of(), List.of());

        /** The telemetry of a fight that logged no flights (how each Riptide rise or elytra dive ended). */
        public Details(Double health, String end, int flees, int raises, int blockTicks,
                Map<String, Integer> killTypes, Map<String, Double> hurtBy, String killedBy,
                Map<String, Integer> lance, List<Map<String, Object>> chargeLog,
                int smashes, double smashDamage, double fallTaken, String smashGivenUp, List<Map<String, Object>> smashLog,
                int pushes, List<Map<String, Object>> pushLog, Map<String, Integer> moves) {
            this(health, end, flees, raises, blockTicks, killTypes, hurtBy, killedBy, lance, chargeLog,
                smashes, smashDamage, fallTaken, smashGivenUp, smashLog, pushes, pushLog, moves, List.of());
        }

        /** The telemetry of a fight that counted no movement abilities (lunges, launches). */
        public Details(Double health, String end, int flees, int raises, int blockTicks,
                Map<String, Integer> killTypes, Map<String, Double> hurtBy, String killedBy,
                Map<String, Integer> lance, List<Map<String, Object>> chargeLog,
                int smashes, double smashDamage, double fallTaken, String smashGivenUp, List<Map<String, Object>> smashLog,
                int pushes, List<Map<String, Object>> pushLog) {
            this(health, end, flees, raises, blockTicks, killTypes, hurtBy, killedBy, lance, chargeLog,
                smashes, smashDamage, fallTaken, smashGivenUp, smashLog, pushes, pushLog, Map.of());
        }

        /** The telemetry of a fight that pushed nothing off. */
        public Details(Double health, String end, int flees, int raises, int blockTicks,
                Map<String, Integer> killTypes, Map<String, Double> hurtBy, String killedBy,
                Map<String, Integer> lance, List<Map<String, Object>> chargeLog,
                int smashes, double smashDamage, double fallTaken, String smashGivenUp, List<Map<String, Object>> smashLog) {
            this(health, end, flees, raises, blockTicks, killTypes, hurtBy, killedBy, lance, chargeLog,
                smashes, smashDamage, fallTaken, smashGivenUp, smashLog, 0, List.of());
        }

        /** The telemetry of a fight with no mace smash either: nothing smashed, no fall taken, no smash given up. */
        public Details(Double health, String end, int flees, int raises, int blockTicks,
                Map<String, Integer> killTypes, Map<String, Double> hurtBy, String killedBy,
                Map<String, Integer> lance, List<Map<String, Object>> chargeLog) {
            this(health, end, flees, raises, blockTicks, killTypes, hurtBy, killedBy, lance, chargeLog, 0, 0, 0, "", List.of());
        }

        public Details {
            smashGivenUp = smashGivenUp == null ? "" : smashGivenUp;
            end = end == null ? "" : end;
            killTypes = copyMap(killTypes);
            hurtBy = copyMap(hurtBy);
            lance = copyMap(lance);
            chargeLog = copyRows(chargeLog);
            smashLog = copyRows(smashLog);
            pushLog = copyRows(pushLog);
            moves = copyMap(moves);
            flyLog = copyRows(flyLog);
        }

        static List<Map<String, Object>> copyRows(List<Map<String, Object>> in) {
            if (in == null || in.isEmpty()) return List.of();
            List<Map<String, Object>> rows = new ArrayList<>(in.size());
            for (Map<String, Object> entry : in) rows.add(copyMap(entry));
            return Collections.unmodifiableList(rows);
        }

        private static <V> Map<String, V> copyMap(Map<String, V> in) {
            if (in == null || in.isEmpty()) return Map.of();
            return Collections.unmodifiableMap(new LinkedHashMap<>(in));
        }
    }

    public FightReport {
        reason = reason == null ? "" : reason;
        details = details == null ? Details.NONE : details;
    }

    /** A report that counts only the kills. */
    public FightReport(int kills, boolean killed, At where) {
        this(kills, killed, where, 0, 0, 0, 0, 0, NONE, "", Details.NONE);
    }

    /** A report with counters and failure reason, without extended details. */
    public FightReport(int kills, boolean killed, At where, int hits, int crits, double damage, int shots, int ticks,
            double closest, String reason) {
        this(kills, killed, where, hits, crits, damage, shots, ticks, closest, reason, Details.NONE);
    }

    /** Writes this fight's step telemetry fields into {@code out}. */
    public void putStepFields(Map<String, Object> out) {
        out.put("kills", kills);
        out.put("hits", hits);
        out.put("crits", crits);
        out.put("shots", shots);
        out.put("damage", damage);
        out.put("ticks", ticks);
        out.put("flees", details.flees());
        if (closest != NONE) out.put("closest", closest);
        if (details.health() != null && Double.isFinite(details.health())) out.put("health", details.health());
        if (!details.end().isEmpty()) out.put("end", details.end());
        if (details.raises() > 0) {
            out.put("raises", details.raises());
            out.put("block_ticks", details.blockTicks());
        }
        if (!details.killTypes().isEmpty()) out.put("kill_types", details.killTypes());
        if (!details.hurtBy().isEmpty()) out.put("hurt_by", details.hurtBy());
        if (details.killedBy() != null && !details.killedBy().isEmpty()) out.put("killed_by", details.killedBy());
        if (!details.lance().isEmpty()) out.put("lance", details.lance());
        if (!details.chargeLog().isEmpty()) out.put("charge_log", details.chargeLog());
        if (details.smashes() > 0) {
            out.put("smashes", details.smashes());
            out.put("smash_damage", details.smashDamage());
        }
        if (details.fallTaken() > 0) out.put("fall_taken", details.fallTaken());
        if (!details.smashGivenUp().isEmpty()) out.put("smash_given_up", details.smashGivenUp());
        if (!details.smashLog().isEmpty()) out.put("smash_log", details.smashLog());
        if (details.pushes() > 0) out.put("pushes", details.pushes());
        if (!details.pushLog().isEmpty()) out.put("push_log", details.pushLog());
        if (!details.moves().isEmpty()) out.put("moves", details.moves());
        if (!details.flyLog().isEmpty()) out.put("fly_log", details.flyLog());
    }
}
