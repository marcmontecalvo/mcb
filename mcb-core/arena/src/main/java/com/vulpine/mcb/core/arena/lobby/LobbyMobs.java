package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.WaveSpec;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Caller;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Mobs;
import java.util.regex.Pattern;

/** The mobs that fight on a team's side. */
final class LobbyMobs {
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final String VANILLA = "minecraft:";

    private final LobbyData d;
    private final LobbyChecks checks;

    LobbyMobs(LobbyData data, LobbyChecks checks) {
        d = data;
        this.checks = checks;
    }

    /** {@code count} is null when it wasn't a number, {@code kit} when the mobs come as they are. */
    Mobs add(Caller caller, String team, String mob, Integer count, String kit) {
        var id = mobId(mob);
        if (count == null || count < 1) throw new LobbyRefusal("Mob group count must be a positive integer.");
        d.requireHostChange(caller);
        var side = LobbyState.key(team.strip());
        checks.requireMobRoom(side, count);
        d.leaveRecap();
        var group = new Mobs("m-" + d.nextMobs++, side, id, count, kit);
        d.mobs.add(group);
        var name = LobbyWords.mapLabel(id.startsWith(VANILLA) ? id.substring(VANILLA.length()) : id);
        d.bump("The " + LobbyWords.teamLabel(side) + " added " + count + "x " + name + ".");
        return group;
    }

    void move(Caller caller, String id, String team) {
        d.requireHostChange(caller);
        var side = LobbyState.key(team.strip());
        var info = d.mapInfo();
        if (!info.teams().contains(side))
            throw new LobbyRefusal("Team " + side + " is not available on " + info.name() + " (available: "
                + String.join(", ", info.teams()) + ").");
        int at = find(id);
        d.leaveRecap();
        d.mobs.set(at, d.mobs.get(at).on(side));
        d.bump(caller.name() + " moved mob group " + d.mobs.get(at).id() + " to " + side + ".");
    }

    void remove(Caller caller, String id) {
        d.requireHostChange(caller);
        int at = find(id);
        d.leaveRecap();
        d.bump(caller.name() + " removed mob group " + d.mobs.remove(at).id() + ".");
    }

    private int find(String id) {
        for (int i = 0; i < d.mobs.size(); i++) if (d.mobs.get(i).id().equals(id)) return i;
        throw new LobbyRefusal("Unknown mob group " + LobbyRefusal.quoted(id) + ".");
    }

    private static String mobId(String mob) {
        var id = LobbyState.key(mob.strip());
        if (id.isEmpty()) throw new LobbyRefusal("Mob type is required");
        if (id.indexOf(':') < 0) id = VANILLA + id;
        if (!ID.matcher(id).matches()) throw new LobbyRefusal("Invalid mob id: " + LobbyRefusal.quoted(mob));
        if (WaveSpec.FORBIDDEN.contains(id)) throw new LobbyRefusal("Mob " + id + " is not allowed");
        return id;
    }
}
