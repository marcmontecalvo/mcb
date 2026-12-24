package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Tries a device that stands in the world, step by step, and tells from what its parts show whether it works. It only
 * watches: whoever runs it uses the switch when {@link #turn} names one, says so with {@link #used}, and calls {@link #tick}
 * once a game tick. The first step that goes wrong ends it.
 */
public final class Trial {
    /** How far from a part something it throws out is looked for. */
    private static final double THROWN = 4;
    private static final String NOT_LOADED = "not loaded";

    private final Device device;
    private final Function<String, Cell> at;
    private final WorldView world;
    private final DropView drops;
    private final List<Map<String, Object>> report = new ArrayList<>();
    private int step;
    /** What each expectation's part showed, tick by tick since the step began, and from which of them on the switch had been used. */
    private List<List<String>> seen;
    private int from;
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
        from = now.use() == null ? 0 : -1;
        switchWas = now.use() == null ? null : world.state(at.apply(now.use()));
    }

    /** The switch to use now; null while there is nothing to do but watch. */
    public Cell turn() {
        return over() || from >= 0 ? null : at.apply(device.trial().get(step).use());
    }

    /** The switch {@link #turn} names has been used. */
    public void used() {
        if (turn() != null) from = seen.getFirst().size();
    }

    /** That switch does not stand as it did when its turn came: it was used, whatever became of the click. */
    public boolean moved() {
        return turn() != null && switchWas != null && !switchWas.equals(world.state(turn()));
    }

    public void tick() {
        if (over()) return;
        Device.Step now = device.trial().get(step);
        for (int i = 0; i < seen.size(); i++) seen.get(i).add(value(now.expect().get(i)));
        if (from < 0 || seen.getFirst().size() - from < now.ticks()) return;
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
        Cell cell = at.apply(expect.part());
        if (expect.drops() != null) {
            return String.valueOf(drops.near(cell, THROWN).stream().filter(d -> d.item().equals(expect.drops())).mapToInt(Drop::count).sum());
        }
        String state = world.state(cell);
        if (state == null) return NOT_LOADED;
        BlockState block = BlockState.parse(state);
        return expect.shows() == null ? block.name() : String.valueOf(block.property(expect.shows()));
    }

    private void judge(Device.Step now, Device.Expect expect, List<String> values, List<String> saw, List<String> wrong) {
        String part = expect.part() + (expect.shows() == null ? "" : " " + expect.shows());
        if (values.contains(NOT_LOADED)) {
            tell(false, part + " was not loaded", null, saw, wrong);
            return;
        }
        if (expect.drops() != null) {
            int thrown = thrown(values);
            tell(expect.count().has(thrown), expect.part() + " got " + thrown + " of " + expect.drops(), expect.count(), saw, wrong);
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

    /** How many came, also when some of them were picked up or fell into one stack meanwhile. */
    private static int thrown(List<String> values) {
        int out = 0;
        for (int t = 1; t < values.size(); t++) out += Math.max(0, Integer.parseInt(values.get(t)) - Integer.parseInt(values.get(t - 1)));
        return out;
    }

    private static void tell(boolean right, String what, Object wanted, List<String> saw, List<String> wrong) {
        saw.add(what);
        if (!right) wrong.add(what + (wanted == null ? "" : ", not " + wanted));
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
