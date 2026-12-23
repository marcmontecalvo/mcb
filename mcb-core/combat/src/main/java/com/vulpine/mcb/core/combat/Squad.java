package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.combat.MatchView.Mob;
import com.vulpine.mcb.core.combat.MatchView.Participant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * What a team's bots agree on with no word between them. Pure rules over the match status, which every bot of a team
 * reads on each look: the same status gives each of them the same answer, so the squad acts as one on the look after a
 * health drop or a kill. A plan names no target outright. It weighs foes ({@link FoeWeights}), and {@link TargetPicker}
 * then applies its own rules: an enemy in the bot's face comes before any call.
 *
 * <ul>
 *   <li>the call, team against team: one enemy player for the whole squad, the one nearest the team as a whole, a hurt one
 *       before a healthy one;
 *   <li>the peel: the foes on a badly hurt mate, for the one healthy mate nearest;
 *   <li>a raid (no enemy players): each role weighs the foes its kit is for, the strikers share one caster, and a foe a mate
 *       has claimed is left to that mate. That is {@code spread}, the strategy while none is set: mates on one mob waste
 *       blows on it while it cannot be hurt. {@code stack} and {@code kite} keep the squad's foes near its leader instead;
 *   <li>the medic throws healing at a hurt mate in reach, regeneration at a sore one, and runs to a hurt one out of reach.
 * </ul>
 */
public final class Squad {
    public static final double PLAYER_HEALTH = 20;
    /** The squad's call: taken unless another enemy is twice as near. */
    public static final double FOCUS_WEIGHT = 2.0;
    /** A foe on a badly hurt mate, for the one who peels it. */
    public static final double PEEL_WEIGHT = 3.0;
    /** An enemy at no health counts as this much of its distance. */
    static final double HEALTH_FLOOR = 0.5;
    /** The call moves only to an enemy that scores this much better, so it does not flip as two circle. */
    static final double FOCUS_SWITCH = 0.7;
    /** A mate at or under this is one hit from death. */
    static final double PEEL_HEALTH = 10;
    /** A foe this near a mate is on it. */
    static final double PEEL_REACH = 5;
    /** The vanguard: a foe on any mate. */
    public static final double GUARD_WEIGHT = 1.5;
    /** Stack and kite: a foe farther than {@link #STACK_ENGAGE} from the leader counts as twice as far. */
    public static final double FAR_WEIGHT = 0.5;
    static final double STACK_ENGAGE = 16;
    /** Spread: a foe counts as this much farther per mate on it. */
    public static final double SPLIT_PENALTY = TargetPicker.SPLIT_CLAIM_PENALTY;

    /** The medic throws healing at a mate at or under this, regeneration at one at or under {@link #REGEN_AT}. */
    static final double HEAL_AT = 12;
    static final double REGEN_AT = 16;
    /** A lob reaches about 5.5 blocks. */
    static final double HEAL_REACH = 5;
    /** The medic runs to a hurt mate within this. */
    static final double MEDIC_RUN = 24;

    private static final String VANGUARD = "vanguard", STRIKER = "striker", MEDIC = "medic";
    private static final String SPREAD = "spread";
    private static final String M = "minecraft:";
    /** What each role is for; {@link TargetPicker#THREAT} already weighs casters. */
    private static final Map<String, Map<String, Double>> ROLE_WEIGHTS = Map.of(
            VANGUARD, Map.of(M + "vindicator", 2.0, M + "ravager", 2.0, M + "vex", 1.5),
            STRIKER, Map.of(M + "evoker", 1.5, M + "witch", 1.5, M + "pillager", 1.5),
            MEDIC, Map.of(M + "vindicator", 1.5, M + "ravager", 1.5));

    private Squad() {}

    /**
     * What a team's book says to its squad.
     *
     * @param roles lower-case member name to role
     * @param mode the strategy's mode; null: none set, {@code spread}
     * @param focus the mob type the strategy puts first; null: none
     * @param leader the member the squad forms on; null: the first vanguard
     * @param claims the other members' targets, by member name
     */
    public record Brief(Map<String, String> roles, String mode, String focus, String leader, Map<String, String> claims) {}

