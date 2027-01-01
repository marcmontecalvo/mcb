package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** BodyBuild.place's search: which click, and why not. */
class ReachCheckPlaceTest {
    private static final Cell STAND = new Cell(0, 64, 0);
    private static final Vec EYE = ReachCheck.eyeAt(STAND);
    /** The cell one step ahead of the body, on the floor. */
    private static final Cell AHEAD = new Cell(0, 64, 2);
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
    private static final String SLAB_BOTTOM = "minecraft:oak_slab[type=bottom,waterlogged=false]";
    private static final String SLAB_TOP = "minecraft:oak_slab[type=top,waterlogged=false]";
    private static final String GRASS = "minecraft:short_grass";

    private static MemoryWorld flat() {
        return new MemoryWorld().fill(new Box(new Cell(-8, 63, -8), new Cell(8, 63, 8)), "minecraft:stone");
    }

    private static Verdict place(MemoryWorld w, Vec eye, Cell target, String state) {
        return new ReachCheck(ReachFixtures.world(w)).placeFrom(eye, target, state, Set.of());
    }

    private static Verdict place(MemoryWorld w, Cell target, String state) {
        return place(w, EYE, target, state);
    }

    private static List<Cell> holders(MemoryWorld w, Cell target, String state) {
        return new ReachCheck(ReachFixtures.world(w)).holders(target, state);
    }

    @Test
    void onlyABlockWhoseClickMakesTheStateHoldsIt() {
        Cell east = new Cell(5, 70, 4);
        Cell above = new Cell(4, 71, 4);
        Cell at = new Cell(4, 70, 4);
        var w = flat().set(above, "minecraft:stone");
        String hopper = "minecraft:hopper[enabled=true,facing=east]";
        assertEquals(List.of(above), holders(w, at, "minecraft:stone"));
        assertEquals(List.of(), holders(w, at, hopper));
        assertEquals(List.of(east), holders(w.set(east, "minecraft:stone"), at, hopper));
    }

    /** A light that stands up, in a ceiling with a gap over it: a scaffold held out in that gap has an underside to put it against (live tower, January 1). */
    @Test
    void aLightStandsUpUnderAScaffold() {
        Cell at = new Cell(4, 68, 4), over = at.offset(0, 1, 0);
        var w = flat().set(over, "minecraft:scaffolding[bottom=true,distance=2,waterlogged=false]");
        for (int x = 3; x <= 5; x++) for (int z = 3; z <= 5; z++) if (x != 4 || z != 4) w.set(new Cell(x, 68, z), "minecraft:ochre_froglight[axis=y]");
        String light = "minecraft:ochre_froglight[axis=y]";
        assertEquals(List.of(over), holders(w, at, light));
        assertTrue(place(w, new Vec(4.5, 65.62, 4.5), at, light).ok());
    }

    /** Two lamps tip to tip in a stairwell, 69 pairs on the tower: the second has no block behind it, but on the tip of a rod the game turns it round. */
    @Test
    void anEndRodGoesOntoTheTipOfAnother() {
        Cell at = new Cell(4, 70, 4), beside = new Cell(3, 70, 4);
        String west = "minecraft:end_rod[facing=west]", east = "minecraft:end_rod[facing=east]";
        assertEquals(List.of(beside), holders(flat().set(beside, east), at, west));
        assertEquals(List.of(), holders(flat().set(beside, east), at, east));
        assertEquals(List.of(beside), holders(flat().set(beside, "minecraft:stone"), at, east));
        assertTrue(place(flat().set(new Cell(0, 65, 2), "minecraft:end_rod[facing=south]"), new Vec(1.5, 65.62, 3.5), new Cell(0, 65, 3), "minecraft:end_rod[facing=north]").ok());
    }

    @Test
    void aTopSlabHoldsOnlyATopSlabBesideIt() {
        Cell at = new Cell(4, 70, 4);
        Cell beside = new Cell(3, 70, 4);
        var w = flat().set(beside, SLAB_TOP);
        assertEquals(List.of(), holders(w, at, SLAB_BOTTOM));
        assertEquals(List.of(beside), holders(w, at, SLAB_TOP));
    }

    @Test
    void grassIsPunchedOutAndNothingHoldsABlockWhereOneIs() {
        assertEquals(List.of(new Cell(0, 63, 2)), holders(flat().set(AHEAD, GRASS), AHEAD, "minecraft:stone"));
        assertEquals(List.of(), holders(flat(), new Cell(0, 63, 2), "minecraft:stone"));
        assertEquals(List.of(), holders(flat(), new Cell(0, 70, 2), "minecraft:stone"));
    }

    /** The ray goes exactly through the edge of the block beside the cell, where the game stops it (run 20261223T170227839374Z). */
    @Test
    void aRayAlongTheEdgeOfABlockIsNotSight() {
        String planks = "minecraft:oak_planks";
        var w = new MemoryWorld().fill(new Box(new Cell(-9, 66, 57), new Cell(-3, 72, 63)), "minecraft:air")
            .set(new Cell(-6, 66, 60), planks).set(new Cell(-6, 68, 60), planks)
            .set(new Cell(-6, 68, 59), planks).set(new Cell(-7, 67, 60), planks).set(new Cell(-5, 67, 60), planks).set(new Cell(-5, 68, 60), planks);
        for (int y : new int[] {68, 69}) {
            assertEquals("no_line_of_sight", place(w, new Vec(-4.5, y + 1.62, 59.5), new Cell(-6, 67, 60), "minecraft:oak_log[axis=y]").reason());
        }
    }

    @Test
    void placesOnTheFloorWithTheFloorClickedSneaking() {
        var verdict = place(flat(), AHEAD, "minecraft:stone");
        assertTrue(verdict.ok(), verdict.reason());
        var click = verdict.click();
        assertEquals(new Cell(0, 63, 2), click.source());
        assertEquals(Face.UP, click.face());
        assertTrue(click.sneak(), "every place but a scaffolding click is sneaked");
        assertEquals(64.0, click.hit().y(), 1e-9);
        assertEquals(click.hit(), verdict.hit());
    }

