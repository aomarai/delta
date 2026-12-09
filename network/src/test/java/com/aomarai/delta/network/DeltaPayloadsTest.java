package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.junit.jupiter.api.Test;

/**
 * Structural checks on the single registration table (§6.1, §12): the same
 * table the mod-bus registration loop and the schema snapshot read.
 */
class DeltaPayloadsTest {

    @Test
    void channelsAreUniqueAndDeltaScoped() {
        Set<String> ids = new HashSet<>();
        for (DeltaPayloads.PayloadSpec<? extends CustomPacketPayload> spec : DeltaPayloads.PAYLOADS) {
            String id = spec.type().id().toString();
            assertTrue(id.startsWith("delta:"), "channel must be delta-scoped: " + id);
            assertTrue(ids.add(id), "duplicate channel: " + id);
        }
    }

    @Test
    void directionMatchesChannelPrefix() {
        for (DeltaPayloads.PayloadSpec<? extends CustomPacketPayload> spec : DeltaPayloads.PAYLOADS) {
            String path = spec.type().id().toString().substring("delta:".length());
            boolean isC2s = path.startsWith("c2s_");
            assertEquals(isC2s ? PayloadDirection.TO_SERVER : PayloadDirection.TO_CLIENT,
                    spec.direction(), "direction mismatch for channel " + spec.type().id());
        }
    }

    @Test
    void specsAreWellFormed() {
        for (DeltaPayloads.PayloadSpec<? extends CustomPacketPayload> spec : DeltaPayloads.PAYLOADS) {
            assertTrue(CustomPacketPayload.class.isAssignableFrom(spec.payloadClass()),
                    "payloadClass must implement CustomPacketPayload: " + spec.payloadClass());
            assertNotNull(spec.codec(), "missing codec for " + spec.type().id());
            assertNotNull(spec.handler(), "missing handler for " + spec.type().id());
        }
    }
}
