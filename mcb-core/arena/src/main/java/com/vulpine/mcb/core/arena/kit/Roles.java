package com.vulpine.mcb.core.arena.kit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Squad roles: the vanguard leads and holds the front against the brutes, the striker kills casters and archers, the
 * medic keeps the squad alive with splash potions and weakens the brutes from range.
 */
public final class Roles {
    public static final String VANGUARD = "vanguard";
    public static final String STRIKER = "striker";
    public static final String MEDIC = "medic";
    public static final List<String> ROLES = List.of(VANGUARD, STRIKER, MEDIC);
    public static final String DEFAULT_PRESET = "raid";

    private Roles() {}

    /** The role named {@code role} (any case, padded), or a {@code invalid_roles} refusal. */
    static String check(String role) {
        var name = role == null ? "" : role.strip().toLowerCase(java.util.Locale.ROOT);
        if (!ROLES.contains(name)) {
            throw new KitError("invalid_roles", "role '" + role + "' is not one of " + String.join(", ", ROLES));
        }
        return name;
    }

    /** Roles for a squad nobody assigned: the first leads, a squad of three or more has its last as medic. */
    public static Map<String, String> defaultRoles(List<String> bots) {
        var out = new LinkedHashMap<String, String>();
        for (int i = 0; i < bots.size(); i++) {
            if (i == 0) out.put(bots.get(i), VANGUARD);
            else if (bots.size() >= 3 && i == bots.size() - 1) out.put(bots.get(i), MEDIC);
            else out.put(bots.get(i), STRIKER);
        }
        return out;
    }
}
