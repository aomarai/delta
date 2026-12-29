package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CapabilitiesTest {

    @Test
    void toggles() {
        Capabilities caps = new Capabilities();
        assertFalse(caps.has(Capabilities.BULDOZER));
        caps.enable(Capabilities.BULDOZER);
        assertTrue(caps.has(Capabilities.BULDOZER));
        caps.disable(Capabilities.BULDOZER);
        assertFalse(caps.has(Capabilities.BULDOZER));
    }

    @Test
    void admissionOnlyForReachAndPhantom() {
        assertTrue(Capabilities.requiresAdmission(Capabilities.INFINITE_REACH));
        assertTrue(Capabilities.requiresAdmission(Capabilities.PHANTOM));
        assertFalse(Capabilities.requiresAdmission(Capabilities.BULDOZER));
        assertFalse(Capabilities.requiresAdmission(Capabilities.FAST_PLACE));
    }

    @Test
    void names() {
        assertEquals("bulldozer", Capabilities.name(Capabilities.BULDOZER));
        assertEquals("phantom", Capabilities.name(Capabilities.PHANTOM));
        assertEquals("unknown", Capabilities.name(1 << 20));
    }
}
