package com.vulpine.mcb.core.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** The words of a chat line: whom it names, whether it says stop, and how a reply is cut into lines. */
public final class ChatWords {
    /** What Minecraft takes in one chat line. */
    public static final int LINE_CHARS = 256;
    private static final int MAX_LINES = 2;
    private static final Set<String> STOP = Set.of("stop", "halt", "cancel", "wait", "freeze", "enough");
    private static final Set<String> FILLER = Set.of("it", "please", "pls", "now");
    private static final Pattern GROUP = Pattern.compile("(?<![A-Za-z0-9_])"
            + "(?:everyone|all\\s+bots|both\\s+of\\s+you|all\\s+of\\s+you|team|squad|bots|guys)(?![A-Za-z0-9_])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD = Pattern.compile("[a-z']+");
    private static final Pattern SPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private ChatWords() {}

    private static Pattern name(String bot) {
        return Pattern.compile("(?<![A-Za-z0-9_])@?" + Pattern.quote(bot) + "(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE);
    }

    /** Whether the line names the bot (MCBot2 does not name MCBot). */
    public static boolean names(String line, String bot) { return name(bot).matcher(line).find(); }

    /** Whether the line speaks to the whole group rather than one bot. */
    public static boolean isGroup(String line) { return GROUP.matcher(line).find(); }

    /** The line without the bot's name, or the words that stand for all of them. */
    static String unaddressed(String line, String bot) { return GROUP.matcher(name(bot).matcher(line).replaceAll(" ")).replaceAll(" "); }

    /** Whether the line, without this bot's name, is nothing but stop words. */
    public static boolean isStop(String line, String bot) {
        boolean stop = false;
        var words = WORD.matcher(name(bot).matcher(line).replaceAll(" ").toLowerCase(java.util.Locale.ROOT));
        while (words.find()) {
            if (STOP.contains(words.group())) stop = true;
            else if (!FILLER.contains(words.group())) return false;
        }
        return stop;
    }

    /** One line of text: every run of whitespace is a single space. */
    static String flat(String text) { return SPACE.matcher(text).replaceAll(" ").strip(); }

    /** A reply as one or two chat lines, cut between words; what does not fit ends in "...". */
    public static List<String> lines(String reply) {
        String text = flat(reply);
        var out = new ArrayList<String>();
        while (!text.isEmpty()) {
            if (text.length() <= LINE_CHARS) {
                out.add(text);
                break;
            }
            boolean last = out.size() == MAX_LINES - 1;
            int room = last ? LINE_CHARS - 3 : LINE_CHARS;
            int cut = text.lastIndexOf(' ', room);
            if (cut <= 0) cut = Character.isLowSurrogate(text.charAt(room)) ? room - 1 : room;
            out.add(text.substring(0, cut).stripTrailing() + (last ? "..." : ""));
            if (last) break;
            text = text.substring(cut).stripLeading();
        }
        return List.copyOf(out);
    }
}
