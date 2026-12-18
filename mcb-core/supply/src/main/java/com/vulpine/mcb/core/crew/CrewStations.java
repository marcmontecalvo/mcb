package com.vulpine.mcb.core.crew;

import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The crew's crafting stations: the placed ones (verified against the live world on every read, so one broken
 * is forgotten by every job at once) and the pending ones (a spot a body is placing at right now). Each job
 * reads the ones its scope accepts, in the order they were noted. A pending spot only counts while its
 * {@link ClaimKey#station} claim is live and held by someone else: a body that died mid-placement frees the
 * spot by letting the claim lapse.
 */
public final class CrewStations {
    private final Supplier<WorldView> world;
    private final Map<Recipe.Station, List<Cell>> placed = new EnumMap<>(Recipe.Station.class);
    private final Map<Recipe.Station, List<Cell>> pending = new EnumMap<>(Recipe.Station.class);

    CrewStations(Supplier<WorldView> world) {
        this.world = world;
    }

    /** The first-noted {@code kind} that {@code inScope} accepts and still stands (or cannot be seen). */
    public Optional<Cell> placed(Recipe.Station kind, Predicate<Cell> inScope) {
        for (Cell c : standing(kind)) if (inScope.test(c)) return Optional.of(c);
        return Optional.empty();
    }

    /** Every station of every kind {@code inScope} accepts that still stands: what work must leave standing. */
    public List<Cell> cells(Predicate<Cell> inScope) {
        List<Cell> out = new ArrayList<>();
        for (Recipe.Station kind : List.copyOf(placed.keySet())) {
            for (Cell c : standing(kind)) if (inScope.test(c)) out.add(c);
        }
        return out;
    }

    public void note(Recipe.Station kind, Cell c) {
        List<Cell> cells = placed.computeIfAbsent(kind, k -> new ArrayList<>());
        if (!cells.contains(c)) cells.add(c);
        clearPlacing(kind, c);
    }

    /**
     * The spot in scope another body (not {@code bodyId}) is placing a {@code kind} at, while its claim in
     * {@code claims} is live. A spot whose claim lapsed is dropped.
     */
    public Optional<Cell> placing(Recipe.Station kind, String bodyId, ClaimTable claims, Predicate<Cell> inScope,
                                  long tick) {
        List<Cell> spots = pending.get(kind);
        if (spots == null) return Optional.empty();
        Cell found = null;
        for (Iterator<Cell> it = spots.iterator(); it.hasNext(); ) {
            Cell c = it.next();
            if (!inScope.test(c)) continue;
            Optional<String> owner = claims.owner(ClaimKey.station(c), tick);
            if (owner.isEmpty()) it.remove();
            else if (found == null && !owner.get().equals(bodyId)) found = c;
        }
        return Optional.ofNullable(found);
    }

    /** The caller holds {@code ClaimKey.station(spot)} and is placing there. */
    public void markPlacing(Recipe.Station kind, Cell spot) {
        List<Cell> spots = pending.computeIfAbsent(kind, k -> new ArrayList<>());
        if (!spots.contains(spot)) spots.add(spot);
    }

    public void clearPlacing(Recipe.Station kind, Cell spot) {
        List<Cell> spots = pending.get(kind);
        if (spots != null) spots.remove(spot);
    }

    /** The placed {@code kind}s, the ones the live world shows as something else dropped first. */
    private List<Cell> standing(Recipe.Station kind) {
        List<Cell> cells = placed.get(kind);
        if (cells == null) return List.of();
        WorldView w = world.get();
        String block = kind.block();
        if (w != null && block != null) {
            cells.removeIf(c -> {
                String state = w.state(c);
                return state != null && !BlockState.name(state).equals(block);
            });
        }
        return List.copyOf(cells);
    }
}
