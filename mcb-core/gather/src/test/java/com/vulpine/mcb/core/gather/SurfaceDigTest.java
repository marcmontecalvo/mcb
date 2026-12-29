package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Dirt, sand and gravel are taken as a player takes them: from a bank when one is near, else a layer off the top, no pit. */
class SurfaceDigTest {
    private static final String DIRT = "minecraft:dirt";

    private static List<Cell> dug(Wilds wilds) {
        return wilds.broken.values().stream().flatMap(List::stream).toList();
    }

    @Test
    void onFlatGroundALayerComesOffTheTopAndNoPitIsDug() {
        var wilds = new Wilds();
        wilds.body("a", 0, 0);
        wilds.gather(DIRT, 24).run(3_000).print("flat dirt").done();
        assertTrue(wilds.held(DIRT) >= 24, wilds::report);
        assertEquals(List.of(), dug(wilds).stream().filter(c -> c.y() < Wilds.GROUND - 1).toList(), wilds::report);
    }

    @ParameterizedTest
    @ValueSource(strings = {"minecraft:sand", "minecraft:gravel"})
    void whatFallsIsTakenByTheLayerToo(String ground) {
        var wilds = new Wilds();
        wilds.fill(-20, Wilds.GROUND - 4, -20, 20, Wilds.GROUND - 1, 20, ground);
        wilds.body("a", 0, 0);
        wilds.gather(ground, 16).run(3_000).print("flat " + ground).done();
        assertEquals(List.of(), dug(wilds).stream().filter(c -> c.y() < Wilds.GROUND - 1).toList(), wilds::report);
    }

    /** A bank three high begins nine blocks east; the ground the body stands on is left as it is. */
    @Test
    void aBankNearbyIsDugAndTheFlatGroundIsLeft() {
        var wilds = new Wilds((x, z) -> x >= 9 ? 3 : 0);
        wilds.body("a", 0, 0);
        wilds.gather(DIRT, 20).run(3_000).print("bank").done();
        assertEquals(List.of(), dug(wilds).stream().filter(c -> c.x() < 9).toList(), wilds::report);
    }

    /** A bank a long way off is not worth the walk. */
    @Test
    void aBankFarOffIsNotWalkedTo() {
        var wilds = new Wilds((x, z) -> x >= 26 ? 3 : 0);
        wilds.body("a", 0, 0);
        wilds.gather(DIRT, 12).run(3_000).print("bank far off").done();
        assertTrue(dug(wilds).stream().allMatch(c -> Stream.of(c.x(), c.z()).allMatch(d -> Math.abs(d) < 12)), wilds::report);
    }

    @Test
    void twoBodiesOnFlatGroundDigNoPitEither() {
        var wilds = new Wilds();
        wilds.body("a", 0, 0);
        wilds.body("b", 3, 0);
        wilds.gather(DIRT, 40).run(3_000).print("flat dirt two").done();
        assertEquals(List.of(), dug(wilds).stream().filter(c -> c.y() < Wilds.GROUND - 1).toList(), wilds::report);
    }
}
