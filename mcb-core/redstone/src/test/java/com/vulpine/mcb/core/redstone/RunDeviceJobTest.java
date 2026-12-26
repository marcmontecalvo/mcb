package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** A body runs what was built: throws its switch, fills it, empties it. */
class RunDeviceJobTest {
    private static final String HERE = "minecraft:overworld", IRON = "minecraft:iron_ingot", DIRT = "minecraft:dirt";
    private static final Cell ORIGIN = new Cell(0, 64, 0), STORE = new Cell(20, 64, 0);
    private final MemoryWorld world = new MemoryWorld();
    private final ScriptedBody body = new ScriptedBody("b1");
    private final DeviceBook book = new DeviceBook();
    private final Map<Cell, Map<String, Integer>> chests = new HashMap<>();
    private final Map<String, Integer> bag = new TreeMap<>();
    private int room = 10_000;

    private Standing stands(String id) {
        Standing s = new Standing(Devices.get(id), ORIGIN, 0, false);
        for (String part : s.device().parts().keySet()) world.set(s.at(part), s.device().block(part));
        book.add(HERE, s);
        return s;
    }

    private RunDeviceJob run(Map<String, Object> asked) {
        body.inventory(new Inventory(bag, 36));
        body.onCall(call -> {
            switch (call.op()) {
                case "useBlock" -> {
                    Cell c = (Cell) call.args().getFirst();
                    String now = world.state(c);
                    boolean on = "true".equals(BlockState.property(now, "powered"));
                    world.set(c, now.replace("powered=" + on, "powered=" + !on));
                    call.handle().done("");
                }
                case "container" -> container(call);
                default -> call.handle().done("");
            }
        });
        RunDeviceJob job = RunDeviceJob.read("r", asked, HERE, world, book);
        job.join(body);
        for (int t = 0; t < 2_000 && !job.status().terminal(); t++) job.tick(t);
        return job;
    }

    /** As the real one does: what does not fit any more stays, and the action fails. */
    @SuppressWarnings("unchecked")
    private void container(ScriptedBody.Call call) {
        Map<String, Integer> in = chests.computeIfAbsent((Cell) call.args().get(0), c -> new TreeMap<>());
        Map<String, Integer> asked = new TreeMap<>((Map<String, Integer>) call.args().get(2));
        String why = "";
        switch ((Body.ContainerOp) call.args().get(1)) {
            case PEEK -> { }
            case DEPOSIT -> {
                if (asked.isEmpty()) asked.putAll(bag);
                asked.forEach((item, n) -> move(bag, in, item, n));
            }
            case WITHDRAW -> {
                for (var e : asked.entrySet()) {
                    int n = Math.min(e.getValue(), room);
                    room -= n;
                    move(in, bag, e.getKey(), n);
                    if (n < e.getValue()) why = "inventory_full";
                }
            }
        }
        body.inventory(new Inventory(bag, 36));
        if (why.isEmpty()) call.handle().done("", in);
        else call.handle().fail(why, "");
    }

    private static void move(Map<String, Integer> from, Map<String, Integer> to, String item, int n) {
        if (n == 0) return;
        from.computeIfPresent(item, (k, had) -> had == n ? null : had - n);
        to.merge(item, n, Integer::sum);
    }

    private List<String> ops() {
        return body.calls().stream().map(ScriptedBody.Call::op).toList();
    }

    @Test
    void itThrowsTheLeverOfTheClockItBuilt() {
        Standing clock = stands("repeater_clock");
        RunDeviceJob job = run(Map.of("device", "repeater_clock", "do", "on"));
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(List.of("goTo", "useBlock"), ops());
        assertEquals(clock.at("switch"), ((Goal.Reach) body.calls().getFirst().args().getFirst()).target());
        assertEquals("Repeater clock at 0,64,0 is on", job.snapshot().get("detail"));
        assertEquals(List.of(0, 64, 0), job.snapshot().get("origin"));
    }

