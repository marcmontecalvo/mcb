package com.vulpine.mcb.core.arena.standings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.arena.plan.PlanLimits;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PaletteTest {
    @Test
    void aTeamNamedForAColourWearsIt() {
        assertEquals("red", Palette.teamColor("red", 1));
        assertEquals("blue", Palette.teamColor("blue", 0));
        assertEquals("light_purple", Palette.teamColor("Light_Purple", 5), "case does not matter");
    }

    @Test
    void everyArenaTeamWearsItsOwnColourWhereverItSits() {
        var want = Map.of("red", "red", "blue", "blue", "green", "green", "yellow", "yellow", "purple", "light_purple",
                "aqua", "aqua", "orange", "gold", "white", "white");
        assertEquals(want.keySet(), Set.copyOf(PlanLimits.TEAM_NAMES));
        for (String team : PlanLimits.TEAM_NAMES) {
            for (int place = 0; place < PlanLimits.MAX_TEAMS; place++) {
                assertEquals(want.get(team), Palette.teamColor(team, place), team + " in place " + place);
                assertEquals(want.get(team), Palette.nameTag(team, place).badgeColor());
            }
        }
        assertEquals(PlanLimits.TEAM_NAMES.size(), Set.copyOf(want.values()).size(), "no two teams share a colour");
    }

    @Test
    void otherTeamsTakeTheirPlaceInThePalette() {
        assertTrue(Palette.COLORS.contains(Palette.teamColor("alpha", 0)));
        assertNotEquals(Palette.teamColor("alpha", 0), Palette.teamColor("beta", 1));
        assertEquals(Palette.teamColor("alpha", 0), Palette.teamColor("alpha", 8), "the palette wraps at eight");
        assertEquals(Palette.teamColor("alpha", 7), Palette.teamColor("alpha", -1), "a negative place wraps too");
    }

    @Test
    void aNameTagIsASquareInTheTeamColourAndTheNameKeepsItsOwn() {
        var red = Palette.nameTag("red", 0);
        assertEquals("■ ", red.badge());
        assertEquals("red", red.badgeColor());
        assertEquals("reset", red.nameColor());
        var blue = Palette.nameTag("blue", 1);
        assertEquals("blue", blue.badgeColor());
        assertEquals(red.badge(), blue.badge());
        assertEquals(Palette.teamColor("alpha", 2), Palette.nameTag("alpha", 2).badgeColor());
    }

    @Test
    void titleCapitalisesTheFirstLetterOnly() {
        assertEquals("Red", Palette.title("red"));
        assertEquals("RED", Palette.title("RED"));
        assertEquals("", Palette.title(""));
    }

    @Test
    void healthFiguresAreATenthWithoutATrailingZero() {
        assertEquals("7", Palette.fmt(7.0));
        assertEquals("7.3", Palette.fmt(7.25));
        assertEquals("0", Palette.fmt(0));
        assertEquals(7.3, Palette.tenth(7.25));
        assertEquals(0.0, Palette.tenth(0.04));
    }

    @Test
    void sidedGamesAreTeamsAndRace() {
        assertTrue(Palette.sided("teams") && Palette.sided("race"));
        assertTrue(!Palette.sided("waves"));
    }
}
