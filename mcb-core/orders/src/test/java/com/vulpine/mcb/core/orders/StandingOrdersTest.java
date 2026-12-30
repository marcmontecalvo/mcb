package com.vulpine.mcb.core.orders;

import static com.vulpine.mcb.core.orders.ArgumentsTest.json;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What a bot goes on with: after a death, a restart, or a stop somebody takes back. */
class StandingOrdersTest {
    static final Actor OWNER = new Actor("command", "Owner", "u-1", List.of(9.5, 64.0, 9.5));

    final FakeWorld world = new FakeWorld();
    int made;
    OrderDesk desk = desk();

    private OrderDesk desk() {
        return new OrderDesk(world, new JobPlansTest.Shelf(), () -> new Authority(false, Set.of("u-1")), () -> "j-" + ++made, () -> 0, (what, error) -> fail(what, error));
    }

    JsonObject order(String intent, String args) {
        var reply = desk.call(OWNER, "MCBot", intent, json(args), null);
        assertTrue(Json.yes(reply, "ok"), reply.toString());
        return Json.object(reply, "result");
    }

    void look() { for (int i = 0; i < 5; i++) desk.tick(); }

    String state(String id) { return Json.text(Json.object(Json.object(desk.call(Actor.API, "MCBot", "job_status", Json.of("job_id", id), null), "result"), "job"), "state"); }

    /** It follows, and has been seen at it. */
    void follows() {
        order("follow", "{'player':'Owner'}");
        world.job("j-1", "RUNNING", "{'stage':'following'}");
        look();
    }

    void dies(String id, String state) {
        world.ready = false;
        world.jobOf.clear();
        world.job(id, "FAILED", state);
        look();
    }

    @Test
    void aFollowerThatDiedFollowsAgainOnceItIsBack() {
        follows();
        dies("j-1", "{'reason':'no_bodies','last_seen':[40,70,-3]}");
        assertEquals("cancelled", state("j-1"));
        assertEquals(1, world.started.size(), "not while it is dead");
        world.ready = true;
        look();
        var again = world.started.getLast();
        assertEquals("follow", Json.text(again, "kind"));
        assertEquals("Owner", Json.text(again, "player"));
        assertEquals(json("{'h':[40,70,-3]}").get("h"), again.get("hint"), "back to where the player was");
        assertEquals("command", Json.text(Json.object(world.last("job_queued"), "actor"), "source"), "for the same player");
        look();
        assertEquals(2, world.started.size());
    }

    @Test
    void afterARestartItFollowsAgain() {
        follows();
        world.jobs.clear();
        world.jobOf.clear();
        desk = desk();
        look();
        assertEquals("follow", Json.text(world.started.getLast(), "kind"));
        assertEquals(2, world.started.size());
        assertEquals(json("{'h':[0,64,0]}").get("h"), world.started.getLast().get("hint"), "it waits where it is until it sees them");
    }

    @Test
    void theServerStoppingIsNoStop() {
        follows();
        world.jobOf.clear();
        world.job("j-1", "CANCELLED", "{'reason':'server_stopping'}");
        world.ready = false;
        look();
        assertTrue(world.kept.containsKey("MCBot"));
    }

    @Test
    void aStopIsFinal() {
        follows();
        order("stop", "{}");
        world.jobOf.clear();
        assertFalse(world.kept.containsKey("MCBot"));
        look();
        desk = desk();
        look();
        assertEquals(1, world.started.size());
    }

    @Test
    void aStopWhileItIsDeadIsFinalToo() {
        follows();
        dies("j-1", "{'reason':'no_bodies'}");
        order("stop", "{}");
        world.ready = true;
        look();
        assertEquals(1, world.started.size());
    }

    @Test
    void anotherOrderTakesItsPlace() {
        follows();
        order("goto", "{'x':1,'y':64,'z':1}");
        assertFalse(world.kept.containsKey("MCBot"));
        world.jobOf.clear();
        world.job("j-2", "DONE", "{}");
        look();
        assertEquals(2, world.started.size());
    }

