package com.vulpine.mcb.body;

import java.util.List;
import java.util.stream.Stream;

/**
 * When a companion dresses itself (pure). The Python host called `wear` whenever the gear it carried
 * changed; the body does it now. Gear carried in the main inventory is a reason to dress, but only
 * once per set of gear: the signature of every gear row (carried or worn) is remembered, so a piece
 * the dresser left in the pack on purpose (a worse helmet) is not retried every poll.
 */
final class GearWatch {
    /** One inventory row: a main slot index ("0".."35") or a worn slot name ("head"), and its item id. */
    record Row(String slot, String item) {}

    private static final List<String> ARMOR = List.of("_helmet", "_chestplate", "_leggings", "_boots");

    /** The slot of the row that says which dimension the body is in: it dresses for the Nether, and again when it is out. */
    static final String DIMENSION = "dimension";

    private String dressedFor;

    static boolean gear(String item) {
        return item.equals("minecraft:shield") || ARMOR.stream().anyMatch(item::endsWith);
    }

    private static String signature(List<Row> carried, List<Row> worn) {
        return Stream.concat(carried.stream(), worn.stream()).filter(r -> gear(r.item()) || r.slot().equals(DIMENSION))
                .map(r -> r.slot() + "=" + r.item()).sorted().reduce("", (a, b) -> a + b + ";");
    }

    private static boolean anyCarried(List<Row> carried) {
        return carried.stream().anyMatch(r -> gear(r.item()));
    }

    /** Gear is waiting to be put on: carried and not already dressed for. Consumes nothing. */
    boolean waiting(List<Row> carried, List<Row> worn) {
        return anyCarried(carried) && !signature(carried, worn).equals(dressedFor);
    }

    /** Like waiting, and the signature is now dressed for. */
    boolean due(List<Row> carried, List<Row> worn) {
        if (!waiting(carried, worn)) return false;
        dressedFor = signature(carried, worn);
        return true;
    }

    /** The wear was refused (the body was busy): the same gear is due again. */
    void refused() { dressedFor = null; }

    /** A new body: nothing is dressed for. */
    void reset() { dressedFor = null; }
}
