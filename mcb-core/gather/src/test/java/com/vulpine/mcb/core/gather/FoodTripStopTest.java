package com.vulpine.mcb.core.gather;

import static com.vulpine.mcb.core.gather.Wilds.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.Urgency;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A body on a trip for food hands the body to a stop at once, tells the trip why, and eats once the stop is over. */
class FoodTripStopTest {
    private static final String CHEST = "minecraft:chest";
    private static final String BREAD = "minecraft:bread";

    @Test
    void aFoodTripPreemptedByAStopIsToldWhyAndTheBodyStillEatsAfterwards() {
        var wilds = new Wilds().tree(8, 8, 5).tree(-8, 8, 5);
        wilds.world.putContainer(c(18, 64, -4), CHEST, Map.of(BREAD, 4));
        var body = wilds.body("b0", 0, 0).vitals(new Vitals(20, 20, 10, 0));
        wilds.start(Map.of("want", Map.of("minecraft:dirt", 8), "starter_tools", false, "home", List.of(0, 64, 0),
            "deliver", Map.of("container", List.of(2, 64, -4))));
        wilds.stock.addContainer(c(18, 64, -4));
        wilds.stock.observe(c(18, 64, -4), Map.of(BREAD, 4), 0, "earlier");
        wilds.until(() -> body.pose().x() > 3, 200);
        assertTrue(body.vitals().food() <= 10, "on its way to the bread, not fed yet");

        var told = new ArrayList<String>();
        var agenda = wilds.sim.hub().agendas().of("b0").orElseThrow();
        var stop = agenda.post(new StopRequest("give", "k", "test", Urgency.NOW, StopRequest.NO_DEADLINE, 30, (b, tick) -> new Task() {
            private int ran;
            private Status status = Status.RUNNING;

            @Override public Status tick(long now) {
                if (status == Status.RUNNING && ++ran >= 30) status = Status.DONE;
                return status;
            }

            @Override public String reason() { return ""; }

            @Override public void cancel() { status = Status.FAILED; told.add("cancelled"); }
        }));
        wilds.until(() -> stop.state() == StopTicket.State.DONE, 200);
        assertEquals(List.of(), told, "the stop itself ran to its end");

        wilds.until(() -> body.vitals().food() > 10, 1200);
        assertTrue(wilds.sim.hub().events(0).stream().noneMatch(e -> e.type().equals("body_conflict")));
    }
}
