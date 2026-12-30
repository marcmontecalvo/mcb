package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.world.Armor;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Which fighting styles each mob gets, in preference order, and how much health it has. */
public final class Profiles {
    private static final String M = "minecraft:";

    /** The mobs that attack on sight: the body's one list. */
    public static final Set<String> HOSTILE = Hostiles.HOSTILE;
    public static final double DEFAULT_ANIMAL_HEALTH = 10.0;
    public static final double DEFAULT_MOB_HEALTH = 20.0;

    /** One way of fighting a profile may name; {@link Tactics} turns the first one the kit allows into a tactic. */
    public enum Step {
        MELEE, SNIPE, THROW, CHARGE, HIT_AND_BACK, SHIELDED, HUNT, SMASH, DEFLECT
    }

    /**
     * @param steps preference order; empty: never engaged
     * @param noGaze never look at its eyes (enderman)
     * @param first fought before nearer mobs (the evoker, before its vexes)
     */
    public record Profile(List<Step> steps, boolean noGaze, boolean first) {
        public Profile {
            steps = List.copyOf(steps);
        }

        Profile(Step... steps) {
            this(List.of(steps), false, false);
        }
    }

    /** Hangs in the open sky and shoots from there: how far above the body it is says nothing of whether it is a threat. */
    static final String GHAST = M + "ghast";

    /** Anything without a profile: an animal. */
    public static final Profile HUNT = new Profile(Step.HUNT);

    /** Hurt from range: walking calmly away from them only gets the bot shot in the back. */
    public static final Set<String> RANGED = names("skeleton stray bogged pillager illusioner witch blaze ghast breeze evoker");

    /**
     * The game's {@code #undead} entity type tag (#skeletons + #zombies + wither + phantom): they heal from harming, are
     * hurt by healing, and take Smite.
     */
    public static final Set<String> UNDEAD = names("zombie husk drowned zombie_villager skeleton stray wither_skeleton bogged "
            + "parched phantom zombified_piglin zoglin wither skeleton_horse zombie_horse camel_husk zombie_nautilus "
            + "frostbite");
    /** Immune to fire: a Fire Aspect burn adds nothing against these. */
    public static final Set<String> FIRE_IMMUNE = names("blaze ghast magma_cube wither wither_skeleton strider zombified_piglin "
            + "ender_dragon");
    /** The mobs of the water, the targets of Impaling (the game's #sensitive_to_impaling). */
    public static final Set<String> AQUATIC = names("guardian elder_guardian squid glow_squid dolphin cod salmon "
            + "tropical_fish pufferfish turtle axolotl drowned");
    /** Immune to poison. */
    public static final Set<String> ARTHROPODS = names("spider cave_spider");
    /** The game's {@code #arthropod} tag (#sensitive_to_bane_of_arthropods): the targets of Bane of Arthropods. */
    public static final Set<String> SENSITIVE_TO_BANE = names("spider cave_spider silverfish endermite bee");
    /** Hit hard enough that one well inside a splash is worth a potion. */
    public static final Set<String> BRUTES = names("vindicator ravager evoker piglin_brute wither_skeleton");
    /** Mobs that close in to fight. */
    public static final Set<String> MELEE = names("zombie husk drowned zombie_villager frostbite vindicator ravager piglin_brute "
            + "wither_skeleton zombified_piglin spider cave_spider silverfish endermite hoglin zoglin vex slime magma_cube "
            + "enderman piglin");
    /** Melee mobs whose one hit costs so much that they are met before they are in reach (see {@link #pressRange}). */
    public static final Set<String> HEAVY = names("vindicator ravager piglin_brute hoglin");

    /** Melee mobs that hit for about a quarter of a full health bar through iron armour. */
    private static final Set<String> HARD = names("vex wither_skeleton enderman piglin zombified_piglin zoglin");

    /** Movement speed attributes read from the game (an angry enderman's and zombified piglin's include the boost). */
    private static final Map<String, Double> SPEED = Map.ofEntries(
            Map.entry(M + "zombie", 0.23), Map.entry(M + "husk", 0.23), Map.entry(M + "drowned", 0.23),
            Map.entry(M + "zombie_villager", 0.23), Map.entry(M + "zombified_piglin", 0.28), Map.entry(M + "vindicator", 0.35),
            Map.entry(M + "piglin_brute", 0.35), Map.entry(M + "piglin", 0.35), Map.entry(M + "ravager", 0.3),
            Map.entry(M + "spider", 0.3), Map.entry(M + "cave_spider", 0.3), Map.entry(M + "hoglin", 0.3),
            Map.entry(M + "zoglin", 0.3), Map.entry(M + "enderman", 0.45), Map.entry(M + "frostbite", 0.21));
    private static final double DEFAULT_SPEED = 0.25;

