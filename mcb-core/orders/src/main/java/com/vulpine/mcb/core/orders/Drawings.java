package com.vulpine.mcb.core.orders;

import com.google.gson.JsonObject;
import java.util.List;

/** What a bot can be told to build, by name. */
public interface Drawings {
    /** The redstone devices, which the mod has the drawings of. */
    List<String> devices();

    /** The saved templates, in order. */
    List<String> templates();

    /** The build file of that name, or null. */
    JsonObject template(String name);
}
