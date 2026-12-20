package com.vulpine.mcb.core.arena.kit;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a validated library kit into the give list a body takes: every entry split into inventory stacks (a potion
 * stacks to one, arrows to 64), enchantments and potion kept.
 */
public final class KitCompiler {
    private KitCompiler() {}

    public static List<GiveEntry> compile(List<GiveEntry> items) {
        var out = new ArrayList<GiveEntry>();
        for (var entry : items) {
            var item = Catalog.item(entry.item());
            if (item == null) throw new IllegalArgumentException("not a catalog item: " + entry.item());
            for (int left = entry.count(); left > 0; left -= item.maxStack()) {
                out.add(new GiveEntry(entry.item(), Math.min(left, item.maxStack()), entry.enchantments(), entry.potion()));
            }
        }
        return List.copyOf(out);
    }
}
