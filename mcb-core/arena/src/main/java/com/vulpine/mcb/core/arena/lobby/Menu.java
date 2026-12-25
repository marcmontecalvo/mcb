package com.vulpine.mcb.core.arena.lobby;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A player's game menu: its screens by id and the one it opens on (docs/LOBBY_MENU.md). Data only: {@link MenuScreens}
 * decides the words, the mod draws each screen as a dialog and pages between them.
 */
public record Menu(String home, Map<String, Screen> screens) {
    /** The limits a menu keeps to: what fits a dialog on a stock client without scrolling far. */
    public static final int MAX_SCREENS = 128, MAX_TITLE = 64, MAX_BODY = 12, MAX_LINE = 200, MAX_INPUTS = 8, MAX_BUTTONS = 72,
            MAX_INPUT_LABEL = 64, MAX_OPTIONS = 32, MAX_OPTION_ID = 48, MAX_LABEL = 40, MAX_TIP = 200, MAX_PAYLOAD_TEXT = 64,
            DEFAULT_COLUMNS = 2;
    /** The colour of text that names none. */
    public static final String PLAIN = "white";

    public Menu {
        screens = Collections.unmodifiableMap(new LinkedHashMap<>(screens));
    }

    /** {@code screen} when this menu has it, else the home. */
    public String target(String screen) { return screen != null && screens.containsKey(screen) ? screen : home; }

    /** One line of text: a sign line, a board line, a body line or a notice (notices are never bold). */
    public record Line(String text, String color, boolean bold) {
        public Line {
            if (color == null) color = PLAIN;
        }
    }

    public record Option(String id, String label) {}

    /** A dialog input: its key in the submit payload and its label. */
    public sealed interface Input permits Dropdown, Toggle, Text, Slider {
        String key();
        String label();
    }

    public record Dropdown(String key, String label, List<Option> options, String initial) implements Input {
        public Dropdown {
            options = List.copyOf(options);
        }

        public boolean has(String id) {
            for (var option : options) if (option.id().equals(id)) return true;
            return false;
        }
    }

    public record Toggle(String key, String label, boolean initial) implements Input {}

    public record Text(String key, String label, String initial, int maxLength) implements Input {}

    public record Slider(String key, String label, int min, int max, int step, int initial) implements Input {
        /** The nearest value on the slider's steps, inside its range. */
        public int snap(double value) {
            long steps = Math.round((value - min) / step);
            long top = (long) (max - min) / step;
            return (int) (min + Math.max(0, Math.min(top, steps)) * step);
        }
    }

    /** What a button does: show a screen, dispatch an action, dispatch one with the inputs' values, or close the menu. */
    public enum Kind { GO, ACTION, SUBMIT, CLOSE }

    /**
     * A button: its label, tooltip (null for none), colour, width (0: the dialog default) and what it does. {@code target}
     * is the screen a GO button shows; {@code payload} is what an ACTION or SUBMIT button dispatches (empty otherwise).
     */
    public record Button(String label, String tooltip, String color, int width, Kind kind, String target, Map<String, Object> payload) {
        public Button {
            if (color == null) color = PLAIN;
            payload = Collections.unmodifiableMap(new LinkedHashMap<>(payload));
        }

        Button wide(int pixels) { return new Button(label, tooltip, color, pixels, kind, target, payload); }
    }

    /** The exit of a screen that names none. */
    public static final Button DEFAULT_EXIT = new Button("Close", null, PLAIN, 0, Kind.CLOSE, null, Map.of());

    public record Screen(String title, List<Line> body, List<Input> inputs, List<Button> buttons, int columns, Button exit) {
        public Screen {
            body = List.copyOf(body);
            inputs = List.copyOf(inputs);
            buttons = List.copyOf(buttons);
        }
    }
}
