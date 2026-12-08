/**
 * Delta kernel — pure Java, no game dependencies (§hard rule 1). The whole
 * package is null-unmarked (JSpecify): every reference is non-null unless
 * explicitly annotated {@link org.jspecify.annotations.Nullable}. NullAway
 * enforces this contract at ERROR severity in CI (§28.2).
 */
@NullMarked
package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;
