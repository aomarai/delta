package com.aomarai.delta.core;

/**
 * Shared identity constants (§6.1, §20.4). {@code MODID} lives here so
 * every module sources the namespace from one place without a module
 * cycle: {@code network} must not compile-depend on {@code adapter}
 * (adapter depends on network at runtime only), and the payload codecs
 * need the namespace for their {@code Identifier}s (#89).
 */
public final class DeltaIds {

    /** Mod id matching META-INF/neoforge.mods.toml; the payload namespace. */
    public static final String MODID = "delta";

    private DeltaIds() {}
}
