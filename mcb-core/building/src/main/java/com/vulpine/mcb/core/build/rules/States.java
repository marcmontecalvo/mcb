package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.tend.Dials;
import com.vulpine.mcb.core.tend.Lanterns;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Classification of blockstates for the build rules (build_plan.py): what a state is, what it needs,
 * and how a template state compares with a live one. States are canonical strings; null is a cell
 * that is not loaded and is never assumed air or support.
 */
public final class States {
    public static final Set<String> AIR = Set.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air");
    private static final BlockState AIR_STATE = BlockState.parse(BlockState.AIR);
    public static final String WATER = "minecraft:water", LAVA = "minecraft:lava";
    static final String DIRT = "minecraft:dirt", GRASS = "minecraft:grass_block";
    private static final String BUBBLE_COLUMN = "minecraft:bubble_column";
    public static final Set<String> FLUIDS = Set.of(WATER, LAVA);
    /** Always water, yet carry no {@code waterlogged} property. */
    public static final Set<String> WATER_PLANTS = Set.of("minecraft:seagrass", "minecraft:tall_seagrass",
        "minecraft:kelp", "minecraft:kelp_plant", BUBBLE_COLUMN);
    /** Blocks a placement simply replaces. */
    public static final Set<String> REPLACEABLE;

    static {
        Set<String> r = new HashSet<>(AIR);
        r.addAll(FLUIDS);
        for (String n : List.of("short_grass", "grass", "tall_grass", "snow", "fern", "large_fern", "dead_bush", "vine")) {
            r.add("minecraft:" + n);
        }
        REPLACEABLE = Set.copyOf(r);
    }

    /**
     * Details go on once the structure (walls, floors, stairs, roof) is up, the way a person builds:
     * windows, lights, pots and furniture last. Placed early, glass and flower pots closed the body in
     * on an eave slab twice (runs 20261117T144843447702Z, 20261117T155135309814Z). Words in the block
     * name; anything else is structure.
     */
    public static final List<String> DETAIL_WORDS = List.of(
        "glass", "potted_", "flower_pot", "lantern", "torch", "chain", "trapdoor", "_sign", "banner", "carpet",
        "candle", "button", "pressure_plate", "rail", "_bed", "barrel", "chest", "bookshelf", "furnace", "smoker",
        "hopper", "crafting_table", "campfire", "anvil", "stonecutter", "lectern", "loom", "composter",
        "cauldron", "bell", "leaves", "flower", "item_frame");

    /** Properties that do not decide whether a cell is right; a rule applies to ids ending in {@code suffix}. */
    public record IgnoreRule(String suffix, Set<String> properties) {}

    private static final Map<String, String> OPPOSITE = Map.of("north", "south", "south", "north", "east", "west", "west", "east");
    private static final Set<String> SIDES = Set.of("north", "east", "south", "west");
    /** Server-driven or cosmetic properties: a cell with another value of these still counts as correct. */
    public static final List<IgnoreRule> DEFAULT_IGNORE = List.of(
        new IgnoreRule("", Set.of("distance", "persistent", "power", "powered", "waterlogged", "snowy",
            // books in a chiseled bookshelf
            "slot_0_occupied", "slot_1_occupied", "slot_2_occupied", "slot_3_occupied", "slot_4_occupied",
            "slot_5_occupied")),
        new IgnoreRule("farmland", Set.of("moisture")),
        new IgnoreRule("_stairs", Set.of("shape")),
        new IgnoreRule("_fence", SIDES),
        new IgnoreRule("_wall", Set.of("north", "east", "south", "west", "up")),
        new IgnoreRule("_pane", SIDES),
        new IgnoreRule("iron_bars", SIDES));
    /**
     * What a block shows of being filled, used or powered: nobody places it that way, and it changes while the block is
     * in use. What belongs inside is {@code Contents}' to see to.
     */
    static final List<IgnoreRule> IN_USE = List.of(
        new IgnoreRule("jukebox", Set.of("has_record")),
        new IgnoreRule("lectern", Set.of("has_book")),
        new IgnoreRule("brewing_stand", Set.of("has_bottle_0", "has_bottle_1", "has_bottle_2")),
        new IgnoreRule("furnace", Set.of("lit")),
        new IgnoreRule("smoker", Set.of("lit")),
        new IgnoreRule("barrel", Set.of("open")),
        new IgnoreRule("hopper", Set.of("enabled")),
        new IgnoreRule("dispenser", Set.of("triggered")),
        new IgnoreRule("dropper", Set.of("triggered")),
        new IgnoreRule("crafter", Set.of("triggered", "crafting")));

