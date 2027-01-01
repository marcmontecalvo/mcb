package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Diff;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.TemplateCells;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.scaffold.SealedAir;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.Contents;
import com.vulpine.mcb.core.item.Livestock;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.tend.Dials;
import com.vulpine.mcb.core.tend.Frost;
import com.vulpine.mcb.core.tend.Strokes;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.reach.Turf;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.FixedCells;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The single live truth of a build job for every worker: the verdict of each template cell against the
 * live world, kept current from the world's change reports instead of re-diffing every tick, plus the
 * job's scaffolds and the foreign blocks around the site. Python kept all of this per bot (own-edit
 * overlays, a scaffolds set, a skipped set); here no worker keeps state the world already holds: the
 * rules read cells through {@link #world()} and only the verdicts are cached.
 *
 * <p>Attribution: a worker announces an edit with {@link #expect} (or {@link #expectScaffold}) just
 * before making it; the change that matches is the job's own. Inside the template nothing is foreign:
 * a wrong block is a BREAK verdict (corrected), a person's correct block is OK. Outside it, in the watch
 * box, an unexpected non-air block that is not a scaffold is foreign: reported, never touched.
 */
public final class BuildBoard implements WorldChanges {
    /** How long an announced edit waits for its change: the claim length, the 5 s stall rule. */
    public static final long EXPECT_TICKS = 100;
    private static final Verdict[] VERDICTS = Verdict.values();
    private static final byte NONE = -1;

    private record Expected(String state, String owner, long tick, boolean scaffold) {}

    private final Template template;
    private final BlockFacts facts;
    private final WorldView world;
    private final Box watch;
    private final TemplateCells cells;
    /** By {@link TemplateCells#kind}. */
    private static final Set<String> GROWS_UP = Set.of("minecraft:sugar_cane", "minecraft:cactus", "minecraft:bamboo", "minecraft:kelp",
        "minecraft:kelp_plant");
    private static final String GRASS = "minecraft:grass_block", DIRT = "minecraft:dirt";
    private static final String KELP = "minecraft:kelp";
    private final boolean[] airKind;
    private final boolean[] fireKind;
    /** Per cell the ordinal of its verdict: for the four million cells of a large box, a byte each. */
    private final byte[] verdicts;
    private final EnumMap<Verdict, BitSet> byVerdict = new EnumMap<>(Verdict.class);
    private int correct; // OK cells whose target is not air (Diff.progress counts those)
    private long version, lasting;
    private final ChangeLog changes = new ChangeLog();
    private BiFunction<Cell, String, String> walkers = (c, state) -> null;
    private final Map<Cell, ScaffoldMark> scaffolds = new LinkedHashMap<>();
    /** Scaffolds of an earlier run of the job in cells that have not been loaded since, with what stood there. */
    private final Map<Cell, String> unseen = new HashMap<>();
    private final Map<Cell, String> foreign = new LinkedHashMap<>();
    private final Map<Cell, Expected> expected = new HashMap<>();
    /** The template cells whose block is one a worker of the job placed and nobody has changed for another since. */
    private final Set<Cell> laid = new HashSet<>();
    private final Contents contents;
    /** Whose snow lies about. Who is there already is the herd's to know. */
    private final Livestock livestock;
    /** Grass that was right: a sheep eats it, or it dies under a block, and what is left grows over again or never would. */
    private final BitSet turf = new BitSet();
    /** The fires that were lit: one that has nothing to keep it burning goes out, and is not lit again. */
    private final BitSet lit = new BitSet();
    /** Right, but to be taken out once ({@link #takeOut}). */
    private final BitSet takenOut = new BitSet();
    private final Strokes strokes;
    /** One cell that did not read, for each chunk (16 x 16 columns) that has any. */
    private final Map<Long, Cell> dark = new HashMap<>();
    private FixedCells sealedAir;

    /** Reads every template cell once from {@code world}; later changes arrive through {@link #onChange}. */
    public BuildBoard(Template template, BlockFacts facts, WorldView world, Box watch) {
        this.template = template;
        this.facts = facts;
        this.world = world;
        this.strokes = new Strokes(template.cells());
        this.livestock = new Livestock(template.data());
        this.watch = watch;
        cells = template.cells();
        int n = cells.size(), kinds = cells.kinds().size();
        airKind = new boolean[kinds];
        fireKind = new boolean[kinds];
        verdicts = new byte[n];
        Arrays.fill(verdicts, NONE);
        for (Verdict v : VERDICTS) byVerdict.put(v, new BitSet(n));
        // most cells of a kind stand in the same block as the last one did (air, or the ground)
        String[] last = new String[kinds];
        Verdict[] lastVerdict = new Verdict[kinds];
        for (int k = 0; k < kinds; k++) {
            String name = States.parse(cells.kinds().get(k)).name();
            airKind[k] = States.AIR.contains(name);
            fireKind[k] = Tend.FIRES.contains(name);
        }
        for (int i = 0; i < n; i++) {
            int k = cells.kind(i);
            String now = world.state(cells.cell(i));
            if (lastVerdict[k] == null || !Objects.equals(now, last[k])) {
                last[k] = now;
                lastVerdict[k] = States.classify(cells.state(i), now, false);
            }
            set(i, settled(i, lastVerdict[k], now));
        }
        contents = new Contents(template.data());
    }

    /** What is still to go into the template's containers. */
    public Contents contents() {
        return contents;
    }

    /** A body looked into the container there, or put items in: this is what its slots hold now. */
    public void inside(Cell c, Collection<SlotItem> slots) {
        if (contents.saw(c, slots)) changed(c);
    }

    /** A body read the sign there, or wrote on it: this is what it says now. */
    public void says(Cell c, SignText now) {
        if (contents.read(c, now)) changed(c);
    }

    /** Everybody sees what hangs and stands there; asked again now and then ({@link Contents#look}). */
    public void look(EntityView view) {
        for (Cell c : contents.look(view)) changed(c);
    }

    /** A body put {@code want} up, or what belongs in or on it: this is there now. */
    public void hung(Fixture want, Fixture now) {
        if (contents.worked(want, now)) changed(want.cell());
    }

    /** The cell is as the template has it, what goes into its slots or stands on it too. */
    public boolean done(Cell c) {
        return verdict(c) == Verdict.OK && contents.done(c);
    }

    /** The cells a build job watches: the template's bounds grown by the site margin plus one. */
    public static Box watchBox(Template template, int margin) {
        return box(template).grow(margin + 1);
    }

    /** The template's cells, as a box. */
    static Box box(Template template) {
        Box box = template.bounds();
        return box == null ? Box.of(template.origin(), template.origin()) : box;
    }

    private Verdict judge(int i, String state) {
        return settled(i, States.classify(cells.state(i), state, false), state);
    }

    /** Drawn as air or water. */
    private boolean room(int i) {
        return airKind[cells.kind(i)] || BlockState.name(cells.state(i)).equals(States.WATER);
    }

    /** Kelp has another name below its tip. */
    private static String plant(String state) {
        String name = BlockState.name(state);
        return name.startsWith(KELP) ? KELP : name;
    }

    /** It stands on a plant of the template that has grown up into this cell of air or water: it would only grow again. */
    private boolean grewUp(int i, String state) {
        if (!room(i) || !GROWS_UP.contains(BlockState.name(state))) return false;
        for (Cell c = cells.cell(i).offset(0, -1, 0);; c = c.offset(0, -1, 0)) {
            int below = index(c);
            if (below < 0) return false;
            if (!room(below)) return plant(cells.state(below)).equals(plant(state));
        }
    }

    /**
     * These stand as drawn and have to come out and go in again all the same: a repeater that remembers the wrong signal, or
     * what locks it.
     */
    void takeOut(Collection<Cell> again) {
        for (Cell c : again) {
            int i = cells.index(c);
            if (i < 0 || verdictAt(i) != Verdict.OK) continue;
            takenOut.set(i);
            set(i, Verdict.BREAK);
            changed(c);
        }
    }

    /** A fire that burns has been lit, and one that was lit is done. */
    private Verdict settled(int i, Verdict v, String state) {
        if (takenOut.get(i)) {
            if (v == Verdict.OK) return Verdict.BREAK;
            takenOut.clear(i);
        }
        if (v == Verdict.BREAK && grewUp(i, state)) return Verdict.OK;
        if (v == Verdict.OK && GRASS.equals(States.parse(cells.state(i)).name())) turf.set(i);
        else if (v == Verdict.BREAK && DIRT.equals(States.parse(state).name()) && GRASS.equals(States.parse(cells.state(i)).name())
            && (turf.get(i) || grassBeside(cells.cell(i)) || covered(i, state))) return Verdict.OK;
        if (v == Verdict.BREAK && airKind[cells.kind(i)] && livestock.trail(state)) return Verdict.OK;
        if (v != Verdict.OK && Frost.settled(cells.state(i), state, cells.cell(i), world::state)) return Verdict.OK;
        if ((v == Verdict.BREAK || v == Verdict.PLACE) && strokes.moved(cells.cell(i), world)) return Verdict.OK;
        if (!fireKind[cells.kind(i)]) return v;
        if (v == Verdict.OK) lit.set(i);
        return v == Verdict.TEND && lit.get(i) ? Verdict.OK : v;
    }

    /** Dirt that waited for its grass is right as soon as something covers it. */
    private void turfUnder(Cell covering) {
        Cell c = covering.offset(0, -1, 0);
        int i = cells.index(c);
        if (i < 0 || verdictAt(i) != Verdict.BREAK || !GRASS.equals(States.parse(cells.state(i)).name())) return;
        set(i, judge(i, world.state(c)));
        if (verdictAt(i) != Verdict.BREAK) changed(c);
    }

    /** Grass under a block that lets no light through is dirt before long, however often it is put right. */
    private boolean covered(int i, String state) {
        return Turf.settled(cells.state(i), state, world.state(cells.cell(i).offset(0, 1, 0)), ShapeTable.vanilla());
    }

    /** Grass spreads from there. */
    private boolean grassBeside(Cell c) {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                String beside = x == 0 && z == 0 ? null : world.state(c.offset(x, 0, z));
                if (beside != null && beside.startsWith(GRASS)) return true;
            }
        }
        return false;
    }

    private void set(int i, Verdict v) {
        Verdict was = verdicts[i] == NONE ? null : VERDICTS[verdicts[i]];
        if (was == v) return;
        boolean air = airKind[cells.kind(i)];
        if (was != null) {
            byVerdict.get(was).clear(i);
            if (was == Verdict.OK && !air) correct--;
        }
        verdicts[i] = (byte) v.ordinal();
        if (v == Verdict.UNKNOWN) dark(cells.cell(i));
        byVerdict.get(v).set(i);
        if (v == Verdict.OK && !air) correct++;
    }

    public Template template() {
        return template;
    }

    public BlockFacts facts() {
        return facts;
    }

    /** Template air the finished shell closes in ({@link SealedAir}), worked out once. */
    public FixedCells sealedAir() {
        if (sealedAir == null) sealedAir = SealedAir.of(template, facts);
        return sealedAir;
    }

    /** The template cells that are right now, as they are now. */
    FixedCells right() {
        return cells.where(byVerdict.get(Verdict.OK)::get);
    }

    /** The live world every rule reads (never a copy). */
    public WorldView world() {
        return world;
    }

    public Box watch() {
        return watch;
    }

    /** Number of template cells (air cells included). */
    public int size() {
        return cells.size();
    }

    /** The cell's position in template order, or -1 when it is not a template cell. */
    public int index(Cell c) {
        return cells.index(c);
    }

    public Cell cell(int index) {
        return cells.cell(index);
    }

    public String target(int index) {
        return cells.state(index);
    }

    /** From this width on a site has parts: what goes on at one end of it is nothing to the other. */
    private static final int WIDE = 64;

    public boolean wide() {
        Box site = template().bounds();
        return Math.max(site.max().x() - site.min().x(), site.max().z() - site.min().z()) >= WIDE;
    }

    /** The live verdict of a template cell; null for any other cell. */
    public Verdict verdict(Cell c) {
        int i = cells.index(c);
        return i < 0 ? null : verdictAt(i);
    }

    /** Template indices with this verdict (a copy), iterated in template order. */
    public BitSet indices(Verdict v) {
        return (BitSet) byVerdict.get(v).clone();
    }

    /** Cells with this verdict, in template order. */
    public List<Cell> cells(Verdict v) {
        BitSet bits = byVerdict.get(v);
        List<Cell> out = new ArrayList<>(bits.cardinality());
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) out.add(cells.cell(i));
        return out;
    }

    public int count(Verdict v) {
        return byVerdict.get(v).cardinality();
    }

    /** Counts as Diff.progress: correct non-air cells; a cell to Use or break is wrong, one to place, pour or tend is missing. */
    public Diff.Progress progress() {
        return new Diff.Progress(correct, count(Verdict.BREAK) + count(Verdict.USE), count(Verdict.PLACE) + count(Verdict.POUR) + count(Verdict.TEND),
            count(Verdict.UNKNOWN));
    }

    /** Bumps on every change in the watch box: rules read neighbours and ground, not only template cells. */
    public long version() {
        return version;
    }

    /**
     * The version of the last change that was more than a machine at work: redstone that goes on and off, a lamp, a piston that goes out and back. With
     * eighty machines on the site one of them runs at any time.
     */
    long lasting() {
        return lasting;
    }

    /** What changed most of late, and how often. */
    Map<Cell, Integer> restless(int few) {
        return changes.most(few);
    }

    /**
     * Hands over each cell that changed after {@code since}, an earlier version of this board (a cell may come more than
     * once). False, with nothing handed over, when that is too long ago: then everything has to be read again.
     */
    public boolean changedSince(long since, Consumer<Cell> out) {
        return changes.since(since, out);
    }

    /** The live verdict of the template cell at this position. */
    public Verdict verdictAt(int index) {
        return VERDICTS[verdicts[index]];
    }

    /** The job's temporary blocks still standing (read-only view). */
    public Map<Cell, ScaffoldMark> scaffolds() {
        return Collections.unmodifiableMap(scaffolds);
    }

    /** Blocks nobody on the job put there, outside the template (read-only view). */
    public Map<Cell, String> foreign() {
        return Collections.unmodifiableMap(foreign);
    }

    /** A worker is about to make this edit ({@code state} air for a break); the matching change is the job's own. */
    public void expect(Cell cell, String state, String owner, long tick) {
        expected.put(cell, new Expected(state, owner, tick, false));
    }

    /** As {@link #expect}, and the block joins the scaffolds once it stands. */
    public void expectScaffold(Cell cell, String state, String owner, long tick) {
        expected.put(cell, new Expected(state, owner, tick, true));
    }

    /** Who on the job put a block there on a walk of its own (null: nobody): the edits of a walk are not announced. */
    void walkers(BiFunction<Cell, String, String> by) {
        walkers = by;
    }

    /** Drops announced edits whose change never came: a later change there is somebody else's. */
    public void prune(long now) {
        expected.values().removeIf(e -> now - e.tick() > EXPECT_TICKS);
    }

    /**
     * Whether the block in a template cell is one the job placed: the announced block arriving makes it so, and any
     * other block (or air) in the cell ends it. The same block restated (a stair's shape, a fence's arms) keeps it.
     */
    private void provenance(Cell c, String oldState, String newState, Expected e) {
        String name = States.parse(newState).name();
        if (States.AIR.contains(name)) laid.remove(c);
        else if (e != null && !e.scaffold() && States.parse(e.state()).name().equals(name)) laid.add(c);
        else if (oldState == null || !States.parse(oldState).name().equals(name)) laid.remove(c);
    }

    /** The cell holds a block a worker of this job placed (not one that stood there already, or that somebody else put). */
    boolean placedByJob(Cell c) {
        return laid.contains(c);
    }

    /** The cells {@link #placedByJob} is true of, by their place in the template: for the saved job. */
    BitSet laid() {
        BitSet out = new BitSet(cells.size());
        for (Cell c : laid) out.set(cells.index(c));
        return out;
    }

    /** An earlier run of the job placed these. One whose block is gone since, or another, is not taken over. */
    void restoreLaid(BitSet saved) {
        for (int i = saved.nextSetBit(0); i >= 0 && i < cells.size(); i = saved.nextSetBit(i + 1)) {
            Cell c = cells.cell(i);
            String now = world.state(c);
            if (now == null || States.parse(now).name().equals(States.parse(cells.state(i)).name())) laid.add(c);
        }
    }

    /** The fires that were lit once, by their place in the template: for the saved job. */
    BitSet litFires() {
        return (BitSet) lit.clone();
    }

    /** An earlier run of the job lit these: one that has gone out since is not lit again. */
    void restoreLit(BitSet saved) {
        for (int i = saved.nextSetBit(0); i >= 0 && i < cells.size(); i = saved.nextSetBit(i + 1)) {
            if (!fireKind[cells.kind(i)]) continue;
            lit.set(i);
            Verdict v = judge(i, world.state(cells.cell(i)));
            if (v == verdictAt(i)) continue;
            set(i, v);
            changed(cells.cell(i));
        }
    }

    /**
     * An earlier run of the job put this temporary block up. It is the job's again if it still stands; where the world is
     * not loaded it counts as standing until it is seen ({@link #lookForRestored}).
     */
    void restoreScaffold(Cell c, String state, String owner) {
        String now = world.state(c);
        if (now == null) unseen.put(c, state);
        else if (!States.parse(now).name().equals(States.parse(state).name()) || verdict(c) == Verdict.OK) return;
        scaffolds.put(c, new ScaffoldMark(owner, now == null ? state : now, 0));
        foreign.remove(c);
        changed(c);
    }

    /** Looks at the restored temporary blocks that were not loaded: one that is not there (any more) is dropped. */
    void lookForRestored() {
        for (Iterator<Map.Entry<Cell, String>> it = unseen.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Cell, String> e = it.next();
            String now = world.state(e.getKey());
            if (now == null) continue;
            it.remove();
            if (States.parse(now).name().equals(States.parse(e.getValue()).name())) continue;
            scaffolds.remove(e.getKey());
            changed(e.getKey());
        }
    }

    private static long chunk(Cell c) {
        return (long) (c.x() >> 4) << 32 | c.z() >> 4 & 0xFFFFFFFFL;
    }

    /** The cell was not loaded: its chunk is looked at every tick ({@link #lit}). */
    void dark(Cell c) {
        dark.putIfAbsent(chunk(c), c);
    }

    /**
     * Whether a cell is in a chunk that has loaded since it did not read; null when none has. Chunks load whole, so one
     * cell of each is asked: of a base wider than the server's view a million cells may be waiting.
     */
    Predicate<Cell> lit() {
        Set<Long> loaded = new HashSet<>();
        dark.forEach((chunk, c) -> {
            if (world.state(c) != null) loaded.add(chunk);
        });
        if (loaded.isEmpty()) return null;
        dark.keySet().removeAll(loaded);
        return c -> loaded.contains(chunk(c));
    }

    /**
     * Reads again cells that were unknown: the server tells block changes, not chunks loading, so a cell that loaded
     * since reads now without any change heard. A template cell takes its verdict; any cell that reads bumps the
     * version, so the site and plan read the ground again. Scaffolds and foreign blocks are left as they are: a
     * block found on loading was nobody's edit. True when any cell read.
     */
    public boolean recheck(Collection<Cell> unknown) {
        boolean any = false;
        for (Cell c : unknown) {
            if (!watch.contains(c)) continue;
            String state = world.state(c);
            if (state == null) {
                dark(c);
                continue;
            }
            int i = cells.index(c);
            if (i >= 0) {
                if (verdictAt(i) != Verdict.UNKNOWN) continue;
                set(i, judge(i, state));
                if (verdictAt(i) == Verdict.OK) scaffolds.remove(c);
            }
            changes.add(version + 1, c);
            any = true;
        }
        if (any) lasting = ++version;
        return any;
    }

    /**
     * Reads one template cell again from the world, for a change that was not heard (or not yet): a use toggles a door,
     * so a body must see what is there before it uses it, and after. True when the verdict changed.
     */
    public boolean reread(Cell c) {
        int i = cells.index(c);
        if (i < 0 || !watch.contains(c)) return false;
        String state = world.state(c);
        if (state == null) return false;
        Verdict now = judge(i, state);
        if (now == verdictAt(i)) return false;
        set(i, now);
        changed(c);
        return true;
    }

    private void changed(Cell c) {
        changes.add(++version, c);
        lasting = version;
    }

    private static boolean opened(String oldState) {
        return oldState != null && States.REPLACEABLE.contains(States.parse(oldState).name());
    }

    @Override
    public void onChange(Cell c, String oldState, String newState) {
        if (!watch.contains(c)) return;
        int i = cells.index(c);
        Verdict was = i < 0 ? null : verdictAt(i);
        if (i >= 0) set(i, judge(i, newState));
        if (i >= 0 && was == verdictAt(i) && Dials.runs(oldState, newState)) changes.add(++version, c);
        else changed(c);
        turfUnder(c);
        for (Cell o : strokes.with(c)) {
            int other = cells.index(o);
            if (other < 0 || other == i || verdicts[other] == NONE) continue;
            Verdict v = judge(other, world.state(o));
            if (v == verdictAt(other)) continue;
            set(other, v);
            changed(o);
        }
        if (newState == null) return; // unloaded: what was known about the cell stays until it loads again
        unseen.remove(c);
        if (oldState != null && !States.parse(oldState).name().equals(States.parse(newState).name())) contents.emptied(c);
        Expected e = expected.get(c);
        boolean own = e != null && States.same(e.state(), newState);
        if (own) expected.remove(c);
        if (i >= 0) provenance(c, oldState, newState, e);
        if (States.AIR.contains(States.parse(newState).name())) {
            scaffolds.remove(c);
            foreign.remove(c);
            return;
        }
        ScaffoldMark mark = scaffolds.get(c);
        if (i >= 0 && verdictAt(i) == Verdict.OK) {
            scaffolds.remove(c); // what the template wants there: never a temporary block
        } else if (own && e.scaffold()) {
            scaffolds.put(c, new ScaffoldMark(e.owner(), newState, e.tick()));
        } else if (own) {
            scaffolds.remove(c); // the job's own lasting block: no temporary block now
        } else if (mark != null && States.parse(mark.state()).name().equals(States.parse(newState).name())) {
            scaffolds.put(c, new ScaffoldMark(mark.owner(), newState, mark.tick())); // the server re-stated it
        } else {
            String walker = !opened(oldState) ? null : walkers.apply(c, newState);
            if (walker == null) scaffolds.remove(c);
            else scaffolds.put(c, new ScaffoldMark(walker, newState, 0));
        }
        if (i < 0 && !own && !scaffolds.containsKey(c)) foreign.put(c, newState);
        else foreign.remove(c);
    }
}
