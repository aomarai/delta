package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.fail;

import com.aomarai.delta.core.ErrorCode;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.junit.jupiter.api.Test;

/**
 * Protocol schema snapshot (§12, AGENTS.md): every wire-relevant fact —
 * channels, directions, payload record layouts, protocol version, size
 * caps and enum ordinals — is compared against a checked-in golden file.
 * A schema change without a golden update fails; a schema change without a
 * protocol version bump fails with an explicit instruction to bump first.
 *
 * <p>Regenerate deliberately with:
 * {@code ./gradlew :network:test -Ddelta.schema.update=true}
 */
class ProtocolSchemaSnapshotTest {

    private static final Path GOLDEN = Path.of("src/test/resources/protocol-schema.txt");
    private static final String VERSION_LINE_PREFIX = "protocolVersion: ";

    @Test
    void schemaMatchesSnapshot() throws IOException {
        String current = buildSchemaText();
        if (Boolean.getBoolean("delta.schema.update")) {
            Files.createDirectories(GOLDEN.getParent());
            Files.writeString(GOLDEN, current, StandardCharsets.UTF_8);
            return;
        }
        if (!Files.exists(GOLDEN)) {
            fail("missing schema snapshot " + GOLDEN.toAbsolutePath()
                    + "; regenerate with './gradlew :network:test -Ddelta.schema.update=true'");
        }
        String golden = Files.readString(GOLDEN, StandardCharsets.UTF_8);
        if (!golden.equals(current)) {
            fail(diffMessage(golden, current));
        }
    }

    private static String buildSchemaText() {
        StringBuilder out = new StringBuilder();
        out.append("# Delta wire protocol schema snapshot. Generated from DeltaPayloads.PAYLOADS;")
                .append('\n');
        out.append("# regenerate with './gradlew :network:test -Ddelta.schema.update=true'.\n");
        out.append(VERSION_LINE_PREFIX).append(DeltaProtocol.PROTOCOL_VERSION).append('\n');
        out.append("caps:\n");
        out.append("  maxC2sBytes: ").append(DeltaProtocol.MAX_C2S_PAYLOAD_BYTES).append('\n');
        out.append("  maxS2cBytes: ").append(DeltaProtocol.MAX_S2C_PAYLOAD_BYTES).append('\n');
        out.append("rejectReasons: ").append(joinNames(RejectReason.values())).append('\n');
        out.append("errorCodes: ").append(joinNames(ErrorCode.values())).append('\n');
        // #170 (protocol v7): the progress phase enum is a wire fact like
        // the rejection reasons and error codes — its names are recorded.
        out.append("jobPhases: ").append(joinNames(JobPhase.values())).append('\n');
        out.append("payloads:\n");
        for (DeltaPayloads.PayloadSpec<? extends CustomPacketPayload> spec : DeltaPayloads.PAYLOADS) {
            out.append("  - channel: ").append(spec.type().id()).append('\n');
            out.append("    direction: ").append(spec.direction()).append('\n');
            out.append("    class: ").append(spec.payloadClass().getName()).append('\n');
            for (RecordComponent component : spec.payloadClass().getRecordComponents()) {
                out.append("    field: ").append(component.getGenericType().getTypeName())
                        .append(' ').append(component.getName()).append('\n');
            }
        }
        return out.toString();
    }

    private static String diffMessage(String golden, String current) {
        String message = "protocol schema does not match the snapshot:\n"
                + "--- expected (" + GOLDEN + ")\n" + golden
                + "--- current\n" + current;
        if (versionLine(golden).equals(versionLine(current))) {
            message += "\n\nThe schema changed WITHOUT a protocol version bump — bump "
                    + "DeltaProtocol.PROTOCOL_VERSION first (AGENTS.md), then regenerate the "
                    + "snapshot with './gradlew :network:test -Ddelta.schema.update=true'.";
        } else {
            message += "\n\nThe protocol version changed — review the diff above, then "
                    + "regenerate the snapshot with "
                    + "'./gradlew :network:test -Ddelta.schema.update=true'.";
        }
        return message;
    }

    private static String versionLine(String text) {
        for (String line : text.split("\n")) {
            if (line.startsWith(VERSION_LINE_PREFIX)) {
                return line;
            }
        }
        return "";
    }

    private static String joinNames(Enum<?>[] values) {
        List<String> names = new ArrayList<>(values.length);
        for (Enum<?> value : values) {
            names.add(value.name());
        }
        return String.join(", ", names);
    }
}