    private static final int PARSE_CACHE_LIMIT = 1 << 16;
    private static final Map<String, BlockState> PARSED = new HashMap<>();
    private static final Map<String, Set<String>> IGNORED = new HashMap<>();
    public static final Map<String, int[]> VEC = Map.of(
        "north", new int[] {0, 0, -1}, "south", new int[] {0, 0, 1}, "west", new int[] {-1, 0, 0},
        "east", new int[] {1, 0, 0}, "up", new int[] {0, 1, 0}, "down", new int[] {0, -1, 0});

    private States() {}

    /**
     * Parses through a memo: rule passes run every server tick over the same few hundred states.
     * Ticks are single-threaded, so the memo is a plain map; it is dropped whole if it ever grows huge.
     */
    public static synchronized BlockState parse(String state) {
        BlockState s = PARSED.get(state);
        if (s == null) {
            if (PARSED.size() >= PARSE_CACHE_LIMIT) PARSED.clear();
            s = BlockState.parse(state);
            PARSED.put(state, s);
        }
        return s;
    }

    /** A fluid, water plant or waterlogged state: breaking beside it floods. */
    public static boolean isWet(String state) {
        if (state == null || state.isEmpty()) return false;
        BlockState s = parse(state);
        return FLUIDS.contains(s.name()) || WATER_PLANTS.contains(s.name()) || isWaterlogged(s);
    }

    /** Solid enough to count as a neighbour: not replaceable and not something that needs support itself. */
    public static boolean isSolid(String state, BlockFacts facts) {
        if (state == null) return false;
        String ident = parse(state).name();
        return !REPLACEABLE.contains(ident) && facts.of(ident).needsSupport() == null;
    }

    /** True if scaffolding can stand on the top face of the state. */
    public static boolean sturdyUp(String state, BlockFacts facts) {
        if (!isSolid(state, facts)) return false;
        BlockState s = parse(state);
        String ident = s.name();
        if (ident.equals(ItemIds.SCAFFOLDING)) return true;
        // Leaves are full cubes with an empty support shape (LeavesBlock): nothing that needs a
        // sturdy face below, scaffolding included, stands on them.
        if (ident.endsWith("_leaves")) return false;
        if (facts.of(ident).fullCube()) return true;
        String type = s.property("type");
        if (ident.endsWith("_slab") && ("top".equals(type) || "double".equals(type))) return true;
        return ident.endsWith("_stairs") && "top".equals(s.property("half"));
    }

    /**
     * Passable once the shell closes: air, replaceables, doors, gates, trapdoors and anything that
     * needs support (details). Sealed air is worked out from this.
     */
    public static boolean templatePassable(String state, BlockFacts facts) {
        String ident = parse(state).name();
        if (AIR.contains(ident) || REPLACEABLE.contains(ident)
            || ident.endsWith("_door") || ident.endsWith("_fence_gate") || ident.endsWith("_trapdoor")) {
            return true;
        }
        return facts.of(ident).needsSupport() != null;
    }

    /** What the block hangs on: "below", "above", "any_face", "facing_opposite", or null. */
    public static String supportKind(BlockState s, BlockFacts facts) {
        // The pack lists lanterns as unsupported; they hang from above or stand on a block.
        if (Lanterns.small(s.name())) return "true".equals(s.property("hanging")) ? "above" : "below";
        return facts.of(s.name()).needsSupport();
    }

