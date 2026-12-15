package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.DeltaProtocol;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * §25.3 record shapes (#146): every OpAudit recorder renders its
 * field list into BOTH sinks — the audit file gets the ISO-8601 UTC
 * prefix, the ring and the logger get the bare line. INSTANCE is
 * pinned to a temp-dir instance for the test and restored after (the
 * DeltaClaims.spawnEnabled pin/restore pattern, #145).
 */
class OpAuditShapeTest {

    private static final Pattern ISO_PREFIX = Pattern.compile(
            "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z ");

    private AuditLog previous;
    private AuditLog audit;

    @BeforeEach
    void pinAuditLog(@TempDir Path dir) {
        previous = AuditLog.INSTANCE;
        audit = new AuditLog(() -> dir, () -> 10_000, () -> 3, () -> 100);
        AuditLog.INSTANCE = audit;
    }

    @AfterEach
    void restoreAuditLog() {
        AuditLog.INSTANCE = previous;
    }

    /** The last file line minus its timestamp prefix — the rendered body. */
    private String lastBody() throws IOException {
        List<String> lines = Files.readAllLines(audit.file(), StandardCharsets.UTF_8);
        String line = lines.get(lines.size() - 1);
        return line.substring(line.indexOf(' ') + 1);
    }

    @Test
    void completedCarriesTheCorrelationFields() throws IOException {
        OpAudit.completed("11111111-2222-3333-4444-555555555555", "Alice", 42L, "fill",
                "minecraft:overworld", 512L, 2, 1, 17L);
        String body = lastBody();
        assertTrue(body.startsWith("Delta op completed:"), body);
        assertTrue(body.contains("actor=11111111-2222-3333-4444-555555555555 (Alice)"), body);
        assertTrue(body.contains("requestId=42"), body);
        assertTrue(body.contains("action=fill"), body);
        assertTrue(body.contains("dimension=minecraft:overworld"), body);
        assertTrue(body.contains("blocksChanged=512"), body);
        assertTrue(body.contains("bePlaced=2"), body);
        assertTrue(body.contains("beRestored=1"), body);
        assertTrue(body.contains("outcome=completed"), body);
        assertTrue(body.contains("durationMs=17"), body);
    }

    @Test
    void failedDistinguishesCancelledFromFailed() throws IOException {
        OpAudit.failed("console", "-", 7L, null, "minecraft:overworld", 3L,
                ErrorCode.E_NOT_PERMITTED, 9L, true);
        String cancelled = lastBody();
        assertTrue(cancelled.startsWith("Delta op cancelled:"), cancelled);
        assertTrue(cancelled.contains("outcome=cancelled"), cancelled);
        assertTrue(cancelled.contains("code=E_NOT_PERMITTED"), cancelled);
        assertTrue(cancelled.contains("action=-"), cancelled); // null tool key renders "-"
        OpAudit.failed("console", "-", 8L, "fill", "minecraft:overworld", 0L,
                ErrorCode.E_INTERNAL, 5L, false);
        String failed = lastBody();
        assertTrue(failed.startsWith("Delta op failed:"), failed);
        assertTrue(failed.contains("code=E_INTERNAL"), failed);
    }

    @Test
    void adminRecordsTheActionAndOutcome() throws IOException {
        OpAudit.admin("console", "Server", "admin.reload", "completed");
        String body = lastBody();
        assertTrue(body.startsWith("Delta admin action: actor=console (Server)"), body);
        assertTrue(body.contains("action=admin.reload outcome=completed"), body);
    }

    @Test
    void rejectedCarriesTheAdmissionFacts() throws IOException {
        UUID actor = UUID.nameUUIDFromBytes("shape".getBytes(StandardCharsets.UTF_8));
        OpAdmission.Input in = new OpAdmission.Input(false, DeltaProtocol.PROTOCOL_VERSION,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillOperation.SCHEMA_VERSION, Selection.box(0, -64, 0, 15, 63, 15), 0, 0, 0,
                false,
                new OpAdmission.PlayerFacts(0, false, false, false, false, false, false,
                        false, false),
                new OpAdmission.WorldFacts(-64, 320, true, false),
                OpAdmission.Limits.defaults(), new OpAdmission.PermissionSettings(1, true, 4));
        OpAudit.rejected(" (command)", actor.toString(), "Shape", 99L, in,
                new OpAdmission.Rejection(ErrorCode.E_NOT_PERMITTED));
        String body = lastBody();
        assertTrue(body.startsWith("Delta op rejected (command):"), body);
        assertTrue(body.contains("actor=" + actor + " (Shape)"), body);
        assertTrue(body.contains("requestId=99"), body);
        assertTrue(body.contains("code=E_NOT_PERMITTED"), body);
        assertTrue(body.contains("selection=[0, -64, 0 -> 15, 63, 15]"), body);
        assertTrue(body.contains("bypassUsed=-"), body);
    }

    @Test
    void everyRecordCarriesTheUtcPrefixInTheRing() {
        OpAudit.admin("console", "Server", "admin.history.purge", "completed:x");
        List<String> recent = audit.recent(10);
        assertEquals(1, recent.size());
        assertTrue(ISO_PREFIX.matcher(recent.get(0)).find(),
                "the ring line keeps the timestamp prefix: " + recent.get(0));
    }
}
