package com.vulpine.mcb.core.combat;

import static com.vulpine.mcb.core.combat.GuardAction.Kind;

import com.vulpine.mcb.core.body.FightOrder.Style;
import com.vulpine.mcb.core.body.FightOrder.Tactic;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.job.Ward;
import com.vulpine.mcb.core.combat.TargetPicker.Sighting;
import com.vulpine.mcb.core.combat.Tactics.Plan;
import com.vulpine.mcb.core.world.Armor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Auto-defence: what the bot does about hostile mobs near it (pure decisions). Fight when the held weapons suit the
 * target (beside an ally when one is near), fetch a weapon from the base, stay with an ally, go home, burrow, or get
 * away: a calm walk from a lone mob that is not pressing, a sprint otherwise. At or below the health floor never fight,
 * unless cornered: a body that running got no farther from the mob ({@link Flight}) fights it with what it holds, and one
 * that cannot fight it either goes on with its job.
 * Wardens and bosses in view always mean escape.
 */
public final class Guard {
    private static final String M = "minecraft:";
    /** The entity type of a player. */
    public static final String PLAYER = TargetPicker.PLAYER;
    /** Hostiles further above or below are in another cave or tunnel. */
    public static final double THREAT_DY = 6.0;
    /** A fight beside an ally stays this close to them. */
    public static final double ALLY_LEASH = 6.0;
    /** A mob closer than this is pressing: escape, don't stroll. */
    public static final double ESCAPE_NEAR = 6.0;
    public static final String CREEPER = M + "creeper";
    /** A started swell runs down only past 7 blocks. */
    public static final double CREEPER_SWELL = 7.0;
    /** A creeper this near is on the body: the fight op leaves any fight but a hit and back 3.5 blocks from one. */
    public static final double CREEPER_ON = 4.0;
    /** Melee weapons, best first, by damage per second with crits. */
    public static final List<String> WEAPONS = Weapons.MELEE_RANKED;
    /** Styles that reach a mob no walk gets to. */
    public static final Set<Style> RANGED_STYLES = Set.of(Style.SNIPE, Style.THROW);
    /** Bow-wielding mobs shoot from 15 blocks: a threat that far, whatever the threat radius. */
    public static final Set<String> ARCHERS = Set.of(M + "skeleton", M + "stray", M + "bogged");
    public static final double ARCHER_RANGE = 16.0;
    private static final String BLAZE = M + "blaze";
    /**
     * A mob that fights hand to hand or with a bow and was just fought counts this far: a hit and a run away from it is not the end. The
     * run for a spear's charge, with the mob knocked back the other way, was seen to end 18 blocks from it.
     */
    public static final double FOUGHT_RANGE = 22.0;
    /** Mobs with a bow or a crossbow: a body that stands digging in their sight is shot. */
    private static final Set<String> SHOOTERS = Set.of(M + "skeleton", M + "stray", M + "bogged", M + "pillager", M + "illusioner");
    /** The fight op's radius bound. */
    public static final int FIGHT_RADIUS_MAX = 32;

    private Guard() {
    }

    /** A hostile in range; {@code armor} is what it wears, {@link Armor#NONE} when not read. */
    public record Threat(String uuid, String type, Point position, double distance, Armor armor) {
        public Threat {
            armor = armor == null ? Armor.NONE : armor;
        }

        /** A threat whose armor is not known. */
        public Threat(String uuid, String type, Point position, double distance) {
            this(uuid, type, position, distance, Armor.NONE);
        }

        /** What a weapon is chosen against. */
        public Foe foe() {
            return new Foe(type, armor);
        }
    }

    public record Ally(String name, Point position, double distance) {
    }

    /** A weapon at the base: the container it lies in and the item. */
    public record Stocked(Point at, String item) {
    }

    /**
     * What getting away has not worked on lately where the body stands: trying it again unchanged gains nothing.
     *
     * @param walk uuids no calm walk (away, to an ally, home) got farther from
     * @param run uuids a sprint got no farther from: the body is cornered by them
     * @param back uuids got away from before, and met again each time the job went on: they stand in its way
     */
    public record Flight(Set<String> walk, Set<String> run, Set<String> back) {
        public static final Flight NONE = new Flight(Set.of(), Set.of(), Set.of());

