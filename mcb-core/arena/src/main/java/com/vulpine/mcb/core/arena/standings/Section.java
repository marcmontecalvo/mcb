package com.vulpine.mcb.core.arena.standings;

import java.util.List;

/** A block of the sidebar: a head line that always shows (null for none) and members that fold when space runs out. */
public record Section(Line head, List<Line> members) {}
