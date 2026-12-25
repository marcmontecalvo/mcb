package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.Chores.Chore;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** When a body with nothing to do goes to a farm, and what it does there. */
class FarmChoresTest {
    private static final String HERE = "minecraft:overworld", CANE = "minecraft:sugar_cane";
    private static final Cell STORE = new Cell(20, 64, 0);
    private static final int FULL = 64 * 21;

    private final MemoryWorld world = new MemoryWorld();
    private final DeviceBook book = new DeviceBook();
    private final Standing farm = new Standing(Devices.get("sugar_cane_farm"), new Cell(0, 64, 0), 0, false);
    private final Map<String, Integer> chest = new TreeMap<>(), store = new TreeMap<>(), bag = new TreeMap<>();
    private final ScriptedBody body = new ScriptedBody("b1");
    private final FarmChores chores = new FarmChores(book, b -> new Feed(), b -> null);
    private int free = 30;
    private long now;

    private final class Feed implements WorldFeed {
        @Override public String dimension() { return HERE; }
        @Override public WorldView world() { return world; }
        @Override public EntityView entities() { throw new UnsupportedOperationException(); }
        @Override public DropView drops() { throw new UnsupportedOperationException(); }
        @Override public WorldScan scan() { throw new UnsupportedOperationException(); }
        @Override public Watch watch(Box box, WorldChanges changes) { throw new UnsupportedOperationException(); }
    }

    @BeforeEach
    void setUp() {
        for (String part : farm.device().parts().keySet()) world.set(farm.at(part), farm.device().block(part));
        book.add(HERE, farm);
        body.inventory(new Inventory(bag, free));
        body.onCall(call -> {
            if (call.op().equals("container")) container(call);
            else call.handle().done("");
        });
    }

    @SuppressWarnings("unchecked")
    private void container(ScriptedBody.Call call) {
        Map<String, Integer> in = call.args().get(0).equals(STORE) ? store : chest;
        Map<String, Integer> asked = (Map<String, Integer>) call.args().get(2);
        if (call.args().get(1) == Body.ContainerOp.WITHDRAW) asked.forEach((item, n) -> move(in, bag, item, n));
        if (call.args().get(1) == Body.ContainerOp.DEPOSIT) asked.forEach((item, n) -> move(bag, in, item, n));
        body.inventory(new Inventory(bag, free));
        call.handle().done("", in);
    }

    private static void move(Map<String, Integer> from, Map<String, Integer> to, String item, int n) {
        from.computeIfPresent(item, (k, had) -> had == n ? null : had - n);
        to.merge(item, n, Integer::sum);
    }

    private void at(double x) {
        body.pose(new Pose(x, 64, .5, 0, 0, true));
    }

    /** The first chore within so many ticks, or null. */
    private Chore next(long ticks) {
        for (long end = now + ticks; now < end; now++) {
            Optional<Chore> due = chores.due(body, now);
            if (due.isPresent()) return due.get();
        }
        return null;
    }

    private Chore round(long ticks) {
        Chore chore = next(ticks);
        assertTrue(chore != null, "nothing was due by " + now);
        for (int i = 0; i < 1_000; i++) if (!chore.tick(now++)) return chore;
        throw new AssertionError("it does not end");
    }

    private boolean nothing(long ticks) {
        return next(ticks) == null;
    }

    @Test
    void itLooksNowAndThenAndEmptiesTheChestOnceItFillsUp() {
        chest.put(CANE, 64 * 5);
        assertTrue(nothing(FarmChores.LOOK));
        Chore look = round(10);
        assertEquals("", look.outcome());
        assertEquals("sugar_cane_farm", look.about().get("device"));
        assertEquals(64 * 5, chest.get(CANE));
        // five slots more in about 6000 ticks: from 37 % it takes some 12000 more to be three quarters full
        chest.put(CANE, 64 * 10);
        round(FarmChores.LOOK + 10);
        assertTrue(nothing(10_000));
        chest.put(CANE, FULL);
        Chore emptied = round(4_000);
        assertEquals("took out " + FULL + " " + CANE, emptied.outcome());
        assertEquals(FULL, bag.get(CANE));
        assertTrue(chest.isEmpty());
    }

    @Test
    void itTakesItWhereSomebodyHadItTaken() {
        book.takenTo(HERE, farm, STORE);
        free = 2; // no room to keep it, but enough to carry
        body.inventory(new Inventory(bag, free));
        chest.put(CANE, FULL);
        round(FarmChores.LOOK + 10);
        assertEquals(FULL, store.get(CANE));
        assertEquals(Map.of(), bag);
    }