    /**
     * One bot's plan for one look.
     *
     * @param call the enemy the squad shares (handed back on the next look), or null
     * @param peel the hurt mate this bot peels for, or null
     * @param weights foe uuid to weight, where it is not 1
     * @param heal the medic's splash for a mate in reach, or null
     * @param runTo the hurt mate out of the medic's reach, or null
     */
    public record Plan(String call, String peel, Map<String, Double> weights, Heal heal, Point runTo) implements FoeWeights {
        /** The bot fights for itself. */
        public static final Plan NONE = new Plan(null, null, Map.of(), null, null);

        @Override public double of(String uuid) {
            return uuid == null ? 1.0 : weights.getOrDefault(uuid, 1.0);
        }
    }

    /** A splash for a mate: healing for a {@code hurt} one, regeneration for a sore one. */
    public record Heal(String mate, Point at, boolean hurt) {}

    /** A foe that can be on a mate. */
    private record Spot(String uuid, Point at) {}

    /**
     * The squad's plan for {@code bot}.
     *
     * @param brief the team's book; null: the bot is on no team, or its team plays solo
     * @param previousCall the call of the look before, or null
     * @param chosen the foe the bot fights now, or null: a claim on it does not push the bot off it, or two on one foe would
     *     both leave it
     */
    public static Plan plan(MatchView match, String bot, Brief brief, String previousCall, String chosen) {
        if (match == null || bot == null || brief == null) return Plan.NONE;
        Participant me = null;
        List<Participant> live = new ArrayList<>();
        for (Participant p : match.participants()) {
            if (!p.alive() || p.at() == null) continue;
            live.add(p);
            if (bot.equalsIgnoreCase(p.name())) me = p;
        }
        if (me == null) return Plan.NONE;
        List<Participant> squad = live;
        List<Participant> enemies = List.of();
        if ("teams".equals(match.mode())) {
            String side = me.team();
            if (side == null || side.isEmpty()) return Plan.NONE;
            squad = live.stream().filter(p -> side.equals(p.team())).toList();
            enemies = live.stream().filter(p -> p.team() != null && !p.team().isEmpty() && !side.equals(p.team())).toList();
        }
        if (squad.size() < 2) return Plan.NONE;

        List<Participant> team = squad;
        Map<String, Double> weights = new HashMap<>();
        String call;
        if (enemies.isEmpty()) {
            List<Mob> casters = match.waveMobs().stream()
                    .filter(m -> m.at() != null && TargetPicker.THREAT.containsKey(m.type())).toList();
            call = call(casters, Mob::uuid, m -> mean(team, m.at()) / TargetPicker.THREAT.get(m.type()), previousCall);
            raid(match, me, squad, brief, call, chosen, weights);
        } else {
            call = call(enemies, Participant::uuid, e -> mean(team, e.at()) * hurt(e), previousCall);
            weights.put(call, FOCUS_WEIGHT);
        }
        String peeled = peel(match, me, squad, enemies, weights);
        Heal heal = null;
        Point runTo = null;
        if (MEDIC.equals(role(me, brief))) {
            Participant self = me;
            List<Participant> sore = squad.stream().filter(p -> p != self && p.health() <= REGEN_AT)
                    .sorted(Comparator.comparingDouble(Participant::health).thenComparing(Participant::name)).toList();
            for (Participant mate : sore) {
                double gap = mate.at().dist(me.at());
                boolean hurt = mate.health() <= HEAL_AT;
                if (gap <= HEAL_REACH) heal = new Heal(mate.uuid(), mate.at(), hurt);
                else if (hurt && gap <= MEDIC_RUN) runTo = mate.at();
                if (heal != null || runTo != null) break;
            }
        }
        return new Plan(call, peeled, Map.copyOf(weights), heal, runTo);
    }

    // --- the call -------------------------------------------------------------------------

    /** The foe with the least score, or the one called before unless the best is clearly better. */
    private static <T> String call(List<T> foes, java.util.function.Function<T, String> uuid, ToDoubleFunction<T> score, String previous) {
        T best = foes.stream().min(Comparator.comparingDouble(score).thenComparing(uuid)).orElse(null);
        if (best == null) return null;
        for (T foe : foes) {
            if (uuid.apply(foe).equals(previous) && score.applyAsDouble(best) >= FOCUS_SWITCH * score.applyAsDouble(foe)) return previous;
        }
        return uuid.apply(best);
    }

    private static double mean(List<Participant> squad, Point at) {
        return squad.stream().mapToDouble(p -> p.at().dist(at)).average().orElse(0);
    }

