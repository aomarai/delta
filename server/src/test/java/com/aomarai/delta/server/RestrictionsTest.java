package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RestrictionsTest {

    private static Restrictions restrictions() {
        return new Restrictions(
                Set.of("minecraft:stone"), Set.of("minecraft:bedrock"),
                16, List.of(new Restrictions.Bound(0, 0, 0, 10, 10, 10)),
                new Restrictions.Bound(-5, -5, -5, 20, 20, 20));
    }

    @Test
    void deniedWinsOverAllowed() {
        Restrictions r = restrictions();
        assertTrue(r.blockAllowed("minecraft:stone"));
        assertFalse(r.blockAllowed("minecraft:bedrock"));
        assertFalse(r.blockAllowed("minecraft:dirt")); // allowed set restricts
    }

    @Test
    void positionInsideBoundsOnly() {
        Restrictions r = restrictions();
        assertTrue(r.positionAllowed(5, 5, 5));
        assertFalse(r.positionAllowed(15, 15, 15)); // in global bound, not in bounds list
        assertFalse(r.positionAllowed(25, 25, 25)); // outside global bound
    }

    @Test
    void clampToGlobalBound() {
        Restrictions r = restrictions();
        Restrictions.Bound clamped = r.clamp(new Restrictions.Bound(-10, -10, -10, 30, 30, 30));
        assertEquals(-5, clamped.minX());
        assertEquals(20, clamped.maxX());
    }
}