    /** The cell that has to be solid for a block of this kind at {@code pos}, or null when none is named. */
    public static Cell supportCell(String kind, BlockState s, Cell pos) {
        int[] facing = VEC.get(s.properties().getOrDefault("facing", ""));
        if (kind.equals("below")) return pos.offset(0, -1, 0);
        if (kind.equals("above")) return pos.offset(0, 1, 0);
        if (kind.equals("any_face")) {
            String face = s.property("face");
            if ("floor".equals(face)) return pos.offset(0, -1, 0);
            if ("ceiling".equals(face)) return pos.offset(0, 1, 0);
        }
        if ((kind.equals("facing_opposite") || kind.equals("any_face")) && facing != null) {
            return pos.offset(-facing[0], -facing[1], -facing[2]);
        }
        return null;
    }

    public static boolean isDetail(String state) {
        String ident = parse(state).name();
        for (String w : DETAIL_WORDS) if (ident.contains(w)) return true;
        if (ident.equals("minecraft:end_rod")) return true; // a lamp: as structure one on each landing held up a stairwell
        // a plant or a light holds nothing up, and the building must not wait for its water
        return Tend.tended(parse(state));
    }

    /** Glass, panes and bars: what fills a window gap. */
    public static boolean isGlazing(String state) {
        String ident = parse(state).name();
        return ident.contains("glass") || ident.equals("minecraft:iron_bars");
    }

    public static boolean isDoor(String state) {
        return parse(state).name().endsWith("_door");
    }

    /** A block of the house's structure: not air, not a detail, not a door. What structure_done waits on. */
    public static boolean isStructure(String state) {
        return !AIR.contains(parse(state).name()) && !isDetail(state) && !isDoor(state);
    }

    /** A standing scaffolding block (null: not loaded, so no). */
    public static boolean isScaffolding(String state) {
        return state != null && parse(state).name().equals(ItemIds.SCAFFOLDING);
    }

    /** What the body places: closed (a Use opens it), a pot without its plant, dirt where a tool follows, a repeater as it is when new. */
    public static String placeState(String state) {
        BlockState s = parse(state);
        Tend.Next tended = Tend.next(s, AIR_STATE, true);
        if (tended != null) {
            if (tended.act() != Tend.Act.PUT) return state;
            // put down as it is drawn when nothing is to be used on it after that: a campfire burns from the start
            BlockState first = parse(tended.what());
            return first.name().equals(s.name()) && Tend.next(s, first, false).act() == Tend.Act.DONE ? state : tended.what();
        }
        if (s.name().startsWith("minecraft:potted_")) return Materials.POT;
        if (Materials.TOOL_USES.containsKey(s.name())) return "minecraft:dirt";
        if ("true".equals(s.property("open")) && !"upper".equals(s.property("half"))) {
            return Dials.fresh(s.with("open", "false").toString());
        }
        // scaffolding goes by its own rules
        return s.name().equals(ItemIds.SCAFFOLDING) ? state : Dials.fresh(state);
    }

    /** The properties {@link #DEFAULT_IGNORE} and {@link #IN_USE} skip for this block id. */
    public static synchronized Set<String> ignored(String ident) {
        return IGNORED.computeIfAbsent(ident, id -> {
            Set<String> out = new HashSet<>();
            for (IgnoreRule r : DEFAULT_IGNORE) if (id.endsWith(r.suffix())) out.addAll(r.properties());
            for (IgnoreRule r : IN_USE) if (id.endsWith(r.suffix())) out.addAll(r.properties());
            return Set.copyOf(out);
        });
    }

    /** The properties skipped when comparing against this target: the id's table, plus "open" on an upper half. */
    public static Set<String> ignoredFor(String target) {
        return ignoredFor(parse(target));
    }

    private static Set<String> ignoredFor(BlockState t) {
        Set<String> base = ignored(t.name());
        // The upper half follows the lower half, which is the one that is used.
        if (!"upper".equals(t.property("half")) || base.contains("open")) return base;
        Set<String> withOpen = new HashSet<>(base);
        withOpen.add("open");
        return withOpen;
    }

    /**
     * Does the live state satisfy the target, ignoring server-driven properties? Water in or out of the block is
     * ignored too: only {@link #classify} asks for a bucket.
     */
    public static boolean same(String target, String current) {
        return same(parse(target), parse(current));
    }

