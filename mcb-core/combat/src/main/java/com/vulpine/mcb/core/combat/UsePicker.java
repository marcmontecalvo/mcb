package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.world.Armor;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Food and potions: what the bot carries to heal, buff and throw, and the one use that suits this moment. Pure; the
 * caller carries the choice out with the body's eat, drink and throw ops and asks again after every use.
 *
 * <p>The order, first that applies wins:
 * <ol>
 * <li><b>fire</b>: burning without fire resistance: splash it on itself, else drink it.
 * <li><b>cure</b>: milk for a withering: ahead of healing with no foe near, in a fight only when no heal is left.
 * <li><b>heal</b> at {@link #HEAL_AT} or below. With a foe close ({@link #CLOSE}) there is no time to stand and
 *     drink for 1.6 s: a healing splash on itself (instant), a golden apple, then a drink. With foes farther off it
 *     drinks and keeps the splash. It never eats or drinks where the foes could kill it before that is down
 *     ({@link #outlasts}): then only a splash heals, and without one it fights on or runs. With no foe around ({@link #QUIET}) food heals: it eats while the bar is short of
 *     full and spends a potion only when it cannot regenerate at all.
 * <li><b>hungry</b>: at {@link #SPRINT_FOOD} it cannot sprint: it eats once no foe is close.
 * <li><b>throw</b> where the splash takes foes but never the bot: it breaks 5 to 5.25 blocks off toward them (a
 *     thrown potion reaches about 5.5), past nearer foes and short of farther ones. Harming on the living (healing on
 *     the undead, a splash kept back for itself), weakness on melee brutes, slowness on a melee pack, poison on the
 *     living.
 * <li><b>buff</b>: strength for a group or a brute coming, swiftness against archers, fire resistance against fire
 *     mobs: drunk while they are still {@link #DRINK_CLEAR} away, else splashed on itself while none is within its
 *     splash.
 * <li><b>apple</b>: with golden apples to spare ({@link #APPLE_RESERVE}) and no foe within {@link #DRINK_CLEAR}, one is
 *     eaten before a crowd arrives, or at {@link #TOP_UP_AT} in a lull.
 * <li><b>feed</b>: no foe around: eat the best plain food when hungry or hurt (a golden apple is kept for a fight).
 * </ol>
 * {@link #fightFloor} is the health a fight breaks off at so the bot can heal.
 */
public final class UsePicker {
    private static final String M = "minecraft:";
    private static final String POTION = M + "potion";
    private static final String SPLASH = M + "splash_potion";
    private static final String LINGERING = M + "lingering_potion";
    private static final Set<String> POTION_ITEMS = Set.of(POTION, SPLASH, LINGERING);
    private static final Set<String> THROWN = Set.of(SPLASH, LINGERING);
    private static final Set<String> GOLDEN_APPLES = Set.of(M + "golden_apple", M + "enchanted_golden_apple");
    /** What either golden apple feeds, in the game. */
    private static final int GOLDEN_APPLE_NUTRITION = 4;

    private static final String INSTANT_HEALTH = M + "instant_health";
    private static final String INSTANT_DAMAGE = M + "instant_damage";
    private static final String REGENERATION = M + "regeneration";
    private static final String STRENGTH = M + "strength";
    private static final String SPEED = M + "speed";
    private static final String FIRE_RESISTANCE = M + "fire_resistance";
    private static final String WEAKNESS = M + "weakness";
    private static final String SLOWNESS = M + "slowness";
    private static final String POISON = M + "poison";
    private static final String WITHER = M + "wither";
    private static final String MILK = M + "milk_bucket";
    private static final double CURE_DAMAGE = 5.0; // a withering that will cost this much is worth the milk

    /** Health (5 hearts) at which a fight breaks off to heal. */
    public static final int HEAL_AT = 10;
    /** A foe this near leaves no time to stand and drink or eat. */
    public static final double CLOSE = 6.0;
    /** A buff is drunk only while every foe is farther than this. */
    public static final double DRINK_CLEAR = 7.0;
    /** No foe this near: out of the fight, food does the healing. */
    public static final double QUIET = 16.0;
    /** Golden apples kept back for {@link #HEAL_AT}; those over it are eaten ahead of a crowd and in a lull. */
    static final int APPLE_RESERVE = 2;
    /** This many foes coming are a crowd, worth an apple's two hearts of absorption and its regeneration beforehand. */
    static final int CROWD = 5;
    /** With apples to spare one is eaten at this health while every foe is {@link #DRINK_CLEAR} off. */
    static final int TOP_UP_AT = 14;
    /** Foes this near are coming: drink for them. */
    public static final double BUFF_RANGE = 16.0;
    /** A splash reaches an entity within 4 blocks of where it breaks. */
    public static final double SPLASH_RADIUS = 4.0;
    /** A throw breaks at least this far off: its splash misses the bot. */
    public static final double THROW_SAFE = 5.0;
    /**
     * A thrown potion (speed 0.5, gravity 0.05, drag 0.99, thrown 20 degrees above the look) reaches about 5.5 blocks
     * on level ground: a throw breaks between THROW_SAFE and THROW_REACH toward the foes.
     */
    public static final double THROW_REACH = 5.25;
    /** The throw's flight in seconds: foes are judged where they will be by then. */
    public static final double LAND_S = 0.6;
    /** A foe this near the throw's line catches the potion. */
    public static final double PATH_CLEAR = 1.0;
    /** A potion caught nearer splashes the bot too. */
    public static final double SELF_CLEAR = SPLASH_RADIUS + 0.75;
    /** Blocks a second a melee foe of unknown course is taken to close at. */
    public static final double CHARGE_SPEED = 6.0;
    /** Ticks a body stands still to eat or drink something. */
    private static final int USE_TICKS = 32;
    /** Ticks between one mob's melee hits. */
    private static final int HIT_TICKS = 20;
    /** A vex flies through its target and has to come round again: in a raid a whole swarm lands about one hit in 24 ticks. */
    private static final int VEX_HIT_TICKS = 40;
    /** How long a golden apple's own regeneration runs. */
    private static final int APPLE_REGENERATION = 100;
    /** A charging foe stops this near the bot. */
    public static final double MELEE_REACH = 1.0;
    /** No harmful splash while a flyer is this near. */
    public static final double FLYER_CLEAR = 8.0;
    /** A splash for a mate is aimed this far above its feet. */
    static final double MATE_CHEST = 1.0;
    /** A harmful splash breaks no nearer an ally. */
    public static final double FRIEND_CLEAR = SPLASH_RADIUS + 0.5;
    /** A throw is worth it at this much splash, summed over the foes it takes. */
    public static final double NEED = 1.2;
    /** ...or this much with a brute taken at {@link #BRUTE_WEIGHT} or more. */
    public static final double NEED_BRUTE = 0.5;
    public static final double BRUTE_WEIGHT = 0.5;
    /** A buff with less than this many ticks left is taken again. */
    public static final int BUFF_LEFT = 200;
    public static final int EAT_BELOW = 14;
    /** Health regenerates at or above this food level. */
    public static final int REGEN_FOOD = 18;
    public static final int FULL_FOOD = 20;
    /** At or below, a player cannot sprint. */
    public static final int SPRINT_FOOD = 6;
    /** Healing splashes kept for the bot before one is thrown at undead. */
    public static final int HEAL_RESERVE = 1;

    /** Too quick to lead. */
    private static final Set<String> FLYERS = Set.of(M + "vex", M + "phantom");
    /** Harming does a witch 15%. */
    private static final Set<String> MAGIC_RESISTANT = Set.of(M + "witch");

    private UsePicker() {
    }

    public enum Kind {
        EAT, DRINK, THROW
    }

    /** A stack the bot can eat, drink or throw. */
    public record Held(int slot, String item, int count, String potion, List<Vitals.Effect> effects, double nutrition) {
        public Held {
            effects = List.copyOf(effects);
        }

        public Vitals.Effect effect(String id) {
            return effects.stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
        }

        /**
         * The consumables among the pack's slots: a potion stack with contents, a golden apple (a fight item the
         * shared food table leaves out, so everyday eating never spends it), and a food the table {@code facts} knows,
         * with its nutrition.
         */
        public static List<Held> of(Inventory inventory, ItemFacts facts) {
            List<Held> out = new ArrayList<>();
            for (Inventory.Stack s : inventory.stacks()) {
                if (s.count() < 1) continue;
                if (POTION_ITEMS.contains(s.item())) {
                    if (!s.effects().isEmpty()) out.add(new Held(s.slot(), s.item(), s.count(), s.potion(), s.effects(), 0));
                } else if (GOLDEN_APPLES.contains(s.item())) {
                    out.add(new Held(s.slot(), s.item(), s.count(), null, List.of(), GOLDEN_APPLE_NUTRITION));
                } else if (MILK.equals(s.item())) {
                    out.add(new Held(s.slot(), s.item(), s.count(), "milk", List.of(), 0));
                } else if (facts.isFood(s.item())) {
                    out.add(new Held(s.slot(), s.item(), s.count(), null, List.of(), facts.nutrition(s.item())));
                }
            }
            out.sort(Comparator.comparingInt(Held::slot));
            return out;
        }
    }

    /** The bot's own state: its vitals (health, hunger, absorption, fire, effects) and where it stands. */
    public record Self(Vitals vitals, Point at, Armor worn) {
        /** Armor not known. */
        public Self(Vitals vitals, Point at) {
            this(vitals, at, Armor.NONE);
        }

        public Self wearing(Armor armor) {
            return new Self(vitals, at, armor);
        }

        /** From the parts; the effects by id. */
        public Self(double health, Point at, int food, double saturation, double absorption, int fireTicks,
                Map<String, Vitals.Effect> effects) {
            this(new Vitals(health, Math.max(20, health), food, saturation, List.copyOf(effects.values()), absorption,
                    fireTicks), at);
        }

        public static Self of(Vitals vitals, Pose pose) {
            return new Self(vitals, new Point(pose.x(), pose.y(), pose.z()));
        }

        public double health() {
            return vitals.health();
        }

        public int food() {
            return vitals.food();
        }

        public double absorption() {
            return vitals.absorption();
        }

        public int fireTicks() {
            return vitals.fireTicks();
        }

        /** The effect runs, with more than {@code atLeast} ticks left. */
        public boolean active(String id, int atLeast) {
            Vitals.Effect e = vitals.effect(id);
            return e != null && e.lasts(atLeast);
        }

        boolean active(String id) {
            return active(id, 0);
        }
    }

    /** @param velocity blocks a second; null: not known */
    public record Foe(String uuid, String type, Point at, double distance, Point velocity) {
        /** From the entity, with the velocity it reports (null: not known). */
        public static Foe of(Entity e) {
            Entity.Velocity v = e.velocity();
            return of(e, v == null ? null : new Point(v.x(), v.y(), v.z()));
        }

        public static Foe of(Entity e, Point velocity) {
            return new Foe(e.uuid(), e.type(), new Point(e.x(), e.y(), e.z()), 0, velocity);
        }
    }

    /** The foes with their distance from {@code here}, nearest first. */
    public static List<Foe> ranged(List<Foe> foes, Point here) {
        return foes.stream().map(f -> new Foe(f.uuid(), f.type(), f.at(), here.dist(f.at()), f.velocity()))
                .sorted(Comparator.comparingDouble(Foe::distance)).toList();
    }

    /**
     * One use: {@code at} (a throw) is {@link ThrowAt#SELF}, a mob or the point it breaks at.
     *
     * @param reason fire, heal, hungry, harm, weaken, slow, poison, buff, feed, support
     * @param targets the foes a throw should reach
     * @param duration ticks the effect lasts (a throw's mark)
     */
    public record Use(Kind kind, String item, String reason, String potion, ThrowAt at, String effect, List<String> targets,
            int duration) {
        public Use {
            targets = List.copyOf(targets);
        }

        private Use(Kind kind, String item, String reason) {
            this(kind, item, reason, null, null, null, List.of(), 0);
        }

        /** How a job step reports it. */
        public Map<String, Object> summary() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("action", kind.name().toLowerCase());
            out.put("purpose", reason);
            out.put("item", item);
            if (potion != null && !potion.isEmpty()) out.put("potion", potion);
            if (kind == Kind.THROW) {
                out.put("at", at == null || at.kind() == ThrowAt.Kind.POINT ? "point"
                        : at.kind() == ThrowAt.Kind.SELF ? "self" : at.entity());
                out.put("targets", targets.size());
            }
            return out;
        }
    }

    // --- choosing --------------------------------------------------------------------

    /**
     * A splash for a hurt mate, to break at its chest, or null. {@code hurt}: the strongest healing splash, while more than
     * {@link #HEAL_RESERVE} are held (those are the bot's own); else a regeneration splash for a sore one. Null while the
     * last one thrown at that mate has yet to show ({@link Marks#SUPPORTED}) or its regeneration still works.
     */
    public static Use mateHeal(List<Held> items, boolean hurt, String mate, Point feet, Map<String, Set<String>> marks) {
        Set<String> seen = marks.getOrDefault(mate, Set.of());
        String effect = hurt ? INSTANT_HEALTH : REGENERATION;
        if (seen.contains(Marks.IN_FLIGHT) || seen.contains(Marks.SUPPORTED) || (!hurt && seen.contains(effect))) return null;
        List<Held> found = with(items, effect, Set.of(SPLASH));
        if (found.isEmpty() || (hurt && found.stream().mapToInt(Held::count).sum() <= HEAL_RESERVE)) return null;
        Held h = found.get(0);
        // at its feet a few blocks off the potion meets the floor inside the body's own refusal distance
        return new Use(Kind.THROW, h.item(), "support", h.potion(), ThrowAt.point(feet.x(), feet.y() + MATE_CHEST, feet.z()), effect,
                List.of(mate), h.effect(effect).ticksLeft());
    }

    @SafeVarargs
    private static Use first(Supplier<Use>... options) {
        for (Supplier<Use> option : options) {
            Use use = option.get();
            if (use != null) return use;
        }
        return null;
    }

    /** Stacks of {@code kinds} carrying the effect, strongest first. */
    private static List<Held> with(List<Held> items, String effect, Set<String> kinds) {
        return items.stream().filter(h -> kinds.contains(h.item()) && h.effect(effect) != null)
                .sorted(Comparator.<Held>comparingInt(h -> -h.effect(effect).amplifier()).thenComparingInt(Held::slot)).toList();
    }

    private static Use drink(List<Held> items, String effect, String reason) {
        List<Held> found = with(items, effect, Set.of(POTION));
        if (found.isEmpty()) return null;
        Held h = found.get(0);
        return new Use(Kind.DRINK, h.item(), reason, h.potion(), null, effect, List.of(), h.effect(effect).ticksLeft());
    }

    private static Use splashSelf(List<Held> items, String effect, String reason) {
        List<Held> found = with(items, effect, Set.of(SPLASH));
        if (found.isEmpty()) return null;
        Held h = found.get(0);
        return new Use(Kind.THROW, h.item(), reason, h.potion(), ThrowAt.SELF, effect, List.of(), h.effect(effect).ticksLeft());
    }

    private static Use goldenApple(List<Held> items, Self body) {
        var healing = body.vitals().effect(REGENERATION);
        // one is already working; a totem's regeneration runs far longer than an apple's, and its hearts are soon gone
        if (body.absorption() > 0 || healing != null && healing.ticksLeft() <= APPLE_REGENERATION) return null;
        return items.stream().filter(h -> GOLDEN_APPLES.contains(h.item()))
                .max(Comparator.<Held>comparingInt(h -> h.item().equals(M + "enchanted_golden_apple") ? 1 : 0)
                        .thenComparingInt(h -> -h.slot()))
                .map(best -> new Use(Kind.EAT, best.item(), "heal")).orElse(null);
    }

    private static Use eat(List<Held> items, String reason) {
        return items.stream()
                .filter(h -> h.potion() == null && !GOLDEN_APPLES.contains(h.item()) && !POTION_ITEMS.contains(h.item()))
                .max(Comparator.<Held>comparingDouble(Held::nutrition).thenComparingInt(h -> -h.slot()))
                .map(h -> new Use(Kind.EAT, h.item(), reason)).orElse(null);
    }

    private static Use fire(Self body, List<Held> items) {
        if (body.fireTicks() <= 0 || body.active(FIRE_RESISTANCE)) return null;
        return first(() -> splashSelf(items, FIRE_RESISTANCE, "fire"), () -> drink(items, FIRE_RESISTANCE, "fire"));
    }

    private static Use regenDrink(List<Held> items, Self body) {
        return body.active(REGENERATION) ? null : drink(items, REGENERATION, "heal");
    }

    /**
     * Milk for a withering: out of the fight when what is left of it would cost a good deal or kill,
     * in the fight only when hurt (the caller has tried the heals first). Never with a foe in reach.
     */
    private static Use cure(Self body, List<Held> items, double near) {
        if (near < CLOSE || !body.active(WITHER)) return null;
        var wither = body.vitals().effect(WITHER);
        double left = (double) wither.ticksLeft() / Math.max(1, 40 >> wither.amplifier());
        boolean worth = near > QUIET ? left >= CURE_DAMAGE || left >= body.health() : body.health() <= HEAL_AT;
        if (!worth) return null;
        for (Held h : items) {
            if (MILK.equals(h.item())) return new Use(Kind.DRINK, h.item(), "cure", h.potion(), null, null, List.of(), 0);
        }
        return null;
    }

    private static Use heal(Self body, List<Held> items, List<Foe> foes, double near) {
        if (body.health() > HEAL_AT) return null;
        if (!outlasts(body.health() + body.absorption(), foes, body.worn())) {
            return first(
                    () -> splashSelf(items, INSTANT_HEALTH, "heal"),
                    () -> body.active(REGENERATION) ? null : splashSelf(items, REGENERATION, "heal"));
        }
        if (near > QUIET) { // out of the fight: food heals, a potion only when it cannot
            if (!body.active(WITHER)) { // a withering outpaces what food gives back
                if (body.food() < FULL_FOOD) {
                    Use fed = eat(items, "feed");
                    if (fed != null) return fed;
                }
                if (body.food() >= REGEN_FOOD) return null;
            }
            return first(
                    () -> drink(items, INSTANT_HEALTH, "heal"),
                    () -> regenDrink(items, body),
                    () -> goldenApple(items, body),
                    () -> splashSelf(items, INSTANT_HEALTH, "heal"));
        }
        if (near < CLOSE) { // no time to stand and drink
            return first(
                    () -> splashSelf(items, INSTANT_HEALTH, "heal"),
                    () -> goldenApple(items, body),
                    () -> drink(items, INSTANT_HEALTH, "heal"),
                    () -> regenDrink(items, body),
                    () -> body.active(REGENERATION) ? null : splashSelf(items, REGENERATION, "heal"));
        }
        return first(
                () -> drink(items, INSTANT_HEALTH, "heal"),
                () -> goldenApple(items, body),
                () -> regenDrink(items, body),
                () -> splashSelf(items, INSTANT_HEALTH, "heal"));
    }

    // How each thrown effect scores the foes its splash reaches, the reason it is thrown for, and the score a throw
    // needs (a brute at the centre needs only 1).
    private interface Score {
        int of(Foe f, Set<String> marked);
    }

    private record Throw(String effect, String reason, Score score, boolean alone) {
    }

    private static final List<Throw> THROWS = List.of(
            new Throw(INSTANT_DAMAGE, "harm", (f, marked) -> Profiles.UNDEAD.contains(f.type()) ? -2
                    : MAGIC_RESISTANT.contains(f.type()) ? 0 : 1, true),
            // healing harms the undead, heals the rest
            new Throw(INSTANT_HEALTH, "harm", (f, marked) -> Profiles.UNDEAD.contains(f.type()) ? 1 : -2, true),
            new Throw(WEAKNESS, "weaken",
                    (f, marked) -> Profiles.MELEE.contains(f.type()) && !marked.contains(WEAKNESS) ? 1 : 0, true),
            new Throw(SLOWNESS, "slow",
                    (f, marked) -> Profiles.MELEE.contains(f.type()) && !marked.contains(SLOWNESS) ? 1 : 0, false),
            new Throw(POISON, "poison", (f, marked) -> Profiles.UNDEAD.contains(f.type())
                    || Profiles.ARTHROPODS.contains(f.type()) || marked.contains(POISON) ? 0 : 1, false));

    /**
     * Where the foe will be {@code t} seconds on: along its velocity, else (a melee foe of unknown course) charging
     * the bot at {@link #CHARGE_SPEED} up to {@link #MELEE_REACH}, else where it is (an archer keeps its distance).
     */
    private static Point at(Foe f, Point here, double t) {
        Point p = f.at();
        if (f.velocity() != null) return new Point(p.x() + f.velocity().x() * t, p.y(), p.z() + f.velocity().z() * t);
        if (!Profiles.MELEE.contains(f.type())) return p;
        double flat = p.flat(here);
        double step = Math.min(CHARGE_SPEED * t, Math.max(0.0, flat - MELEE_REACH));
        if (flat < 1e-6 || step <= 0) return p;
        return new Point(p.x() + (here.x() - p.x()) / flat * step, p.y(), p.z() + (here.z() - p.z()) / flat * step);
    }

    /**
     * Whether the foe, now or while the potion flies, stands on the throw's line nearer than SELF_CLEAR: it would
     * catch the potion inside the bot's own splash.
     */
    private static boolean catches(Foe f, Point here, double ux, double uz, double r) {
        for (double t : new double[] {0.0, LAND_S / 2, LAND_S}) {
            Point q = at(f, here, t);
            double dx = q.x() - here.x();
            double dz = q.z() - here.z();
            double along = dx * ux + dz * uz;
            if (0.0 < along && along <= Math.min(r, SELF_CLEAR) && Math.abs(dx * uz - dz * ux) <= PATH_CLEAR) return true;
        }
        return false;
    }

    /**
     * Where a throw may break: toward where each foe will be when it lands, as near it as the arc reaches
     * (THROW_SAFE to THROW_REACH from the bot), at its height. Never along a line some foe would catch the potion on
     * beside the bot, within FRIEND_CLEAR of a friend, or while a vex or phantom flies within FLYER_CLEAR.
     */
    private static List<Point> points(Point here, List<Foe> foes, List<Point> friends) {
        for (Foe f : foes) if (FLYERS.contains(f.type()) && f.at().flat(here) < FLYER_CLEAR) return List.of();
        List<Point> out = new ArrayList<>();
        for (Foe c : foes) {
            Point q = at(c, here, LAND_S);
            double flat = q.flat(here);
            if (flat < 1e-6) continue;
            double ux = (q.x() - here.x()) / flat;
            double uz = (q.z() - here.z()) / flat;
            double r = Math.min(Math.max(flat, THROW_SAFE), THROW_REACH);
            if (foes.stream().anyMatch(f -> catches(f, here, ux, uz, r))) continue;
            Point point = new Point(here.x() + ux * r, q.y(), here.z() + uz * r);
            if (friends.stream().allMatch(p -> point.dist(p) > FRIEND_CLEAR)) out.add(point);
        }
        return out;
    }

    /** How strongly a splash breaking at {@code point} takes the foe where it will be by then (the game's 1 - d/4). */
    private static double intensity(Foe f, Point here, Point point) {
        return Math.max(0.0, 1.0 - at(f, here, LAND_S).dist(point) / SPLASH_RADIUS);
    }

    private static Use throwAt(List<Held> items, List<Foe> foes, Map<String, Set<String>> marks, List<Point> friends,
            Point here) {
        List<Point> points = points(here, foes, friends);
        if (points.isEmpty()) return null;
        for (Throw t : THROWS) {
            List<Held> stacks = with(items, t.effect(), THROWN);
            if (t.effect().equals(INSTANT_HEALTH)) { // keep a healing splash for the bot itself
                int spare = stacks.stream().filter(h -> h.item().equals(SPLASH)).mapToInt(Held::count).sum() - HEAL_RESERVE;
                stacks = stacks.stream().filter(h -> !h.item().equals(SPLASH) || spare > 0).toList();
            }
            if (stacks.isEmpty()) continue;
            double bestTotal = 0;
            Point bestPoint = null;
            List<String> bestHit = null;
            for (Point point : points) {
                double total = 0;
                List<String> hit = new ArrayList<>();
                boolean brute = false;
                for (Foe f : foes) {
                    double weight = intensity(f, here, point);
                    if (weight <= 0) continue;
                    Set<String> marked = new HashSet<>(marks.getOrDefault(f.uuid(), Set.of()));
                    int value = t.score().of(f, marked);
                    if (value > 0 && marked.contains(Marks.IN_FLIGHT)) value = 0; // one is on its way
                    total += value * weight;
                    if (value > 0) {
                        hit.add(f.uuid());
                        brute = brute || (Profiles.BRUTES.contains(f.type()) && weight >= BRUTE_WEIGHT);
                    }
                }
                double need = t.alone() && brute ? NEED_BRUTE : NEED;
                if (total >= need && (bestPoint == null || total > bestTotal)) {
                    bestTotal = total;
                    bestPoint = point;
                    bestHit = hit;
                }
            }
            if (bestPoint != null) {
                Held h = stacks.get(0);
                return new Use(Kind.THROW, h.item(), t.reason(), h.potion(),
                        ThrowAt.point(bestPoint.x(), bestPoint.y(), bestPoint.z()), t.effect(), bestHit,
                        h.effect(t.effect()).ticksLeft());
            }
        }
        return null;
    }

    /** An apple from the stock over {@link #APPLE_RESERVE}, while no foe is near: before a crowd, or hurt in a lull. */
    private static Use spareApple(Self body, List<Held> items, List<Foe> foes) {
        if (foes.isEmpty() || foes.get(0).distance() < DRINK_CLEAR) return null;
        if (items.stream().filter(h -> GOLDEN_APPLES.contains(h.item())).mapToInt(Held::count).sum() <= APPLE_RESERVE) return null;
        boolean crowd = foes.stream().filter(f -> f.distance() <= QUIET + DRINK_CLEAR).count() >= CROWD;
        if (!crowd && body.health() > TOP_UP_AT) return null;
        Use apple = goldenApple(items, body);
        return apple == null ? null : new Use(Kind.EAT, apple.item(), body.health() > TOP_UP_AT ? "buff" : "heal");
    }

    private static Use buff(Self body, List<Held> items, List<Foe> foes) {
        List<Foe> coming = foes.stream().filter(f -> f.distance() <= BUFF_RANGE).toList();
        if (coming.isEmpty()) return null;
        boolean group = coming.size() >= 2;
        List<String> wants = new ArrayList<>();
        if (group || coming.stream().anyMatch(f -> Profiles.BRUTES.contains(f.type()))) wants.add(STRENGTH);
        if (group && coming.stream().anyMatch(f -> Profiles.ARCHERS.contains(f.type()))) wants.add(SPEED);
        if (coming.stream().anyMatch(f -> Profiles.FIRE_MOBS.contains(f.type()))) wants.add(FIRE_RESISTANCE);
        double near = coming.get(0).distance();
        for (String effect : wants) {
            if (body.active(effect, BUFF_LEFT)) continue;
            if (near >= DRINK_CLEAR) {
                Use use = drink(items, effect, "buff");
                if (use != null) return use;
            }
            if (near > SPLASH_RADIUS + 1) { // instant, and no foe shares the splash
                Use use = splashSelf(items, effect, "buff");
                if (use != null) return use;
            }
        }
        return null;
    }

    /**
     * The use that suits this moment, or null.
     *
     * @param foes with their distances ({@link #ranged}), nearest first
     * @param marks effects already thrown on foes by uuid ({@link Marks#active})
     * @param friends positions a harmful splash must not reach (players, allies)
     */
    public static Use decide(Self body, List<Held> items, List<Foe> foes, Map<String, Set<String>> marks, List<Point> friends) {
        double near = foes.isEmpty() ? Double.POSITIVE_INFINITY : foes.get(0).distance();
        return first(
                () -> fire(body, items),
                () -> near > QUIET ? cure(body, items, near) : null,
                () -> marks.getOrDefault(Marks.SELF, Set.of()).contains(Marks.IN_FLIGHT) ? null : heal(body, items, foes, near),
                () -> cure(body, items, near),
                () -> body.food() <= SPRINT_FOOD && near >= CLOSE ? eat(items, "hungry") : null,
                () -> throwAt(items, foes, marks, friends, body.at()),
                () -> buff(body, items, foes),
                () -> spareApple(body, items, foes),
                () -> near > QUIET && body.food() < FULL_FOOD && (body.health() < 20 || body.food() < EAT_BELOW)
                        ? eat(items, "feed") : null);
    }

    /**
     * Whether a body with this much health (absorption included) is still alive once it has stood {@link #USE_TICKS}
     * eating or drinking among these foes. Each foe hits once a second from when it is in reach. A hit shields the
     * body from the next for half a second, so no more than two foes' hits land in full: the two that cost most.
     */
    static boolean outlasts(double health, List<Foe> foes, Armor worn) {
        double lost = foes.stream().mapToDouble(f -> hits(f, worn)).boxed()
                .sorted(Comparator.reverseOrder()).limit(2).mapToDouble(d -> d).sum();
        return lost < health;
    }

    /** The same, the armor worn not known. */
    static boolean outlasts(double health, List<Foe> foes) {
        return outlasts(health, foes, Armor.NONE);
    }

    /** What one foe's hits cost while the body stands {@link #USE_TICKS}. */
    private static double hits(Foe foe, Armor worn) {
        double arrival = Math.max(0, foe.distance() - MELEE_REACH) / CHARGE_SPEED * 20;
        int again = "minecraft:vex".equals(foe.type()) ? VEX_HIT_TICKS : HIT_TICKS;
        return arrival > USE_TICKS ? 0 : Profiles.blow(foe.type(), worn) * (1 + Math.floor((USE_TICKS - arrival) / again));
    }

    /** Something held heals: a healing potion of any kind, regeneration, or a golden apple. */
    public static boolean canHeal(List<Held> items) {
        return items.stream().anyMatch(h -> GOLDEN_APPLES.contains(h.item())
                || ((h.item().equals(POTION) || h.item().equals(SPLASH))
                        && (h.effect(INSTANT_HEALTH) != null || h.effect(REGENERATION) != null)));
    }

    /**
     * The health a fight breaks off at: {@link #HEAL_AT} while something held heals (kept under the health left, so
     * the fight still runs), else {@code floor}. A heal that takes standing still counts only if the body would
     * {@link #outlasts outlast} these foes in reach at that health: otherwise breaking off gains nothing.
     */
    public static int fightFloor(Self body, List<Held> items, List<Foe> foes, int floor) {
        if (!canHeal(items)) return floor;
        boolean splash = items.stream().anyMatch(h -> SPLASH.equals(h.item())
                && (h.effect(INSTANT_HEALTH) != null || h.effect(REGENERATION) != null));
        List<Foe> inReach = foes.stream().map(f -> new Foe(f.uuid(), f.type(), f.at(), 0, f.velocity())).toList();
        if (!splash && !outlasts(HEAL_AT, inReach, body.worn())) return floor;
        return Math.max(Math.max(floor, Math.min(HEAL_AT, (int) Math.ceil(body.health()) - 2)), 0);
    }
}
