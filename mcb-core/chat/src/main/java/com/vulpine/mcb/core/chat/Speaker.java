package com.vulpine.mcb.core.chat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Who said a line: {@code source} is "chat" (plain chat) or "command" (/mcb ask); uuid and position may be null. */
public record Speaker(String source, String name, String uuid, List<Double> position) {
    /** What to call them: a line always has some author. */
    public String label() { return name == null || name.isEmpty() ? source : name; }

    Map<String, Object> actor() {
        var out = new LinkedHashMap<String, Object>();
        out.put("source", source);
        out.put("name", name);
        if (uuid != null) out.put("uuid", uuid);
        if (position != null) out.put("position", position);
        return out;
    }
}
