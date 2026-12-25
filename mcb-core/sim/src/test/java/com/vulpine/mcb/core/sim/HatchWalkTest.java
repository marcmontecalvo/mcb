package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** A cellar of bedrock under a room, a ladder between them and a trapdoor over it: flush with the floor, or on it as a lid. */
class HatchWalkTest {
    private static final Cell CELLAR = c(1, 0, 0), ROOM = c(0, 5, 2);
    private static final String LEVER = "minecraft:lever[face=%s,facing=north,powered=false]";
    private final Simulation sim = T.flat();
    private Cell hatch;

    private void house(String wood, String half) {
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) for (int y = -1; y <= 8; y++) {
            boolean wall = Math.abs(x) == 3 || Math.abs(z) == 3 || y == -1 || y == 4;
            sim.world().set(c(x, y, z), wall ? "minecraft:bedrock" : T.AIR);
        }
        hatch = c(0, half.equals("top") ? 4 : 5, 0);
        for (int y = 0; y <= 4; y++) sim.world().set(c(-1, y, 0), "minecraft:bedrock");
        for (int y = 0; y < hatch.y(); y++) sim.world().set(c(0, y, 0), "minecraft:ladder[facing=east,waterlogged=false]");
        sim.world().set(hatch, "minecraft:" + wood + "_trapdoor[facing=east,half=" + half + ",open=false,powered=false,waterlogged=false]");
    }

    private Action walk(Cell from, Cell to, WalkRules rules) {
        SimBody b = sim.addBody("a", from);
        Action a = b.goTo(Goal.standOn(to), rules);
        T.run(sim, a, 1_200);
        return a;
    }

    private void gets(Cell from, Cell to) {
        Action a = walk(from, to, WalkRules.OPEN);
        assertEquals(Action.Status.DONE, a.status(), a.reason() + " " + a.detail());
    }

    private boolean shut() {
        return sim.world().state(hatch).contains("open=false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"top", "bottom"})
    void upThroughAWoodenHatchAndItIsShutAgain(String half) {
        house("oak", half);
        gets(CELLAR, ROOM);
        T.steps(sim, 5);
        assertTrue(shut());
    }

    @ParameterizedTest
    @ValueSource(strings = {"top", "bottom"})
    void downThroughAWoodenHatchAndItIsShutAgain(String half) {
        house("oak", half);
        gets(ROOM, CELLAR);
        T.steps(sim, 5);
        assertTrue(shut());
    }

    /** The leaf leaves a hole hardly wider than a body, and one that walks at full speed goes to and fro over it. */
    @ParameterizedTest
    @CsvSource({"2, 0", "-2, 0", "0, 2", "0, -2", "2, 2", "-2, -2"})
    void straightIntoTheHoleFromEverySide(int x, int z) {
        house("oak", "top");
        long before = sim.tick();
        gets(c(x, 5, z), CELLAR);
        assertTrue(sim.tick() - before < 90, "ticks: " + (sim.tick() - before));
    }

    @ParameterizedTest
    @ValueSource(strings = {"top", "bottom"})
    void upThroughAnIronOneWithItsLeverBelow(String half) {
        house("iron", half);
        sim.world().set(c(1, 3, 0), LEVER.formatted("ceiling"));
        if (half.equals("bottom")) sim.world().set(c(1, 5, 0), "minecraft:redstone_wire[east=none,north=none,power=0,south=none,west=side]");
        gets(CELLAR, ROOM);
    }

    @ParameterizedTest
    @ValueSource(strings = {"top", "bottom"})
    void downThroughAnIronOneWithItsLeverAbove(String half) {
        house("iron", half);
        sim.world().set(c(1, 5, 0), LEVER.formatted("floor"));
        gets(ROOM, CELLAR);
    }

    @Test
    void anIronOneWithNoSwitchOnThisSideIsAWall() {
        house("iron", "top");
        sim.world().set(c(1, 5, 0), LEVER.formatted("floor"));
        assertEquals(Action.Status.FAILED, walk(CELLAR, ROOM, WalkRules.OPEN).status());
        assertTrue(shut());
    }

    @Test
    void oneThatIsToStayShutIsAWall() {
        house("oak", "top");
        assertEquals(Action.Status.FAILED, walk(CELLAR, ROOM, new WalkRules(Set.of(), Map.of(), Set.of(hatch), Map.of(), false)).status());
        assertTrue(shut());
    }

    /** The way leads over it, and it is no hole. */
    @ParameterizedTest
    @ValueSource(strings = {"top", "bottom"})
    void whoCrossesOneLeavesItShut(String half) {
        house("oak", half);
        for (int x = -2; x <= 2; x++) for (int y = 5; y <= 7; y++) for (int z : new int[] {-1, 1}) sim.world().set(c(x, y, z), "minecraft:bedrock");
        List<String> seen = new ArrayList<>();
        sim.world().listen((cell, was, now) -> { if (cell.equals(hatch)) seen.add(now); });
        gets(c(-2, 5, 0), c(2, 5, 0));
        assertEquals(List.of(), seen);
    }
}
