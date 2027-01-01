package com.vulpine.mcb.body;

public final class PlacementLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        var target = PlacementLogic.parse("minecraft:oak_stairs[half=bottom,facing=north,shape=straight]");
        check(target.block().equals("minecraft:oak_stairs") && target.properties().size() == 3, "parse");
        check(PlacementLogic.render(target).equals("minecraft:oak_stairs[facing=north,half=bottom,shape=straight]"), "render sorted");
        check(PlacementLogic.parse("stone").block().equals("minecraft:stone"), "bare id gets namespace");

        var placed = PlacementLogic.parse("minecraft:oak_stairs[facing=north,half=bottom,shape=inner_left,waterlogged=false]");
        check(PlacementLogic.matches(target, placed), "shape and waterlogged ignored");
        check(!PlacementLogic.matches(target, PlacementLogic.parse("minecraft:oak_stairs[facing=east,half=bottom]")), "facing differs");
        check(!PlacementLogic.matches(target, PlacementLogic.parse("minecraft:oak_stairs[facing=north,half=top]")), "half differs");
        check(!PlacementLogic.matches(target, PlacementLogic.parse("minecraft:stone")), "block differs");
        check(PlacementLogic.matches(PlacementLogic.parse("minecraft:jukebox[has_record=true]"), PlacementLogic.parse("minecraft:jukebox[has_record=false]")),
            "a jukebox is placed empty (storeroom run 20261223T064522685944Z)");
        check(PlacementLogic.matches(PlacementLogic.parse("minecraft:oak_log"), PlacementLogic.parse("minecraft:oak_log[axis=x]")),
                "unnamed property is free");
        check(!PlacementLogic.matches(PlacementLogic.parse("minecraft:oak_log[axis=x]"), PlacementLogic.parse("minecraft:oak_log[axis=y]")),
                "axis differs");
        check(PlacementLogic.matches(PlacementLogic.parse("minecraft:oak_door[open=true,half=lower]"),
                PlacementLogic.parse("minecraft:oak_door[open=false,half=lower]")), "open ignored");
        // The placer judges a candidate by the build's own table: a straight rail whose shape the
        // build would break as wrong must not be accepted (run 20261207T064200753928Z placed a
        // detector_rail north_south for an east_west target, broke it twice and ran out).
        var eastWest = PlacementLogic.parse("minecraft:detector_rail[powered=false,shape=east_west]");
        check(!PlacementLogic.matches(eastWest, PlacementLogic.parse("minecraft:detector_rail[powered=false,shape=north_south]")),
                "a straight rail's shape must match");
        check(PlacementLogic.matches(eastWest, PlacementLogic.parse("minecraft:detector_rail[powered=false,shape=east_west,waterlogged=false]")),
                "the same straight rail matches");
        check(PlacementLogic.stands(eastWest, PlacementLogic.parse("minecraft:detector_rail[powered=false,shape=north_south]")),
                "the rails beside it may turn it once it lies");
        check(!PlacementLogic.stands(eastWest, PlacementLogic.parse("minecraft:rail[shape=east_west]")), "another rail is another block");
        check(!PlacementLogic.stands(PlacementLogic.parse("minecraft:oak_log[axis=x]"), PlacementLogic.parse("minecraft:oak_log[axis=y]")), "any other block as before");
        // Curves and slopes come from the neighbouring rails, not from the click.
        check(PlacementLogic.matches(PlacementLogic.parse("minecraft:rail[shape=north_east]"),
                PlacementLogic.parse("minecraft:rail[shape=north_south]")), "a curved rail target takes a straight rail");
        check(PlacementLogic.matches(PlacementLogic.parse("minecraft:powered_rail[powered=false,shape=ascending_east]"),
                PlacementLogic.parse("minecraft:powered_rail[powered=false,shape=east_west]")), "a sloped rail target takes a flat rail");
        // Connections follow the neighbours, as the build's table says.
        check(PlacementLogic.matches(PlacementLogic.parse("minecraft:oak_fence[east=true,north=false,south=false,west=true]"),
                PlacementLogic.parse("minecraft:oak_fence[east=false,north=false,south=false,west=false]")), "fence sides ignored");
        check(PlacementLogic.matches(PlacementLogic.parse("minecraft:farmland[moisture=7]"),
                PlacementLogic.parse("minecraft:farmland[moisture=0]")), "farmland moisture ignored as the build does");
        boolean threw = false;
        try { PlacementLogic.parse("minecraft:oak_stairs[facing]"); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "malformed rejected");

        check(PlacementLogic.yawFor("south") == 0f && PlacementLogic.yawFor("west") == 90f
                && PlacementLogic.yawFor("north") == 180f && PlacementLogic.yawFor("east") == -90f, "yaws");
        var order = PlacementLogic.yawOrder(target);
        check(order.size() == 4 && order.get(0).equals("north") && order.get(1).equals("south"), "yaw order " + order);
        check(PlacementLogic.yawOrder(PlacementLogic.parse("minecraft:stone")).size() == 4, "default yaw order");

        check(PlacementLogic.yaws(target).equals(java.util.List.of(180f, 0f, -90f, 90f)), "yaws of a facing " + PlacementLogic.yaws(target));
        for (int r = 0; r < 16; r++) {
            var yaws = PlacementLogic.yaws(PlacementLogic.parse("minecraft:oak_sign[rotation=" + r + "]"));
            check(((yaws.get(0) + 540) % 360) == r * 22.5f && ((yaws.get(1) + 360) % 360) == r * 22.5f, "yaws of rotation " + r + " " + yaws);
        }
        check(PlacementLogic.sneaks(PlacementLogic.parse("minecraft:oak_hanging_sign[attached=false,rotation=4]")).length == 2
                && PlacementLogic.sneaks(PlacementLogic.parse("minecraft:oak_hanging_sign[attached=true,rotation=4]")).length == 1
                && PlacementLogic.sneaks(PlacementLogic.parse("minecraft:scaffolding")).length == 2, "who reads the sneak key");
        var left = PlacementLogic.parse("minecraft:chest[facing=south,type=left]");
        check("single".equals(PlacementLogic.now(left, "minecraft:air").properties().get("type"))
                && "single".equals(PlacementLogic.now(left, null).properties().get("type"))
                && "single".equals(PlacementLogic.now(left, "minecraft:chest[facing=east,type=single]").properties().get("type"))
                && "single".equals(PlacementLogic.now(left, "minecraft:trapped_chest[facing=south,type=single]").properties().get("type")),
            "the first half goes down as a single chest");
        check(PlacementLogic.now(left, "minecraft:chest[facing=south,type=single,waterlogged=false]").equals(left)
                && PlacementLogic.sneaks(left).length == 2, "the second half joins the first");
        var single = PlacementLogic.parse("minecraft:chest[facing=south,type=single]");
        check(PlacementLogic.now(single, "minecraft:chest[facing=south,type=single]").equals(single)
                && PlacementLogic.sneaks(single).length == 1, "a single chest stays single");

        check(PlacementLogic.HIT_OFFSETS.length == 19 && PlacementLogic.HIT_OFFSETS[0][0] == 0, "hit grid");
        check(PlacementLogic.offsets(true).length == 19 && PlacementLogic.offsets(false).length == 23, "and the rim of what does not fill its cell");
        for (String face : new String[] {"up", "down", "north", "south", "east", "west"}) {
            double[] centre = PlacementLogic.facePoint(face, 0, 0);
            double[] quarter = PlacementLogic.facePoint(face, 0.25, -0.25);
            int axis = centre[0] != 0 ? 0 : centre[1] != 0 ? 1 : 2;
            check(Math.abs(centre[axis]) == 0.5 && quarter[axis] == centre[axis], "points stay on the " + face + " plane");
        }
        check(Math.abs(PlacementLogic.facePlane(true, 0, 0.875) - 0.375) < 1e-9, "chest top is at y=0.875");
        check(PlacementLogic.facePlane(true, 0, 1) == 0.5 && PlacementLogic.facePlane(false, 0, 1) == -0.5, "cube planes");
        check(Math.abs(PlacementLogic.pitchTo(0, -1, 1) - 45f) < 1e-4, "looking down is positive pitch");
        check(Math.abs(PlacementLogic.pitchTo(0, 0, 3)) < 1e-4, "level pitch");
        // A bridge: the top of any block of a horizontal scaffolding run beside the cell, clicked not
        // sneaking with the heading toward the cell, puts the block past the run (ScaffoldingBlockItem
        // walks at most 7 cells sideways).
        check(PlacementLogic.scaffoldRun(k -> false) == 0, "no run");
        check(PlacementLogic.scaffoldRun(k -> k <= 3) == 3, "run of three");
        check(PlacementLogic.scaffoldRun(k -> true) == 7, "the item walks 7 cells at most");
        check(PlacementLogic.scaffoldRun(k -> k != 2) == 1, "a gap ends the run");
        // Plants and candles: what nobody sees of them does not make a placement wrong.
        check(PlacementLogic.matches(PlacementLogic.parse("minecraft:kelp"), PlacementLogic.parse("minecraft:kelp[age=17]")), "a random age is right");
        check(PlacementLogic.matches(PlacementLogic.parse("minecraft:vine[north=true]"),
                PlacementLogic.parse("minecraft:vine[east=false,north=true,south=false,up=true,west=false]")), "one side of a vine");
        check(!PlacementLogic.matches(PlacementLogic.parse("minecraft:red_candle[candles=2,lit=false]"),
                PlacementLogic.parse("minecraft:red_candle[candles=1,lit=false,waterlogged=false]")), "one candle is not two");
        System.out.println("PlacementLogicTest ok");
    }
}
