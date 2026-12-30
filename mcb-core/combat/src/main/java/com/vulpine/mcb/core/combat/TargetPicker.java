package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.combat.Directive.Mode;
import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.world.Armor;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/**
 * An owner-commanded attack: which entity is the target, and what ends the job. Pure rules over what the body sees,
 * the roster of online players and an arena match. The job loops: find the target, close in, fight with the tactic
 * the fight rules pick, find it again.
 */
public final class TargetPicker {
    /** Logged out, in another dimension, or nothing of that type in sight. */
    public static final String LOST = "lost";
    /** Creative, spectator or invulnerable: it cannot be hurt. */
    public static final String INVULNERABLE = "invulnerable";
    public static final String KILLED = "killed";
    /** The health floor: the fight ends, the guard takes over. */
    public static final String LOW_HEALTH = "low_health";
    /** No foe is alive yet (between waves). */
    public static final String WAITING = "waiting";
    /** The arena runs no match. */
    public static final String NO_MATCH = "no_match";

    public static final Set<String> UNHURTABLE_MODES = Set.of("creative", "spectator");
    public static final Set<String> MATCH_OVER = Set.of("won", "lost", "stopped");
    /** Co-op, team against team, kill race. */
    public static final Set<String> MODES = Set.of("waves", "teams", "race");

    public static final String PLAYER = "minecraft:player";

    /**
     * Casters first: what they do goes on all the while they live. A hunt weighs a mob's distance by this, so a witch
     * at 12 comes before a pillager at 8 and a vindicator already at 2 before an evoker at 15.
     */
    public static final Map<String, Double> THREAT = Map.of("minecraft:evoker", 3.0, "minecraft:witch", 2.5);
    /**
     * A vex while an evoker lives: more come as fast as they are killed, and they die by themselves, so the evoker is
     * gone for past them. With no evoker left a vex weighs like any other mob.
     */
    static final double SUMMONED = 0.25;

    /** Two seconds: a fresh pick is not weighed against the others. */
    public static final int HOLD_TICKS = 40;
    /** An enemy this near is in the body's face. */
    public static final double PRESS_GAP = 4.5;
    /** The chosen one is farther than this: the one pressing in comes first. */
    public static final double KEEP_FAR = 6.0;
    /** A hand-to-hand mob this near is hitting the bot. */
    public static final double MELEE_PRESS = 3.0;
    /** As near as half the chosen one's distance is "much nearer". */
    public static final double SWITCH_RATIO = 0.5;
    /** A target an order calls weighs like a caster: its distance is divided by this. */
    public static final double FOCUS_WEIGHT = 2.5;
    /** Per teammate already targeting a foe in split mode. */
    public static final double SPLIT_CLAIM_PENALTY = 1.8;
    /** Hold mode prefers enemies within this distance of the anchor. */
    public static final double HOLD_ENGAGE_RADIUS = 16.0;

    private static final String MINECRAFT = "minecraft:";
    private static final String EVOKER = "minecraft:evoker";
    private static final String VEX = "minecraft:vex";

    private TargetPicker() {}

    // --- types ----------------------------------------------------------------------

    /** What the target of the job names. */
    public sealed interface Target {
        /** A player, by name. */
        record Player(String name) implements Target {}

        /** The nearest mob of a type. */
        record Mob(String type) implements Target {}

        /** The nearest hostile mob worth engaging. */
        record NearestHostile() implements Target {}
    }

    /** The answer: a victim, an end, or nothing to fight yet. */
    public sealed interface Pick permits Found, End, Waiting, NoMatch {}

    /** Fight this one. */
    public record Found(Victim victim) implements Pick {}

    /** The job is over, for this reason (an outcome constant, or how the match ended). */
    public record End(String outcome) implements Pick {}

    /** No foe is alive yet. */
    public record Waiting() implements Pick {}

    /** The arena runs no match. */
    public record NoMatch() implements Pick {}

    /**
     * The one to fight.
     *
     * @param uuid null for a player out of sight, known only from the roster
     * @param at where it is
     * @param inSight false for a wave mob the body does not see
     * @param armor what it wears, as last seen; {@link Armor#NONE} when not known (out of sight, or from the roster)
     * @param health as a fraction of its maximum, as last seen; {@link Entity#HEALTH_UNKNOWN} when not known
     */
    public record Victim(String uuid, String type, Point at, String name, boolean inSight, Armor armor, double health) {
        public Victim {
            armor = armor == null ? Armor.NONE : armor;
        }

