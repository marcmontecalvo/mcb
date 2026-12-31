package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.site.Fill;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.site.SiteRules;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.DropTable;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Loot;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The ground the job's own walks dug out round the house. A player who tunnels or steps down through the
 * yard to get about fills those holes before calling the house done; so does the crew, in cleanup.
 *
 * <p>Only ground is put back: whole blocks that stand on their own, at or below the house's ground line or in the ground
 * a sunk house's drawing leaves as it is, and outside the house. A way a walk cut through a wall or hillside above that line is a passage (to a chest, say) and stays
 * open, as a player leaves the doorway they cut. Leaves, logs and plants a walk cut through stay cut, as a player would
 * leave them. A hole is filled with the block it was, else with what that block drops, else (for natural ground)
 * with fill the crew holds: soil above the ground line, stone below. What none of that covers is reported.
 */
final class Restores {
    /** Natural ground beyond the fillers: what may be put back with soil or stone. */
    private static final Set<String> GROUND = Set.of("minecraft:grass_block", "minecraft:podzol",
        "minecraft:mycelium", "minecraft:dirt_path", "minecraft:farmland", "minecraft:sand", "minecraft:red_sand",
        "minecraft:gravel", "minecraft:sandstone", "minecraft:red_sandstone", "minecraft:calcite",
        "minecraft:terracotta", "minecraft:snow_block", "minecraft:packed_mud", "minecraft:blackstone",
        "minecraft:basalt", "minecraft:smooth_basalt", "minecraft:soul_sand", "minecraft:soul_soil");
    private static final List<String> CUT_STAY_CUT = List.of("_leaves", "_log", "_wood", "_stem", "_hyphae");
    private static final Comparator<Cell> BOTTOM_FIRST =
        Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z);

    /** A fill pass: the place tasks, what they spend, and the holes nothing held can fill (cell to reason). */
    record Due(List<BuildTask> tasks, Map<String, Integer> need, Map<Cell, String> unrestored) {}

    private final BuildBoard board;
    private final Site site;
    private final BlockFacts facts;
    private final DropTable drops = GamePack.vanilla().drops();
    private final List<Action> pending = new ArrayList<>();
    private final Map<Cell, String> holes = new TreeMap<>(BOTTOM_FIRST);
    private long version;

    Restores(BuildBoard board, Site site) {
        this.board = board;
        this.site = site;
        this.facts = board.facts();
    }

    /** A walk the job started; read once it settles, done or failed. */
    synchronized void watch(Action walk) {
        pending.add(walk);
    }

    /** Takes in the holes of the walks that have settled since the last review. */
    synchronized void review() {
        for (Iterator<Action> it = pending.iterator(); it.hasNext(); ) {
            Action walk = it.next();
            if (!walk.status().terminal()) continue;
            it.remove();
            walk.broken().forEach((c, was) -> {
                if (!holes.containsKey(c) && mayRestore(c, was)) {
                    holes.put(c, was);
                    version++;
                }
            });
        }
    }

    /** The holes still open and what was there, those of walks still under way too: for the saved job. */
    synchronized Map<Cell, String> save() {
        review();
        Map<Cell, String> out = new LinkedHashMap<>();
        holes.forEach((c, was) -> {
            String now = board.world().state(c);
            if (now == null || gaping(now)) out.put(c, was);
        });
        for (Action walk : pending) {
            walk.broken().forEach((c, was) -> { if (mayRestore(c, was)) out.putIfAbsent(c, was); });
        }
        return out;
    }

    /** Takes over the holes an earlier run of the job left. */
    synchronized void restore(Map<Cell, String> saved) {
        holes.putAll(saved);
        version++;
    }

    /** Moves each time a hole is added: work built from the old holes is stale. */
    synchronized long version() {
        return version;
    }

    /** Some hole still stands open. */
    synchronized boolean open() {
        for (Cell c : holes.keySet()) if (gaping(board.world().state(c))) return true;
        return false;
    }

    /** The holes still open, bottom first. */
    synchronized List<Cell> openHoles() {
        List<Cell> out = new ArrayList<>();
        for (Cell c : holes.keySet()) if (gaping(board.world().state(c))) out.add(c);
        return out;
    }

    /** The open holes, bottom first, against the stock the crew holds (not changed). */
    synchronized Due due(Map<String, Integer> stock, Template template) {
        Map<String, Integer> left = new HashMap<>(stock);
        List<BuildTask> tasks = new ArrayList<>();
        Map<String, Integer> need = new LinkedHashMap<>();
        Map<Cell, String> unrestored = new LinkedHashMap<>();
        int rank = 0;
        for (var hole : holes.entrySet()) {
            Cell c = hole.getKey();
            if (!gaping(board.world().state(c))) continue;
            String was = States.parse(hole.getValue()).name();
            String item = item(was, c, left, template);
            if (item == null) {
                unrestored.put(c, "not held: " + was);
                continue;
            }
            left.merge(item, -1, Integer::sum);
            need.merge(item, 1, Integer::sum);
            tasks.add(new BuildTask(BuildTask.Kind.PLACE, c, item, item, Map.of(item, 1), Zones.zoneOf(template, c),
                false, rank++, false, false, false, false));
        }
        return new Due(List.copyOf(tasks), Map.copyOf(need), Map.copyOf(unrestored));
    }

    private String item(String was, Cell c, Map<String, Integer> stock, Template template) {
        String own = facts.of(was).item();
        if (own != null && held(stock, own)) return own;
        String top = drops.tier(drops.harvestTiers().size() - 1);
        for (Loot l : drops.of(was, top)) if (l.certain() && held(stock, l.item())) return l.item();
        if (!natural(was)) return null;
        Map<String, Integer> fill = Fill.stock(positive(stock), template);
        return Fill.item(fill, c.y(), site.groundY());
    }

    private static boolean held(Map<String, Integer> stock, String item) {
        return stock.getOrDefault(item, 0) > 0;
    }

    private static Map<String, Integer> positive(Map<String, Integer> stock) {
        Map<String, Integer> out = new HashMap<>();
        stock.forEach((k, v) -> { if (v > 0) out.put(k, v); });
        return out;
    }

    private static boolean natural(String block) {
        return SiteRules.FILLERS.contains(block) || GROUND.contains(block);
    }

    /** Open to the air: a hole a fill would close. Unknown is not judged. */
    private static boolean gaping(String state) {
        return state != null && States.REPLACEABLE.contains(States.parse(state).name())
            && !States.FLUIDS.contains(States.parse(state).name());
    }

    /** Ground beside a cellar: the build stands sunk in it, and its drawing leaves it as it is. */
    private boolean leftOut(Cell c) {
        return board.template().bounds().contains(c) && board.template().cells().asIs(c);
    }

    private boolean mayRestore(Cell c, String was) {
        if (!board.watch().contains(c) || board.index(c) >= 0 || board.scaffolds().containsKey(c)) return false;
        // a pit is in the ground; a way cut through a wall or a hillside above it is a passage the crew still uses
        if (c.y() > site.groundY() && !leftOut(c)) return false;
        if (was == null) return false;
        String name = States.parse(was).name();
        if (States.REPLACEABLE.contains(name) || States.isScaffolding(was) || !facts.has(name)) return false;
        for (String cut : CUT_STAY_CUT) if (name.endsWith(cut)) return false;
        BlockFacts.Fact f = facts.of(name);
        return f.fullCube() && f.needsSupport() == null && f.hardness() >= 0;
    }
}
