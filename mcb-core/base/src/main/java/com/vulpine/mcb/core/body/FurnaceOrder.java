package com.vulpine.mcb.core.body;

/**
 * One visit's work at a furnace, smoker or blast furnace. Smelting itself needs nobody there: load and fuel,
 * do other work, come back and take. The settled action's {@link Action#furnace()} is what it holds after.
 *
 * @param item what to move in; null for TAKE and PEEK
 * @param count how many to move in, at most one stack; 0 for TAKE and PEEK
 */
public record FurnaceOrder(Kind kind, String item, int count) {
    public enum Kind {
        /** Look, move nothing. */
        PEEK,
        /** Put items to smelt into the input slot. */
        LOAD,
        /** Put fuel into the fuel slot. */
        FUEL,
        /** Take everything out of the output slot. */
        TAKE;

        boolean movesIn() {
            return this == LOAD || this == FUEL;
        }
    }

    private static final int MAX_COUNT = 64;

    public FurnaceOrder {
        if (kind.movesIn() != (item != null)) throw new IllegalArgumentException(kind + " item: " + item);
        if (kind.movesIn() ? count < 1 || count > MAX_COUNT : count != 0) throw new IllegalArgumentException(kind + " count: " + count);
    }

    public static FurnaceOrder peek() {
        return new FurnaceOrder(Kind.PEEK, null, 0);
    }

    public static FurnaceOrder load(String item, int count) {
        return new FurnaceOrder(Kind.LOAD, item, count);
    }

    public static FurnaceOrder fuel(String item, int count) {
        return new FurnaceOrder(Kind.FUEL, item, count);
    }

    public static FurnaceOrder take() {
        return new FurnaceOrder(Kind.TAKE, null, 0);
    }
}
