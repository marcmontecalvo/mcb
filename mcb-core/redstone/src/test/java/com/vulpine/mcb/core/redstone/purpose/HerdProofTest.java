package com.vulpine.mcb.core.redstone.purpose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Machines that do nothing unless somebody lives in them. They are played here; the real ones are in the GameTests. */
class HerdProofTest {
    private static final String WOOL = "minecraft:white_wool", LEVER = "minecraft:lever[face=wall,facing=north,powered=%s]", HIVE = "minecraft:beehive[facing=south,honey_level=%s]";
    private static final Cell GRASS = new Cell(5, 63, 5), PEN = new Cell(5, 64, 5), CHEST = new Cell(5, 60, 5), SPAWNER = new Cell(5, 66, 5), SWITCH = new Cell(9, 64, 5);

    private final MemoryWorld world = new MemoryWorld();
    private final List<Entity> living = new ArrayList<>();
    private final List<Proof.Turn> asked = new ArrayList<>();
    private final Map<Cell, Map<String, Integer>> inside = new HashMap<>();
    private Set<Proof.Act> cannot = Set.of();
    private Runnable each = () -> { };
    /** What is let in stays there. */
    private boolean stays = true;
    private int tick;
    /** The time of day when it begins. */
    private long dawn;
    /** Until when it rains. */
    private int rain;

    private void lives(String type) {
        living.add(new Entity(type + living.size(), type, 5.5, 64, 5.5, .9, 1.3, null, false, false));
    }

    private Proof run(Proof proof) {
        for (tick = 0; tick < 200_000 && !proof.over(); tick++) {
            for (Proof.Turn turn = proof.turn(); turn != null; turn = proof.turn()) act(proof, turn);
            each.run();
            proof.tick();
        }
        assertTrue(proof.over());
        return proof;
    }

    private void act(Proof proof, Proof.Turn turn) {
        asked.add(turn);
        if (cannot.contains(turn.act())) {
            proof.failed("unreachable");
            return;
        }
        Map<String, Integer> in = inside.computeIfAbsent(turn.cell(), k -> new HashMap<>());
        switch (turn.act()) {
            case HATCH -> {
                if (stays) lives(turn.items().keySet().iterator().next().replace("_spawn_egg", ""));
            }
            case USE -> world.set(turn.cell(), LEVER.formatted(world.state(turn.cell()).contains("powered=false")));
            default -> { }
        }
        List<SlotItem> slots = new ArrayList<>();
        in.forEach((item, n) -> slots.add(new SlotItem(slots.size(), item, n)));
        proof.done(slots);
    }

    private void stores(String item, int n) {
        inside.computeIfAbsent(CHEST, k -> new HashMap<>()).merge(item, n, Integer::sum);
    }

    private Scene scene() {
        return new Scene(world, (x, y, z, r) -> List.of(), (x, y, z, r) -> List.copyOf(living), () -> dawn + tick, () -> tick < rain);
    }

    private HerdProof.Herd sheep(int hides) {
        return new HerdProof.Herd("minecraft:sheep", 1, List.of(GRASS), Box.of(PEN, PEN).grow(2), hides);
    }

    private HerdProof wool(HerdProof.Herd herd, String lacks) {
        return new HerdProof(scene(), herd, new HerdProof.Harvest("wool", item -> item.endsWith("_wool"), List.of(CHEST), 10_000, lacks), List.of());
    }

    private static void is(Proof.Verdict verdict, String says, Proof proof) {
        assertEquals(verdict, proof.verdict(), proof.saw());
        assertTrue(proof.saw().contains(says), proof.saw());
    }

    private long asked(Proof.Act act) {
        return asked.stream().filter(t -> t.act() == act).count();
    }

