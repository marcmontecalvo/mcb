package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.GateReason;
import com.vulpine.mcb.core.build.rules.GivenUp;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.scaffold.ColumnMemo;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.TreeSet;

/**
 * The rules of build_plan.next_actions (zones order, build_plan.py 1131-1566) evaluated over the whole
 * board: instead of one bot's batch, every cell still to place gets its readiness. What only made sense
 * for one bot standing somewhere (the in-reach test, body-distance sorting, the active zone, the batch
 * limit and running inventory budget, fetch_first's starved rule) is left to the caller; the layer rule's
 * "unless it is in reach" becomes {@link PlaceStatus#ABOVE_LAYER} plus {@link PlaceCell#pendingBelow()}.
 * Python's {@code skipped} is the deferred set; the storeys order (an A/B variant) is not ported.
 *
 * <p>The world is read, and cells and zone groups are made, only for what changed since the plan before
 * ({@link LiveRows}); what one block can change far away (which layer is lowest, whether structure is left) is worked
 * out again over plain arrays. The plan is the same as one worked out from nothing: FullReplan, in the tests, is that.
 */
public final class PlaceRules {
    private static final PlaceStatus[] STATUSES = PlaceStatus.values();
    /** A row that is not to place, among the {@link #made} keys. */
    private static final int ABSENT = -1;

    private final BuildBoard board;
    private final PlaceTable table;
    private final LiveRows rows;
    private final GivenUpRows hold;

    // One plan's working values, by row, column, zone or cost; kept only so as not to be allocated each time.
    private final boolean[] ready, glazingHeld, sealed;
    /** The rows that close a basin from above, each with the template index of the fluid under it. */
    private final int[][] lids;
    private final boolean[] shortCost, zoneStructure, zoneReady;
    private final int[] belowTodo, shortBelow, zoneLow;
    /** For each zone and height: something of it goes in there before what is above it. */
    private final boolean[] openAt;
    /** By zone and height: some block of the structure is still to come there. */
    private final boolean[] unbuiltAt;
    private final int lowestY, height;
    private int layersHeld = Integer.MAX_VALUE;
    /** Under this height the structure is up, and the details go in while it goes on above. */
    private IntSupplier detailsUnder = () -> Integer.MIN_VALUE;
    private int under = Integer.MIN_VALUE;
    private Set<Cell> sealedCells = Set.of();
    /**
     * With no more blocks than this left of a wide site the frames, stands and chests far from them do not wait: three blocks nobody got to and 3,700
     * scaffolds kept the tower's last 31 items in their boxes (live, January 1).
     */
    private static final int FEW = 300;
    private Set<Cell> pourAnyway = Set.of();
    /** Blocks taken out to get at a cell behind them, which go back right after: water is poured through such a gap. */
    private Set<Cell> opened = Set.of();
    private Set<Cell> heldBack = Set.of(), wasHeldBack = Set.of();
    private Set<Cell> barren = Set.of();
    private final TendRules tending;
    /** What takes an exact item the stock lacks is left to the owner ({@link #leaveSpecials}). */
    private boolean specialsLeft;
    private final int ahead;
    private Set<Cell> leftOut = Set.of();

    /** What each row's {@link PlaceCell} was made from (see {@link #key}), to make another only when that changes. */
    private final int[] made;
    private final PlaceCell[] cells;
    private final Map<Zone, PlaceList.Group> groups = new HashMap<>();
    private final boolean[] zoneDirty;
    private PlaceList list = PlaceList.of(List.of());

    /** So many blocks of structure are looked at beyond what stands: more than any crew places between two trips. */
    private static final int AHEAD = 20_000;

    public PlaceRules(BuildBoard board) {
        this(board, AHEAD);
    }

    PlaceRules(BuildBoard board, int ahead) {
        this(board, new PlaceTable(board), ahead);
    }

