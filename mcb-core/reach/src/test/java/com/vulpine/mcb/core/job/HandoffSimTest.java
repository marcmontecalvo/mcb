package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Rendezvous.Meet;
import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * Two bodies pass bread as a give stop on the thrower's agenda and a take stop on the receiver's, in the simulated world
 * with the game's rules: a thrown stack cannot be taken for 40 ticks and then goes to the first body whose box it
 * touches, the thrower included.
 */
class HandoffSimTest {
    private static final String BREAD = "minecraft:bread", STONE = "minecraft:stone";

    private final Simulation sim = new Simulation(new SimWorld().fill(new Box(new Cell(-12, 0, -12), new Cell(12, 0, 12)), STONE));
    private SimBody thrower;
    private SimBody receiver;
    private StopTicket give;
    private StopTicket take;

    private void open() {
        sim.world().drops(SimWorld.DropMode.ENTITIES);
        thrower = sim.addBody("thrower", new Cell(0, 1, 0), Map.of(BREAD, 8));
        receiver = sim.addBody("receiver", new Cell(0, 1, 1));
        sim.hub().agendas().attach(thrower);
        sim.hub().agendas().attach(receiver);
    }

    private HandoffSite site(Predicate<Cell> standable) {
        return new HandoffSite(sim.hub().handoffs(), sim.world().drops(), standable, WalkRules.OPEN);
    }

    /** Posts both halves of the hand-off, each on its own body's agenda: nothing has a job, so both start at once. */
    private void pass(HandoffSite site) {
        var rv = new HandoffRendezvous("h1", thrower.id(), receiver.id(), Meet.AT_GIVER);
        give = sim.hub().agendas().of(thrower.id()).orElseThrow().post(
            StopRequest.of("give", rv.id(), "test", Urgency.NOW, GiveStop.work(rv, () -> Map.of(BREAD, 4), site)));
        take = sim.hub().agendas().of(receiver.id()).orElseThrow().post(
            StopRequest.of("take", rv.id(), "test", Urgency.NOW, TakeStop.work(rv, site)));
    }

    /** Steps the world until both stops ended (or {@code max} ticks), calling {@code each} after every step. */
    private void run(int max, Consumer<Simulation> each) {
        for (int i = 0; i < max && !(give.state().terminal() && take.state().terminal()); i++) {
            sim.step();
            each.accept(sim);
        }
    }

    private List<Drop> lying() {
        return sim.world().drops().near(new Cell(0, 1, 0), 40);
    }

    /** A wall behind the receiver: a throw that lands short stops against it, back within the thrower's reach. */
    private void wallBehindReceiver() {
        sim.world().fill(new Box(new Cell(-6, 1, 2), new Cell(6, 4, 2)), STONE);
    }

    @Test
    void theReceiverEndsWithWhatWasThrownAndNothingLiesAnymore() {
        open();
        pass(site(c -> sim.reachWorld().standable(c)));
        run(600, s -> { });
        assertEquals(StopTicket.State.DONE, give.state(), give.reason());
        assertEquals(StopTicket.State.DONE, take.state(), take.reason());
        assertEquals(4, receiver.inventory().count(BREAD));
        assertEquals(4, thrower.inventory().count(BREAD));
        assertEquals(List.of(), lying());
        assertEquals(List.of(), sim.hub().handoffs().live());
        assertEquals(List.of(), sim.hub().events(0).stream().filter(e -> e.type().equals("body_conflict")).toList(),
            "neither half ever reached for a body the other stop held");
    }

    @Test
    void aThirdBodyFollowingTheDropsNeverSeesWhatIsReservedForTheReceiver() {
        open();
        sim.addBody("third", new Cell(6, 1, 6));
        var theirs = sim.hub().handoffs().hide(sim.world().drops());
        var watch = new DropWatch(theirs, List.of(BREAD));
        watch.at(new Cell(0, 1, 0), sim.tick(), List.of(BREAD));
        int[] onTheGround = {0};
        int[] theyFollowed = {0};
        pass(site(c -> sim.reachWorld().standable(c)));
        run(600, s -> {
            watch.look(s.tick());
            watch.at(new Cell(0, 1, 0), s.tick());
            if (!lying().isEmpty()) onTheGround[0]++;
            theyFollowed[0] += watch.lying().size();
        });
        assertEquals(StopTicket.State.DONE, give.state(), give.reason());
        assertTrue(onTheGround[0] > 20, "the bread lay on the ground for a while: " + onTheGround[0]);
        assertEquals(0, theyFollowed[0], "and the third body's drop watch never listed it");
    }

    @Test
    void theSameDropsAreEverybodysAgainOnceTheHandoffIsOver() {
        open();
        var theirs = sim.hub().handoffs().hide(sim.world().drops());
        pass(site(c -> false));
        for (int i = 0; i < 5; i++) sim.step();
        assertFalse(lying().isEmpty());
        assertTrue(theirs.near(new Cell(0, 1, 0), 40).isEmpty());
        give.cancel();
        take.cancel();
        sim.step();
        assertEquals(lying().size(), theirs.near(new Cell(0, 1, 0), 40).size());
    }

    @Test
    void aThrowerWhoTakesItBackThrowsAgainFromElsewhereAndTheReceiverGetsIt() {
        open();
        wallBehindReceiver();
        boolean[] free = {false};
        // no free place to step to until the first time the bread is back in the thrower's bag
        pass(site(c -> free[0] && sim.reachWorld().standable(c)));
        run(900, s -> {
            if (thrower.inventory().count(BREAD) > 4) free[0] = true;
        });
        assertEquals(StopTicket.State.DONE, give.state(), give.reason());
        assertEquals(4, receiver.inventory().count(BREAD));
        assertEquals(4, thrower.inventory().count(BREAD));
    }

    @Test
    void aThrowerWhoTakesItBackAgainEndsTheHandoffSuckedBackAndNothingStaysReserved() {
        open();
        wallBehindReceiver();
        pass(site(c -> false)); // it can never step back, so every throw is taken back
        run(900, s -> { });
        assertEquals(StopTicket.State.FAILED, give.state());
        assertEquals("sucked_back", give.reason());
        assertEquals(0, receiver.inventory().count(BREAD));
        assertEquals(List.of(), sim.hub().handoffs().live());
    }
}
