package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.WindLift.Method;
import com.vulpine.mcb.core.body.FightOrder.Lift;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The table of how high a wind charge lifts a body, committed from the live measurement. */
class WindLiftTest {
    /** A fixed table: the committed one changes whenever the measurement is rerun. */
    static WindLift fixture() {
        try (InputStream in = WindLiftTest.class.getResourceAsStream("wind_lift_fixture.json")) {
            return WindLift.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void theFixtureReadsEveryMethodAndTheCooldown() {
        WindLift table = fixture();
        assertTrue(table.measured());
        assertEquals(8, table.cooldownTicks());
        assertEquals(5.0, table.peak(Method.STAND), 1e-9);
        assertEquals(7.0, table.peak(Method.JUMP), 1e-9);
        assertEquals(7.5, table.peak(Method.SPRINT_JUMP), 1e-9);
    }

    @Test
    void aSmashsLiftNamesItsLaunch() {
        assertEquals(Method.JUMP, Method.of(Lift.WIND));
        assertEquals(Method.STAND, Method.of(Lift.WIND_STAND));
        assertEquals(7.0, fixture().peak(Lift.WIND), 1e-9);
        assertEquals(5.0, fixture().peak(Lift.WIND_STAND), 1e-9);
    }


    @Test
    void theCommittedTableComesFromLiveThrows() {
        WindLift committed = WindLift.vanilla();
        assertTrue(committed.measured(), "scripts/combat-trial.py --measure wind-lift writes the table");
        for (Method m : Method.values()) assertTrue(committed.peak(m) > 1.5, m + " lifts past the smash's minimum fall");
        assertTrue(committed.peak(Method.JUMP) > committed.peak(Method.STAND), "a jump adds to the burst");
        assertTrue(committed.cooldownTicks() > 0);
    }

    @Test
    void aTableMissingAMethodIsRefused() {
        String json = "{\"measured\":true,\"cooldown_ticks\":10,\"peaks\":{\"stand\":5,\"jump\":6}}";
        assertThrows(IllegalArgumentException.class, () -> WindLift.parse(json));
    }

    @Test
    void aPeakThatIsNotPositiveIsRefused() {
        String json = "{\"measured\":true,\"cooldown_ticks\":10,\"peaks\":{\"stand\":5,\"jump\":0,\"sprint_jump\":6}}";
        assertThrows(IllegalArgumentException.class, () -> WindLift.parse(json));
    }

    @Test
    void aNegativeCooldownIsRefused() {
        String json = "{\"measured\":true,\"cooldown_ticks\":-1,\"peaks\":{\"stand\":5,\"jump\":6,\"sprint_jump\":6}}";
        assertThrows(IllegalArgumentException.class, () -> WindLift.parse(json));
    }

    @Test
    void textThatIsNotATableIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> WindLift.parse("[]"));
    }
}
