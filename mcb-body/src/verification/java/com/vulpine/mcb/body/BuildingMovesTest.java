package com.vulpine.mcb.body;

import java.util.List;
import java.util.Map;

/** The body opens what a hand opens on the route (openDoors asks wantsOpening per cell): doors, gates and wooden trapdoors. */
public final class BuildingMovesTest {
    public static void main(String[] args) {
        for (String block : List.of("minecraft:oak_trapdoor", "minecraft:spruce_trapdoor", "minecraft:oak_door", "minecraft:oak_fence_gate")) {
            if (!BuildingMoves.wantsOpening(block, false, false)) throw new AssertionError("closed " + block + " is opened");
            if (BuildingMoves.wantsOpening(block, true, false)) throw new AssertionError("open " + block + " is left");
            if (BuildingMoves.wantsOpening(block, false, true)) throw new AssertionError("kept shut " + block + " is left");
        }
        if (BuildingMoves.wantsOpening("minecraft:iron_trapdoor", false, false)) throw new AssertionError("iron trapdoor");
        if (BuildingMoves.wantsOpening("minecraft:iron_door", false, false)) throw new AssertionError("iron door");
        if (BuildingMoves.wantsOpening("minecraft:stone", false, false)) throw new AssertionError("stone");

        var hatch = Map.<String, Object>of("block", "minecraft:oak_trapdoor", "collision_boxes", List.of(List.of(0.0, 13 / 16.0, 0.0, 1.0, 1.0, 1.0)),
            "properties", Map.of("half", "top", "open", "false", "facing", "north"));
        if (BuildingMoves.view(hatch, true, true).get("collision_boxes").equals(hatch.get("collision_boxes"))) throw new AssertionError("route reads the hatch shut");
        if (BuildingMoves.view(hatch, false, true) != hatch) throw new AssertionError("without door permission the hatch stays");
        var iron = Map.<String, Object>of("block", "minecraft:iron_trapdoor", "collision_boxes", List.of(List.of(0.0, 13 / 16.0, 0.0, 1.0, 1.0, 1.0)),
            "properties", Map.of("half", "top", "open", "false", "facing", "north"));
        if (BuildingMoves.view(iron, true, true) != iron) throw new AssertionError("iron trapdoor stays");
        System.out.println("BuildingMoves: trapdoors open on the route, iron stays shut");
    }
}
