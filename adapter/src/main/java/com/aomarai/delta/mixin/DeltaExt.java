package com.aomarai.delta.mixin;

/**
 * Hook interface for the no-physical-trigger (PHANTOM) flag (M15, #286).
 * Implemented on {@code ServerPlayer} by {@code MixinServerPlayer}.
 * The flag is server-authoritative: only the server sets it, after the
 * {@code editor.capability.phantom} permission check.
 */
public interface DeltaExt {

    boolean delta$noPhysics();

    void delta$setNoPhysics(boolean value);
}
