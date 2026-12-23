package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * What a body publishes for the in-game viewing aid: the stance it heads for and the block it works on, as tags on its
 * player. mcb-lab reads the same strings (its NaturalMarksTest holds the same literals): there is no class in common.
 */
public final class BodyMarksTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static final Cell FEET = new Cell(5, 64, 5), STAND = new Cell(8, 64, 5), BLOCK = new Cell(9, 65, 5);

    public static void main(String[] args) {
        // Walking to work: the stand the walk heads for and the block it is for.
        var walking = BodyMarks.of(Optional.of(STAND), Optional.of(BLOCK), Optional.empty(), FEET);
        check(STAND.equals(walking.stance()) && BLOCK.equals(walking.block()), "a reach walk marks its stand and its block");
        // Walking somewhere: a stance, no block.
        var going = BodyMarks.of(Optional.of(STAND), Optional.empty(), Optional.empty(), FEET);
        check(STAND.equals(going.stance()) && going.block() == null, "a plain walk marks only where it goes");
        // Working in place (an op, no walk): the stance is where the body stands.
        var working = BodyMarks.of(Optional.empty(), Optional.empty(), Optional.of(BLOCK), FEET);
        check(FEET.equals(working.stance()) && BLOCK.equals(working.block()), "an op marks the body's own cell and its block");
        // Idle: nothing.
        var idle = BodyMarks.of(Optional.empty(), Optional.empty(), Optional.empty(), FEET);
        check(idle.stance() == null && idle.block() == null && idle.equals(BodyMarks.NONE), "idle marks nothing");

        // The wire: the tag strings mcb-lab parses.
        check(BodyMarks.tags(walking).equals(Set.of("mcb_mark_stance=8,64,5", "mcb_mark_block=9,65,5")), "the tags: " + BodyMarks.tags(walking));
        check(BodyMarks.tags(going).equals(Set.of("mcb_mark_stance=8,64,5")), "no block, no block tag");
        check(BodyMarks.tags(BodyMarks.NONE).isEmpty(), "no marks, no tags");
        check(BodyMarks.isMark("mcb_mark_stance=1,2,3") && BodyMarks.isMark("mcb_mark_block=1,2,3") && !BodyMarks.isMark("mcb_bot"),
                "only mark tags are the marks'");
        check(BodyMarks.tags(new BodyMarks.Marks(new Cell(-3, -60, -1000), null)).equals(Set.of("mcb_mark_stance=-3,-60,-1000")),
                "negative cells");

        // Syncing a player's tags: only what changed, and other tags are never touched.
        var tags = new HashSet<>(Set.of("mcb_bot", "mcb_mark_stance=1,1,1", "mcb_mark_block=2,2,2"));
        var added = new ArrayList<String>();
        var removed = new ArrayList<String>();
        BodyMarks.sync(tags, walking, added::add, removed::add);
        check(Set.copyOf(added).equals(Set.of("mcb_mark_stance=8,64,5", "mcb_mark_block=9,65,5")), "new marks are added: " + added);
        check(Set.copyOf(removed).equals(Set.of("mcb_mark_stance=1,1,1", "mcb_mark_block=2,2,2")), "stale marks are removed: " + removed);
        added.clear();
        removed.clear();
        var same = new HashSet<>(BodyMarks.tags(walking));
        same.add("mcb_bot");
        BodyMarks.sync(same, walking, added::add, removed::add);
        check(added.isEmpty() && removed.isEmpty(), "unchanged marks touch nothing");
        BodyMarks.sync(same, BodyMarks.NONE, added::add, removed::add);
        check(added.isEmpty() && Set.copyOf(removed).equals(Set.of("mcb_mark_stance=8,64,5", "mcb_mark_block=9,65,5")),
                "idle clears the marks and only them: " + removed);

        // The block an op works on, from its request.
        check(Optional.of(BLOCK).equals(OpRequest.workBlock("break_block", OpRequest.breakBlock(BLOCK, null))), "break");
        check(Optional.of(BLOCK).equals(OpRequest.workBlock("place_block", OpRequest.placeBlock(BLOCK, "minecraft:stone"))), "place");
        check(Optional.of(BLOCK).equals(OpRequest.workBlock("use_block", OpRequest.useBlock(BLOCK, null))), "use");
        check(Optional.of(BLOCK).equals(OpRequest.workBlock("container", OpRequest.container(BLOCK, com.vulpine.mcb.core.body.Body.ContainerOp.PEEK, java.util.Map.of()))), "container");
        check(Optional.of(BLOCK).equals(OpRequest.workBlock("fill", OpRequest.fill(BLOCK, java.util.List.of()))), "fill");
        check(Optional.of(BLOCK).equals(OpRequest.workBlock("write", OpRequest.write(BLOCK, true, null))), "write");
        check(Optional.of(BLOCK).equals(OpRequest.workBlock("furnish", OpRequest.furnish(
                new com.vulpine.mcb.core.item.Fixture("minecraft:item_frame", BLOCK, "up", null, 0, null, 0, java.util.Map.of(), java.util.List.of())))), "furnish");
        check(Optional.of(BLOCK).equals(OpRequest.workBlock("furnace", OpRequest.furnace(BLOCK, com.vulpine.mcb.core.body.FurnaceOrder.peek()))), "furnace");
        check(Optional.of(BLOCK).equals(OpRequest.workBlock("craft", OpRequest.craft("minecraft:chest", 1, BLOCK))), "craft at a table");
        check(OpRequest.workBlock("craft", OpRequest.craft("minecraft:stick", 1, null)).isEmpty(), "a hand craft has no block");
        check(OpRequest.workBlock("drop", OpRequest.drop(java.util.Map.of("minecraft:dirt", 1), BLOCK)).isEmpty(), "a drop's cell is a direction, not work");
        check(OpRequest.workBlock("eat", OpRequest.item(null)).isEmpty(), "eating has no block");
        System.out.println("BodyMarksTest ok");
    }
}