        /** A victim whose health is not known. */
        public Victim(String uuid, String type, Point at, String name, boolean inSight, Armor armor) {
            this(uuid, type, at, name, inSight, armor, Entity.HEALTH_UNKNOWN);
        }

        /** A victim whose armor is not known. */
        public Victim(String uuid, String type, Point at, String name, boolean inSight) {
            this(uuid, type, at, name, inSight, Armor.NONE);
        }

        /** What a weapon is chosen against. */
        public Foe foe() {
            return new Foe(type, armor);
        }

        public boolean seen() {
            return uuid != null && inSight;
        }

        public String label() {
            if (name != null && !name.isEmpty()) return name;
            return type.startsWith(MINECRAFT) ? type.substring(MINECRAFT.length()) : type;
        }
    }

    /** An entity the body sees now; name is set for players and named mobs; armor is what it wears ({@link Armor#NONE} when not read); angry: it is after the body. */
    public record Sighting(String uuid, String type, String name, Point at, Armor armor, double health, boolean angry) {
        public Sighting {
            armor = armor == null ? Armor.NONE : armor;
        }

        /** One that is not after the body, or attacks on sight anyway. */
        public Sighting(String uuid, String type, String name, Point at, Armor armor, double health) {
            this(uuid, type, name, at, armor, health, false);
        }

        /** Whether it is a danger to the body: its kind attacks on sight, or this one is after it. */
        public boolean hostile() {
            return Hostiles.isHostile(type) || angry && Hostiles.WHEN_ANGRY.contains(type);
        }

        /** A sighting whose health is not known. */
        public Sighting(String uuid, String type, String name, Point at, Armor armor) {
            this(uuid, type, name, at, armor, Entity.HEALTH_UNKNOWN);
        }

        /** A sighting whose armor is not known. */
        public Sighting(String uuid, String type, String name, Point at) {
            this(uuid, type, name, at, Armor.NONE);
        }

        /** What a weapon is chosen against. */
        public Foe foe() {
            return new Foe(type, armor);
        }
    }

    /** What the body sees: where it stands (null when not known: every distance is then 0) and what is in sight. */
    public record Look(Point here, List<Sighting> visible) {}

    /** An online player, from the body's roster. */
    public record Person(String name, String dimension, String mode, boolean invulnerable, Point at) {
        public boolean hurtable() {
            return !UNHURTABLE_MODES.contains(mode) && !invulnerable;
        }
    }

    /** A foe of a match, as a status row. */
    public record Row(String uuid, String type, String name, Point at) {}

    // --- find -----------------------------------------------------------------------

    /**
     * The victim to attack now, or an end (lost, invulnerable).
     *
     * @param roster every online player; null when it could not be read
     * @param chosen the uuid picked for a mob or hostile target on an earlier look: the same one is followed, not
     *     whichever is nearest now
     */
    public static Pick find(Target target, Look look, List<Person> roster, String bot, String chosen) {
        if (target instanceof Target.Player player) return player(player.name(), look, roster, bot);
        java.util.function.Predicate<Sighting> wanted;
        if (chosen != null) wanted = s -> chosen.equals(s.uuid());
        else if (target instanceof Target.Mob mob) wanted = s -> mob.type().equals(s.type());
        else wanted = s -> Hostiles.HOSTILE.contains(s.type()) && !Profiles.neverEngaged(s.type());
        Sighting found = nearest(look, wanted);
        return found == null ? new End(LOST) : new Found(victim(found));
    }

    private static Victim victim(Sighting s) {
        return new Victim(s.uuid(), s.type(), s.at(), s.name(), true, s.armor(), s.health());
    }

    private static Sighting nearest(Look look, java.util.function.Predicate<Sighting> wanted) {
        Sighting best = null;
        double bestGap = Double.POSITIVE_INFINITY;
        for (Sighting s : look.visible()) {
            if (s.at() == null || !wanted.test(s)) continue;
            double gap = look.here() == null ? 0.0 : s.at().dist(look.here());
            if (gap < bestGap) {
                best = s;
                bestGap = gap;
            }
        }
        return best;
    }