    private PlaceRules(BuildBoard board, PlaceTable table, int ahead) {
        this.ahead = ahead;
        this.board = board;
        this.table = table;
        tending = new TendRules(board, table.facts);
        rows = new LiveRows(board, table, ahead);
        hold = new GivenUpRows(board, table, rows);
        ready = new boolean[table.size];
        glazingHeld = new boolean[table.size];
        lids = lids();
        sealed = new boolean[table.size];
        shortCost = new boolean[table.costs.size()];
        zoneStructure = new boolean[table.zones.length];
        zoneReady = new boolean[table.zones.length];
        zoneDirty = new boolean[table.zones.length];
        zoneLow = new int[table.zones.length];
        lowestY = Arrays.stream(table.y).min().orElse(0);
        height = Arrays.stream(table.y).max().orElse(0) - lowestY + 1;
        openAt = new boolean[table.zones.length * height];
        unbuiltAt = new boolean[table.zones.length * height];
        belowTodo = new int[table.columns];
        shortBelow = new int[table.columns];
        made = new int[table.size];
        Arrays.fill(made, ABSENT);
        cells = new PlaceCell[table.size];
    }

    /**
     * Rules over the same board that remember their own last plan: for a second series of plans with other deferred
     * cells or stock, which would otherwise undo the first one's work each time.
     */
    public PlaceRules sibling() {
        return new PlaceRules(board, table, ahead);
    }

    /** More of a large build is looked at from the next plan on; false when all of it is already. */
    public boolean lookFurther() {
        return rows.lookFurther();
    }

    /** Cells between two sources that did not fill in the time water takes: from now on they are poured like any other. */
    public void opened(Set<Cell> blocks) {
        opened = Set.copyOf(blocks);
    }

    public void pourAnyway(Set<Cell> cells) {
        pourAnyway = Set.copyOf(cells);
    }

    /** Cells whose block would go in too early now (a repeater before what locks it): they wait, whatever else is ready. */
    public void holdBack(Set<Cell> cells) {
        heldBack = Set.copyOf(cells);
    }

    private Set<Cell> dugFor = Set.of();

    /** Somebody digs in to these through the structure: what he takes out on his way is no reason for them to wait as other details do. */
    public void dugFor(Set<Cell> cells) {
        dugFor = Set.copyOf(cells);
    }

    /**
     * What is missing in a zone holds only so many layers above it. In a house of a few floors it holds all: a missed corner of
     * the floor got its wall on top. In a tower of 34 floors a block of the facade that only a high scaffold gets to held up
     * what was 60 blocks over it: of 3,800 cells ten bodies had 149 to choose from (live, December 30).
     */
    public void layersHeld(int layers) {
        layersHeld = layers;
    }

    /** The details under this height do not wait for the structure over it; asked at each plan. */
    public void detailsUnder(IntSupplier height) {
        detailsUnder = height;
    }

    /** Cells of the structure that nothing waits for, neither the details nor what is above them, since nobody finds a way to them. */
    public void unwaited(Predicate<Cell> cells) {
        unwaited = cells;
    }

    /** Plants that bone meal does nothing for: none is spent on them any more. */
    public void barren(Set<Cell> cells) {
        barren = Set.copyOf(cells);
    }

    /**
     * From now on a block, a slot or a frame that takes an exact item (a named, enchanted or patterned one) the stock does
     * not have is no part of the plan, nor is what hangs on such a block. It is again as soon as the stock has the item.
     */
    public void leaveSpecials() {
        specialsLeft = true;
    }

    /** The cells not placed for want of an exact item, and those that hang on them, as of the last plan. */
    public Set<Cell> leftOut() {
        return leftOut;
    }

    private Predicate<Cell> unwaited = c -> false;
    private ColumnMemo columns;
    /** The board's version {@link #columns} was last told of. */
    private long columnsAt;

