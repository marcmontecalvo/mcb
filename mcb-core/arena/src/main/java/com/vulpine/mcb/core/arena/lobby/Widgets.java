package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.lobby.Menu.Button;
import com.vulpine.mcb.core.arena.lobby.Menu.Input;
import com.vulpine.mcb.core.arena.lobby.Menu.Kind;
import com.vulpine.mcb.core.arena.lobby.Menu.Line;
import com.vulpine.mcb.core.arena.lobby.Menu.Option;
import com.vulpine.mcb.core.arena.lobby.Menu.Screen;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The parts the menu's screens are made of, each cut to the menu's limits. */
final class Widgets {
    private Widgets() {}

    /** The longest player or bot name a text box takes. */
    static final int MAX_NAME = 16;
    static final String CHECK = "✔ ";
    static final Button BACK = back("home");

    static Line line(String text) { return line(text, Menu.PLAIN); }

    static Line line(String text, String color) { return line(text, color, false, Menu.MAX_LINE); }

    static Line line(String text, String color, boolean bold, int limit) { return new Line(LobbyWords.cut(text, limit), color, bold); }

    /** An action for a button: its name, then its fields as key, value pairs. */
    static Map<String, Object> action(String name, Object... fields) {
        var out = new LinkedHashMap<String, Object>();
        out.put("action", name);
        for (int i = 0; i < fields.length; i += 2)
            out.put((String) fields[i], fields[i + 1] instanceof String s ? LobbyWords.cut(s, Menu.MAX_PAYLOAD_TEXT) : fields[i + 1]);
        return out;
    }

    static Button go(String label, String screen, String color, String tip) { return button(label, color, tip, Kind.GO, screen, Map.of()); }

    static Button go(String label, String screen) { return go(label, screen, null, null); }

    static Button act(String label, Map<String, Object> action, String color, String tip) {
        return button(label, color, tip, Kind.ACTION, null, action);
    }

    static Button submit(String label, Map<String, Object> action, String color) {
        return button(label, color, null, Kind.SUBMIT, null, action);
    }

    private static Button button(String label, String color, String tip, Kind kind, String target, Map<String, Object> payload) {
        var shown = tip == null || tip.isEmpty() ? null : LobbyWords.cut(tip, Menu.MAX_TIP);
        return new Button(LobbyWords.cut(label, Menu.MAX_LABEL), shown, color, 0, kind, target, payload);
    }

    static Button back(String screen) { return go("Back", screen); }

    /** A dialog's own button width, the space kept free on each side of the text, and the width of a list's buttons. */
    private static final int DIALOG_BUTTON_WIDTH = 150, BUTTON_MARGIN = 2;
    static final int LIST_WIDTH = 250;

    /** How wide the stock client's font draws text, in its pixels. */
    static int pixels(String text) {
        return text.codePoints().map(c -> switch (c) {
            case '!', '\'', ',', '.', ':', ';', 'i', '|', '·' -> 2;
            case '`', 'l' -> 3;
            case ' ', 'I', '[', ']', 't', '"' -> 4;
            case '(', ')', '*', '<', '>', 'f', 'k', '{', '}' -> 5;
            case '@', '~' -> 7;
            default -> c < 128 ? 6 : 9;
        }).sum();
    }

    /** A screen of picks: two columns, or one wide column when a label would not fit a dialog's own button. */
    static Screen picks(String title, List<Line> body, List<Button> buttons, Button exit) {
        boolean fit = buttons.stream().allMatch(button -> pixels(button.label()) <= DIALOG_BUTTON_WIDTH - 2 * BUTTON_MARGIN);
        return fit ? screen(title, body, buttons, Menu.DEFAULT_COLUMNS, exit) : screen(title, body, wide(buttons, LIST_WIDTH), 1, exit);
    }

    static List<Button> wide(List<Button> buttons, int pixels) { return buttons.stream().map(button -> button.wide(pixels)).toList(); }

    static Input dropdown(String key, String label, List<Option> options, String initial) {
        var shown = options.stream().limit(Menu.MAX_OPTIONS)
                .map(o -> new Option(LobbyWords.cut(o.id(), Menu.MAX_OPTION_ID), LobbyWords.cut(o.label(), Menu.MAX_INPUT_LABEL))).toList();
        return new Menu.Dropdown(key, label, shown, LobbyWords.cut(initial, Menu.MAX_OPTION_ID));
    }

    static Input nameBox(String label, String initial) { return new Menu.Text("name", label, LobbyWords.cut(initial, MAX_NAME), MAX_NAME); }

    /** A screen, with what does not fit left off its end. */
    static Screen screen(String title, List<Line> body, List<Input> inputs, List<Button> buttons, int columns, Button exit) {
        var shown = LobbyWords.cut(title, Menu.MAX_TITLE);
        return new Screen(shown.isEmpty() ? "MCB Arena" : shown, first(body, Menu.MAX_BODY), first(inputs, Menu.MAX_INPUTS),
                first(buttons, Menu.MAX_BUTTONS), columns, exit);
    }

    static Screen screen(String title, List<Line> body, List<Button> buttons, int columns, Button exit) {
        return screen(title, body, List.of(), buttons, columns, exit);
    }

    static <T> List<T> first(List<T> all, int limit) { return new ArrayList<>(all.subList(0, Math.min(limit, all.size()))); }
}