        public Flight {
            walk = Set.copyOf(walk);
            run = Set.copyOf(run);
            back = Set.copyOf(back);
        }
    }

    /**
     * Everything a decision reads.
     *
     * @param name the bot's own player name (not an ally)
     * @param base the base place, or null
     * @param baseWeapons the weapons at the base
     * @param canBurrow the ground here can be dug and sealed
     * @param night a hole is worth it only while waiting gets something: day (mobs burn) or health back
     * @param canHeal fed enough to regenerate, or food held
     * @param outOfReach uuids a hand-to-hand fight found no way to (a ledge): fought only from range
     * @param loyal a carried trident has Loyalty: it is thrown, and comes back
     * @param scene what a wind-charge smash needs that does not depend on the foe ({@link Scenes#base}); {@link Scene#NONE} for none
     * @param glide wings and sky for a glide-boost escape ({@link Glides}); {@link Glides.Setup#NONE} for none
     * @param fought uuids lately fought: one that makes more foes while it lives (an evoker) is not let go at the threat radius
     * @param ward what the body guards besides itself, or null
     * @param helpless uuids of the players that hold nothing to fight with, or are badly hurt themselves: no one to stay with
     * @param flight what getting away has not worked on here
     */
    public record Situation(Vitals vitals, Point position, List<Sighting> seen, Inventory inventory, String name, Point base,
                            List<Stocked> baseWeapons, boolean canBurrow, boolean night, boolean canHeal, Set<String> outOfReach,
                            boolean loyal, Scene scene, Glides.Setup glide, Set<String> fought, Ward ward, Set<String> helpless,
                            Flight flight) {
        public Situation {
            flight = flight == null ? Flight.NONE : flight;
            helpless = helpless == null ? Set.of() : Set.copyOf(helpless);
            glide = glide == null ? Glides.Setup.NONE : glide;
            fought = fought == null ? Set.of() : Set.copyOf(fought);
        }

        /** A situation whose body guards only itself. */
        public Situation(Vitals vitals, Point position, List<Sighting> seen, Inventory inventory, String name, Point base,
                         List<Stocked> baseWeapons, boolean canBurrow, boolean night, boolean canHeal, Set<String> outOfReach,
                         boolean loyal, Scene scene, Glides.Setup glide, Set<String> fought) {
            this(vitals, position, seen, inventory, name, base, baseWeapons, canBurrow, night, canHeal, outOfReach, loyal, scene,
                    glide, fought, null, Set.of(), Flight.NONE);
        }

        /** A situation whose body has no glide setup. */
        public Situation(Vitals vitals, Point position, List<Sighting> seen, Inventory inventory, String name, Point base,
                         List<Stocked> baseWeapons, boolean canBurrow, boolean night, boolean canHeal, Set<String> outOfReach,
                         boolean loyal, Scene scene) {
            this(vitals, position, seen, inventory, name, base, baseWeapons, canBurrow, night, canHeal, outOfReach, loyal, scene,
                    Glides.Setup.NONE, Set.of());
        }
    }

    /**
     * Hostiles within the threat radius and roughly level with us, nearest first. An archer is one within its bow's
     * range, and a blaze that is after a player as far off as a fight reaches, for it shoots from 48 blocks; a mob the held weapons would shoot or throw at is one within the bow's stand-off band, which a sniper
     * backs off to while the mob still comes.
     */
    public static List<Threat> threats(List<Sighting> seen, Point position, DefensePolicy policy, Inventory inventory, boolean loyal) {
        return threats(seen, position, policy, inventory, loyal, Set.of());
    }

