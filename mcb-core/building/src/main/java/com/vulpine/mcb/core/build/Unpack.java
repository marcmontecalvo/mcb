package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkPurpose;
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
 * is left; FAILED {@code no_free_spot} when {@link #TRIES} spots did not work.
 */
final class Unpack implements Task {
    /** Blocks between the site and the boxes: a body steps back from a wall, and scaffolds stand close to it. */
    private static final int BESIDE = 3;
    /** How far along and away from the site a spot is looked for. */
    private static final int FAR = 24;
    /** How far above or below the ground of the site. */
    private static final int LEVELS = 3;
    private static final int TRIES = 8;
    private static final long CLAIM_TTL = 20;

    private final Crew crew;
    private final Body body;
    private final Set<Cell> failed = new TreeSet<>();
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
                Optional<Cell> found = failed.size() < TRIES ? choose(tick) : Optional.empty();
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
                action = there ? body.placeBlock(spot, state, key)
                    : body.goTo(Goal.reachToPlace(spot, state), crew.walkRules(tick).withPurpose(WalkPurpose.STATION));
            }
            if (action.status() == Action.Status.RUNNING) break;
            Action done = action;
            action = null;
            if (done.status() == Action.Status.DONE) {
                if (there) {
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
                release();
            }
        }
        return status;
    }

    /** The free spot nearest the body, on a grid that leaves a way round each box, beside the site. */
    private Optional<Cell> choose(long tick) {
        Site site = Site.of(crew.board.template(), crew.options.margin() + BESIDE);
        Cell feet = body.pose().cell();
        int cx = Math.clamp(feet.x(), site.x0() - BESIDE, site.x1() + BESIDE), cz = Math.clamp(feet.z(), site.z0() - BESIDE, site.z1() + BESIDE);
        ReachWorld world = crew.reach().world();
        Set<Cell> bodies = new HashSet<>();
        crew.members().values().forEach(m -> bodies.addAll(Crew.bodyCells(m.pose())));
        Cell best = null;
        Comparator<Cell> nearer = Comparator.<Cell>comparingLong(c -> {
            long dx = c.x() - cx, dz = c.z() - cz;
            return dx * dx + dz * dz;
        }).thenComparing(Comparator.naturalOrder());
        for (int x = even(cx - FAR); x <= cx + FAR; x += 2) {
            for (int z = even(cz - FAR); z <= cz + FAR; z += 2) {
                for (int y = site.groundY() + 1 + LEVELS; y > site.groundY() - LEVELS; y--) {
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
