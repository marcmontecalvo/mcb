package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.kit.KitError;
import com.vulpine.mcb.core.arena.kit.KitTweak;
import com.vulpine.mcb.core.arena.kit.StoredKit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Kits by name alone. */
final class FakeShelf implements KitShelf {
    private final Map<String, StoredKit> kits = new LinkedHashMap<>();

    FakeShelf(Map<String, String> names) { names.forEach(this::put); }

    private StoredKit put(String id, String name) {
        var kit = new StoredKit(id, name, "", List.of(), false, "", "");
        kits.put(id, kit);
        return kit;
    }

    @Override public StoredKit find(String id) { return kits.get(id); }

    @Override public StoredKit copy(String source, String newName, String newId, String description, KitTweak tweak) {
        if (!kits.containsKey(source)) throw new KitError("unknown_kit", "no kit " + source);
        return put(newId == null ? LobbyState.key(newName).replace(' ', '_') : newId, newName);
    }
}
