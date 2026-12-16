package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * ADR-24 flight bookkeeping (#165 UI3d): grant saves the pre-entry
 * abilities, restore hands them back exactly — including the flying
 * speed the builder surface adjusts (§32.8 "flight speed"). The
 * acceptance regression lives here: exiting builder mode restores the
 * pre-entry flight state, speed included.
 */
class FlightGrantTest {

    @Test
    void grantSavesPriorStateAndMarksGranted() {
        FlightGrant grant = new FlightGrant();
        assertFalse(grant.granted());
        assertTrue(grant.grant(false, false, 0.05f));
        assertTrue(grant.granted());
        assertFalse(grant.mayfly());
        assertFalse(grant.flying());
        assertEquals(0.05f, grant.flySpeed());
    }

    @Test
    void secondGrantIsANoOpAndKeepsTheFirstSavedState() {
        FlightGrant grant = new FlightGrant();
        assertTrue(grant.grant(false, false, 0.05f));
        // The editor and builder entry share one grant: a second grant
        // must NOT overwrite the saved state with mid-flight values.
        assertFalse(grant.grant(true, true, 1.0f));
        assertTrue(grant.restore());
        assertFalse(grant.mayfly(), "saved state is the FIRST entry's");
        assertFalse(grant.flying());
        assertEquals(0.05f, grant.flySpeed());
    }

    @Test
    void restoreWithoutGrantIsANoOp() {
        FlightGrant grant = new FlightGrant();
        assertFalse(grant.restore());
        assertFalse(grant.granted());
    }

    @Test
    void restoreHandsBackTheExactPriorStateIncludingSpeed() {
        FlightGrant grant = new FlightGrant();
        grant.grant(true, false, 0.2f);
        // The builder surface adjusts flight speed mid-session (§32.8);
        // the mode exit puts the pre-entry speed back — the #165
        // acceptance regression, pure.
        assertTrue(grant.restore());
        assertTrue(grant.mayfly());
        assertFalse(grant.flying());
        assertEquals(0.2f, grant.flySpeed());
        assertFalse(grant.granted());
    }

    @Test
    void regrantAfterRestoreSavesTheNewState() {
        FlightGrant grant = new FlightGrant();
        grant.grant(false, false, 0.05f);
        grant.restore();
        assertTrue(grant.grant(true, true, 1.0f));
        assertTrue(grant.restore());
        assertTrue(grant.mayfly());
        assertTrue(grant.flying());
        assertEquals(1.0f, grant.flySpeed());
    }

    @Test
    void creativePlayOutsideTheShellIsUntouched() {
        // ADR-24: "leaving the editor restores the exact prior ability
        // state, so creative play outside the editor is unaffected" —
        // a creative player's grant/restore round trip keeps every
        // creative ability bit (including a custom flying speed).
        FlightGrant grant = new FlightGrant();
        grant.grant(true, true, 0.75f);
        grant.restore();
        assertTrue(grant.mayfly());
        assertTrue(grant.flying());
        assertEquals(0.75f, grant.flySpeed());
    }
}