    /**
     * The threats, with a summoner already fought ({@link Profiles#first}) kept as far as a fight reaches: it backs off
     * and sends the next vexes, so out of the threat radius is not over. One that fights hand to hand or with a bow and
     * was just fought counts to {@link #FOUGHT_RANGE}.
     */
    public static List<Threat> threats(List<Sighting> seen, Point position, DefensePolicy policy, Inventory inventory, boolean loyal,
                                       Set<String> fought) {
        List<Threat> out = new ArrayList<>();
        Map<Foe, Boolean> shoots = new HashMap<>();
        for (Sighting e : seen) {
            if (e.at() == null || !e.hostile()) continue;
            boolean sky = Profiles.GHAST.equals(e.type());
            if (!sky && Math.abs(e.at().y() - position.y()) > THREAT_DY) continue;
            double d = e.at().dist(position);
            double limit = policy.threatRadius();
            if (ARCHERS.contains(e.type())) limit = Math.max(limit, ARCHER_RANGE);
            if (BLAZE.equals(e.type()) && e.angry()) limit = Math.max(limit, FIGHT_RADIUS_MAX);
            if (fought.contains(String.valueOf(e.uuid()))) {
                if (Profiles.first(e.type())) limit = Math.max(limit, FIGHT_RADIUS_MAX);
                else if (Profiles.presses(e.type()) || ARCHERS.contains(e.type())) limit = Math.max(limit, FOUGHT_RANGE);
            }
            if (d > limit && !inventory.counts().isEmpty()) {
                boolean ranged = shoots.computeIfAbsent(e.foe(), f -> {
                    Tactic tactic = Tactics.tactic(f, inventory, loyal).tactic();
                    return tactic != null && RANGED_STYLES.contains(tactic.style());
                });
                if (ranged) limit = Math.max(limit, sky ? Weapons.SKY_KEEP[1] : Weapons.SNIPE_KEEP[1]);
            }
            if (d <= limit) out.add(new Threat(String.valueOf(e.uuid()), e.type(), e.at(), d, e.armor()));
        }
        out.sort(Comparator.comparingDouble(Threat::distance));
        return out;
    }

    /** {@code own} and the hostiles within the threat radius of the ward and roughly level with it, nearest to the body first. */
    private static List<Threat> withWard(List<Threat> own, Situation s, DefensePolicy policy) {
        Point ward = at(s.ward());
        List<Threat> out = new ArrayList<>(own);
        for (Sighting e : s.seen()) {
            if (e.at() == null || !e.hostile() || Profiles.neverEngaged(e.type())) continue;
            if (Math.abs(e.at().y() - ward.y()) > THREAT_DY || e.at().dist(ward) > policy.threatRadius()) continue;
            String uuid = String.valueOf(e.uuid());
            if (own.stream().anyMatch(t -> t.uuid().equals(uuid))) continue;
            out.add(new Threat(uuid, e.type(), e.at(), e.at().dist(s.position()), e.armor()));
        }
        out.sort(Comparator.comparingDouble(Threat::distance));
        return out;
    }

    private static Point at(Ward ward) {
        return new Point(ward.x(), ward.y(), ward.z());
    }

    /** The radius a fight looks in: the threat radius, widened to the farthest threat seen, so a fight never ends done with an archer still shooting. */
    public static int fightRadius(List<Threat> seen, DefensePolicy policy) {
        double far = 0.0;
        for (Threat t : seen) far = Math.max(far, t.distance());
        return (int) Math.min(FIGHT_RADIUS_MAX, Math.ceil(Math.max(policy.threatRadius(), far)));
    }

    /** Other players (people and other bots) within the ally radius, nearest first. */
    public static List<Ally> allies(List<Sighting> seen, String name, Point position, DefensePolicy policy) {
        List<Ally> out = new ArrayList<>();
        for (Sighting e : seen) {
            if (!PLAYER.equals(e.type()) || e.at() == null || (e.name() == null ? name == null : e.name().equals(name))) continue;
            double d = e.at().dist(position);
            if (d <= policy.allyRadius()) out.add(new Ally(String.valueOf(e.name()), e.at(), d));
        }
        out.sort(Comparator.comparingDouble(Ally::distance));
        return out;
    }

    /** The best melee weapon held, or null. */
    public static String bestWeapon(Inventory inventory) {
        for (String w : WEAPONS) if (inventory.count(w) > 0) return w;
        return null;
    }

    /** True when a calm walk would not do: escape at a sprint instead. */
    static boolean pressed(Situation s, List<Threat> seen) {
        Threat nearest = seen.get(0);
        return s.night() || seen.size() > 1 || nearest.distance() < ESCAPE_NEAR || Profiles.RANGED.contains(nearest.type())
                || (nearest.type().equals(CREEPER) && nearest.distance() < CREEPER_SWELL);
    }

