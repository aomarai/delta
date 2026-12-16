package com.aomarai.delta.client.edit;

import com.aomarai.delta.client.ui.tool.PasteSettings;
import com.aomarai.delta.core.Patch;

/**
 * The command-channel strings for clipboard and undo operations (#151):
 * the grammar the server registers (§19.5, {@code EditCommands}),
 * formatted WITHOUT a leading slash ({@code ClientPacketListener
 * .sendCommand} carries bare command text). These ops run through the
 * server's command pipeline — clipboard state, the paste transform
 * ({@code ClipboardTransforms.apply}) and undo history are all
 * server-side (§hard rule 3: the client never composes patches).
 *
 * <p>Undo is single-entry ({@code edit undo} with no count — the N-entry
 * undo deferral is documented in the PR body). The paste destination is
 * the cursor pick; rotation/mirror come from {@link PasteSettings} and
 * map 1:1 onto the grammar's {@code rotate k [x|y|z]} (mirror without
 * rotation is {@code rotate 0 <axis>}).
 */
public final class Commands {

    private Commands() {}

    /**
     * Copy the box ({@code from} = min corner, {@code to} = max corner —
     * normalized by the caller). Air cells are NOT copied (the grammar's
     * default; the flag form exists for parity but P0 UI keeps the
     * minimal 6-argument shape).
     */
    public static String copy(long fromX, long fromY, long fromZ,
            long toX, long toY, long toZ) {
        return "edit copy " + fromX + " " + fromY + " " + fromZ
                + " " + toX + " " + toY + " " + toZ;
    }

    /** Cut the box (same corner convention as {@link #copy}). */
    public static String cut(long fromX, long fromY, long fromZ,
            long toX, long toY, long toZ) {
        return "edit cut " + fromX + " " + fromY + " " + fromZ
                + " " + toX + " " + toY + " " + toZ;
    }

    /**
     * Paste at the destination with the settings' rotation and optional
     * mirror axis.
     */
    public static String paste(long x, long y, long z, PasteSettings settings) {
        StringBuilder command = new StringBuilder("edit paste ")
                .append(x).append(' ').append(y).append(' ').append(z);
        if (settings.mirrorAxis() != null) {
            command.append(" rotate ").append(settings.quarterTurns())
                    .append(' ').append(axisLetter(settings.mirrorAxis()));
        } else if (settings.quarterTurns() > 0) {
            command.append(" rotate ").append(settings.quarterTurns());
        }
        return command.toString();
    }

    /** Undo the newest recorded entry (single-entry; count form deferred). */
    public static String undo() {
        return "edit undo";
    }

    /**
     * Cancel a job (§21.15 cooperative cancel, #152 UI4): {@code
     * requestId} names it exactly (the Jobs panel always knows it). The
     * server decides keep-vs-rollback — the partial stays undoable
     * through {@link #undo()}.
     */
    public static String cancel(long requestId) {
        return "edit cancel " + requestId;
    }

    /** Pause a job (§31.14 "a pause is a first-class state, not a cancel"). */
    public static String pause(long requestId) {
        return "edit pause " + requestId;
    }

    /** Resume a paused job (§31.14). */
    public static String resume(long requestId) {
        return "edit resume " + requestId;
    }

    private static char axisLetter(Patch.MirrorAxis axis) {
        return switch (axis) {
            case X -> 'x';
            case Y -> 'y';
            case Z -> 'z';
        };
    }
}