    private static boolean same(BlockState t, BlockState c) {
        if (AIR.contains(t.name()) && AIR.contains(c.name())) return true;
        if (t.name().equals(DIRT) && c.name().equals(GRASS)) return true; // grass spreads over it by itself, and would again
        if (!t.name().equals(c.name())) return false;
        if (FLUIDS.contains(t.name())) return true;
        Set<String> skip = ignoredFor(t);
        for (Map.Entry<String, String> e : t.properties().entrySet()) {
            if (skip.contains(e.getKey()) ? !Dials.byHand(t.name(), e.getKey()) : nobodySets(t.name(), e.getKey())) continue;
            if (e.getKey().equals("type") && awaitsOtherHalf(t, c)) continue;
            if (e.getKey().equals("facing") && turnedGate(t, c)) continue;
            if (!e.getValue().equals(c.property(e.getKey()))) return false;
        }
        return true;
    }

    /**
     * A gate that is drawn shut and looks the other way: whoever opens it from behind turns it round, a walking body too, and
     * shut it is the same gate either way.
     */
    private static boolean turnedGate(BlockState t, BlockState c) {
        if (!t.name().endsWith("_fence_gate") || !"false".equals(t.property("open")) || c.property("facing") == null) return false;
        return OPPOSITE.get(t.property("facing")).equals(c.property("facing"));
    }

    /** What redstone decides about the block, or how much of a cake is left. The shape of a rail comes with the rails beside it: {@code Rails} sees to that. */
    private static boolean nobodySets(String name, String property) {
        return Dials.driven(name, property) && !name.equals(ItemIds.SCAFFOLDING) || Dials.dialled(name, property) && !Dials.byHand(name, property);
    }

    /** Only what the block shows of being used changed (a barrel's lid, a hopper's redstone): nothing beside it can do more now. */
    public static boolean onlyInUse(String before, String after) {
        if (before == null || after == null) return false;
        BlockState a = parse(before), b = parse(after);
        if (!a.name().equals(b.name()) || !a.properties().keySet().equals(b.properties().keySet())) return false;
        for (Map.Entry<String, String> e : a.properties().entrySet()) {
            boolean shows = IN_USE.stream().anyMatch(r -> a.name().endsWith(r.suffix()) && r.properties().contains(e.getKey()));
            if (!shows && !e.getValue().equals(b.property(e.getKey()))) return false;
        }
        return true;
    }

    /**
     * Half a double chest goes down as a single one; putting the other half beside it joins the two (BodyBuild.place
     * sees to that). Two single chests somebody else stood side by side are taken as they are.
     */
    private static boolean awaitsOtherHalf(BlockState t, BlockState c) {
        String type = t.property("type");
        return t.name().endsWith("chest") && ("left".equals(type) || "right".equals(type)) && "single".equals(c.property("type"));
    }

    /** Whether a Use fixes the cell and what to hold: a door to toggle, a repeater to set, a pot waiting for its plant, dirt for a hoe. */
    public static UseFix useItem(String target, String current) {
        return useItem(parse(target), parse(current));
    }

    private static UseFix useItem(BlockState t, BlockState c) {
        String tid = t.name(), cid = c.name();
        if (Materials.TOOL_USES.containsKey(tid) && Materials.TOOL_BASES.contains(cid)) {
            return new UseFix(true, Materials.TOOL_USES.get(tid));
        }
        if (tid.startsWith("minecraft:potted_") && cid.equals(Materials.POT)) {
            for (String item : Materials.stateMaterials(t.toString(), BlockFacts.empty()).items().keySet()) {
                if (!item.equals(Materials.POT)) return new UseFix(true, item);
            }
            return UseFix.NO;
        }
        if (Dials.turn(t, c).isPresent() && t.properties().keySet().stream().anyMatch(p -> Dials.byHand(tid, p))
            && same(parse(Dials.fresh(t.toString())), parse(Dials.fresh(c.toString())))) {
            return new UseFix(true, null);
        }
        String open = t.property("open");
        if (tid.equals(cid) && ("true".equals(open) || "false".equals(open)) && !open.equals(c.property("open"))
            && !"upper".equals(t.property("half")) // using the lower half moves both halves
            && same(t, c.with("open", open))) {
            return new UseFix(true, null);
        }
        return UseFix.NO;
    }