    /** The plan at the board's current version for a job that can obtain {@code stock}. */
    public Plan plan(Stock stock, Set<Cell> deferred, Set<Cell> scaffolds) {
        under = detailsUnder.getAsInt();
        if (columns == null) columns = new ColumnMemo(board.world(), board.facts(), table.facts.footless(), table.facts.drawn());
        if (!board.changedSince(columnsAt, columns::changed)) columns.clear();
        columnsAt = board.version();
        BreakRules.Breaks br = BreakRules.breaks(board, table.facts, deferred, scaffolds);
        List<UseCell> uses = BreakRules.uses(board, deferred, stock);
        if (specialsLeft) {
            leftOut = lackingSpecials(stock);
            rows.leaveOut(leftOut);
        }
        rows.refresh();
        boolean deferredChanged = hold.defer(deferred);
        seal(br.sealedBlockers());
        for (int c = 0; c < shortCost.length; c++) shortCost[c] = !stock.covers(table.costs.get(c));

        for (int k = 0; k < rows.count; k++) ready[rows.order[k]] = readyNow(rows.order[k]);
        markGlazing();
        // Details hold until no structure cell is ready. With no structure to place (run
        // 20261117T184243178083Z), the details it carries go in.
        Set<Zone> structureZones = structureZones();
        boolean structureLeft = !structureZones.isEmpty();
        hold.update(deferredChanged);
        boolean othersLeft = rows.farOthers > 0;
        for (int k = 0; k < rows.count && !othersLeft; k++) {
            int r = rows.order[k];
            othersLeft = !table.is(r, PlaceTable.DOOR) && !hold.givenUp[r] && !unwaited.test(table.cell[r]);
        }
        Map<Zone, Integer> zoneLowest = zoneLowest(structureLeft);
        columnLows(structureLeft);
        if (board.wide() && structureLeft) markUnbuilt();
        makeCells(structureLeft, othersLeft);

        LinkedHashMap<String, Integer> remaining = remaining(stock);
        // on a wide site a wall that is set aside comes yet: poured without it the water runs out and washes away what is below
        PourRules.Pours pours = table.pours.plan(stock, deferred, board.wide() && othersLeft ? opened : hold.cells, pourAnyway);
        pours.bill().forEach((item, n) -> remaining.merge(item, n, Integer::sum));
        // an item only a chest lacks holds up no block: the scaffold step still runs
        boolean placesShort = remaining.entrySet().stream().anyMatch(e -> stock.count(e.getKey()) < e.getValue());
        boolean busy = list.openCount() > 0 || !br.breaks().isEmpty() || uses.stream().anyMatch(u -> !u.toggle())
            || pours.pours().stream().anyMatch(p -> p.status() == PourCell.Status.READY);
        TendRules.Tends tends = tending.plan(stock, deferred, hold.cells, barren, structureLeft);
        tends.bill().forEach((item, n) -> remaining.merge(item, n, Integer::sum));
        busy |= tends.ready();
        FillRules.Fills fills = FillRules.plan(board, table.facts, stock, deferred, hold.cells, structureLeft, busy,
            board.wide() && rows.count <= FEW, specialsLeft, leftOut);
        if (!structureLeft && !busy && !comes() && fills.fills().stream().noneMatch(f -> f.status() == FillCell.Status.READY)) tends = tending.lit(tends);
        fills.bill().forEach((item, n) -> remaining.merge(item, n, Integer::sum));
        Map<String, Integer> unbuilt = new HashMap<>(remaining);
        fills.held().forEach((item, n) -> unbuilt.merge(item, n, Integer::sum));
        for (int k = 0; k < rows.count; k++) {
            int r = rows.order[k];
            if (hold.givenUp[r]) table.costs.get(table.cost[r]).forEach((item, n) -> unbuilt.merge(item, n, Integer::sum));
        }
        LinkedHashMap<String, Integer> shortfall = new LinkedHashMap<>();
        remaining.forEach((item, n) -> {
            int missing = n - stock.count(item);
            if (missing > 0) shortfall.put(item, missing);
        });

        List<PlaceCell> stuck = new ArrayList<>();
        Map<Integer, List<PlaceCell>> stuckByZone = new HashMap<>();
        stuck(stuck, stuckByZone);
        Fallback fallback = fallback(stuck, stock, unbuilt);
        Map<Zone, Fallback> zoneFallbacks = new HashMap<>();
        stuckByZone.forEach((zone, waiting) -> {
            Fallback f = fallback(waiting, stock, unbuilt);
            if (f != null && (f.equals(fallback) || leavesEnough(f, fallback, stock, unbuilt))) zoneFallbacks.put(table.zones[zone], f);
        });
        return new Plan(board.version(), br.breaks(), uses, list, pours.pours(), pours.scoops(), tends.tends(), fills.fills(), placesShort,
            zoneLowest.isEmpty() ? null : Collections.min(zoneLowest.values()), zoneLowest, hold.cells,
            br.sealedBlockers(), othersLeft, structureLeft, structureZones, remaining, unbuilt, shortfall, fallback,
            zoneFallbacks);
    }

