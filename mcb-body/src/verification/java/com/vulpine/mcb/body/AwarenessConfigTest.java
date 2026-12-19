package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/** Configuration admission runs without starting a Minecraft server. */
public final class AwarenessConfigTest {
    private static void reject(JsonObject value) {
        try {
            AwarenessConfig.parse(value);
            throw new AssertionError("Invalid awareness admitted: " + value);
        } catch (IllegalArgumentException | IllegalStateException expected) { }
    }

    public static void main(String[] args) {
        for(int radius:new int[]{1,2,4}) for(int[] limits:new int[][]{
                {-4,4},{-8,-2},{2,7},{-64,319},{-1,1},{5,5},{0,0},{-7,-7},{3,2}}) {
            var volume=new AwarenessVolume(radius,limits[0],limits[1]);
            int expected=(radius*2+1)*(radius*2+1)*Math.max(0,limits[1]-limits[0]+1);
            if(volume.size()!=expected) throw new AssertionError("inclusive volume height");
            var unique=new java.util.HashSet<AwarenessVolume.Cell>();
            int previousShell=-1;
            for(int i=0;i<volume.size();i++) {
                var cell=volume.at(i);
                int shell=Math.max(Math.abs(cell.x()),Math.max(Math.abs(cell.y()),Math.abs(cell.z())));
                if(!unique.add(cell) || Math.abs(cell.x())>radius || Math.abs(cell.z())>radius
                        || cell.y()<limits[0] || cell.y()>limits[1] || shell<previousShell)
                    throw new AssertionError("unique in-range nearest-shell enumeration");
                previousShell=shell;
            }
        }
        if(new AwarenessVolume(32,-64,319).size()!=65*65*384) throw new AssertionError("full height includes max Y");
        var gson=new Gson();
        var legacy=AwarenessConfig.legacy();
        var json=gson.toJsonTree(legacy.payload()).getAsJsonObject();
        if(!AwarenessConfig.parse(json).equals(legacy)) throw new AssertionError("round trip");
        var changed=json.deepCopy(); changed.addProperty("horizontal_radius_blocks",9); reject(changed);
        changed=json.deepCopy(); changed.addProperty("extra",1); reject(changed);
        changed=json.deepCopy(); changed.remove("entity_visibility"); reject(changed);
        changed=json.deepCopy(); changed.addProperty("preset","bad"); reject(changed);
        for(String key: new String[]{"schema_version","horizontal_radius_blocks","vertical_radius_blocks",
                "entity_radius_blocks","entity_vertical_radius_blocks","update_interval_ticks",
                "extra_scan_cells_per_update","extra_scan_budget_ms"}) {
            changed=json.deepCopy(); changed.addProperty(key,0); reject(changed);
            changed=json.deepCopy(); changed.addProperty(key,1.5); reject(changed);
            changed=json.deepCopy(); changed.addProperty(key,"5"); reject(changed);
            changed=json.deepCopy(); changed.addProperty(key,true); reject(changed);
        }
        changed=json.deepCopy(); changed.addProperty("preset","visible");
        changed.addProperty("horizontal_radius_blocks",64); changed.addProperty("vertical_radius_blocks",64);
        AwarenessConfig.parse(changed);
        changed.addProperty("horizontal_radius_blocks",65); reject(changed);
        changed.addProperty("horizontal_radius_blocks",32); changed.addProperty("vertical_radius_blocks",-1); reject(changed);
        changed.addProperty("preset","chunk");
        if(AwarenessConfig.parse(changed).occluded()) throw new AssertionError("chunk occlusion");
        changed.addProperty("entity_visibility","unoccluded"); AwarenessConfig.parse(changed);
        changed.addProperty("entity_visibility","bad"); reject(changed);
        var spine=json.deepCopy(); spine.addProperty("preset","chunk");
        spine.addProperty("horizontal_radius_blocks",16); spine.addProperty("vertical_radius_blocks",8);
        var spineConfig=AwarenessConfig.parse(spine);
        int nearCount=0,legacyCount=0;
        for(int x=-10;x<=10;x++) for(int y=-10;y<=10;y++) for(int z=-10;z<=10;z++) {
            if(AwarenessVolume.nearRefresh(spineConfig,x,y,z)) nearCount++;
            if(AwarenessVolume.nearRefresh(legacy,x,y,z)) legacyCount++;
        }
        if(nearCount!=2801 || legacyCount!=2601) throw new AssertionError("bounded near refresh and spine");
        if(!AwarenessVolume.nearRefresh(spineConfig,1,6,0)
                || AwarenessVolume.nearRefresh(spineConfig,3,6,0)
                || AwarenessVolume.nearRefresh(spineConfig,0,9,0)) throw new AssertionError("spine bounds");
        spine.addProperty("horizontal_radius_blocks",1); spine.addProperty("vertical_radius_blocks",1);
        var clipped=AwarenessConfig.parse(spine);
        if(AwarenessVolume.nearRefresh(clipped,0,2,0) || AwarenessVolume.nearRefresh(clipped,2,0,0))
            throw new AssertionError("spine cannot expand requested envelope");
        // Entity sight: an entity is seen when any sampled point of its box is. Legacy looks at the box centre
        // only (frozen); a development preset also looks just under the top, so a drop sunk in a snow layer or
        // grass shows by its top (live trial 20261123T203045Z: a porkchop 3 blocks off went unseen for 4 s).
        double[] old = legacy.sightHeights(77.0, 77.25);
        if(old.length!=1 || old[0]!=77.125) throw new AssertionError("legacy sights the centre only");
        double[] both = spineConfig.sightHeights(77.0, 77.25);
        if(both.length!=2 || both[0]!=77.125 || !(both[1]>77.125 && both[1]<77.25))
            throw new AssertionError("development sight: centre, then just under the top");
        double[] zombie = spineConfig.sightHeights(64.0, 65.95);
        if(!(zombie[1]>65.8 && zombie[1]<65.95)) throw new AssertionError("a tall box's top: its head");
        // A mob in its death animation (health 0, 20 more ticks in the world) is not sensed by a development
        // preset: reported, it was fought again after every kill (matrix 20261123T211141Z). Legacy is frozen.
        if(spineConfig.sensed(true,false)) throw new AssertionError("development: a dying mob is out of view");
        if(!spineConfig.sensed(true,true) || !spineConfig.sensed(false,true)) throw new AssertionError("live mobs and items seen");
        if(!legacy.sensed(true,false)) throw new AssertionError("legacy still reports a dying mob (frozen)");
        // The companion's sections preset reads the live world: no cell is scanned, served or logged. Scanned
        // cells nobody read filled the 4 GB heap with 3 bots (run 20261219T195851623572Z: 4-6 MB samples).
        var live=json.deepCopy(); live.addProperty("preset","sections");
        live.addProperty("horizontal_radius_blocks",64); live.addProperty("vertical_radius_blocks",48);
        live.addProperty("extra_scan_cells_per_update",32768); live.addProperty("extra_scan_budget_ms",10);
        var liveConfig=AwarenessConfig.parse(live);
        if(liveConfig.scansCells() || !legacy.scansCells() || !spineConfig.scansCells())
            throw new AssertionError("only the sections preset leaves the cells to the live world");
        var liveSensor=new AwarenessSensor(liveConfig);
        if(!liveSensor.sample(null,41).isEmpty()) throw new AssertionError("sections: no cells sampled");
        if(!Integer.valueOf(41).equals(liveSensor.coverage().get("sample_tick"))
                || !"live_world".equals(liveSensor.coverage().get("kind")))
            throw new AssertionError("sections: the sample tick still advances, so the stream reads as sampled");
        System.out.println("Awareness configuration: profiles, bounds, types and frozen legacy verified");
    }
}