    /** A bucket has no block to place: any face toward the cell will do for pouring into it. */
    @Test
    void aBucketIsPouredAgainstAnythingBesideTheCell() {
        for (String left : List.of("minecraft:water[level=0]", "minecraft:lava[level=0]")) {
            var verdict = place(flat(), AHEAD, left);
            assertTrue(verdict.ok(), left + ": " + verdict.reason());
            assertEquals(new Cell(0, 63, 2), verdict.click().source());
            assertTrue(place(flat().set(AHEAD, GRASS), AHEAD, left).ok(), "grass is punched out first");
            assertEquals("no_support_face", place(flat(), new Cell(0, 66, 2), left).reason());
        }
    }

    /** Used sneaking, water goes past a dry stair and not into it. */
    @Test
    void waterIsPouredAgainstADryStair() {
        String stair = "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]";
        var verdict = place(flat().set(new Cell(0, 64, 2), stair), new Cell(0, 65, 2), "minecraft:water[level=0]");
        assertTrue(verdict.ok(), verdict.reason());
        assertTrue(verdict.click().sneak());
    }

    /** An empty bucket takes the first source it is pointed at: the middle of a deep pool is reached by its surface. */
    @Test
    void aSourceIsScoopedByItsSurface() {
        String water = "minecraft:water[level=0]", air = "minecraft:air";
        Cell middle = new Cell(0, 63, 2);
        var pool = flat().fill(new Box(new Cell(-2, 60, 1), new Cell(2, 63, 4)), water);
        var verdict = place(pool, middle, air);
        assertTrue(verdict.ok(), verdict.reason());
        assertEquals(middle, verdict.click().source());
        assertEquals("no_line_of_sight", place(pool, new Vec(0.5, 63.5, 0.5), middle, air).reason());
        assertEquals("out_of_reach", place(pool, new Cell(0, 60, 4), air).reason());
        pool.fill(new Box(new Cell(-2, 64, 1), new Cell(2, 64, 3)), "minecraft:glass");
        assertEquals("no_line_of_sight", place(pool, middle, air).reason());
        assertEquals("unplaceable", place(flat(), AHEAD, air).reason());
    }

    /** With no floor under the cell and nothing above it, any one wall beside it will do: it is clicked on its face to the cell. */
    @Test
    void aBlockCanBePlacedAgainstAnyWallBesideTheCell() {
        Cell target = new Cell(5, 66, 5);
        for (Face d : Face.values()) {
            if (d.dy != 0) continue;
            Cell wall = d.step(target);
            // The body stands on the far side of the cell, so the ray to the wall's face crosses the empty cell.
            Cell stand = new Cell(target.x() - 2 * d.dx, 66, target.z() - 2 * d.dz);
            var verdict = place(flat().set(wall, "minecraft:stone"), ReachCheck.eyeAt(stand), target, "minecraft:stone");
            assertTrue(verdict.ok(), d + ": " + verdict.reason());
            assertEquals(wall, verdict.click().source(), d.toString());
            assertEquals(d.opposite(), verdict.click().face(), d.toString());
        }
    }

    @Test
    void theFirstSourceInExecutorOrderWins() {
        // DOWN comes before NORTH: with a block beside it as well, the floor is still clicked
        var verdict = place(flat().set(new Cell(0, 64, 3), "minecraft:stone"), AHEAD, "minecraft:stone");
        assertEquals(Face.UP, verdict.click().face());
    }

    @Test
    void aSolidTargetIsOccupied() {
        assertEquals("occupied", place(flat().set(AHEAD, "minecraft:stone"), AHEAD, "minecraft:stone").reason());
        assertEquals("occupied", place(flat().set(AHEAD, "minecraft:poppy"), AHEAD, "minecraft:stone").reason(),
            "a flower is replaceable in vanilla only through #replaceable: poppy is not in it");
    }

    /** One layer of snow hides the floor under it; vanilla puts the block where the snow is when the snow is clicked. */
    @Test
    void aLayerOfSnowIsClickedItself() {
        var verdict = place(flat().set(AHEAD, "minecraft:snow[layers=1]"), AHEAD, "minecraft:stone");
        assertTrue(verdict.ok(), verdict.reason());
        assertEquals(AHEAD, verdict.click().source());
        assertEquals(Face.UP, verdict.click().face());
        assertEquals(64.125, verdict.click().hit().y(), 1e-9);
        assertTrue(place(flat().set(AHEAD, "minecraft:snow[layers=1]"), AHEAD, SLAB_BOTTOM).ok(), "its top makes a bottom slab");
        assertEquals("occupied", place(flat().set(AHEAD, "minecraft:snow[layers=2]"), AHEAD, "minecraft:stone").reason());
        // more snow on snow is another layer, not the one layer asked for
        assertFalse(place(flat().set(AHEAD, "minecraft:snow[layers=1]"), AHEAD, "minecraft:snow[layers=1]").ok());
    }

    /** A vine in the open has no neighbour to click and is one itself. */
    @Test
    void aReplaceableBlockNeedsNoNeighbour() {
        var floating = new Cell(0, 66, 2);
        var vine = flat().set(floating, "minecraft:vine[east=false,north=true,south=false,up=false,west=false]");
        assertEquals(floating, place(vine, floating, "minecraft:stone").click().source());
    }

    @Test
    void aBlockWithoutAnItemIsUnplaceable() {
        assertEquals("unplaceable", place(flat(), AHEAD, "minecraft:end_gateway").reason());
        assertEquals("unplaceable", place(flat(), AHEAD, "minecraft:not_a_block").reason());
    }