    /**
     * Columns of scaffolding in two zones go up at the same time only when there is enough for both: else each takes what
     * the other one waits for, and neither is ever finished. The one for the whole build comes first.
     */
    private static boolean leavesEnough(Fallback zone, Fallback first, Stock stock, Map<String, Integer> unbuilt) {
        if (zone.kind() != Fallback.Kind.SCAFFOLD || !zone.item().equals(ItemIds.SCAFFOLDING) || first == null) return true;
        if (first.kind() == Fallback.Kind.NEED_SCAFFOLD_ITEM) return first.cell() == null; // null: no column would do for that one
        if (first.kind() != Fallback.Kind.SCAFFOLD || !first.item().equals(ItemIds.SCAFFOLDING)) return true;
        return stock.count(ItemIds.SCAFFOLDING) - unbuilt.getOrDefault(ItemIds.SCAFFOLDING, 0) >= zone.column() + first.column();
    }

    /** A block is still to be placed that the stock has the items for, if not at once. */
    private boolean comes() {
        for (int k = 0; k < rows.count; k++) if (!hold.givenUp[rows.order[k]] && !shortCost[table.cost[rows.order[k]]]) return true;
        return false;
    }

    private Set<Cell> lackingSpecials(Stock stock) {
        boolean[] lacks = new boolean[table.costs.size()];
        boolean any = false;
        for (int c = 0; c < lacks.length; c++) {
            lacks[c] = !stock.covers(ItemKey.exactOnly(table.costs.get(c)));
            any |= lacks[c];
        }
        if (!any) return Set.of();
        // what waits, over any number of others, on a block that is not coming: only those can be left out with it
        BitSet lacking = new BitSet(table.size), waits = new BitSet(table.size);
        int[] todo = new int[table.size];
        int n = 0;
        for (int r = 0; r < table.size; r++) {
            if (!lacks[table.cost[r]] || !toPlace(r)) continue;
            lacking.set(r);
            todo[n++] = r;
        }
        if (n == 0) return Set.of();
        while (n > 0) {
            for (int r : table.waiting[todo[--n]]) {
                if (lacking.get(r) || waits.get(r) || !toPlace(r)) continue;
                waits.set(r);
                todo[n++] = r;
            }
        }
        // of those, what still has something else to hold on to stays, and what holds on to that
        BitSet out = (BitSet) waits.clone();
        out.or(lacking);
        for (boolean more = true; more; ) {
            more = false;
            for (int r = waits.nextSetBit(0); r >= 0; r = waits.nextSetBit(r + 1)) {
                if (!out.get(r) || !holdsOn(r, out)) continue;
                out.clear(r);
                more = true;
            }
        }
        Set<Cell> cells = new TreeSet<>();
        for (int r = out.nextSetBit(0); r >= 0; r = out.nextSetBit(r + 1)) cells.add(table.cell[r]);
        return cells;
    }

    private boolean toPlace(int r) {
        return board.verdictAt(table.index[r]) == Verdict.PLACE;
    }

    /** The row's support stands, or will without anything in {@code out}. */
    private boolean holdsOn(int r, BitSet out) {
        GivenUp.Support s = table.support[r];
        return stays(table.first[r], s.first(), s.hangs(), out) || !s.hangs() && stays(table.second[r], s.second(), false, out);
    }

