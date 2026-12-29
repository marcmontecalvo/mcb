package com.vulpine.mcb.body;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** The body's reads of the live world: one cell of a loaded chunk, and the entities the awareness senses. */
public final class PolicySensor {
    private PolicySensor() {}

    /** The cell's real collision boxes, relative to the block: the sensor's and the edit results' shared format. */
    static List<List<Double>> collisionBoxes(net.minecraft.world.level.BlockGetter level,BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level,pos).toAabbs().stream()
                .map(box->List.of(box.minX,box.minY,box.minZ,box.maxX,box.maxY,box.maxZ)).toList();
    }

    /** Never force-loads a chunk. Null means the chunk is unavailable, never air. */
    static Map<String,Object> cell(ServerPlayer p,int tick,BlockPos pos) {
        // getChunkNow returns only a currently available full chunk, without loading it.
        var chunk=p.level().getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if(chunk==null) return null;
        var state=chunk.getBlockState(pos);
        var properties=new TreeMap<String,String>();
        for(var property:state.getProperties()) addProperty(properties,state,property);
        return Map.of("position",List.of(pos.getX(),pos.getY(),pos.getZ()),
                "block",BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),
                "properties",Map.copyOf(properties),"observed_tick",tick,
                "collision_boxes",collisionBoxes(p.level(),pos),"replaceable",state.canBeReplaced(),
                "fluid",fluid(state.getFluidState()));
    }

    /**
     * The fluid's name as the planners read it: minecraft:flowing_water for water that is not a source. The game had such
     * types of its own until 26.4, which has one type per fluid and tells a source by its state.
     */
    static String fluid(FluidState fluid) {
        var id=BuiltInRegistries.FLUID.getKey(fluid.getType());
        return (fluid.isEmpty() || fluid.isSource() ? id : id.withPrefix("flowing_")).toString();
    }

    public static List<Map<String,Object>> entities(ServerPlayer p,AwarenessConfig config) {
        var result=new ArrayList<Map<String,Object>>();
        for(var entity:p.level().getEntities(p,p.getBoundingBox().inflate(config.entityRadius(),config.entityVerticalRadius(),config.entityRadius()))) {
            if(!config.sensed(entity instanceof net.minecraft.world.entity.LivingEntity,entity.isAlive())) continue;
            if(config.entityVisibility().equals("visible") && !seen(p,entity,config)) continue;
            var entry=new LinkedHashMap<String,Object>();
            entry.put("uuid",entity.getUUID().toString());
            entry.put("type",BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
            entry.put("position",List.of(entity.getX(),entity.getY(),entity.getZ()));
            if(entity instanceof net.minecraft.world.entity.animal.sheep.Sheep sheep) entry.put("sheared",sheep.isSheared());
            if(entity instanceof net.minecraft.world.entity.animal.Animal animal) entry.put("baby",animal.isBaby());
            if(entity.hasCustomName()) entry.put("named",true);
            // Players carry their name: the companion follows a named player.
            if(entity instanceof net.minecraft.world.entity.player.Player player) entry.put("name",player.getName().getString());
            if(entity instanceof net.minecraft.world.entity.item.ItemEntity item) {
                entry.put("item",BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).toString());
                entry.put("count",item.getItem().getCount());
            }
            result.add(Map.copyOf(entry));
        }
        return List.copyOf(result);
    }
    /** Any of the config's sight heights (AwarenessConfig.sightHeights) is in clear view from the eye. */
    private static boolean seen(ServerPlayer p,net.minecraft.world.entity.Entity entity,AwarenessConfig config) {
        var box=entity.getBoundingBox(); var centre=box.getCenter(); var eye=p.getEyePosition();
        for(double y:config.sightHeights(box.minY,box.maxY))
            if(ray(p,eye,new Vec3(centre.x,y,centre.z)).getType()==HitResult.Type.MISS) return true;
        return false;
    }
    private static <T extends Comparable<T>> void addProperty(Map<String,String> values, net.minecraft.world.level.block.state.BlockState state, net.minecraft.world.level.block.state.properties.Property<T> property) {
        values.put(property.getName(),property.getName(state.getValue(property)));
    }
    private static BlockHitResult ray(ServerPlayer p,Vec3 from,Vec3 to) {
        // An endpoint can be available while an intervening chunk is absent. The
        // vanilla ray reader must never cause that intervening chunk to load.
        var start=BlockPos.containing(from); var end=BlockPos.containing(to);
        for(int x=Math.min(start.getX()>>4,end.getX()>>4);x<=Math.max(start.getX()>>4,end.getX()>>4);x++)
            for(int z=Math.min(start.getZ()>>4,end.getZ()>>4);z<=Math.max(start.getZ()>>4,end.getZ()>>4);z++)
                if(p.level().getChunkSource().getChunkNow(x,z)==null)
                    return new BlockHitResult(from,Direction.UP,start,false);
        return p.level().clip(new ClipContext(from,to,ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,p));
    }
}
