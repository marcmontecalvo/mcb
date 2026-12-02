package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** How the bodies seated on a deposit share it: by side, and where a body that joins comes in. */
class DepositTest {
    private final GatherRig rig = new GatherRig();
    private final DepositBook book = new DepositBook(rig.pack, () -> rig.world,
        new Wants(new GatherPlanner(rig.pack)::members), cell -> false, () -> null);
    private final Map<Cell, String> claims = new LinkedHashMap<>();
    private final Map<String, Set<Cell>> rejected = new LinkedHashMap<>();

    private static Cell x(int x) { return new Cell(x, 70, 0); }

    private static List<Cell> from(int from, int to) { return IntStream.rangeClosed(from, to).mapToObj(DepositTest::x).toList(); }

    /** An iron vein in a line from x 0. */
    private Deposit vein(int length) {
        for (int i = 0; i < length; i++) rig.put(i, 70, 0, "minecraft:iron_ore");
        return book.note(x(0)).orElseThrow();
    }

    private List<Cell> side(Deposit deposit, String body) {
        Function<String, Set<Cell>> no = b -> rejected.getOrDefault(b, Set.of());
        return deposit.side(body, no, c -> Optional.ofNullable(claims.get(c)));
    }

    private Optional<Cell> entry(Deposit deposit, String body, Cell stands) {
        return deposit.entry(body, stands, rejected.getOrDefault(body, Set.of()), c -> Optional.ofNullable(claims.get(c)));
    }

    @Test
    void eachCellGoesToTheNearestAnchor() {
        var vein = vein(12);
        vein.seat("b0", x(0));
        vein.seat("b1", x(11));
        assertEquals(from(0, 5), side(vein, "b0"));
        assertEquals(from(6, 11), side(vein, "b1"));
    }

    @Test
    void aTieGoesToTheLowerBody() {
        var vein = vein(5);
        vein.seat("b1", x(0));
        vein.seat("b0", x(4));
        assertEquals(from(2, 4), side(vein, "b0"));
        assertEquals(from(0, 1), side(vein, "b1"));
    }

    @Test
    void aSoleSeatHasAllOfItAndWhoIsNotSeatedHasNone() {
        var vein = vein(4);
        vein.seat("b0", x(2));
        assertEquals(from(0, 3), side(vein, "b0"));
        assertEquals(List.of(), side(vein, "b1"));
    }

    @Test
    void sidesFollowTheAnchorsAsTheyMove() {
        var vein = vein(10);
        vein.seat("b0", x(0));
        vein.seat("b1", x(9));
        vein.seat("b1", x(2));
        assertEquals(from(0, 1), side(vein, "b0"));
        assertEquals(from(2, 9), side(vein, "b1"));
    }

    @Test
    void whatABodyRejectedGoesToTheNextNearest() {
        var vein = vein(6);
        vein.seat("b0", x(0));
        vein.seat("b1", x(5));
        rejected.put("b0", Set.of(x(1)));
        assertEquals(List.of(x(0), x(2)), side(vein, "b0"));
        assertEquals(List.of(x(1), x(3), x(4), x(5)), side(vein, "b1"));
        rejected.put("b1", Set.of(x(1)));
        assertEquals(List.of(x(3), x(4), x(5)), side(vein, "b1"), "nobody's while both have given it up");
    }

    @Test
    void cellsAnotherHoldsAClaimOnAreInNoOtherSide() {
        var vein = vein(6);
        vein.seat("b0", x(0));
        vein.seat("b1", x(5));
        claims.put(x(2), "b1");
        claims.put(x(4), "someone-else");
        assertEquals(List.of(x(0), x(1)), side(vein, "b0"));
        assertEquals(List.of(x(2), x(3), x(5)), side(vein, "b1"), "what a body walks to stays its own");
    }

    @Test
    void aSideIsOfWorkableCellsOnly() {
        var vein = vein(4);
        vein.seat("b0", x(0));
        rig.put(3, 71, 0, "minecraft:water");
        rig.world.set(x(1), "minecraft:air");
        assertEquals(List.of(x(0), x(2)), side(vein, "b0"));
    }

    @Test
    void aJoinerComesInFromTheOtherEnd() {
        var vein = vein(12);
        vein.seat("b0", x(0));
        claims.put(x(0), "b0");
        assertEquals(Optional.of(x(11)), entry(vein, "b1", new Cell(5, 70, 6)), "from beside the middle");
        assertEquals(Optional.of(x(11)), entry(vein, "b1", new Cell(0, 70, 3)), "from beside the one digging");
        assertEquals(Optional.of(x(11)), entry(vein, "b1", new Cell(-5, 70, 0)), "from beyond the one digging");
        assertEquals(Optional.of(x(11)), entry(vein, "b1", new Cell(20, 70, 0)), "from beyond the free end");
    }

    @Test
    void aJoinerComesInAtNoCellThatIsClaimedOrThatItGaveUp() {
        var vein = vein(6);
        vein.seat("b0", x(0));
        claims.put(x(5), "b0");
        rejected.put("b1", Set.of(x(4)));
        assertEquals(Optional.of(x(3)), entry(vein, "b1", new Cell(8, 70, 0)));
        for (int i = 0; i < 6; i++) claims.put(x(i), "b0");
        assertEquals(Optional.empty(), entry(vein, "b1", new Cell(8, 70, 0)));
    }

    @Test
    void theFirstOnADepositComesInAtItsNearestCell() {
        var vein = vein(6);
        assertEquals(Optional.of(x(5)), entry(vein, "b0", new Cell(9, 70, 1)));
        vein.seat("b0", x(5));
        assertEquals(Optional.of(x(0)), entry(vein, "b0", new Cell(-3, 70, 0)), "its own anchor does not count against it");
    }
}