    /** How fast a mob closes on foot over flat ground, in blocks per tick. */
    public static double pace(String type) {
        double speed = SPEED.getOrDefault(type, DEFAULT_SPEED);
        return speed * speed / 0.454;
    }

    /** About what one melee hit of this mob costs a body in iron armour on hard; 0 for anything that is not {@link #MELEE}. */
    public static double blow(String type) {
        if (!MELEE.contains(type)) return 0;
        return HEAVY.contains(type) ? 10 : HARD.contains(type) ? 5 : 2.5;
    }

    /** What a hit of these takes on hard before any armor; one not listed is judged by {@link #blow(String)} alone. */
    private static final Map<String, Double> RAW = Map.of(M + "vindicator", 19.5, M + "piglin_brute", 19.5, M + "ravager", 18.0,
            M + "vex", 13.5, M + "zombie", 4.5, M + "husk", 4.5, M + "zombie_villager", 4.5);

    /** As {@link #blow(String)}, less where the armor worn is known to stop more than iron does. */
    public static double blow(String type, Armor worn) {
        double rough = blow(type);
        Double raw = RAW.get(type);
        if (raw == null || rough == 0) return rough;
        double left = Weapons.reduceByArmor(raw, worn, 0) * (1 - Math.min(20, worn.protection()) / 25);
        return Math.min(rough, left);
    }

    /** Mobs that hurt from range and keep their distance. */
    public static final Set<String> ARCHERS = names("pillager skeleton stray bogged witch blaze ghast illusioner breeze");
    /** Mobs a fire resistance potion is drunk against. */
    public static final Set<String> FIRE_MOBS = names("blaze ghast magma_cube wither");

    private static final Map<String, Profile> PROFILES = profiles();
    /** The profiles with no step: read off {@link #PROFILES}, so a type is never engaged in exactly one place. */
    private static final Set<String> NEVER_ENGAGED = Collections.unmodifiableSortedSet(new TreeSet<>(PROFILES.entrySet().stream()
            .filter(entry -> entry.getValue().steps().isEmpty()).map(Map.Entry::getKey).collect(Collectors.toSet())));
    private static final Map<String, Double> ANIMAL_HEALTH = pairs("""
            pig 10 cow 10 mooshroom 10 sheep 8 chicken 4 rabbit 3 goat 10 cod 3 salmon 3 tropical_fish 3 pufferfish 3
            squid 10 glow_squid 10 turtle 30 frog 10 armadillo 12 camel 32 sniffer 14""");
    // a slime or magma cube is taken at its biggest common size; "player" is a commanded attack (no armour counted)
    private static final Map<String, Double> MOB_HEALTH = pairs("""
            zombie 20 husk 20 drowned 20 zombie_villager 20 frostbite 24 spider 16 cave_spider 12
            silverfish 8 endermite 8 slime 16 magma_cube 16 witch 26 vindicator 24 hoglin 40 zoglin 40 piglin_brute 50 wither_skeleton 20 breeze 30 vex 14
            evoker 24 skeleton 20 stray 20 bogged 16 pillager 24 enderman 40 creeper 20 illusioner 32 ravager 100 player 20
            piglin 16 zombified_piglin 20 blaze 20 ghast 10""");

    private Profiles() {
    }

    private static Set<String> names(String list) {
        return Arrays.stream(list.split("\\s+")).map(n -> M + n).collect(Collectors.toUnmodifiableSet());
    }