    @Test
    void whoLivesThereAlreadyIsWaitedFor() {
        lives("minecraft:sheep");
        stores(WOOL, 5);
        each = () -> {
            if (tick == 3_000) stores(WOOL, 2);
            if (tick == 2_000) stores("minecraft:shears", 1); // no harvest
        };
        Proof proof = run(wool(sheep(0), ""));
        is(Proof.Verdict.WORKS, "1 sheep lives there, and it stored 2 white wool", proof);
        assertEquals(0, asked(Proof.Act.HATCH));
        assertTrue(tick < 5_000, "it goes on until the end: " + tick);
    }

    @Test
    void whoIsMissingIsLetIn() {
        each = () -> {
            if (tick == 3_000 && !living.isEmpty()) stores(WOOL, 1);
        };
        is(Proof.Verdict.WORKS, "1 sheep was let in, and it stored 1 white wool", run(wool(sheep(0), "")));
        assertEquals(new Proof.Turn(Proof.Act.HATCH, GRASS, Map.of("minecraft:sheep_spawn_egg", 1)), asked.get(1));
    }

    @Test
    void withoutAnybodyNobodyCanTell() {
        cannot = Set.of(Proof.Act.HATCH);
        is(Proof.Verdict.UNSURE, "no sheep lives there, and nobody could let one in: unreachable", run(wool(sheep(0), "")));
        assertTrue(tick < 200, "it waits for nobody: " + tick);
    }

    /** The hives of the base's honey farm stand round closed cells, and the bees one sees are those of the meadow. */
    @Test
    void whereNobodyCanBeLetInAndOnlyOthersLiveNobodyCanTell() {
        cannot = Set.of(Proof.Act.HATCH);
        lives("minecraft:bee");
        is(Proof.Verdict.UNSURE, "no bee lives there, and nobody could let one in: unreachable",
            run(wool(new HerdProof.Herd("minecraft:bee", 3, List.of(GRASS), Box.of(PEN, PEN).grow(2), 100, true), "")));
        assertTrue(tick < 200, "it waits for nobody: " + tick);
    }

    /** One bee takes days to fill a hive, three of them do it in one. */
    @Test
    void whoSharesAHouseIsLetInAtTheSameOne() {
        Cell far = GRASS.offset(1, 0, 0);
        run(wool(new HerdProof.Herd("minecraft:bee", 3, List.of(GRASS, far), Box.of(PEN, PEN).grow(2), 100), ""));
        assertEquals(List.of(GRASS, GRASS, GRASS), asked.stream().filter(t -> t.act() == Proof.Act.HATCH).map(Proof.Turn::cell).toList());
        asked.clear();
        living.clear();
        run(wool(new HerdProof.Herd("minecraft:sheep", 3, List.of(GRASS, far), Box.of(PEN, PEN).grow(2), 0), ""));
        assertEquals(List.of(GRASS, far, GRASS), asked.stream().filter(t -> t.act() == Proof.Act.HATCH).map(Proof.Turn::cell).toList());
    }

    /** At night all of them sleep in their hive: whoever let in more then had three without a home (the game test, December 30). */
    @Test
    void beesAreCountedByDay() {
        dawn = 3 * 24_000 + 13_000;
        each = () -> {
            if (tick == 11_050) for (int i = 0; i < 3; i++) lives("minecraft:bee");
            if (tick == 15_000) stores(WOOL, 3);
        };
        is(Proof.Verdict.WORKS, "3 bees live there, and it stored 3 white wool", run(wool(bees(), "")));
        assertEquals(0, asked(Proof.Act.HATCH));
        // whoever has no house is seen at any time
        living.clear();
        run(wool(sheep(0), ""));
        assertEquals(1, asked(Proof.Act.HATCH));
        assertTrue(tick < 12_000, "it took " + tick);
    }