    /** Blocks per tick a zombie-speed chaser (vanilla 0.23 attribute, about 4.3 blocks a second) covers. */
    static final double CHASE_PACE = 4.317 / 20.0;
    /** Ticks to dig a hole three deep and lid it, measured live. */
    static final double DIG_TICKS = 55.0;

    /**
     * A run away: a held ender pearl is thrown when the nearest threat keeps up and the throw gains ground
     * ({@link Pearls#escape}), the rest is the sprint.
     */
    static GuardAction escape(Situation s, DefensePolicy policy, List<Threat> seen, String reason) {
        if (Glides.escape(seen.get(0).distance(), s.vitals().health(), policy.floorHealth(), s.glide(),
                s.inventory().count("minecraft:wind_charge"), s.inventory().count("minecraft:firework_rocket"))) {
            return new GuardAction(Kind.ESCAPE, reason + ", gliding off on wind charges", null, null, null, null, null, seen, null, false, true);
        }
        int pearls = s.inventory().count("minecraft:ender_pearl");
        Pearls.Hop hop = pearls <= 0 ? null
                : Pearls.escape(seen.get(0).distance(), CHASE_PACE, Pursuit.SPRINT_SPEED / 20.0, s.vitals().health(), pearls);
        if (hop == null) return GuardAction.of(Kind.ESCAPE, reason, null, seen);
        return new GuardAction(Kind.ESCAPE, reason + ", throwing a pearl", null, null, null, null, null, seen, null, true);
    }

