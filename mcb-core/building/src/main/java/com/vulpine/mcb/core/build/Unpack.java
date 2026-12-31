package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.item.BoxedItems;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.FreeSpot;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Sets down the full shulker boxes a body carries beside the site, one after the other: from then on they are chests of
 * the crew, whose contents are known without a look, as a player reads them off the box. A box the template itself has a
 * place for stays in the bag. Every box gets a way round it, so the crew can be at all of them at once. DONE when none
 * is left; FAILED {@code no_free_spot} when {@link #TRIES} spots for one box did not work.
 */
final class Unpack implements Task {
    /** Blocks between the site and the boxes: a body steps back from a wall, and scaffolds stand close to it. */
    private static final int BESIDE = 3;
    /** How far along and away from the site a spot is looked for. */
    private static final int FAR = 24;
    /** How far above or below the ground of the site. */
    private static final int LEVELS = 3;
    private static final int TRIES = 8;
    /** How far from where it stands a body up in the building looks for a spot, and how far when there is none: a floor laid with slabs has none for long stretches. */
    private static final int ROUND = 12, ACROSS = 48;
    private static final long CLAIM_TTL = 20;

    private final Crew crew;
    private final Body body;
    private final Set<Cell> failed = new TreeSet<>();
    /** Spots that did not work since the last box went down: of 24 boxes the ones that stand hide the ground behind them again and again. */
    private int misses;
    private Status status = Status.RUNNING;
    private String reason = "";
    private String key;
    private Cell spot;
    private boolean there;
    private Action action;

    Unpack(Crew crew, Body body) {
        this.crew = crew;
        this.body = body;
    }

    /** The full boxes in the bag that the template has no place for. */
    static List<String> boxes(Crew crew, Body body) {
        return body.inventory().stacks().stream().filter(s -> s.item().endsWith("shulker_box") && BoxedItems.filled(s))
            .map(Inventory.Stack::key).filter(k -> !crew.board.template().exactItems().contains(k)).toList();
    }

    @Override
    public Status tick(long tick) {
        while (status == Status.RUNNING) {
            if (spot == null) {
                List<String> next = boxes(crew, body);
                if (next.isEmpty()) {
                    status = Status.DONE;
                    break;
                }
                key = next.getFirst();
                Optional<Cell> found = misses < TRIES ? choose(tick) : Optional.empty();
                if (found.isEmpty()) {
                    status = Status.FAILED;
                    reason = "no_free_spot";
                    break;
                }
                spot = found.get();
                there = false;
            }
            if (!crew.claims().claim(ClaimKey.station(spot), body.id(), tick, CLAIM_TTL)) {
                spot = null;
                continue;
            }
            String state = com.vulpine.mcb.core.item.ItemKey.id(key) + "[facing=up]";
            if (action == null) {
                // up in the site it is one of the job's temporary blocks: the plan builds round it, and the clean-up takes it down
                if (there && crew.haul.up(tick)) crew.board.expectScaffold(spot, state, body.id(), tick);
                action = there ? body.placeBlock(spot, state, key)
                    : body.goTo(Goal.reachToPlace(spot, state), crew.walkRules(tick).withPurpose(WalkPurpose.STATION));
            }
            if (action.status() == Action.Status.RUNNING) break;
            Action done = action;
            action = null;
            if (done.status() == Action.Status.DONE) {
                if (there) {
                    misses = 0;
                    crew.ledger().addContainer(spot);
                    crew.ledger().observe(spot, BoxedItems.in(key), tick, body.id());
                    release();
                    break; // the world and the bag show it from the next tick on
                }
                there = true;
            } else if (done.reason().equals("busy") || Action.hindered(done.reason())) {
                break; // it says nothing of the spot
            } else {
                failed.add(spot);
                misses++;
                release();
            }
        }
        return status;
    }

    /** The free spot nearest the body, on a grid that leaves a way round each box, beside the site. */
    private Optional<Cell> choose(long tick) {
        if (crew.haul.up(tick)) return upHere(tick, ROUND).or(() -> upHere(tick, ACROSS));
        Site site = Site.of(crew.board.template(), crew.options.margin() + BESIDE);
        Cell feet = body.pose().cell();
        int cx = Math.clamp(feet.x(), site.x0() - BESIDE, site.x1() + BESIDE), cz = Math.clamp(feet.z(), site.z0() - BESIDE, site.z1() + BESIDE);
        ReachWorld world = crew.reach().world();
        Set<Cell> bodies = new HashSet<>();
        crew.members().values().forEach(m -> bodies.addAll(Crew.bodyCells(m.pose())));
        // the site's ground is the lowest layer of the drawing, which for a hall in the ground is the floor of the hole
        // (a body that has dug itself in goes by the boxes that stand)
        int stands = crew.ledger().containerCells().stream().filter(c -> !site.contains(c)).mapToInt(Cell::y).max().orElse(feet.y());
        int high = Math.max(site.groundY() + 1, Math.max(feet.y(), stands)) + LEVELS;
        Cell best = null;
        Comparator<Cell> nearer = Comparator.<Cell>comparingLong(c -> {
            long dx = c.x() - cx, dz = c.z() - cz;
            return dx * dx + dz * dz;
        }).thenComparing(Comparator.naturalOrder());
        for (int x = even(cx - FAR); x <= cx + FAR; x += 2) {
            for (int z = even(cz - FAR); z <= cz + FAR; z += 2) {
                for (int y = high; y > site.groundY() - LEVELS; y--) {
                    Cell c = new Cell(x, y, z);
                    if (site.contains(c) || best != null && nearer.compare(best, c) < 0) break;
                    if (failed.contains(c) || bodies.contains(c) || crew.guarded().contains(c) || crew.claims().heldByOther(ClaimKey.station(c), body.id(), tick)
                        || !FreeSpot.free(world, c) || crew.ownedByOther(c)) continue;
                    best = c;
                    break;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * The free spot nearest the body on the floor it is on: where the drawing has air, with a finished block under it, and
     * all four sides of it open to walk, so that it shuts no passage and everybody gets at it.
     */
    private Optional<Cell> upHere(long tick, int round) {
        Cell feet = body.pose().cell();
        ReachWorld world = crew.reach().world();
        Set<Cell> bodies = new HashSet<>();
        crew.members().values().forEach(m -> bodies.addAll(Crew.bodyCells(m.pose())));
        Set<Cell> boxes = crew.ledger().containerCells();
        Cell best = null;
        for (int y = feet.y() - 1; y <= feet.y() + 1; y++) {
            for (int x = feet.x() - round; x <= feet.x() + round; x++) {
                for (int z = feet.z() - round; z <= feet.z() + round; z++) {
                    Cell c = new Cell(x, y, z);
                    long far = feet.distanceSquared(c);
                    if (best != null && (far > feet.distanceSquared(best) || far == feet.distanceSquared(best) && best.compareTo(c) < 0)) continue;
                    if (failed.contains(c) || bodies.contains(c) || c.equals(feet) || !stays(c) || !stays(c.offset(0, 1, 0)) || !FreeSpot.free(world, c)) continue;
                    if (crew.claims().heldByOther(ClaimKey.station(c), body.id(), tick) || crew.ownedByOther(c)) continue;
                    if (crew.board.verdict(c.offset(0, -1, 0)) != Verdict.OK || !openRound(world, c)) continue;
                    if (boxes.stream().anyMatch(b -> Math.abs(b.y() - c.y()) <= 1 && Math.abs(b.x() - c.x()) <= 1 && Math.abs(b.z() - c.z()) <= 1)) continue;
                    best = c;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /** Nothing of the drawing goes there. */
    private boolean stays(Cell c) {
        return !crew.reserved().contains(c) && crew.board.watch().contains(c);
    }

    private boolean openRound(ReachWorld world, Cell c) {
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Cell side = c.offset(d[0], 0, d[1]);
            // on a floor half laid the box stands on a finished block, and whoever comes to it a step lower
            if (!stays(side) || !stays(side.offset(0, 1, 0)) || !world.standable(side) && !world.standable(side.offset(0, -1, 0))) return false;
        }
        return true;
    }

    private static int even(int n) {
        return n - Math.floorMod(n, 2);
    }

    private void release() {
        if (spot != null) crew.claims().release(ClaimKey.station(spot), body.id());
        spot = null;
    }

    @Override
    public String reason() {
        return reason;
    }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        if (action != null && action.status() == Action.Status.RUNNING) body.cancel();
        release();
        status = Status.FAILED;
        reason = "cancelled";
    }
}
