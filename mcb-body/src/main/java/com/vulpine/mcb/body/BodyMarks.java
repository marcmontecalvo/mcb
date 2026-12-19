package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Cell;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * What a body shows of its work to the in-game viewing aid (mcb-lab draws it; every client sees it): the stance it heads
 * for or stands on, and the block it works on. Published as tags on the body's player
 * ({@code mcb_mark_stance=x,y,z}, {@code mcb_mark_block=x,y,z}), so the two mods share a convention and no class: mcb-lab
 * stays independent of this mod. Pure; {@link BodyHub} syncs the tags each tick.
 */
final class BodyMarks {
    static final String STANCE = "mcb_mark_stance=", BLOCK = "mcb_mark_block=";
    static final Marks NONE = new Marks(null, null);

    /** Either cell may be null: no stance, no block. */
    record Marks(Cell stance, Cell block) { }

    private BodyMarks() { }

    /**
     * The marks of a body: {@code heading} is the stance its walk heads for and {@code walkBlock} the block that walk is
     * for; {@code opBlock} the block of the op it runs. A body working where it stands marks its own cell {@code feet}.
     * A body doing neither marks nothing.
     */
    static Marks of(Optional<Cell> heading, Optional<Cell> walkBlock, Optional<Cell> opBlock, Cell feet) {
        Cell block = walkBlock.or(() -> opBlock).orElse(null);
        Cell stance = heading.orElse(block == null ? null : feet);
        return stance == null && block == null ? NONE : new Marks(stance, block);
    }

    static boolean isMark(String tag) {
        return tag.startsWith(STANCE) || tag.startsWith(BLOCK);
    }

    static Set<String> tags(Marks marks) {
        var out = new HashSet<String>();
        if (marks.stance() != null) out.add(STANCE + cell(marks.stance()));
        if (marks.block() != null) out.add(BLOCK + cell(marks.block()));
        return out;
    }

    /** Makes the mark tags of {@code present} (a player's tags) those of {@code marks}: only what differs, no other tag. */
    static void sync(Set<String> present, Marks marks, Consumer<String> add, Consumer<String> remove) {
        var wanted = tags(marks);
        for (String tag : Set.copyOf(present)) if (isMark(tag) && !wanted.contains(tag)) remove.accept(tag);
        for (String tag : wanted) if (!present.contains(tag)) add.accept(tag);
    }

    private static String cell(Cell c) {
        return c.x() + "," + c.y() + "," + c.z();
    }
}