    public static GuardAction decide(Situation s, DefensePolicy policy) {
        boolean low = s.vitals().health() <= policy.floorHealth();
        // a hurt body that got away from the summoner stays away
        List<Threat> seen = threats(s.seen(), s.position(), policy, s.inventory(), s.loyal(), low ? Set.of() : s.fought()).stream()
                .filter(t -> !standsOff(t, s)).toList();
        // a hurt guard looks after itself first: what is near its ward alone is no reason to act
        List<Threat> foes = low || s.ward() == null ? seen : withWard(seen, s, policy);
        List<Ally> friends = allies(s.seen(), s.name(), s.position(), policy);
        List<Sighting> able = s.helpless().isEmpty() ? s.seen()
                : s.seen().stream().filter(e -> !s.helpless().contains(String.valueOf(e.uuid()))).toList();
        List<Ally> fighters = allies(able, s.name(), s.position(), policy);
        Ally ally = fighters.isEmpty() ? null : fighters.get(0);
        if (foes.isEmpty()) {
            // the next mob of the night would find it as hurt as the last one left it
            if (low && ally == null && s.night() && s.canHeal() && s.canBurrow()) {
                return GuardAction.of(Kind.BURROW, "hurt at night: healing in a hole", null, List.of());
            }
            return GuardAction.of(Kind.NONE, "no threat near", null, List.of());
        }
        Point base = s.base() != null && s.base().dist(s.position()) <= policy.baseRadius() ? s.base() : null;
        String near = a(foes.get(0)) + " near";  // every reason says what the bot reacts to
        List<Point> mates = friends.stream().map(Ally::position).toList();  // the smash's splash would hurt them

        // where getting away from the nearest has not worked, the next thing is tried
        boolean noWalk = !seen.isEmpty() && s.flight().walk().contains(seen.get(0).uuid());
        boolean cornered = !seen.isEmpty() && s.flight().run().contains(seen.get(0).uuid());
        boolean inTheWay = !seen.isEmpty() && s.flight().back().contains(seen.get(0).uuid());

        if (low) {
            String hurt = "hurt, " + near;
            if (ally != null && !noWalk) return GuardAction.of(Kind.REGROUP, hurt + ": staying with " + ally.name(), ally.position(), seen);
            if (base != null && !noWalk) return GuardAction.of(Kind.SHELTER, hurt + ": going home", base, seen);
            if (s.canBurrow() && (s.night() || s.canHeal())) {
                Threat spoiler = seen.stream().filter(Guard::spoilsDigging).findFirst().orElse(null);
                if (spoiler == null || cornered) return GuardAction.of(Kind.BURROW, hurt + ": hiding in a hole", null, seen);
                return escape(s, policy, seen, "hurt, " + a(spoiler) + " too close to dig in: running");
            }
            if (cornered) return stand(s, seen, mates);
            return escape(s, policy, seen, hurt + " and nowhere to hide: running");
        }

        for (Threat t : seen) {
            if (Profiles.neverEngaged(t.type())) return GuardAction.of(Kind.ESCAPE, "getting away from " + a(t), null, seen);
        }

        // a creeper on the body ends every other fight, so it is dealt with first: knocked back and left, or run from
        Threat fuse = seen.stream().filter(t -> t.type().equals(CREEPER) && t.distance() <= CREEPER_ON).findFirst().orElse(null);
        Threat target = null;
        Plan plan = null;
        Threat presser = null;
        Plan pressing = null;
        for (Threat t : fuse != null ? List.of(fuse) : s.ward() == null ? foes : closestFirst(foes, at(s.ward()))) {
            Plan p = fuse != null ? Tactics.upClose(t.foe(), s.inventory(), s.scene().at(t.position(), mates)) : Tactics.tactic(t.foe(), s.inventory(), s.loyal(), s.scene().at(t.position(), mates));
            if (p.avoids()) continue;
            if (s.outOfReach().contains(t.uuid()) && !RANGED_STYLES.contains(p.tactic().style())) continue;
            if (target == null || (!Profiles.first(target.type()) && Profiles.first(t.type()))) {
                target = t;
                plan = p;
            }
            if (presser == null && presses(t)) {
                presser = t;
                pressing = p;
            }
        }
        // Any mob on the bot holds it, not only the nearest: a vex nearer still must not hide the axe behind it.
        if (target != null && presser != null && Profiles.first(target.type()) && heldBy(presser, target)) {
            target = presser;
            plan = pressing;
        }
        if (target != null && s.ward() != null) {
            return new GuardAction(Kind.FIGHT, "fighting the " + name(target.type()) + " to guard " + s.ward().name(), target.uuid(),
                    plan.weapon(), null, at(s.ward()), (double) policy.threatRadius(), foes, plan.tactic());
        }
        if (target != null) {
            return new GuardAction(Kind.FIGHT, "fighting the " + name(target.type()) + (ally != null ? " beside " + ally.name() : ""),
                    target.uuid(), plan.weapon(), null, ally != null ? ally.position() : null, ally != null ? ALLY_LEASH : null, seen,
                    plan.tactic());
        }
        if (seen.isEmpty()) return GuardAction.of(Kind.NONE, near + " " + s.ward().name() + ", nothing to fight it with", null, foes);
        if (base != null) {
            Stocked pick = null;
            double[] best = null;
            for (Stocked c : s.baseWeapons()) {
                if (c.at().dist(s.position()) > policy.baseRadius()) continue;
                double[] r = rank(c, s.position());
                if (best == null || r[0] < best[0] || (r[0] == best[0] && r[1] < best[1])) {
                    pick = c;
                    best = r;
                }
            }
            if (pick != null) {
                return new GuardAction(Kind.ARM, near + ": fetching the " + name(pick.item()) + " from the base", null, pick.item(),
                        pick.at(), null, null, seen, null);
            }
        }
        String unarmed = s.outOfReach().contains(seen.get(0).uuid())
                ? near + " but out of reach"
                : near + " and no weapon" + (bestWeapon(s.inventory()) != null ? " for it" : "");
        if (ally != null && !noWalk) return GuardAction.of(Kind.REGROUP, unarmed + ": staying with " + ally.name(), ally.position(), seen);
        if (base != null && !noWalk) return GuardAction.of(Kind.SHELTER, unarmed + ": going home", base, seen);
        boolean pressed = pressed(s, seen);
        if ((cornered || inTheWay) && !(s.night() && s.canBurrow())) return stand(s, seen, mates);
        if (!s.night()) {
            if (pressed || noWalk) return escape(s, policy, seen, unarmed + ": running");
            return GuardAction.of(Kind.WALK_AWAY, unarmed + ": walking away", null, seen);
        }
        if (s.canBurrow() && fuse == null && !(seen.get(0).type().equals(CREEPER) && pressed)) {
            return GuardAction.of(Kind.BURROW, unarmed + ": hiding in a hole", null, seen);
        }
        if (cornered || inTheWay) return stand(s, seen, mates);
        return escape(s, policy, seen, unarmed + " and nowhere to hide: running");
    }

