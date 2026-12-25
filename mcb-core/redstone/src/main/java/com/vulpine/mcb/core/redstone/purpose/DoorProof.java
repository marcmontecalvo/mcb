package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.TreeSet;

/**
 * Uses the switches of what looks like a door and sees whether a way opens and shuts, all of it. Which way that is no drawing says: it is what
 * opens. When no lever alone does anything it may have a code, and with few levers all their settings are tried.
 */
final class DoorProof extends SwitchProof {
    /** Of more levers there are too many settings to try. */
    private static final int CODE = 5;
    /** A door that is used again may jam. */
    private static final int ROUNDS = 2;

    private final Box box;
    private final List<BitSet> frames = new ArrayList<>();
    private final List<Cell> dead = new ArrayList<>();
    private Doorway way;
    private BitSet before;
    private int at, round, working;
    private boolean anything;

    DoorProof(WorldView world, List<Cell> switches, Box box) {
        super(world, switches, cells(box));
        this.box = box;
    }

    private static List<Cell> cells(Box box) {
        List<Cell> out = new ArrayList<>();
        box.forEach(out::add);
        return out;
    }

    @Override
    protected void changed() {
        BitSet now = now();
        if (frames.isEmpty() || !frames.getLast().equals(now)) frames.add(now);
    }

    private BitSet now() {
        BitSet out = new BitSet();
        int i = 0;
        for (Cell c : box) {
            if (Drawing.open(world.state(c))) out.set(i);
            i++;
        }
        return out;
    }

    @Override
    protected void begin() {
        next();
    }

    private void next() {
        if (at == switches.size()) {
            sum();
            return;
        }
        before = now();
        frames.clear();
        use(switches.get(at), this::used);
    }

    /** One use of a switch is over. */
    private void used() {
        anything |= moved();
        Doorway seen = seen();
        Cell hand = switches.get(at);
        if (seen == null) {
            dead.add(hand);
            if (lever(hand)) use(hand, this::another);
            else another();
            return;
        }
        if (judge(seen)) return;
        BitSet after = now();
        if (seen.open(box, after) == seen.open(box, before)) again(); // it went back by itself
        else {
            use(hand, () -> {
                int back = way.open(box, now()), was = way.open(box, before);
                if (back != was) {
                    end(Verdict.FAILS, "used again, " + way + (was > back ? " does not open all the way: " + back + " of " + was + " are clear"
                        : " does not shut again: " + back + " of " + way.lanes().size() + " stay open"));
                } else again();
            });
        }
    }

    /** The way that was open and shut at two moments since the use: compared with how it was before, at the moment most of it had changed. */
    private Doorway seen() {
        Doorway best = null;
        for (BitSet frame : frames) {
            Doorway one = Doorway.between(box, before, frame);
            if (one != null && (best == null || one.lanes().size() >= best.lanes().size())) best = one;
        }
        return best;
    }

    /** True when that is the end of it. */
    private boolean judge(Doorway seen) {
        if (!seen.whole()) {
            int all = seen.wide() * seen.high();
            end(Verdict.FAILS, seen + " does not shut all the way: " + (seen.gaps().isEmpty() ? all - seen.lanes().size() + " of " + all + " stay open"
                : seen.gaps().size() + " beside it stay open"));
            return true;
        }
        if (way != null && !way.same(seen)) {
            if (way.axis() == seen.axis() && way.from() <= seen.to() && seen.from() <= way.to() && way.lanes().stream().anyMatch(seen.lanes()::contains)) {
                end(Verdict.FAILS, "one time it opens " + way + ", another time " + seen);
                return true;
            }
        } else way = seen;
        return false;
    }

    private void again() {
        if (++round < ROUNDS) {
            next();
            return;
        }
        round = 0;
        working++;
        another();
    }

    private void another() {
        at++;
        next();
    }

    private void sum() {
        if (way != null) {
            String who = switches.size() == 1 ? "its switch opens and shuts " : dead.isEmpty() ? "each of its " + switches.size() + " switches opens and shuts "
                : working + " of its " + switches.size() + " switches open and shut ";
            end(Verdict.WORKS, who + way + (dead.isEmpty() ? "" : "; nothing opens with the one at " + String.join(" and ", dead.stream().map(Cell::text).toList())));
            return;
        }
        boolean levers = switches.stream().allMatch(this::lever);
        if (levers && switches.size() > 1 && switches.size() <= CODE) {
            before = now();
            code(1);
        } else nothing();
    }

    private void nothing() {
        if (anything) end(Verdict.UNSURE, "something moves when its switches are used, but no way opens or shuts: it may be something else than a door");
        else end(Verdict.FAILS, "nothing moves when its switches are used");
    }

    /** The settings come one after the other so that each differs from the last by one lever. */
    private void code(int step) {
        if (step == 1 << switches.size()) {
            use(switches.getLast(), this::nothing); // the last setting has only that one on
            return;
        }
        frames.clear();
        use(switches.get(Integer.numberOfTrailingZeros(step)), () -> {
            anything |= moved();
            Doorway seen = seen();
            if (seen == null) {
                code(step + 1);
                return;
            }
            if (judge(seen)) return;
            int on = step ^ step >> 1;
            TreeSet<Integer> set = new TreeSet<>();
            for (int i = 0; i < switches.size(); i++) if ((on >> i & 1) != 0) set.add(i);
            putBack(new ArrayList<>(set), set.stream().map(i -> switches.get(i).text()).toList());
        });
    }

    private void putBack(List<Integer> on, List<String> code) {
        if (!on.isEmpty()) {
            use(switches.get(on.removeFirst()), () -> putBack(on, code));
            return;
        }
        if (way.open(box, now()) != way.open(box, before)) end(Verdict.FAILS, way + " stays as it is when the levers are put back");
        else end(Verdict.WORKS, way + " has a code: it changes when the levers at " + String.join(" and ", code) + " are used and the other " + (switches.size() - code.size()) + " are not");
    }
}
