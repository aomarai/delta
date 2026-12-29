package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Capability behaviors (#281): Tinker, SpecialPlace, FastPlace, symmetry, arcball. */
class CapabilityBehaviorsTest {

    @Test
    void tinkerTransformsAndRespectsDisallowedFaces() {
        Tinker.TinkerData data = new Tinker.TinkerData();
        data.add(new Tinker.TinkerBlockTransformer(10, 11, new int[]{0}));
        assertEquals(11, data.transform(10, 1));
        assertEquals(-1, data.transform(10, 0));
        assertEquals(-1, data.transform(99, 1));
        data.clear();
        assertEquals(0, data.size());
    }

    @Test
    void tinkerCopyPropertiesPreservesTarget() {
        var copied = Tinker.copyProperties(java.util.Map.of("facing", "north"),
                java.util.Map.of("facing", "east", "level", "3"));
        assertEquals("north", copied.get("facing"));
        assertEquals("3", copied.get("level"));
    }

    @Test
    void specialPlaceDecidesByPriority() {
        Capabilities caps = new Capabilities(Capabilities.NO_UPDATES | Capabilities.FORCE_PLACE);
        assertEquals(SpecialPlace.Action.NO_UPDATES, SpecialPlace.decide(caps));
        Capabilities force = new Capabilities(Capabilities.FORCE_PLACE | Capabilities.REPLACE_MODE);
        assertEquals(SpecialPlace.Action.FORCE, SpecialPlace.decide(force));
        Capabilities replace = new Capabilities(Capabilities.REPLACE_MODE);
        assertEquals(SpecialPlace.Action.REPLACE, SpecialPlace.decide(replace));
        assertEquals(SpecialPlace.Action.NORMAL, SpecialPlace.decide(new Capabilities()));
    }

    @Test
    void fastPlaceTracksRepeatsAndResetsOnDimension() {
        FastPlace fast = new FastPlace();
        assertFalse(fast.recordHit(42));
        assertTrue(fast.recordHit(42));
        fast.setDimensionId(1);
        assertFalse(fast.recordHit(42));
    }

    @Test
    void symmetryMirrorsAcrossPlane() {
        BuildSymmetry symmetry = new BuildSymmetry(0, 10);
        long[] mirrored = symmetry.mirror(4, 5, 6);
        assertEquals(16, mirrored[0]);
        assertEquals(5, mirrored[1]);
        assertEquals(6, mirrored[2]);
    }

    @Test
    void arcballOrbitsAroundTarget() {
        ArcballCamera camera = new ArcballCamera();
        camera.setTarget(0, 0, 0);
        camera.setRadius(10);
        double[] pos = camera.position();
        assertEquals(10.0, pos[0], 1e-9);
        assertEquals(0.0, pos[1], 1e-9);
        camera.orbit(Math.PI / 2, 0);
        double[] rotated = camera.position();
        assertEquals(0.0, rotated[0], 1e-9);
        assertEquals(10.0, rotated[2], 1e-9);
    }
}
