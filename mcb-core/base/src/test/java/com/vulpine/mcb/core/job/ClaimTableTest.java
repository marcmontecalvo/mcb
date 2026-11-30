package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ClaimTableTest {
    private static final ClaimKey STAND = ClaimKey.stand(new Cell(1, 64, 1));
    private final ClaimTable table = new ClaimTable();

    @Test
    void aFreeKeyCanBeClaimed() {
        assertTrue(table.claim(STAND, "a", 0));
        assertEquals(Optional.of("a"), table.owner(STAND, 0));
    }

    @Test
    void anotherOwnerFailsWhileTheClaimIsLive() {
        table.claim(STAND, "a", 0);
        assertFalse(table.claim(STAND, "b", 99));
        assertTrue(table.heldByOther(STAND, "b", 99));
        assertFalse(table.heldByOther(STAND, "a", 99));
        assertEquals(Optional.of("a"), table.owner(STAND, 99));
    }

    @Test
    void expiryFreesTheKeyAtTheDefaultShortWindow() {
        assertEquals(100, ClaimTable.DEFAULT_TTL);
        table.claim(STAND, "a", 0);
        assertEquals(Optional.empty(), table.owner(STAND, 100));
        assertFalse(table.heldByOther(STAND, "b", 100));
        assertTrue(table.claim(STAND, "b", 100));
        assertEquals(Optional.of("b"), table.owner(STAND, 100));
    }

    @Test
    void claimingAgainByTheOwnerRenews() {
        table.claim(STAND, "a", 0, 10);
        assertTrue(table.claim(STAND, "a", 8, 10));
        assertEquals(Optional.of("a"), table.owner(STAND, 17));
        assertEquals(Optional.empty(), table.owner(STAND, 18));
    }

    @Test
    void renewExtendsByTheClaimsOwnWindow() {
        table.claim(STAND, "a", 0, 20);
        assertTrue(table.renew(STAND, "a", 15));
        assertEquals(Optional.of("a"), table.owner(STAND, 34));
        assertEquals(Optional.empty(), table.owner(STAND, 35));
    }

    @Test
    void renewFailsForANonOwnerOrAnExpiredClaim() {
        table.claim(STAND, "a", 0, 10);
        assertFalse(table.renew(STAND, "b", 5));
        assertFalse(table.renew(STAND, "a", 10));
        assertFalse(table.renew(ClaimKey.zone("north"), "a", 0));
    }

    @Test
    void releaseOnlyByTheOwner() {
        table.claim(STAND, "a", 0);
        assertFalse(table.release(STAND, "b"));
        assertTrue(table.release(STAND, "a"));
        assertFalse(table.release(STAND, "a"));
        assertTrue(table.claim(STAND, "b", 1));
    }

    @Test
    void releaseAllDropsEveryClaimOfAnOwner() {
        table.claim(STAND, "a", 0);
        table.claim(ClaimKey.cell(new Cell(0, 0, 0)), "a", 0);
        table.claim(ClaimKey.zone("z"), "b", 0);
        table.releaseAll("a");
        assertEquals(List.of(), table.keysOf("a", 0));
        assertEquals(List.of(ClaimKey.zone("z")), table.keysOf("b", 0));
    }

    @Test
    void keysOfIsSortedAndSkipsExpired() {
        table.claim(ClaimKey.zone("z"), "a", 0, 50);
        table.claim(ClaimKey.container(new Cell(2, 0, 0)), "a", 0, 10);
        table.claim(ClaimKey.cell(new Cell(1, 0, 0)), "a", 0, 50);
        assertEquals(List.of(ClaimKey.cell(new Cell(1, 0, 0)), ClaimKey.container(new Cell(2, 0, 0)), ClaimKey.zone("z")),
            table.keysOf("a", 5));
        assertEquals(List.of(ClaimKey.cell(new Cell(1, 0, 0)), ClaimKey.zone("z")), table.keysOf("a", 10));
    }

    @Test
    void ofKindListsLiveClaimsOfThatKindWithTheirOwners() {
        ClaimKey far = ClaimKey.stand(new Cell(2, 64, 1));
        table.claim(far, "b", 0, 50);
        table.claim(STAND, "a", 0, 50);
        table.claim(ClaimKey.stand(new Cell(9, 64, 1)), "c", 0, 5);
        table.claim(ClaimKey.cell(new Cell(1, 64, 1)), "a", 0, 50);
        Map<ClaimKey, String> stands = table.ofKind("stand", 5);
        assertEquals(Map.of(STAND, "a", far, "b"), stands);
        assertEquals(List.of(STAND, far), List.copyOf(stands.keySet()));
        assertEquals(Map.of(), table.ofKind("station", 5));
    }

    @Test
    void expirePurgesDeadEntries() {
        table.claim(STAND, "a", 0, 10);
        table.claim(ClaimKey.zone("z"), "a", 0, 50);
        assertEquals(2, table.size());
        table.expire(10);
        assertEquals(1, table.size());
    }

    @Test
    void claimsNeedAPositiveWindowAndAnOwner() {
        assertThrows(IllegalArgumentException.class, () -> table.claim(STAND, "a", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> table.claim(STAND, "", 0));
        assertThrows(NullPointerException.class, () -> table.claim(null, "a", 0));
    }

    @Test
    void keysNameTheirKindAndValue() {
        assertEquals("stand:1,64,1", STAND.toString());
        assertEquals("station:0,1,2", ClaimKey.station(new Cell(0, 1, 2)).toString());
        assertEquals("zone:north", ClaimKey.zone("north").toString());
        assertThrows(IllegalArgumentException.class, () -> new ClaimKey("", "x"));
        assertThrows(IllegalArgumentException.class, () -> new ClaimKey("zone", ""));
    }
}
