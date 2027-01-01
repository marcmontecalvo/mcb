package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What may be clicked for a block of a machine, and what no eye sees while it looks the way that takes. */
class ClickedDustTest {
    @Test
    void aBlockGoesOnDustAsOnASign() {
        assertTrue(ClickRules.ghostHolds("minecraft:redstone_wire[east=side,north=none,power=0,south=none,west=side]"));
        assertTrue(ClickRules.ghostHolds("minecraft:oak_sign[rotation=0]"));
        assertTrue(ClickRules.ghostHolds("minecraft:tripwire[attached=false,disarmed=false,east=true,north=false,powered=false,south=false,west=true]"));
        assertFalse(ClickRules.ghostHolds("minecraft:redstone_torch[lit=true]"));
        assertFalse(ClickRules.isDust(null));
    }

    @Test
    void nobodyWhoLooksUpSeesTheTopOfABlock() {
        String down = "minecraft:sticky_piston[extended=false,facing=down]", up = "minecraft:dispenser[facing=up,triggered=false]";
        assertTrue(ClickRules.outOfSight(down, "up"));
        assertFalse(ClickRules.outOfSight(down, "down"));
        assertFalse(ClickRules.outOfSight(down, "north"));
        assertTrue(ClickRules.outOfSight(up, "down"));
        // an observer looks the way the player does
        assertTrue(ClickRules.outOfSight("minecraft:observer[facing=down,powered=false]", "down"));
        assertTrue(ClickRules.outOfSight("minecraft:crafter[crafting=false,orientation=down_north,triggered=false]", "up"));
    }

    @Test
    void whatFacesSidewaysOrNoWayAtAllIsClickedAnywhere() {
        for (String face : new String[] {"up", "down", "east"}) {
            assertEquals(false, ClickRules.outOfSight("minecraft:piston[extended=false,facing=east]", face));
            assertEquals(false, ClickRules.outOfSight("minecraft:stone", face));
            assertEquals(false, ClickRules.outOfSight("minecraft:piston", face));
        }
    }
}
