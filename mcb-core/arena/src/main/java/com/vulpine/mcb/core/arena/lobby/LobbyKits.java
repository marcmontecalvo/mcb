package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.kit.KitError;
import com.vulpine.mcb.core.arena.kit.KitJson;
import com.vulpine.mcb.core.arena.kit.KitTweak;
import com.vulpine.mcb.core.arena.kit.StoredKit;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Caller;
import java.util.ArrayList;
import java.util.List;

/** Which kit everyone brings: the host's choice for all, a team or a seat, the pool to pick from, and each player's own pick. */
final class LobbyKits {
    private static final List<String> TWEAK_FIELDS = List.of("add_items", "remove_items", "replace_items", "enchant_tweaks");

    private final LobbyData d;
    private final KitShelf shelf;

    LobbyKits(LobbyData data, KitShelf shelf) {
        d = data;
        this.shelf = shelf;
    }

    /** Whether a player can be given this: a kit there is, or "random". */
    boolean offers(String id) { return id.equals(KitJson.RANDOM_SENTINEL) || (!id.isEmpty() && shelf.find(id) != null); }

    void kit(Caller caller, Ask ask) {
        d.requireHostChange(caller);
        var kit = ask.text("kit").strip();
        if (kit.isEmpty()) throw new LobbyRefusal("Kit must be a non-empty string.");
        var team = ask.text("team");
        var slot = ask.text("slot");
        if (team.isEmpty() && slot.isEmpty()) {
            d.kit = kit;
            if (ask.optional("weapon_material") != null) d.weaponMaterial = ask.id("weapon_material");
            if (ask.optional("armor_material") != null) d.armorMaterial = ask.id("armor_material");
            d.bump(caller.name() + " changed kit to " + kit + ".");
            return;
        }
        var seat = slot.isEmpty() ? LobbyData.TEAM_KIT + team : LobbyData.SLOT_KIT + slot;
        d.kitOverrides.put(seat, kit);
        if (slot.isEmpty()) d.teamKits.put(LobbyState.key(team.strip()), kit);
        d.bump(caller.name() + " set kit override for " + seat + " to " + kit + ".");
    }

    void mode(Caller caller, String text) {
        d.requireHostChange(caller);
        var mode = LobbyState.key(text.strip());
        if (!KitNames.knownMode(mode))
            throw new LobbyRefusal("Unknown kit mode " + LobbyRefusal.quoted(text) + " (valid: "
                + String.join(", ", KitJson.KIT_MODES) + ").");
        d.leaveRecap();
        d.kitMode = mode;
        d.bump(caller.name() + " set kit mode to " + mode + ".");
    }

    /** The kits players may pick; an empty list for every kit. */
    void pool(Caller caller, Ask ask) {
        d.requireHostChange(caller);
        var pool = new ArrayList<String>();
        var wanted = ask.text("pool").isEmpty() ? null : ask.list("pool", "Kit pool must be a list of kit ids (empty: all).");
        if (wanted != null) {
            for (var entry : wanted) {
                var typed = entry.isJsonPrimitive() ? entry.getAsString() : entry.toString();
                var id = LobbyState.key(typed.strip());
                if (id.isEmpty() || shelf.find(id) == null)
                    throw new LobbyRefusal("unknown_kit", "Unknown kit " + LobbyRefusal.quoted(typed) + " in kit pool.");
                if (!pool.contains(id)) pool.add(id);
            }
        }
        d.leaveRecap();
        d.kitPool.clear();
        d.kitPool.addAll(pool);
        d.bump(caller.name() + " updated kit pool (" + (pool.isEmpty() ? "every kit" : String.join(", ", pool)) + ").");
    }

    void reroll(Caller caller, boolean on) {
        d.requireHostChange(caller);
        d.leaveRecap();
        d.reroll = on;
        d.bump(caller.name() + " " + (on ? "enabled" : "disabled") + " kit re-roll on respawn.");
    }

    /**
     * A player's own kit, or with {@code target} the kit the host gives someone. While one kit goes for everyone, picking
     * without a target changes that one, which only the host may do.
     */
    void pick(Caller caller, String typed, String target) {
        var kit = LobbyState.key(typed.strip());
        if (kit.isEmpty()) throw new LobbyRefusal("Kit id is required.");
        d.requireRevision(caller.revision());
        d.requireNotFrozen();
        d.leaveRecap();
        boolean forOther = target != null && !LobbyState.same(target.strip(), caller.name().strip());
        boolean forAll = target == null && d.kitMode.equals(KitNames.UNIFORM);
        if (forOther || forAll) d.requireHost(caller);
        if (forAll) {
            requireKnown(kit, typed);
            d.kit = kit;
            d.bump(caller.name() + " changed kit to " + kit + ".");
            return;
        }
        var subject = seatedName(forOther ? target.strip() : caller.name().strip());
        requireKnown(kit, typed);
        boolean random = kit.equals(KitJson.RANDOM_SENTINEL);
        boolean fromPool = KitNames.Choice.of(d.kitMode) == KitNames.Choice.CLASS_PICKER && !d.kitPool.isEmpty();
        if (!random && fromPool && !d.kitPool.contains(kit))
            throw new LobbyRefusal("invalid_choice", "Kit " + LobbyRefusal.quoted(kit) + " is not in the host's allowed kit pool.");
        d.playerKits.put(subject, kit);
        d.bump(subject + " picked kit " + (random ? "Random" : shelf.find(kit).name()) + ".");
    }

    private void requireKnown(String kit, String typed) {
        if (!offers(kit)) throw new LobbyRefusal("unknown_kit", "Unknown kit " + LobbyRefusal.quoted(typed) + ".");
    }

    private String seatedName(String name) {
        var human = d.human(name);
        if (human != null) return human.name;
        for (var bot : d.bots.values()) if (LobbyState.same(bot.name, name)) return bot.name;
        throw new LobbyRefusal("not_participant", "Join a team before selecting a kit.");
    }

    /** Saves a changed copy of a kit in the library and offers it to the players. */
    StoredKit copy(Caller caller, Ask ask) {
        d.requireHostChange(caller);
        var source = ask.text("source_id");
        var tweaks = new JsonObject();
        for (var field : TWEAK_FIELDS) if (!ask.first(field).isJsonNull()) tweaks.add(field, ask.first(field));
        StoredKit made;
        try {
            made = shelf.copy(source, ask.text("new_name"), ask.optional("new_id"), ask.optional("description"), KitTweak.parse(tweaks));
        } catch (KitError error) {
            throw new LobbyRefusal(error.code(), error.getMessage());
        }
        boolean offer = ask.first("add_to_pool").isJsonNull() || ask.flag("add_to_pool");
        if (offer && !d.kitPool.isEmpty() && !d.kitPool.contains(made.id())) d.kitPool.add(made.id());
        d.leaveRecap();
        d.bump(caller.name() + " created custom kit " + made.name() + " from " + source + ".");
        return made;
    }
}
