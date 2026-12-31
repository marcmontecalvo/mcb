package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.order.FillCell;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;

/**
 * One piece of ready work in the job's pool: what to do to which cell. Workers claim tasks and rank
 * them for themselves (distance, zone, items in hand); {@code baseRank} is the job-wide order of
 * build_plan.next_actions (its sort without the body-distance terms), so every worker agrees on
 * what comes first when nothing else separates two tasks.
 *
 * @param state     the state to place (PLACE), the item block (SCAFFOLD), what stands there now for a use that tends it ({@link #tend}), null otherwise
 * @param item      the item to hold: placed item, resolved Use tool or plant, scaffold item; null for an empty hand
 * @param cost      everything the cell uses up (the plant of a pot included); empty for BREAK and empty-hand USE
 * @param reachOnly Python's layer rule: allowed only to a worker that reaches the cell from where it
 *                  stands, with nothing pending below it in its column
 * @param permanent a SCAFFOLD that stays (dirt filling water under a block), never taken back in cleanup
 * @param slots     what goes into the slots of the container in the cell (FILL); empty when a body is only to look
 * @param sign      for a FILL of a sign, the side to write; null otherwise
 * @param fixture   for a FILL that hangs or stands something in the cell, all that is to be there after it; null otherwise
 */
public record BuildTask(Kind kind, Cell cell, String state, String item, Map<String, Integer> cost, Zone zone,
                        boolean reachOnly, int baseRank, boolean structure, boolean detail, boolean door,
                        boolean permanent, List<SlotItem> slots, Writing sign, Fixture fixture) {
    public enum Kind { BREAK, PLACE, USE, SCAFFOLD, FILL }

    /** One side of a sign to write so that the sign gets nearer to {@code text}; a null text: only read it. */
    public record Writing(boolean front, SignText text) {}

    /** Any task but a FILL. */
    public BuildTask(Kind kind, Cell cell, String state, String item, Map<String, Integer> cost, Zone zone,
                     boolean reachOnly, int baseRank, boolean structure, boolean detail, boolean door, boolean permanent) {
        this(kind, cell, state, item, cost, zone, reachOnly, baseRank, structure, detail, door, permanent, List.of(), null, null);
    }

    /** Items go into the container in the cell, words onto the sign, or a frame or stand into it: a detail, done when the structure stands. */
    public static BuildTask fill(FillCell f, int baseRank) {
        return new BuildTask(Kind.FILL, f.cell(), null, null, f.cost(), f.zone(), false, baseRank, false, true, false, false, f.slots(), f.sign(),
            f.fixture());
    }

    /** The empty bucket: what a pour leaves in hand, and what fetches the next one from a source. */
    public static final String BUCKET = "minecraft:bucket";

    public BuildTask {
        cost = Map.copyOf(cost);
        slots = List.copyOf(slots);
    }

    /** Something is used on a block that stands, to stack, light or grow it, or a light is struck; it may take many. */
    public boolean tend() {
        return kind == Kind.USE && state != null;
    }

    /** A light is struck in an open cell. */
    public boolean strikes() {
        return tend() && BlockState.isAir(state);
    }

    /** A bucket is used: a full one is poured into the cell, an empty one is filled from it. */
    public boolean bucket() {
        return kind == Kind.USE && item != null && item.endsWith("bucket");
    }

    /** With a shovel or a hoe, on ground to be a path or a field. */
    public boolean tills() {
        return kind == Kind.USE && item != null && (item.endsWith("shovel") || item.endsWith("hoe"));
    }

    /** An empty bucket is filled from the source in the cell. */
    public boolean scoop() {
        return kind == Kind.USE && BUCKET.equals(item);
    }

    /** What a bucket leaves in an open cell: the source poured, or air where one was taken. */
    String leaves() {
        return scoop() ? BlockState.AIR : item.substring(0, item.length() - "_bucket".length()) + "[level=0]";
    }
}
