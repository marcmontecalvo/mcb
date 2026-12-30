package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RouteFeedTest {
    private static Node n(int x, double y, int z) {
        return new Node(x, y, z);
    }

    private static List<Node> line(int count) {
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < count; i++) nodes.add(n(i, 64, 0));
        return nodes;
    }

    private static RoutePlanner.Result result(String status, List<Node> route, RoutePlanner.Edit... steps) {
        return new RoutePlanner.Result(status, route, 10, 100, List.of(steps));
    }

    private static RoutePlanner.Edit edit(Node from, Node to, String kind) {
        return new RoutePlanner.Edit(from, to, List.of(new int[] {to.x(), 64, to.z()}), List.of(), kind, List.of());
    }

    @Test
    void aShortWalkIsOneWindowFromTheStartToTheEnd() {
        RouteFeed feed = new RouteFeed(result("reached", line(5)));
        RouteFeed.Walk w = assertInstanceOf(RouteFeed.Walk.class, feed.next(0));
        assertEquals(0, w.from());
        assertEquals(4, w.to());
        assertEquals(5, w.points().size());
        assertEquals(new Spot(0, 64, 0), w.points().get(0));
        assertEquals(new Spot(4, 64, 0), w.points().get(4));
        assertTrue(feed.reached());
        assertEquals(n(4, 64, 0), feed.last());
    }

    @Test
    void aWindowHoldsAtMostThirtyTwoPointsAndTheNextStartsWhereItEnded() {
        RouteFeed feed = new RouteFeed(result("reached", line(40)));
        RouteFeed.Walk first = assertInstanceOf(RouteFeed.Walk.class, feed.next(0));
        assertEquals(RouteOrder.MAX_POINTS, first.points().size());
        assertEquals(31, first.to());
        RouteFeed.Walk second = assertInstanceOf(RouteFeed.Walk.class, feed.next(first.to()));
        assertEquals(31, second.from());
        assertEquals(39, second.to());
        assertEquals(9, second.points().size());
    }

    @Test
    void aChangeIsCheckedOnlyOnTheEdgesItTouchesFromWhereTheBodyIs() {
        RouteFeed feed = new RouteFeed(result("reached", line(10)));
        List<List<Node>> asked = new ArrayList<>();
        assertEquals("", feed.stale(List.of(new Cell(5, 65, 1)), 2, (a, b) -> asked.add(List.of(a, b))));
        assertEquals(List.of(List.of(n(3, 64, 0), n(4, 64, 0)), List.of(n(4, 64, 0), n(5, 64, 0)),
            List.of(n(5, 64, 0), n(6, 64, 0)), List.of(n(6, 64, 0), n(7, 64, 0))), asked);
        assertEquals("edge", feed.stale(List.of(new Cell(5, 63, 0)), 2, (a, b) -> !b.equals(n(5, 64, 0))));
    }

    @Test
    void anEdgePlannedAsAnEditOrPastOneStillToMakeIsNeverReadLive() {
        RouteFeed feed = new RouteFeed(result("reached", line(10), edit(n(4, 64, 0), n(5, 64, 0), "break")));
        assertEquals("edit", feed.stale(List.of(new Cell(5, 66, 0)), 0, (a, b) -> true), "on the edit");
        assertEquals("edit", feed.stale(List.of(new Cell(8, 66, 0)), 0, (a, b) -> true), "past it");
        assertEquals("", feed.stale(List.of(new Cell(1, 66, 0)), 0, (a, b) -> true), "before it");
        feed.markDone(edit(n(4, 64, 0), n(5, 64, 0), "break"));
        assertEquals("", feed.stale(List.of(new Cell(8, 66, 0)), 5, (a, b) -> true), "past it, once it is made");
    }

    @Test
    void theFirstBrokenEdgeIsWhereTheRouteBreaksAndNothingBrokenIsNull() {
        RouteFeed feed = new RouteFeed(result("reached", line(10)));
        assertEquals(new RouteFeed.Break(4, "edge"),
            feed.firstBreak(List.of(new Cell(5, 63, 0), new Cell(8, 63, 0)), 2, (a, b) -> a.x() < 4 || a.x() > 7));
        assertEquals(null, feed.firstBreak(List.of(new Cell(5, 65, 1)), 2, (a, b) -> true));
        assertEquals(new RouteFeed.Break(-1, "node"), feed.firstBreak(List.of(new Cell(5, 65, 1)), 9, (a, b) -> true));
    }

    @Test
    void aRouteCutAtANodeIsTheWayUpToItAndIsNeitherReachedNorAPartialRoute() {
        Node a = n(1, 64, 0), b = n(2, 64, 0);
        RouteFeed feed = new RouteFeed(result("reached", line(10), edit(a, b, "break"), edit(n(7, 64, 0), n(8, 64, 0), "break")));
        RouteFeed cut = feed.cutAt(5);
        assertEquals(line(6), cut.nodes());
        assertFalse(cut.reached());
        assertFalse(cut.partial(), "walking it to its end must not lower Progress's bar: it was not a partial route accepted by it");
        assertEquals(n(5, 64, 0), cut.last());
        assertInstanceOf(RouteFeed.Edit.class, cut.next(1), "the edit in the way up to it is kept");
        assertInstanceOf(RouteFeed.Walk.class, cut.next(2));
        assertEquals(5, ((RouteFeed.Walk) cut.next(2)).to());
        assertInstanceOf(RouteFeed.End.class, cut.next(5), "the edit past the cut is not in it");
    }

    @Test
    void aChangeAtALoneLastNodeHasNoEdgeToCheck() {
        RouteFeed feed = new RouteFeed(result("reached", line(3)));
        assertEquals("node", feed.stale(List.of(new Cell(2, 64, 1)), 2, (a, b) -> true));
    }

    @Test
    void theLastNodeIsTheEnd() {
        RouteFeed feed = new RouteFeed(result("reached", line(3)));
        assertInstanceOf(RouteFeed.End.class, feed.next(2));
        assertInstanceOf(RouteFeed.End.class, new RouteFeed(result("incomplete", line(1))).next(0));
    }

    @Test
    void aWalkStopsBeforeAnEditEdgeAndTheEditComesNext() {
        List<Node> route = line(6);
        RoutePlanner.Edit cut = edit(route.get(3), route.get(4), "step");
        RouteFeed feed = new RouteFeed(result("reached", route, cut));
        RouteFeed.Walk w = assertInstanceOf(RouteFeed.Walk.class, feed.next(0));
        assertEquals(3, w.to());
        RouteFeed.Edit e = assertInstanceOf(RouteFeed.Edit.class, feed.next(3));
        assertSame(cut, e.edit());
        assertEquals(3, e.from());
    }

    private static void assertSame(Object a, Object b) {
        org.junit.jupiter.api.Assertions.assertSame(a, b);
    }

    @Test
    void aConfirmedEditBecomesAnOrdinaryWalkEdge() {
        List<Node> route = line(6);
        RoutePlanner.Edit cut = edit(route.get(3), route.get(4), "step");
        RouteFeed feed = new RouteFeed(result("reached", route, cut));
        feed.markDone(cut);
        RouteFeed.Walk w = assertInstanceOf(RouteFeed.Walk.class, feed.next(0));
        assertEquals(5, w.to());
    }

    @Test
    void aWalkThatStartsRightAtAnEditAskedForTheEdit() {
        List<Node> route = line(3);
        RouteFeed feed = new RouteFeed(result("reached", route, edit(route.get(0), route.get(1), "step")));
        assertInstanceOf(RouteFeed.Edit.class, feed.next(0));
    }

    @Test
    void aLevelStraightGapIsAJump() {
        List<Node> route = List.of(n(0, 64, 0), n(1, 64, 0), n(3, 64, 0), n(4, 64, 0), n(4, 64, 3));
        RouteFeed feed = new RouteFeed(result("reached", route));
        assertEquals(1, ((RouteFeed.Walk) feed.next(0)).to());
        RouteFeed.Jump j = assertInstanceOf(RouteFeed.Jump.class, feed.next(1));
        assertEquals(new Spot(1, 64, 0), j.source());
        assertEquals(new Spot(3, 64, 0), j.target());
        assertEquals(1, j.from());
        RouteFeed.Walk after = assertInstanceOf(RouteFeed.Walk.class, feed.next(2));
        assertEquals(3, after.to());
        assertInstanceOf(RouteFeed.Jump.class, feed.next(3));
    }

    @Test
    void verticalClimbAndSwimEdgesAreOrdinary() {
        List<Node> route = List.of(n(0, 64, 0), n(0, 65, 0), n(0, 66, 0), n(1, 66, 0), n(1, 65, 0));
        RouteFeed.Walk w = assertInstanceOf(RouteFeed.Walk.class, new RouteFeed(result("reached", route)).next(0));
        assertEquals(4, w.to());
    }

    @Test
    void slabHeightsKeepTheirFractionInTheSpots() {
        RouteFeed.Walk w = assertInstanceOf(RouteFeed.Walk.class,
            new RouteFeed(result("reached", List.of(n(0, 64.5, 0), n(1, 65, 0)))).next(0));
        assertEquals(new Spot(0, 64.5, 0), w.points().get(0));
    }

    @Test
    void anEdgeNoMotorCanFollowIsReportedNotSkipped() {
        RouteFeed feed = new RouteFeed(result("reached", List.of(n(0, 64, 0), n(5, 64, 0))));
        RouteFeed.Unfollowable u = assertInstanceOf(RouteFeed.Unfollowable.class, feed.next(0));
        assertEquals(n(0, 64, 0), u.a());
        assertEquals(n(5, 64, 0), u.b());
        assertEquals(0, u.from());
        RouteFeed tallRise = new RouteFeed(result("reached", List.of(n(0, 64, 0), n(0, 66, 0))));
        assertInstanceOf(RouteFeed.Unfollowable.class, tallRise.next(0));
    }

    @Test
    void aStraightDropOffALadderIsWalkedNotReported() {
        // RoutePlanner.letGo: drop off the bottom rung to the floor below; RouteMotor follows it.
        RouteFeed deepDrop = new RouteFeed(result("reached", List.of(n(0, 64, 0), n(0, 61, 0))));
        RouteFeed.Walk drop = assertInstanceOf(RouteFeed.Walk.class, deepDrop.next(0));
        assertEquals(1, drop.to());
        List<Node> route = List.of(n(0, 64, 0), n(1, 64, 0), n(2, 64, 0), n(2, 61, 0), n(3, 61, 0));
        RouteFeed.Walk w = assertInstanceOf(RouteFeed.Walk.class, new RouteFeed(result("reached", route)).next(0));
        assertEquals(4, w.to());
    }

    @Test
    void aWindowEndsBeforeAnUnfollowableEdgeAndThatEdgeIsReportedNext() {
        List<Node> route = List.of(n(0, 64, 0), n(1, 64, 0), n(2, 64, 0), n(2, 66, 0), n(3, 66, 0));
        RouteFeed feed = new RouteFeed(result("reached", route));
        RouteFeed.Walk w = assertInstanceOf(RouteFeed.Walk.class, feed.next(0));
        assertEquals(2, w.to());
        RouteFeed.Unfollowable u = assertInstanceOf(RouteFeed.Unfollowable.class, feed.next(2));
        assertEquals(n(2, 64, 0), u.a());
        assertEquals(n(2, 66, 0), u.b());
        assertEquals(2, u.from());
    }

    @Test
    void nodesAreReadableByIndex() {
        RouteFeed feed = new RouteFeed(result("reached", line(3)));
        assertEquals(line(3), feed.nodes());
        assertEquals(n(2, 64, 0), feed.node(2));
    }

    @Test
    void locateFindsTheExactNodeThenTheColumnWithinAFewTenths() {
        List<Node> route = List.of(n(0, 64, 0), n(1, 64.5, 0), n(2, 65, 0));
        RouteFeed feed = new RouteFeed(result("reached", route));
        assertEquals(1, feed.locate(n(1, 64.5, 0)));
        assertEquals(1, feed.locate(n(1, 64.0, 0)));
        assertEquals(1, feed.locate(n(1, 64.0 + 0.09375, 0)));
        assertEquals(2, feed.locate(n(2, 65.5, 0)));
        assertEquals(-1, feed.locate(n(1, 66, 0)));
        assertEquals(-1, feed.locate(n(7, 64, 0)));
    }

    @Test
    void aFloatingBodyIsStillOnTheWaterNodeItBobsAbout() {
        RouteFeed feed = new RouteFeed(result("reached", List.of(n(0, 61, 0), n(1, 61, 0), n(2, 64, 0))));
        assertEquals(0, feed.locateAfloat(n(0, 63.015625, 0), n -> n.y() < 63));
        assertEquals(1, feed.locateAfloat(n(1, 60, 0), n -> n.y() < 63));
        assertEquals(-1, feed.locateAfloat(n(1, 64, 0), n -> n.y() < 63), "too high to be a bob");
        assertEquals(-1, feed.locateAfloat(n(2, 65, 0), n -> n.y() < 63), "falling past dry ground");
        assertEquals(-1, feed.locateAfloat(n(7, 61, 0), n -> true));
    }

    @Test
    void afterARideTheRouteGoesOnFromItsNodeOrACellUnderIt() {
        RouteFeed feed = new RouteFeed(result("reached", line(10)));
        assertEquals(4, feed.beside(4, new Cell(4, 64, 0)));
        assertEquals(4, feed.beside(4, new Cell(4, 63, 0)));
        assertEquals(-1, feed.beside(4, new Cell(4, 62, 0)));
        assertEquals(-1, feed.beside(4, new Cell(4, 65, 0)));
        assertEquals(-1, feed.beside(4, new Cell(4, 64, 1)));
    }

    @Test
    void aChangedCellAheadOfTheBodyIsDetectedAndOneBehindIsNot() {
        RouteFeed feed = new RouteFeed(result("reached", line(10)));
        assertTrue(feed.ahead(new Cell(6, 64, 0), 4));
        assertTrue(feed.ahead(new Cell(6, 66, 1), 4), "head room two above and a column beside");
        assertTrue(feed.ahead(new Cell(6, 63, -1), 4), "the floor under it");
        assertFalse(feed.ahead(new Cell(1, 64, 0), 4), "behind the body");
        assertFalse(feed.ahead(new Cell(6, 67, 0), 4), "above the head room");
        assertFalse(feed.ahead(new Cell(6, 62, 0), 4), "below the floor");
        assertFalse(feed.ahead(new Cell(6, 64, 2), 4), "two columns off");
        assertTrue(feed.ahead(new Cell(4, 64, 0), 4), "the node the body is at");
        assertTrue(feed.ahead(new Cell(9, 64, 0), 9));
        assertFalse(feed.ahead(new Cell(9, 64, 0), 10));
    }

    @Test
    void anUnreachedRouteReportsItsStatus() {
        RouteFeed feed = new RouteFeed(result("segment", line(3)));
        assertFalse(feed.reached());
    }

    @Test
    void anEditStillToMakeAheadIsKnownUntilItIsMadeOrPassed() {
        List<Node> route = line(8);
        RoutePlanner.Edit cut = edit(route.get(4), route.get(5), "break");
        RouteFeed feed = new RouteFeed(result("incomplete", route, cut));
        assertTrue(feed.editsFrom(0), "the cut at 4..5 lies ahead");
        assertTrue(feed.editsFrom(4));
        assertFalse(feed.editsFrom(5), "past it");
        feed.markDone(cut);
        assertFalse(feed.editsFrom(0), "made: the edge is walked like any other");
    }

    @Test
    void aRouteCutShortKeepsTheEditsItMadeAsMade() {
        List<Node> route = line(10);
        RoutePlanner.Edit cut = edit(route.get(2), route.get(3), "break");
        RouteFeed feed = new RouteFeed(result("reached", route, cut));
        feed.markDone(cut);
        RouteFeed kept = feed.cutAt(6);
        assertEquals(7, kept.nodes().size());
        assertFalse(kept.editsFrom(0), "the cut made before the route was shortened is not made again");
        assertInstanceOf(RouteFeed.Walk.class, kept.next(2));
        assertFalse(kept.reached());
        assertFalse(kept.partial());
    }
}
