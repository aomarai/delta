package com.aomarai.delta.network;

import org.jspecify.annotations.NullMarked;

/**
 * API version negotiation (M13, #240): the client and server
 * exchange their API versions; the session proceeds only when
 * the versions are compatible (same major, client not older
 * than the server's minimum).
 */
@NullMarked
public final class ApiVersion {

    public static final int CURRENT_MAJOR = 1;
    public static final int CURRENT_MINOR = 0;

    private ApiVersion() {}

    /** Whether {@code client} may talk to {@code server}. */
    public static boolean compatible(int clientMajor, int clientMinor,
            int serverMajor, int serverMinor, int serverMinMinor) {
        if (clientMajor != serverMajor) {
            return false;
        }
        return clientMinor >= serverMinMinor;
    }

    /** The current API version as "major.minor". */
    public static String current() {
        return CURRENT_MAJOR + "." + CURRENT_MINOR;
    }
}
