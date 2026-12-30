package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** The one {@link Action} implementation bodies hand out: RUNNING until settled once. */
public final class ActionHandle implements Action {
    private long advances;
    private Status status = Status.RUNNING;
    private String reason = "";
    private String detail = "";
    private boolean boxedIn;
    private Map<String, Integer> items = Map.of();
    private Map<String, Integer> moved = Map.of();
    private Optional<List<SlotItem>> inside = Optional.empty();
    private Optional<SignText> sign = Optional.empty();
    private Optional<Fixture> fixture = Optional.empty();
    private Optional<FurnaceState> furnace = Optional.empty();
    private Optional<FightReport> fight = Optional.empty();
    private Optional<EscapeReport> escape = Optional.empty();
    private Optional<Cell> blocker = Optional.empty();
    private final Map<Cell, String> broken = new TreeMap<>();
    private final Set<Cell> placed = new LinkedHashSet<>();
    private Set<Cell> othersCells = Set.of();
    private List<Cell> heldUp = List.of();

    /** An action refused before it started (busy, bad request). */
    public static ActionHandle failed(String reason, String detail) {
        ActionHandle a = new ActionHandle();
        a.fail(reason, detail);
        return a;
    }

    @Override public long advances() { return advances; }

    public void advance() {
        advances++;
    }

    @Override public List<Cell> heldUp() { return heldUp; }

    /** Somebody stands in the way of the walk, which would go on by these cells; none once it is past. */
    public void holdUp(List<Cell> way) {
        heldUp = List.copyOf(way);
    }

    public void done(String detail) {
        done(detail, Map.of());
    }

    public void done(String detail, Map<String, Integer> items) {
        settle(Status.DONE, "", detail);
        this.items = Collections.unmodifiableMap(new TreeMap<>(items));
    }

    public void done(String detail, FurnaceState furnace) {
        settle(Status.DONE, "", detail);
        this.furnace = Optional.of(furnace);
    }

    public void done(String detail, FightReport fight) {
        settle(Status.DONE, "", detail);
        this.fight = Optional.of(fight);
    }

    public void done(String detail, EscapeReport escape) {
        settle(Status.DONE, "", detail);
        this.escape = Optional.of(escape);
    }

    public void fail(String reason, String detail) {
        if (reason.isEmpty()) throw new IllegalArgumentException("a failure needs a reason");
        settle(Status.FAILED, reason, detail);
    }

    /** A fight that ended early; what it counted up to then is still the action's fight(). */
    public void fail(String reason, String detail, FightReport fight) {
        fail(reason, detail);
        this.fight = Optional.of(fight);
    }

    /** An escape that ended early; what it counted up to then is still the action's escape(). */
    public void fail(String reason, String detail, EscapeReport escape) {
        fail(reason, detail);
        this.escape = Optional.of(escape);
    }

    /** A walk's failure from a body with nowhere to go ({@link Action#boxedIn()}). */
    public void failBoxedIn(String reason, String detail) {
        fail(reason, detail);
        boxedIn = true;
    }

    /** A break refused {@code no_line_of_sight}, naming the block the eye's ray met first ({@link Action#blocker()}). */
    public void failBlocked(String reason, String detail, Cell blocker) {
        fail(reason, detail);
        this.blocker = Optional.of(blocker);
    }

    /** A walk that failed {@link Action#OTHERS_CELLS}, naming the cells owned by other jobs. */
    public void failOthers(Set<Cell> cells, String detail) {
        fail(OTHERS_CELLS, detail);
        this.othersCells = Set.copyOf(cells);
    }

    /** Settles a container operation. The counts moved are kept even when a later transfer fails. */
    public void transfer(String reason, String detail, Map<String, Integer> items, Map<String, Integer> moved) {
        if (reason == null) done(detail, items);
        else fail(reason, detail);
        this.moved = Collections.unmodifiableMap(new TreeMap<>(moved));
    }

    /** Settles a fill (null reason: done). What the slots hold is kept even when a later slot failed. */
    public void filled(String reason, String detail, List<SlotItem> inside) {
        if (reason == null) done(detail);
        else fail(reason, detail);
        this.inside = Optional.of(List.copyOf(inside));
    }

    /** Settles a furnish (null reason: done). {@code now} is what hangs or stands there after it, null for nothing. */
    public void furnished(String reason, String detail, Fixture now) {
        if (reason == null) done(detail);
        else fail(reason, detail);
        this.fixture = Optional.ofNullable(now);
    }

    /** Settles a write (null reason: done). What the sign says is kept even when a later step failed. */
    public void wrote(String reason, String detail, SignText now) {
        if (reason == null) done(detail);
        else fail(reason, detail);
        this.sign = Optional.of(now);
    }

    /** The walk broke this cell, which was {@code was}; the first state given for a cell is kept. */
    public void broke(Cell cell, String was) {
        broken.putIfAbsent(cell, was);
    }

    /** The walk put a block down in this cell; a cell is listed once, where it was first put down. */
    public void placed(Cell cell) {
        placed.add(cell);
    }

    private void settle(Status to, String reason, String detail) {
        if (status != Status.RUNNING) throw new IllegalStateException("action already " + status);
        this.status = to;
        this.reason = reason;
        this.detail = detail;
    }

    @Override public Status status() { return status; }
    @Override public String reason() { return reason; }
    @Override public String detail() { return detail; }
    @Override public boolean boxedIn() { return boxedIn; }
    @Override public Map<String, Integer> items() { return items; }
    @Override public Map<String, Integer> moved() { return moved; }
    @Override public Optional<List<SlotItem>> inside() { return inside; }
    @Override public Optional<SignText> sign() { return sign; }
    @Override public Optional<Fixture> fixture() { return fixture; }
    @Override public Optional<FurnaceState> furnace() { return furnace; }
    @Override public Optional<FightReport> fight() { return fight; }
    @Override public Optional<EscapeReport> escape() { return escape; }
    @Override public Optional<Cell> blocker() { return blocker; }
    @Override public Map<Cell, String> broken() { return Collections.unmodifiableMap(broken); }
    @Override public List<Cell> placed() { return List.copyOf(placed); }
    @Override public Set<Cell> othersCells() { return othersCells; }
}
