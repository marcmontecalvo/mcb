package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.order.TendCell.Status;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.TemplateCells;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Which blocks are stacked, lit or grown now ({@link Tend}). They have their turn with the details, once the structure
 * stands. Fires and portals come last of all: fire spreads, and a portal takes away whoever walks into it.
 */
final class TendRules {
    /**
     * @param tends  the cells that wait for something to be used on them, from the bottom up
     * @param bill   what they still use up, and one of each tool that any cell not finished takes
     */
    record Tends(List<TendCell> tends, Map<String, Integer> bill) {
        boolean ready() {
            return tends.stream().anyMatch(t -> t.status() == Status.READY);
        }
    }

    private final BuildBoard board;
    private final CellFacts facts;
    /** The template indices whose block takes a tool, and which. */
    private final int[] tooled;
    private final Map<String, String> tools = new LinkedHashMap<>();

    TendRules(BuildBoard board, CellFacts facts) {
        this.board = board;
        this.facts = facts;
        TemplateCells cells = board.template().cells();
        boolean[] takesTool = new boolean[cells.kinds().size()];
        for (int k = 0; k < takesTool.length; k++) {
            String state = cells.kinds().get(k), tool = BlockState.isAir(state) ? null : Tend.tool(state);
            if (tool == null) continue;
            tools.put(state, tool);
            takesTool[k] = true;
        }
        tooled = IntStream.range(0, board.size()).filter(i -> takesTool[cells.kind(i)]).toArray();
    }

    /** @param barren cells that bone meal does nothing for */
    Tends plan(Stock stock, Set<Cell> deferred, Set<Cell> givenUp, Set<Cell> barren, boolean structure) {
        Map<String, Integer> bill = new LinkedHashMap<>();
        for (int i : tooled) {
            if (board.verdictAt(i) == Verdict.OK || givenUp.contains(board.cell(i))) continue;
            String tool = tools.get(board.target(i));
            bill.put(tool.startsWith("#") ? orWooden(stock, tool.substring(1)) : tool, 1);
        }
        List<TendCell> tends = new ArrayList<>();
        BitSet bits = board.indices(Verdict.TEND);
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
            Cell c = board.cell(i);
            String target = board.target(i), seen = board.world().state(c);
            if (seen == null) continue; // unloaded since the board's last report
            Tend.Next next = Tend.next(target, seen, false);
            if (next == null || next.act() != Tend.Act.USE) continue; // changed since then
            String item = next.what().startsWith("#") ? stock.tool(next.what().substring(1)) : stock.count(next.what()) > 0 ? next.what() : null;
            Map<String, Integer> left = Tend.left(target, seen);
            boolean aside = deferred.contains(c) || givenUp.contains(c);
            if (!aside) left.forEach((what, n) -> bill.merge(what, n, Integer::sum));
            Status status = aside ? Status.DEFERRED : barren.contains(c) ? Status.BARREN
                : structure || Tend.struck(States.parse(target)) ? Status.WAITS : item == null ? Status.SHORT : Status.READY;
            tends.add(new TendCell(c, seen, item, left, facts.zone(i), status));
        }
        tends.sort(Comparator.comparingInt(t -> t.cell().y()));
        return new Tends(List.copyOf(tends), bill);
    }

    /** The same with the fires and portals that can be lit, now that nothing else is to do. */
    Tends lit(Tends before) {
        List<TendCell> out = new ArrayList<>();
        for (TendCell t : before.tends()) {
            String target = board.target(board.index(t.cell()));
            boolean waits = t.status() == Status.WAITS && Tend.struck(States.parse(target));
            out.add(!waits ? t : new TendCell(t.cell(), t.seen(), t.item(), t.left(), t.zone(), light(t, target)));
        }
        return new Tends(List.copyOf(out), before.bill());
    }

    private Status light(TendCell t, String target) {
        Cell c = t.cell();
        if (Tend.FIRES.contains(States.parse(target).name())) {
            String below = board.world().state(c.offset(0, -1, 0));
            if (below == null || !Tend.burns(target, below)) return Status.NO_SUPPORT;
        } else {
            Optional<PortalFrame> frame = PortalFrame.of(c, this::planned);
            if (frame.isEmpty() || !frame.get().border().stream().allMatch(b -> PortalFrame.obsidian(board.world().state(b)))) return Status.NO_FRAME;
            if (!frame.get().inside().stream().allMatch(in -> BlockState.isAir(board.world().state(in)))) return Status.WAITS;
            if (!frame.get().strike().equals(c)) return Status.OPENS;
        }
        return t.item() == null ? Status.SHORT : Status.READY;
    }

    private String planned(Cell c) {
        int i = board.index(c);
        return i >= 0 ? board.target(i) : board.world().state(c);
    }

    private static String orWooden(Stock stock, String kind) {
        String held = stock.tool(kind);
        return held != null ? held : "minecraft:wooden_" + kind;
    }
}