    @Test
    void whatIsOnAlreadyIsLeftAlone() {
        stands("repeater_clock");
        run(Map.of("device", "repeater_clock", "do", "on"));
        RunDeviceJob job = run(Map.of("device", "repeater_clock", "do", "on"));
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(1, ops().stream().filter("useBlock"::equals).count());
        assertEquals("Repeater clock at 0,64,0 was on already", job.snapshot().get("detail"));
    }

    @Test
    void aDoorIsOpenedAndShut() {
        Standing door = stands("piston_door");
        run(Map.of("device", "piston_door", "do", "shut"));
        assertEquals("true", BlockState.property(world.state(door.at("switch")), "powered"));
        run(Map.of("device", "piston_door", "do", "open"));
        assertEquals("false", BlockState.property(world.state(door.at("switch")), "powered"));
    }

    private boolean on(Standing s, String part) {
        return "true".equals(BlockState.property(world.state(s.at(part)), "powered"));
    }

    @Test
    void aLockIsOpenedWithItsCodeAndShutWithEveryLeverOff() {
        Standing lock = stands("combination_lock");
        world.set(lock.at("lever_2"), lock.device().block("lever_2").replace("powered=false", "powered=true")); // somebody tried it
        RunDeviceJob job = run(Map.of("device", "combination_lock", "do", "open"));
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(List.of(true, false, true, false), List.of(on(lock, "lever_1"), on(lock, "lever_2"), on(lock, "lever_3"), on(lock, "lever_4")));
        run(Map.of("device", "combination_lock", "do", "shut"));
        assertEquals(List.of(false, false, false, false), List.of(on(lock, "lever_1"), on(lock, "lever_2"), on(lock, "lever_3"), on(lock, "lever_4")));
        assertEquals(5, ops().stream().filter("useBlock"::equals).count());
    }

    @Test
    void aDoorWithAMemoryIsPressedOnlyWhenItStandsTheOtherWay() {
        Standing door = stands("push_button_door");
        body.onCall(call -> {
            Cell bulb = door.at("memory");
            boolean lit = "true".equals(BlockState.property(world.state(bulb), "lit"));
            if (call.op().equals("useBlock")) world.set(bulb, door.device().block("memory").replace("lit=false", "lit=" + !lit));
            call.handle().done("");
        });
        for (String word : List.of("open", "shut", "shut", "open")) {
            RunDeviceJob job = RunDeviceJob.read("r", Map.of("device", "push_button_door", "do", word), HERE, world, book);
            job.join(body);
            for (int t = 0; t < 100 && !job.status().terminal(); t++) job.tick(t);
            assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        }
        assertEquals(2, ops().stream().filter("useBlock"::equals).count());
    }

    @Test
    void coalGoesToTheFuelAndTheRestToTheOre() {
        Standing smelter = stands("smelter");
        Map<String, Integer> all = Map.of("minecraft:raw_iron", 8, "minecraft:coal", 2);
        bag.putAll(all);
        RunDeviceJob job = run(Map.of("device", "smelter", "do", "load"));
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(Map.of("minecraft:raw_iron", 8), chests.get(smelter.at("ore")));
        assertEquals(Map.of("minecraft:coal", 2), chests.get(smelter.at("fuel")));
        assertEquals(all, job.snapshot().get("moved"));
        bag.put("minecraft:coal", 1);
        run(Map.of("device", "smelter", "do", "load", "items", Map.of("minecraft:coal", 1)));
        assertEquals(Map.of("minecraft:coal", 3), chests.get(smelter.at("fuel")));
        assertEquals(Map.of("minecraft:raw_iron", 8), chests.get(smelter.at("ore")));
    }

