package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CrowdTest {
    private final ClaimTable claims = new ClaimTable();
    private final Cell around = new Cell(0, 64, 0);

    private static Entity entity(String type, double x, double y, double z) {
        return new Entity("u-" + type + x, type, x, y, z, 0.6, 1.8, null, false, false);
    }

    private Crowd crowd(Entity... entities) {
        return Crowd.of(List.of(entities), claims, "me", 10, around);
    }

    private static long key(int x, int y, int z) {
        return RoutePlanner.key(x, y, z);
    }

    @Test
    void aStandingBodyOccupiesItsFeetAndHeadCells() {
        Crowd c = crowd(entity("minecraft:player", 3.5, 64, 2.5));
        assertEquals(Set.of(new Cell(3, 64, 2), new Cell(3, 65, 2)), c.occupied());
    }

    @Test
    void anEntityOnABlockLineOccupiesBothColumns() {
        Crowd c = crowd(entity("minecraft:cow", 3.0, 64, 2.5));
        assertEquals(Set.of(new Cell(2, 64, 2), new Cell(3, 64, 2), new Cell(2, 65, 2), new Cell(3, 65, 2)), c.occupied());
    }

    @Test
    void hostilesAreTheReflexsBusinessNotACrowdCost() {
        Crowd c = crowd(entity("minecraft:zombie", 3.5, 64, 2.5), entity("minecraft:creeper", 5.5, 64, 2.5));
        assertTrue(c.occupied().isEmpty());
        assertTrue(c.stanceCosts().isEmpty());
        assertFalse(c.blocks(new Node(2, 64, 2), new Node(4, 64, 2)));
    }

    @Test
    void everyStanceWhoseFeetOrHeadWouldBeInsideTheBodyCostsForty() {
        Crowd c = crowd(entity("minecraft:player", 3.5, 64, 2.5));
        assertEquals(Map.of(key(3, 63, 2), 40.0, key(3, 64, 2), 40.0, key(3, 65, 2), 40.0), c.stanceCosts());
    }

    @Test
    void aClaimedStandCostsTwentyAndOnlyWhenAnotherBodyHoldsIt() {
        claims.claim(ClaimKey.stand(new Cell(2, 64, 1)), "other", 5);
        claims.claim(ClaimKey.stand(new Cell(4, 64, 1)), "me", 5);
        Crowd c = crowd();
        assertEquals(Set.of(new Cell(2, 64, 1)), c.claimed());
        assertEquals(Map.of(key(2, 64, 1), 20.0), c.stanceCosts());
    }

    @Test
    void anExpiredClaimIsNotACost() {
        claims.claim(ClaimKey.stand(new Cell(2, 64, 1)), "other", 5);
        assertTrue(Crowd.of(List.of(), claims, "me", 5 + ClaimTable.DEFAULT_TTL, around).claimed().isEmpty());
    }

    @Test
    void claimsOutsideTheNeighbourhoodAreIgnored() {
        claims.claim(ClaimKey.stand(new Cell(17, 64, 0)), "other", 5);
        claims.claim(ClaimKey.stand(new Cell(0, 69, 0)), "other", 5);
        claims.claim(ClaimKey.stand(new Cell(16, 68, -16)), "other", 5);
        assertEquals(Set.of(new Cell(16, 68, -16)), crowd().claimed());
    }

    @Test
    void everyStandAnotherBodyClaimedIsKnownHoweverFar() {
        claims.claim(ClaimKey.stand(new Cell(170, 64, 0)), "other", 5);
        claims.claim(ClaimKey.stand(new Cell(1, 64, 0)), "me", 5);
        assertEquals(Set.of(new Cell(170, 64, 0)), Crowd.claims(claims, "me", 10));
    }

    @Test
    void aBodyStandingOnAClaimedCellPaysTheLargerCost() {
        claims.claim(ClaimKey.stand(new Cell(3, 64, 2)), "other", 5);
        Crowd c = crowd(entity("minecraft:player", 3.5, 64, 2.5));
        assertEquals(40.0, c.stanceCosts().get(key(3, 64, 2)));
        assertEquals(40.0, c.stanceCosts().get(key(3, 63, 2)));
    }

    @Test
    void aBodyIsACostNotAWall() {
        // A corridor another bot merely crosses stays usable: the cost is finite and small beside a detour of any length.
        Crowd c = crowd(entity("minecraft:player", 3.5, 64, 2.5));
        assertTrue(c.stanceCosts().values().stream().allMatch(v -> v > 0 && v < 100));
    }

    @Test
    void blocksTellsABodyInTheWayFromABadEdge() {
        Crowd c = crowd(entity("minecraft:player", 3.5, 64, 0.5));
        assertTrue(c.blocks(new Node(2, 64, 0), new Node(4, 64, 0)), "on the line");
        assertFalse(c.blocks(new Node(2, 64, 1), new Node(4, 64, 1)), "the next lane over has room to pass");
        assertFalse(c.blocks(new Node(2, 64, 3), new Node(4, 64, 3)), "well clear");
        assertFalse(c.blocks(new Node(2, 70, 0), new Node(4, 70, 0)), "far above");
        assertFalse(c.blocks(new Node(8, 64, 0), new Node(9, 64, 0)), "past the end");
    }

    @Test
    void theSweptBoxCoversTheHeightOfAClimb() {
        Crowd c = crowd(entity("minecraft:player", 3.5, 66, 0.5));
        assertTrue(c.blocks(new Node(3, 64, 0), new Node(3, 65, 0)));
        assertFalse(c.blocks(new Node(3, 60, 0), new Node(3, 61, 0)));
    }

    @Test
    void noEntitiesMeansNoCosts() {
        Crowd c = crowd();
        assertTrue(c.stanceCosts().isEmpty());
        assertTrue(c.occupied().isEmpty());
        assertTrue(c.claimed().isEmpty());
        assertFalse(c.blocks(new Node(0, 64, 0), new Node(1, 64, 0)));
    }
}
