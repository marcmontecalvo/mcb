package com.vulpine.mcb.core.chat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A player's call to the bots on their side, as one says it in a fight: "focus Bob", "on me", "spread out". Every one of
 * those bots takes it at once, with no model in between. A line that is not wholly a call is talk.
 *
 * @param mode   the order's wire name (combat's {@code Directive.Mode})
 * @param target the foe it names, as the world calls it; null for a call that names none
 */
public record TeamWord(String mode, String target) {
    private static final Pattern NOISE = Pattern.compile(
            "\\b(?:everyone|every one|everybody|all bots|both of you|all of you|team|squad|bots|guys|please|pls|now|quick|quickly|lets|let's)\\b");
    private static final Pattern NOT_WORDS = Pattern.compile("[^\\p{L}\\p{N}_':?]+");
    private static final Pattern FOE = Pattern.compile(
            "(focus(?: fire)?(?: on)?|target|get|kill|attack|take out|go for|shoot|gang up on|pin(?: down)?|flank|surround) (?:the |that )?(.+)");
    /** The whole call, for each order that names no foe. */
    private static final Map<String, Pattern> CALLS = new LinkedHashMap<>();
    static {
        CALLS.put("regroup", Pattern.compile("regroup|on me|to me|come here|come to me|follow me|with me|(?:stay|stick) (?:with|near|by) me"
                + "|stay close|group up|stick together|fall back"));
        CALLS.put("hold", Pattern.compile("hold|hold (?:here|there|position|your ground|the line)|stay (?:here|there|put)"));
        CALLS.put("split", Pattern.compile("split|split up|spread|spread out|scatter"));
        CALLS.put("protect", Pattern.compile("(?:i )?need help|help|help me|(?:cover|protect|guard|defend) me"));
        CALLS.put("kite", Pattern.compile("kite|keep (?:your distance|back|away)|back off"));
        CALLS.put("auto", Pattern.compile("(?:do|go do) your (?:own )?thing|fight freely|free fight|as you like|carry on|never ?mind"));
    }

    /**
     * What the line calls for, or null when it is talk.
     *
     * @param foes the speaker's living foes, nearest first: what the world calls each (a name, or a mob's type) and the
     *     other words people use for it
     */
    public static TeamWord of(String line, Map<String, List<String>> foes) {
        String said = ChatWords.flat(NOISE.matcher(NOT_WORDS.matcher(line.toLowerCase(Locale.ROOT)).replaceAll(" ")).replaceAll(" "));
        for (var call : CALLS.entrySet()) if (call.getValue().matcher(said).matches()) return new TeamWord(call.getKey(), null);
        var at = FOE.matcher(said);
        if (!at.matches()) return null;
        String foe = foe(at.group(2), foes);
        return foe == null ? null : new TeamWord(at.group(1).equals("flank") ? "flank" : "focus", foe);
    }

    private static String foe(String said, Map<String, List<String>> foes) {
        for (String name : foes.keySet()) if (name.equalsIgnoreCase(said)) return name;
        String one = said.endsWith("s") ? said.substring(0, said.length() - 1) : said;
        for (var foe : foes.entrySet()) if (foe.getValue().contains(said) || foe.getValue().contains(one)) return foe.getKey();
        return null;
    }

    /** The short answer one of the bots gives for all of them. */
    String reply(String speaker) {
        return switch (mode) {
            case "focus" -> "On " + foe() + "!";
            case "flank" -> "Going round " + foe() + ".";
            case "regroup" -> "Coming to you, " + speaker + ".";
            case "hold" -> "Holding here.";
            case "split" -> "Spreading out.";
            case "protect" -> "Covering you, " + speaker + "!";
            case "kite" -> "Keeping our distance.";
            default -> "Fighting our own way.";
        };
    }

    private String foe() {
        int colon = target.indexOf(':');
        return colon < 0 ? target : "the " + target.substring(colon + 1).replace('_', ' ');
    }
}
