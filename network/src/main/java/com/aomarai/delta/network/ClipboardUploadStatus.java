package com.aomarai.delta.network;

/**
 * Lifecycle states of a chunked clipboard upload (§20.5 :1747-1758, #136):
 * "Accepted, rejected, or progress". Wire order is the declaration order,
 * pinned by the schema snapshot — extend with new states rather than
 * redefining existing ones, and bump {@link DeltaProtocol#PROTOCOL_VERSION}
 * when the set changes (AGENTS.md).
 *
 * <p>{@link #REJECTED} is terminal for the transfer id: every mid-stream
 * abort (sequence corruption, checksum mismatch, timeout, cap breach)
 * rejects once and frees the server-side buffer; a rejected id is never
 * reused by the server.
 */
public enum ClipboardUploadStatus {

    /** Begin accepted: the server allocated the transfer slot and buffer. */
    ACCEPTED,

    /** Progress: receivedBytes so far, sent while the stream is incomplete. */
    PROGRESS,

    /** Rejected or aborted: the transfer ended without storing (errorCode). */
    REJECTED
}