    @Test
    void withNoRoomAndNoPlaceForItNobodyGoes() {
        body.inventory(new Inventory(bag, FarmChores.ROOM - 1));
        chest.put(CANE, FULL);
        assertTrue(nothing(3 * FarmChores.LATEST));
    }

    @Test
    void neitherDoesOneThatIsFarOffOrCreativeOrLooksAtAFarmNotLoaded() {
        chest.put(CANE, FULL);
        at(200.5);
        assertTrue(nothing(3 * FarmChores.LATEST));
        at(2.5);
        body.creative(true);
        assertTrue(nothing(10));
        body.creative(false);
        assertFalse(nothing(10));
    }

    @Test
    void oneBodyIsEnoughAndARoundCutShortIsBegunAgain() {
        chest.put(CANE, FULL);
        Chore first = next(FarmChores.LOOK + 10);
        assertTrue(nothing(100), "somebody is on the way");
        first.cancel("threat");
        assertTrue(!nothing(10));
    }

    @Test
    void itGoesBackToWhereItStood() {
        at(30.5);
        chest.put(CANE, FULL);
        body.onCall(call -> {
            if (call.op().equals("container")) container(call);
            else {
                if (call.args().getFirst() instanceof Goal.Reach) at(3.5);
                call.handle().done("");
            }
        });
        round(FarmChores.LOOK + 10);
        assertEquals(Goal.near(new Cell(30, 64, 0), 1), body.calls().getLast().args().getFirst());
    }

    /** A round to the store, ended once the harvest is in the bag and the body is on its way there. */
    private Chore cutShort(String why) {
        book.takenTo(HERE, farm, STORE);
        chest.put(CANE, FULL);
        Chore first = next(FarmChores.LOOK + 10);
        while (bag.isEmpty()) assertTrue(first.tick(now++));
        first.cancel(why);
        assertEquals(FULL, bag.get(CANE));
        return first;
    }

    @Test
    void whatItCarriedWhenAThreatCameIsTakenThereAfterwards() {
        cutShort("threat");
        Chore again = round(1);
        assertEquals("deliver", again.about().get("do"));
        assertEquals("took out " + FULL + " " + CANE, again.outcome());
        assertEquals(FULL, store.get(CANE));
        assertEquals(Map.of(), bag);
        assertTrue(nothing(FarmChores.SOONEST - 100), "it was looked after just now");
    }

    @Test
    void afterAnOrderItTakesWhatIsLeftOfItAndNothingOfItsOwn() {
        bag.put("minecraft:bread", 3);
        book.takenTo(HERE, farm, STORE);
        chest.put(CANE, FULL);
        Chore first = next(FarmChores.LOOK + 10);
        while (!bag.containsKey(CANE)) first.tick(now++);
        first.cancel("new_order");
        bag.put(CANE, 100); // the order used the rest
        body.inventory(new Inventory(bag, free));
        round(1);
        assertEquals(Map.of(CANE, 100), store);
        assertEquals(Map.of("minecraft:bread", 3), bag);
    }

    @Test
    void whereNothingIsLeftOfItOrTheBodyDiedThereIsNothingToTake() {
        cutShort("new_order");
        bag.clear();
        body.inventory(new Inventory(bag, free));
        assertTrue(nothing(100));
        now += FarmChores.LATEST;
        cutShort("died");
        assertTrue(nothing(100));
        assertEquals(Map.of(), store);
    }

    @Test
    void farFromTheChestItKeepsItUntilItIsNearAgain() {
        cutShort("new_order");
        at(300.5);
        assertTrue(nothing(3 * FarmChores.LATEST));
        at(40.5);
        round(1);
        assertEquals(FULL, store.get(CANE));
    }

    @Test
    void anotherBodyMayLookAfterTheFarmMeanwhile() {
        Chore first = cutShort("threat");
        ScriptedBody other = new ScriptedBody("b2");
        other.inventory(new Inventory(Map.of(), 30));
        other.pose(new Pose(2.5, 64, .5, 0, 0, true));
        now += FarmChores.LATEST;
        Chore theirs = chores.due(other, now).orElseThrow();
        assertEquals("empty", theirs.about().get("do"));
        assertEquals(first, next(1));
        while (first.tick(now++)) { }
        assertEquals(FULL, store.get(CANE));
        assertTrue(chores.due(new ScriptedBody("b3").inventory(new Inventory(Map.of(), 30)), now + FarmChores.LATEST).isEmpty(), "the other is still at it");
    }
}