    /** In the rain they stay at home, too. A bee that comes out again is a new one to the game: only those of one round are counted. */
    @Test
    void beesAreCountedInDryWeatherAndOnce() {
        rain = 7_000;
        each = () -> {
            if (tick == 2_000 || tick == 5_000 || tick == 7_050) {
                lives("minecraft:bee");
                lives("minecraft:bee");
            }
            if (tick == 2_100 || tick == 5_100) living.clear();
            if (tick == 12_000) stores(WOOL, 3);
        };
        is(Proof.Verdict.WORKS, "2 bees live there and 1 was let in, and it stored 3 white wool", run(wool(bees(), "")));
    }

    /** Where the sun never rises nobody waits for it for good. */
    @Test
    void aNightWithoutAnEndIsNotWaitedFor() {
        Scene dark = new Scene(world, (x, y, z, r) -> List.of(), (x, y, z, r) -> List.copyOf(living), () -> 18_000, () -> false);
        run(new HerdProof(dark, bees(), new HerdProof.Harvest("wool", item -> item.endsWith("_wool"), List.of(CHEST), 10_000, ""), List.of()));
        assertEquals(3, asked(Proof.Act.HATCH));
        assertTrue(tick < 60_000, "it took " + tick);
    }

    /** Bees get lost, and one that is left takes days: as long as no hive was full nobody asked the machine for anything. */
    @Test
    void aHiveThatNeverFilledUpTellsNothingOfItsMachine() {
        world.set(PEN, HIVE.formatted(3));
        is(Proof.Verdict.UNSURE, "no wool came into its chest in 8 minutes: no hive was full in that time", run(wool(bees(), "").filling(List.of(PEN))));
        each = () -> {
            if (tick == 5_000) world.set(PEN, HIVE.formatted(5));
            if (tick == 5_010) world.set(PEN, HIVE.formatted(0));
        };
        living.clear();
        is(Proof.Verdict.FAILS, "3 bees were let in, and no wool came into its chest in 8 minutes", run(wool(bees(), "").filling(List.of(PEN))));
    }

    private static HerdProof.Herd bees() {
        return new HerdProof.Herd("minecraft:bee", 3, List.of(GRASS), Box.of(PEN, PEN).grow(2), 100);
    }

    /** Bees are in their hive, where nobody sees them: they may be there after all. */
    @Test
    void whoHidesMayBeThere() {
        cannot = Set.of(Proof.Act.HATCH);
        each = () -> {
            if (tick == 6_000) stores(WOOL, 1);
        };
        is(Proof.Verdict.WORKS, "nobody saw a sheep there, and it stored 1 white wool", run(wool(sheep(2_600), "")));
        each = () -> { };
        is(Proof.Verdict.UNSURE, "no sheep lives there", run(wool(sheep(2_600), "")));
    }

    @Test
    void nothingInTheEndIsAFailure() {
        lives("minecraft:sheep");
        is(Proof.Verdict.FAILS, "1 sheep lives there, and no wool came into its chest in 8 minutes", run(wool(sheep(0), "")));
        is(Proof.Verdict.UNSURE, "no wool came into its chest in 8 minutes: it has no shears", run(wool(sheep(0), "it has no shears")));
        living.clear();
        stays = false;
        is(Proof.Verdict.FAILS, "1 sheep was let in and is gone", run(wool(sheep(0), "")));
        cannot = Set.of(Proof.Act.LOOK);
        is(Proof.Verdict.UNSURE, "nobody could look into its chests at " + CHEST.text(), run(wool(sheep(0), "")));
    }

    /** It is not known whether a lever says on or off, so both are tried, and it is put back. */
    @Test
    void aLeverIsTriedBothWays() {
        lives("minecraft:sheep");
        world.set(SWITCH, LEVER.formatted(false));
        each = () -> {
            if (tick % 500 == 0 && world.state(SWITCH).contains("powered=true")) stores(WOOL, 1);
        };
        var harvest = new HerdProof.Harvest("wool", item -> item.endsWith("_wool"), List.of(CHEST), 10_000, "");
        is(Proof.Verdict.WORKS, "it stored", run(new HerdProof(scene(), sheep(0), harvest, List.of(SWITCH))));
        assertEquals(LEVER.formatted(false), world.state(SWITCH));
        assertEquals(2, asked(Proof.Act.USE));
    }

