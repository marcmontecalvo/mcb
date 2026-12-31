package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * BodyBuild.place's search, without the player: which block to click, on which face, at which
 * point, so that the item puts {@code state} into the target. The order (neighbours in
 * {@link #PLACE_ORDER}, hit points centre first) is the executor's, so the click reach predicts is
 * the click the executor makes.
 */
final class PlaceSearch {
    private static final List<Face> PLACE_ORDER = List.of(Face.DOWN, Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST, Face.UP);
    private static final List<Face> SIDES = List.of(Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST);
    private static final List<Face> HORIZONTAL = List.of(Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST);
    private static final String AIR = "minecraft:air";
    /** ScaffoldingBlockItem walks at most this many cells sideways along a run. */
    private static final int SCAFFOLD_SIDEWAYS = 7;

    /** A block to click and the faces of it to click on. */
    private record Source(Cell cell, List<Face> faces) {}

    /** What a scan of the sources found. */
    private record Scan(Click click, int inReach, int visible, boolean unknown) {}

    /** Does a click on this face of this source, at this point, put the state into the target? */
    @FunctionalInterface
    private interface Accept {
        boolean test(Source source, Face face, Vec hit, boolean sneak);
    }

    private final ReachWorld world;
    private final double reach;

    PlaceSearch(ReachWorld world, double reach) {
        this.world = world;
        this.reach = reach;
    }

    Verdict run(Vec eye, Cell target, String state, Set<Cell> allowed) {
        String occupant = world.state(target);
        if (occupant == null) return Verdict.no("unknown");
        BlockState wanted = BlockState.parse(state);
        if (isDoubleSlab(wanted)) return doubleSlab(eye, target, wanted, occupant, allowed);
        if (!world.blocks().replaceable(occupant)) return Verdict.no("occupied");
        if (BlockState.isAir(state)) return scoop(eye, target);
        // a light is struck as a bucket is poured: on any face toward the cell
        if (world.blocks().liquid(state) || Tend.struck(wanted)) return pour(eye, target, state, occupant, allowed);
        if (world.blocks().item(state) == null) return Verdict.no("unplaceable");
        boolean scaffolding = wanted.name().equals(ItemIds.SCAFFOLDING);
        // BodyBuild punches out a dry, instantly broken occupant (grass, flowers) first: it hides nothing.
        ReachWorld sight = world.blocks().sweptOnPlace(occupant) ? world.with(Map.of(target, AIR)) : world;
        boolean[] unknown = {false};
        List<Source> sources = sources(sight, target, state, allowed, unknown);
        if (takesClicks(sight, target, state) && (allowed.isEmpty() || allowed.contains(target))) sources.add(new Source(target, List.of(Face.values())));
        if (sources.isEmpty()) return Verdict.no(unknown[0] ? "unknown" : "no_support_face");
        switch (Attach.fits(sight, target, state)) {
            case NO -> { return Verdict.no("unplaceable"); }
            case UNKNOWN -> { return Verdict.no("unknown"); }
            case OK -> { }
        }
        // ScaffoldingBlockItem reads the sneak key: only a click that is not sneaking climbs a column.
        // CeilingHangingSignBlock does too: only one that is not sneaking hangs a sign on two chains.
        boolean[] sneaks = scaffolding || ClickRules.freeHanging(wanted) ? new boolean[] {true, false} : new boolean[] {true};
        Scan scan = scan(sight, eye, scaffolding, sources, sneaks, (source, face, hit, sneak) ->
            lands(sight, source, face, sneak, scaffolding, target) && !doubles(sight, source, face, wanted) && joins(sight, source, target, state) && ClickRules.makes(ClickRules.onto(sight.state(source.cell()), state, face), face, hit.y() - target.y(), sneak)
                && ClickRules.looks(state, eye, hit) && DoorHinge.made(sight, target, wanted, hit));
        return outcome(scan, unknown[0]);
    }

    /**
     * A full bucket emptied into the cell: any face toward it will do. It is used sneaking, which pours past a dry
     * stair or slab instead of into it (BucketItem.emptyContents).
     */
    private Verdict pour(Vec eye, Cell target, String state, String occupant, Set<Cell> allowed) {
        boolean[] unknown = {false};
        ReachWorld sight = world.blocks().sweptOnPlace(occupant) ? world.with(Map.of(target, AIR)) : world;
        List<Source> sources = sources(sight, target, state, allowed, unknown);
        if (sources.isEmpty()) return Verdict.no(unknown[0] ? "unknown" : "no_support_face");
        Scan scan = scan(sight, eye, false, sources, new boolean[] {true}, (source, face, hit, sneak) -> true);
        return outcome(scan, unknown[0]);
    }

    /** See {@link ReachCheck#holders}. */
    List<Cell> holders(Cell target, String state) {
        String occupant = world.state(target);
        if (occupant == null || !world.blocks().replaceable(occupant)) return List.of();
        BlockState wanted = BlockState.parse(state);
        boolean scaffolding = wanted.name().equals(ItemIds.SCAFFOLDING);
        ReachWorld sight = world.blocks().sweptOnPlace(occupant) ? world.with(Map.of(target, AIR)) : world;
        List<Source> sources = sources(sight, target, state, Set.of(), new boolean[1]);
        if (takesClicks(sight, target, state)) sources.add(new Source(target, List.of(Face.values())));
        boolean[] sneaks = scaffolding || ClickRules.freeHanging(wanted) ? new boolean[] {true, false} : new boolean[] {true};
        Accept accepts = (source, face, hit, sneak) -> lands(sight, source, face, sneak, scaffolding, target)
            && !doubles(sight, source, face, wanted) && joins(sight, source, target, state) && ClickRules.makes(ClickRules.onto(sight.state(source.cell()), state, face), face, hit.y() - target.y(), sneak);
        return sources.stream().filter(source -> holds(sight, source, scaffolding, sneaks, accepts))
            .map(Source::cell).distinct().toList();
    }

    private static boolean holds(ReachWorld sight, Source source, boolean holding, boolean[] sneaks, Accept accepts) {
        Cell at = source.cell();
        List<Box3> outline = sight.outline(at, holding);
        for (Box3 box : outline) {
            // On a side only how high the click lands matters, so both ends of the block's own face stand for all of it.
            for (double y : new double[] {box.minY() + EDGE, box.maxY() - EDGE}) {
                Vec point = new Vec(at.x() + 0.5, at.y() + y, at.z() + 0.5);
                for (Face face : source.faces()) {
                    // clicks are aimed at the outermost plane: the step of a stair that lies behind it is never hit
                    double own = face.sign() > 0 ? box.max(face.axis()) : box.min(face.axis());
                    if (Math.abs(own - Sight.plane(face, outline)) > EDGE) continue;
                    for (boolean sneak : sneaks) {
                        if (accepts.test(source, face, point, sneak)) return true;
                    }
                }
            }
        }
        return false;
    }

    /** Just inside the end of a face. */
    private static final double EDGE = 0.01;

    /** A source fills 8/9 of its cell. */
    private static final double SURFACE = 8 / 9.0;

    /**
     * An empty bucket filled from the source in the cell: it takes the first source its ray meets, so the surface is
     * looked down on from above, where no other source of the pool comes first.
     */
    private Verdict scoop(Vec eye, Cell target) {
        if (!world.blocks().liquid(world.state(target))) return Verdict.no("unplaceable");
        double top = target.y() + SURFACE;
        boolean inReach = false, unknown = false;
        for (double[] o : Sight.HIT_OFFSETS) {
            Vec point = new Vec(target.x() + 0.5 + o[0], top, target.z() + 0.5 + o[1]);
            if (eye.distance(point) > reach) continue;
            inReach = true;
            if (eye.y() <= top) continue;
            Sight.Clip clip = Sight.clip(world, false, eye, point);
            unknown |= clip.unknown();
            if (clip.hit() == null && !clip.unknown()) return Verdict.placed(new Click(target, Face.UP, point, false));
        }
        return Verdict.no(unknown ? "unknown" : inReach ? "no_line_of_sight" : "out_of_reach");
    }

    private static Verdict outcome(Scan scan, boolean sourceUnknown) {
        if (scan.click() != null) return Verdict.placed(scan.click());
        // a ray that had to cross an unloaded cell might have been the one that works: say so rather than refuse
        if (scan.unknown() || sourceUnknown) return Verdict.no("unknown");
        if (scan.visible() > 0) return Verdict.no("state_unreachable");
        return Verdict.no(scan.inReach() == 0 ? "out_of_reach" : "no_line_of_sight");
    }

    /**
     * BlockPlaceContext: a click on a block that can be replaced (one layer of snow, a vine) puts the new block into
     * its cell, whatever face of it is clicked. Not one of its own kind, which the item grows instead.
     */
    private boolean takesClicks(ReachWorld sight, Cell target, String state) {
        String there = sight.state(target);
        return !sight.outline(target, false).isEmpty() && !BlockState.name(there).equals(BlockState.name(state));
    }

    /**
     * A neighbour is clickable when it is not replaceable and has collision; scaffolding has none
     * from the side yet is clicked like any block, and so have a sign, redstone dust, and a plant that {@code state} goes on from.
     * For scaffolding the column below and the runs beside the cell are sources too (a body on a tower
     * sees only their top or side).
     */
    private List<Source> sources(ReachWorld sight, Cell target, String state, Set<Cell> allowed, boolean[] unknown) {
        boolean scaffolding = isScaffolding(state);
        var out = new ArrayList<Source>();
        for (Face d : PLACE_ORDER) {
            Cell n = d.step(target);
            if (!allowed.isEmpty() && !allowed.contains(n)) continue;
            String s = sight.state(n);
            if (s == null) { unknown[0] = true; continue; }
            if (world.blocks().replaceable(s)) continue;
            if (sight.shapes().collision(s).isEmpty() && !isScaffolding(s) && !ClickRules.ghostHolds(s) && !Tend.column(state, s)) continue;
            out.add(new Source(n, List.of(d.opposite())));
        }
        if (!scaffolding) return out;
        // A column of scaffolding is extended by clicking its side: the top is above a body beside a tall column
        for (Cell c = target.offset(0, -1, 0); isScaffolding(sight.state(c)); c = c.offset(0, -1, 0)) out.add(new Source(c, SIDES));
        // A bridge: the top of a run beside the cell, clicked with the heading toward the cell, puts the block past the run
        for (Face d : HORIZONTAL) {
            int run = 0;
            while (run < SCAFFOLD_SIDEWAYS && isScaffolding(sight.state(offset(target, d, run + 1)))) run++;
            for (int k = 1; k <= run; k++) out.add(new Source(offset(target, d, k), List.of(Face.UP)));
            // the side toward the cell of any block of the run, sneaking: from the middle of a tower a body clicks on the block round its own head
            for (int k = 2; k <= run; k++) out.add(new Source(offset(target, d, k), List.of(d.opposite())));
        }
        return out;
    }

    private static Cell offset(Cell c, Face d, int k) {
        return c.offset(d.dx * k, d.dy * k, d.dz * k);
    }

    private static boolean isScaffolding(String state) {
        return state != null && BlockState.name(state).equals(ItemIds.SCAFFOLDING);
    }

    /** BodyBuild.hits and the item test: the first click, in executor order, that {@code accepts}. */
    private Scan scan(ReachWorld sight, Vec eye, boolean holding, List<Source> sources, boolean[] sneaks, Accept accepts) {
        int inReach = 0, visible = 0;
        boolean unknown = false;
        for (Source source : sources) {
            var outline = sight.outline(source.cell(), holding);
            for (Face face : source.faces()) {
                for (Vec point : Sight.facePoints(source.cell(), face, outline)) {
                    if (eye.distance(point) > reach) continue;
                    inReach++;
                    Sight.Clip clip = Sight.clip(sight, holding, eye, Sight.beyond(eye, point));
                    unknown |= clip.unknown();
                    Sight.Hit hit = clip.hit();
                    if (hit == null || !hit.cell().equals(source.cell())) continue;
                    // ScaffoldingBlockItem: from inside of a block of scaffolding a click goes out the way the player looks, which is the far side
                    if (hit.face() != (holding && hit.inside() ? face.opposite() : face)) continue;
                    if (eye.distance(hit.point()) > reach) continue;
                    visible++;
                    for (boolean sneak : sneaks) {
                        if (accepts.test(source, face, hit.point(), sneak)) {
                            return new Scan(new Click(source.cell(), face, hit.point(), sneak), inReach, visible, unknown);
                        }
                    }
                }
            }
        }
        return new Scan(null, inReach, visible, unknown);
    }

    /**
     * Which cell the item fills for this click: the one beside the clicked face. The scaffolding
     * item moves it: a click on scaffolding goes to the first free cell along the clicked face
     * when sneaking, and when not, up the column (a side click) or along the run in the heading's
     * direction (a top click). The cardinal yaws make every heading, so any of them counts.
     */
    /**
     * Whether a click there makes one double chest with the half that stands (ChestBlock.getStateForPlacement): on that half
     * while sneaking, or without on a block that does not answer to a click itself.
     */
    private static boolean joins(ReachWorld sight, Source source, Cell target, String state) {
        Cell half = BoxSlots.partnerCell(target, state).orElse(null);
        String there = half == null ? null : sight.state(half);
        if (there == null || source.cell().equals(half)) return true;
        BlockState wanted = BlockState.parse(state), stands = BlockState.parse(there);
        boolean waits = stands.name().equals(wanted.name()) && "single".equals(stands.property("type"))
            && java.util.Objects.equals(stands.property("facing"), wanted.property("facing"));
        return !waits || !ClickRules.answers(sight.state(source.cell()));
    }

    /** SlabBlock.canBeReplaced: a slab clicked on the open side of one of its own kind goes into that one, not beside it. */
    private static boolean doubles(ReachWorld sight, Source source, Face face, BlockState wanted) {
        if (!wanted.name().endsWith("_slab")) return false;
        BlockState clicked = BlockState.parse(sight.state(source.cell()));
        return clicked.name().equals(wanted.name())
            && ("bottom".equals(clicked.property("type")) && face == Face.UP || "top".equals(clicked.property("type")) && face == Face.DOWN);
    }

    private boolean lands(ReachWorld sight, Source source, Face face, boolean sneak, boolean scaffolding, Cell target) {
        boolean onScaffold = isScaffolding(sight.state(source.cell()));
        Cell start = scaffolding && onScaffold || source.cell().equals(target) ? source.cell() : face.step(source.cell());
        if (!scaffolding || !isScaffolding(sight.state(start))) return start.equals(target);
        if (sneak) return walk(sight, start, face, target);
        if (face != Face.UP) return walk(sight, start, Face.UP, target);
        for (Face heading : HORIZONTAL) if (walk(sight, start, heading, target)) return true;
        return false;
    }

    /** ScaffoldingBlockItem.updatePlacementContext: from a scaffolding block along {@code dir} to the first cell that is not one. */
    private boolean walk(ReachWorld sight, Cell from, Face dir, Cell target) {
        int sideways = 0;
        Cell at = dir.step(from);
        for (int steps = 0; sideways < SCAFFOLD_SIDEWAYS && steps < 512; steps++) {
            String s = sight.state(at);
            if (s == null) return false;
            if (!isScaffolding(s)) return world.blocks().replaceable(s) && at.equals(target);
            if (dir.horizontal()) sideways++;
            at = dir.step(at);
        }
        return false;
    }

    // ---- double slab

    private static boolean isDoubleSlab(BlockState wanted) {
        return wanted.name().endsWith("_slab") && "double".equals(wanted.property("type"));
    }

    /**
     * A double slab is two uses: a half slab (bottom if it can go in, else top), then a second
     * slab clicked onto the open half of the first: its own {@code canBeReplaced}. Only a click on
     * the half's flat face counts (its top for a bottom half), as BodyBuild's single source says.
     */
    private Verdict doubleSlab(Vec eye, Cell target, BlockState wanted, String occupant, Set<Cell> allowed) {
        BlockState there = BlockState.parse(occupant);
        if (there.name().equals(wanted.name())) {
            String type = there.property("type");
            if (type == null || type.equals("double")) return Verdict.no("occupied");
            return secondUse(eye, target, wanted, type);
        }
        if (!world.blocks().replaceable(occupant)) return Verdict.no("occupied");
        Verdict first = null;
        for (String type : List.of("bottom", "top")) {
            Verdict half = run(eye, target, wanted.with("type", type).toString(), allowed);
            if (!half.ok()) {
                if (first == null) first = half;
                continue;
            }
            Verdict second = secondUse(eye, target, wanted, type);
            return second.ok() ? half : second;
        }
        return first;
    }

    private Verdict secondUse(Vec eye, Cell target, BlockState wanted, String type) {
        // the half is not in the world yet when this is a prediction
        ReachWorld sight = world.with(Map.of(target, wanted.with("type", type).toString()));
        Face flat = type.equals("bottom") ? Face.UP : Face.DOWN;
        Scan scan = scan(sight, eye, false, List.of(new Source(target, List.of(flat))), new boolean[] {true}, (s, f, h, k) -> true);
        return outcome(scan, false);
    }
}
