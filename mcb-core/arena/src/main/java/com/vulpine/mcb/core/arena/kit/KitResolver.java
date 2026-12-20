package com.vulpine.mcb.core.arena.kit;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Resolves a match's kits in one step across the five lobby kit modes, with a seed so a match can be replayed, and rolls
 * a returning player's new kit. Every error is a {@link KitError} with a stable code.
 */
public final class KitResolver {
    private static final SecureRandom SEEDS = new SecureRandom();

    private KitResolver() {}

    public static Resolution resolve(KitLibrary lib, MatchKitsRequest req, List<String> participants,
            Map<String, List<String>> teams) {
        return resolve(lib, req, participants, teams, true);
    }

    public static Resolution resolve(KitLibrary lib, MatchKitsRequest req, List<String> participants,
            Map<String, List<String>> teams, boolean randomFallback) {
        var mode = req.mode();
        if (mode == null || !KitJson.KIT_MODES.contains(mode)) {
            throw new KitError("invalid_mode",
                    "Unknown kit mode '" + mode + "'; expected one of " + String.join(", ", KitJson.KIT_MODES));
        }
        if (req.seed() != null && req.seed() < 0) throw new KitError("invalid_seed", "seed must be a whole number, 0 or more");

        var players = dedupe(participants, teams);
        var pool = validatedPool(lib, req.pool());
        long seed = req.seed() != null ? req.seed() : SEEDS.nextLong() >>> 11;
        var rng = new KitRng(seed);
        var assignments = new LinkedHashMap<String, Assignment>();
        String shared = null;
        String sharedName = null;

        switch (mode) {
            case "uniform" -> {
                var asked = req.kit() == null || req.kit().isBlank() ? "fighter" : req.kit().strip().toLowerCase(Locale.ROOT);
                boolean rolled = asked.equals(KitJson.RANDOM_SENTINEL);
                var kit = lib.getKit(rolled ? rng.choice(pool) : asked);
                shared = kit.id();
                sharedName = kit.name();
                for (var p : players) assignments.put(p, Assignment.of(kit, asked, rolled));
            }
            case "per_team" -> {
                if (teams == null || teams.isEmpty()) throw new KitError("missing_team", "per_team mode requires teams");
                var teamOf = new LinkedHashMap<String, String>();
                teams.forEach((team, members) -> members.forEach(m -> teamOf.put(m.toLowerCase(Locale.ROOT), team)));
                var used = new TreeSet<String>();
                for (var p : players) {
                    var team = teamOf.get(p.toLowerCase(Locale.ROOT));
                    if (team == null) throw new KitError("missing_team", "Participant '" + p + "' has no team assignment");
                    used.add(team);
                }
                var perTeam = new LinkedHashMap<String, Assignment>();
                for (var team : used) {
                    var asked = req.teamKits().get(team);
                    if (asked == null || asked.isBlank()) {
                        throw new KitError("missing_team_kit", "Team '" + team + "' has no kit assigned");
                    }
                    var norm = asked.strip().toLowerCase(Locale.ROOT);
                    if (norm.equals(KitJson.RANDOM_SENTINEL)) {
                        perTeam.put(team, Assignment.of(lib.getKit(rng.choice(pool)), KitJson.RANDOM_SENTINEL, true));
                    } else {
                        var kit = lib.getKit(norm);
                        perTeam.put(team, Assignment.of(kit, kit.id(), false));
                    }
                }
                for (var p : players) assignments.put(p, perTeam.get(teamOf.get(p.toLowerCase(Locale.ROOT))));
            }
            case "class_picker" -> {
                Set<String> allowed = new HashSet<>(pool);
                for (var p : players) {
                    var raw = playerValue(req.playerChoices(), p);
                    String norm;
                    if (raw == null || raw.isBlank()) {
                        if (!randomFallback) {
                            throw new KitError("missing_choice", "Participant '" + p + "' has not selected a kit");
                        }
                        norm = KitJson.RANDOM_SENTINEL;
                    } else {
                        norm = raw.strip().toLowerCase(Locale.ROOT);
                    }
                    if (norm.equals(KitJson.RANDOM_SENTINEL)) {
                        assignments.put(p, Assignment.of(lib.getKit(rng.choice(pool)), KitJson.RANDOM_SENTINEL, true));
                    } else {
                        if (!allowed.contains(norm)) {
                            throw new KitError("invalid_choice", "Kit '" + norm + "' is not in the host's allowed pool");
                        }
                        var kit = lib.getKit(norm);
                        assignments.put(p, Assignment.of(kit, kit.id(), false));
                    }
                }
            }
            case "everyone_random" -> {
                for (var p : players) {
                    assignments.put(p, Assignment.of(lib.getKit(rng.choice(pool)), KitJson.RANDOM_SENTINEL, true));
                }
            }
            default -> { // random_shared
                var kit = lib.getKit(rng.choice(pool));
                shared = kit.id();
                sharedName = kit.name();
                for (var p : players) assignments.put(p, Assignment.of(kit, KitJson.RANDOM_SENTINEL, true));
            }
        }
        return new Resolution(mode, seed, pool, req.rerollOnRespawn(), shared, sharedName, assignments);
    }

