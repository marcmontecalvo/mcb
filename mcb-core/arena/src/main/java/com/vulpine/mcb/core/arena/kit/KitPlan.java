package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The kit plan of one match: who is dressed in what, decided once at match start. A player named in {@code roles} gets
 * the role's kit; everyone else gets what the {@code kits} resolution rolled or picked. With {@code reroll_on_respawn}
 * a returning player (who has no role) is rolled a new kit, which this plan then remembers as their current one.
 */
public final class KitPlan {
    private final Resolution resolution; // null for a roles-only plan
    private final String rolePreset; // null without roles
    private final Map<String, String> roles; // canonical name -> role
    private final Map<String, List<GiveEntry>> roleKits;
    private final Map<String, String> names = new HashMap<>(); // lower-case -> canonical
    private final Map<String, Assignment> assignments = new LinkedHashMap<>();
    private final Map<String, Integer> respawnIndex = new HashMap<>();
    private final List<String> order = new ArrayList<>();

    private KitPlan(Resolution resolution, String rolePreset, Map<String, String> roles,
            Map<String, List<GiveEntry>> roleKits) {
        this.resolution = resolution;
        this.rolePreset = rolePreset;
        this.roles = roles;
        this.roleKits = roleKits;
    }

    /** The plan for a match, or {@code null} when neither kits nor roles were asked for. */
    public static KitPlan build(KitLibrary lib, MatchKitsRequest kits, RolesRequest roles, RolePresets.Source source,
            List<String> participants, Map<String, List<String>> teams) {
        boolean hasRoles = roles != null && !roles.players().isEmpty();
        if (kits == null && !hasRoles) return null;

        var resolution = kits == null ? null : KitResolver.resolve(lib, kits, participants, teams);
        var known = new HashMap<String, String>();
        for (var p : participants) known.putIfAbsent(p.toLowerCase(Locale.ROOT), p);
        if (resolution != null) resolution.assignments().keySet().forEach(p -> known.putIfAbsent(p.toLowerCase(Locale.ROOT), p));

        var named = new LinkedHashMap<String, String>();
        Map<String, List<GiveEntry>> roleKits = Map.of();
        if (hasRoles) {
            roleKits = RolePresets.load(roles.preset(), source);
            for (var e : roles.players().entrySet()) {
                var canonical = known.get(e.getKey().toLowerCase(Locale.ROOT));
                if (canonical == null) {
                    throw new KitError("unknown_player", e.getKey() + " is not in the match, so it cannot take a role");
                }
                if (!roleKits.containsKey(e.getValue())) {
                    throw new KitError("invalid_roles", "the kits have no " + e.getValue() + " kit (for " + e.getKey() + ")");
                }
                named.put(canonical, e.getValue());
            }
        }

        var plan = new KitPlan(resolution, hasRoles ? roles.preset() : null, named, roleKits);
        if (resolution != null) {
            resolution.assignments().forEach((player, a) -> plan.add(player, a));
        }
        named.keySet().forEach(player -> plan.add(player, plan.assignments.get(player)));
        return plan;
    }

    private void add(String player, Assignment assignment) {
        if (names.putIfAbsent(player.toLowerCase(Locale.ROOT), player) == null) order.add(player);
        if (assignment != null) assignments.put(player, assignment);
    }

    public synchronized List<String> players() {
        return List.copyOf(order);
    }

    private String canonical(String player) {
        return player == null ? null : names.get(player.strip().toLowerCase(Locale.ROOT));
    }

    /** The give entries to dress {@code player} in, or {@code null} when the plan leaves them alone. */
    public synchronized List<GiveEntry> giveFor(String player) {
        var name = canonical(player);
        if (name == null) return null;
        var role = roles.get(name);
        if (role != null) return roleKits.get(role);
        var a = assignments.get(name);
        return a == null ? null : a.compiled();
    }

    public synchronized String kitIdFor(String player) {
        var name = canonical(player);
        if (name == null) return null;
        var role = roles.get(name);
        if (role != null) return "role:" + role;
        var a = assignments.get(name);
        return a == null ? null : a.kitId();
    }

    public synchronized Assignment assignmentFor(String player) {
        var name = canonical(player);
        return name == null ? null : assignments.get(name);
    }

    public boolean rerolls() {
        return resolution != null && resolution.rerollOnRespawn();
    }

    /**
     * A returning player's new kit (and remembered as their current one), or {@code null} when the plan does not
     * reroll, the player is bound to a role, or the player is not in the plan.
     */
    public synchronized List<GiveEntry> reroll(KitLibrary lib, String player, int respawnNumber) {
        var name = canonical(player);
        if (!rerolls() || name == null || roles.containsKey(name)) return null;
        var current = assignments.get(name);
        var next = KitResolver.rollRespawn(lib, resolution.pool(), resolution.seed(), name, respawnNumber,
                current == null ? null : current.kitId());
        assignments.put(name, next);
        respawnIndex.put(name, respawnNumber);
        return next.compiled();
    }

    /** The assignment as the status and match events show it: no give lists. */
    public synchronized JsonObject toJson() {
        var o = new JsonObject();
        if (resolution != null) {
            o.addProperty("mode", resolution.mode());
            o.addProperty("seed", resolution.seed());
            o.add("pool", KitJson.strings(resolution.pool()));
            o.addProperty("reroll_on_respawn", resolution.rerollOnRespawn());
            o.add("shared_kit", resolution.sharedKit() == null ? JsonNull.INSTANCE
                    : new com.google.gson.JsonPrimitive(resolution.sharedKit()));
            o.add("recap_summary", resolution.toJson(false).get("recap_summary"));
        }
        var all = new JsonObject();
        for (var player : order) {
            var role = roles.get(player);
            JsonObject entry;
            if (role != null) {
                entry = new JsonObject();
                entry.addProperty("kit_id", "role:" + role);
                entry.addProperty("kit_name", role);
                entry.addProperty("requested", "role");
                entry.addProperty("random_rolled", false);
            } else {
                var a = assignments.get(player);
                if (a == null) continue;
                entry = a.toJson(false);
                var index = respawnIndex.get(player);
                if (index != null) entry.addProperty("respawn_index", index);
            }
            all.add(player, entry);
        }
        o.add("assignments", all);
        if (rolePreset != null) {
            var r = new JsonObject();
            roles.forEach(r::addProperty);
            o.add("roles", r);
            o.addProperty("role_preset", rolePreset);
        }
        return o;
    }
}