    @Test
    void noNeighbourAtAllIsNoSupportFace() {
        var floating = new Cell(0, 70, 2);
        assertEquals("no_support_face", place(flat(), new Vec(0.5, 71.62, 0.5), floating, "minecraft:stone").reason());
    }

    @Test
    void anUnloadedNeighbourIsUnknownWhenNothingElseWorks() {
        var floating = new Cell(0, 70, 2);
        var w = flat().unload(floating.offset(0, -1, 0));
        assertEquals("unknown", place(w, new Vec(0.5, 71.62, 0.5), floating, "minecraft:stone").reason());
    }

    @Test
    void aSourceAwayFromTheBodyIsOutOfReach() {
        var far = new Cell(0, 64, 12);
        var w = new MemoryWorld().fill(new Box(new Cell(-8, 63, -8), new Cell(8, 63, 14)), "minecraft:stone");
        assertEquals("out_of_reach", place(w, far, "minecraft:stone").reason());
    }

    @Test
    void aSourceInReachButBehindAWallIsNoLineOfSight() {
        var w = flat().fill(new Box(new Cell(-3, 64, 1), new Cell(3, 66, 1)), "minecraft:stone");
        assertEquals("no_line_of_sight", place(w, AHEAD, "minecraft:stone").reason());
    }

    @Test
    void anEyeBehindTheFaceSeesNoPointOfIt() {
        // the eye below the floor's top plane: the ray enters the floor by another face first
        var w = new MemoryWorld().fill(new Box(new Cell(-8, 60, -8), new Cell(8, 63, 8)), "minecraft:stone");
        var inside = new Vec(0.5, 62.2, 0.5);
        var verdict = place(w, new Cell(0, 64, 1), "minecraft:stone", inside);
        assertFalse(verdict.ok());
    }

    private static Verdict place(MemoryWorld w, Cell target, String state, Vec eye) {
        return place(w, eye, target, state);
    }

    @Test
    void sweptGrassInTheTargetHidesNothing() {
        // run 20261102T215645669803Z: every floor cell on grass read as invisible; a player punches it out first
        var w = flat().set(AHEAD, GRASS);
        var verdict = place(w, AHEAD, "minecraft:stone");
        assertTrue(verdict.ok(), verdict.reason());
        assertEquals(new Cell(0, 63, 2), verdict.click().source());
    }

    @Test
    void aReplaceableOccupantThatIsNotBrokenAtOnceStaysAndIsClicked() {
        // a vine is replaceable but takes time to break: only grass-like blocks are punched out first
        var vine = "minecraft:vine[down=false,east=false,north=true,south=false,up=false,west=false]";
        assertEquals(AHEAD, place(flat().set(AHEAD, vine), AHEAD, "minecraft:stone").click().source());
        // seagrass is waterlogged: not dry, so not punched out either. Its outline hides the middle of the floor
        // but not the rim, where the executor's last sample points lie
        var seagrass = place(flat().set(AHEAD, "minecraft:seagrass"), AHEAD, "minecraft:stone");
        assertTrue(seagrass.ok(), seagrass.reason());
        assertFalse(Math.abs(seagrass.click().hit().x() - 0.5) < 0.2 && Math.abs(seagrass.click().hit().z() - 2.5) < 0.2);
    }

    @Test
    void waterInTheTargetIsReplaceableAndInvisibleToTheRay() {
        assertTrue(place(flat().set(AHEAD, "minecraft:water[level=0]"), AHEAD, "minecraft:stone").ok());
    }

    @Test
    void thePlaneOfAChestTopIsItsOwn() {
        // placing on a chest top: the point is at 0.875, where the ray meets the outline
        var chest = new Cell(0, 64, 2);
        var w = flat().set(chest, "minecraft:chest[facing=north,type=single,waterlogged=false]");
        var verdict = place(w, chest.offset(0, 1, 0), "minecraft:stone");
        assertTrue(verdict.ok(), verdict.reason());
        assertEquals(64.875, verdict.click().hit().y(), 1e-9);
    }

    @Test
    void sourcesLimitTheNeighboursClicked() {
        var side = new Cell(0, 64, 3);
        var check = new ReachCheck(ReachFixtures.world(flat().set(side, "minecraft:stone")));
        var viaSide = check.placeFrom(EYE, AHEAD, "minecraft:stone", Set.of(side));
        assertTrue(viaSide.ok(), viaSide.reason());
        assertEquals(side, viaSide.click().source());
        assertEquals("no_support_face", check.placeFrom(EYE, AHEAD, "minecraft:stone", Set.of(new Cell(5, 64, 5))).reason());
    }

    // ---- which state a click makes

    @Test
    void aTopSlabNeedsAHighClickAndAFloorOnlyMakesBottom() {
        assertTrue(place(flat(), AHEAD, SLAB_BOTTOM).ok());
        var top = place(flat(), AHEAD, SLAB_TOP);
        assertEquals("state_unreachable", top.reason(), "the floor face makes a bottom slab");
        // a wall beside the cell, clicked on its upper half, makes the top slab
        var wall = flat().fill(new Box(new Cell(0, 64, 3), new Cell(0, 66, 3)), "minecraft:stone");
        var viaWall = place(wall, AHEAD, SLAB_TOP);
        assertTrue(viaWall.ok(), viaWall.reason());
        assertEquals(Face.NORTH, viaWall.click().face());
        assertTrue(viaWall.click().hit().y() - AHEAD.y() > 0.5);
    }

    /** The mansion's eaves: the upper half of a stair's low side lies half a block back, out of every click's aim. */
    @Test
    void theStepBehindTheLowSideOfAStairHoldsNothing() {
        String top = "minecraft:quartz_stairs[facing=east,half=top,shape=straight,waterlogged=false]";
        Cell at = new Cell(0, 70, 0), beside = new Cell(0, 70, 1);
        String away = "minecraft:sandstone_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]";
        String toward = "minecraft:sandstone_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]";
        assertEquals(List.of(), holders(new MemoryWorld().set(at, "minecraft:air").set(beside, away), at, top));
        assertEquals(List.of(beside), holders(new MemoryWorld().set(at, "minecraft:air").set(beside, toward), at, top));
    }

