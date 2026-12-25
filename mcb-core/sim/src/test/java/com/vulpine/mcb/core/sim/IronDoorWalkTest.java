package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A room nobody can dig into, with an iron door in its west wall. */
class IronDoorWalkTest {
    private static final Cell DOOR = c(5, 1, 0), INSIDE = c(8, 1, 0), OUTSIDE = c(1, 1, 0);
    private static final String BUTTON = "minecraft:stone_button[face=wall,facing=%s,powered=false]";
    private final Simulation sim = T.flat();

    IronDoorWalkTest() {
        for (int x = 5; x <= 11; x++) for (int z = -3; z <= 3; z++) for (int y = -3; y <= 6; y++) {
            boolean wall = x == 5 || x == 11 || z == -3 || z == 3 || y <= 0;
            sim.world().set(c(x, y, z), wall ? "minecraft:bedrock" : T.AIR);
        }
        sim.world().set(DOOR, "minecraft:iron_door[facing=east,half=lower,hinge=left,open=false,powered=false]");
        sim.world().set(DOOR.offset(0, 1, 0), "minecraft:iron_door[facing=east,half=upper,hinge=left,open=false,powered=false]");
    }

    private Action walk(Cell from, Cell to, WalkRules rules) {
        SimBody b = sim.addBody("a", from);
        Action a = b.goTo(Goal.standOn(to), rules);
        T.run(sim, a, 1_200);
        return a;
    }

    private boolean open() {
        return sim.world().state(DOOR).contains("open=true");
    }

    @Test
    void aBodyPressesTheButtonAndWalksIn() {
        sim.world().set(c(4, 2, 1), BUTTON.formatted("west"));
        Action in = walk(OUTSIDE, INSIDE, WalkRules.OPEN);
        assertEquals(Action.Status.DONE, in.status(), in.reason() + " " + in.detail());
        T.steps(sim, 25);
        assertTrue(!open(), "it has shut itself");
    }

    @Test
    void withTheButtonOnTheOtherSideItIsAWall() {
        sim.world().set(c(6, 2, 1), BUTTON.formatted("east"));
        assertEquals(Action.Status.FAILED, walk(OUTSIDE, INSIDE, WalkRules.OPEN).status());
        assertTrue(!open());
    }

    @Test
    void andFromThereItIsAWayOut() {
        sim.world().set(c(6, 2, 1), BUTTON.formatted("east"));
        Action out = walk(INSIDE, OUTSIDE, WalkRules.OPEN);
        assertEquals(Action.Status.DONE, out.status(), out.reason() + " " + out.detail());
    }

    @Test
    void oneThatIsToStayShutIsAWall() {
        sim.world().set(c(4, 2, 1), BUTTON.formatted("west"));
        assertEquals(Action.Status.FAILED, walk(OUTSIDE, INSIDE, WalkRules.OPEN.withKeepShut(Set.of(DOOR))).status());
        assertTrue(!open());
    }

    @Test
    void withNoSwitchAtAllItIsAWall() {
        assertEquals(Action.Status.FAILED, walk(OUTSIDE, INSIDE, WalkRules.OPEN).status());
    }
}
