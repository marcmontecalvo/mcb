package com.vulpine.mcb.core.arena.series;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Waits until everyone of a match is on the server and every person among them is alive and has said they are ready since
 * the wait began. Who leaves must be ready again; a bot only has to be there.
 */
final class ReadyCheck {
    private final Field field;
    private final List<String> names;
    private final String which;
    private final Consumer<String> echo;
    private final Set<String> greeted = new HashSet<>();
    private final Set<String> ready = new HashSet<>();
    private final Set<String> heard = new HashSet<>();
    private final List<String> absent = new ArrayList<>();
    private final List<String> dead = new ArrayList<>();
    private final List<String> unready = new ArrayList<>();
    private String last;

    ReadyCheck(Field field, List<String> names, String which, Consumer<String> echo) {
        this.field = field;
        this.names = names;
        this.which = which;
        this.echo = echo;
    }

    private static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    void heard(String player) { heard.add(key(player)); }

    /** One look at who is there; true when the match can start (and everyone was told so). */
    boolean look() {
        absent.clear();
        dead.clear();
        unready.clear();
        var here = new ArrayList<String>();
        var fresh = new ArrayList<String>();
        for (var name : names) {
            var person = field.person(name);
            if (person == null) absent.add(name);
            if (person == null || person.fake()) {
                greeted.remove(key(name));
                ready.remove(key(name));
                continue;
            }
            here.add(person.name());
            if (greeted.add(key(name))) {
                field.say(person.name(), which + " is waiting for you: type /mcb ready (or ready in chat) when you are set.");
            }
            if (heard.contains(key(name)) && ready.add(key(name))) fresh.add(person.name());
            if (!person.alive()) dead.add(name);
            else if (!ready.contains(key(name))) unready.add(name);
        }
        heard.clear();
        if (absent.isEmpty() && dead.isEmpty() && unready.isEmpty()) {
            for (var name : here) field.say(name, "Everyone is ready: the match starts.");
            return true;
        }
        var awaited = new ArrayList<>(absent);
        awaited.addAll(dead);
        awaited.addAll(unready);
        for (var name : fresh) field.say(name, "Ready. Waiting for " + String.join(", ", awaited) + ".");
        var line = waiting();
        if (!line.equals(last)) echo.accept(line);
        last = line;
        return false;
    }

    private String waiting() {
        if (!absent.isEmpty()) return "Waiting for " + String.join(", ", absent) + " to join the server.";
        if (!dead.isEmpty()) return "Waiting for " + String.join(", ", dead) + " to respawn.";
        return "Waiting for " + String.join(", ", unready) + " to type /mcb ready.";
    }

    /** Who the last look still waited for, and for what. */
    String missing() {
        var out = new ArrayList<String>();
        absent.forEach(n -> out.add(n + " has not joined"));
        dead.forEach(n -> out.add(n + " has not respawned"));
        unready.forEach(n -> out.add(n + " has not typed /mcb ready"));
        return String.join("; ", out);
    }
}
