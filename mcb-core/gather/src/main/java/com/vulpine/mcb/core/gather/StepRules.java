package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.ItemFacts;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** What a plan step is, makes, uses up and needs in hand before it can start. */
final class StepRules {
    private StepRules() {}

    /** The same work under the same name in every plan: what backs off, is searched for or waits. */
    static String key(GatherStep step) {
        return switch (step) {
            case GatherStep.Gather s -> "mine:" + String.join(",", new TreeSet<>(s.sources()));
            case GatherStep.Hunt s -> "hunt:" + s.entityType();
            case GatherStep.Shear s -> "shear:" + s.entityType();
            case GatherStep.Craft s -> "craft:" + s.recipeId();
            case GatherStep.Smelt s -> "smelt:" + s.recipeId();
            case GatherStep.Transform s -> "transform:" + s.transformId();
            case GatherStep.PlaceStation s -> "station:" + s.kind();
            case GatherStep.Equip s -> "equip:" + s.item();
        };
    }

    static List<String> outputs(GatherStep step) {
        return switch (step) {
            case GatherStep.Gather s -> s.outputs();
            case GatherStep.Hunt s -> List.of(s.item());
            case GatherStep.Shear s -> List.of(s.item());
            case GatherStep.Craft s -> List.of(s.result());
            case GatherStep.Smelt s -> List.of(s.result());
            case GatherStep.Transform s -> List.of(s.output());
            case GatherStep.PlaceStation s -> List.of();
            case GatherStep.Equip s -> List.of();
        };
    }

    /** Every item the step needs held. */
    static Set<String> inputs(GatherStep step, GamePack pack) {
        return switch (step) {
            case GatherStep.Craft s -> pack.recipes().get(s.recipeId()).inputItems();
            case GatherStep.Smelt s -> Set.of(s.ingredient(), s.fuel());
            case GatherStep.Transform s -> Set.of(s.input());
            case GatherStep.PlaceStation s -> Set.of("minecraft:" + s.kind());
            case GatherStep.Equip s -> Set.of(s.item());
            default -> Set.of();
        };
    }

    /** Whether the body holds what the step starts from; an earlier step of the plan provides what it does not. */
    static boolean canStart(GatherStep step, Inventory held, GamePack pack, ToolPolicy tools, String equip) {
        return switch (step) {
            case GatherStep.Gather s -> s.sources().stream()
                .anyMatch(b -> tools.breaking(b, s.minTier(), held, s.hold().barred()).able());
            case GatherStep.Craft s -> pack.recipes().get(s.recipeId()).consume(held.counts(), s.times()) != null;
            case GatherStep.Smelt s -> held.has(s.ingredient(), 1) && held.has(s.fuel(), 1);
            case GatherStep.Transform s -> held.has(s.input(), 1) && tools.lowest(s.toolKind(), 0, held) != null;
            case GatherStep.PlaceStation s -> held.has("minecraft:" + s.kind(), 1);
            case GatherStep.Shear s -> held.has(equip == null ? "minecraft:shears" : equip, 1);
            default -> true;
        };
    }

    /** Whether anything of what the step brings in from the world would fit. */
    static boolean room(GatherStep step, Inventory held, ItemFacts facts) {
        return switch (step) {
            case GatherStep.Gather s -> room(s.outputs(), held, facts);
            case GatherStep.Hunt s -> room(List.of(s.item()), held, facts);
            case GatherStep.Shear s -> room(List.of(s.item()), held, facts);
            case GatherStep.Transform s -> room(List.of(s.output()), held, facts);
            default -> true;
        };
    }

    static boolean room(Collection<String> items, Inventory held, ItemFacts facts) {
        return held.freeSlots() > 0 || items.stream().anyMatch(i -> held.count(i) % facts.stackSize(i) != 0);
    }

    static Set<String> outputs(Collection<GatherStep> steps) {
        var items = new LinkedHashSet<String>();
        steps.forEach(step -> items.addAll(outputs(step)));
        return items;
    }

    /** The step's work cut down to {@code items} items. */
    static GatherStep.Gather part(GatherStep.Gather s, int items) {
        if (items >= s.itemCount()) return s;
        int count = Math.max(1, Math.ceilDiv(s.count() * items, s.itemCount()));
        return new GatherStep.Gather(s.block(), count, s.toolKind(), s.minTier(), s.item(), items, s.margin(), s.expected(),
            s.alternatives(), s.hold());
    }
}