    /** A lever drawn on may be what stops it: it runs as drawn first, then with the lever off. */
    @Test
    void aLeverThatIsOnIsTriedOffToo() {
        lives("minecraft:sheep");
        world.set(SWITCH, LEVER.formatted(true));
        each = () -> {
            if (tick % 500 == 0 && world.state(SWITCH).contains("powered=false")) stores(WOOL, 1);
        };
        var harvest = new HerdProof.Harvest("wool", item -> item.endsWith("_wool"), List.of(CHEST), 10_000, "");
        is(Proof.Verdict.WORKS, "it stored", run(new HerdProof(scene(), sheep(0), harvest, List.of(SWITCH))));
        assertEquals(LEVER.formatted(true), world.state(SWITCH));
        assertEquals(2, asked(Proof.Act.USE));
        assertTrue(tick > 10_000 && tick < 13_000, "as drawn first: " + tick);
        world.set(SWITCH, LEVER.formatted(true));
        each = () -> {
            if (tick % 500 == 0 && world.state(SWITCH).contains("powered=true")) stores(WOOL, 1);
        };
        asked.clear();
        is(Proof.Verdict.WORKS, "it stored", run(new HerdProof(scene(), sheep(0), harvest, List.of(SWITCH))));
        assertEquals(0, asked(Proof.Act.USE));
    }

    // ---- what comes out of a spawner

    private Proof spawner(Cell floor, List<Cell> chests) {
        return run(new MobProof(scene(), floor, "minecraft:zombie", 6, Box.of(PEN, PEN).grow(4), chests, 100).from(SPAWNER));
    }

    @Test
    void somebodyStandsNearASpawner() {
        each = () -> {
            if (asked(Proof.Act.STAND) == 0) return;
            if (tick % 100 == 0 && living.size() < 6) lives("minecraft:zombie");
            if (tick == 700) stores("minecraft:rotten_flesh", 4);
        };
        is(Proof.Verdict.WORKS, "6 zombies came out of its spawner, and it stored 4 rotten flesh", spawner(GRASS, List.of(CHEST)));
        assertTrue(asked.contains(new Proof.Turn(Proof.Act.STAND, SPAWNER, Map.of())));
        assertEquals(0, asked(Proof.Act.HATCH));
        living.clear();
        is(Proof.Verdict.WORKS, "6 zombies came out of its spawner", spawner(GRASS, List.of()));
        living.clear();
        each = () -> {
            if (tick % 100 == 0 && living.size() < 6) lives("minecraft:zombie");
        };
        is(Proof.Verdict.FAILS, "6 zombies came out of its spawner, and nothing of them came into its chest", spawner(GRASS, List.of(CHEST)));
        cannot = Set.of(Proof.Act.STAND);
        living.clear();
        is(Proof.Verdict.UNSURE, "could not stand near what is at " + SPAWNER.text(), spawner(GRASS, List.of(CHEST)));
    }

    /** Nothing comes out where it is too light, and in a peaceful world. A mob from an egg tells which. */
    @Test
    void aSpawnerThatMakesNothing() {
        is(Proof.Verdict.FAILS, "nothing came out of its spawner in 2 minutes", spawner(GRASS, List.of(CHEST)));
        living.clear();
        stays = false;
        is(Proof.Verdict.UNSURE, "no zombie stays there: the world may be peaceful", spawner(GRASS, List.of(CHEST)));
        cannot = Set.of(Proof.Act.HATCH);
        is(Proof.Verdict.UNSURE, "nobody could tell whether the world is peaceful", spawner(GRASS, List.of(CHEST)));
        is(Proof.Verdict.UNSURE, "nobody could tell whether the world is peaceful", spawner(null, List.of(CHEST)));
    }
}