    @Test
    void anotherOrderGivenWhileItIsDeadTakesItsPlace() {
        follows();
        dies("j-1", "{'reason':'no_bodies'}");
        order("goto", "{'x':1,'y':64,'z':1}");
        world.ready = true;
        look();
        world.jobOf.clear();
        world.job("j-2", "DONE", "{}");
        look();
        assertEquals(List.of("follow", "goto"), world.started.stream().map(job -> Json.text(job, "kind")).toList());
    }

    @Test
    void aRefusedOrderLeavesItFollowing() {
        follows();
        assertFalse(Json.yes(desk.call(OWNER, "MCBot", "build", json("{'template':'castle'}"), null), "ok"));
        assertTrue(world.kept.containsKey("MCBot"));
    }

    @Test
    void anotherJobThatDiedIsNotTakenUpAgain() {
        order("goto", "{'x':1,'y':64,'z':1}");
        world.job("j-1", "RUNNING", "{}");
        look();
        dies("j-1", "{'reason':'no_bodies'}");
        assertEquals("failed", state("j-1"));
        world.ready = true;
        look();
        assertEquals(1, world.started.size());
    }

    @Test
    void stayingHereIsGuardingTheSpotInItsDimension() {
        world.dimension = "minecraft:the_nether";
        order("guard", "{'here':true}");
        assertEquals(json("{'pos':[0,64,0]}"), world.started.getLast().get("target"));
        assertEquals("minecraft:the_nether", Json.text(world.started.getLast(), "dimension"));
        world.job("j-1", "RUNNING", "{'stage':'waiting'}");
        look();
        world.at.put("MCBot", List.of(100.5, 70.0, 100.5));
        world.dimension = "minecraft:overworld";
        dies("j-1", "{'reason':'no_bodies'}");
        world.ready = true;
        look();
        assertEquals(json("{'pos':[0,64,0]}"), world.started.getLast().get("target"), "back to the spot, not where it woke up");
        assertEquals("minecraft:the_nether", Json.text(world.started.getLast(), "dimension"));
    }

    // ---- taking a stop back

    @Test
    void whatWasStoppedIsTakenUpAgain() {
        order("build", "{'template':'hut'}");
        order("gather", "{'item':'dirt','count':4,'when':'next'}");
        order("stop", "{}");
        world.jobOf.clear();
        world.at.put("MCBot", List.of(50.5, 64.0, 50.5));
        var origin = world.started.getFirst().get("origin");
        order("resume", "{}");
        assertEquals(List.of("build", "gather", "build", "gather"), world.started.stream().map(job -> Json.text(job, "kind")).toList());
        assertEquals(origin, world.started.get(2).get("origin"), "the same house, not a new one beside it");
        assertTrue(Json.yes(world.started.get(2), "replace"));
        assertEquals("queue", Json.text(world.started.get(3), "when"));
        assertEquals("Nothing was stopped", Json.text(desk.call(OWNER, "MCBot", "resume", new JsonObject(), null), "error"));
    }

    @Test
    void aStopThatEndedNothingForgetsNothing() {
        order("goto", "{'x':1,'y':64,'z':1}");
        order("stop", "{}");
        order("stop", "{}");
        order("resume", "{}");
        assertEquals(2, world.started.size());
    }

    @Test
    void workItWasCalledAwayFromIsTakenUpAgain() {
        order("gather", "{'item':'dirt','count':4}");
        order("goto", "{'player':'Owner'}");
        order("guard", "{'here':true}");
        order("stop", "{}");
        order("resume", "{}");
        assertEquals("gather", Json.text(world.started.getLast(), "kind"));
        assertEquals(4, world.started.size());
    }

    @Test
    void newWorkInPlaceOfOldLeavesTheOldToGoBackTo() {
        order("build", "{'template':'hut'}");
        order("gather", "{'item':'dirt','count':4}");
        order("resume", "{}");
        assertEquals("build", Json.text(world.started.getLast(), "kind"));
    }
}
