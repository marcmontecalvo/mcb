package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.CellData;
import com.vulpine.mcb.core.build.rules.GivenUp;
import com.vulpine.mcb.core.build.rules.ItemCount;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.scaffold.SealedAir;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Everything about a template cell that does not depend on the live world, worked out once per job
 * (indexed like the board): the rules run on every board change inside the server tick, and parsing,
 * classifying and costing the same 1,200 states each time would be most of their cost.
 */
final class CellFacts {
    final int size;
    final String[] placeState;
    final Map<String, Integer>[] cost;
    final ItemCount[] item;
    final boolean[] fluid, detail, door, glazing, structure, insideCorner, airTarget;
    /** "hoe" / "shovel" for a target that needs that tool's Use, else null. */
    final String[] toolKind;
    final Zone[] zone;
    /** Template cells that are not air: no scaffold column may pass through them. */
    final Set<Cell> reserved;
    private final Template template;
    private final BlockFacts facts;
    private Set<Cell> sealedAir;

    @SuppressWarnings("unchecked")
    CellFacts(BuildBoard board) {
        template = board.template();
        facts = board.facts();
        size = board.size();
        placeState = new String[size];
        cost = new Map[size];
        item = new ItemCount[size];
        fluid = new boolean[size];
        detail = new boolean[size];
        door = new boolean[size];
        glazing = new boolean[size];
        structure = new boolean[size];
        insideCorner = new boolean[size];
        airTarget = new boolean[size];
        toolKind = new String[size];
        zone = new Zone[size];
        Set<Cell> res = new HashSet<>();
        Map<String, Kind> kinds = new HashMap<>();
        Map<Zone, Zone> zones = new HashMap<>();
        for (int i = 0; i < size; i++) {
            Cell c = board.cell(i);
            Kind k = kinds.computeIfAbsent(board.target(i), target -> Kind.of(target, facts));
            CellData data = template.data().get(c);
            if (data != null && data.item() != null) k = k.from(Materials.cost(board.target(i), data, facts));
            airTarget[i] = k.air;
            if (!k.air) res.add(c);
            placeState[i] = k.place;
            cost[i] = k.cost;
            item[i] = k.item;
            fluid[i] = k.fluid;
            detail[i] = k.detail;
            door[i] = k.door;
            glazing[i] = k.glazing;
            structure[i] = k.structure;
            toolKind[i] = k.tool;
            insideCorner[i] = Zones.insideCorner(template, c);
            zone[i] = zones.computeIfAbsent(Zones.zoneOf(template, c), z -> z);
        }
        reserved = Collections.unmodifiableSet(res);
    }

    /** What every cell with the same target shares: the mansion's box has 960,000 cells and a few hundred targets. */
    private record Kind(String place, Map<String, Integer> cost, ItemCount item, boolean air, boolean fluid, boolean detail,
                        boolean door, boolean glazing, boolean structure, String tool) {
        /** The same block placed from the items of {@code exact}. */
        Kind from(Map<String, Integer> exact) {
            if (item == null || exact.equals(cost)) return this;
            String key = exact.keySet().stream().filter(i -> ItemKey.id(i).equals(item.item())).findFirst().orElse(item.item());
            return new Kind(place, Collections.unmodifiableMap(exact), new ItemCount(key, item.count()), air, fluid, detail,
                door, glazing, structure, tool);
        }

        static Kind of(String target, BlockFacts facts) {
            String ident = States.parse(target).name();
            // Python's todo carries the placed state: every class test reads it, not the target
            String place = States.placeState(target);
            // the first piece of a plant or a light is as little of the structure as all of it
            boolean tended = Tend.tended(States.parse(target));
            String use = Materials.TOOL_USES.get(ident);
            return new Kind(place, Collections.unmodifiableMap(Materials.cost(target, facts)),
                Materials.itemForState(target, facts), States.AIR.contains(ident),
                States.FLUIDS.contains(States.parse(place).name()), States.isDetail(place) || tended, States.isDoor(place),
                States.isGlazing(place), States.isStructure(place) && !tended, use == null ? null : use.substring(1));
        }
    }

    GivenUp.Todo todo(int i, Cell c) {
        return new GivenUp.Todo(c, placeState[i]);
    }

    /** Template air the finished shell closes in; only needed once a scaffold stands in a template cell. */
    Set<Cell> sealedAir() {
        if (sealedAir == null) sealedAir = SealedAir.of(template, facts);
        return sealedAir;
    }
}
