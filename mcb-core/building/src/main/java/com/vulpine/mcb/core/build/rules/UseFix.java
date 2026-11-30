package com.vulpine.mcb.core.build.rules;

/**
 * Whether one Use fixes a cell and what to hold for it ("#hoe" / "#shovel" is a tool kind the caller
 * resolves against the inventory, a plant is an item id, null means an empty hand).
 */
public record UseFix(boolean fixes, String item) {
    /** No Use helps. */
    public static final UseFix NO = new UseFix(false, null);
}