    /** The tower's lamps hang free one above the other: a sea lantern is a whole block, not a lantern. */
    @Test
    void aSeaLanternNeedsNothingUnderIt() {
        var wall = new MemoryWorld().set(AHEAD, "minecraft:air").set(AHEAD.offset(0, 0, 1), "minecraft:stone");
        assertEquals(List.of(AHEAD.offset(0, 0, 1)), holders(wall, AHEAD, "minecraft:sea_lantern"));
        assertEquals(BlockTable.SupportKind.NONE, BlockTable.vanilla().support("minecraft:sea_lantern").kind());
        assertEquals(BlockTable.SupportKind.BELOW, BlockTable.vanilla().support("minecraft:soul_lantern[hanging=false,waterlogged=false]").kind());
        assertEquals(List.of(Box3.FULL), ShapeTable.vanilla().collision("minecraft:sea_lantern"));
    }

    /** The game tries the clicked block before it looks at the yaw, so what hangs on a wall hangs on the one that is clicked. */
    @ParameterizedTest
    @ValueSource(strings = {"minecraft:stone_button[face=wall,facing=%s,powered=false]", "minecraft:lever[face=wall,facing=%s,powered=false]",
        "minecraft:wall_torch[facing=%s]", "minecraft:dead_tube_coral_wall_fan[facing=%s,waterlogged=false]", "minecraft:shulker_box[facing=%s]", "minecraft:ladder[facing=%s,waterlogged=false]"})
    void whatHangsOnAWallHangsOnTheClickedOne(String state) {
        // walls behind the cell and to its west, both in sight: each only makes its own facing
        var behind = flat().fill(new Box(new Cell(0, 64, 3), new Cell(0, 66, 3)), "minecraft:stone");
        behind.fill(new Box(new Cell(-1, 64, 2), new Cell(-1, 66, 2)), "minecraft:stone");
        var north = place(behind, AHEAD, state.formatted("north"));
        assertTrue(north.ok(), north.reason());
        assertTrue(north.click().face() == Face.NORTH || state.contains("ladder") && north.click().face() == Face.UP);
        var other = new ReachCheck(ReachFixtures.world(behind)).placeFrom(EYE, AHEAD, state.formatted("east"), Set.of(new Cell(0, 64, 3)));
        assertEquals("state_unreachable", other.reason());
    }

    @Test
    void aStandingTorchTakesOnlyAClickOnTheFloor() {
        var wall = flat().fill(new Box(new Cell(0, 64, 3), new Cell(0, 66, 3)), "minecraft:stone");
        assertEquals("state_unreachable", new ReachCheck(ReachFixtures.world(wall)).placeFrom(EYE, AHEAD, "minecraft:torch", Set.of(new Cell(0, 64, 3))).reason());
        assertEquals(Face.UP, place(wall, AHEAD, "minecraft:torch").click().face());
    }

    @Test
    void aDoorBetweenEvenSidesIsClickedOnTheSideOfItsHinge() {
        for (String facing : new String[] {"north", "south", "east", "west"}) {
            var left = place(flat(), AHEAD, "minecraft:oak_door[facing=" + facing + ",half=lower,hinge=left,open=false,powered=false]");
            var right = place(flat(), AHEAD, "minecraft:oak_door[facing=" + facing + ",half=lower,hinge=right,open=false,powered=false]");
            assertTrue(left.ok() && right.ok(), facing);
            double along = switch (facing) {
                case "south" -> left.click().hit().x() - right.click().hit().x();
                case "north" -> right.click().hit().x() - left.click().hit().x();
                case "west" -> left.click().hit().z() - right.click().hit().z();
                default -> right.click().hit().z() - left.click().hit().z();
            };
            assertTrue(along > 0, facing);
        }
    }

    @Test
    void stairsFollowTheSameHalfRule() {
        assertTrue(place(flat(), AHEAD, "minecraft:oak_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]").ok());
        assertEquals("state_unreachable", place(flat(), AHEAD, "minecraft:oak_stairs[facing=south,half=top,shape=straight,waterlogged=false]").reason());
    }

    @Test
    void aTrapdoorOnASideFaceFacesThatFace() {
        // no floor under the cell: only the block south of it can be clicked, on its north face
        var w = new MemoryWorld().fill(new Box(new Cell(-8, 60, -8), new Cell(8, 60, 8)), "minecraft:stone").set(new Cell(0, 64, 3), "minecraft:stone");
        String open = "open=false,powered=false,waterlogged=false]";
        var north = place(w, AHEAD, "minecraft:oak_trapdoor[facing=north,half=bottom," + open);
        assertTrue(north.ok(), north.reason());
        assertEquals(Face.NORTH, north.click().face());
        assertTrue(north.click().hit().y() - AHEAD.y() < 0.5, "a bottom trapdoor is the lower half of the clicked face");
        assertEquals("state_unreachable", place(w, AHEAD, "minecraft:oak_trapdoor[facing=south,half=bottom," + open).reason());
        var top = place(w, AHEAD, "minecraft:oak_trapdoor[facing=north,half=top," + open);
        assertTrue(top.click().hit().y() - AHEAD.y() > 0.5);
    }

    @Test
    void aTrapdoorOnTheFloorFacesAnyWayTheYawTurns() {
        String open = "open=false,powered=false,waterlogged=false]";
        assertTrue(place(flat(), AHEAD, "minecraft:oak_trapdoor[facing=south,half=bottom," + open).ok());
        assertEquals("state_unreachable", place(flat(), AHEAD, "minecraft:oak_trapdoor[facing=south,half=top," + open).reason());
    }

