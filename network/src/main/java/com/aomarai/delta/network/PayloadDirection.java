package com.aomarai.delta.network;

/**
 * Which side of the connection a payload travels toward (§6.1). Used by the
 * registration table and pinned by the schema snapshot.
 */
public enum PayloadDirection {

    /** Client to server: handshakes and operation requests. */
    TO_SERVER,

    /** Server to client: hello replies, accepts, progress, completion. */
    TO_CLIENT
}
