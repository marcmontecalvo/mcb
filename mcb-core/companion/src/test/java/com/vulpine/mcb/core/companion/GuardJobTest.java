package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.Held;
import com.vulpine.mcb.core.job.Ward;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Kind {@code guard}: a follow, or a post kept, whose ward the self-defence looks after. */
class GuardJobTest {
    private final Rig rig = new Rig();
    private final ScriptedBody bot = rig.body("bot", 0.5);

    private Rig guard(Map<String, Object> target) {
        return rig.start("guard", Map.of("target", target, "distance", 3));
    }

    @Test
    void itWalksAfterThePlayerItGuards() {
        rig.steve(20.5);
        guard(Map.of("player", "Steve")).tick();
        assertEquals("goTo", bot.calls().getFirst().op());
        assertEquals("following", rig.state().get("stage"));
        assertEquals(Optional.of(new Ward(20.5, 64, 0.5, "Steve")), rig.hub.ward("bot"));
    }

    @Test
    void theWardMovesWithThePlayer() {
        rig.steve(3.5);
        guard(Map.of("player", "Steve")).tick();
        rig.steve(6.5).tick();
        assertEquals(6.5, rig.hub.ward("bot").orElseThrow().x());
    }

    @Test
    void itGoesToItsPostAndStaysThere() {
        guard(Map.of("pos", List.of(30, 64, 0))).tick();
        assertEquals("goTo", bot.calls().getFirst().op());
        rig.at(bot, 29.5);
        bot.calls().getFirst().handle().done("");
        rig.ticks(50);
        assertEquals("RUNNING", rig.status(), "a guard stays until it is stopped");
        assertEquals("waiting", rig.state().get("stage"));
        assertEquals(1, bot.calls().size(), "no more walks while it stands at its post");
        assertEquals(Optional.of(new Ward(30.5, 64, 0.5, "30 64 0")), rig.hub.ward("bot"));
    }

    @Test
    void aFightThatDrewItAwayIsFollowedByTheWalkBack() {
        guard(Map.of("pos", List.of(1, 64, 0))).tick();
        assertEquals(0, bot.calls().size());
        var stop = Held.by(rig.hub, "defend", "bot");
        rig.at(bot, 12.5);
        rig.tick();
        assertEquals(0, bot.calls().size(), "the guard has the body");
        stop.cancel();
        rig.tick();
        assertEquals("goTo", bot.calls().getFirst().op());
    }

    @Test
    void aNamedPlaceIsLookedUp() {
        rig.places.set("bot", Rig.OVERWORLD, "gate", new Cell(30, 64, 0), "test");
        guard(Map.of("place", "gate")).tick();
        assertEquals(Optional.of(new Ward(30.5, 64, 0.5, "gate")), rig.hub.ward("bot"));
    }

    @Test
    void anUnknownPlaceFails() {
        guard(Map.of("place", "gate")).tick();
        assertEquals("FAILED", rig.status());
        assertEquals("unknown_place", rig.state().get("reason"));
        assertTrue(rig.state().get("detail").toString().contains("gate"));
    }

    @Test
    void aFollowHasNoWardAndNeitherHasABodyWithoutAJob() {
        rig.steve(4.5).start("follow", Map.of("player", "Steve")).tick();
        assertEquals(Optional.empty(), rig.hub.ward("bot"));
        assertEquals(Optional.empty(), rig.hub.ward("nobody"));
    }

    @Test
    void exactlyOneTargetIsAsked() {
        assertThrows(IllegalArgumentException.class, () -> guard(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> guard(Map.of("player", "Steve", "place", "gate")));
        assertThrows(IllegalArgumentException.class, () -> guard(Map.of("place", " ")));
    }
}
