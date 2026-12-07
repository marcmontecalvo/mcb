package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.vulpine.mcb.core.body.Action;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A body afloat in a swamp pond, under vines that hang to the water from the oak canopy, swims ashore as a player
 * would. House-large run 20261207T031405937820Z: the body floated at (-22.60, 62.2..62.8, 77.27), its head in a vine,
 * and every walk from there ended unreachable boxed_in after 5 nodes; the restock errand stalled and the details
 * phase never finished. The terrain is that run's map (x -29..-17, z 70..83, y 60..67).
 */
class SwampVineStartTest {
    private static final int X0 = -29, Z0 = 70, Y_TOP = 67;
    private static final Map<Character, String> STATES = Map.of(
        'd', "minecraft:dirt", 'c', "minecraft:clay", '~', "minecraft:water[level=0]", 'w', "minecraft:seagrass",
        'L', "minecraft:oak_log[axis=y]", '*', "minecraft:oak_leaves[distance=1,persistent=false]",
        'o', "minecraft:lily_pad");
    private static final String[][] LAYERS = {
        // y=67
        {".............", ".............", ".............", ".S..S...*****", "*****...*****", "******..*****", "******..***L*", "**L***..*****", "******W.*****", "******...****", "*****.SS.....", "..E*****S....", ".E*******W...", "..*******W..."},
        // y=66
        {".............", ".............", ".............", "SSS.S...S****", "*****...*****", "******..*****", "******..***L*", "**L***W.*****", "******WE*****", "******..E****", "*****NSS.....", "..N.N...S....", ".E.......W...", ".........W..."},
        // y=65
        {".............", ".............", ".............", "SSS.S...S....", ".............", ".............", "...........L.", "..L...W......", "......WE.....", "........E....", ".....NSS.....", "..N.N...S....", ".E.......W...", ".........W..."},
        // y=64
        {".............", ".............", ".............", "SSS.S...S....", ".............", ".............", "...........L.", "..L...W......", "......WE.....", "........E....", ".....NSS.....", "..N.N...S....", ".E.......W...", ".........W..."},
        // y=63
        {"..o....dddddd", ".......dddddd", ".......dddddd", "SSS.S...S....", ".............", ".............", "...........L.", "..L...W......", ".....oWE.....", "o.......E....", ".....N.......", "..N.N...S....", "........o....", ".........W..."},
        // y=62
        {"~~~~~wwdddddd", "~~~~w~wdddddd", "~~~~~~~dddddd", "~~~~~~~w~~~~~", "~~~~~w~w~~~~~", "~~~~~~~~~~~~~", "~~~~~~~~~~~L~", "~~L~~~~~~~~~~", "~~~~~~~~~~~~~", "~~~~~~~~~~~~~", "~~~~~~~~~~~~~", "~~~~~~~~~~~~~", "~~~~~~~~~~~~~", "~~~~~~~~~~~~~"},
        // y=61
        {"~~~~~wwddLLdd", "~~~~w~wdddLLd", "d~w~~~~dddddd", "dd~~ww~w~~~~~", "ddd~~www~~~~~", "ddd~~~~~~~~~~", "dddd~~~~~~~L~", "dddd~~~~~~~~~", "dddd~~~~~~~~~", "ddd~~~~~~~~~~", "ddd~~~~~~~~~~", "ddd~~~~~~~~~~", "~~~~~~~~~~~~~", "~~~~~~~~~~~~~"},
        // y=60
        {"ddddddddddddd", "ddddddcdddddd", "ddddcccccdddd", "ddddcccccdddd", "dddcccccccddd", "ddddcccccdddd", "ddddcccccdddd", "ddddddcdddddd", "ddddddddddddd", "ddddddddddddd", "ddddddddddddd", "ddddddddddddd", "ddddddddddddd", "ddddddddddddd"},
    };

    private static NavRig swamp() {
        NavRig rig = NavRig.walking();
        for (int layer = 0; layer < LAYERS.length; layer++) {
            int y = Y_TOP - layer;
            for (int dz = 0; dz < LAYERS[layer].length; dz++) {
                String row = LAYERS[layer][dz];
                for (int dx = 0; dx < row.length(); dx++) {
                    String state = state(row.charAt(dx));
                    if (state != null) rig.block(X0 + dx, y, Z0 + dz, state);
                }
            }
        }
        rig.floor(-29, -17, 70, 83, 60); // under the pond bed
        return rig;
    }

    /** A vine hangs on one face, named by its letter; the rest from {@link #STATES}; air is null. */
    private static String state(char c) {
        String face = switch (c) {
            case 'N' -> "north";
            case 'E' -> "east";
            case 'S' -> "south";
            case 'W' -> "west";
            default -> null;
        };
        if (face != null) {
            return "minecraft:vine[east=" + face.equals("east") + ",north=" + face.equals("north") + ",south="
                + face.equals("south") + ",up=false,west=" + face.equals("west") + "]";
        }
        return STATES.get(c);
    }

    @Test
    void underHangingVinesTheBodySwimsAshore() {
        NavRig rig = swamp();
        rig.body.at(-22.60, 62.5, 77.27).onGround(false).condition(FakeBody.WET);
        GoToAction walk = rig.goTo(NavRig.standOn(-19, 64, 71));
        rig.run(walk, 2400);
        assertFalse(walk.boxedIn(), walk.detail());
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }
}