    @Test
    void aLogsAxisIsTheClickedFacesAxis() {
        assertTrue(place(flat(), AHEAD, "minecraft:oak_log[axis=y]").ok());
        assertEquals("state_unreachable", place(flat(), AHEAD, "minecraft:oak_log[axis=x]").reason());
        var side = flat().set(new Cell(1, 64, 2), "minecraft:stone");
        var viaSide = place(side, AHEAD, "minecraft:oak_log[axis=x]");
        assertTrue(viaSide.ok(), viaSide.reason());
        assertEquals(Face.WEST, viaSide.click().face());
    }

    @Test
    void facingTheExecutorsFourYawsAreAllReachable() {
        for (String facing : new String[] {"north", "south", "east", "west"}) {
            assertTrue(place(flat(), AHEAD, "minecraft:furnace[facing=" + facing + ",lit=false]").ok(), facing);
        }
    }

    /**
     * Run 20261223T164114756936Z: a barrel that opens upward was clicked from three and a half blocks off, where the
     * game lays it on its side, for as long as the build ran. Only an eye that looks down more than across makes one.
     */
    @Test
    void whatFacesUpIsPlacedFromCloseEnoughToLookDownOnIt() {
        Cell near = new Cell(0, 64, 1);
        Cell far = new Cell(0, 64, 4);
        for (String up : List.of("minecraft:barrel[facing=up,open=false]", "minecraft:dispenser[facing=up,triggered=false]",
                "minecraft:dropper[facing=up,triggered=false]", "minecraft:piston[extended=false,facing=up]",
                "minecraft:observer[facing=down,powered=false]", "minecraft:crafter[crafting=false,orientation=up_north,triggered=false]")) {
            assertTrue(place(flat(), near, up).ok(), up);
            assertEquals("state_unreachable", place(flat(), far, up).reason(), up);
        }
    }

    @Test
    void whatFacesSidewaysIsPlacedFromFarEnoughNotToLookDownOnIt() {
        Cell near = new Cell(0, 64, 0);
        Vec over = new Vec(0.5, 67.62, 0.5);
        for (String side : List.of("minecraft:barrel[facing=north,open=false]", "minecraft:sticky_piston[extended=false,facing=east]",
                "minecraft:observer[facing=west,powered=false]", "minecraft:crafter[crafting=false,orientation=south_up,triggered=false]")) {
            assertTrue(place(flat(), new Cell(0, 64, 4), side).ok(), side);
            assertEquals("state_unreachable", place(flat(), over, near, side).reason(), side);
        }
    }

    @Test
    void whatFacesDownIsPlacedByLookingUpAtIt() {
        String down = "minecraft:dispenser[facing=down,triggered=false]";
        Cell high = new Cell(0, 67, 1);
        assertTrue(place(flat().set(new Cell(0, 68, 1), "minecraft:stone"), high, down).ok());
        assertEquals("state_unreachable", place(flat(), new Cell(0, 64, 1), down).reason());
    }

    /**
     * Between two hoppers, over a gap and under a dispenser: of the hoppers only the near end of the upper rim shows from the one place beside it, and
     * only from there does the eye look down more than across. None of the 19 points lay on that (live base, January 1).
     */
    @Test
    void aDropperIsClickedOntoTheNearEndOfAHoppersRim() {
        var row = flat().set(new Cell(1, 63, 0), "minecraft:air").set(new Cell(1, 65, 0), "minecraft:obsidian").set(new Cell(2, 64, 0), "minecraft:obsidian");
        for (int z : new int[] {-1, 1}) row.set(new Cell(1, 64, z), "minecraft:hopper[enabled=true,facing=south]");
        var made = place(row, new Cell(1, 64, 0), "minecraft:dropper[facing=up,triggered=false]");
        assertTrue(made.ok(), made.reason());
        assertTrue(made.click().source().z() != 0, made.click().toString());
    }

    /** A wire round a fence post: its corners touch nothing but the wire beside them, and string is clicked onto string (live base, January 1). */
    @Test
    void aWireGoesOnFromAWire() {
        String wire = "minecraft:tripwire[attached=false,disarmed=false,east=true,north=false,powered=false,south=false,west=true]";
        Cell corner = new Cell(1, 65, 1);
        assertEquals("no_support_face", place(flat(), corner, wire).reason());
        var made = place(flat().set(new Cell(1, 65, 2), wire), corner, wire);
        assertTrue(made.ok(), made.reason());
        assertEquals(new Cell(1, 65, 2), made.click().source());
    }

    @Test
    void ignoredPropertiesDoNotMatter() {
        assertTrue(place(flat(), AHEAD, "minecraft:oak_fence[east=true,north=true,south=true,waterlogged=true,west=true]").ok());
    }

    @Test
    void aStandingSignOrHeadTakesEverySixteenthOfATurn() {
        for (int r = 0; r < 16; r++) {
            assertTrue(place(flat(), AHEAD, "minecraft:oak_sign[rotation=" + r + ",waterlogged=false]").ok(), "sign " + r);
            assertTrue(place(flat(), AHEAD, "minecraft:skeleton_skull[powered=false,rotation=" + r + "]").ok(), "skull " + r);
        }
    }

    @Test
    void aHangingSignOnTwoChainsTakesAClickThatIsNotSneaking() {
        Cell high = new Cell(0, 66, 2);
        var w = flat().set(new Cell(0, 67, 2), "minecraft:stone");
        assertFalse(place(w, high, "minecraft:oak_hanging_sign[attached=false,rotation=4,waterlogged=false]").click().sneak());
        assertTrue(place(w, high, "minecraft:oak_hanging_sign[attached=true,rotation=3,waterlogged=false]").click().sneak());
        assertEquals("state_unreachable", place(w, high, "minecraft:oak_hanging_sign[attached=false,rotation=3,waterlogged=false]").reason());
    }

