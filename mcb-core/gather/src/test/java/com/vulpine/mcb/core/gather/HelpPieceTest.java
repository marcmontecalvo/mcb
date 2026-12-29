package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Help is a piece of the pool like any other, and the last a body is offered before it stands idle. */
class HelpPieceTest {
    private static final String COBBLE = "minecraft:cobblestone", FURNACE = "minecraft:furnace", PICKAXE = "minecraft:wooden_pickaxe";
    private static final int G = Wilds.GROUND;

    private static List<Map<String, Object>> helpers(Wilds wilds) {
        return wilds.sim.hub().events(0).stream().filter(e -> e.type().equals("job_piece") && "help".equals(e.data().get("kind")))
            .map(e -> e.data()).toList();
    }

    private static Wilds quarry() {
        var wilds = new Wilds();
        wilds.put(2, G, -4, "minecraft:chest[facing=north]");
        wilds.fill(-10, G - 4, 14, 10, G, 20, "minecraft:stone");
        return wilds;
    }

    @Test
    void aBodyWithNoShareIsGivenHelpAsItsPiece() {
        var wilds = quarry();
        for (int i = 0; i < 2; i++) wilds.body("b" + i, 3 * i, 0, PICKAXE, 1, "minecraft:crafting_table", 1);
        wilds.gather(FURNACE, 1).run(8000).print("help piece").done();
        var told = helpers(wilds);
        assertEquals(1, told.size(), told::toString);
        assertEquals(COBBLE, told.getFirst().get("want"));
        assertEquals(4, told.getFirst().get("count"));
    }

    /** It made its sticks from what it had, and the other has not begun on the stone yet. */
    @Test
    void aBodyThatComesFreeLaterHelpsToo() {
        var wilds = quarry();
        wilds.body("a", 0, 0, PICKAXE, 1, "minecraft:crafting_table", 1);
        wilds.body("b", 3, 0, PICKAXE, 1, "minecraft:oak_planks", 2);
        wilds.gather(FURNACE, 1, "minecraft:stick", 4).run(8000).print("help later").done();
        var told = helpers(wilds);
        assertEquals(List.of("b"), told.stream().map(p -> p.get("body")).toList(), wilds::report);
        assertTrue(wilds.broken.getOrDefault("b", List.of()).size() >= 4, wilds::report);
    }

    /** What the team wants raw is the team's already: there is nothing to help with. */
    @Test
    void aRawWantTakesNoHelp() {
        var wilds = quarry();
        for (int i = 0; i < 3; i++) wilds.body("b" + i, 3 * i, 0, PICKAXE, 1);
        wilds.gather(COBBLE, 12).run(8000).done();
        assertEquals(List.of(), helpers(wilds));
    }
}