    /**
     * A returning player's new kit: deterministic per seed, player and respawn index, and never the kit they just had
     * while the pool has another.
     */
    public static Assignment rollRespawn(KitLibrary lib, List<String> poolRequest, long seed, String player,
            int respawnIndex, String previousKitId) {
        if (seed < 0) throw new KitError("invalid_seed", "seed must be a whole number, 0 or more");
        if (respawnIndex < 1) throw new KitError("invalid_respawn_index", "respawn_index must be >= 1");
        if (player == null || player.isBlank()) throw new KitError("invalid_player", "player is required");
        var pool = validatedPool(lib, poolRequest);
        var prev = previousKitId == null ? null : previousKitId.strip().toLowerCase(Locale.ROOT);
        List<String> candidates = pool;
        if (pool.size() > 1 && pool.contains(prev)) {
            candidates = new ArrayList<>(pool);
            candidates.remove(prev);
        }
        var chosen = lib.getKit(KitRng.forRespawn(seed, player, respawnIndex).choice(candidates));
        return Assignment.of(chosen, KitJson.RANDOM_SENTINEL, true);
    }

    static List<String> validatedPool(KitLibrary lib, List<String> requested) {
        List<String> ids;
        if (requested == null) {
            ids = new ArrayList<>(new TreeSet<>(lib.kitIds()));
        } else {
            var set = new TreeSet<String>();
            for (var p : requested) {
                if (p != null && !p.isBlank()) set.add(p.strip().toLowerCase(Locale.ROOT));
            }
            ids = new ArrayList<>(set);
        }
        if (ids.isEmpty()) throw new KitError("empty_pool", "Kit pool must contain at least one valid kit");
        ids.forEach(lib::getKit);
        return ids;
    }

    private static List<String> dedupe(List<String> participants, Map<String, List<String>> teams) {
        var raw = new ArrayList<>(participants);
        if (raw.isEmpty() && teams != null) teams.values().forEach(raw::addAll);
        var seen = new HashSet<String>();
        var ordered = new ArrayList<String>();
        for (var name : raw) {
            if (seen.add(name.toLowerCase(Locale.ROOT))) ordered.add(name);
        }
        if (ordered.isEmpty()) throw new KitError("no_participants", "At least one participant is required");
        return ordered;
    }

    private static String playerValue(Map<String, String> mapping, String player) {
        if (mapping.isEmpty()) return null;
        if (mapping.containsKey(player)) return mapping.get(player);
        var lower = player.toLowerCase(Locale.ROOT);
        for (var e : mapping.entrySet()) {
            if (e.getKey().toLowerCase(Locale.ROOT).equals(lower)) return e.getValue();
        }
        return null;
    }
}
