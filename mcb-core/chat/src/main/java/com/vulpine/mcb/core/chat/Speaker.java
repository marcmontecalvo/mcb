package com.vulpine.mcb.core.chat;

import java.util.List;

/** Who said a line: {@code source} is "chat" (plain chat) or "command" (/mcb ask); uuid and position may be null. */
public record Speaker(String source, String name, String uuid, List<Double> position) {
    /** What to call them: a line always has some author. */
    public String label() { return name == null || name.isEmpty() ? source : name; }
}
