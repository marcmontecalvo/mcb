package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.job.Rendezvous.Leg;
import com.vulpine.mcb.core.job.Rendezvous.Meet;
import com.vulpine.mcb.core.job.Rendezvous.Side;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The record two stops meet through: legs, the meeting point, suck-backs and how it ends. */
class RendezvousTest {
    private final HandoffRendezvous r = new HandoffRendezvous("h1", "giver", "taker", Meet.AT_GIVER);

    @Test
    void itStartsWithBothSidesWaitingAndNothingNamed() {
        assertEquals("h1", r.id());
        assertEquals("giver", r.giver());
        assertEquals("taker", r.receiver());
        assertEquals(Meet.AT_GIVER, r.meet());
        assertEquals(Leg.WAITING, r.leg(Side.GIVER));
        assertEquals(Leg.WAITING, r.leg(Side.RECEIVER));
        assertNull(r.point());
        assertNull(r.landed());
        assertEquals(Map.of(), r.items());
        assertEquals(0, r.suckbacks());
        assertFalse(r.ended());
        assertEquals("", r.reason());
    }

    @Test
    void eachSideMovesItsOwnLegAndTheStayingSideNamesThePoint() {
        r.advance(Side.GIVER, Leg.READY);
        r.advance(Side.RECEIVER, Leg.COMING);
        assertEquals(Leg.READY, r.leg(Side.GIVER));
        assertEquals(Leg.COMING, r.leg(Side.RECEIVER));
        r.meetAt(new Cell(4, 64, 4));
        assertEquals(new Cell(4, 64, 4), r.point());
        r.place(Side.RECEIVER, new Cell(6, 64, 4));
        assertEquals(new Cell(6, 64, 4), r.place(Side.RECEIVER));
        assertNull(r.place(Side.GIVER));
        r.offer(Map.of("minecraft:bread", 4));
        assertEquals(Map.of("minecraft:bread", 4), r.items());
        assertThrows(UnsupportedOperationException.class, () -> r.items().put("x", 1), "a copy nobody else changes");
    }

    @Test
    void theFirstReasonEndsItForBothAndLegsNeverMoveAfter() {
        r.advance(Side.GIVER, Leg.READY);
        r.end("no_pickup");
        assertTrue(r.ended());
        assertEquals("no_pickup", r.reason());
        r.end("receiver_busy");
        assertEquals("no_pickup", r.reason(), "the first reason stands");
        r.advance(Side.RECEIVER, Leg.READY);
        assertEquals(Leg.WAITING, r.leg(Side.RECEIVER), "a leg never moves once it ended");
        r.suckedBack(new Cell(1, 64, 1));
        assertEquals(0, r.suckbacks(), "nor does it count");
    }

    @Test
    void endingWithNoReasonIsDoneAndStaysEnded() {
        r.end("");
        assertTrue(r.ended());
        assertEquals("", r.reason());
        r.end("late");
        assertEquals("", r.reason());
    }

    @Test
    void theFirstSuckBackSendsBothSidesToRepositionAndTheSecondEndsIt() {
        r.advance(Side.GIVER, Leg.THROWN);
        r.advance(Side.RECEIVER, Leg.THROWN);
        r.suckedBack(new Cell(5, 64, 0));
        assertEquals(1, r.suckbacks());
        assertEquals(new Cell(5, 64, 0), r.landed());
        assertEquals(Leg.REPOSITION, r.leg(Side.GIVER));
        assertEquals(Leg.REPOSITION, r.leg(Side.RECEIVER));
        assertFalse(r.ended());
        r.advance(Side.GIVER, Leg.READY);
        r.advance(Side.RECEIVER, Leg.READY);
        r.suckedBack(new Cell(6, 64, 0));
        assertEquals(2, r.suckbacks());
        assertTrue(r.ended());
        assertEquals("sucked_back", r.reason());
    }

    @Test
    void landedIsWhereTheLastThrowLanded() {
        r.landed(new Cell(2, 64, 2));
        assertEquals(new Cell(2, 64, 2), r.landed());
    }

    @Test
    void aMeetingPointIsPickedByWhatAPlayerWouldDo() {
        assertEquals(Meet.AT_GIVER, HandoffRendezvous.meetFor("food", false, false), "the hungry one walks over");
        assertEquals(Meet.AT_GIVER, HandoffRendezvous.meetFor("food", true, false), "even to a giver with nothing to do");
        assertEquals(Meet.AT_RECEIVER, HandoffRendezvous.meetFor("materials", false, false), "the giver comes to a builder at work");
        assertEquals(Meet.AT_GIVER, HandoffRendezvous.meetFor("materials", false, true), "a receiver with nothing to do walks over");
        assertEquals(Meet.AT_RECEIVER, HandoffRendezvous.meetFor("materials", true, true), "both free: the giver comes");
        assertEquals(Meet.AT_GIVER, HandoffRendezvous.meetFor("food", false, true), "food stays AT_GIVER whoever is idle");
    }
}
