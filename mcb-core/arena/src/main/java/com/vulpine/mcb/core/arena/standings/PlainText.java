package com.vulpine.mcb.core.arena.standings;

import java.util.ArrayList;
import java.util.List;

/** A board or a chat table as one line of text for the server log: the words the players saw, without colours or padding. */
public final class PlainText {
    private PlainText() {}

    /** The title, then every line with its value. */
    public static String board(SeriesBoard.Board board) {
        var out = new ArrayList<String>();
        out.add(board.title());
        for (var line : board.lines()) out.add(squeeze(line.text() + " " + line.value()));
        return String.join(" | ", out);
    }

    /** Every row of {@code rows}, its columns one space apart. */
    public static String table(List<List<Seg>> rows) {
        var out = new ArrayList<String>();
        for (var row : rows) {
            var text = new StringBuilder();
            for (var seg : row) text.append(seg.text());
            out.add(squeeze(text.toString()));
        }
        return String.join(" | ", out);
    }

    private static String squeeze(String text) { return text.strip().replaceAll(" +", " "); }
}