    private boolean stays(int row, Cell c, boolean assumed, BitSet out) {
        if (row >= 0 && toPlace(row)) return !out.get(row);
        return assumed || States.isSolid(board.world().state(c), board.facts());
    }

    private void seal(Set<Cell> now) {
        if (now.equals(sealedCells)) return;
        for (Cell c : sealedCells) seal(c, false);
        sealedCells = Set.copyOf(now);
        for (Cell c : sealedCells) seal(c, true);
    }

    private void seal(Cell c, boolean on) {
        int i = board.index(c);
        if (i >= 0 && table.rowOf[i] >= 0) sealed[table.rowOf[i]] = on;
    }

    private boolean readyNow(int r) {
        return !hold.deferred[r] && !sealed[r] && !shortCost[table.cost[r]]
            && rows.gate[r] == null;
    }

    /**
     * Glazing goes in after the details round it: low panes went in first and flower pots, out of sight behind
     * them, were reached by way of a tree (run 20261120T141244368734Z). Only a detail ready now holds a pane.
     * Those that a rail is to lie on do not wait for a detail that is itself held back: rails wait for one another, and so for just these.
     * And whatever closes a basin from above goes in once that is full, or nobody gets a bucket to it any more.
     */
    private void markGlazing() {
        for (int[] lid : lids) glazingHeld[lid[0]] = false;
        for (Cell c : wasHeldBack) if (rowOf(c) >= 0) glazingHeld[rowOf(c)] = false;
        for (int p = 0; p < table.panes.length; p++) {
            boolean held = false;
            if (rows.present[table.panes[p]]) {
                for (int d : table.paneDecor[p]) {
                    if (rows.present[d] && ready[d] && !(table.railBed[table.panes[p]] && heldBack.contains(table.cell[d]))) {
                        held = true;
                        break;
                    }
                }
            }
            glazingHeld[table.panes[p]] = held;
        }
        for (int[] lid : lids) glazingHeld[lid[0]] |= rows.present[lid[0]] && board.verdictAt(lid[1]) == Verdict.POUR;
        for (Cell c : heldBack) if (rowOf(c) >= 0) glazingHeld[rowOf(c)] |= rows.present[rowOf(c)];
        wasHeldBack = heldBack;
    }

    private int rowOf(Cell c) {
        int i = board.index(c);
        return i < 0 ? -1 : table.rowOf[i];
    }

    private int[][] lids() {
        return table.pours.beforeTheirLids().stream().mapToObj(i -> {
            int above = board.index(board.cell(i).offset(0, 1, 0));
            return new int[] {above < 0 ? -1 : table.rowOf[above], i};
        }).filter(lid -> lid[0] >= 0).toArray(int[][]::new);
    }

    private Set<Zone> structureZones() {
        Arrays.fill(zoneStructure, false);
        for (int k = 0; k < rows.count; k++) {
            int r = rows.order[k];
            if (ready[r] && !glazingHeld[r] && !table.is(r, PlaceTable.DETAIL | PlaceTable.DOOR) && !unwaited.test(table.cell[r])) {
                zoneStructure[table.zone[r]] = true;
            }
        }
        Set<Zone> out = new HashSet<>();
        for (int z = 0; z < zoneStructure.length; z++) if (zoneStructure[z]) out.add(table.zones[z]);
        return out;
    }

