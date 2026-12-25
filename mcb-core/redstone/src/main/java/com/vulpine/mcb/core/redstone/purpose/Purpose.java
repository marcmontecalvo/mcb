package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;

/**
 * What one machine of a drawing is for, as far as the drawing tells.
 *
 * @param what    in words, as one would tell somebody: "sorts 60 items, each into its own chests"
 * @param because what in the drawing says so
 * @param box     round its parts
 * @param slow    trying it takes until something has grown
 * @param trial   how to find out whether it does that; null when it cannot be tried
 * @param why     why it cannot be tried; empty when it can
 */
public record Purpose(Kind kind, String what, List<String> because, Box box, boolean slow, Trying trial, String why) {
    public enum Kind {
        DOOR("door"), LIGHTS("lights"), SORTER("item sorter"), SMELTER("smelter"), FARM("farm"), MAKER("item maker"), MOVER("item mover"),
        DISPENSER("dispenser"),
        /** Nothing in the drawing says what it does. */
        UNKNOWN("unknown");

        private final String word;

        Kind(String word) {
            this.word = word;
        }

        @Override
        public String toString() {
            return word;
        }
    }

    /** Begins a trial in the world where the drawing was built. */
    @FunctionalInterface
    public interface Trying {
        Proof begin(WorldView world, DropView drops);
    }

    public Purpose {
        because = List.copyOf(because);
    }

    Cell at() {
        return box.min();
    }
}
