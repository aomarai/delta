package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * An explicit allow/deny decision on one {@link PermissionNode}.
 * {@link #UNSET} means "no explicit decision — fall through to the
 * parent chain".
 */
@NullMarked
public enum PermissionDecision {
    ALLOW,
    DENY,
    UNSET
}
