package com.vulpine.mcb.core.gather;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** Design 4.6: a body that is done while the team still has crafted work is offered it again. */
class ReofferTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody near = rig.body("near", 0, 0);
    private ActingBody far = rig.body("far", -14, -14);

    private void stone() {
        for (int x = 3; x < 14; x++) for (int z = -10; z < 10; z++) rig.put(x, 64, z, STONE);
    }

    private void tooled() {
        near.give(PICKAXE, 1).give(TABLE, 1);
        far.give(PICKAXE, 1).give(TABLE, 1);
    }

    private List<Map<String, Object>> events(String type) {
        return rig.hub.events(0).stream().filter(e -> e.type().equals(type)).map(e -> e.data()).toList();
    }

    private int crafted(String body) { return (int) rig.metrics(body).get("crafted"); }

    private void furnaces(int count) {
        rig.start(Map.of("want", Map.of(FURNACE, count), "starter_tools", false, "explore_cap", 0));
        rig.run(20_000);
    }

    /** Six furnaces split 3/3; the body beside the stone is done long before the slow one far off has begun. */
    @Test
    void aBodyDoneEarlyTakesCraftsTheOtherHasNotBegun() {
        stone();
        tooled();
        far.breakTicks = 80;
        furnaces(6);
        assertEquals("done", rig.stop());
        assertEquals(6, rig.have().get(FURNACE));
        assertTrue(crafted("near") > 3, "near crafted " + crafted("near"));
        assertFalse(events("job_reoffer").isEmpty());
        assertTrue(rig.now < 1000, "ticks " + rig.now);
    }

    /** What the other is making is its own: the craft under way lands, and the free body is given none of it. */
    @Test
    void aCraftUnderWayIsNotTakenFromItsMaker() {
        stone();
        far = rig.body("far", 0, 2);
        tooled();
        far.craftTicks = 400;
        furnaces(6);
        assertEquals("done", rig.stop());
        assertEquals(6, rig.have().get(FURNACE));
        assertEquals(3, crafted("far"));
        assertEquals(3, crafted("near"));
        assertEquals(List.of(), events("job_reoffer"));
    }

    /** A re-split that would move nothing reassigns no one: the free body stays done and says so. */
    @Test
    void aSplitThatMovesNothingIsNotMade() {
        stone();
        far = rig.body("far", 0, 2);
        tooled();
        far.craftTicks = 400;
        far.give(COBBLE, 8);
        furnaces(2);
        assertEquals("done", rig.stop());
        assertEquals(List.of(), events("job_reoffer"));
        assertEquals(1, crafted("near"));
        assertEquals(1, crafted("far"));
    }

    /** One that takes work is armed again: it has said nothing before the offer, and says done once when done again. */
    @Test
    void aBodyThatTakesWorkSaysShareDoneAgainOnlyWhenDoneAgain() {
        stone();
        tooled();
        far.breakTicks = 80;
        furnaces(6);
        long offered = rig.hub.events(0).stream().filter(e -> e.type().equals("job_reoffer")).findFirst().orElseThrow().seq();
        var said = rig.hub.events(0).stream().filter(e -> e.type().equals("job_wait") && "near".equals(e.data().get("body"))
            && GatherJob.SHARE_DONE.equals(e.data().get("reason"))).toList();
        assertTrue(said.stream().allMatch(e -> e.seq() > offered), "near said share_done before it was offered work: " + said);
        assertTrue(said.size() <= 1, "said " + said);
    }

    /**
     * The regression: each body holds planks for half of 64 chests and there are no trees. The first to finish must not
     * be handed the other's unbegun crafts, which it has no planks for and cannot gather.
     */
    @Test
    void aBodyIsNotStrippedOfCraftsItHoldsTheInputsFor() {
        far = rig.body("far", 1, 1);
        for (var body : new ActingBody[] {near, far}) body.give(TABLE, 1).give("minecraft:oak_planks", 8 * 32);
        far.craftTicks = 40;
        rig.start(Map.of("want", Map.of(CHEST, 64), "starter_tools", false, "explore_cap", 0));
        rig.run(2000);
        assertEquals("done", rig.stop(), "ticks " + rig.now);
        assertEquals(64, rig.have().get(CHEST));
        assertEquals(32, crafted("near"));
        assertEquals(32, crafted("far"));
        assertEquals(List.of(), events("job_reoffer"));
    }
}