    /**
     * Bottom up: a missed floor corner got its wall on top (run 20261102T212736219778Z). Cells waiting on another
     * cell or short of items don't hold their layer; a window gap does not hold up the wall above it. Nor does one that
     * nobody finds a way to: an end rod held the stairwell of the live tower for four floors, and then nobody got up.
     */
    private Map<Zone, Integer> zoneLowest(boolean structureLeft) {
        Arrays.fill(zoneLow, Integer.MAX_VALUE);
        Arrays.fill(openAt, false);
        int never = PlaceTable.DOOR | (structureLeft ? PlaceTable.DETAIL : 0);
        for (int k = 0; k < rows.count; k++) {
            int r = rows.order[k];
            if (table.is(r, never) || glazingHeld[r] || hold.deferred[r] || rows.gate[r] != null
                || shortCost[table.cost[r]] || unwaited.test(table.cell[r])) continue;
            zoneLow[table.zone[r]] = Math.min(zoneLow[table.zone[r]], table.y[r]);
            openAt[table.zone[r] * height + table.y[r] - lowestY] = true;
        }
        if (layersHeld != Integer.MAX_VALUE) unchain();
        Map<Zone, Integer> out = new HashMap<>();
        for (int z = 0; z < zoneLow.length; z++) if (zoneLow[z] != Integer.MAX_VALUE) out.put(table.zones[z], zoneLow[z]);
        return out;
    }

    /**
     * Per column, the lowest cell to go in before those above it, and the lowest one short of its items. A deferred
     * cell holds no column (run 20261118T094938114426Z). Planks went in over two missing foundation cells (run
     * 20261121T154048852669Z), so a short cell holds what is above it; but only one whose support is in place, and
     * never a detail: a lantern never handed over would hold the column for good.
     */
    private void columnLows(boolean structureLeft) {
        Arrays.fill(belowTodo, Integer.MAX_VALUE);
        Arrays.fill(shortBelow, Integer.MAX_VALUE);
        for (int k = 0; k < rows.count; k++) {
            int r = rows.order[k];
            if (glazingHeld[r]) continue;
            int column = table.column[r];
            boolean detail = table.is(r, PlaceTable.DETAIL);
            if (!hold.deferred[r] && !(structureLeft && detail) && !unwaited.test(table.cell[r])) belowTodo[column] = Math.min(belowTodo[column], table.y[r]);
            if (!detail && !table.is(r, PlaceTable.DOOR) && !hold.givenUp[r] && shortCost[table.cost[r]]
                && rows.gate[r] == null) shortBelow[column] = Math.min(shortBelow[column], table.y[r]);
        }
    }

    private PlaceStatus status(int r, boolean structureLeft, boolean othersLeft) {
        if (glazingHeld[r]) return PlaceStatus.GLAZING_HELD;
        if (hold.deferred[r]) return PlaceStatus.DEFERRED;
        if (shortBelow[table.column[r]] < table.y[r]) return PlaceStatus.SHORT_BELOW;
        // A door placed early shut the body inside (run 20261102T225803126737Z): last, and a deferred cell
        // keeps no door out (run 20261118T070135016043Z).
        if (othersLeft && table.is(r, PlaceTable.DOOR) && !(table.y[r] < under && byHand(r))) return PlaceStatus.DOOR_HELD;
        boolean detail = table.is(r, PlaceTable.DETAIL);
        if (structureLeft && detail && table.y[r] >= under && !(board.wide() && (roomDone(r) || dugFor.contains(table.cell[r])))) return PlaceStatus.DETAIL_HELD;
        if (sealed[r]) return PlaceStatus.SEALED_BLOCKER;
        if (shortCost[table.cost[r]]) return PlaceStatus.SHORT;
        if (rows.gate[r] != null) return PlaceStatus.GATED;
        return !detail && held(r) ? PlaceStatus.ABOVE_LAYER : PlaceStatus.READY;
    }

    /** Whoever is behind the door gets out again: on a wide site, under a finished roof, such doors go in on the way past them. */
    private boolean byHand(int r) {
        return board.wide() && !board.template().cells().get(table.cell[r]).startsWith("minecraft:iron_door");
    }

    private void markUnbuilt() {
        Arrays.fill(unbuiltAt, false);
        for (int k = 0; k < rows.count; k++) {
            int r = rows.order[k];
            if (!table.is(r, PlaceTable.DETAIL | PlaceTable.DOOR) && !hold.deferred[r] && !hold.givenUp[r]) unbuiltAt[table.zone[r] * height + table.y[r] - lowestY] = true;
        }
    }