    /** What one template cell needs given the live cell. {@code keepExisting} leaves any block where the template wants air. */
    public static Verdict classify(String target, String current, boolean keepExisting) {
        if (current == null) return Verdict.UNKNOWN;
        BlockState t = parse(target), c = parse(current);
        if (Dials.arm(t, c)) return Verdict.OK;
        if (Dials.moving(c)) return Verdict.UNKNOWN; // a block on its way; it is something else in a moment
        if (AIR.contains(t.name())) {
            if (Grove.grewHere(t, c)) return Verdict.OK;
            // A fluid cannot be broken; leave it.
            return AIR.contains(c.name()) || FLUIDS.contains(c.name()) || keepExisting ? Verdict.OK : Verdict.BREAK;
        }
        boolean open = REPLACEABLE.contains(c.name());
        if (FLUIDS.contains(t.name())) {
            // Flowing water or lava comes from its source; only the source is poured.
            if (isSource(t) ? holdsSource(t.name(), c) : open) return Verdict.OK;
            return open ? Verdict.POUR : Verdict.BREAK;
        }
        Tend.Next tended = Tend.next(t, c, open);
        if (tended != null) return tended(tended.act(), t, c);
        if (WATER_PLANTS.contains(t.name()) && !same(t, c)) {
            // A column bubbles by itself; the others are planted once their water is in.
            if (holdsSource(WATER, c)) return t.name().equals(BUBBLE_COLUMN) ? Verdict.OK : Verdict.PLACE;
            if (open) return Verdict.POUR;
        }
        if (same(t, c)) return isWaterlogged(t) && !isWaterlogged(c) ? Verdict.POUR : Verdict.OK;
        if (useItem(t, c).fixes()) return Verdict.USE;
        if (halfOfDouble(t, c)) return Verdict.PLACE; // the second slab goes on the half already there
        return open ? Verdict.PLACE : Verdict.BREAK;
    }

    private static Verdict tended(Tend.Act act, BlockState t, BlockState c) {
        return switch (act) {
            case DONE -> isWaterlogged(t) && !isWaterlogged(c) ? Verdict.POUR : Verdict.OK;
            // the upper half comes with the lower one
            case PUT, WAIT -> WATER_PLANTS.contains(t.name()) && !holdsSource(WATER, c) ? Verdict.POUR : Verdict.PLACE;
            case USE -> Verdict.TEND;
            case WRONG -> Verdict.BREAK;
        };
    }

    /** Still water or lava, the kind a bucket pours and scoops: level 0, or no level given. */
    public static boolean isSource(String state) {
        return state != null && isSource(parse(state));
    }

    private static boolean isSource(BlockState s) {
        return FLUIDS.contains(s.name()) && "0".equals(s.properties().getOrDefault("level", "0"));
    }

    private static boolean holdsSource(String fluid, BlockState c) {
        return fluid.equals(c.name()) ? isSource(c) : fluid.equals(WATER) && c.name().equals(BUBBLE_COLUMN);
    }

    /** A block of living coral: with no water beside it, it dies within seconds. */
    public static boolean livesInWater(String state) {
        String name = parse(state).name();
        return name.endsWith("_coral_block") && !name.startsWith("minecraft:dead_");
    }

    /** A block with a source of water in it. */
    public static boolean isWaterlogged(String state) {
        return state != null && isWaterlogged(parse(state));
    }

    private static boolean isWaterlogged(BlockState s) {
        return "true".equals(s.property("waterlogged"));
    }

    /** The full bucket that a {@link Verdict#POUR} cell takes. */
    public static String bucketFor(String target) {
        return parse(target).name().equals(LAVA) ? "minecraft:lava_bucket" : "minecraft:water_bucket";
    }

    /** A double slab target over a single slab of the same block: placing the second half completes it. */
    public static boolean halfOfDouble(String target, String current) {
        return halfOfDouble(parse(target), parse(current));
    }

    private static boolean halfOfDouble(BlockState t, BlockState c) {
        String ctype = c.property("type");
        return t.name().equals(c.name()) && "double".equals(t.property("type"))
            && ("bottom".equals(ctype) || "top".equals(ctype))
            && "false".equals(c.properties().getOrDefault("waterlogged", "false"));
    }
}