    private static Person entry(List<Person> roster, String name) {
        if (roster == null) return null;
        for (Person p : roster) if (p.name().equalsIgnoreCase(name)) return p;
        return null;
    }

    private static Pick player(String name, Look look, List<Person> roster, String bot) {
        if (name.equalsIgnoreCase(bot)) return new End(LOST); // the bot is never its own target
        Person me = entry(roster, bot);
        Person entry = entry(roster, name);
        if (roster != null && entry == null) return new End(LOST); // logged out
        if (entry != null) {
            if (me != null && !java.util.Objects.equals(me.dimension(), entry.dimension())) return new End(LOST);
            if (!entry.hurtable()) return new End(INVULNERABLE);
        }
        for (Sighting s : look.visible()) {
            if (PLAYER.equals(s.type()) && s.name() != null && s.name().equalsIgnoreCase(name) && s.at() != null) {
                return new Found(victim(s));
            }
        }
        if (entry == null || entry.at() == null) return new End(LOST);
        return new Found(new Victim(null, PLAYER, entry.at(), entry.name(), true));
    }

    // --- foes -----------------------------------------------------------------------

    /**
     * A match's foes, as rows: every placed wave mob, then, in the teams mode (the only one where teams fight teams),
     * each live participant and each live team mob of another team than the bot's. Mobs on the bot's own team are
     * excluded. A bot on no team has no enemies among players or team mobs.
     */
    public static List<Row> foes(MatchView match, String bot) {
        List<Row> rows = new ArrayList<>();
        for (MatchView.Mob m : match.waveMobs()) {
            if (m.at() != null) rows.add(new Row(m.uuid(), m.type(), m.name(), m.at()));
        }
        if (!"teams".equals(match.mode()) || bot == null || bot.isEmpty()) return rows;
        String side = sideOf(match, bot);
        if (side == null || side.isEmpty()) return rows;
        for (MatchView.Participant p : match.participants()) {
            if (p.alive() && p.team() != null && !p.team().isEmpty() && !p.team().equals(side) && p.at() != null) {
                rows.add(new Row(p.uuid(), PLAYER, p.name(), p.at()));
            }
        }
        for (MatchView.TeamMob m : match.teamMobs()) {
            if (m.team() == null || m.team().isEmpty() || m.team().equals(side)) continue;
            if (m.alive() && m.at() != null && m.type() != null && !m.type().isEmpty()) {
                rows.add(new Row(m.uuid(), m.type(), m.name() == null || m.name().isEmpty() ? null : m.name(), m.at()));
            }
        }
        return rows;
    }

    /**
     * What {@code bot}'s side can call its live foes in the match, nearest to {@code here} first: a player's name, a mob's
     * type ({@link #called} takes both), each once.
     */
    public static List<String> callable(MatchView match, String bot, Point here) {
        return foes(match, bot).stream().sorted(java.util.Comparator.comparingDouble(row -> here == null ? 0 : row.at().dist(here)))
                .map(row -> PLAYER.equals(row.type()) && row.name() != null ? row.name() : row.type()).distinct().toList();
    }

    private static String sideOf(MatchView match, String bot) {
        for (MatchView.Participant p : match.participants()) {
            if (p.name() != null && p.name().equalsIgnoreCase(bot)) return p.team();
        }
        return null;
    }

    // --- hunt -----------------------------------------------------------------------

