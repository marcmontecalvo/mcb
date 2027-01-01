package com.vulpine.mcb.core.reach;

import static com.vulpine.mcb.core.reach.Box3.px;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.BlockShapes.Support;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ShapeTableTest {
    private static final ShapeTable V = ShapeTable.vanilla();

    private static void collision(String state, Box3... want) {
        assertEquals(new HashSet<>(List.of(want)), new HashSet<>(V.collision(state)), "collision " + state);
        assertEquals(want.length, V.collision(state).size(), "collision count " + state);
    }

    private static void outline(String state, Box3... want) {
        assertEquals(new HashSet<>(List.of(want)), new HashSet<>(V.outline(state)), "outline " + state);
        assertEquals(want.length, V.outline(state).size(), "outline count " + state);
    }

    private static void both(String state, Box3... want) {
        collision(state, want);
        outline(state, want);
    }

    private static void ghost(String state, Box3... outline) {
        collision(state);
        outline(state, outline);
    }

    @Test
    void fullCubesAreTheDefault() {
        both("minecraft:stone", Box3.FULL);
        both("minecraft:oak_log[axis=y]", Box3.FULL);
        both("mod:future_block[shape=odd]", Box3.FULL);
    }

    @Test
    void airAndFluidsHaveNoShape() {
        for (String s : List.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:water[level=0]",
                "minecraft:lava[level=3]", "minecraft:bubble_column[drag=false]", "minecraft:light[level=7]", "minecraft:fire[age=2]",
                "minecraft:soul_fire", "minecraft:structure_void")) {
            ghost(s);
        }
    }

    @Test
    void plantsHaveNoCollisionButAnOutline() {
        ghost("minecraft:short_grass", px(2, 0, 2, 14, 12, 14));
        ghost("minecraft:fern", px(2, 0, 2, 14, 12, 14));
        ghost("minecraft:dead_bush", px(2, 0, 2, 14, 12, 14));
        ghost("minecraft:poppy", px(5, 0, 5, 11, 10, 11));
        ghost("minecraft:dandelion", px(5, 0, 5, 11, 10, 11));
        ghost("minecraft:red_tulip", px(5, 0, 5, 11, 10, 11));
        ghost("minecraft:tall_grass[half=lower]", px(2, 0, 2, 14, 16, 14));
        ghost("minecraft:lilac[half=upper]", px(2, 0, 2, 14, 16, 14));
        ghost("minecraft:oak_sapling[stage=0]", px(2, 0, 2, 14, 12, 14));
        ghost("minecraft:seagrass", px(2, 0, 2, 14, 12, 14));
        ghost("minecraft:tall_seagrass[half=lower]", px(2, 0, 2, 14, 16, 14));
        ghost("minecraft:kelp[age=4]", px(0, 0, 0, 16, 9, 16));
        ghost("minecraft:kelp_plant", px(2, 0, 2, 14, 16, 14));
        ghost("minecraft:sugar_cane[age=0]", px(3, 0, 3, 13, 16, 13));
        ghost("minecraft:red_mushroom", px(5, 0, 5, 11, 6, 11));
        ghost("minecraft:cobweb", Box3.FULL);
        ghost("minecraft:powder_snow", Box3.FULL);
    }

    @Test
    void cropsGrowWithAge() {
        ghost("minecraft:wheat[age=0]", px(0, 0, 0, 16, 2, 16));
        ghost("minecraft:wheat[age=3]", px(0, 0, 0, 16, 8, 16));
        ghost("minecraft:wheat[age=7]", px(0, 0, 0, 16, 16, 16));
        ghost("minecraft:carrots[age=7]", px(0, 0, 0, 16, 9, 16));
        ghost("minecraft:potatoes[age=0]", px(0, 0, 0, 16, 2, 16));
        ghost("minecraft:beetroots[age=3]", px(0, 0, 0, 16, 8, 16));
    }

    @Test
    void rarerPlants() {
        ghost("minecraft:nether_wart[age=2]", px(0, 0, 0, 16, 11, 16));
        ghost("minecraft:pumpkin_stem[age=3]", px(7, 0, 7, 9, 8, 9));
        ghost("minecraft:attached_melon_stem[facing=north]", px(6, 0, 6, 10, 10, 10));
        ghost("minecraft:warped_fungus", px(4, 0, 4, 12, 9, 12));
        ghost("minecraft:hanging_roots[waterlogged=false]", px(2, 10, 2, 14, 16, 14));
        ghost("minecraft:spore_blossom", px(2, 13, 2, 14, 16, 14));
        ghost("minecraft:leaf_litter[facing=north,segment_amount=1]", px(0, 0, 0, 16, 1, 16));
        ghost("minecraft:wheat", px(0, 0, 0, 16, 2, 16));
        ghost("minecraft:sculk_vein[down=false,east=true]", px(15, 0, 0, 16, 16, 16));
    }

    @Test
    void vinesAndLichenHugTheirFaces() {
        ghost("minecraft:vine[east=false,north=false,south=false,up=true,west=false]", px(0, 15, 0, 16, 16, 16));
        ghost("minecraft:vine[east=true,north=false,south=true,up=false,west=false]", px(15, 0, 0, 16, 16, 16), px(0, 0, 15, 16, 16, 16));
        ghost("minecraft:vine[east=false,north=true,south=false,up=false,west=true]", px(0, 0, 0, 16, 16, 1), px(0, 0, 0, 1, 16, 16));
        ghost("minecraft:glow_lichen[down=true,east=false,north=false,south=false,up=false,waterlogged=false,west=false]", px(0, 0, 0, 16, 1, 16));
        // a vine with no face set still clicks as its top layer
        ghost("minecraft:vine", px(0, 15, 0, 16, 16, 16));
    }

    @Test
    void slabs() {
        both("minecraft:oak_slab[type=bottom,waterlogged=false]", px(0, 0, 0, 16, 8, 16));
        both("minecraft:stone_slab[type=top]", px(0, 8, 0, 16, 16, 16));
        both("minecraft:oak_slab[type=double]", Box3.FULL);
    }

    @Test
    void stairs() {
        String bottom = "minecraft:oak_stairs[facing=%s,half=%s,shape=%s,waterlogged=false]";
        var base = px(0, 0, 0, 16, 8, 16);
        both(bottom.formatted("north", "bottom", "straight"), base, px(0, 8, 0, 16, 16, 8));
        both(bottom.formatted("east", "bottom", "straight"), base, px(8, 8, 0, 16, 16, 16));
        both(bottom.formatted("south", "bottom", "straight"), base, px(0, 8, 8, 16, 16, 16));
        both(bottom.formatted("west", "bottom", "straight"), base, px(0, 8, 0, 8, 16, 16));
        both(bottom.formatted("north", "bottom", "outer_left"), base, px(0, 8, 0, 8, 16, 8));
        both(bottom.formatted("north", "bottom", "outer_right"), base, px(8, 8, 0, 16, 16, 8));
        both(bottom.formatted("north", "bottom", "inner_left"), base, px(0, 8, 0, 16, 16, 8), px(0, 8, 8, 8, 16, 16));
        both(bottom.formatted("north", "bottom", "inner_right"), base, px(0, 8, 0, 16, 16, 8), px(8, 8, 8, 16, 16, 16));
        both(bottom.formatted("east", "bottom", "outer_left"), base, px(8, 8, 0, 16, 16, 8));
        both(bottom.formatted("north", "top", "straight"), px(0, 8, 0, 16, 16, 16), px(0, 0, 0, 16, 8, 8));
        both(bottom.formatted("south", "top", "outer_right"), px(0, 8, 0, 16, 16, 16), px(0, 0, 8, 8, 8, 16));
    }

    @Test
    void doorsAreThreeSixteenthsThick() {
        String door = "minecraft:oak_door[facing=%s,half=lower,hinge=%s,open=%s,powered=false]";
        both(door.formatted("north", "left", "false"), px(0, 0, 13, 16, 16, 16));
        both(door.formatted("east", "left", "false"), px(0, 0, 0, 3, 16, 16));
        both(door.formatted("south", "right", "false"), px(0, 0, 0, 16, 16, 3));
        both(door.formatted("west", "left", "false"), px(13, 0, 0, 16, 16, 16));
        // opening swings the panel round its hinge: vanilla DoorBlock.getShape
        both(door.formatted("east", "right", "true"), px(0, 0, 13, 16, 16, 16));
        both(door.formatted("east", "left", "true"), px(0, 0, 0, 16, 16, 3));
        both(door.formatted("north", "left", "true"), px(0, 0, 0, 3, 16, 16));
        both(door.formatted("north", "right", "true"), px(13, 0, 0, 16, 16, 16));
        both("minecraft:iron_door[facing=south,half=upper,hinge=left,open=false,powered=false]", px(0, 0, 0, 16, 16, 3));
    }

    @Test
    void trapdoors() {
        String t = "minecraft:oak_trapdoor[facing=%s,half=%s,open=%s,powered=false,waterlogged=false]";
        both(t.formatted("north", "bottom", "false"), px(0, 0, 0, 16, 3, 16));
        both(t.formatted("north", "top", "false"), px(0, 13, 0, 16, 16, 16));
        both(t.formatted("north", "bottom", "true"), px(0, 0, 13, 16, 16, 16));
        both(t.formatted("east", "top", "true"), px(0, 0, 0, 3, 16, 16));
    }

    @Test
    void fencesStandTallerThanTheyLook() {
        String fence = "minecraft:oak_fence[east=%s,north=%s,south=%s,waterlogged=false,west=%s]";
        collision(fence.formatted(false, false, false, false), px(6, 0, 6, 10, 24, 10));
        outline(fence.formatted(false, false, false, false), px(6, 0, 6, 10, 16, 10));
        collision(fence.formatted(false, true, false, false), px(6, 0, 6, 10, 24, 10), px(6, 0, 0, 10, 24, 10));
        outline(fence.formatted(true, false, true, false), px(6, 0, 6, 10, 16, 10), px(6, 0, 6, 16, 16, 10), px(6, 0, 6, 10, 16, 16));
        collision("minecraft:nether_brick_fence[east=false,north=false,south=false,west=true]", px(6, 0, 6, 10, 24, 10), px(0, 0, 6, 10, 24, 10));
    }

    @Test
    void fenceGates() {
        String g = "minecraft:oak_fence_gate[facing=%s,in_wall=%s,open=%s,powered=false]";
        collision(g.formatted("north", "false", "false"), px(0, 0, 6, 16, 24, 10));
        outline(g.formatted("south", "false", "false"), px(0, 0, 6, 16, 16, 10));
        collision(g.formatted("east", "false", "false"), px(6, 0, 0, 10, 24, 16));
        outline(g.formatted("west", "false", "true"), px(6, 0, 0, 10, 16, 16));
        collision(g.formatted("north", "false", "true"));
        outline(g.formatted("north", "true", "false"), px(0, 0, 6, 16, 13, 10));
    }

    @Test
    void walls() {
        String w = "minecraft:cobblestone_wall[east=%s,north=%s,south=%s,up=%s,waterlogged=false,west=%s]";
        collision(w.formatted("none", "none", "none", "true", "none"), px(4, 0, 4, 12, 24, 12));
        outline(w.formatted("none", "none", "none", "true", "none"), px(4, 0, 4, 12, 16, 12));
        // a straight wall has no post; its arms are 6 wide
        collision(w.formatted("none", "tall", "tall", "false", "none"), px(5, 0, 0, 11, 24, 11), px(5, 0, 5, 11, 24, 16));
        outline(w.formatted("none", "low", "tall", "false", "none"), px(5, 0, 0, 11, 14, 11), px(5, 0, 5, 11, 16, 16));
        outline(w.formatted("low", "none", "none", "true", "none"), px(4, 0, 4, 12, 16, 12), px(5, 0, 5, 16, 14, 11));
    }

    @Test
    void panesAndBarsAreThin() {
        String pane = "minecraft:glass_pane[east=%s,north=%s,south=%s,waterlogged=false,west=%s]";
        both(pane.formatted(false, false, false, false), px(7, 0, 7, 9, 16, 9));
        both(pane.formatted(false, true, false, true), px(7, 0, 7, 9, 16, 9), px(7, 0, 0, 9, 16, 9), px(0, 0, 7, 9, 16, 9));
        both("minecraft:iron_bars[east=true,north=false,south=false,west=false]", px(7, 0, 7, 9, 16, 9), px(7, 0, 7, 16, 16, 9));
        both("minecraft:red_stained_glass_pane[east=false,north=false,south=true,west=false]", px(7, 0, 7, 9, 16, 9), px(7, 0, 7, 9, 16, 16));
    }

    @Test
    void containersAndFurniture() {
        both("minecraft:red_bed[facing=north,occupied=false,part=head]", px(0, 0, 0, 16, 9, 16));
        both("minecraft:chest[facing=north,type=single,waterlogged=false]", px(1, 0, 1, 15, 14, 15));
        both("minecraft:trapped_chest[facing=east,type=single,waterlogged=false]", px(1, 0, 1, 15, 14, 15));
        both("minecraft:ender_chest[facing=south,waterlogged=false]", px(1, 0, 1, 15, 14, 15));
        both("minecraft:flower_pot", px(5, 0, 5, 11, 6, 11));
        both("minecraft:potted_poppy", px(5, 0, 5, 11, 6, 11));
        both("minecraft:cake[bites=0]", px(1, 0, 1, 15, 8, 15));
        both("minecraft:cake[bites=2]", px(5, 0, 1, 15, 8, 15));
        both("minecraft:lily_pad", px(1, 0, 1, 15, 1.5, 15));
        collision("minecraft:cactus[age=0]", px(1, 0, 1, 15, 15, 15));
        outline("minecraft:cactus[age=0]", px(1, 0, 1, 15, 16, 15));
        both("minecraft:enchanting_table", px(0, 0, 0, 16, 12, 16));
        both("minecraft:campfire[facing=north,lit=true,signal_fire=false,waterlogged=false]", px(0, 0, 0, 16, 7, 16));
    }

    @Test
    void torchesAndLanterns() {
        ghost("minecraft:torch", px(6, 0, 6, 10, 10, 10));
        ghost("minecraft:soul_torch", px(6, 0, 6, 10, 10, 10));
        ghost("minecraft:redstone_torch[lit=true]", px(6, 0, 6, 10, 10, 10));
        ghost("minecraft:wall_torch[facing=north]", px(5.5, 3, 11, 10.5, 13, 16));
        ghost("minecraft:wall_torch[facing=east]", px(0, 3, 5.5, 5, 13, 10.5));
        ghost("minecraft:wall_torch[facing=south]", px(5.5, 3, 0, 10.5, 13, 5));
        ghost("minecraft:wall_torch[facing=west]", px(11, 3, 5.5, 16, 13, 10.5));
        ghost("minecraft:redstone_wall_torch[facing=north,lit=true]", px(5.5, 3, 11, 10.5, 13, 16));
        both("minecraft:lantern[hanging=false,waterlogged=false]", px(5, 0, 5, 11, 7, 11), px(6, 7, 6, 10, 9, 10));
        both("minecraft:soul_lantern[hanging=true,waterlogged=false]", px(5, 1, 5, 11, 8, 11), px(6, 8, 6, 10, 10, 10));
    }

    @Test
    void signsHaveNoCollision() {
        ghost("minecraft:oak_sign[rotation=3,waterlogged=false]", px(4, 0, 4, 12, 16, 12));
        ghost("minecraft:oak_wall_sign[facing=north,waterlogged=false]", px(0, 4.5, 14, 16, 12.5, 16));
        ghost("minecraft:oak_wall_sign[facing=south,waterlogged=false]", px(0, 4.5, 0, 16, 12.5, 2));
        ghost("minecraft:oak_wall_sign[facing=east,waterlogged=false]", px(0, 4.5, 0, 2, 12.5, 16));
        ghost("minecraft:oak_wall_sign[facing=west,waterlogged=false]", px(14, 4.5, 0, 16, 12.5, 16));
        ghost("minecraft:oak_hanging_sign[attached=false,rotation=0,waterlogged=false]", px(1, 0, 1, 15, 10, 15));
        outline("minecraft:oak_wall_hanging_sign[facing=north,waterlogged=false]", px(0, 14, 6, 16, 16, 10));
        outline("minecraft:oak_wall_hanging_sign[facing=east,waterlogged=false]", px(6, 14, 0, 10, 16, 16));
        ghost("minecraft:white_banner[rotation=0]", px(4, 0, 4, 12, 16, 12));
        ghost("minecraft:white_wall_banner[facing=north]", px(0, 0, 14, 16, 12.5, 16));
    }

    @Test
    void thinGroundCovers() {
        both("minecraft:white_carpet", px(0, 0, 0, 16, 1, 16));
        both("minecraft:moss_carpet", px(0, 0, 0, 16, 1, 16));
        both("minecraft:farmland[moisture=7]", px(0, 0, 0, 16, 15, 16));
        both("minecraft:dirt_path", px(0, 0, 0, 16, 15, 16));
        collision("minecraft:soul_sand", px(0, 0, 0, 16, 14, 16));
        outline("minecraft:soul_sand", Box3.FULL);
        collision("minecraft:mud", px(0, 0, 0, 16, 14, 16));
        collision("minecraft:snow[layers=1]");
        outline("minecraft:snow[layers=1]", px(0, 0, 0, 16, 2, 16));
        collision("minecraft:snow[layers=3]", px(0, 0, 0, 16, 4, 16));
        outline("minecraft:snow[layers=3]", px(0, 0, 0, 16, 6, 16));
        collision("minecraft:snow[layers=8]", px(0, 0, 0, 16, 14, 16));
        outline("minecraft:snow[layers=8]", Box3.FULL);
        ghost("minecraft:rail[shape=north_south,waterlogged=false]", px(0, 0, 0, 16, 2, 16));
        ghost("minecraft:powered_rail[powered=false,shape=ascending_east,waterlogged=false]", px(0, 0, 0, 16, 8, 16));
        ghost("minecraft:redstone_wire[east=none,north=none,power=0,south=none,west=none]", px(0, 0, 0, 16, 1, 16));
        both("minecraft:repeater[delay=1,facing=north,locked=false,powered=false]", px(0, 0, 0, 16, 2, 16));
    }

    @Test
    void ladders() {
        both("minecraft:ladder[facing=north,waterlogged=false]", px(0, 0, 13, 16, 16, 16));
        both("minecraft:ladder[facing=east,waterlogged=false]", px(0, 0, 0, 3, 16, 16));
        both("minecraft:ladder[facing=south,waterlogged=false]", px(0, 0, 0, 16, 16, 3));
        both("minecraft:ladder[facing=west,waterlogged=false]", px(13, 0, 0, 16, 16, 16));
    }

    @Test
    void scaffoldingIsItsPlateAndLegsAsTheSensorSeesIt() {
        // getCollisionShape with the empty context: isAbove answers its default (true), so SHAPE_STABLE
        var top = List.of(px(0, 14, 0, 16, 16, 16), px(0, 0, 0, 2, 16, 2), px(14, 0, 0, 16, 16, 2), px(0, 0, 14, 2, 16, 16), px(14, 0, 14, 16, 16, 16));
        collision("minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]", top.toArray(Box3[]::new));
        collision("minecraft:scaffolding[bottom=true,distance=5,waterlogged=false]", top.toArray(Box3[]::new));
        outline("minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]", top.toArray(Box3[]::new));
        var withPlate = new java.util.ArrayList<>(top);
        withPlate.add(px(0, 0, 0, 16, 2, 16));
        outline("minecraft:scaffolding[bottom=true,distance=5,waterlogged=false]", withPlate.toArray(Box3[]::new));
    }

    @Test
    void chainsFollowTheirAxis() {
        both("minecraft:iron_chain[axis=y,waterlogged=false]", px(6.5, 0, 6.5, 9.5, 16, 9.5));
        both("minecraft:chain[axis=x,waterlogged=false]", px(0, 6.5, 6.5, 16, 9.5, 9.5));
        both("minecraft:chain[axis=z]", px(6.5, 6.5, 0, 9.5, 9.5, 16));
    }

    @Test
    void buttonsLeversAndPlates() {
        ghost("minecraft:stone_button[face=wall,facing=north,powered=false]", px(5, 6, 14, 11, 10, 16));
        ghost("minecraft:stone_button[face=wall,facing=north,powered=true]", px(5, 6, 15, 11, 10, 16));
        ghost("minecraft:oak_button[face=floor,facing=east,powered=false]", px(6, 0, 5, 10, 2, 11));
        ghost("minecraft:oak_button[face=floor,facing=north,powered=false]", px(5, 0, 6, 11, 2, 10));
        ghost("minecraft:oak_button[face=ceiling,facing=north,powered=false]", px(5, 14, 6, 11, 16, 10));
        ghost("minecraft:lever[face=wall,facing=south,powered=false]", px(5, 4, 0, 11, 12, 6));
        ghost("minecraft:lever[face=floor,facing=north,powered=false]", px(5, 0, 4, 11, 6, 12));
        ghost("minecraft:lever[face=ceiling,facing=east,powered=false]", px(4, 10, 5, 12, 16, 11));
        ghost("minecraft:stone_pressure_plate[powered=false]", px(1, 0, 1, 15, 1, 15));
        ghost("minecraft:oak_pressure_plate[powered=true]", px(1, 0, 1, 15, 0.5, 15));
    }

    @Test
    void miscellany() {
        var hopper = V.collision("minecraft:hopper[enabled=true,facing=down]");
        assertTrue(hopper.size() > 1);
        assertTrue(hopper.stream().allMatch(b -> b.maxY() <= 1));
        outline("minecraft:hopper[enabled=true,facing=down]", px(0, 10, 0, 16, 16, 16), px(4, 4, 4, 12, 10, 12), px(6, 0, 6, 10, 4, 10));
        assertEquals(4, V.collision("minecraft:anvil[facing=north]").size());
        assertEquals(px(3, 10, 0, 13, 16, 16), V.collision("minecraft:anvil[facing=east]").get(3));
        assertEquals(px(0, 10, 3, 16, 16, 13), V.collision("minecraft:chipped_anvil[facing=north]").get(3));
        both("minecraft:lightning_rod[facing=up]", px(6, 0, 6, 10, 16, 10));
        both("minecraft:waxed_lightning_rod[facing=south]", px(6, 6, 0, 10, 10, 16));
        both("minecraft:oxidized_lightning_rod[facing=west]", px(0, 6, 6, 16, 10, 10));
        both("minecraft:end_rod[facing=up]", px(6, 0, 6, 10, 1, 10), px(7, 1, 7, 9, 16, 9));
        both("minecraft:end_rod[facing=down]", px(6, 15, 6, 10, 16, 10), px(7, 0, 7, 9, 15, 9));
        both("minecraft:end_rod[facing=north]", px(6, 6, 15, 10, 10, 16), px(7, 7, 0, 9, 9, 15));
        both("minecraft:candle[candles=1,lit=false,waterlogged=false]", px(7, 0, 7, 9, 6, 9));
        both("minecraft:red_candle[candles=2]", px(5, 0, 6, 11, 6, 9));
        both("minecraft:candle[candles=3]", px(5, 0, 6, 10, 6, 11));
        both("minecraft:candle[candles=4]", px(5, 0, 5, 11, 6, 10));
        both("minecraft:candle_cake[lit=false]", px(1, 0, 1, 15, 8, 15), px(7, 8, 7, 9, 14, 9));
        both("minecraft:player_head[rotation=0]", px(4, 0, 4, 12, 8, 12));
        ghost("minecraft:sweet_berry_bush[age=0]", px(3, 0, 3, 13, 8, 13));
        ghost("minecraft:sweet_berry_bush[age=3]", px(1, 0, 1, 15, 16, 15));
        ghost("minecraft:tripwire[attached=false,disarmed=false,east=false,north=false,powered=false,south=false,west=false]", px(0, 0, 0, 16, 8, 16));
        ghost("minecraft:tripwire[attached=true,disarmed=false,east=false,north=false,powered=false,south=false,west=false]", px(0, 1, 0, 16, 2.5, 16));
        both("minecraft:bamboo[age=0,leaves=none,stage=0]", px(6.5, 0, 6.5, 9.5, 16, 9.5));
    }

    @Test
    void shapesAreImmutableAndCached() {
        assertThrows(UnsupportedOperationException.class, () -> V.collision("minecraft:stone").add(Box3.FULL));
        assertThrows(UnsupportedOperationException.class, () -> V.outline("minecraft:air").add(Box3.FULL));
        assertSame(V.collision("minecraft:oak_stairs[facing=north,half=bottom,shape=straight]"),
                V.collision("minecraft:oak_stairs[facing=north,half=bottom,shape=straight]"));
        assertSame(ShapeTable.vanilla(), ShapeTable.vanilla());
    }

    @Test
    void exactEntriesWinOverVanilla() {
        var odd = List.of(px(0, 0, 0, 4, 4, 4));
        var table = ShapeTable.of(Map.of("minecraft:stone", odd), Map.of("minecraft:dirt", odd));
        assertEquals(odd, table.collision("minecraft:stone"));
        assertEquals(List.of(Box3.FULL), table.outline("minecraft:stone"));
        assertEquals(List.of(Box3.FULL), table.collision("minecraft:dirt"));
        assertEquals(odd, table.outline("minecraft:dirt"));
        assertEquals(List.of(), table.collision("minecraft:air"));
        var copy = new java.util.ArrayList<>(odd);
        var table2 = ShapeTable.of(Map.of("minecraft:stone", copy), Map.of());
        copy.clear();
        assertEquals(odd, table2.collision("minecraft:stone"));
        assertThrows(UnsupportedOperationException.class, () -> table2.collision("minecraft:stone").add(Box3.FULL));
    }

    @Test
    void sturdyFollowsTheCollision() {
        assertTrue(V.sturdy("minecraft:stone", Face.UP, Support.FULL));
        assertTrue(V.sturdy("minecraft:stone", Face.NORTH, Support.RIGID));
        assertFalse(V.sturdy("minecraft:air", Face.UP, Support.CENTER));
        String bottom = "minecraft:oak_slab[type=bottom]";
        assertFalse(V.sturdy(bottom, Face.UP, Support.FULL));
        assertTrue(V.sturdy(bottom, Face.DOWN, Support.FULL));
        assertTrue(V.sturdy("minecraft:oak_slab[type=top]", Face.UP, Support.FULL));
        assertFalse(V.sturdy("minecraft:oak_slab[type=top]", Face.DOWN, Support.FULL));
        // a fence post is 24/16 tall but still reaches the top face: a lantern or torch can stand on it
        String fence = "minecraft:oak_fence[east=false,north=false,south=false,west=false]";
        assertTrue(V.sturdy(fence, Face.UP, Support.CENTER));
        assertFalse(V.sturdy(fence, Face.UP, Support.FULL));
        assertTrue(V.sturdy("minecraft:glass_pane[east=false,north=false,south=false,west=false]", Face.UP, Support.CENTER));
        assertFalse(V.sturdy("minecraft:chest[facing=north,type=single]", Face.UP, Support.FULL));
        assertFalse(V.sturdy("minecraft:hopper[facing=down]", Face.UP, Support.FULL));
        // SupportType.RIGID asks for the rim alone: rails, repeaters and comparators lie on a hopper, not on a post
        assertTrue(V.sturdy("minecraft:hopper[facing=down]", Face.UP, Support.RIGID));
        assertFalse(V.sturdy(fence, Face.UP, Support.RIGID));
        assertFalse(V.sturdy("minecraft:torch", Face.UP, Support.CENTER));
        assertTrue(V.sturdy("minecraft:cobblestone_wall[east=none,north=none,south=none,up=true,west=none]", Face.UP, Support.CENTER));
        // exact entries take the same route
        var table = ShapeTable.of(Map.of("minecraft:odd", List.of(px(0, 0, 0, 16, 16, 16))), Map.of());
        assertTrue(table.sturdy("minecraft:odd", Face.DOWN, Support.FULL));
    }
}
