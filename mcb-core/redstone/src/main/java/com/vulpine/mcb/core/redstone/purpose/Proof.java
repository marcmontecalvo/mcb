package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Finds out whether a machine does what it is thought to be for, as a player would: use it and look what happens. It only watches;
 * whoever runs it does what {@link #turn} asks and says so with {@link #done} or {@link #failed}, and calls {@link #tick} once a game tick.
 */
public abstract class Proof {
    public enum Act {
        /** Use the switch there. */
        USE,
        /** Open it and tell what is in it. Where a rail is: the cart on it. */
        LOOK,
        /** Put the items into free slots of it. Where a rail is: into the cart on it, which is put there first when it is among the items. */
        PUT,
        /** Take the items out. */
        TAKE,
        /** Throw the items into that cell. */
        THROW,
        /** Use the egg on top of that block: what hatches stands on it. */
        HATCH,
        /** Go near what is there and stay: a spawner makes mobs only while a player is within 16 blocks. */
        STAND
    }

    public enum Verdict {
        WORKS, FAILS,
        /** Nobody can tell: it could not be tried, or what it does is something else than was thought. */
        UNSURE
    }

    /** Why something could not be put in: what is there holds all it can. */
    public static final String NO_ROOM = "no_room";

    public record Turn(Act act, Cell cell, Map<String, Integer> items) {}

    protected final WorldView world;
    private Turn turn;
    private Consumer<List<SlotItem>> then;
    private BooleanSupplier until;
    private Runnable next;
    private int left;
    private boolean begun;
    private Verdict verdict;
    private String saw = "";

    protected Proof(WorldView world) {
        this.world = world;
    }

    /** The first thing to do. */
    protected abstract void begin();

    /** Called every tick, also while somebody is on the way to do something. */
    protected void see() {
    }

    protected final void ask(Act act, Cell cell, Map<String, Integer> items, Consumer<List<SlotItem>> after) {
        turn = new Turn(act, cell, items);
        then = after;
    }

    /** Waits for {@code ticks}, or until that is so. */
    protected final void watch(int ticks, BooleanSupplier until, Runnable after) {
        left = ticks;
        this.until = until;
        next = after;
    }

    protected final void end(Verdict verdict, String saw) {
        this.verdict = verdict;
        this.saw = saw;
        turn = null;
        next = null;
    }

    /** What to do now; null while there is nothing to do but watch. */
    public final Turn turn() {
        start();
        return turn;
    }

    private void start() {
        if (begun) return;
        begun = true;
        begin();
    }

    /** What {@link #turn} asks has been done; {@code inside} is what the block holds after it, empty for a switch. */
    public final void done(List<SlotItem> inside) {
        if (turn == null) return;
        turn = null;
        then.accept(inside);
    }

    /** Nobody could do what {@link #turn} asks. */
    public final void failed(String why) {
        if (turn == null) return;
        Turn was = turn;
        turn = null;
        missed(was, why);
    }

    protected void missed(Turn was, String why) {
        String is = world.state(was.cell());
        if (was.act() == Act.USE && is != null && !is.startsWith("minecraft:lever") && !BlockState.name(is).endsWith("_button")) {
            end(Verdict.FAILS, "its switch at " + was.cell().text() + " is not there");
            return;
        }
        String deed = switch (was.act()) {
            case USE -> "use the switch";
            case LOOK -> "look into what is";
            case PUT -> "put anything into what is";
            case TAKE -> "take anything out of what is";
            case THROW -> "throw anything in";
            case HATCH -> "let anything out on what is";
            case STAND -> "stand near what is";
        };
        end(Verdict.UNSURE, "could not " + deed + " at " + was.cell().text() + ": " + why);
    }

    public final void tick() {
        start();
        if (over()) return;
        see();
        if (next == null || turn != null) return;
        if (left-- > 0 && !until.getAsBoolean()) return;
        Runnable now = next;
        next = null;
        now.run();
    }

    public final boolean over() {
        return verdict != null;
    }

    /** Null until it is over. */
    public final Verdict verdict() {
        return verdict;
    }

    /** What was seen, in words. */
    public final String saw() {
        return saw;
    }

    /** How many there are of each item. */
    static Map<String, Integer> count(List<SlotItem> slots) {
        return new TreeMap<>(SlotItem.cost(slots));
    }

    /** {@code minecraft:iron_ingot} as one says it. */
    static String said(String item) {
        String name = item.contains("{") ? item.substring(0, item.indexOf('{')) : item;
        return name.substring(name.indexOf(':') + 1).replace('_', ' ');
    }
}
