package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.combat.Burrow;
import com.vulpine.mcb.core.combat.Guard;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Chores;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a body does unasked, and what ends that. */
class HandymanTest {
    private final Rig rig = new Rig();
    private final List<String> events = new ArrayList<>();
    private ScriptedBody bot;
    private GuardLayer layer;
    private boolean due = true, over;
    private String cancelled;

    @BeforeEach
    void setUp() {
        bot = rig.body("bot", 0.5).inventory(new Inventory(Map.of(), 30));
        layer = new GuardLayer(rig.hub, b -> rig, List::of, ItemFacts.vanilla(), Burrow.Knowledge.vanilla(),
            new GuardLayer.Bases() {
                @Override public Point base(String bodyId) { return null; }
                @Override public List<Guard.Stocked> weapons(String bodyId, Point base) { return List.of(); }
            }, body -> 1000, (id, type, data) -> events.add(type + (data.containsKey("end") ? " " + data.get("end") + " " + data.get("outcome") : "")));
        layer.chores((Body body, long tick) -> !due ? Optional.empty() : Optional.of(new Chores.Chore() {
            @Override public Map<String, Object> about() { return Map.of("device", "kelp_farm"); }
            @Override public boolean tick(long now) { return !over; }
            @Override public void cancel(String why) { cancelled = why; }
            @Override public String outcome() { return "took out 9 kelp"; }
        }));
    }

    private void tick(long n) {
        for (long i = 0; i < n; i++) {
            layer.tick(rig.now + 1, rig.bodies.values());
            rig.tick();
        }
    }

    @Test
    void aBodyWithNothingToDoDoesWhatIsDue() {
        tick(Handyman.IDLE_TICKS);
        assertFalse(layer.onChore("bot"));
        tick(5);
        assertTrue(layer.onChore("bot"));
        over = true;
        due = false;
        tick(1);
        assertFalse(layer.onChore("bot"));
        assertEquals(List.of("chore", "chore_end done took out 9 kelp"), events);
    }

    @Test
    void aBodyThatIsBusyDoesNot() {
        bot.goTo(com.vulpine.mcb.core.body.Goal.near(new com.vulpine.mcb.core.world.Cell(50, 64, 0), 1), com.vulpine.mcb.core.body.WalkRules.OPEN);
        tick(3 * Handyman.IDLE_TICKS);
        assertEquals(List.of(), events);
    }

    @Test
    void aStopEndsItAndIsHeededForAWhile() {
        tick(Handyman.IDLE_TICKS + 5);
        layer.stop("bot", rig.now);
        assertEquals("stopped", cancelled);
        assertFalse(layer.onChore("bot"));
        tick(Handyman.STOPPED_TICKS - 100);
        assertEquals(List.of("chore", "chore_end stopped "), events);
        tick(400);
        assertTrue(layer.onChore("bot"));
    }

    @Test
    void anOrderEndsIt() {
        tick(Handyman.IDLE_TICKS + 5);
        rig.start("goto", Map.of("target", Map.of("pos", List.of(50, 64, 0)), "radius", 2));
        tick(2);
        assertEquals("new_order", cancelled);
        assertFalse(layer.onChore("bot"));
    }
}
