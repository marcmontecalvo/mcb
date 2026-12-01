package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.site.Tree;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Which body fells which of the site's trees: one body takes a whole tree, the nearest nobody is on, and stays
 * with it until it is down ({@link com.vulpine.mcb.core.build.site.Fell}). Trees are in different places, so
 * the bodies are too; log by log, all of them walked to the same trunk.
 *
 * <p>A body that could not finish a tree leaves it to the others and to the pool, whose spot search and leaf
 * cutting reach what the feller could not; it takes the tree up again as soon as a log of it is gone.
 */
final class Felling {
    static final String TREE = "tree";

    private final Crew crew;
    /** By tree, the bodies that gave it up and the logs that stood when they did. */
    private final Map<Cell, Map<String, List<Cell>>> givenUp = new HashMap<>();
    private long version;

    Felling(Crew crew) {
        this.crew = crew;
    }

    /** Bumps when a tree is given up, so the cached work knows its logs belong in the pool. */
    long version() {
        return version;
    }

    static ClaimKey key(Tree t) {
        return new ClaimKey(TREE, t.base().text());
    }

    /** The nearest tree for {@code self}, now its own; empty when every one is taken, down or given up by it. */
    Optional<Tree> take(List<Tree> trees, String self, Cell feet, long tick) {
        if (trees.isEmpty()) return Optional.empty();
        Set<Cell> keep = kept();
        return trees.stream()
            .filter(t -> !crew.claims().heldByOther(key(t), self, tick) && !gaveUp(t, self))
            .filter(t -> !keep.containsAll(t.logsBottomUp(crew.board.world())))
            .sorted(Comparator.comparingLong((Tree t) -> t.base().distanceSquared(feet)).thenComparing(Tree::base))
            .filter(t -> crew.claims().claim(key(t), self, tick)).findFirst();
    }

    /** Cells no feller may break: the owner's, and what already stands as the template wants it. */
    Set<Cell> kept() {
        Set<Cell> out = new HashSet<>(crew.options.protectedCells());
        for (Cell c : crew.board.template().cells().keySet()) if (crew.board.verdict(c) == Verdict.OK) out.add(c);
        return out;
    }

    void giveUp(Tree t, String self) {
        givenUp.computeIfAbsent(t.base(), k -> new HashMap<>()).put(self, t.logsBottomUp(crew.board.world()));
        version++;
    }

    private boolean gaveUp(Tree t, String self) {
        Map<String, List<Cell>> by = givenUp.get(t.base());
        return by != null && t.logsBottomUp(crew.board.world()).equals(by.get(self));
    }

    /** Some body gave the tree up as it stands now: its logs are work for whoever can get at them. */
    boolean open(Tree t) {
        Map<String, List<Cell>> by = givenUp.get(t.base());
        return by != null && by.containsValue(t.logsBottomUp(crew.board.world()));
    }
}
