package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.BlockFacts;
import com.vulpine.mcb.core.build.rules.GivenUp;
import com.vulpine.mcb.core.build.rules.ItemCount;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.scaffold.SealedAir;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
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
    final GivenUp.Todo[] todo;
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
        todo = new GivenUp.Todo[size];
        Set<Cell> res = new HashSet<>();
        for (int i = 0; i < size; i++) {
            Cell c = board.cell(i);
            String target = board.target(i);
            String ident = States.parse(target).name();
            airTarget[i] = States.AIR.contains(ident);
            if (!airTarget[i]) res.add(c);
            // Python's todo carries the placed state: every class test below reads it, not the target
            String place = States.placeState(target);
            placeState[i] = place;
            cost[i] = Collections.unmodifiableMap(Materials.cost(target, facts));
            item[i] = Materials.itemForState(target, facts);
            fluid[i] = States.FLUIDS.contains(States.parse(place).name());
            detail[i] = States.isDetail(place);
            door[i] = States.isDoor(place);
            glazing[i] = States.isGlazing(place);
            structure[i] = States.isStructure(place);
            insideCorner[i] = Zones.insideCorner(template, c);
            String use = Materials.TOOL_USES.get(ident);
            toolKind[i] = use == null ? null : use.substring(1);
            zone[i] = Zones.zoneOf(template, c);
            todo[i] = new GivenUp.Todo(c, place);
        }
        reserved = Collections.unmodifiableSet(res);
    }

    /** Template air the finished shell closes in; only needed once a scaffold stands in a template cell. */
    Set<Cell> sealedAir() {
        if (sealedAir == null) sealedAir = SealedAir.of(template, facts);
        return sealedAir;
    }
}
