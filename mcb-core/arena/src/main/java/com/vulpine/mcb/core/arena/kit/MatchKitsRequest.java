package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonElement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code kits} config of {@code arena_start}: how the match's kits are chosen. {@code kit} names the kit for
 * {@code uniform}, {@code team_kits} one per team, {@code player_choices} a pick per player ({@code class_picker}),
 * {@code pool} limits what a roll may land on (default: every kit), {@code reroll_on_respawn} gives a returning
 * player a new roll, and {@code seed} fixes the rolls (default: a fresh one, reported back).
 */
public record MatchKitsRequest(String mode, String kit, Map<String, String> teamKits, Map<String, String> playerChoices,
        List<String> pool, boolean rerollOnRespawn, Long seed) {
    static final Set<String> FIELDS =
            Set.of("mode", "kit", "team_kits", "player_choices", "pool", "reroll_on_respawn", "seed");

    public MatchKitsRequest {
        teamKits = Map.copyOf(teamKits);
        playerChoices = Map.copyOf(playerChoices);
        pool = pool == null ? null : List.copyOf(pool);
    }

    public static MatchKitsRequest of(String mode) {
        return new MatchKitsRequest(mode, null, Map.of(), Map.of(), null, false, null);
    }

    public MatchKitsRequest withKit(String kit) {
        return new MatchKitsRequest(mode, kit, teamKits, playerChoices, pool, rerollOnRespawn, seed);
    }

    public MatchKitsRequest withPool(List<String> pool) {
        return new MatchKitsRequest(mode, kit, teamKits, playerChoices, pool, rerollOnRespawn, seed);
    }

    public MatchKitsRequest withSeed(Long seed) {
        return new MatchKitsRequest(mode, kit, teamKits, playerChoices, pool, rerollOnRespawn, seed);
    }

    public MatchKitsRequest withReroll(boolean reroll) {
        return new MatchKitsRequest(mode, kit, teamKits, playerChoices, pool, reroll, seed);
    }

    public MatchKitsRequest withTeamKit(String team, String kitId) {
        var next = new LinkedHashMap<>(teamKits);
        next.put(team, kitId);
        return new MatchKitsRequest(mode, kit, next, playerChoices, pool, rerollOnRespawn, seed);
    }

    public MatchKitsRequest withChoice(String player, String kitId) {
        var next = new LinkedHashMap<>(playerChoices);
        next.put(player, kitId);
        return new MatchKitsRequest(mode, kit, teamKits, next, pool, rerollOnRespawn, seed);
    }

    public static MatchKitsRequest parse(JsonElement el) {
        var obj = Strict.object(el, "'kits'");
        Strict.only(obj, FIELDS, "'kits'");
        var mode = Strict.string(obj, "mode");
        if (mode == null) throw Strict.bad("'kits' needs a 'mode' (" + String.join(", ", KitJson.KIT_MODES) + ")");
        return new MatchKitsRequest(mode, Strict.string(obj, "kit"), Strict.stringMap(obj, "team_kits"),
                Strict.stringMap(obj, "player_choices"), Strict.stringList(obj, "pool"),
                Strict.bool(obj, "reroll_on_respawn", false), Strict.whole(obj, "seed"));
    }
}