    /**
     * The foe to fight now, waiting, no match, or how the match ended. Every live wave mob counts, wherever it is in
     * the arena (a waves match is won only when all are dead), and in the teams mode every live enemy of the bot's
     * team. The foe already chosen is kept while it lives; else the nearest. Where the body sees it, its own sighting
     * is used (fresher than the status).
     *
     * @param view the match; null when the arena runs none
     * @param held ticks since {@code chosen} was picked; null: no record
     * @param stuck the foes the bot found no way to, for now (see {@link Pursuit})
     * @param directive the order the bot holds; null is none
     * @param claims other bots' targets on the same team, by bot name; null is none
     * @param weights extra pull per foe; {@link FoeWeights#NONE} for none
     */
    public static Pick hunt(MatchView view, Look look, String chosen, String bot, Integer held, Set<String> stuck,
            Directive directive, Map<String, String> claims, FoeWeights weights) {
        if (view == null || !MODES.contains(view.mode())) return new NoMatch();
        if (MATCH_OVER.contains(view.state())) return new End(view.state());
        if (!"running".equals(view.state())) return new NoMatch();
        List<Row> mobs = foes(view, bot);
        if (mobs.isEmpty()) return new Waiting();
        Victim pick = threat(mobs, look.here(), chosen, held, Set.copyOf(stuck), view,
                directive == null ? Directive.AUTO : directive, claims, weights);
        Sighting sighted = nearest(look, s -> pick.uuid() != null && pick.uuid().equals(s.uuid()));
        if (sighted != null) return new Found(victim(sighted));
        return new Found(new Victim(pick.uuid(), pick.type(), pick.at(), pick.name(), false));
    }

    private static Victim victim(Row row) {
        return new Victim(row.uuid(), row.type(), row.at(), row.name(), true);
    }

    /**
     * The foe to fight: the least distance / weight. A foe's weight is its threat, times {@link #FOCUS_WEIGHT} where
     * an order calls it (focus, or flank with a target). Protect and hold measure from the ally or the anchor
     * instead, split from the claims. Whatever steers the pick, an enemy player in the bot's face comes first.
     */
    private static Victim threat(List<Row> mobs, Point here, String chosen, Integer held, Set<String> stuck,
            MatchView match, Directive directive, Map<String, String> teamClaims, FoeWeights weights) {
        Mode mode = directive.mode();
        ToDoubleFunction<Row> gap = row -> here == null ? 0.0 : row.at().dist(here);
        Set<String> called = Set.of();
        if (mode == Mode.FOCUS || mode == Mode.FLANK) {
            Set<String> named = new HashSet<>(called(mobs, directive.target()));
            named.removeAll(stuck);
            called = named;
        }
        Set<String> callsFor = called;
        boolean summoner = mobs.stream().anyMatch(m -> EVOKER.equals(m.type()) && !stuck.contains(m.uuid()));
        ToDoubleFunction<Row> weight = row -> (summoner && VEX.equals(row.type()) ? SUMMONED : THREAT.getOrDefault(row.type(), 1.0))
                * (callsFor.contains(row.uuid()) ? FOCUS_WEIGHT : 1.0) * weights.of(row.uuid());
        List<Row> open = new ArrayList<>();
        for (Row m : mobs) if (!stuck.contains(m.uuid())) open.add(m);
        if (open.isEmpty()) open = mobs;

        if (mode == Mode.PROTECT && directive.ally() != null && !directive.ally().isEmpty()) {
            Point allyAt = allyPosition(match, directive.ally());
            if (allyAt != null) return victim(guard(nearestTo(allyAt, open), mobs, gap));
        }
        if (mode == Mode.HOLD) {
            Cell cell = directive.position();
            Point anchor = cell != null ? new Point(cell.x(), cell.y(), cell.z()) : allyPosition(match, directive.ally());
            if (anchor != null) {
                List<Row> ring = new ArrayList<>();
                for (Row m : open) if (m.at().dist(anchor) <= HOLD_ENGAGE_RADIUS) ring.add(m);
                Row picked = nearestTo(anchor, ring.isEmpty() ? open : ring);
                return victim(guard(picked, mobs, gap));
            }
        }
        Map<String, Integer> claims = new HashMap<>();
        if (mode == Mode.SPLIT && teamClaims != null) {
            for (String uid : teamClaims.values()) {
                if (uid != null && !uid.isEmpty()) claims.merge(uid, 1, Integer::sum);
            }
        }
        ToDoubleFunction<Row> cost = row ->
                gap.applyAsDouble(row) / weight.applyAsDouble(row) * Math.pow(SPLIT_CLAIM_PENALTY, claims.getOrDefault(row.uuid(), 0));
        Row best = min(claims.isEmpty() ? mobs : open, cost);
        Row kept = null;
        for (Row m : mobs) {
            if (m.uuid() != null && m.uuid().equals(chosen)) {
                kept = m;
                break;
            }
        }
        // the chosen foe is left at once for one that weighs more (a caster, a call); for any other only by the
        // commit rule
        if (kept != null && claims.getOrDefault(kept.uuid(), 0) == 0
                && weight.applyAsDouble(best) <= weight.applyAsDouble(kept)) {
            best = commit(kept, mobs, gap, cost, held, stuck);
        }
        return victim(guard(best, mobs, gap));
    }

