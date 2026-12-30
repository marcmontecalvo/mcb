package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.companion.PortalBook.Gate;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PortalBookTest {
    private static final Gate HERE = new Gate(Rig.OVERWORLD, new Cell(100, 64, 0)), THERE = new Gate(Rig.NETHER, new Cell(12, 70, 3));

    private final PortalBook book = new PortalBook();

    private List<Gate> exits(String from, String to) {
        return book.from(from, to).stream().map(PortalBook.Link::to).toList();
    }

    @Test
    void aCrossingIsRememberedBothWays() {
        book.crossed(HERE, THERE);
        assertEquals(List.of(THERE), exits(Rig.OVERWORLD, Rig.NETHER));
        assertEquals(List.of(HERE), exits(Rig.NETHER, Rig.OVERWORLD));
    }

    /** Two portals close together share one on the other side: the way back is what the game did, not what was guessed. */
    @Test
    void whatTheGameDidStandsOverTheGuessOfTheWayBack() {
        Gate second = new Gate(Rig.OVERWORLD, new Cell(160, 64, 0));
        book.crossed(HERE, THERE);
        book.crossed(second, THERE);
        assertEquals(List.of(HERE), exits(Rig.NETHER, Rig.OVERWORLD));
        book.crossed(THERE, second);
        assertEquals(List.of(second), exits(Rig.NETHER, Rig.OVERWORLD));
        assertEquals(2, book.from(Rig.OVERWORLD, Rig.NETHER).size());
    }

    @Test
    void anotherCellOfThePortalIsTheSamePortal() {
        book.crossed(HERE, THERE);
        Gate beside = new Gate(Rig.OVERWORLD, new Cell(100, 64, 1)), other = new Gate(Rig.NETHER, new Cell(40, 70, 3));
        book.crossed(beside, other);
        assertEquals(List.of(other), exits(Rig.OVERWORLD, Rig.NETHER));
    }

    @Test
    void aPortalThatIsGoneIsForgottenAtBothEnds() {
        book.crossed(HERE, THERE);
        book.forget(HERE);
        assertTrue(book.from(Rig.OVERWORLD, Rig.NETHER).isEmpty());
        assertTrue(book.from(Rig.NETHER, Rig.OVERWORLD).isEmpty(), "nobody knows where it leads now");
    }

    @Test
    void itSurvivesARestart() {
        var told = new AtomicInteger();
        book.onChange(told::incrementAndGet);
        book.crossed(HERE, THERE);
        assertEquals(1, told.get());
        book.crossed(HERE, THERE);
        assertEquals(1, told.get(), "nothing new");
        var again = new PortalBook();
        again.load(book.save());
        assertEquals(book.save(), again.save());
        assertEquals(List.of(HERE), again.from(Rig.NETHER, Rig.OVERWORLD).stream().map(PortalBook.Link::to).toList());
    }

    @Test
    void whatCannotBeReadIsSkipped() {
        book.load(Map.of("links", List.of("junk", Map.of("from", Map.of("dimension", Rig.NETHER)))));
        book.load(Map.of());
        assertTrue(book.from(Rig.NETHER, Rig.OVERWORLD).isEmpty());
    }
}