    private static Map<String, Double> pairs(String text) {
        String[] words = text.trim().split("\\s+");
        Map<String, Double> out = new HashMap<>();
        for (int i = 0; i < words.length; i += 2) out.put(M + words[i], Double.parseDouble(words[i + 1]));
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Profile> profiles() {
        Map<String, Profile> out = new HashMap<>();
        // A bow alone beats running from a mob best met in melee: shoot it as it comes. "player" is a commanded
        // attack's target (the owner's order): a 20-health melee target, never an animal to hunt.
        put(out, new Profile(Step.MELEE, Step.SNIPE), "silverfish endermite slime magma_cube witch piglin zombified_piglin");
        // a mace smash from a ledge: first against the brutes and the zombie groups (they walk to the foot of any drop and
        // a smash one-shots them), after plain melee for the rest (they are small, quick, or armored enough to be a trade)
        put(out, new Profile(Step.SMASH, Step.MELEE, Step.SNIPE), "zombie husk drowned zombie_villager frostbite vindicator");
        put(out, new Profile(Step.MELEE, Step.SMASH, Step.SNIPE), "spider cave_spider hoglin zoglin piglin_brute wither_skeleton player");
        // the breeze deflects arrows; a vex is too small and quick to shoot
        put(out, new Profile(Step.MELEE), "breeze vex");
        // it flees a player inside 8 blocks: melee landed 0-1 hits in 10 trials while its vexes wore the bot down
        // (20261124T014222Z), so the bow first (a Loyalty trident's throw stands in for the bow wherever there is none)
        put(out, new Profile(List.of(Step.SNIPE, Step.THROW, Step.MELEE), false, true), "evoker");
        put(out, new Profile(Step.SNIPE, Step.THROW, Step.MELEE), "skeleton stray bogged pillager illusioner blaze");
        // the owner's order: the bow, the spear's charge past its fuse or the trident's throw, then close in
        put(out, new Profile(Step.SNIPE, Step.CHARGE, Step.THROW, Step.HIT_AND_BACK), "creeper");
        // a ravager (100 health, a 12-point bite) is met only behind a shield (a blocked bite can stun it); else it
        // is shot as it comes, never met. That holds after a smash too: with no shield only one that kills from the air
        // opens (live, December 29: a plain mace and a sword lost 4 of 40 such fights, the sword alone none of 30)
        put(out, new Profile(Step.SMASH, Step.SHIELDED, Step.SNIPE, Step.THROW), "ravager");
        put(out, new Profile(Step.SNIPE, Step.THROW), "phantom");
        // its own fireball hit back kills it, so nothing is needed but to stand where it shoots
        put(out, new Profile(Step.SNIPE, Step.THROW, Step.DEFLECT), GHAST.substring(M.length()));
        put(out, new Profile(List.of(Step.MELEE), true, false), "enderman");
        put(out, new Profile(), "warden guardian elder_guardian ender_dragon wither");
        return Collections.unmodifiableMap(out);
    }

    private static void put(Map<String, Profile> out, Profile profile, String names) {
        for (String name : names.split("\\s+")) out.put(M + name, profile);
    }

    /** The profile of an entity type; an animal's {@link #HUNT} when it has none. */
    /** Whether a body stands before it and trades blows with no shield: a ravager's bite is too hard for that. */
    static boolean metInTheOpen(String type) {
        return of(type).steps().contains(Step.MELEE);
    }

    public static Profile of(String type) {
        return PROFILES.getOrDefault(type, HUNT);
    }

    /** Whether the type has a profile of its own. */
    public static boolean has(String type) {
        return PROFILES.containsKey(type);
    }

    /** Whether the bot never trades blows with it: a warden, guardian, elder guardian, ender dragon, wither. */
    public static boolean neverEngaged(String type) {
        return of(type).steps().isEmpty();
    }

    /**
     * Every never-engaged type, sorted and unmodifiable: the one copy. Each fight order carries it to the body's fight
     * op (OpRequest), which keeps these out of its nearest-fightable pick and ends the fight when one closes in. A
     * creeper is not here: it is fought by hit-and-back (the owner's order) and only kept at a distance by styles that
     * would trade blows with it.
     */
    public static Set<String> neverEngagedTypes() {
        return NEVER_ENGAGED;
    }

    public static boolean first(String type) {
        return of(type).first();
    }

    /**
     * Whether a mob of this type at arm's length is dealt with before a foe further off: one that fights hand to hand
     * and stays there. A vex does not count: it flits in and out, and only its evoker's death stops them coming.
     */
    public static boolean presses(String type) {
        return MELEE.contains(type) && !(M + "vex").equals(type);
    }

    /**
     * How near a mob that {@link #presses} takes the fight from a foe further off: hand to hand for most, a second of
     * its run sooner for a {@link #HEAVY} one, so the body has turned and drawn its blade before the first blow. 0 for
     * a mob that never does.
     */
    public static double pressRange(String type) {
        if (!presses(type)) return 0;
        return HEAVY.contains(type) ? 6.0 : TargetPicker.MELEE_PRESS;
    }

    /** Max health of a mob fought in melee; one not listed is taken as a zombie's. */
    public static double health(String type) {
        return MOB_HEALTH.getOrDefault(type, DEFAULT_MOB_HEALTH);
    }

    /** Max health of an animal hunted for drops; one not listed (or null) is taken as a pig's. */
    public static double animalHealth(String type) {
        return type == null ? DEFAULT_ANIMAL_HEALTH : ANIMAL_HEALTH.getOrDefault(type, DEFAULT_ANIMAL_HEALTH);
    }
}