    /**
     * On a wide site the parts of a room do not wait for the structure of the whole floor: of a giant base's floor, 250 blocks across, 8,500 hoppers,
     * chests and wires were held so, and ten bots walked 200 steps for each five blocks of its walls (live, December 31).
     * Nothing of the structure is to come any more in its zone, from the floor it stands on to over the head of who works there. */
    private boolean roomDone(int r) {
        int y = table.y[r] - lowestY, zone = table.zone[r] * height;
        for (int at = Math.max(0, y - ROOM_UNDER); at <= Math.min(height - 1, y + ROOM_OVER); at++) if (unbuiltAt[zone + at]) return false;
        return true;
    }

    private static final int ROOM_UNDER = 2, ROOM_OVER = 3;

    /** What waits itself holds nothing: else one block low down held a tower layer by layer up to its top. */
    private void unchain() {
        for (int z = 0; z < zoneLow.length; z++) {
            int free = lowestY; // from here up nothing holds
            for (int y = Math.max(lowestY, Math.min(zoneLow[z], lowestY + height)); y < lowestY + height; y++) {
                int i = z * height + y - lowestY;
                if (!openAt[i]) continue;
                if (y < free) openAt[i] = false;
                else free = y + layersHeld + 1;
            }
        }
    }

    /** Something of the zone goes in before the row, lower down. */
    private boolean held(int r) {
        int y = table.y[r], zone = table.zone[r];
        if (zoneLow[zone] >= y) return false;
        if (layersHeld == Integer.MAX_VALUE) return true;
        for (int low = Math.max(lowestY, y - layersHeld); low < y; low++) if (openAt[zone * height + low - lowestY]) return true;
        return false;
    }

    /** Everything about a row that can differ from one plan to the next. */
    private int key(int r, PlaceStatus status) {
        GateReason gate = rows.gate[r];
        return status.ordinal() | (gate == null ? 0 : gate.ordinal() + 1) << 4 | bit(rows.ground[r], 8)
            | bit(shortCost[table.cost[r]], 9) | bit(hold.deferred[r], 10) | bit(glazingHeld[r], 11) | bit(sealed[r], 12)
            | bit(belowTodo[table.column[r]] < table.y[r], 13) | bit(hold.givenUp[r], 14);
    }

    private static int bit(boolean on, int at) {
        return on ? 1 << at : 0;
    }

    /** Brings {@link #cells}, {@link #groups} and {@link #list} up to date. */
    private void makeCells(boolean structureLeft, boolean othersLeft) {
        Arrays.fill(zoneDirty, false);
        Arrays.fill(zoneReady, false);
        boolean changed = false;
        for (int r = 0; r < rows.limit; r++) {
            int key = ABSENT;
            if (rows.present[r]) {
                PlaceStatus status = status(r, structureLeft, othersLeft);
                if (status == PlaceStatus.READY) zoneReady[table.zone[r]] = true;
                key = key(r, status);
            }
            if (key == made[r]) continue;
            made[r] = key;
            cells[r] = key == ABSENT ? null : make(r, STATUSES[key & 15]);
            zoneDirty[table.zone[r]] = true;
            changed = true;
        }
        if (!changed && list.far() == rows.far) return;

        List<List<PlaceCell>> dirty = new ArrayList<>(zoneDirty.length);
        for (boolean is : zoneDirty) dirty.add(is ? new ArrayList<>() : null);
        PlaceCell[] ranked = new PlaceCell[rows.count];
        int[] open = new int[rows.count];
        int opened = 0, structure = 0;
        for (int k = 0; k < rows.count; k++) {
            int r = rows.order[k];
            ranked[k] = cells[r];
            if (cells[r].open()) open[opened++] = k;
            if (table.is(r, PlaceTable.STRUCTURE)) structure++;
            if (zoneDirty[table.zone[r]]) dirty.get(table.zone[r]).add(cells[r]);
        }
        for (int z = 0; z < zoneDirty.length; z++) {
            List<PlaceCell> in = dirty.get(z);
            if (in == null) continue;
            if (in.isEmpty()) groups.remove(table.zones[z]);
            else groups.put(table.zones[z], new PlaceList.Group(table.zones[z], in));
        }
        int limit = rows.limit;
        list = new PlaceList(ranked, Arrays.copyOf(rows.order, rows.count), Arrays.copyOf(cells, limit), c -> {
            int i = board.index(c);
            return i < 0 || table.rowOf[i] >= limit ? -1 : table.rowOf[i];
        }, Map.copyOf(groups), Arrays.copyOf(open, opened), structure, rows.far, rows.farStructure);
    }

