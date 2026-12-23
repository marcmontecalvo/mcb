package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.BuildTask.Writing;
import com.vulpine.mcb.core.build.Contents;
import com.vulpine.mcb.core.build.order.FillCell.Status;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which containers of the template are to be filled now and with what, and which signs written. A chest, a barrel or a
 * sign has its turn as soon as the structure stands, with the details. A hopper, and what stands over one, is filled
 * when nothing else can be done: until its redstone holds it, what goes in runs straight through (a storage hall's item filters).
 * Frames, paintings, stands and carts come last of all: they are in the way of whoever still works there.
 */
final class FillRules {
    /** The most slots one task fills: a chest of 27 kinds is brought in loads a body can carry beside its blocks. */
    static final int LOAD = 9;

    /**
     * @param fills the containers that stand and lack something, hoppers first, then from the bottom up
     * @param bill  what all containers still take, those not placed yet too
     * @param held  of the bill, what goes into containers that are given up for now
     */
    record Fills(List<FillCell> fills, Map<String, Integer> bill, Map<String, Integer> held) {
        static final Fills NOTHING = new Fills(List.of(), Map.of(), Map.of());
    }

    private FillRules() {}

    /**
     * @param structure structure is still to go up
     * @param busy      something else can still be placed, used, broken or poured
     */
    static Fills plan(BuildBoard board, CellFacts facts, Stock stock, Set<Cell> deferred, Set<Cell> givenUp,
                      boolean structure, boolean busy) {
        Contents contents = board.contents();
        List<Fixture> lacking = contents.lacking();
        if (contents.open().isEmpty() && lacking.isEmpty()) return Fills.NOTHING;
        List<FillCell> fills = new ArrayList<>();
        Map<String, Integer> bill = new LinkedHashMap<>(), held = new LinkedHashMap<>();
        for (Cell c : contents.open()) {
            SignText sign = contents.sign(c);
            boolean known = contents.known(c), aside = deferred.contains(c) || givenUp.contains(c);
            // what stands there already may be full, or say it all: nothing is fetched for it before somebody has looked
            boolean stands = board.verdict(c) == Verdict.OK;
            if (known || !stands) contents.cost(c).forEach((item, n) -> (aside ? held : bill).merge(item, n, Integer::sum));
            if (!stands) continue;
            List<SlotItem> load = known ? load(contents.left(c), stock) : List.of();
            Writing writing = sign == null ? null : writing(sign, known ? contents.says(c) : null);
            Map<String, Integer> cost = !known ? Map.of() : sign == null ? SlotItem.cost(load) : sign.cost(writing.front(), contents.says(c));
            boolean none = known && (sign == null ? load.isEmpty()
                : cost.entrySet().stream().anyMatch(e -> stock.count(e.getKey()) < e.getValue()));
            Status status = aside ? Status.DEFERRED
                : structure || busy && runsOut(board, c) ? Status.WAITS
                : none ? Status.SHORT : Status.READY;
            fills.add(new FillCell(c, load, writing, cost, facts.zone(board.index(c)), status));
        }
        boolean filling = fills.stream().anyMatch(f -> f.status() == Status.READY);
        Set<Cell> taken = new HashSet<>();
        for (FillCell f : fills) taken.add(f.cell());
        for (Fixture want : lacking) {
            Cell c = want.cell();
            boolean seen = contents.seen(want), aside = deferred.contains(c) || givenUp.contains(c);
            boolean stands = board.verdict(c) == Verdict.OK && holds(board, want.support());
            Fixture now = contents.now(want);
            boolean look = contents.closed(want);
            if ((seen || !stands) && !look) want.cost(now).forEach((item, n) -> (aside ? held : bill).merge(item, n, Integer::sum));
            if (!stands || !taken.add(c)) continue; // one thing at a time in a cell
            Fixture next = look ? want.bare() : seen ? want.affordable(now, stock::count, LOAD) : null;
            Status status = aside ? Status.DEFERRED : structure || busy || filling || !seen ? Status.WAITS
                : next == null || !look && next.in(now) ? Status.SHORT : Status.READY;
            fills.add(new FillCell(c, List.of(), null, next, next == null ? Map.of() : next.cost(now), facts.zone(board.index(c)), status));
        }
        fills.sort(Comparator.comparing((FillCell f) -> !hopper(board, f.cell())).thenComparingInt(f -> f.cell().y()));
        return new Fills(fills, bill, held);
    }

    /** The block it hangs or stands on is there: the template's own, or any that was there before. */
    private static boolean holds(BuildBoard board, Cell support) {
        if (board.index(support) >= 0) return board.verdict(support) == Verdict.OK;
        String state = board.world().state(support);
        return state != null && !BlockState.isAir(state);
    }

    /** The next side of a sign that says {@code now}; a look when nobody knows what it says (null). */
    private static Writing writing(SignText wanted, SignText now) {
        return now == null ? new Writing(true, null) : new Writing(wanted.nextIsFront(now), wanted);
    }

    /** The first slots the stock can fill, all of them together. */
    private static List<SlotItem> load(List<SlotItem> left, Stock stock) {
        List<SlotItem> out = new ArrayList<>();
        Map<String, Integer> taken = new LinkedHashMap<>();
        for (SlotItem s : left) {
            if (out.size() == LOAD) break;
            int with = taken.getOrDefault(s.key(), 0) + s.count();
            if (stock.count(s.key()) < with) continue;
            taken.put(s.key(), with);
            out.add(s);
        }
        return out;
    }

    private static boolean runsOut(BuildBoard board, Cell c) {
        return hopper(board, c) || hopper(board, c.offset(0, -1, 0));
    }

    private static boolean hopper(BuildBoard board, Cell c) {
        int i = board.index(c);
        return i >= 0 && States.parse(board.target(i)).name().equals("minecraft:hopper");
    }
}
