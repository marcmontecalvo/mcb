package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.reach.BlockTable.Fluid;
import com.vulpine.mcb.core.reach.BlockTable.SupportKind;
import com.vulpine.mcb.core.world.Cell;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BlockTableTest {
    private static final BlockTable T = BlockTable.fromPackDir(Golden.files().path("reach/pack"));
    private static final Cell AT = new Cell(10, 64, 10);

    @Test
    void theVanillaTableIsThePackInBasesJar() {
        BlockTable vanilla = BlockTable.vanilla();
        assertEquals("minecraft:torch", vanilla.item("minecraft:wall_torch[facing=north]"));
        assertTrue(vanilla.gravity("minecraft:sand"));
        assertTrue(vanilla.replaceable("minecraft:short_grass"));
        assertEquals(1.5, vanilla.hardness("minecraft:stone"), 1e-6);
    }

    @Test
    void unknownBlocksAnswerConservatively() {
        String s = "minecraft:made_up_block[facing=north]";
        assertFalse(T.known(s));
        assertNull(T.item(s));
        assertFalse(T.gravity(s));
        assertEquals(SupportKind.NONE, T.support(s).kind());
        assertNull(T.support(s).cell(AT));
        assertFalse(T.replaceable(s));
        assertEquals(Fluid.NONE, T.fluid(s));
        assertFalse(T.liquid(s));
        assertFalse(T.fullCube(s));
        assertFalse(T.sweptOnPlace(s));
        assertEquals(1.0, T.hardness(s));
        assertEquals(List.of(), T.toolKinds(s));
        assertTrue(T.harvestable(s, null));
        assertTrue(T.known("minecraft:stone"));
        assertThrows(IllegalArgumentException.class, () -> T.known("minecraft:stone["));
    }

    @Test
    void itemFactsComeFromTheEntry() {
        assertEquals("minecraft:torch", T.item("minecraft:wall_torch[facing=north]"));
        assertEquals("minecraft:stone", T.item("minecraft:stone"));
        assertNull(T.item("minecraft:air"));
        assertNull(T.item("minecraft:water[level=0]"));
        assertTrue(T.gravity("minecraft:sand"));
        assertFalse(T.gravity("minecraft:stone"));
        assertTrue(T.fullCube("minecraft:stone"));
        assertFalse(T.fullCube("minecraft:oak_slab[type=bottom,waterlogged=false]"));
        assertEquals(1.5, T.hardness("minecraft:stone"));
        assertTrue(T.hardness("minecraft:bedrock") < 0);
    }

    @Test
    void supportFollowsThePackFact() {
        var below = T.support("minecraft:short_grass");
        assertEquals(SupportKind.BELOW, below.kind());
        assertEquals(Face.DOWN, below.side());
        assertEquals(new Cell(10, 63, 10), below.cell(AT));
        var wall = T.support("minecraft:wall_torch[facing=east]");
        assertEquals(SupportKind.FACING_OPPOSITE, wall.kind());
        assertEquals(Face.WEST, wall.side());
        assertEquals(new Cell(9, 64, 10), wall.cell(AT));
        assertEquals(SupportKind.NONE, T.support("minecraft:stone").kind());
        assertNull(T.support("minecraft:stone").side());
        // a wall torch with no facing has no resolvable side
        assertNull(T.support("minecraft:wall_torch").side());
    }

    @Test
    void anyFaceUsesTheFaceProperty() {
        String button = "minecraft:stone_button[face=%s,facing=north,powered=false]";
        var floor = T.support(button.formatted("floor"));
        assertEquals(SupportKind.ANY_FACE, floor.kind());
        assertEquals(Face.DOWN, floor.side());
        assertEquals(Face.UP, T.support(button.formatted("ceiling")).side());
        assertEquals(Face.SOUTH, T.support(button.formatted("wall")).side());
        assertNull(T.support("minecraft:stone_button").side());
    }

    @Test
    void lanternsHangOrStandWhateverThePackSays() {
        var hanging = T.support("minecraft:lantern[hanging=true,waterlogged=false]");
        assertEquals(SupportKind.ABOVE, hanging.kind());
        assertEquals(Face.UP, hanging.side());
        var standing = T.support("minecraft:soul_lantern[hanging=false,waterlogged=false]");
        assertEquals(SupportKind.BELOW, standing.kind());
        assertEquals(Face.DOWN, standing.side());
    }

    @Test
    void fluidsByNameLevelAndWaterlogging() {
        assertEquals(Fluid.WATER, T.fluid("minecraft:water[level=0]"));
        assertEquals(Fluid.WATER, T.fluid("minecraft:water"));
        assertEquals(Fluid.FLOWING_WATER, T.fluid("minecraft:water[level=3]"));
        assertEquals(Fluid.LAVA, T.fluid("minecraft:lava[level=0]"));
        assertEquals(Fluid.FLOWING_LAVA, T.fluid("minecraft:lava[level=8]"));
        for (String wet : List.of("bubble_column[drag=true]", "kelp[age=3]", "kelp_plant", "seagrass", "tall_seagrass[half=upper]")) {
            assertEquals(Fluid.WATER, T.fluid("minecraft:" + wet), wet);
        }
        assertEquals(Fluid.WATER, T.fluid("minecraft:oak_slab[type=top,waterlogged=true]"));
        assertEquals(Fluid.NONE, T.fluid("minecraft:oak_slab[type=top,waterlogged=false]"));
        assertEquals(Fluid.NONE, T.fluid("minecraft:stone"));
        assertTrue(T.liquid("minecraft:water[level=5]"));
        assertTrue(T.liquid("minecraft:lava[level=0]"));
        assertTrue(T.liquid("minecraft:bubble_column"));
        assertFalse(T.liquid("minecraft:seagrass"));
        assertFalse(T.liquid("minecraft:oak_slab[type=top,waterlogged=true]"));
    }

    @Test
    void replaceableFollowsTheTagWithSnowOnlyAtOneLayer() {
        for (String yes : List.of("minecraft:air", "minecraft:cave_air", "minecraft:short_grass", "minecraft:tall_grass[half=lower]",
                "minecraft:water[level=0]", "minecraft:lava[level=2]", "minecraft:vine[east=false,north=false,south=false,up=true,west=false]",
                "minecraft:snow[layers=1]", "minecraft:fern")) {
            assertTrue(T.replaceable(yes), yes);
        }
        for (String no : List.of("minecraft:stone", "minecraft:dirt", "minecraft:snow[layers=2]", "minecraft:snow[layers=8]",
                "minecraft:oak_slab[type=bottom,waterlogged=false]", "minecraft:made_up")) {
            assertFalse(T.replaceable(no), no);
        }
    }

    @Test
    void sweptOnPlaceIsTheDryInstantlyBrokenReplaceables() {
        assertTrue(T.sweptOnPlace("minecraft:short_grass"));
        assertTrue(T.sweptOnPlace("minecraft:fern"));
        assertTrue(T.sweptOnPlace("minecraft:dead_bush") || !T.replaceable("minecraft:dead_bush"));
        assertFalse(T.sweptOnPlace("minecraft:snow[layers=1]"), "hardness 0.1");
        assertFalse(T.sweptOnPlace("minecraft:vine[east=false,north=false,south=false,up=true,west=false]"), "hardness 0.2");
        assertFalse(T.sweptOnPlace("minecraft:seagrass"), "wet");
        assertFalse(T.sweptOnPlace("minecraft:water[level=0]"));
        assertFalse(T.sweptOnPlace("minecraft:stone"));
        // air is no occupant: nothing to punch out
        assertFalse(T.sweptOnPlace("minecraft:air"));
    }

    @Test
    void toolKindsAndHarvesting() {
        assertEquals(List.of("pickaxe"), T.toolKinds("minecraft:stone"));
        assertEquals(List.of("shovel"), T.toolKinds("minecraft:dirt"));
        assertTrue(T.harvestable("minecraft:dirt", null));
        assertFalse(T.harvestable("minecraft:stone", null));
        assertFalse(T.harvestable("minecraft:stone", "minecraft:iron_shovel"));
        assertFalse(T.harvestable("minecraft:stone", "minecraft:stick"));
        assertFalse(T.harvestable("minecraft:stone", "minecraft:not_an_item"));
        assertTrue(T.harvestable("minecraft:stone", "minecraft:wooden_pickaxe"));
        assertTrue(T.harvestable("minecraft:stone", "minecraft:golden_pickaxe"));
        // tiers: stone < iron < diamond < netherite
        assertFalse(T.harvestable("minecraft:iron_ore", "minecraft:wooden_pickaxe"));
        assertTrue(T.harvestable("minecraft:iron_ore", "minecraft:stone_pickaxe"));
        assertFalse(T.harvestable("minecraft:diamond_ore", "minecraft:stone_pickaxe"));
        assertTrue(T.harvestable("minecraft:diamond_ore", "minecraft:iron_pickaxe"));
        assertFalse(T.harvestable("minecraft:obsidian", "minecraft:iron_pickaxe"));
        assertTrue(T.harvestable("minecraft:obsidian", "minecraft:diamond_pickaxe"));
        assertTrue(T.harvestable("minecraft:obsidian", "minecraft:netherite_pickaxe"));
        assertTrue(T.harvestable("minecraft:snow[layers=3]", "minecraft:wooden_shovel"));
        assertFalse(T.harvestable("minecraft:snow[layers=3]", null));
    }

    @Test
    void breakTicksMatchVanillaDestroyProgress() {
        // dirt: hardness 0.5 and no tool needed, so even the hand drops it: 1/0.5/30 per tick = 15 ticks
        assertEquals(15, T.breakTicks("minecraft:dirt", null, true, false));
        assertEquals(3, T.breakTicks("minecraft:dirt", "minecraft:iron_shovel", true, false), "6/0.5/30 = 0.4");
        assertEquals(10, T.breakTicks("minecraft:oak_log[axis=y]", "minecraft:iron_axe", true, false), "6/2/30 = 0.1");
        // stone by hand is not harvestable: 1/1.5/100
        assertEquals(150, T.breakTicks("minecraft:stone", null, true, false));
        assertEquals(150, T.breakTicks("minecraft:stone", "minecraft:iron_sword", true, false), "a sword is no pickaxe");
        assertEquals(8, T.breakTicks("minecraft:stone", "minecraft:iron_pickaxe", true, false), "6/1.5/30 = 0.133");
        // 0.2 in water, 0.2 off the ground, both multiply
        assertEquals(13, T.breakTicks("minecraft:dirt", "minecraft:iron_shovel", true, true));
        assertEquals(13, T.breakTicks("minecraft:dirt", "minecraft:iron_shovel", false, false));
        assertEquals(63, T.breakTicks("minecraft:dirt", "minecraft:iron_shovel", false, true));
        assertEquals(188, T.breakTicks("minecraft:obsidian", "minecraft:diamond_pickaxe", true, false));
        assertEquals(834, T.breakTicks("minecraft:obsidian", "minecraft:iron_pickaxe", true, false));
        // instant and unbreakable
        assertEquals(0, T.breakTicks("minecraft:short_grass", null, true, false));
        assertEquals(0, T.breakTicks("minecraft:snow[layers=1]", "minecraft:iron_shovel", true, false));
        assertEquals(-1, T.breakTicks("minecraft:bedrock", "minecraft:diamond_pickaxe", true, false));
    }

    @Test
    void bestToolPrefersHarvestingThenSpeed() {
        assertEquals("minecraft:iron_pickaxe", T.bestTool("minecraft:stone", inv("minecraft:stone_pickaxe", "minecraft:iron_pickaxe", "minecraft:oak_planks")));
        assertEquals("minecraft:golden_shovel", T.bestTool("minecraft:dirt", inv("minecraft:iron_pickaxe", "minecraft:wooden_shovel", "minecraft:golden_shovel")));
        // the only harvesting tool wins over a faster one that cannot
        assertEquals("minecraft:iron_pickaxe", T.bestTool("minecraft:diamond_ore", inv("minecraft:iron_pickaxe", "minecraft:golden_pickaxe")));
        // nothing harvests, but a stone pickaxe is still faster than a hand
        assertEquals("minecraft:stone_pickaxe", T.bestTool("minecraft:diamond_ore", inv("minecraft:stone_pickaxe")));
        // wrong kinds (speed 1) never beat the hand
        assertNull(T.bestTool("minecraft:stone", inv("minecraft:iron_axe", "minecraft:iron_sword")));
        assertNull(T.bestTool("minecraft:stone", Inventory.empty(36)));
        assertNull(T.bestTool("minecraft:dirt", inv("minecraft:diamond_pickaxe")));
        // a tool that makes a hand-failing block drop beats the hand even at speed 1
        assertEquals("minecraft:wooden_shovel", T.bestTool("minecraft:snow[layers=2]", inv("minecraft:wooden_shovel")));
    }

    @Test
    void lowestToolConservesHigherTiersAndUsesMostWornFirst() {
        assertEquals("minecraft:wooden_shovel",
            T.lowestTool("minecraft:dirt", inv("minecraft:diamond_shovel", "minecraft:wooden_shovel")));
        assertNull(T.lowestTool("minecraft:dirt", inv("minecraft:diamond_pickaxe")));
        assertEquals("minecraft:wooden_pickaxe",
            T.lowestTool("minecraft:stone", inv("minecraft:diamond_pickaxe", "minecraft:iron_pickaxe", "minecraft:wooden_pickaxe")));
        // iron_ore skips wooden (cannot harvest) and saves diamond
        assertEquals("minecraft:stone_pickaxe",
            T.lowestTool("minecraft:iron_ore", inv("minecraft:wooden_pickaxe", "minecraft:stone_pickaxe", "minecraft:diamond_pickaxe")));
        // obsidian requires diamond+
        assertEquals("minecraft:diamond_pickaxe",
            T.lowestTool("minecraft:obsidian", inv("minecraft:iron_pickaxe", "minecraft:diamond_pickaxe", "minecraft:netherite_pickaxe")));
        // instant-break and unbreakable blocks need no tool
        assertNull(T.lowestTool("minecraft:scaffolding", inv("minecraft:diamond_axe")));
        assertNull(T.lowestTool("minecraft:short_grass", inv("minecraft:diamond_shovel")));
        assertNull(T.lowestTool("minecraft:lily_pad", inv("minecraft:diamond_axe")));
        assertNull(T.lowestTool("minecraft:bedrock", inv("minecraft:diamond_pickaxe")));
        // same tier breaks ties by smallest remaining durability fraction, then item id
        Inventory wornWooden = new Inventory(Map.of("minecraft:wooden_pickaxe", 1, "minecraft:golden_pickaxe", 1), 10,
            Map.of("minecraft:wooden_pickaxe", List.of(10)));
        assertEquals("minecraft:wooden_pickaxe", T.lowestTool("minecraft:stone", wornWooden));
        Inventory wornCopperAndStone = new Inventory(Map.of("minecraft:stone_pickaxe", 1, "minecraft:copper_pickaxe", 1), 10,
            Map.of("minecraft:stone_pickaxe", List.of(100), "minecraft:copper_pickaxe", List.of(50)));
        assertEquals("minecraft:copper_pickaxe", T.lowestTool("minecraft:iron_ore", wornCopperAndStone));
        Inventory equalWear = new Inventory(Map.of("minecraft:wooden_pickaxe", 1, "minecraft:golden_pickaxe", 1), 10);
        assertEquals("minecraft:golden_pickaxe", T.lowestTool("minecraft:stone", equalWear));
    }

    @Test
    void equalToolsTieBreakByItemId() {
        var items = new JsonObject();
        var map = new JsonObject();
        for (String id : List.of("minecraft:b_pick", "minecraft:a_pick")) {
            var tool = new JsonObject();
            tool.addProperty("kind", "pickaxe");
            tool.addProperty("tier", "iron");
            tool.addProperty("speed", 6.0);
            var item = new JsonObject();
            item.add("tool", tool);
            map.add(id, item);
        }
        items.add("items", map);
        var block = new JsonObject();
        block.addProperty("hardness", 1.0);
        block.addProperty("needs_correct_tool", false);
        var kinds = new JsonArray();
        kinds.add("pickaxe");
        block.add("mineable", kinds);
        var blocks = new JsonObject();
        var all = new JsonObject();
        all.add("minecraft:rock", block);
        blocks.add("blocks", all);
        var table = BlockTable.fromPack(blocks.toString(), "{\"blocks\":{}}", items.toString());
        assertEquals("minecraft:a_pick", table.bestTool("minecraft:rock", inv("minecraft:b_pick", "minecraft:a_pick")));
    }

    @Test
    void fromPackDirReadsTheThreeFiles() throws Exception {
        var dir = Files.createTempDirectory("pack");
        var src = Golden.files().path("reach/pack");
        for (String f : List.of("blocks.json", "tags.json", "items.json")) Files.copy(src.resolve(f), dir.resolve(f));
        assertTrue(BlockTable.fromPackDir(dir).known("minecraft:stone"));
    }

    /** Every recorded Python row: support kind and cell agree; replaceable agrees except where Python's hand list is looser. */
    @Test
    void goldenStatesAgreeWithPython() {
        var rows = Golden.files().json("states/states.json").getAsJsonObject().getAsJsonArray("rows");
        var supportMismatches = new ArrayList<String>();
        var replaceableMismatches = new ArrayList<String>();
        for (var e : rows) {
            var row = e.getAsJsonObject();
            String state = row.get("state").getAsString();
            var support = T.support(state);
            String kind = row.get("support_kind").isJsonNull() ? null : row.get("support_kind").getAsString();
            var offset = row.get("support_cell_offset");
            Cell want = offset.isJsonNull() ? null
                    : new Cell(offset.getAsJsonArray().get(0).getAsInt(), offset.getAsJsonArray().get(1).getAsInt(), offset.getAsJsonArray().get(2).getAsInt());
            String got = support.kind().name().toLowerCase();
            if (!(kind == null ? "none" : kind).equals(got) || !java.util.Objects.equals(want, support.cell(new Cell(0, 0, 0)))) {
                supportMismatches.add(state);
            }
            if (row.get("is_replaceable").getAsBoolean() != T.replaceable(state)) replaceableMismatches.add(state);
        }
        assertEquals(138, rows.size());
        assertEquals(List.of(), supportMismatches);
        // Python's REPLACEABLE is a hand list by block id. It treats every snow depth as replaceable, while vanilla
        // SnowLayerBlock.canBeReplaced allows only layers=1 for a non-snow item (what the table answers); and it omits
        // blocks that are in the vanilla #replaceable tag: fire, bubble_column, seagrass, tall_seagrass.
        assertEquals(List.of("minecraft:bubble_column[drag=true]",
                "minecraft:fire[age=0,east=false,north=false,south=false,up=false,west=false]", "minecraft:seagrass",
                "minecraft:snow[layers=2]", "minecraft:tall_seagrass[half=lower]"), replaceableMismatches);
    }

    @Test
    void footholdAcceptsCheapFullCubesAndRejectsHazardsValuablesAndSoftBlocks() {
        assertTrue(T.foothold("minecraft:dirt"));
        // an item with a pattern or a name of its own is wanted for itself; one bot's work ended on this one (live tower, December 31)
        assertFalse(T.foothold("minecraft:black_banner{\"minecraft:banner_patterns\":[{\"color\":\"white\",\"pattern\":\"minecraft:border\"}]}"));
        assertFalse(T.foothold("minecraft:stone{\"minecraft:custom_name\":\"Corner\"}"));
        assertTrue(T.foothold("minecraft:cobblestone"));
        assertTrue(T.foothold("minecraft:stone"));
        assertFalse(T.foothold("minecraft:chest"));
        assertFalse(T.foothold("minecraft:obsidian"));
        assertFalse(T.foothold("minecraft:furnace"));
        assertFalse(T.foothold("minecraft:tnt"));
        assertFalse(T.foothold("minecraft:diamond_block"));
        assertFalse(T.foothold("minecraft:sand"));
        assertFalse(T.foothold("minecraft:oak_slab"));
        assertFalse(T.foothold("minecraft:scaffolding"));
        assertFalse(T.foothold("minecraft:iron_ore"));
        assertFalse(T.foothold("minecraft:raw_iron_block"));
        assertFalse(T.foothold("minecraft:copper_block"));
        assertFalse(T.foothold("minecraft:shulker_box"));
        assertFalse(T.foothold("minecraft:apple"));
        assertFalse(T.foothold(null));
    }

    private static Inventory inv(String... items) {
        var counts = new java.util.HashMap<String, Integer>();
        for (String i : items) counts.put(i, 1);
        return new Inventory(Map.copyOf(counts), 10);
    }

    @Test
    void chorusStandsOnWhatItGrewFrom() {
        Cell at = new Cell(0, 5, 0);
        assertEquals(new Cell(0, 4, 0), BlockTable.vanilla().support("minecraft:chorus_plant[down=true,east=true,north=false,south=false,up=true,west=false]").cell(at));
        assertEquals(new Cell(1, 5, 0), BlockTable.vanilla().support("minecraft:chorus_plant[down=false,east=true,north=false,south=false,up=true,west=false]").cell(at));
    }
}