    @Test
    void theOtherButtonIsTriedWhenTheNearOneIsOutOfReach() {
        Standing door = stands("iron_door");
        body.pose(new com.vulpine.mcb.core.body.Pose(1.5, 64, -3, 0, 0, true));
        RunDeviceJob job = RunDeviceJob.read("r", Map.of("device", "iron_door", "do", "open"), HERE, world, book);
        body.onCall(call -> {
            boolean north = call.op().equals("goTo") && ((Goal.Reach) call.args().getFirst()).target().equals(door.at("north_button"));
            if (north) call.handle().fail("unreachable", "");
            else {
                if (call.op().equals("useBlock")) world.set((Cell) call.args().getFirst(), "minecraft:stone_button[face=wall,facing=south,powered=true]");
                call.handle().done("");
            }
        });
        job.join(body);
        for (int t = 0; t < 100 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(List.of("goTo", "goTo", "useBlock"), ops());
    }

    @Test
    void aLeverThatDoesNotMoveIsSaidSo() {
        stands("repeater_clock");
        RunDeviceJob job = RunDeviceJob.read("r", Map.of("device", "repeater_clock", "do", "on"), HERE, world, book);
        body.onCall(call -> call.handle().done(""));
        job.join(body);
        for (int t = 0; t < 100 && !job.status().terminal(); t++) job.tick(t);
        assertEquals("does_not_switch", job.snapshot().get("reason"));
        assertEquals(2, ops().stream().filter("useBlock"::equals).count());
    }

    @Test
    void whatItCarriesGoesIntoTheSorter() {
        Standing sorter = stands("item_sorter");
        Map<String, Integer> own = Map.of("minecraft:iron_pickaxe", 1, "minecraft:bread", 6, "minecraft:water_bucket", 1);
        bag.putAll(Map.of(IRON, 12, DIRT, 5));
        bag.putAll(own);
        RunDeviceJob job = run(Map.of("device", "item_sorter", "do", "load"));
        assertEquals(own, bag);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(Map.of(IRON, 12, DIRT, 5), chests.get(sorter.at("input")));
        assertEquals(Map.of(IRON, 12, DIRT, 5), job.snapshot().get("moved"));
    }

    @Test
    void onlyWhatIsAskedForIsLoadedAsFarAsItIsCarried() {
        Standing sorter = stands("item_sorter");
        bag.putAll(Map.of(IRON, 12, DIRT, 5));
        run(Map.of("device", "item_sorter", "do", "load", "items", Map.of(IRON, 40)));
        assertEquals(Map.of(IRON, 12), chests.get(sorter.at("input")));
        RunDeviceJob job = run(Map.of("device", "item_sorter", "do", "load", "items", Map.of(IRON, 1)));
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals("not_carried", job.snapshot().get("reason"));
        assertEquals("I carry no minecraft:iron_ingot", job.snapshot().get("detail"));
        bag.keySet().retainAll(Set.of("minecraft:bread"));
        job = run(Map.of("device", "item_sorter", "do", "load"));
        assertEquals("I carry nothing but my tools and food", job.snapshot().get("detail"));
    }

    @Test
    void aDispenserIsLoadedWithWhatItIsMadeFor() {
        Standing bread = stands("button_dispenser");
        bag.putAll(Map.of("minecraft:bread", 9, DIRT, 5));
        run(Map.of("device", "button_dispenser", "do", "load"));
        assertEquals(Map.of("minecraft:bread", 9), chests.get(bread.at("dispenser")));
    }

    @Test
    void everyChestOfTheSorterIsEmptied() {
        Standing sorter = stands("item_sorter");
        chests.put(sorter.at("sorted"), new TreeMap<>(Map.of(IRON, 70)));
        chests.put(sorter.at("rest"), new TreeMap<>(Map.of(DIRT, 3)));
        RunDeviceJob job = run(Map.of("device", "item_sorter", "do", "empty"));
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(Map.of(IRON, 70, DIRT, 3), bag);
        assertEquals(Map.of(IRON, 70, DIRT, 3), job.snapshot().get("moved"));
        assertEquals(Map.of(), job.snapshot().get("left"));
    }

    @Test
    void nothingInItIsNoFailure() {
        stands("sugar_cane_farm");
        RunDeviceJob job = run(Map.of("device", "sugar_cane_farm", "do", "empty"));
        assertEquals(JobStatus.DONE, job.status());
        assertEquals("nothing in it", job.snapshot().get("detail"));
    }

    @Test
    void withAFullBagTheRestStaysAndIsTold() {
        Standing farm = stands("sugar_cane_farm");
        chests.put(farm.at("chest"), new TreeMap<>(Map.of("minecraft:sugar_cane", 100)));
        room = 64;
        RunDeviceJob job = run(Map.of("device", "sugar_cane_farm", "do", "empty"));
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(Map.of("minecraft:sugar_cane", 64), job.snapshot().get("moved"));
        assertEquals(Map.of("minecraft:sugar_cane", 36), job.snapshot().get("left"));
        room = 0;
        job = run(Map.of("device", "sugar_cane_farm", "do", "empty"));
        assertEquals("inventory_full", job.snapshot().get("reason"));
    }

    @Test
    void theHarvestIsCarriedToAChestInAsManyTripsAsItTakes() {
        Standing farm = stands("sugar_cane_farm");
        world.set(STORE, "minecraft:chest[facing=west,type=single,waterlogged=false]");
        chests.put(farm.at("chest"), new TreeMap<>(Map.of("minecraft:sugar_cane", 100)));
        bag.put(DIRT, 5);
        body.inventory(new Inventory(bag, 36));
        RunDeviceJob job = RunDeviceJob.read("r", Map.of("device", "sugar_cane_farm", "do", "empty", "into", List.of(20, 64, 0)), HERE, world, book);
        body.onCall(call -> {
            if (!call.op().equals("container")) {
                call.handle().done("");
                return;
            }
            room = 64 - bag.getOrDefault("minecraft:sugar_cane", 0);
            container(call);
        });
        job.join(body);
        for (int t = 0; t < 500 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(Map.of("minecraft:sugar_cane", 100), chests.get(STORE));
        assertEquals(Map.of(DIRT, 5), bag);
        assertEquals(Map.of("minecraft:sugar_cane", 100), job.snapshot().get("moved"));
    }

    @Test
    void aDeviceThatIsNoLongerThereIsToldAndForgotten() {
        Standing clock = stands("repeater_clock");
        world.set(clock.at("switch"), BlockState.AIR);
        RunDeviceJob job = run(Map.of("device", "repeater_clock", "do", "on"));
        assertEquals("gone", job.snapshot().get("reason"));
        assertTrue(job.snapshot().get("detail").toString().contains("0,65,0"), job.snapshot().toString());
        assertNull(book.nearest(HERE, "repeater_clock", ORIGIN));
        job = run(Map.of("device", "repeater_clock", "do", "on"));
        assertEquals("unknown_device", job.snapshot().get("reason"));
        assertTrue(body.calls().isEmpty());
    }

    @Test
    void oneNobodyWroteDownIsRunByWhereItStands() {
        Standing clock = stands("repeater_clock");
        book.remove(HERE, clock);
        RunDeviceJob job = run(Map.of("device", "repeater_clock", "do", "on", "origin", List.of(0, 64, 0)));
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
    }

    @Test
    void theSameFailureTwiceIsTheEnd() {
        stands("sugar_cane_farm");
        RunDeviceJob job = RunDeviceJob.read("r", Map.of("device", "sugar_cane_farm", "do", "empty"), HERE, world, book);
        body.onCall(call -> call.handle().fail("unreachable", ""));
        job.join(body);
        for (int t = 0; t < 100 && !job.status().terminal(); t++) job.tick(t);
        assertEquals("unreachable", job.snapshot().get("reason"));
        assertEquals(2, body.calls().size());
    }

    @Test
    void takenAwayAndBackItGoesOn() {
        stands("repeater_clock");
        RunDeviceJob job = RunDeviceJob.read("r", Map.of("device", "repeater_clock", "do", "on"), HERE, world, book);
        job.join(body);
        job.tick(0);
        job.suspend("b1", "guard");
        body.cancel();
        job.tick(1);
        assertEquals(1, body.calls().size());
        job.resume("b1");
        job.tick(2);
        assertEquals(2, body.calls().size());
        job.cancel("stop");
        assertEquals(JobStatus.CANCELLED, job.status());
        RunDeviceJob alone = RunDeviceJob.read("r", Map.of("device", "repeater_clock", "do", "on"), HERE, world, book);
        alone.join(body);
        alone.leave("b1");
        alone.tick(0);
        assertEquals("no_bodies", alone.snapshot().get("reason"));
    }

    @Test
    void whatADeviceCannotDoIsRefused() {
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(
                Map.of("device", "sugar_cane_farm", "do", "on"), Map.of("device", "sugar_cane_farm", "do", "load"),
                Map.of("device", "repeater_clock", "do", "empty"), Map.of("device", "repeater_clock", "do", "open"),
                Map.of("device", "button_dispenser", "do", "off"), Map.of("device", "repeater_clock", "do", "dance"),
                Map.of("device", "repeater_clock"), Map.of("device", "item_sorter", "do", "load", "items", Map.of(IRON, 0)),
                Map.of("device", "item_sorter", "do", "load", "into", List.of(1, 2, 3)))) {
            assertThrows(IllegalArgumentException.class, () -> RunDeviceJob.read("r", wrong, HERE, world, book), wrong.toString());
        }
    }

    @Test
    void aChestThatIsNotFullEnoughIsLeftAlone() {
        Standing farm = stands("sugar_cane_farm");
        chests.put(farm.at("chest"), new TreeMap<>(Map.of("minecraft:sugar_cane", 64 * 19 + 1))); // 20 of 27 slots
        RunDeviceJob job = run(Map.of("device", "sugar_cane_farm", "do", "empty", "least", 75));
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals("not full yet", job.snapshot().get("detail"));
        assertEquals(74, job.snapshot().get("full"));
        assertEquals(Map.of(), bag);
        job = run(Map.of("device", "sugar_cane_farm", "do", "empty", "least", 74, "into", List.of(STORE.x(), STORE.y(), STORE.z())));
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(Map.of("minecraft:sugar_cane", 64 * 19 + 1), chests.get(STORE));
        assertEquals(STORE, book.into(HERE, farm));
        assertThrows(IllegalArgumentException.class, () -> run(Map.of("device", "sugar_cane_farm", "do", "empty", "least", 101)));
        assertThrows(IllegalArgumentException.class, () -> run(Map.of("device", "repeater_clock", "do", "on", "least", 10)));
    }

    @Test
    void whatTheHandsHadJustTakenWhenTheGuardCameIsDeliveredToo() {
        Standing farm = stands("sugar_cane_farm");
        chests.put(farm.at("chest"), new TreeMap<>(Map.of("minecraft:sugar_cane", 500)));
        RunDeviceJob job = RunDeviceJob.read("r", Map.of("device", "sugar_cane_farm", "do", "empty", "into", List.of(20, 64, 0)), HERE, world, book);
        body.inventory(new Inventory(bag, 36));
        body.onCall(call -> {
            if (call.op().equals("container")) container(call);
            else call.handle().done("");
        });
        job.join(body);
        for (int t = 0; bag.isEmpty(); t++) job.tick(t);
        job.suspend("b1", "guard"); // before the job has seen that they are taken
        job.resume("b1");
        for (int t = 0; t < 200 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(Map.of("minecraft:sugar_cane", 500), chests.get(STORE));
        assertEquals(Map.of("minecraft:sugar_cane", 500), job.snapshot().get("moved"));
        assertEquals(Map.of(), bag);
    }
}