    @Test
    void aHangingSignOnAWallFacesAlongIt() {
        Cell high = new Cell(0, 65, 2);
        var w = flat().set(new Cell(0, 65, 3), "minecraft:stone");
        assertTrue(place(w, high, "minecraft:oak_wall_hanging_sign[facing=east,waterlogged=false]").ok());
        assertEquals("state_unreachable", place(w, high, "minecraft:oak_wall_hanging_sign[facing=north,waterlogged=false]").reason());
    }

    /** WallBannerBlock asks isSolid, which every sign is, and its narrow side takes the click. */
    @Test
    void aBannerHangsOnTheSideOfAWallSign() {
        Cell high = new Cell(0, 65, 2);
        var w = flat().set(new Cell(1, 65, 3), "minecraft:stone").set(new Cell(1, 65, 2), "minecraft:oak_wall_sign[facing=north,waterlogged=false]");
        var click = place(w, high, "minecraft:purple_wall_banner[facing=west]").click();
        assertEquals(new Cell(1, 65, 2), click.source());
        assertTrue(click.sneak());
    }

    /** The body asks this rule too: some of these have no menu to give and take the click all the same. */
    @Test
    void aChestTakesAPlainClickWhateverStandsOnIt() {
        for (String block : List.of("ender_chest[facing=east]", "chest[type=left]", "trapped_chest", "note_block", "comparator", "red_bed", "candle_cake", "oak_fence_gate")) {
            assertTrue(ClickRules.answers("minecraft:" + block), block);
        }
        for (String block : List.of("stone", "polished_deepslate_slab[type=double]", "redstone_wire", "observer", "bedrock")) {
            assertFalse(ClickRules.answers("minecraft:" + block), block);
        }
    }

    /** On the side of a block the item makes a wall sign (StandingAndWallBlockItem): one on chains is clicked from below. */
    @Test
    void aSignOnChainsBesideAWallIsClickedOnTheBlockAboveIt() {
        for (String attached : new String[] {"true", "false"}) {
            String sign = "minecraft:oak_hanging_sign[attached=" + attached + ",rotation=4,waterlogged=false]";
            assertFalse(ClickRules.makes(sign, Face.WEST, 0.5, "true".equals(attached)));
            assertTrue(ClickRules.makes(sign, Face.DOWN, 0, "true".equals(attached)));
        }
    }

    // ---- what can exist there

    @Test
    void aTorchStandsOnACentreSturdyTopOnly() {
        assertTrue(place(flat(), AHEAD, "minecraft:torch").ok());
        // a post is centre sturdy; the top half of a slab is a flat top; a bottom slab's top is not at the cell's top
        var post = "minecraft:oak_fence[east=false,north=false,south=false,waterlogged=false,west=false]";
        assertTrue(place(flat().set(AHEAD, post), AHEAD.offset(0, 1, 0), "minecraft:torch").ok());
        assertTrue(place(flat().set(AHEAD, SLAB_TOP), AHEAD.offset(0, 1, 0), "minecraft:torch").ok());
        assertEquals("unplaceable", place(flat().set(AHEAD, SLAB_BOTTOM), AHEAD.offset(0, 1, 0), "minecraft:torch").reason());
    }

    @Test
    void aWallTorchNeedsAFullFaceBehindIt() {
        var wall = flat().set(new Cell(0, 64, 3), "minecraft:stone");
        var good = place(wall, AHEAD, "minecraft:wall_torch[facing=north]");
        assertTrue(good.ok(), good.reason());
        // behind a wall torch facing south is (0,64,1): air
        assertEquals("unplaceable", place(wall, AHEAD, "minecraft:wall_torch[facing=south]").reason());
        var slabBehind = flat().set(new Cell(0, 64, 3), SLAB_BOTTOM);
        assertEquals("unplaceable", place(slabBehind, AHEAD, "minecraft:wall_torch[facing=north]").reason(), "a slab's side is not a full face");
    }

    @Test
    void aWallSignOrBannerFacesTheFaceItWasClickedOn() {
        // facing=west: the holder is the bed to the east, and only its west face makes it. The floor and
        // the bookshelf to the south are clickable too, but give another block.
        var w = flat().set(AHEAD.offset(1, 0, 0), "minecraft:red_bed[facing=north,occupied=false,part=foot]")
            .set(AHEAD.offset(0, 0, 1), "minecraft:bookshelf");
        var east = ReachCheck.eyeAt(AHEAD.offset(3, 0, 0));
        var west = ReachCheck.eyeAt(AHEAD.offset(-2, 0, 0));
        for (String state : List.of("minecraft:oak_wall_sign[facing=west,waterlogged=false]", "minecraft:white_wall_banner[facing=west]")) {
            assertEquals("state_unreachable", place(w, east, AHEAD, state).reason(), state);
            var verdict = place(w, west, AHEAD, state);
            assertTrue(verdict.ok(), state + " " + verdict.reason());
            assertEquals(AHEAD.offset(1, 0, 0), verdict.click().source(), state);
            assertEquals(Face.WEST, verdict.click().face(), state);
        }
    }

    @Test
    void doorHalvesAndBedHeadsAreNotPlacedInTheirOwnCell() {
        assertEquals("unplaceable", place(flat(), AHEAD, "minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]").reason());
        assertTrue(place(flat(), AHEAD, "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]").ok());
        var roofed = flat().set(AHEAD.offset(0, 1, 0), "minecraft:stone");
        assertEquals("unplaceable", place(roofed, AHEAD, "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]").reason(),
            "the item also fills the cell above");
        assertEquals("unplaceable", place(flat(), AHEAD, "minecraft:red_bed[facing=north,occupied=false,part=head]").reason());
        assertTrue(place(flat(), AHEAD, "minecraft:red_bed[facing=north,occupied=false,part=foot]").ok());
        var headBlocked = flat().set(AHEAD.offset(0, 0, -1), "minecraft:stone");
        assertEquals("unplaceable", place(headBlocked, AHEAD, "minecraft:red_bed[facing=north,occupied=false,part=foot]").reason());
    }

