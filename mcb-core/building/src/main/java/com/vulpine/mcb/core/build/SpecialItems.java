package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.CellData;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The items of a template that carry data of their own (a name, an enchantment, a banner's pattern, a pot's sherds). No
 * recipe and no gather brings one: the owner supplies them, or adds them later. They are told when the job starts, used
 * where the crew has them, and what is missing at the end is listed with its cells; it never fails the build.
 */
final class SpecialItems {
    /** An exact item still missing in a cell. */
    record Missing(Cell cell, String item, int count) {}

    private final BuildBoard board;
    private final Map<Cell, CellData> cells = new TreeMap<>();
    private final Map<String, Integer> wanted;
    private List<Missing> missing = List.of();
    private long version = -1;

    SpecialItems(BuildBoard board) {
        this.board = board;
        Template template = board.template();
        Map<String, Integer> all = new TreeMap<>();
        template.data().forEach((c, d) -> {
            Map<String, Integer> here = new TreeMap<>();
            if (d.item() != null) here.merge(d.item(), 1, Integer::sum);
            for (SlotItem s : d.slots()) here.merge(s.key(), s.count(), Integer::sum);
            for (Fixture f : d.fixtures()) f.cost(null).forEach((item, n) -> here.merge(item, n, Integer::sum));
            Map<String, Integer> exact = ItemKey.exactOnly(here);
            if (exact.isEmpty()) return;
            cells.put(c, d);
            exact.forEach((item, n) -> all.merge(item, n, Integer::sum));
        });
        wanted = new LinkedHashMap<>(all);
    }

    /** Every such item of the template and how many of it. */
    Map<String, Integer> wanted() {
        return wanted;
    }

    /** What is not in its place now, by cell. */
    List<Missing> missing() {
        if (cells.isEmpty() || version == board.version()) return missing;
        List<Missing> out = new ArrayList<>();
        cells.forEach((c, d) -> {
            Map<String, Integer> here = new TreeMap<>();
            if (d.item() != null && board.verdict(c) != Verdict.OK) here.merge(d.item(), 1, Integer::sum);
            for (SlotItem s : board.contents().left(c)) here.merge(s.key(), s.count(), Integer::sum);
            for (Fixture f : d.fixtures()) {
                Fixture now = board.contents().now(f);
                if (!f.in(now)) f.cost(now).forEach((item, n) -> here.merge(item, n, Integer::sum));
            }
            ItemKey.exactOnly(here).forEach((item, n) -> out.add(new Missing(c, item, n)));
        });
        version = board.version();
        missing = List.copyOf(out);
        return missing;
    }
}
