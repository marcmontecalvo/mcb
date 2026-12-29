package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Loot;
import com.vulpine.mcb.core.item.MobFacts;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.redstone.purpose.ItemsProof.Feed;
import com.vulpine.mcb.core.redstone.purpose.ItemsProof.Wanted;
import com.vulpine.mcb.core.tend.Machines;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Tells what the machines of a drawing are for. It goes by what makes a machine what it is, not by drawings it knows: a sorter has hoppers that
 * let one item through, a farm cuts something that grows. What fits none of that is {@link Purpose.Kind#UNKNOWN}, with what a sign beside
 * it says; nothing is guessed.
 */
public final class Purposes {
    /** Items put into each lane of a sorter, of a kind it does not sort, and into a smelter: it takes some to be sure and few to be quick. */
    private static final int SORTED = 5, OTHERS = 7, SMELTED = 3, MOVED = 4;
    /** Lanes of a large sorter that are tried. */
    private static final int LANES = 3;
    /** What nobody sorts; the first that this sorter has no lane for is used. */
    private static final List<String> PLAIN = List.of("minecraft:cobblestone", "minecraft:dirt", "minecraft:sand", "minecraft:gravel", "minecraft:stick");
    /** Ticks for one item to be smelted, and for one hopper to pass one on. */
    private static final int SMELTING = 200, HOP = 8;
    private static final int GROWS = 72_000, MADE = 1_200;
    /** Ticks a stand brews, and the bottles it has room for. */
    private static final int BREWING = 400, BOTTLES = 3;
    /** Something that takes a whole slot, so that a box is soon full of it. */
    private static final String BULKY = "minecraft:wooden_shovel";
    private static final int HOPPER_SLOTS = 5;
    /** More chests than this nobody looks through for a handful of items. */
    private static final int FEW = 8;
    /** Ticks a machine takes beside what its hoppers and carts take, and those a cart takes for a rail. */
    private static final int SLACK = 200, RAIL = 10;
    /** Ticks in which a campfire kills what stands on it, and those a stream takes for a block. */
    private static final int BURNS = 400, DRIFTS = 20;
    /** Falling so many blocks kills most mobs. */
    private static final int DEADLY = 21, NARROW = 5;
    /** Cells in which the way of the mobs is looked for. */
    private static final int WAY = 4_000;
    /** A door in a larger box than this is not watched. */
    private static final int WATCHED = 60_000;
    /** How far from a machine its sign stands. */
    private static final int SIGN = 3, SIGNS = 4;
    /** On these, or in them, bone meal makes something grow. */
    private static final Set<String> SPREADS = Set.of("grass_block", "moss_block", "pale_moss_block", "seagrass", "sea_pickle", "water", "crimson_nylium", "warped_nylium", "rooted_dirt",
        "wheat", "carrots", "potatoes", "beetroots", "bamboo", "kelp", "cocoa", "glow_lichen", "sweet_berry_bush", "brown_mushroom", "red_mushroom", "big_dripleaf", "small_dripleaf",
        "sunflower", "lilac", "rose_bush", "peony", "melon_stem", "pumpkin_stem");
    private static final Set<String> LAMPS = Set.of("redstone_lamp", "copper_bulb", "exposed_copper_bulb", "weathered_copper_bulb", "oxidized_copper_bulb");
    private static final Set<String> CARRIES = Set.of("hopper", "dropper", "redstone_wire", "repeater", "comparator", "redstone_torch", "redstone_wall_torch", "lever", "redstone_block", "trapped_chest", "redstone_lamp");
    /** Beside nothing else these are doors, looks or a chest that fills another. */
    private static final Set<String> PLAINLY = Set.of("lever", "iron_door", "iron_trapdoor", "tripwire_hook", "tripwire", "lectern", "hopper", "trapped_chest", "target");

    private final Map<Cell, String> plan;
    private final Drawing drawing;
    private final Map<Cell, String> signs = new LinkedHashMap<>();
    /** Where items go in the whole drawing: the hoppers under a farm may be a machine of their own to look at. */
    private final ItemFlow flow;
    /** What belongs to a machine that was told already: the chests it fills, the switches that start it. */
    private final Set<Cell> taken = new LinkedHashSet<>();

    private Purposes(Map<Cell, String> plan, Map<Cell, CellData> data, List<List<Cell>> machines) {
        this.plan = plan;
        this.drawing = new Drawing(plan, data);
        for (Cell c : data.keySet()) {
            String words = drawing.words(c);
            if (!words.isEmpty()) signs.put(c, words);
        }
        flow = new ItemFlow(drawing, machines.stream().flatMap(List::stream).toList());
    }

    /**
     * What the machines of a drawing are for, one entry for each thing a machine does.
     *
     * @param plan the drawing's blocks where they stand in the world
     * @param data what is in them and written on them
     */
    public static List<Purpose> of(Map<Cell, String> plan, Map<Cell, CellData> data) {
        List<List<Cell>> machines = Machines.of(plan);
        Purposes all = new Purposes(plan, data, machines);
        List<Reading> readings = machines.stream().map(parts -> all.new Reading(parts)).toList();
        readings.forEach(Reading::plain);
        readings.forEach(Reading::rest);
        return readings.stream().flatMap(one -> one.found.stream()).toList();
    }

    /** One machine: parts that hang together. */
    private final class Reading {
        final List<Cell> parts;
        final Box box;
        final List<Cell> switches;
        final List<Purpose> found = new ArrayList<>();

        Reading(List<Cell> parts) {
            this.parts = parts;
            this.box = Box.around(parts);
            this.switches = parts.stream().filter(c -> drawing.name(c).equals("lever") || drawing.name(c).endsWith("_button")).filter(c -> Machines.wired(c, plan)).sorted().toList();
        }

        /** What one sees by what it does with items or plants. */
        void plain() {
            sorter();
            smelter();
            maker();
            boxes();
            brewer();
            carts();
            if (!has(Purpose.Kind.MAKER)) farm();
        }

        /** The others, unless they are part of one of those. */
        void rest() {
            if (has(Purpose.Kind.MAKER) || has(Purpose.Kind.FARM) || found.isEmpty() && parts.stream().anyMatch(taken::contains)) return;
            if (cannon()) dispenser();
            if (found.isEmpty()) mobs();
            if (found.isEmpty()) door();
            if (found.isEmpty()) lights();
            if (found.isEmpty()) dispenser();
            if (found.isEmpty()) mover();
            if (found.isEmpty()) unknown();
        }

        private boolean has(Purpose.Kind kind) {
            return found.stream().anyMatch(p -> p.kind() == kind);
        }

        private List<Cell> named(Predicate<String> name) {
            return parts.stream().filter(c -> name.test(drawing.name(c))).toList();
        }

        private void add(Purpose.Kind kind, String what, String because, boolean slow, Purpose.Trying trial) {
            put(kind, what, because, slow, trial, "");
        }

        private void untried(Purpose.Kind kind, String what, String because, String why) {
            put(kind, what, because, false, null, why);
        }

        private void put(Purpose.Kind kind, String what, String because, boolean slow, Purpose.Trying trial, String untried) {
            List<String> why = new ArrayList<>(List.of(because));
            Set<String> signs = signs();
            // round a whole hall there are signs of other things
            if (signs.size() <= SIGNS) signs.forEach(words -> why.add("a sign says \"" + words + "\""));
            found.add(new Purpose(kind, what, why, box, slow, trial, untried));
        }

        private Set<String> signs() {
            Set<String> out = new LinkedHashSet<>();
            Box near = box.grow(SIGN);
            signs.forEach((c, words) -> {
                if (near.contains(c)) out.add(words);
            });
            return out;
        }

        // ---- items sorted

        private void sorter() {
            List<Filter> all = named("comparator"::equals).stream().map(c -> Filter.read(drawing, c)).filter(f -> f != null).toList();
            if (all.isEmpty()) return;
            List<Filter> set = all.stream().filter(f -> f.item() != null).toList();
            Set<String> items = new TreeSet<>(set.stream().map(Filter::item).toList());
            if (set.isEmpty()) {
                untried(Purpose.Kind.SORTER, "sorts items", because(all), (all.size() == 1 ? "its filter is empty" : "its " + all.size() + " filters are empty") + ": the drawing does not say for which items");
                return;
            }
            String what = items.size() <= LANES ? "sorts " + list(items) + " out of the rest" : "sorts " + items.size() + " items, each into its own chests";
            Set<Cell> hoppers = new LinkedHashSet<>(all.stream().map(Filter::hopper).toList());
            List<Filter> tried = new ArrayList<>();
            List<Feed> feeds = new ArrayList<>();
            List<Wanted> wanted = new ArrayList<>();
            List<ItemsProof.Kept> kept = new ArrayList<>();
            Set<Cell> inputs = new LinkedHashSet<>();
            for (int i = 0; i < LANES && i < set.size(); i++) {
                Filter one = set.get(set.size() <= LANES ? i : i * (set.size() - 1) / (LANES - 1));
                Feed feed = into(one.hopper(), one.item(), SORTED);
                if (feed == null) feed = late(one.hopper(), one.item(), SORTED);
                if (feed == null) continue;
                tried.add(one);
                feeds.add(feed);
                kept.add(new ItemsProof.Kept(one.hopper(), one.item()));
                if (!feed.thrown()) inputs.add(feed.into());
                Set<Cell> lane = new LinkedHashSet<>(List.of(one.hopper()));
                lane.addAll(flow.after(List.of(one.below())));
                wanted.add(new Wanted(one.item(), SORTED, lane, "its own chest"));
            }
            for (Cell input : inputs) {
                String plain = PLAIN.stream().filter(item -> !items.contains(item)).findFirst().orElse(null);
                List<Cell> rest = stores(flow.after(List.of(input), hoppers), Set.of(input));
                if (plain == null || rest.isEmpty()) continue;
                feeds.add(new Feed(input, false, Map.of(plain, OTHERS), false));
                wanted.add(new Wanted(plain, OTHERS, rest, "the chest for the rest"));
            }
            int patience = HOP * (feeds.size() * OTHERS + 4 * LANES + 30);
            String good = (tried.size() < set.size() ? tried.size() + " of its " + set.size() + " lanes were tried: " : "") + list(tried.stream().map(Filter::item).toList())
                + " came into " + (tried.size() == 1 ? "its own chest" : "their own chests") + (inputs.isEmpty() ? "" : ", what it does not sort into the last");
            if (feeds.isEmpty()) untried(Purpose.Kind.SORTER, what, because(all), "nothing shows where items go in");
            else add(Purpose.Kind.SORTER, what, because(all), false, scene -> new ItemsProof(scene.world(), levers(), feeds, wanted, kept, patience, good));
        }

        private static String because(List<Filter> all) {
            return all.size() + (all.size() == 1 ? " hopper lets" : " hoppers let") + " only one kind of item through";
        }

        /** How somebody gets an item to a hopper: through the chest it comes from, or from the water that runs over it. */
        private Feed into(Cell hopper, String item, int count) {
            Set<Cell> before = flow.before(List.of(hopper));
            Cell chest = before.stream().filter(c -> drawing.store(c) && flow.in(c).isEmpty()).findFirst().orElse(null);
            if (chest != null) return new Feed(chest, false, Map.of(item, count), false);
            for (Cell c : before) {
                Cell over = c.offset(0, 1, 0);
                if (drawing.name(c).equals("hopper") && drawing.name(over).equals("water")) return new Feed(over, true, Map.of(item, count), false);
            }
            return null;
        }

        /** From another machine before it: straight into the last block of that. */
        private Feed late(Cell hopper, String item, int count) {
            return flow.in(hopper).stream().findFirst().map(c -> new Feed(c, false, Map.of(item, count), false)).orElse(null);
        }

        private List<Cell> stores(Collection<Cell> among, Collection<Cell> not) {
            return among.stream().filter(drawing::store).filter(c -> !not.contains(c)).toList();
        }

        /** Those of them out of which nothing goes on. */
        private List<Cell> ends(Collection<Cell> among, Collection<Cell> not) {
            return stores(among, not).stream().filter(c -> flow.out(c).isEmpty()).toList();
        }

        private List<Cell> levers() {
            return switches.stream().filter(c -> drawing.name(c).equals("lever")).filter(c -> "false".equals(drawing.property(c, "powered"))).toList();
        }

        // ---- items smelted

        private void smelter() {
            Set<Cell> furnaces = new LinkedHashSet<>();
            for (Cell c : named("hopper"::equals)) {
                Cell under = c.offset(0, -1, 0), over = c.offset(0, 1, 0), front = drawing.front(c);
                for (Cell near : List.of(under, over, front)) if (drawing.furnace(near)) furnaces.add(near);
            }
            List<Cell> whole = furnaces.stream().filter(f -> flow.in(f).contains(f.offset(0, 1, 0)) && flow.out(f).contains(f.offset(0, -1, 0))).sorted().toList();
            if (whole.isEmpty()) return;
            Cell one = whole.getFirst(), over = one.offset(0, 1, 0);
            Cell fuel = flow.in(one).stream().filter(c -> c.y() == one.y()).findFirst().orElse(null);
            Cell ore = source(over);
            Cell burns = fuel == null ? one : source(fuel);
            Set<Cell> past = flow.after(List.of(one.offset(0, -1, 0)));
            List<Cell> chests = stores(past, List.of());
            String what = "smelts what is put in, in " + whole.size() + (whole.size() == 1 ? " furnace" : " furnaces");
            String because = "hoppers fill and empty " + (whole.size() == 1 ? "a furnace" : whole.size() + " furnaces");
            if (chests.isEmpty()) {
                add(Purpose.Kind.SMELTER, what, because, false, scene -> new FurnaceProof(scene.world(), over, burns, one, SMELTED));
                return;
            }
            List<Feed> feeds = List.of(new Feed(burns, false, Map.of("minecraft:coal", 1), true), new Feed(ore, false, Map.of("minecraft:raw_iron", SMELTED), false));
            var wanted = new Wanted("minecraft:iron_ingot", SMELTED, chests, "its chest");
            int patience = SMELTING * SMELTED + HOP * (flow.before(List.of(over)).size() + past.size() + 5);
            String good = (whole.size() > 1 ? "one of its " + whole.size() + " furnaces was tried: " : "") + SMELTED + " raw iron became " + SMELTED + " iron ingots";
            add(Purpose.Kind.SMELTER, what, because, false, scene -> new ItemsProof(scene.world(), List.of(), feeds, List.of(wanted), List.of(), patience, good));
        }

        /** The chest that something comes from, or the block itself when it comes from none. */
        private Cell source(Cell c) {
            return flow.before(List.of(c)).stream().filter(b -> drawing.store(b) && flow.in(b).isEmpty()).findFirst().orElse(c);
        }

        // ---- items made from nothing, by blocks that pistons move

        private void maker() {
            List<Cell> pistons = named(name -> name.endsWith("piston"));
            if (pistons.size() < 2) return;
            Map<String, Integer> carpets = new TreeMap<>();
            for (Cell c : box.grow(1)) {
                String name = drawing.name(c);
                if (!name.endsWith("_carpet")) continue;
                for (String way : Drawing.WAYS) {
                    String near = drawing.name(Drawing.beside(c, way));
                    if (near.equals("slime_block") || near.equals("honey_block")) {
                        carpets.merge("minecraft:" + name, 1, Integer::sum);
                        break;
                    }
                }
            }
            String item = carpets.entrySet().stream().filter(e -> e.getValue() >= 3).map(Map.Entry::getKey).findFirst().orElse(null);
            if (item == null) return;
            long heated = parts.stream().filter(c -> drawing.name(c).equals("hopper") && holds(c, item) && drawing.furnace(drawing.front(c)) && !"down".equals(drawing.property(c, "facing"))).count();
            Cell gauge = named("comparator"::equals).stream().map(drawing::read).filter(c -> c != null && drawing.name(c).equals("hopper") && holds(c, item)).findFirst().orElse(null);
            String things = Proof.said(item) + "s";
            String what = "makes " + things + (heated > 0 ? ", the fuel of its " + heated + " furnaces" : "");
            String because = "pistons push " + things + " back and forth beside slime, and each time some fall off" + (heated > 0 ? "; the hoppers beside the furnaces are full of them" : "");
            if (gauge == null) untried(Purpose.Kind.MAKER, what, because, "nothing shows how it is started");
            else add(Purpose.Kind.MAKER, what, because, false, scene -> new RefillProof(scene.world(), pistons, gauge, item));
        }

        private boolean holds(Cell c, String item) {
            return drawing.slots(c).stream().map(SlotItem::key).anyMatch(item::equals);
        }

        // ---- shulker boxes packed and unpacked

        /** A dispenser puts a box down where a piston breaks it: what a hopper takes out under it, or brings to it, tells which way it goes. */
        private void boxes() {
            for (Cell from : named("dispenser"::equals)) {
                Cell at = drawing.front(from);
                if (!drawing.slots(from).stream().map(SlotItem::key).allMatch(Boxes::box) || HarvestProof.plant(drawing.state(at))) continue;
                if (named(name -> name.endsWith("piston")).stream().noneMatch(p -> drawing.front(p).equals(at))) continue;
                List<Cell> fills = new ArrayList<>();
                for (String way : Drawing.WAYS) {
                    Cell near = Drawing.beside(at, way);
                    if ((drawing.name(near).equals("hopper") || drawing.name(near).equals("dropper")) && drawing.front(near).equals(at)) fills.add(near);
                }
                Cell drain = at.offset(0, -1, 0);
                boolean drained = drawing.name(drain).equals("hopper");
                if (fills.isEmpty() && !drained) continue;
                // the piston throws the box off, or it falls where it stood
                Set<Cell> round = new LinkedHashSet<>(List.of(at));
                Drawing.WAYS.forEach(way -> round.add(Drawing.beside(at, way)));
                Set<Cell> takers = flow.takers(round);
                if (drained) takers.add(drain);
                Set<Cell> out = flow.after(takers);
                Cell boxes = source(from);
                List<Cell> put = ends(out, List.of(boxes));
                if (fills.isEmpty()) unloader(at, drain, boxes, put);
                else loader(at, fills, boxes, put, out.size());
            }
        }

        private void unloader(Cell at, Cell drain, Cell boxes, List<Cell> put) {
            String what = "empties shulker boxes into chests", because = "a dispenser puts a box down over a hopper, and a piston breaks it";
            Set<Cell> past = flow.after(List.of(drain));
            // where they only pass through, or go to a whole hall, the box tells enough: it comes out empty
            List<Cell> chests = ends(past, List.of(boxes));
            if (chests.size() > FEW) chests = List.of();
            if (chests.isEmpty() && put.isEmpty()) {
                untried(Purpose.Kind.UNLOADER, what, because, "nothing shows where the items and the boxes go");
                return;
            }
            String item = PLAIN.getFirst();
            List<Wanted> wanted = new ArrayList<>();
            if (!chests.isEmpty()) wanted.add(new Wanted(item, SORTED, chests, "its chests"));
            if (!put.isEmpty()) wanted.add(new Wanted(Boxes.EMPTY, 1, put, "the chest for them"));
            int patience = SLACK + HOP * (SORTED + past.size() + flow.before(List.of(boxes)).size());
            add(Purpose.Kind.UNLOADER, what, because, false, scene -> new ItemsProof(scene.world(), levers(), List.of(new Feed(boxes, false, Map.of(Boxes.holding(item, SORTED), 1), false)), wanted, List.of(), patience,
                "it took " + SORTED + " " + Proof.said(item) + " out of a box and " + (put.isEmpty() ? "broke the box" : "put the empty box away"))
                .unless(() -> put.isEmpty() && String.valueOf(scene.world().state(at)).contains("shulker_box") ? "the empty box is not broken" : "").losing(scene, at));
        }

        private void loader(Cell at, List<Cell> fills, Cell boxes, List<Cell> put, int past) {
            String what = "packs what is put in into shulker boxes", because = "hoppers fill a box that a dispenser puts down, and a piston breaks it";
            if (put.isEmpty()) {
                untried(Purpose.Kind.LOADER, what, because, "nothing shows where the full boxes go");
                return;
            }
            Cell into = fills.stream().map(this::source).filter(drawing::store).findFirst().orElse(fills.getFirst());
            List<Feed> feeds = new ArrayList<>(List.of(new Feed(boxes, false, Map.of(Boxes.EMPTY, 2), true)));
            if (drawing.store(into)) feeds.add(new Feed(into, false, Map.of(BULKY, BoxSlots.SINGLE), false));
            else {
                for (int left = BoxSlots.SINGLE; left > 0; left -= HOPPER_SLOTS) feeds.add(new Feed(into, false, Map.of(BULKY, Math.min(left, HOPPER_SLOTS)), false, HOP * (HOPPER_SLOTS + 3)));
            }
            int patience = SLACK + HOP * (BoxSlots.SINGLE + flow.before(fills).size() + past);
            add(Purpose.Kind.LOADER, what, because, false, scene -> new ItemsProof(scene.world(), levers(), feeds, List.of(new Wanted("full shulker box", Boxes::full, 1, put, "the chest for them")), List.of(), patience,
                "it filled all " + BoxSlots.SINGLE + " slots of a box and put it away").losing(scene, at));
        }

        // ---- potions

        private void brewer() {
            Set<Cell> stands = new LinkedHashSet<>();
            for (Cell c : named("hopper"::equals)) for (Cell near : List.of(c.offset(0, -1, 0), c.offset(0, 1, 0), drawing.front(c))) if (drawing.name(near).equals("brewing_stand")) stands.add(near);
            List<Cell> whole = stands.stream().filter(s -> flow.in(s).contains(s.offset(0, 1, 0)) && flow.out(s).contains(s.offset(0, -1, 0))).sorted().toList();
            if (whole.isEmpty()) return;
            Cell one = whole.getFirst(), over = one.offset(0, 1, 0);
            String what = "brews potions in " + whole.size() + (whole.size() == 1 ? " stand" : " stands"), because = "hoppers fill and empty " + (whole.size() == 1 ? "a brewing stand" : whole.size() + " brewing stands");
            Set<Cell> past = flow.after(List.of(one.offset(0, -1, 0)));
            List<Cell> chests = stores(past, List.of());
            if (chests.isEmpty()) {
                untried(Purpose.Kind.BREWER, what, because, "nothing shows where the potions go");
                return;
            }
            // without a hopper at its side somebody puts the bottles into the stand
            Cell bottles = flow.in(one).stream().filter(c -> c.y() == one.y()).findFirst().map(this::source).orElse(one), brewed = source(over);
            int before = HOP * (BOTTLES + 1 + flow.before(List.of(one)).size());
            long kinds = drawing.halves(brewed).stream().flatMap(half -> drawing.slots(half).stream()).map(SlotItem::key).distinct().count();
            List<Feed> feeds = List.of(new Feed(bottles, false, Map.of("minecraft:blaze_powder", 1), false), new Feed(bottles, false, Map.of(Boxes.water(), BOTTLES), false, before),
                new Feed(brewed, false, Map.of("minecraft:nether_wart", 1), true));
            int patience = SLACK + BREWING * (int) Math.max(1, kinds) + before + HOP * past.size();
            List<Cell> buttons = switches.stream().filter(c -> !drawing.name(c).equals("lever")).toList();
            add(Purpose.Kind.BREWER, what, because, false, scene -> new ItemsProof(scene.world(), levers(), feeds, List.of(new Wanted("brewed potions", Boxes::brewed, BOTTLES, chests, "its chest")), List.of(), patience,
                (whole.size() > 1 ? "one of its " + whole.size() + " stands was tried: " : "") + BOTTLES + " bottles of water became potions").holding().startedBy(buttons));
        }

        // ---- minecarts

        private void carts() {
            Set<Cell> tracks = new LinkedHashSet<>();
            for (Cell c : parts) {
                if (drawing.rail(c)) tracks.add(drawing.whole(c));
                for (Cell near : flow.out(drawing.whole(c))) if (drawing.rail(near)) tracks.add(near);
                for (Cell near : flow.in(drawing.whole(c))) if (drawing.rail(near)) tracks.add(near);
            }
            for (Cell track : tracks) {
                // the parts at its other stops belong to the same line
                if (flow.out(track).isEmpty() || taken.contains(track)) continue;
                List<Cell> drawn = drawing.track(track).stream().filter(c -> drawing.cart(c) != null).limit(LANES).toList();
                if (drawn.isEmpty()) line(track, null);
                else drawn.forEach(c -> line(track, c));
            }
        }

        /** @param drawn where one of its carts stands; null when the drawing has none on that track */
        private void line(Cell track, Cell drawn) {
            List<Cell> rails = drawing.track(track);
            // what comes into a furnace does not come out of it as what it was
            Set<Cell> past = flow.after(List.of(track), furnaces());
            Cell over = drawn == null ? null : drawing.whole(drawn.offset(0, 1, 0));
            Cell chest = flow.in(track).stream().filter(drawing::store).min(Comparator.comparing(c -> !c.equals(over)))
                .orElse(flow.before(List.of(track)).stream().filter(c -> drawing.store(c) && flow.in(c).isEmpty()).findFirst().orElse(null));
            List<Cell> chests = ends(past, chest == null ? List.of() : List.of(chest));
            Cell loads = flow.in(track).stream().filter(c -> !drawing.store(c)).findFirst().orElse(null);
            // rails that no cart is on and nothing loads are there for something else
            if (drawn == null && loads == null) return;
            String type = drawn != null ? drawing.cart(drawn) : loads == null ? "minecraft:hopper_minecart" : "minecraft:chest_minecart";
            // where a cart is put on when none is there: at the hopper that loads it
            Cell start = drawn != null ? drawn : rails.stream().filter(c -> loads != null && drawing.front(loads).equals(c)).findFirst().orElse(track);
            List<Cell> way = new ArrayList<>(List.of(start));
            rails.stream().filter(c -> !c.equals(start)).forEach(way::add);
            String because = "a track of " + rails.size() + " rails runs over a hopper";
            taken.addAll(past);
            taken.addAll(rails);
            if (chests.isEmpty() || chests.size() > FEW) {
                long fed = past.stream().flatMap(c -> flow.out(c).stream()).filter(drawing::furnace).distinct().count();
                add(Purpose.Kind.MOVER, "empties a minecart into " + (fed > 0 ? "what feeds " + fed + " furnaces" : "the hoppers under its track"), because, false,
                    scene -> new CartProof(scene, levers(), way, type, chest, "minecraft:raw_iron", MOVED, SLACK + RAIL * rails.size()));
                return;
            }
            Cell into = chest != null ? chest : loads != null ? loads : start;
            Feed feed = new Feed(into, false, Map.of(PLAIN.getFirst(), MOVED), false);
            int patience = SLACK + 4 * HOP * (MOVED + past.size()) + RAIL * rails.size();
            add(Purpose.Kind.MOVER, chest != null ? "brings what is in one chest into another by minecart" : "empties a minecart into " + (chests.size() == 1 ? "a chest" : chests.size() + " chests"),
                because, false, scene -> new ItemsProof(scene.world(), levers(), List.of(feed),
                    List.of(new Wanted(PLAIN.getFirst(), MOVED, chests, "the chest at the other end")), List.of(), patience, "what was put in came out at the other end of the track").riding(scene, way, type));
        }

        private Set<Cell> furnaces() {
            Set<Cell> out = new LinkedHashSet<>();
            plan.keySet().stream().filter(drawing::furnace).forEach(out::add);
            return out;
        }

        // ---- mobs

        private void mobs() {
            for (Cell hopper : named("hopper"::equals)) {
                Cell end = hopper.offset(0, 1, 0);
                String kills = kills(end);
                if (kills.isEmpty()) continue;
                Set<Cell> past = flow.after(List.of(hopper));
                List<Cell> chests = stores(past, List.of());
                if (chests.isEmpty()) continue;
                List<Cell> way = way(end);
                Cell first = way.getLast();
                Cell floor = "0".equals(drawing.property(first, "level")) ? first.offset(0, -1, 0) : null;
                String mob = mob(chests);
                int patience = BURNS + DRIFTS * way.size() + HOP * past.size();
                add(Purpose.Kind.MOB_FARM, "kills mobs and stores what they drop", kills + " over a hopper", false,
                    scene -> new MobProof(scene, floor, mob, Box.around(way).grow(1), chests, patience));
                taken.addAll(past);
                return;
            }
        }

        /** What kills whoever comes to that cell, in words; empty for nothing. */
        private String kills(Cell c) {
            String name = drawing.name(c);
            boolean room = Drawing.open(drawing.state(c.offset(0, 1, 0)));
            if (name.endsWith("campfire") && !"false".equals(drawing.property(c, "lit")) && room) return "a campfire";
            for (int up = 0; up <= 2 && Drawing.open(drawing.state(c)); up++) if (drawing.name(c.offset(0, up, 0)).equals("lava")) return "lava";
            int high = 0;
            while (high < DEADLY && shaft(c.offset(0, high, 0))) high++;
            return high == DEADLY ? "a deep fall" : "";
        }

        /** Open, with a wall near on every side. */
        private boolean shaft(Cell c) {
            if (!Drawing.open(drawing.state(c))) return false;
            for (String way : List.of("north", "south", "west", "east")) {
                Cell near = c;
                int far = 0;
                while (far < NARROW && Drawing.open(drawing.state(near))) {
                    near = Drawing.beside(near, way);
                    far++;
                }
                if (Drawing.open(drawing.state(near))) return false;
            }
            return true;
        }

        /** The way against the stream from where they die to where the water comes from, or as far as it can be told. */
        private List<Cell> way(Cell end) {
            Map<Cell, Cell> from = new LinkedHashMap<>();
            Deque<Cell> next = new ArrayDeque<>(List.of(end));
            from.put(end, null);
            Cell last = end;
            while (!next.isEmpty() && from.size() < WAY) {
                Cell c = next.poll();
                if ("0".equals(drawing.property(c, "level")) && drawing.name(c).equals("water") && !Drawing.open(drawing.state(c.offset(0, -1, 0)))) last = c;
                for (String way : List.of("up", "north", "south", "west", "east")) {
                    Cell near = Drawing.beside(c, way);
                    boolean wet = drawing.name(near).equals("water");
                    if (from.containsKey(near) || !wet && !(Drawing.open(drawing.state(near)) && way.equals("up"))) continue;
                    if (wet && !way.equals("up") && drawing.name(c).equals("water") && level(near) >= level(c)) continue;
                    from.put(near, c);
                    next.add(near);
                }
            }
            List<Cell> out = new ArrayList<>();
            for (Cell c = last; c != null; c = from.get(c)) out.addFirst(c);
            return out;
        }

        /** How far that water has come from its source. */
        private int level(Cell water) {
            return Integer.parseInt(drawing.property(water, "level")) % 8;
        }

        /** Whose drops are in its chests; a zombie where they are empty. */
        private String mob(List<Cell> chests) {
            Set<String> drops = new TreeSet<>();
            chests.forEach(c -> drawing.halves(c).forEach(half -> drawing.slots(half).forEach(s -> drops.add(s.key()))));
            // of those that drop most of it the one that drops hardly anything else, and rather a monster than a horse of bones
            return GamePack.vanilla().mobs().entrySet().stream().filter(mob -> same(mob.getValue(), drops) > 0)
                .min(Comparator.comparing((Map.Entry<String, MobFacts> mob) -> -same(mob.getValue(), drops)).thenComparing(mob -> !mob.getValue().category().equals("monster"))
                    .thenComparing(mob -> kinds(mob.getValue()).size()).thenComparing(mob -> mob.getKey().length()))
                .map(Map.Entry::getKey).orElse("minecraft:zombie");
        }

        private static long same(MobFacts mob, Set<String> drops) {
            return kinds(mob).stream().filter(drops::contains).count();
        }

        private static Set<String> kinds(MobFacts mob) {
            return new TreeSet<>(mob.drops().stream().map(Loot::item).toList());
        }

        // ---- what grows

        private void farm() {
            Set<Cell> grows = new LinkedHashSet<>(), falls = new LinkedHashSet<>(), hives = new LinkedHashSet<>(), feeders = new LinkedHashSet<>();
            Set<String> crops = new TreeSet<>();
            for (Cell c : named(name -> name.endsWith("piston") || name.equals("dispenser"))) {
                Cell front = drawing.front(c);
                boolean piston = !drawing.name(c).equals("dispenser");
                for (int down = 0; piston && down <= 1; down++) {
                    Cell at = front.offset(0, -down, 0);
                    if (!HarvestProof.plant(drawing.state(at))) continue;
                    grows.add(front);
                    falls.add(front);
                    crops.add(crop(drawing.name(at)));
                    break;
                }
                if (!piston && (drawing.name(front).equals("beehive") || drawing.name(front).equals("bee_nest"))) hives.add(front);
                if (!piston && holds(c, "minecraft:bone_meal")) feeders.add(c);
            }
            if (!grows.isEmpty()) {
                Set<Cell> past = flow.after(flow.takers(falls));
                taken.addAll(past);
                List<Cell> stores = stores(past, List.of());
                add(Purpose.Kind.FARM, "grows " + list(crops) + " and cuts it" + (stores.isEmpty() ? "" : " and stores it"), grows.size() + " pistons cut " + list(crops), true,
                    scene -> new HarvestProof(scene.world(), scene.drops(), box.grow(2), levers(), grows, stores, Set.of(), GROWS, ""));
            } else if (!hives.isEmpty()) {
                untried(Purpose.Kind.FARM, "takes honey from " + hives.size() + " hives", hives.size() + " dispensers face a hive", "it needs bees, and no drawing has any");
            } else if (!feeders.isEmpty()) {
                Set<Cell> supply = flow.before(feeders), takers = new LinkedHashSet<>();
                for (Cell c : box.grow(2)) if (drawing.name(c).equals("hopper") && !supply.contains(c)) takers.add(c);
                Set<Cell> past = flow.after(takers);
                List<Cell> stores = stores(past, supply);
                taken.addAll(past);
                Set<String> made = new TreeSet<>();
                stores.forEach(c -> drawing.halves(c).forEach(half -> drawing.slots(half).forEach(s -> made.add(s.key()))));
                made.remove("minecraft:bone_meal");
                String lacks = lacks(feeders, made);
                boolean known = !made.isEmpty() && made.size() <= LANES;
                String what = "grows " + (known ? list(made) : "something") + " with bone meal" + (stores.isEmpty() ? "" : " and stores it");
                String because = feeders.size() + (feeders.size() == 1 ? " dispenser gives" : " dispensers give") + " bone meal" + (known ? ", and its chest holds what grew" : "");
                List<Cell> starts = switches.isEmpty() ? near() : switches;
                taken.addAll(starts);
                add(Purpose.Kind.FARM, what, because, false, scene -> new HarvestProof(scene.world(), scene.drops(), box.grow(2), starts, List.of(), stores, Set.of("minecraft:bone_meal"), MADE, lacks));
            }
        }

        /** Bone meal makes more of what grows there already. A drawing of a farm that was just harvested may have nothing of it. */
        private String lacks(Set<Cell> feeders, Set<String> made) {
            if (feeders.stream().map(drawing::front).map(drawing::name).noneMatch(name -> SPREADS.contains(name))) {
                return "its bone meal goes to " + list(feeders.stream().map(drawing::front).map(drawing::name).toList()) + ", on which nothing grows";
            }
            for (String item : made) {
                String name = item.substring(item.indexOf(':') + 1);
                if (name.equals("sea_pickle") && box.grow(1).volume() < WATCHED && !anywhere(name)) return "there is no " + Proof.said(item) + " in it that could spread";
            }
            return "";
        }

        private boolean anywhere(String name) {
            for (Cell c : box.grow(1)) if (drawing.name(c).equals(name)) return true;
            return false;
        }

        /** The switches right beside it that belong to a machine of their own: that starts this one. */
        private List<Cell> near() {
            List<Cell> out = new ArrayList<>();
            for (Cell c : box.grow(2)) if ((drawing.name(c).equals("lever") || drawing.name(c).endsWith("_button")) && Machines.wired(c, plan)) out.add(c);
            return out;
        }

        private static String crop(String name) {
            return "minecraft:" + name.replace("_plant", "");
        }

        // ---- ways that open, and what else a switch does

        private void door() {
            if (switches.isEmpty()) return;
            List<Cell> doors = named(name -> name.equals("iron_door") || name.equals("iron_trapdoor")), pistons = named(name -> name.endsWith("piston"));
            boolean moves = pistons.stream().anyMatch(this::movesBlocks);
            if (doors.isEmpty() && !moves) return;
            Box watched = box.grow(2);
            String because = moves ? pistons.size() + " pistons move blocks when a switch is used" : "a switch opens its " + (drawing.name(doors.getFirst()).endsWith("trapdoor") ? "iron trapdoor" : "iron door");
            String what = "opens and shuts a way through";
            if (watched.volume() > WATCHED) untried(Purpose.Kind.DOOR, what, because, "it is too large to watch all of it");
            else add(Purpose.Kind.DOOR, what, because, false, scene -> new DoorProof(scene.world(), switches, watched));
        }

        /** It has an ordinary block before it, or one step on when it is out. */
        private boolean movesBlocks(Cell piston) {
            boolean out = "true".equals(drawing.property(piston, "extended"));
            Cell front = drawing.front(piston), next = out ? Drawing.beside(front, drawing.property(piston, "facing")) : front;
            return !Drawing.open(drawing.state(next)) && !drawing.holds(next);
        }

        private void lights() {
            List<Cell> lamps = named(LAMPS::contains);
            if (lamps.isEmpty() || switches.isEmpty() || !named(name -> name.endsWith("piston") || name.equals("dispenser") || name.equals("dropper")).isEmpty()) return;
            add(Purpose.Kind.LIGHTS, "switches " + (lamps.size() == 1 ? "a lamp" : lamps.size() + " lamps"), "its switches lead to nothing but lamps", false,
                scene -> new LightsProof(scene.world(), switches, lamps));
        }

        /** Every dispenser of it throws lit TNT, and it has no door: what its pistons move makes no way through. */
        private boolean cannon() {
            List<Cell> loaded = named(name -> name.equals("dispenser"));
            return !loaded.isEmpty() && named(name -> name.endsWith("door")).isEmpty()
                && loaded.stream().allMatch(c -> !drawing.slots(c).isEmpty() && drawing.slots(c).stream().allMatch(slot -> slot.key().equals("minecraft:tnt")));
        }

        private void dispenser() {
            Cell full = named(name -> name.equals("dispenser") || name.equals("dropper")).stream()
                .filter(c -> !drawing.slots(c).isEmpty() && !drawing.holds(drawing.front(c)) && Drawing.open(drawing.state(drawing.front(c)))).findFirst().orElse(null);
            if (full == null || switches.isEmpty()) return;
            Set<String> items = new TreeSet<>(drawing.slots(full).stream().map(SlotItem::key).toList());
            add(Purpose.Kind.DISPENSER, "hands out " + list(items), "a switch sets off a " + drawing.name(full) + " with that in it", false, scene -> new HandOutProof(scene.world(), switches, full));
        }

        private void mover() {
            // with more than hoppers and what times them it does something else, too
            if (parts.stream().map(drawing::name).anyMatch(name -> !CARRIES.contains(name) && !name.endsWith("_button"))) return;
            for (Cell c : named(name -> name.equals("hopper") || name.equals("dropper"))) {
                Feed feed = into(c, PLAIN.getFirst(), MOVED);
                if (feed == null) continue;
                Set<Cell> past = feed.thrown() ? flow.after(flow.takers(List.of(feed.into()))) : flow.after(List.of(feed.into()));
                List<Cell> chests = stores(past, List.of(feed.into()));
                if (chests.isEmpty()) continue;
                boolean up = !feed.thrown() && chests.stream().allMatch(to -> to.y() > feed.into().y());
                String what = feed.thrown() ? "takes what floats by into " + (chests.size() == 1 ? "a chest" : chests.size() + " chests") : "brings what is in one chest " + (up ? "up " : "") + "into another";
                int patience = 4 * HOP * (MOVED + past.size());
                add(Purpose.Kind.MOVER, what, "hoppers and droppers lead from one to the other", false, scene -> new ItemsProof(scene.world(), levers(), List.of(feed),
                    List.of(new Wanted(PLAIN.getFirst(), MOVED, chests, "the chest at the other end")), List.of(), patience, "what was put in came out at the other end"));
                return;
            }
        }

        private void unknown() {
            if (parts.size() < 2 || parts.stream().map(drawing::name).allMatch(name -> PLAINLY.contains(name) || name.endsWith("_button") || name.endsWith("_pressure_plate") || name.endsWith("copper_bulb"))) return;
            Set<String> signs = signs();
            Map<String, Integer> kinds = new TreeMap<>();
            parts.forEach(c -> kinds.merge(drawing.name(c).replace('_', ' '), 1, Integer::sum));
            String made = "it has " + String.join(", ", kinds.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).toList());
            boolean named = !signs.isEmpty() && signs.size() <= SIGNS;
            untried(Purpose.Kind.UNKNOWN, named ? "nobody can tell from the drawing; a sign there says \"" + String.join("\", \"", signs) + "\"" : "nobody can tell from the drawing", made, "nobody knows what it should do");
        }

        private static String list(Collection<String> items) {
            return String.join(", ", items.stream().distinct().map(Proof::said).toList());
        }
    }
}