    private static Row min(List<Row> pool, ToDoubleFunction<Row> key) {
        Row best = null;
        double bestKey = Double.POSITIVE_INFINITY;
        for (Row row : pool) {
            double k = key.applyAsDouble(row);
            if (best == null || k < bestKey) {
                best = row;
                bestKey = k;
            }
        }
        return best;
    }

    private static Row nearestTo(Point point, List<Row> pool) {
        return min(pool, row -> row.at().dist(point) / THREAT.getOrDefault(row.type(), 1.0));
    }

    /** The uuids of the live foes an order's target names: a uuid, a player's name, or a mob type (every mob of it). */
    private static Set<String> called(List<Row> mobs, String targetSpec) {
        String spec = targetSpec == null ? "" : targetSpec.strip();
        if (spec.isEmpty()) return Set.of();
        String lower = spec.toLowerCase(Locale.ROOT);
        String mobId = lower.contains(":") ? lower : MINECRAFT + lower;
        Set<String> out = new HashSet<>();
        for (Row m : mobs) {
            boolean byUuid = m.uuid() != null && m.uuid().equals(spec);
            boolean byName = m.name() != null && m.name().toLowerCase(Locale.ROOT).equals(lower);
            boolean byType = m.type() != null && m.type().toLowerCase(Locale.ROOT).equals(mobId);
            if (byUuid || byName || byType) out.add(m.uuid());
        }
        return out;
    }

    /**
     * {@code pick}, or the foe in the bot's face that comes before it. No order, no call and no caster turns the bot's
     * back on what is hitting it: an enemy player within {@link #PRESS_GAP} while {@code pick} is further than
     * {@link #KEEP_FAR}; a mob that fights hand to hand within {@link #MELEE_PRESS}
     * (a heavy one within {@link Profiles#pressRange}, unless {@code pick} comes to blows too) while {@code pick} is further and not that near.
     * A vex does not call the bot off the evoker that sends it.
     */
    private static Row guard(Row pick, List<Row> mobs, ToDoubleFunction<Row> gap) {
        if (gap.applyAsDouble(pick) <= MELEE_PRESS) return pick;
        boolean closing = Profiles.presses(pick.type());
        List<Row> brutes = new ArrayList<>();
        for (Row m : mobs) {
            if (m != pick && !PLAYER.equals(m.type()) && !Profiles.RANGED.contains(m.type())
                    && !(EVOKER.equals(pick.type()) && VEX.equals(m.type()))
                    && gap.applyAsDouble(m) <= (closing ? MELEE_PRESS : Math.max(MELEE_PRESS, Profiles.pressRange(m.type())))
                    && gap.applyAsDouble(m) < gap.applyAsDouble(pick)) {
                brutes.add(m);
            }
        }
        if (!brutes.isEmpty()) return min(brutes, gap);
        if (gap.applyAsDouble(pick) <= KEEP_FAR) return pick;
        List<Row> pressing = new ArrayList<>();
        for (Row m : mobs) {
            if (m != pick && PLAYER.equals(m.type()) && gap.applyAsDouble(m) <= PRESS_GAP) pressing.add(m);
        }
        return pressing.isEmpty() ? pick : min(pressing, gap);
    }

