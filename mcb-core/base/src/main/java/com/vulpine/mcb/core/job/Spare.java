package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * What a {@link TakeStop} may do when its bag is full as the stack it is owed lies at its feet: throw away a stack the
 * job has no use for, as a player does, since a hand-off goes through no chest where junk would be put away first. The
 * stop does not know the job's needs; the job says what is junk.
 *
 * @param facts  stack sizes, to tell whether the stack fits
 * @param junk   what the body carries that the job has no use for, item to count (never what is owed)
 * @param thrown told when a stack of it has been thrown, so that the job does not collect it back as a drop of its own
 */
public record Spare(ItemFacts facts, Function<Body, Map<String, Integer>> junk, Thrown thrown) {
    /** A stack of junk was thrown toward a cell at {@code tick}: nobody is owed it. */
    @FunctionalInterface
    public interface Thrown {
        void away(Cell toward, Collection<String> items, long tick);
    }

    public Spare {
        Objects.requireNonNull(facts, "facts");
        Objects.requireNonNull(junk, "junk");
        Objects.requireNonNull(thrown, "thrown");
    }
}
