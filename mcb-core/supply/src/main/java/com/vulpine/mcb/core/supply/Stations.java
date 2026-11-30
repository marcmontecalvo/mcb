package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * The job's shared crafting stations: the placed ones (one per kind, verified against the live
 * world on every read) and the pending ones (a spot a body is placing right now). A pending
 * spot only counts while its {@link ClaimKey#station} claim is live and held by someone else:
 * a body that died mid-placement frees the spot by letting the claim lapse.
 */
final class Stations {
    private final WorldView world;
    private final ClaimTable claims;
    private final Map<Recipe.Station, Cell> placed = new EnumMap<>(Recipe.Station.class);
    private final Map<Recipe.Station, Cell> pending = new EnumMap<>(Recipe.Station.class);

    Stations(WorldView world, ClaimTable claims) {
        this.world = world;
        this.claims = claims;
    }

    Optional<Cell> placed(Recipe.Station kind) {
        Cell c = placed.get(kind);
        if (c == null) return Optional.empty();
        String block = kind.block();
        String state = world == null || block == null ? null : world.state(c);
        if (state != null && !BlockState.name(state).equals(block)) {
            placed.remove(kind);
            return Optional.empty();
        }
        return Optional.of(c);
    }

    void note(Recipe.Station kind, Cell c) {
        placed.put(kind, c);
        pending.remove(kind);
    }

    /** The spot another body (not {@code bodyId}) is placing a {@code kind} at, while its claim is live. */
    Optional<Cell> placing(Recipe.Station kind, String bodyId, long tick) {
        Cell c = pending.get(kind);
        if (c == null) return Optional.empty();
        Optional<String> owner = claims.owner(ClaimKey.station(c), tick);
        if (owner.isEmpty()) {
            pending.remove(kind);
            return Optional.empty();
        }
        return owner.get().equals(bodyId) ? Optional.empty() : Optional.of(c);
    }

    void markPlacing(Recipe.Station kind, Cell spot) {
        pending.put(kind, spot);
    }

    void clearPlacing(Recipe.Station kind, Cell spot) {
        pending.remove(kind, spot);
    }
}
