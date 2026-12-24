package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Tries a device that stands in the world, step by step, and tells from what its parts show whether it works. It only
 * watches: whoever runs it does what {@link #turn} asks, says so with {@link #done}, and calls {@link #tick} once a game tick. The first step that goes wrong ends it.
 */
public final class Trial {
    public enum Act {
        /** Use the switch there. */
        USE,
        /** Put the {@link Turn#slots} into it. */
        PUT,
        /** Open it and tell what is in it. */
        LOOK
    }

    /** What somebody has to do now. */
    public record Turn(Act act, Cell cell, List<SlotItem> slots) {}

    /** How far from a part something it throws out is looked for. */
    private static final double THROWN = 4;
    private static final String NOT_LOADED = "not loaded";

    private final Device device;
    private final Function<String, Cell> at;
    private final WorldView world;
    private final DropView drops;
    private final List<Map<String, Object>> report = new ArrayList<>();
    private final List<String> untried = new ArrayList<>();
    private int step;
    /** What each expectation's part showed, tick by tick since the step began, and from which of them on the switch had been used. */
    private List<List<String>> seen;
    private int from;
    /** When what a slow step waits for was seen, counted as {@code from} is; -1 before. */
    private int happened;
    /** What was in the parts that were looked into at the end of the step. */
    private Map<String, Map<String, Integer>> found;
    /** The stacks lying about that were seen, and how many items they were by the part they were seen at. */
    private final Set<String> known = new HashSet<>();
    private final Map<String, Integer> thrown = new HashMap<>();
    private String switchWas;
    private String why = "";

    public Trial(Device device, Function<String, Cell> at, WorldView world, DropView drops) {
        this.device = device;
        this.at = at;
        this.world = world;
        this.drops = drops;
        begin();
    }

    private void begin() {
        if (over()) return;
        Device.Step now = device.trial().get(step);
        seen = new ArrayList<>();
        // as things are before the switch is used: the change it makes at once counts too
        for (Device.Expect expect : now.expect()) seen.add(new ArrayList<>(List.of(value(expect))));
        happened = -1;
        from = now.use() == null && now.put() == null ? 0 : -1;
        found = new LinkedHashMap<>();
        switchWas = now.use() == null ? null : world.state(at.apply(now.use()));
    }

    /** What to do now; null while there is nothing to do but watch. */
    public Turn turn() {
        if (over()) return null;
        Device.Step now = device.trial().get(step);
        if (from < 0) {
            return now.use() != null ? new Turn(Act.USE, at.apply(now.use()), List.of()) : new Turn(Act.PUT, at.apply(now.put().part()), now.put().slots());
        }
        String next = watched(now) ? unseen(now) : null;
        return next == null ? null : new Turn(Act.LOOK, at.apply(next), List.of());
    }

    private boolean watched(Device.Step now) {
        int past = seen.getFirst().size() - from;
        if (!now.slow() || past >= now.ticks()) return past >= now.ticks();
        if (happened < 0 && seenFromOutside(now)) happened = past;
        return happened >= 0 && past >= happened + now.settle();
    }

    private boolean seenFromOutside(Device.Step now) {
        List<String> wrong = new ArrayList<>();
        for (int i = 0; i < seen.size(); i++) if (!now.expect().get(i).inside()) judge(now, now.expect().get(i), seen.get(i), new ArrayList<>(), wrong);
        return wrong.isEmpty();
    }

    /** The next part to look into; null when that is done. */
    private String unseen(Device.Step now) {
        for (Device.Expect expect : now.expect()) if (expect.inside() && !found.containsKey(expect.part())) return expect.part();
        return null;
    }

    /** What {@link #turn} asks has been done; {@code inside} is what a {@link Act#LOOK} found, by item. */
    public void done(Map<String, Integer> inside) {
        Turn turn = turn();
        if (turn == null) return;
        if (turn.act() == Act.LOOK) found.put(unseen(device.trial().get(step)), new TreeMap<>(inside));
        else from = seen.getFirst().size();
    }

    /** That switch does not stand as it did when its turn came: it was used, whatever became of the click. */
    public boolean moved() {
        return switchWas != null && from < 0 && !over() && !switchWas.equals(world.state(turn().cell()));
    }

    public void tick() {
        if (over()) return;
        Device.Step now = device.trial().get(step);
        for (int i = 0; i < seen.size(); i++) seen.get(i).add(value(now.expect().get(i)));
        if (from < 0 || !watched(now) || unseen(now) != null) return;
        List<String> saw = new ArrayList<>(), wrong = new ArrayList<>();
        for (int i = 0; i < seen.size(); i++) judge(now, now.expect().get(i), seen.get(i), saw, wrong);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("step", now.say());
        row.put("works", wrong.isEmpty());
        row.put("saw", String.join("; ", saw));
        report.add(row);
        if (!wrong.isEmpty()) why = now.say() + ": " + String.join("; ", wrong);
        step++;
        begin();
    }

    private String value(Device.Expect expect) {
        if (expect.inside()) return ""; // nobody sees into it from outside
        Cell cell = at.apply(expect.part());
        if (expect.drops() != null) {
            // each stack counts once, when it is first seen: it may roll out of sight and back, be picked up, or take in another
            for (Drop d : drops.near(cell, THROWN)) if (d.item().equals(expect.drops()) && known.add(d.uuid())) thrown.merge(expect.part(), d.count(), Integer::sum);
            return String.valueOf(thrown.getOrDefault(expect.part(), 0));
        }
        String state = world.state(cell);
        if (state == null) return NOT_LOADED;
        BlockState block = BlockState.parse(state);
        return expect.shows() == null ? block.name() : String.valueOf(block.property(expect.shows()));
    }

    private void judge(Device.Step now, Device.Expect expect, List<String> values, List<String> saw, List<String> wrong) {
        String part = expect.part() + (expect.shows() == null ? "" : " " + expect.shows());
        if (expect.inside()) {
            Map<String, Integer> is = found.get(expect.part());
            if (expect.least() != null) {
                boolean enough = expect.least().entrySet().stream().allMatch(e -> is.getOrDefault(e.getKey(), 0) >= e.getValue());
                tell(enough, expect.part() + " holds " + is, "at least " + expect.least(), saw, wrong);
                return;
            }
            tell(is.equals(expect.holds()), expect.part() + " holds " + is, expect.holds(), saw, wrong);
            return;
        }
        if (values.contains(NOT_LOADED)) {
            tell(false, part + " was not loaded", null, saw, wrong);
            return;
        }
        if (expect.drops() != null) {
            int came = Integer.parseInt(values.getLast()) - Integer.parseInt(values.getFirst());
            tell(expect.count().has(came), expect.part() + " got " + came + " of " + expect.drops(), expect.count(), saw, wrong);
            return;
        }
        if (expect.stays() != null) {
            int bad = -1;
            for (int t = from + now.settle(); t < values.size() && bad < 0; t++) if (!values.get(t).equals(expect.stays())) bad = t - from;
            tell(bad < 0, bad < 0 ? part + " stayed " + expect.stays() : part + " was " + values.get(from + bad) + " after " + bad + " ticks", expect.stays(), saw, wrong);
        }
        if (expect.ends() != null) tell(values.getLast().equals(expect.ends()), part + " ended " + values.getLast(), expect.ends(), saw, wrong);
        if (expect.turns() != null) turns(expect, part, values, saw, wrong);
    }

    private static void turns(Device.Expect expect, String part, List<String> values, List<String> saw, List<String> wrong) {
        List<Integer> when = new ArrayList<>();
        for (int t = 1; t < values.size(); t++) if (!values.get(t).equals(values.get(t - 1))) when.add(t);
        int least = Integer.MAX_VALUE, most = 0;
        for (int i = 1; i < when.size(); i++) {
            least = Math.min(least, when.get(i) - when.get(i - 1));
            most = Math.max(most, when.get(i) - when.get(i - 1));
        }
        String beat = most == 0 ? "" : ", every " + new Device.Range(least, most) + " ticks";
        boolean even = expect.every() == null || most == 0 || expect.every().has(least) && expect.every().has(most);
        tell(expect.turns().has(when.size()) && even, part + " turned " + when.size() + " times" + beat,
                expect.turns() + (expect.every() == null ? "" : ", every " + expect.every()), saw, wrong);
    }

    private static void tell(boolean right, String what, Object wanted, List<String> saw, List<String> wrong) {
        saw.add(what);
        if (!right) wrong.add(what + (wanted == null ? "" : ", not " + wanted));
    }

    /** What is left cannot be tried, for want of what it takes: the trial ends here, on what was seen so far. */
    public void leave() {
        while (step < device.trial().size()) untried.add(device.trial().get(step++).say());
    }

    /** The step it is at waits for something to grow. */
    public boolean slow() {
        return !over() && device.trial().get(step).slow();
    }

    /** The steps nobody could try. */
    public List<String> untried() {
        return List.copyOf(untried);
    }

    /** Nothing is left to try. */
    public boolean over() {
        return !why.isEmpty() || step >= device.trial().size();
    }

    /** It is over and every step went as it should. */
    public boolean works() {
        return over() && why.isEmpty();
    }

    /** What went wrong in which step; empty when nothing has. */
    public String why() {
        return why;
    }

    /** The step it is at, as the drawing says it; empty when it is over. */
    public String now() {
        return over() ? "" : device.trial().get(step).say();
    }

    /** The steps done, each with what was seen. */
    public List<Map<String, Object>> report() {
        return List.copyOf(report);
    }
}
