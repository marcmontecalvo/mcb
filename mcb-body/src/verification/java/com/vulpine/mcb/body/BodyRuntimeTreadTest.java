package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The decision BodyRuntime.treadWater applies each tick, without a server. */
public final class BodyRuntimeTreadTest {
    private record Key(int x, int y, int z) { }
    private static int checks;
    private static void check(boolean yes, String label) {
        checks++; if (!yes) throw new AssertionError(label);
    }
    private static Map<String,Object> water() {
        return Map.of("block","minecraft:water","fluid","minecraft:water","properties",Map.of("level","0"),"collision_boxes",List.of());
    }
    private static final Map<String,Object> AIR=Map.of("block","minecraft:air","collision_boxes",List.of(),"fluid","minecraft:empty");
    private static final Map<String,Object> STONE=
            Map.of("block","minecraft:stone","collision_boxes",List.of(List.of(0,0,0,1,1,1)),"fluid","minecraft:empty");

    private static void treadWaterHoldsJumpUntilHeadIsOutThenReleases() {
        // A 3-deep column of water (y -2..0) over stone, air above.
        var cells = new HashMap<Key,Map<String,Object>>();
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) {
            cells.put(new Key(x,-3,z),STONE);
            for (int y=-2;y<=0;y++) cells.put(new Key(x,y,z),water());
            for (int y=1;y<=5;y++) cells.put(new Key(x,y,z),AIR);
        }
        var geometry = new RouteGeometry((x,y,z)->cells.get(new Key(x,y,z)));
        var under = new RouteMotor.Pose(.5,-1.5,.5,0,0,0,false,20,true);
        var way = RouteMotor.treadWay(null,under,true,-1.5+1.62,geometry);
        check(way != null && way.jump(),"head under water: hold jump");
        var out = new RouteMotor.Pose(.5,-.4,.5,0,0,0,false,20,true);
        var floating = RouteMotor.treadWay(null,out,false,-.4+1.62,geometry);
        check(floating != null && floating.jump() && floating.forward()==0,"head out in deep water: keep jump held, don't bob");
        var shore = new RouteMotor.Pose(.5,1,.5,0,0,0,true,20,false);
        check(RouteMotor.treadWay(null,shore,false,2.62,geometry)==null,"out of the water: released");
    }

    public static void main(String[] args) {
        treadWaterHoldsJumpUntilHeadIsOutThenReleases();
        System.out.println("BodyRuntimeTread: "+checks+" checks passed");
    }
}
