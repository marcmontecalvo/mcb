package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The build rules evaluated over the whole board at one board version: every cell's readiness instead
 * of one bot's batch. Immutable.
 *
 * @param breaks         cells to break, sorted canopy leaves last, then y, x, z (deferred cells left out)
 * @param uses           cells to Use, sorted y, x, z (deferred cells left out)
 * @param places         every cell still to place that costs something, in Python's order without the
 *                       body-distance terms: y, ground-supported first, inside corners first, x, z
 * @param pours          every cell that lacks its water or lava, basin by basin from the bottom up
 * @param scoops         water sources of the build to fill an empty bucket at now; each fills again at once
 * @param tends          every cell where something is to be used on the block, or a light struck
 * @param fills          every container that stands and lacks items, or that somebody has to look into
 * @param placesShort    the stock lacks something the blocks and pours still cost
 * @param lowest         the lowest layer with ready work (Python's global layer rule); null when none
 * @param zoneLowest     the same per zone (Python's layer rule with a body position)
 * @param givenUp        deferred cells and the cells that hang on them, transitively
 * @param sealedBlockers cells not placed until the sealed foothold over or beside them is broken
 * @param othersLeft     non-door work is left that is not given up (doors wait for it)
 * @param structureLeft  a structure cell is ready now (details wait for it)
 * @param structureZones the zones with a ready structure cell (for a zone-local detail rule)
 * @param remaining      what every cell not given up still costs, plus a cheapest tool for each tool kind
 *                       the stock lacks, in Python's Counter order
 * @param unbuilt        what every cell still to place costs, given up or not: a cell set aside is built later, so
 *                       nothing temporary and no walk may spend its blocks
 * @param shortfall      how much of each remaining item the stock lacks
 * @param fallback       Python's step 9 over the whole build: what to do when nothing can be placed
 * @param zoneFallbacks  the same per zone, for every zone without a READY cell
 */
public record Plan(long version, List<BreakCell> breaks, List<UseCell> uses, List<PlaceCell> places, List<PourCell> pours,
                   List<Cell> scoops, List<TendCell> tends, List<FillCell> fills, boolean placesShort, Integer lowest,
                   Map<Zone, Integer> zoneLowest, Set<Cell> givenUp, Set<Cell> sealedBlockers, boolean othersLeft,
                   boolean structureLeft, Set<Zone> structureZones, LinkedHashMap<String, Integer> remaining,
                   Map<String, Integer> unbuilt, LinkedHashMap<String, Integer> shortfall, Fallback fallback, Map<Zone, Fallback> zoneFallbacks) {
    public Plan {
        breaks = List.copyOf(breaks);
        uses = List.copyOf(uses);
        places = PlaceList.of(places);
        pours = List.copyOf(pours);
        scoops = List.copyOf(scoops);
        tends = List.copyOf(tends);
        fills = List.copyOf(fills);
        zoneLowest = Map.copyOf(zoneLowest);
        givenUp = Set.copyOf(givenUp);
        sealedBlockers = Set.copyOf(sealedBlockers);
        structureZones = Set.copyOf(structureZones);
        remaining = new LinkedHashMap<>(remaining);
        unbuilt = Map.copyOf(unbuilt);
        shortfall = new LinkedHashMap<>(shortfall);
        zoneFallbacks = Map.copyOf(zoneFallbacks);
    }

    /** The places as the list that also answers by cell and by zone. */
    public PlaceList placeList() {
        return (PlaceList) places;
    }

    /** The cell still to place there; null when nothing is. */
    public PlaceCell place(Cell cell) {
        return placeList().at(cell);
    }

    /** A copy: the record stays immutable although Python's Counter order needs a LinkedHashMap. */
    @Override
    public LinkedHashMap<String, Integer> remaining() {
        return new LinkedHashMap<>(remaining);
    }

    @Override
    public LinkedHashMap<String, Integer> shortfall() {
        return new LinkedHashMap<>(shortfall);
    }

    /** The container there that still lacks items; null when none does. */
    public FillCell fill(Cell cell) {
        for (FillCell f : fills) if (f.cell().equals(cell)) return f;
        return null;
    }

    /** Nothing at all is left to break, use, place, pour, tend or fill. */
    public boolean finished() {
        return breaks.isEmpty() && uses.isEmpty() && places.isEmpty() && placeList().far() == 0 && pours.isEmpty() && tends.isEmpty() && fills.isEmpty();
    }
}
