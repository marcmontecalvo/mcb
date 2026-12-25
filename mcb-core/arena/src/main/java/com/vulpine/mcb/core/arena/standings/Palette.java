package com.vulpine.mcb.core.arena.standings;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The colours and small text helpers the boards and tables share (pure: the mod only draws what these decide). */
public final class Palette {
    private Palette() {}

    /** The chat colours a board line or a table part may wear (ChatFormatting's, lower case). */
    public static final Set<String> COLORS = Set.of("black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold",
            "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white");
    private static final List<String> TEAM_PALETTE = List.of("red", "blue", "green", "yellow", "light_purple", "aqua", "gold", "white");

    /** Team names the game has no chat colour of the same name for, and the chat colour that looks like them. */
    private static final Map<String, String> LOOKS_LIKE = Map.of("orange", "gold", "purple", "light_purple");

    /** A team named for a colour wears it; any other takes the palette's colour for its place in the plan. */
    public static String teamColor(String team, int index) {
        String name = team.toLowerCase(Locale.ROOT), lower = LOOKS_LIKE.getOrDefault(name, name);
        return COLORS.contains(lower) ? lower : TEAM_PALETTE.get(Math.floorMod(index, TEAM_PALETTE.size()));
    }

    /**
     * How a team marks its players' names (over their heads, in the tab list and chat): a square in the team's colour
     * before the name, which keeps its own colour ("reset"), since red or blue text reads badly against the sky.
     */
    public record NameTag(String badge, String badgeColor, String nameColor) {}

    public static NameTag nameTag(String team, int index) { return new NameTag("■ ", teamColor(team, index), "reset"); }

    /** "red" as "Red". */
    public static String title(String word) { return word.isEmpty() ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1); }

    /** Whether the game's players start on their own team's pads (else every pad is one side's): teams and race. */
    public static boolean sided(String mode) { return mode.equals("teams") || mode.equals("race"); }

    public static double tenth(double v) { return Math.round(v * 10) / 10.0; }

    /** A number of health points to a tenth, without a trailing ".0". */
    public static String fmt(double v) {
        double t = tenth(v);
        return t == Math.rint(t) ? Long.toString((long) t) : Double.toString(t);
    }
}