    @Test
    void aCarpetNeedsOnlyANonAirBlockBelow() {
        assertTrue(place(flat(), AHEAD, "minecraft:white_carpet").ok());
    }

    @Test
    void aLanternHangsOrStands() {
        assertTrue(place(flat(), AHEAD, "minecraft:lantern[hanging=false,waterlogged=false]").ok());
        assertEquals("unplaceable", place(flat(), AHEAD, "minecraft:lantern[hanging=true,waterlogged=false]").reason(),
            "nothing above to hang from");
    }

    // ---- double slabs

    @Test
    void aDoubleSlabIsAHalfThenAClickOnTheOpenHalf() {
        var verdict = place(flat(), AHEAD, "minecraft:oak_slab[type=double,waterlogged=false]");
        assertTrue(verdict.ok(), verdict.reason());
        assertEquals(Face.UP, verdict.click().face(), "the first use clicks the floor");
    }

    @Test
    void aDoubleSlabOnAHalfSlabClicksItsFlatFace() {
        var verdict = place(flat().set(AHEAD, SLAB_BOTTOM), AHEAD, "minecraft:oak_slab[type=double,waterlogged=false]");
        assertTrue(verdict.ok(), verdict.reason());
        assertEquals(AHEAD, verdict.click().source());
        assertEquals(Face.UP, verdict.click().face());
        assertEquals("occupied", place(flat().set(AHEAD, "minecraft:oak_slab[type=double,waterlogged=false]"), AHEAD,
            "minecraft:oak_slab[type=double,waterlogged=false]").reason());
        assertEquals("occupied", place(flat().set(AHEAD, "minecraft:stone"), AHEAD, "minecraft:oak_slab[type=double,waterlogged=false]").reason());
    }

    @Test
    void aTopHalfsOpenFaceIsItsUndersideWhichAnEyeAboveCannotSee() {
        var verdict = place(flat().set(AHEAD, SLAB_TOP), AHEAD, "minecraft:oak_slab[type=double,waterlogged=false]");
        assertEquals("no_line_of_sight", verdict.reason());
    }

    @Test
    void aDoubleSlabFailsWithTheFirstHalfsReasonWhenNeitherGoesIn() {
        var floating = new Cell(0, 70, 2);
        assertEquals("no_support_face", place(flat(), new Vec(0.5, 71.62, 0.5), floating, "minecraft:oak_slab[type=double,waterlogged=false]").reason());
    }

    // ---- scaffolding

    @Test
    void heldScaffoldingIsAFullCubeToTheRay() {
        // a ray through the middle of a scaffolding cell passes between its legs: not when scaffolding is held
        var eye = new Vec(0.5, 64.5, 0.5);
        var target = new Cell(3, 64, 0);
        var w = flat().set(new Cell(1, 64, 0), SCAFFOLD).set(new Cell(2, 64, 0), SCAFFOLD);
        assertTrue(place(w, eye, target, "minecraft:stone").ok());
        // (the run beside the target is below the eye, so its tops cannot be seen either)
        assertEquals("no_line_of_sight", place(w, eye, target, SCAFFOLD).reason());
    }

    @Test
    void aColumnIsExtendedByASideClickThatIsNotSneaking() {
        // two scaffolding blocks stand on the floor at (2,64,0); the third goes on top. The body beside it
        // clicks a side of the column, not sneaking: ScaffoldingBlockItem puts it on the top
        var w = flat().set(new Cell(2, 64, 0), SCAFFOLD).set(new Cell(2, 65, 0), SCAFFOLD);
        var verdict = place(w, new Vec(0.5, 65.62, 0.5), new Cell(2, 66, 0), SCAFFOLD);
        assertTrue(verdict.ok(), verdict.reason());
        assertFalse(verdict.click().sneak());
        assertTrue(verdict.click().face().horizontal());
    }

    @Test
    void aBridgeClicksTheTopOfARunBeside() {
        // a body on top of a tower sees the top of the block under it; the heading puts the new one past the run
        var w = flat().set(new Cell(0, 64, 0), SCAFFOLD).set(new Cell(1, 64, 0), SCAFFOLD);
        var verdict = place(w, new Vec(0.5, 65.62, 0.5), new Cell(2, 64, 0), SCAFFOLD);
        assertTrue(verdict.ok(), verdict.reason());
        assertEquals(Face.UP, verdict.click().face());
    }

    @Test
    void scaffoldingOnAFloorIsAnOrdinarySneakedClick() {
        var verdict = place(flat(), AHEAD, SCAFFOLD);
        assertTrue(verdict.ok(), verdict.reason());
        assertTrue(verdict.click().sneak());
        assertEquals(Face.UP, verdict.click().face());
    }

    @Test
    void aBridgeClicksTheNearestBlockOfARunFirst() {
        var w = flat();
        for (int x = 0; x <= 8; x++) w.set(new Cell(x, 64, 0), SCAFFOLD);
        var verdict = place(w, new Vec(7.5, 65.62, 0.5), new Cell(9, 64, 0), SCAFFOLD);
        assertTrue(verdict.ok(), verdict.reason());
        assertEquals(new Cell(8, 64, 0), verdict.click().source());
    }

    /** A body walks through kelp, yet more kelp goes on by a click on the top of it. */
    @Test
    void aPlantGoesOnFromThePieceBelow() {
        var w = flat().set(AHEAD, "minecraft:sugar_cane[age=0]");
        Verdict v = place(w, AHEAD.offset(0, 1, 0), "minecraft:sugar_cane");
        assertTrue(v.ok(), v::reason);
        assertEquals(AHEAD, v.click().source());
        assertEquals("no_support_face", place(w, AHEAD.offset(0, 1, 0), "minecraft:stone").reason());
    }

