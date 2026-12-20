package com.vulpine.mcb.core.arena.standings;

/**
 * A part of a chat line: its text, a colour of {@link Palette#COLORS}, bold, and the text shown when it is hovered (null:
 * none). The after-action tables are drawn in these ({@link Recap}).
 */
public record Seg(String text, String color, boolean bold, String hover) {
    public Seg(String text, String color, boolean bold) { this(text, color, bold, null); }
}