    private static double hurt(Participant enemy) {
        double left = Math.min(1, Math.max(0, enemy.health() / PLAYER_HEALTH));
        return HEALTH_FLOOR + (1 - HEALTH_FLOOR) * left;
    }

    // --- the peel -------------------------------------------------------------------------

    /** The hurt mate {@code me} peels for, the foes on it weighed up; null when it is nobody's peeler. */
    private static String peel(MatchView match, Participant me, List<Participant> squad, List<Participant> enemies, Map<String, Double> weights) {
        if (me.health() <= PEEL_HEALTH) return null;
        List<Spot> foes = new ArrayList<>();
        for (Participant e : enemies) foes.add(new Spot(e.uuid(), e.at()));
        for (Mob m : match.waveMobs()) if (m.at() != null) foes.add(new Spot(m.uuid(), m.at()));
        if (!enemies.isEmpty()) {
            for (MatchView.TeamMob m : match.teamMobs()) {
                if (m.alive() && m.at() != null && !me.team().equals(m.team())) foes.add(new Spot(m.uuid(), m.at()));
            }
        }
        List<Participant> hurt = squad.stream().filter(p -> p.health() <= PEEL_HEALTH)
                .sorted(Comparator.comparingDouble(Participant::health).thenComparing(Participant::name)).toList();
        for (Participant mate : hurt) {
            List<Spot> on = foes.stream().filter(f -> f.at().dist(mate.at()) <= PEEL_REACH).toList();
            if (on.isEmpty()) continue;
            Participant peeler = squad.stream().filter(p -> p.health() > PEEL_HEALTH)
                    .min(Comparator.comparingDouble((Participant p) -> p.at().dist(mate.at())).thenComparing(Participant::name))
                    .orElseThrow();
            if (peeler != me) continue;
            for (Spot f : on) weights.merge(f.uuid(), PEEL_WEIGHT, Math::max);
            return mate.name();
        }
        return null;
    }

    // --- a raid ---------------------------------------------------------------------------

    private static void raid(MatchView match, Participant me, List<Participant> squad, Brief brief, String call, String chosen,
            Map<String, Double> weights) {
        boolean spread = brief.mode() == null || SPREAD.equals(brief.mode());
        String role = role(me, brief);
        Point centre = spread ? null : centre(me, squad, brief);
        for (Mob mob : match.waveMobs()) {
            if (mob.at() == null) continue;
            double w = role == null ? 1.0 : ROLE_WEIGHTS.getOrDefault(role, Map.of()).getOrDefault(mob.type(), 1.0);
            if (VANGUARD.equals(role) && squad.stream().anyMatch(p -> p != me && p.at().dist(mob.at()) <= PEEL_REACH)) w *= GUARD_WEIGHT;
            if (STRIKER.equals(role) && mob.uuid().equals(call)) w *= FOCUS_WEIGHT;
            if (mob.type().equals(brief.focus())) w *= FOCUS_WEIGHT;
            if (centre != null && mob.at().dist(centre) > STACK_ENGAGE) w *= FAR_WEIGHT;
            if (spread && !mob.uuid().equals(chosen)) {
                for (String claimed : brief.claims().values()) if (mob.uuid().equals(claimed)) w /= SPLIT_PENALTY;
            }
            if (w != 1.0) weights.put(mob.uuid(), w);
        }
    }

    private static String role(Participant who, Brief brief) {
        return brief.roles().get(who.name().toLowerCase(Locale.ROOT));
    }

    /** Where a stacked squad fights: around its leader, who measures from the middle of the squad. */
    private static Point centre(Participant me, List<Participant> squad, Brief brief) {
        Participant leader = null;
        for (Participant p : squad) if (brief.leader() != null && brief.leader().equalsIgnoreCase(p.name())) leader = p;
        if (leader == null) leader = squad.stream().filter(p -> VANGUARD.equals(role(p, brief))).findFirst().orElse(squad.getFirst());
        if (leader != me) return leader.at();
        return new Point(squad.stream().mapToDouble(p -> p.at().x()).average().orElseThrow(),
                squad.stream().mapToDouble(p -> p.at().y()).average().orElseThrow(),
                squad.stream().mapToDouble(p -> p.at().z()).average().orElseThrow());
    }
}