    @Test
    void aVineHangsOnTheSideThatIsClicked() {
        Cell wall = AHEAD.offset(0, 1, 1), at = AHEAD.offset(0, 1, 0);
        var w = flat().set(wall, "minecraft:stone");
        assertTrue(place(w, at, "minecraft:vine[north=false,south=true]").ok());
        assertFalse(place(w, at, "minecraft:vine[north=true,south=false]").ok());
    }

    /** Nothing a grindstone hangs from is too narrow for it, unlike a button's wall. */
    @Test
    void aGrindstoneHangsUnderAChest() {
        Cell chest = AHEAD.offset(0, 3, 0), at = AHEAD.offset(0, 2, 0);
        var w = flat().set(chest, "minecraft:chest[facing=north,type=single]");
        boolean any = false;
        for (String facing : new String[] {"north", "south", "east", "west"}) {
            any |= place(w, at, "minecraft:grindstone[face=ceiling,facing=" + facing + "]").ok();
            assertFalse(place(w, at, "minecraft:lever[face=ceiling,facing=" + facing + ",powered=false]").ok());
        }
        assertTrue(any);
    }

    /** The tower's half slabs one over the other: a click on the lower one would have made it a whole block. */
    @Test
    void aSlabOverOneOfItsKindIsPlacedFromTheSide() {
        String slab = "minecraft:stone_slab[type=bottom,waterlogged=false]";
        Cell over = AHEAD.offset(0, 1, 0);
        var w = flat().set(AHEAD, slab);
        assertFalse(place(w, over, slab).ok());
        assertTrue(place(w, over, "minecraft:oak_slab[type=bottom,waterlogged=false]").ok());
        w.set(over.offset(1, 0, 0), "minecraft:stone");
        assertTrue(place(w, over, slab).ok());
    }

    /** Clicked on a side it goes to that wall: four of the tower's signs were tried on the leaf of an open trapdoor. */
    @Test
    void whatStandsIsClickedOnTheFloor() {
        String leaf = "minecraft:dark_oak_trapdoor[facing=west,half=bottom,open=true,powered=false,waterlogged=false]";
        for (String stands : new String[] {"oak_sign[rotation=0,waterlogged=false]", "white_banner[rotation=0]", "zombie_head[powered=false,rotation=0]"}) {
            var w = flat().set(AHEAD.offset(1, 0, 0), leaf);
            Verdict v = place(w, AHEAD, "minecraft:" + stands);
            assertTrue(v.ok(), v::reason);
            assertEquals(AHEAD.offset(0, -1, 0), v.click().source());
            assertFalse(place(w, new Vec(0.5, 63.9, 0.5), AHEAD, "minecraft:" + stands).ok());
        }
    }

    /** Rows of double chests one over the other: a click on the row below, sneaking or not, joins nothing. */
    @Test
    void theSecondHalfOfADoubleChestIsClickedOnTheFirst() {
        String chest = "minecraft:chest[facing=north,type=%s,waterlogged=false]";
        Cell over = AHEAD.offset(0, 1, 0);
        var w = flat().set(AHEAD, chest.formatted("left"));
        assertTrue(place(w, over, chest.formatted("left")).ok()); // the first half: a single one for now
        w.set(over.offset(1, 0, 0), chest.formatted("single"));
        Verdict v = place(w, over, chest.formatted("left"), new Vec(over.x() + 0.5, over.y() + 1.9, over.z() + 0.5));
        assertFalse(v.ok() && !v.click().source().equals(over.offset(1, 0, 0)));
        assertTrue(place(flat().set(over.offset(1, 0, 0), chest.formatted("single")).set(AHEAD, "minecraft:stone"), over, chest.formatted("left")).ok());
    }

    @Test
    void aRailLiesOnAHopper() {
        var w = flat().set(AHEAD.offset(0, -1, 0), "minecraft:hopper[enabled=true,facing=down]");
        assertTrue(place(w, AHEAD, "minecraft:rail[shape=north_south,waterlogged=false]").ok());
        assertTrue(place(w, AHEAD, "minecraft:redstone_wire[east=none,north=none,power=0,south=none,west=none]").ok());
    }

    /** Fire has no item: the block beside the cell is struck. */
    @Test
    void aLightIsStruckOnTheBlockBesideTheCell() {
        var w = flat();
        assertTrue(place(w, AHEAD, "minecraft:fire").ok());
        assertTrue(place(w, AHEAD, "minecraft:nether_portal[axis=x]").ok());
        assertEquals("no_support_face", place(w, AHEAD.offset(0, 2, 0), "minecraft:fire").reason());
    }

    /** More snow goes on the top of a layer only. */
    @Test
    void snowIsUsedFromAbove() {
        var w = flat().set(AHEAD, "minecraft:snow[layers=6]");
        var check = new ReachCheck(ReachFixtures.world(w));
        assertTrue(check.useFrom(EYE, AHEAD).ok());
        assertFalse(check.useFrom(new Vec(0.5, 64.3, 0.5), AHEAD).ok());
    }

    /** A rod faces the side that was clicked, whatever its copper has been through. */
    @Test
    void aRodOfAnyCopperFacesTheClickedSide() {
        for (String copper : java.util.List.of("", "exposed_", "waxed_", "waxed_oxidized_")) {
            String rod = "minecraft:" + copper + "lightning_rod[facing=west,powered=false,waterlogged=false]";
            assertTrue(ClickRules.makes(rod, Face.WEST, 0.5, false), rod);
            assertFalse(ClickRules.makes(rod, Face.EAST, 0.5, false), rod);
        }
    }
}