    private PlaceCell make(int r, PlaceStatus status) {
        CellFacts f = table.facts;
        int i = table.index[r];
        return new PlaceCell(table.cell[r], f.placeState(i), board.target(i), f.cost(i), f.item(i), f.zone(i), rows.gate[r],
            status, f.structure(i), f.detail(i), f.door(i), f.glazing(i), rows.ground[r], table.is(r, PlaceTable.CORNER),
            shortCost[table.cost[r]], hold.deferred[r], glazingHeld[r], sealed[r],
            belowTodo[table.column[r]] < table.y[r]);
    }

    /** What the cells not given up cost, in the order their items first come up, and the tools the stock lacks. */
    private LinkedHashMap<String, Integer> remaining(Stock stock) {
        int[] times = new int[table.costs.size()];
        int[] met = new int[table.costs.size()];
        int n = 0;
        for (int k = 0; k < rows.count; k++) {
            int r = rows.order[k];
            if (!hold.givenUp[r] && times[table.cost[r]]++ == 0) met[n++] = table.cost[r];
        }
        for (int c = 0; c < times.length && rows.far > 0; c++) {
            if (rows.farCost[c] > 0 && times[c] == 0) met[n++] = c;
            times[c] += rows.farCost[c];
        }
        LinkedHashMap<String, Integer> out = new LinkedHashMap<>();
        for (int m = 0; m < n; m++) {
            int count = times[met[m]];
            table.costs.get(met[m]).forEach((item, each) -> out.merge(item, each * count, Integer::sum));
        }
        Map<String, Boolean> lacks = new HashMap<>();
        for (int i : table.toolCells) {
            String kind = table.facts.toolKind(i);
            if (board.verdictAt(i) == Verdict.PLACE && lacks.computeIfAbsent(kind, k -> stock.tool(k) == null) && !hold.cells.contains(board.cell(i))) {
                out.put("minecraft:wooden_" + kind, 1);
            }
        }
        return out;
    }

    /**
     * The cells {@link Fallbacks} may have something to do for: gated, not given up, and not merely waiting for the
     * cell below. {@code byZone} has them for each zone with nothing ready, without the ones next to a placeable
     * cell: those get their support from it, and a scaffold would only be taken down again.
     */
    private void stuck(List<PlaceCell> all, Map<Integer, List<PlaceCell>> byZone) {
        for (int k = 0; k < rows.count; k++) {
            int r = rows.order[k];
            GateReason gate = rows.gate[r];
            if (gate == null || hold.givenUp[r]) continue;
            int below = table.beside[r * PlaceTable.SIDES + PlaceTable.BELOW];
            if (gate == GateReason.BELOW && below >= 0 && rows.present[below]) continue;
            all.add(cells[r]);
            if (!zoneReady[table.zone[r]] && !besidePlaceable(r)) {
                byZone.computeIfAbsent(table.zone[r], z -> new ArrayList<>()).add(cells[r]);
            }
        }
    }

    private boolean besidePlaceable(int row) {
        for (int s = row * PlaceTable.SIDES, end = s + PlaceTable.SIDES; s < end; s++) {
            int n = table.beside[s];
            if (n >= 0 && rows.present[n] && cells[n].open()) return true;
        }
        return false;
    }

    private Fallback fallback(List<PlaceCell> waiting, Stock stock, Map<String, Integer> unbuilt) {
        return Fallbacks.first(waiting, c -> list.at(c) != null, hold.cells, stock, unbuilt, board.facts(), columns);
    }
}
