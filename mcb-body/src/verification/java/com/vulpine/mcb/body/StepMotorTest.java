package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.nav.StepRules;
import com.vulpine.mcb.core.item.TerrainBlocks;

/** Plan admission must reject policy/shape violations before any player input. */
public final class StepMotorTest {
    private static int checks;
    private static void reject(JsonObject request) {
        try { new StepMotor(request); throw new AssertionError("Bad native step admitted"); }
        catch(IllegalArgumentException|IllegalStateException expected) { checks++; }
    }
    private static JsonObject bad2(JsonObject request,String key,String json) {
        var copy=request.deepCopy(); var plan=copy.getAsJsonObject("plan");
        plan.add(key,JsonParser.parseString(json.startsWith("[")?json:"\""+json+"\"")); return copy;
    }
    public static void main(String[] args) {
        var request=JsonParser.parseString("""
          {"step_id":"s","plan":{"source":[0,1,0],"target":[1,1,0],"breaks":[[1,1,0]],"places":[],"kind":"step","exit":null},
          "terrain_policy":{"allow_break":true,"allow_place":true,"break_budget":8,"place_budget":8,"reserve":{},
          "interaction_tick_limit":160,"material_allowlist":["minecraft:cobblestone","minecraft:dirt"],"protected_blocks":[],
          "protected_positions":[],"allow_bridge":false,"allow_pillar":false,"max_support_stack":1}}
          """).getAsJsonObject();
        if(!new StepMotor(request).active()) throw new AssertionError("valid cut"); checks++;
        var bad=request.deepCopy(); bad.getAsJsonObject("terrain_policy").addProperty("allow_break",false); reject(bad);
        bad=request.deepCopy(); bad.getAsJsonObject("terrain_policy").addProperty("break_budget",0); reject(bad);
        bad=request.deepCopy(); bad.getAsJsonObject("terrain_policy").addProperty("break_budget",true); reject(bad);
        bad=request.deepCopy(); bad.getAsJsonObject("plan").add("target",JsonParser.parseString("[2,1,0]")); reject(bad);
        bad=request.deepCopy(); bad.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[0,0,0]]")); reject(bad);
        bad=request.deepCopy(); bad.getAsJsonObject("terrain_policy").add("protected_positions",JsonParser.parseString("[[1,1,0]]")); reject(bad);
        bad=request.deepCopy(); bad.getAsJsonObject("terrain_policy").add("material_allowlist",JsonParser.parseString("[\"tnt\"]")); reject(bad);
        // Which blocks are temporaries is the navigator.s choice (Abilities.foothold); the motor needs an id.
        var cutOnly=request.deepCopy(); cutOnly.getAsJsonObject("terrain_policy").add("material_allowlist",JsonParser.parseString("[]"));
        if(!new StepMotor(cutOnly).active()) throw new AssertionError("a cut needs no building block"); checks++;
        var planks=request.deepCopy(); planks.getAsJsonObject("terrain_policy").add("material_allowlist",JsonParser.parseString("[\"minecraft:oak_planks\"]"));
        if(!new StepMotor(planks).active()) throw new AssertionError("planks as a temporary"); checks++;
        bad=request.deepCopy(); bad.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[1,1,0],[1,1,0]]")); reject(bad);
        bad=request.deepCopy(); bad.getAsJsonObject("plan").add("source",JsonParser.parseString("[0,1.5,0]")); reject(bad);
        bad=request.deepCopy(); bad.getAsJsonObject("plan").addProperty("kind","pillar"); reject(bad);
        // A house keeps back hundreds of blocks; each item keeps its own (run 20261201T063154336954Z: a total over 128
        // refused every step of a builder carrying one).
        var house=request.deepCopy(); house.getAsJsonObject("terrain_policy").add("reserve",
                JsonParser.parseString("{\"minecraft:oak_planks\":287,\"minecraft:cobblestone\":157}"));
        if(!new StepMotor(house).active()) throw new AssertionError("a house's reserve is a reserve"); checks++;
        for(var json:java.util.List.of("5","{\"minecraft:dirt\":-1}","{\"minecraft:dirt\":1.5}","{\"minecraft:dirt\":\"5\"}")) {
            bad=request.deepCopy(); bad.getAsJsonObject("terrain_policy").add("reserve",JsonParser.parseString(json)); reject(bad);
        }
        bad=request.deepCopy(); bad.getAsJsonObject("terrain_policy").remove("reserve"); reject(bad);
        var held=java.util.Map.of("minecraft:cobblestone",39,"minecraft:dirt",5,"minecraft:oak_planks",287);
        var kept=java.util.Map.of("minecraft:cobblestone",39,"minecraft:oak_planks",287);
        java.util.function.ToIntFunction<String> count=item->held.getOrDefault(item,0);
        var order=java.util.List.of("minecraft:cobblestone","minecraft:dirt");
        if(!"minecraft:dirt".equals(StepRules.spendable(order,kept,count)))
            throw new AssertionError("a material down to its reserve is passed over for the next"); checks++;
        if(!"minecraft:cobblestone".equals(StepRules.spendable(order,java.util.Map.of("minecraft:cobblestone",38,"minecraft:oak_planks",287),count)))
            throw new AssertionError("another item's reserve takes nothing from this one"); checks++;
        if(StepRules.spendable(java.util.List.of("minecraft:cobblestone"),kept,count)!=null)
            throw new AssertionError("the last kept block is not spent"); checks++;
        if(!StepRules.sneaks(false,true,false))
            throw new AssertionError("a pillar goes up on a furnace, which opens without the sneak key"); checks++;
        if(!StepRules.sneaks(true,false,true) || StepRules.sneaks(false,false,false))
            throw new AssertionError("scaffolding is stacked sneaking, plain ground needs none"); checks++;
        if(StepRules.sneaks(false,true,true))
            throw new AssertionError("sneaking on a scaffolding floor drops the body through it"); checks++;
        // Pillar already existed: place under the feet while jumping.
        var pillar=request.deepCopy(); var pp=pillar.getAsJsonObject("plan");
        pp.add("source",JsonParser.parseString("[0,1,0]")); pp.add("target",JsonParser.parseString("[0,2,0]"));
        pp.add("exit",JsonParser.parseString("[1,2,0]")); pp.add("breaks",JsonParser.parseString("[]"));
        pp.add("places",JsonParser.parseString("[[0,1,0]]")); pp.addProperty("kind","pillar");
        pillar.getAsJsonObject("terrain_policy").addProperty("allow_pillar",true);
        if(!new StepMotor(pillar).active()) throw new AssertionError("valid pillar"); checks++;
        // The exit may be a stair top or slab, half a block up (run 20261118T125548315616Z).
        var stairExit=pillar.deepCopy(); stairExit.getAsJsonObject("plan").add("exit",JsonParser.parseString("[1,2.5,0]"));
        if(!new StepMotor(stairExit).active()) throw new AssertionError("a pillar exit on a stair top"); checks++;
        bad=pillar.deepCopy(); bad.getAsJsonObject("plan").add("exit",JsonParser.parseString("[1.5,2,0]")); reject(bad);
        // Holding only scaffolding: no solid block may be placed, a scaffolding cell may.
        bad=pillar.deepCopy(); bad.getAsJsonObject("terrain_policy").add("material_allowlist",JsonParser.parseString("[]")); reject(bad);
        var scaffoldOnly=bad.deepCopy(); scaffoldOnly.getAsJsonObject("plan").add("scaffold",JsonParser.parseString("[[0,1,0]]"));
        if(!new StepMotor(scaffoldOnly).active()) throw new AssertionError("a scaffolding pillar with no solid block held"); checks++;
        // Dig down: break the block under the feet and drop one.
        var down=request.deepCopy(); var dp=down.getAsJsonObject("plan");
        dp.add("source",JsonParser.parseString("[0,2,0]")); dp.add("target",JsonParser.parseString("[0,1,0]"));
        dp.add("breaks",JsonParser.parseString("[[0,1,0]]")); dp.addProperty("kind","downward");
        if(!new StepMotor(down).active()) throw new AssertionError("valid downward"); checks++;
        // Behaviour change (StepShape is now the one shape rule for planner and motor): a downward may fall through open
        // cells under the cut floor, 1 to 1 + LANDING_MAX blocks, priced by health. It used to be exactly one block.
        var deepDown=down.deepCopy();
        deepDown.getAsJsonObject("plan").add("source",JsonParser.parseString("[0,10,0]"));
        deepDown.getAsJsonObject("plan").add("target",JsonParser.parseString("[0,4,0]"));
        deepDown.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[0,9,0]]"));
        if(!new StepMotor(deepDown).active()) throw new AssertionError("a six-block downward"); checks++;
        int deepest=1+RoutePlanner.LANDING_MAX;
        deepDown.getAsJsonObject("plan").add("source",JsonParser.parseString("[0,"+(deepest+1)+",0]"));
        deepDown.getAsJsonObject("plan").add("target",JsonParser.parseString("[0,1,0]"));
        deepDown.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[0,"+deepest+",0]]"));
        if(!new StepMotor(deepDown).active()) throw new AssertionError("the deepest downward"); checks++;
        deepDown.getAsJsonObject("plan").add("source",JsonParser.parseString("[0,"+(deepest+2)+",0]"));
        reject(deepDown);
        bad=down.deepCopy(); bad.getAsJsonObject("plan").add("target",JsonParser.parseString("[0,2,0]")); reject(bad);
        bad=down.deepCopy(); bad.getAsJsonObject("plan").add("target",JsonParser.parseString("[1,1,0]")); reject(bad);
        bad=down.deepCopy(); bad.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[0,2,1]]")); reject(bad);
        bad=down.deepCopy(); bad.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[0,1,0],[0,0,0]]")); reject(bad);
        bad=down.deepCopy(); bad.getAsJsonObject("plan").add("places",JsonParser.parseString("[[0,1,0]]")); reject(bad);
        bad=down.deepCopy(); bad.getAsJsonObject("terrain_policy").addProperty("allow_break",false); reject(bad);
        bad=down.deepCopy(); bad.getAsJsonObject("terrain_policy").add("protected_positions",JsonParser.parseString("[[0,1,0]]")); reject(bad);
        // The under-feet cut is legal only for "downward"; a plain step still refuses it.
        bad=request.deepCopy(); bad.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[0,0,0]]")); reject(bad);
        // Descend with breaks: clear the lower target's feet, head and headroom.
        var descend=request.deepCopy(); var sp=descend.getAsJsonObject("plan");
        sp.add("source",JsonParser.parseString("[0,2,0]")); sp.add("target",JsonParser.parseString("[1,1,0]"));
        sp.add("breaks",JsonParser.parseString("[[1,1,0],[1,2,0],[1,3,0]]")); sp.addProperty("kind","descend");
        if(!new StepMotor(descend).active()) throw new AssertionError("valid descend"); checks++;
        bad=descend.deepCopy(); bad.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[0,1,0]]")); reject(bad);
        bad=descend.deepCopy(); bad.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[1,5,0]]")); reject(bad);
        bad=descend.deepCopy(); bad.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[]")); reject(bad);
        bad=descend.deepCopy(); bad.getAsJsonObject("plan").add("target",JsonParser.parseString("[1,2,0]")); reject(bad);
        bad=descend.deepCopy(); bad.getAsJsonObject("plan").add("target",JsonParser.parseString("[1,0,0]")); reject(bad);
        bad=descend.deepCopy(); bad.getAsJsonObject("plan").add("places",JsonParser.parseString("[[1,0,0]]")); reject(bad);
        // Live run 20261112T181731902927Z: a descend cut from a two-high tunnel. Aimed at its centre the
        // top cut (137,66,-45) is hidden behind the tunnel ceiling (137,66,-46); its underside is in view.
        var eye=new net.minecraft.world.phys.Vec3(137.5,65.62,-45.85);
        var top=new net.minecraft.core.BlockPos(137,66,-45);
        var centre=net.minecraft.world.phys.Vec3.atCenterOf(top);
        java.util.function.Predicate<net.minecraft.world.phys.Vec3> underCeiling=
            v->eye.z+(v.z-eye.z)*(66-eye.y)/(v.y-eye.y)>=-45;
        if(underCeiling.test(centre)) throw new AssertionError("fixture: the centre is hidden"); checks++;
        var aim=StepMotor.aim(top,underCeiling);
        if(!underCeiling.test(aim) || aim.y>66.1) throw new AssertionError("a cut hidden at its centre is aimed at a face in view"); checks++;
        if(!StepMotor.aim(top,v->true).equals(centre)) throw new AssertionError("a centre in view stays the aim"); checks++;
        if(!StepMotor.aim(top,v->false).equals(centre)) throw new AssertionError("with nothing in view the centre stays the aim"); checks++;
        // Flowers vs grass: short grass & ferns are replaced directly; flowers must be punched first.
        var grass=java.util.Map.<String,Object>of("block","minecraft:short_grass","fluid","minecraft:empty",
                "collision_boxes",java.util.List.of(),"replaceable",true);
        var fern=java.util.Map.<String,Object>of("block","minecraft:fern","fluid","minecraft:empty",
                "collision_boxes",java.util.List.of());
        var dandelion=java.util.Map.<String,Object>of("block","minecraft:dandelion","fluid","minecraft:empty",
                "collision_boxes",java.util.List.of(),"replaceable",false);
        var poppy=java.util.Map.<String,Object>of("block","minecraft:poppy","fluid","minecraft:empty",
                "collision_boxes",java.util.List.of());
        var air=java.util.Map.<String,Object>of("block","minecraft:air","fluid","minecraft:empty",
                "collision_boxes",java.util.List.of(),"replaceable",true);
        if(!StepMotor.replaceableCover(grass) || StepMotor.flower(grass)) throw new AssertionError("short grass replaces directly"); checks++;
        if(!StepMotor.replaceableCover(fern) || StepMotor.flower(fern)) throw new AssertionError("fern replaces directly even without replaceable flag"); checks++;
        if(StepMotor.replaceableCover(dandelion) || !StepMotor.flower(dandelion)) throw new AssertionError("dandelion must be punched first"); checks++;
        if(StepMotor.replaceableCover(poppy) || !StepMotor.flower(poppy)) throw new AssertionError("poppy must be punched first"); checks++;
        if(StepMotor.replaceableCover(air) || StepMotor.flower(air)) throw new AssertionError("air is neither cover nor flower"); checks++;
        var pt=new net.minecraft.core.BlockPos(1,1,0); var exp=pt.below();
        if(!StepMotor.placeHit(pt,"NORTH",pt,exp,"UP",true)) throw new AssertionError("direct replace accepts hitting the grass cell itself"); checks++;
        if(!StepMotor.placeHit(exp,"UP",pt,exp,"UP",true)) throw new AssertionError("direct replace also accepts hitting anchor face"); checks++;
        if(StepMotor.placeHit(pt,"UP",pt,exp,"UP",false)) throw new AssertionError("air placement requires anchor face"); checks++;
        // Source-clearing cuts (e.g. gravel on feet/head) are valid step breaks.
        var gravelSource=request.deepCopy();
        gravelSource.getAsJsonObject("plan").add("breaks",JsonParser.parseString("[[0,2,0],[0,1,0],[1,1,0]]"));
        if(!new StepMotor(gravelSource).active()) throw new AssertionError("source-clearing cuts admitted"); checks++;
        // Scaffolding bridge redirect aim: aligns perpendicular axis to the eye and aims near the far edge;
        // returns null when too close to the front edge or too far off-center so the body repositions without sneaking.
        var sPos=new net.minecraft.core.BlockPos(10,5,20);
        var aimPosX=StepMotor.redirectAim(sPos,new net.minecraft.world.phys.Vec3(10.5,6.62,20.5),1,0);
        if(aimPosX==null || Math.abs(aimPosX.x-10.95)>1e-6 || Math.abs(aimPosX.y-4.999)>1e-6 || Math.abs(aimPosX.z-20.5)>1e-6)
            throw new AssertionError("centered redirectAim along +X: "+aimPosX); checks++;
        var aimOffCenter=StepMotor.redirectAim(sPos,new net.minecraft.world.phys.Vec3(10.5,6.62,20.15),1,0);
        if(aimOffCenter==null || Math.abs(aimOffCenter.z-20.15)>1e-6)
            throw new AssertionError("off-center redirectAim tracks eye perp coordinate: "+aimOffCenter); checks++;
        if(StepMotor.redirectAim(sPos,new net.minecraft.world.phys.Vec3(10.85,6.62,20.5),1,0)!=null)
            throw new AssertionError("redirectAim too close to +X edge must return null"); checks++;
        if(StepMotor.redirectAim(sPos,new net.minecraft.world.phys.Vec3(10.5,6.62,19.70),1,0)!=null)
            throw new AssertionError("redirectAim far off-axis must return null"); checks++;
        var aimNegZ=StepMotor.redirectAim(sPos,new net.minecraft.world.phys.Vec3(10.5,6.62,20.5),0,-1);
        if(aimNegZ==null || Math.abs(aimNegZ.z-20.05)>1e-6 || Math.abs(aimNegZ.x-10.5)>1e-6)
            throw new AssertionError("centered redirectAim along -Z: "+aimNegZ); checks++;
        if(StepMotor.redirectAim(sPos,new net.minecraft.world.phys.Vec3(10.5,6.62,20.15),0,-1)!=null)
            throw new AssertionError("redirectAim too close to -Z edge must return null"); checks++;
        // Tower-top pillar exit ([0,2,0] = target itself) is admitted cleanly.
        var topExit=pillar.deepCopy(); topExit.getAsJsonObject("plan").add("exit",JsonParser.parseString("[0,2,0]"));
        if(!new StepMotor(topExit).active()) throw new AssertionError("tower-top pillar self-exit admitted"); checks++;
        // Drop-scaffolding descent (ROADMAP B2a): 5-block overhang crane + contiguous vertical shaft column.
        var drop=request.deepCopy(); var drp=drop.getAsJsonObject("plan");
        drp.add("source",JsonParser.parseString("[1,0,0]")); drp.add("target",JsonParser.parseString("[2,-1,0]"));
        drp.add("breaks",JsonParser.parseString("[]")); drp.addProperty("kind","scaffold_drop");
        var crane="[[0,0,0],[0,1,0],[0,2,0],[1,2,0],[2,2,0]";
        var col=crane+",[2,-10,0],[2,-9,0],[2,-8,0],[2,-7,0],[2,-6,0],[2,-5,0],[2,-4,0],[2,-3,0],[2,-2,0],[2,-1,0]]";
        drp.add("places",JsonParser.parseString(col)); drp.add("scaffold",JsonParser.parseString(col));
        drop.getAsJsonObject("terrain_policy").addProperty("place_budget",16);
        drop.getAsJsonObject("terrain_policy").add("material_allowlist",JsonParser.parseString("[]"));
        if(!new StepMotor(drop).active()) throw new AssertionError("valid 10-deep crane+shaft scaffold_drop"); checks++;
        bad=drop.deepCopy(); bad.getAsJsonObject("plan").add("places",JsonParser.parseString(crane+",[2,-1,0]]"));
        bad.getAsJsonObject("plan").add("scaffold",JsonParser.parseString(crane+",[2,-1,0]]")); reject(bad);
        bad=drop.deepCopy(); bad.getAsJsonObject("plan").add("scaffold",JsonParser.parseString("[]")); reject(bad);
        bad=drop.deepCopy(); bad.getAsJsonObject("plan").add("target",JsonParser.parseString("[2,0,0]")); reject(bad);
        bad=drop.deepCopy(); bad.getAsJsonObject("plan").add("places",JsonParser.parseString(crane+",[2,-3,0],[2,-1,0]]"));
        bad.getAsJsonObject("plan").add("scaffold",JsonParser.parseString(crane+",[2,-3,0],[2,-1,0]]")); reject(bad);
        bad=drop.deepCopy(); bad.getAsJsonObject("plan").add("places",JsonParser.parseString("[[2,-10,0],[2,-9,0],[2,-8,0],[2,-7,0],[2,-6,0],[2,-5,0],[2,-4,0],[2,-3,0],[2,-2,0],[2,-1,0]]"));
        bad.getAsJsonObject("plan").add("scaffold",JsonParser.parseString("[[2,-10,0],[2,-9,0],[2,-8,0],[2,-7,0],[2,-6,0],[2,-5,0],[2,-4,0],[2,-3,0],[2,-2,0],[2,-1,0]]")); reject(bad);
        bad=drop.deepCopy(); bad.getAsJsonObject("terrain_policy").add("protected_positions",JsonParser.parseString("[[2,-5,0]]")); reject(bad);
        // settledScaffold rejects distance=7 (just landed, scheduled tick has not settled yet) and accepts distance=0.
        var unsettled=java.util.Map.<String,Object>of("block","minecraft:scaffolding","fluid","minecraft:empty",
                "collision_boxes",java.util.List.of(),"properties",java.util.Map.of("distance","7","bottom","true"));
        var settled=java.util.Map.<String,Object>of("block","minecraft:scaffolding","fluid","minecraft:empty",
                "collision_boxes",java.util.List.of(),"properties",java.util.Map.of("distance","0","bottom","false"));
        if(StepMotor.settledScaffold(unsettled) || !StepMotor.settledScaffold(settled))
            throw new AssertionError("settledScaffold must distinguish distance=7 from distance=0"); checks++;
        // A block is clicked onto its top face when its collision covers that face: a top stair or top slab
        // carries a pillar like a cube (run 20261122T045703502025Z: a body shut in on a roof stair).
        java.util.function.Function<String,java.util.Map<String,Object>> shape=boxes->java.util.Map.<String,Object>of(
                "block","minecraft:oak_stairs","fluid","minecraft:empty","properties",java.util.Map.of(),
                "collision_boxes",new com.google.gson.Gson().fromJson(boxes,java.util.List.class));
        var topStair=shape.apply("[[0,0.5,0,1,1,1],[0,0,0,1,0.5,0.5]]");
        var topSlab=shape.apply("[[0,0.5,0,1,1,1]]");
        var bottomSlab=shape.apply("[[0,0,0,1,0.5,1]]");
        var bottomStair=shape.apply("[[0,0,0,1,0.5,1],[0,0.5,0,1,1,0.5]]");
        var split=shape.apply("[[0,0.5,0,0.5,1,1],[0.5,0.5,0,1,1,1]]");
        var cubeCell=shape.apply("[[0,0,0,1,1,1]]");
        var wet=new java.util.HashMap<>(topSlab); wet.put("fluid","minecraft:water");
        if(!StepMotor.fullTop(topStair) || !StepMotor.fullTop(topSlab) || !StepMotor.fullTop(split) || !StepMotor.fullTop(cubeCell))
            throw new AssertionError("a top stair, top slab, two half boxes and a cube have a full top face"); checks++;
        if(StepMotor.fullTop(bottomSlab) || StepMotor.fullTop(bottomStair) || StepMotor.fullTop(shape.apply("[]"))
                || StepMotor.fullTop(wet) || StepMotor.fullTop(null))
            throw new AssertionError("a bottom slab, bottom stair, an empty or a wet cell has no full top face"); checks++;
        // The motor cuts exactly the blocks nav plans to break (one list), and refuses with StepShape's own codes.
        if(!StepMotor.TOOLS.keySet().equals(new java.util.HashSet<>(TerrainBlocks.BREAKABLE)))
            throw new AssertionError("the step motor's tool table must list the planner's break set"); checks++;
        for(var block:java.util.List.of("minecraft:pale_oak_planks","minecraft:crimson_stem","minecraft:bamboo_block",
                "minecraft:cobbled_deepslate","minecraft:bricks","minecraft:white_wool","minecraft:glass","minecraft:scaffolding"))
            if(!StepMotor.TOOLS.containsKey(block)) throw new AssertionError(block+" is cut by the planner, so by the motor"); checks++;
        for(var block:java.util.List.of("minecraft:chest","minecraft:spawner","minecraft:oak_door","minecraft:white_bed","minecraft:crafting_table"))
            if(StepMotor.TOOLS.containsKey(block)) throw new AssertionError(block+" is never cut"); checks++;
        try { new StepMotor(bad2(request,"kind","hop")); throw new AssertionError("an unknown kind"); }
        catch(IllegalArgumentException expected) { if(!expected.getMessage().equals("native_step_shape")) throw expected; checks++; }
        try { new StepMotor(bad2(request,"target","[1,3,0]")); throw new AssertionError("a three-block climb"); }
        catch(IllegalArgumentException expected) { if(!expected.getMessage().equals("native_step_shape")) throw expected; checks++; }
        // A deep downward re-reads health before it cuts the floor.
        var column=new RouteGeometry((x,y,z)->java.util.Map.<String,Object>of("block",y<=0?"minecraft:stone":"minecraft:air",
                "fluid","minecraft:empty","collision_boxes",y<=0?java.util.List.of(java.util.List.of(0.0,0.0,0.0,1.0,1.0,1.0)):java.util.List.of()));
        var from=new net.minecraft.core.BlockPos(0,9,0); var to=new net.minecraft.core.BlockPos(0,1,0);
        if(StepMotor.dropHurts(column,from,to,new FallDamage.Body(20,0,3,1,0,0,false)))
            throw new AssertionError("an eight-block drop (5 hp) leaves a healthy body well above the floor"); checks++;
        if(!StepMotor.dropHurts(column,from,to,new FallDamage.Body(10,0,3,1,0,0,false)))
            throw new AssertionError("5 hp off 10 leaves 5, under the floor of "+FallDamage.HEALTH_FLOOR); checks++;
        if(StepMotor.dropHurts(column,from,to,new FallDamage.Body(10,1,3,1,0,0,false)))
            throw new AssertionError("absorption counts as hit points: 11 - 5 = 6 is the floor"); checks++;
        if(StepMotor.dropHurts(column,from,to,new FallDamage.Body(6,0,3,1,0,0,true)))
            throw new AssertionError("slow falling takes no damage"); checks++;
        if(StepMotor.dropHurts(column,new net.minecraft.core.BlockPos(0,2,0),new net.minecraft.core.BlockPos(0,1,0),new FallDamage.Body(1,0,3,1,0,0,false)))
            throw new AssertionError("the one block a cut drops never hurts"); checks++;
        pillarChanges(pillar);
        System.out.println("StepMotor: "+checks+" admission checks passed");
    }

    // ---- a pillar whose world changed after admission ends needs_replan with the code's own reason ----
    private static final java.util.List<java.util.List<Double>> CUBE=java.util.List.of(java.util.List.of(0.0,0.0,0.0,1.0,1.0,1.0));
    private static java.util.Map<String,Object> cell(String block,String fluid,boolean solid) {
        return java.util.Map.<String,Object>of("block",block,"fluid",fluid,"collision_boxes",solid?CUBE:java.util.List.of());
    }
    /** Stone at y<=0 and at the listed cells; water at the listed wet cells; air elsewhere. */
    private static RouteGeometry.Reader world(java.util.Set<String> stone,java.util.Set<String> wet) {
        return (x,y,z)->{
            String key=x+","+y+","+z;
            if(wet.contains(key)) return cell("minecraft:water","minecraft:water",false);
            return y<=0 || stone.contains(key) ? cell("minecraft:stone","minecraft:empty",true) : cell("minecraft:air","minecraft:empty",false);
        };
    }
    /** A ServerPlayer with no level: only its position, onGround flag and an empty inventory are real (tick reads nothing else before these exits). */
    private static net.minecraft.server.level.ServerPlayer body(double x,double y,double z) {
        return body(x,y,z,false);
    }
    private static net.minecraft.server.level.ServerPlayer body(double x,double y,double z,boolean onGround) {
        try {
            net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap();
            var f=sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true);
            var unsafe=(sun.misc.Unsafe)f.get(null);
            var player=(net.minecraft.server.level.ServerPlayer)unsafe.allocateInstance(net.minecraft.server.level.ServerPlayer.class);
            boolean setPos=false,setGround=false;
            for(Class<?> c=player.getClass();c!=null;c=c.getSuperclass())
                for(var field:c.getDeclaredFields()) {
                    if(java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                    if(field.getType()==net.minecraft.world.phys.Vec3.class && field.getName().equals("position")) {
                        field.setAccessible(true); field.set(player,new net.minecraft.world.phys.Vec3(x,y,z)); setPos=true;
                    } else if(field.getType()==boolean.class && field.getName().equals("onGround")) {
                        field.setAccessible(true); field.setBoolean(player,onGround); setGround=true;
                    }
                }
            if(!setPos || !setGround) throw new AssertionError("missing Entity fields: pos="+setPos+" onGround="+setGround);
            return player;
        } catch(ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static String pillarLanding(JsonObject request,net.minecraft.server.level.ServerPlayer p,int tick,RouteGeometry.Reader reader) {
        try {
            var motor=new StepMotor(request);
            for(var name:java.util.List.of("started","index")) {
                var f=StepMotor.class.getDeclaredField(name); f.setAccessible(true); f.setInt(motor,name.equals("index")?1:0);
            }
            var launched=StepMotor.class.getDeclaredField("launched"); launched.setAccessible(true); launched.setBoolean(motor,true);
            motor.tick(p,tick,reader);
            return motor.active() ? "" : (String)motor.status().get("reason");
        } catch(ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static String after(JsonObject request,net.minecraft.server.level.ServerPlayer p,int tick,RouteGeometry.Reader reader) {
        var motor=new StepMotor(request);
        motor.tick(p,tick,reader);
        if(motor.active()) return "";
        if(!"needs_replan".equals(motor.status().get("state"))) throw new AssertionError("a stopped step needs a replan");
        return (String)motor.status().get("reason");
    }
    /** As after(), for a body already in its jump. A step that carries on needs a live level, so only its stop is read. */
    private static String afterLaunch(JsonObject request,net.minecraft.server.level.ServerPlayer p,RouteGeometry.Reader reader) {
        try {
            var motor=new StepMotor(request);
            var launched=StepMotor.class.getDeclaredField("launched"); launched.setAccessible(true); launched.setBoolean(motor,true);
            try { motor.tick(p,0,reader); } catch(NullPointerException noLevel) { return ""; }
            return motor.active() ? "" : (String)motor.status().get("reason");
        } catch(ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static void expect(String want,String got) {
        if(!want.equals(got)) throw new AssertionError("expected "+want+" but the pillar ended with '"+got+"'");
        checks++;
    }
    private static void pillarChanges(JsonObject pillar) {
        var none=java.util.Set.<String>of();
        var solidExit=java.util.Set.of("1,1,0");
        // Standing at the source column, body feet at y=1.
        expect("native_step_displaced",after(pillar,body(2.5,1,.5),0,world(solidExit,none)));          // pushed off the column
        expect("native_step_displaced",after(pillar,body(.5,2.5,.5),0,world(solidExit,none)));         // already above the jump height
        expect("native_step_displaced",after(pillar,body(.5,.5,.5),0,world(solidExit,none)));          // dropped below the source
        // The jump column is no longer clear overhead.
        expect("native_pillar_headroom_changed",after(pillar,body(.5,1,.5),0,world(java.util.Set.of("1,1,0","0,3,0"),none)));
        // The exit beside the top lost its floor, or is gone.
        expect("native_pillar_exit_changed",after(pillar,body(.5,1,.5),0,world(none,none)));
        var noExit=pillar.deepCopy(); noExit.getAsJsonObject("plan").add("exit",com.google.gson.JsonNull.INSTANCE);
        // (admission refuses a pillar without an exit, so the stale-exit case is the exit cell changing)
        reject(noExit);
        // A tower going on up: its exit is straight above the target and only has to stay clear.
        var climb=pillar.deepCopy(); climb.getAsJsonObject("plan").add("exit",JsonParser.parseString("[0,3,0]"));
        // Before the jump the headroom check covers the whole tower height; once launched it covers only the body.
        expect("native_pillar_headroom_changed",after(climb,body(.5,1,.5),0,world(java.util.Set.of("0,4,0"),none)));
        expect("native_pillar_exit_changed",afterLaunch(climb,body(.5,1,.5),world(java.util.Set.of("0,4,0"),none)));
        expect("",afterLaunch(climb,body(.5,1.5,.5),world(java.util.Set.of("0,5,0"),none)));  // still clear: carries on
        // The step ran out its tick limit before the jump landed.
        try {
            var late=new StepMotor(pillar);
            var started=StepMotor.class.getDeclaredField("started"); started.setAccessible(true); started.setInt(late,0);
            late.tick(body(.5,1,.5),10_000,world(solidExit,none));
            expect("native_step_deadline",(String)late.status().get("reason"));
        } catch(ReflectiveOperationException e) { throw new AssertionError(e); }
        // The cell to place into holds water now (not air, not a replaceable cover).
        var wetCell=world(solidExit,java.util.Set.of("0,1,0"));
        expect("native_placement_not_empty",after(pillar,body(.5,1,.5),0,wetCell));
        // Post-edit pillar landing: missing landing mid-jump or landed at wrong Y fails immediately; stalled landing trips deadTicks.
        expect("native_pillar_landing_changed",pillarLanding(pillar,body(.5,2.25,.5,false),1,world(solidExit,none)));
        var solidLanding=world(java.util.Set.of("1,1,0","0,1,0"),none);
        RouteGeometry.Reader scaffoldLanding=(x,y,z)->"0,1,0".equals(x+","+y+","+z)
                ? cell("minecraft:scaffolding","minecraft:empty",false)
                : world(solidExit,none).cell(x,y,z);
        expect("native_pillar_landing_changed",pillarLanding(pillar,body(.5,1.0,.5,true),1,scaffoldLanding));
        try {
            var stalled=new StepMotor(pillar);
            for(var name:java.util.List.of("started","index")) {
                var f=StepMotor.class.getDeclaredField(name); f.setAccessible(true); f.setInt(stalled,name.equals("index")?1:0);
            }
            var launched=StepMotor.class.getDeclaredField("launched"); launched.setAccessible(true); launched.setBoolean(stalled,true);
            var suspended=body(.5,2.25,.5,false);
            for(int t=0;t<=61 && stalled.active();t++) stalled.tick(suspended,t,solidLanding);
            if(stalled.active()) throw new AssertionError("expected post-edit deadTicks watchdog to stop stalled pillar landing");
            expect("native_step_no_progress",(String)stalled.status().get("reason"));

            for(var reader:java.util.List.of(solidLanding,scaffoldLanding)) {
                var ok=new StepMotor(pillar);
                for(var name:java.util.List.of("started","index")) {
                    var f=StepMotor.class.getDeclaredField(name); f.setAccessible(true); f.setInt(ok,name.equals("index")?1:0);
                }
                launched.setBoolean(ok,true);
                ok.tick(body(.5,2.25,.5,false),1,reader);
                if(!ok.active() || !"following".equals(ok.status().get("state")))
                    throw new AssertionError("expected active following mid-jump, got "+ok.status());
                ok.tick(body(.5,2.0,.5,true),2,reader);
                if(ok.active() || !"edits_ready".equals(ok.status().get("state")))
                    throw new AssertionError("expected edits_ready on landing, got "+ok.status());
                checks++;
            }
        } catch(ReflectiveOperationException e) { throw new AssertionError(e); }
    }
}
