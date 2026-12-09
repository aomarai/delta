/**
 * Delta's wire protocol (§6.1, §20.4, §20.5): the join handshake, custom
 * payloads for client-to-server operation requests and server-to-client
 * acks/progress/completion, their codecs and their registration.
 *
 * <p>This module is side-neutral shared code: it must never reference
 * client-only packages (§hard rule 2 — a dedicated server must never load
 * client classes). The client-only join sender lives in the {@code client}
 * module; the server-side handlers live here because they contain no
 * client references, and move to the {@code server} module when the
 * operation pipeline lands (#44, #45).
 *
 * <p>Every payload carries the protocol version as its first field, and the
 * schema snapshot test (§12) fails when the schema changes without a
 * version bump (AGENTS.md).
 */
package com.aomarai.delta.network;