    /** {@code kept} or the foe that takes the fight from it (see {@link #HOLD_TICKS}). */
    private static Row commit(Row kept, List<Row> mobs, ToDoubleFunction<Row> gap, ToDoubleFunction<Row> cost,
            Integer held, Set<String> stuck) {
        if (!PLAYER.equals(kept.type())) return kept;
        List<Row> others = new ArrayList<>();
        for (Row m : mobs) if (m != kept && PLAYER.equals(m.type())) others.add(m);
        if (others.isEmpty()) return kept;
        List<Row> open = new ArrayList<>();
        for (Row m : others) if (!stuck.contains(m.uuid())) open.add(m);
        if (stuck.contains(kept.uuid()) && !open.isEmpty()) return min(open, cost);
        Row nearest = min(others, gap);
        if (gap.applyAsDouble(nearest) <= PRESS_GAP && gap.applyAsDouble(kept) > KEEP_FAR) return nearest;
        if (held != null && held < HOLD_TICKS) return kept;
        if (!open.isEmpty()) {
            Row better = min(open, cost);
            if (cost.applyAsDouble(better) < SWITCH_RATIO * cost.applyAsDouble(kept)) return better;
        }
        return kept;
    }

    // --- allies and flanking ----------------------------------------------------------

    /** Live position of a named teammate among the match's participants, or null. */
    public static Point allyPosition(MatchView match, String allyName) {
        if (match == null || allyName == null || allyName.isEmpty()) return null;
        for (MatchView.Participant p : match.participants()) {
            if (p.alive() && p.name() != null && p.name().equalsIgnoreCase(allyName)) return p.at();
        }
        return null;
    }

    /** Live positions of the teammates on the same side as the bot (everyone else, outside the teams mode). */
    public static List<Point> teammatePositions(MatchView match, String bot) {
        List<Point> out = new ArrayList<>();
        if (match == null || bot == null || bot.isEmpty()) return out;
        String side = sideOf(match, bot);
        for (MatchView.Participant p : match.participants()) {
            if (!p.alive()) continue;
            if (p.name() != null && p.name().equalsIgnoreCase(bot)) continue;
            if ("teams".equals(match.mode()) && (side == null || side.isEmpty() || !side.equals(p.team()))) continue;
            if (p.at() != null) out.add(p.at());
        }
        return out;
    }

    /**
     * The bots running {@code target} down together: the bot itself and the live teammates that go for it too, by what
     * each has said it is after ({@code claims}: name to target uuid).
     */
    public static List<MatchView.Participant> pack(MatchView match, String bot, Map<String, String> claims, String target) {
        if (match == null || bot == null || target == null) return List.of();
        Set<String> after = new HashSet<>();
        claims.forEach((name, uuid) -> { if (target.equals(uuid)) after.add(name.toLowerCase(Locale.ROOT)); });
        after.add(bot.toLowerCase(Locale.ROOT));
        List<MatchView.Participant> out = new ArrayList<>();
        for (MatchView.Participant p : match.participants()) {
            if (p.alive() && p.at() != null && p.name() != null && after.contains(p.name().toLowerCase(Locale.ROOT))) out.add(p);
        }
        return out;
    }

    /** The uuids of the live players on other sides than the bot's; none outside the teams mode. */
    public static List<String> rivals(MatchView match, String bot) {
        String side = match == null || !"teams".equals(match.mode()) ? null : sideOf(match, bot);
        if (side == null || side.isEmpty()) return List.of();
        List<String> out = new ArrayList<>();
        for (MatchView.Participant p : match.participants()) if (p.alive() && !side.equals(p.team())) out.add(p.uuid());
        return out;
    }

    /** A flank cell opposite (or, with teammates on the target, perpendicular to) the teammates around the target. */
    public static Cell flankGoal(Point target, Point here, List<Point> allies, double offset) {
        if (allies.isEmpty()) return null;
        double cx = 0;
        double cz = 0;
        for (Point p : allies) {
            cx += p.x();
            cz += p.z();
        }
        cx /= allies.size();
        cz /= allies.size();
        double dx = target.x() - cx;
        double dz = target.z() - cz;
        double norm = Math.hypot(dx, dz);
        double ux;
        double uz;
        if (norm < 1e-3) {
            // Teammates are right on the target: step perpendicular to our vector
            double vx = here.x() - target.x();
            double vz = here.z() - target.z();
            double vnorm = Math.hypot(vx, vz);
            if (vnorm < 1e-3) return null;
            ux = -vz / vnorm;
            uz = vx / vnorm;
        } else {
            ux = dx / norm;
            uz = dz / norm;
        }
        return new Cell((int) Math.floor(target.x() + ux * offset), (int) Math.floor(target.y()),
                (int) Math.floor(target.z() + uz * offset));
    }
}
