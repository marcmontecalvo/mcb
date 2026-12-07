package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.combat.UsePicker.Kind;
import com.vulpine.mcb.core.combat.UsePicker.Use;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Effects thrown on foes, remembered until they wear off (the body cannot see a mob's effects): the same foe is not
 * weakened twice. Every throw also marks its targets {@link #IN_FLIGHT} until the splash has landed, so no second
 * potion follows it at a foe the first may already have killed (live run 20261124T040230Z: two harming and a weakness
 * went at one vindicator in 0.2 s). Time is in ticks.
 */
public final class Marks {
    public static final String IN_FLIGHT = "in_flight";
    /** The marks key of the bot's own heal in flight. */
    public static final String SELF = "self";
    /** The mark of a teammate's heal, for {@link #SUPPORT_TICKS}. */
    public static final String SUPPORTED = "supported";
    /** A thrown effect is remembered on its targets at least this long (15 s). */
    public static final long MARK_MIN_TICKS = 300;
    /**
     * A splash lands within ~12 ticks at its reach; the wave mob's health and death reach the next look a little
     * after (1.5 s). Until then its targets are IN_FLIGHT.
     */
    public static final long FLIGHT_TICKS = 30;
    /** A teammate's health reaches the medic from that bot's next look (a squad looks every 3 s): 4 s to show. */
    public static final long SUPPORT_TICKS = 80;

    private final Map<String, Map<String, Long>> until = new HashMap<>();

    private void mark(String key, String mark, long end) {
        until.computeIfAbsent(key, k -> new HashMap<>()).put(mark, end);
    }

    public void record(Use use, long now) {
        if ("heal".equals(use.reason())) mark(SELF, IN_FLIGHT, now + FLIGHT_TICKS); // its health shows the heal later
        if (use.kind() != Kind.THROW) return;
        for (String uuid : use.targets()) {
            mark(uuid, IN_FLIGHT, now + FLIGHT_TICKS);
            if ("support".equals(use.reason())) mark(uuid, SUPPORTED, now + SUPPORT_TICKS);
        }
        if (use.effect() == null || use.duration() <= 1) return; // an instant effect leaves nothing to remember
        long end = now + Math.max(MARK_MIN_TICKS, Math.round(use.duration() * 0.5));
        for (String uuid : use.targets()) mark(uuid, use.effect(), end);
    }

    /** The marks still live at {@code now}, by uuid; the expired ones are forgotten. */
    public Map<String, Set<String>> active(long now) {
        Map<String, Set<String>> out = new HashMap<>();
        for (Iterator<Map.Entry<String, Map<String, Long>>> it = until.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Map<String, Long>> row = it.next();
            row.getValue().values().removeIf(end -> end <= now);
            if (row.getValue().isEmpty()) it.remove();
            else out.put(row.getKey(), new HashSet<>(row.getValue().keySet()));
        }
        return out;
    }
}
