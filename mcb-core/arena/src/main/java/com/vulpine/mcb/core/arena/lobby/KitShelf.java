package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.kit.KitLibrary;
import com.vulpine.mcb.core.arena.kit.KitTweak;
import com.vulpine.mcb.core.arena.kit.StoredKit;

/** The kits the lobby can hand out. */
public interface KitShelf {
    /** The kit with this id; null when there is none. */
    StoredKit find(String id);

    /** A changed copy of a kit under a new name; a {@code KitError} says why not. */
    StoredKit copy(String source, String newName, String newId, String description, KitTweak tweak);

    static KitShelf of(KitLibrary library) {
        return new KitShelf() {
            @Override public StoredKit find(String id) { return library.hasKit(id) ? library.getKit(id) : null; }

            @Override public StoredKit copy(String source, String newName, String newId, String description, KitTweak tweak) {
                return library.cloneAndTweak(source, newName, newId, description, tweak);
            }
        };
    }
}