    /**
     * Whether the two can do nothing to each other: running from it does not settle it, and the body found no way to it to
     * fight, or must not. Waiting for it would be forever, so it is left be until something changes. One never engaged
     * that running does get away from is run from every time.
     */
    private static boolean standsOff(Threat t, Situation s) {
        // a ghast behind rock: what it shoots at the body is turned back on it wherever the body goes
        if (Profiles.GHAST.equals(t.type()) && s.outOfReach().contains(t.uuid())) return true;
        boolean cornered = s.flight().run().contains(t.uuid());
        return (cornered || s.flight().back().contains(t.uuid())) && s.outOfReach().contains(t.uuid())
                || cornered && Profiles.neverEngaged(t.type());
    }

    /** Cornered by the nearest, or finding it in the way again: it is fought with whatever is held, whatever the health. */
    private static GuardAction stand(Situation s, List<Threat> seen, List<Point> mates) {
        Threat t = seen.get(0);
        Plan plan = Tactics.cornered(t.foe(), s.inventory(), s.loyal(), s.scene().at(t.position(), mates));
        return new GuardAction(Kind.FIGHT, (s.flight().run().contains(t.uuid()) ? "cornered by " + a(t) : a(t) + " in the way again") + ": fighting it with "
                + (plan.weapon() == null ? "bare hands" : "the " + name(plan.weapon())), t.uuid(), plan.weapon(), null, null, null,
                seen, plan.tactic());
    }

    /** By how near each is to the body or to its ward, whichever is nearer. */
    private static List<Threat> closestFirst(List<Threat> foes, Point ward) {
        return foes.stream().sorted(Comparator.comparingDouble(t -> Math.min(t.distance(), t.position().dist(ward)))).toList();
    }

    /** Best weapon first, then nearest; a stocked item that is no melee weapon is a fault. */
    private static double[] rank(Stocked c, Point from) {
        int i = WEAPONS.indexOf(c.item());
        if (i < 0) throw new IllegalArgumentException("not a melee weapon: " + c.item());
        return new double[] {i, c.at().dist(from)};
    }

    private static String name(String type) {
        return type.startsWith(M) ? type.substring(M.length()).replace('_', ' ') : type.replace('_', ' ');
    }

    private static String a(Threat t) {
        String n = name(t.type());
        return ("aeiou".indexOf(n.charAt(0)) >= 0 ? "an " : "a ") + n;
    }

    /**
     * Whether the foe reaches the body before its hole is dug and lidded, and running helps: a vex flies through the
     * blocks, so no hole keeps it out, a shooter hits the body all the while it digs, and a walker the body cannot outrun
     * is no worse at the hole than on the run.
     */
    static boolean spoilsDigging(Threat t) {
        if (t.type().equals(M + "vex")) return true;
        if (SHOOTERS.contains(t.type())) return t.distance() <= ARCHER_RANGE;
        if (!Profiles.MELEE.contains(t.type()) && !t.type().equals(CREEPER)) return false;
        double pace = Profiles.pace(t.type());
        return pace < Pursuit.SPRINT_SPEED / 20.0 && t.distance() < digRoom(t.type());
    }

    /** How far off a walker must be for the body to finish a hole before it arrives. */
    static double digRoom(String type) {
        return Profiles.pace(type) * DIG_TICKS + 1.0;
    }

    /** Whether the foe is on the body hand to hand, near enough to land its blows while the body aims elsewhere. */
    private static boolean presses(Threat t) {
        return Profiles.presses(t.type()) && t.distance() <= Profiles.pressRange(t.type());
    }

    /** Whether a pressing foe is fought before the other one: the other is out of the body's own reach. */
    private static boolean heldBy(Threat presser, Threat other) {
        return presses(presser) && other.distance() > TargetPicker.MELEE_PRESS;
    }
}
