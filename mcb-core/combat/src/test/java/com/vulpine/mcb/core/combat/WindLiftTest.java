package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.combat.WindLift.Method;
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
    void theModelPlansWithTheJumpLaunch() {
        assertEquals(7.0, fixture().planningPeak(), 1e-9);
    }

    @Test
    void theCommittedTableLoadsAndSaysWhetherItWasMeasured() {
        WindLift committed = WindLift.vanilla();
        assertFalse(committed.measured(), "the table stays marked unmeasured until a live run rewrites it");
        for (Method m : Method.values()) assertTrue(committed.peak(m) > Weapons.SMASH_MIN_FALL, m + " lifts past the smash's minimum fall");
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
