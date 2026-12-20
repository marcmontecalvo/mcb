package com.vulpine.mcb.core.arena.standings;

/** One sidebar line: its text, the value shown at its right ("" for none), a colour of {@link Palette#COLORS}, bold, struck through. */
public record Line(String text, String value, String color, boolean bold, boolean struck) {}
