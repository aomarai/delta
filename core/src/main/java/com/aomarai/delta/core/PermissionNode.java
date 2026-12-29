package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * The permission tree (M10, #223): parent-chain allow/deny nodes for
 * every editor capability. Resolution walks from the node to the root;
 * the first explicit decision wins, otherwise the node's effective
 * default level decides (inherited from the nearest ancestor that
 * declares one). Roots declare concrete defaults; children inherit.
 *
 * <p>Default levels use {@code PermissionLevel.id()} semantics
 * (0=ALL, 1=MODERATORS, 2=GAMEMASTERS, 3=ADMINS, 4=OWNERS), with two
 * sentinels: {@link #DEFAULT_OPERATOR} (-1) resolves against the
 * configured operator level and {@link #DEFAULT_ADMIN} (-2) against
 * the configured admin level. {@link #DEFAULT_INHERIT} (-3) defers to
 * the parent.
 */
@NullMarked
public enum PermissionNode {

    // --- roots ---
    BUILD(null, 1),
    TOOL(null, -1),
    BUILDER_TOOL(null, 2),
    BLUEPRINT(null, 2),
    ANNOTATION(null, 1),
    ENTITY(null, 2),
    CAPABILITY(null, 2),
    CHUNK(null, 3),
    PLAYER(null, 3),
    WORLD(null, 3),
    EDITOR(null, -1),
    DANGEROUS_BUILD(null, -2),

    // --- build ---
    BUILD_FILL(BUILD, -3),
    BUILD_REPLACE(BUILD, -3),
    BUILD_HOLLOW(BUILD, -3),
    BUILD_SIMULATE_GRAVITY(BUILD, -3),
    BUILD_AUTOSHADE(BUILD, -3),
    BUILD_SET_BIOME(BUILD, -3),
    BUILD_COLOR_FIELD(BUILD, -3),
    BUILD_TYPE_REPLACE(BUILD, -3),
    BUILD_ANALYZE(BUILD, -3),
    BUILD_WATERLOG(BUILD, -3),
    BUILD_DRAIN(BUILD, -3),
    BUILD_UPDATE_BLOCKS(BUILD, -3),
    BUILD_EXPAND(BUILD, -3),
    BUILD_SNOW_SMOOTH(BUILD, -3),

    // --- tools ---
    TOOL_SELECT(TOOL, -3),
    TOOL_FILL(TOOL, -3),
    TOOL_REPLACE(TOOL, -3),
    TOOL_MOVE(TOOL, -3),
    TOOL_BRUSH(TOOL, -3),
    TOOL_NOISE(TOOL, -3),
    TOOL_BIOME(TOOL, -3),
    TOOL_GRADIENT(TOOL, -3),
    TOOL_SCRIPT_BRUSH(TOOL, -3),
    TOOL_SHAPE(TOOL, -3),
    TOOL_PATH(TOOL, -3),
    TOOL_MODEL(TOOL, -3),
    TOOL_ELEVATION(TOOL, -3),
    TOOL_SLOPE(TOOL, -3),
    TOOL_SMOOTH(TOOL, -3),
    TOOL_DISTORT(TOOL, -3),
    TOOL_ROUGHEN(TOOL, -3),
    TOOL_BLEND(TOOL, -3),
    TOOL_SHATTER(TOOL, -3),
    TOOL_EXTRUDE(TOOL, -3),
    TOOL_WELD(TOOL, -3),
    TOOL_MELT(TOOL, -3),
    TOOL_SCULPT(TOOL, -3),
    TOOL_FREEHAND(TOOL, -3),
    TOOL_ROCK(TOOL, -3),
    TOOL_FLUID_BALL(TOOL, -3),
    TOOL_FLOODFILL(TOOL, -3),
    TOOL_RULER(TOOL, -3),
    TOOL_MAGIC_SELECT(TOOL, -3),
    TOOL_LASSO(TOOL, -3),
    TOOL_PASTE(TOOL, -3),
    TOOL_COPY(TOOL, -3),
    TOOL_CUT(TOOL, -3),
    TOOL_UNDO(TOOL, -3),
    TOOL_REDO(TOOL, -3),
    TOOL_PALETTE(TOOL, -3),
    TOOL_MASK(TOOL, -3),

    // --- builder tools ---
    BUILDER_MOVE(BUILDER_TOOL, -3),
    BUILDER_CLONE(BUILDER_TOOL, -3),
    BUILDER_STACK(BUILDER_TOOL, -3),
    BUILDER_SMEAR(BUILDER_TOOL, -3),
    BUILDER_EXTRUDE(BUILDER_TOOL, -3),
    BUILDER_ERASE(BUILDER_TOOL, -3),
    BUILDER_MIRROR(BUILDER_TOOL, -3),

    // --- blueprints ---
    BLUEPRINT_UPLOAD(BLUEPRINT, -3),
    BLUEPRINT_DOWNLOAD(BLUEPRINT, -3),
    BLUEPRINT_STAMP(BLUEPRINT, -3),
    BLUEPRINT_BROWSE(BLUEPRINT, -3),
    BLUEPRINT_DELETE(BLUEPRINT, -3),
    BLUEPRINT_IMPORT(BLUEPRINT, -3),

    // --- annotations ---
    ANNOTATION_CREATE(ANNOTATION, -3),
    ANNOTATION_DELETE(ANNOTATION, -3),
    ANNOTATION_MOVE(ANNOTATION, -3),
    ANNOTATION_ROTATE(ANNOTATION, -3),
    ANNOTATION_CLEAR_ALL(ANNOTATION, -3),
    ANNOTATION_IMAGE(ANNOTATION, -3),

    // --- entities ---
    ENTITY_DISPLAY(ENTITY, -3),
    ENTITY_SPAWN(ENTITY, -3),
    ENTITY_MANIPULATE(ENTITY, -3),
    ENTITY_DELETE(ENTITY, -3),
    ENTITY_MARKER(ENTITY, -3),
    ENTITY_ITEM(ENTITY, -3),
    ENTITY_TEXT(ENTITY, -3),
    ENTITY_BLOCK(ENTITY, -3),

    // --- capabilities ---
    CAP_BULLDOZER(CAPABILITY, -3),
    CAP_REPLACE_MODE(CAPABILITY, -3),
    CAP_FORCE_PLACE(CAPABILITY, -3),
    CAP_NO_UPDATES(CAPABILITY, -3),
    CAP_TINKER(CAPABILITY, -3),
    CAP_INFINITE_REACH(CAPABILITY, -3),
    CAP_FAST_PLACE(CAPABILITY, -3),
    CAP_ANGEL(CAPABILITY, -3),
    CAP_NO_CLIP(CAPABILITY, -3),
    CAP_PHANTOM(CAPABILITY, -3),

    // --- chunks ---
    CHUNK_UNLOAD(CHUNK, -3),
    CHUNK_LOAD(CHUNK, -3),
    CHUNK_EDIT(CHUNK, -3),
    CHUNK_REGEN(CHUNK, -3),

    // --- players ---
    PLAYER_FLY(PLAYER, -3),
    PLAYER_GAMEMODE(PLAYER, -3),
    PLAYER_SPECTATE(PLAYER, -3),
    PLAYER_SKIN(PLAYER, -3),

    // --- world ---
    WORLD_TIME(WORLD, -3),
    WORLD_WEATHER(WORLD, -3),
    WORLD_BIOME(WORLD, -3),
    WORLD_PROPERTIES(WORLD, -3),

    // --- editor ---
    EDITOR_USE(EDITOR, -1),
    EDITOR_SURVIVAL(EDITOR, -1),
    EDITOR_HISTORY_UNDO(EDITOR, -1),
    EDITOR_HISTORY_OTHERS(EDITOR, -2),
    EDITOR_BYPASS_LIMITS(EDITOR, -2),
    EDITOR_BYPASS_REGIONS(EDITOR, -2),
    EDITOR_ADMIN(EDITOR, -2),
    EDITOR_DEBUG(EDITOR, 4),

    // --- dangerous build ---
    DANGEROUS_VOID(DANGEROUS_BUILD, -3),
    DANGEROUS_EXPLOSIVE(DANGEROUS_BUILD, -3),
    DANGEROUS_WATER(DANGEROUS_BUILD, -3),
    DANGEROUS_LAVA(DANGEROUS_BUILD, -3),
    DANGEROUS_COMMAND(DANGEROUS_BUILD, -3);

    /** Operator-level sentinel for default levels. */
    public static final int DEFAULT_OPERATOR = -1;
    /** Admin-level sentinel for default levels. */
    public static final int DEFAULT_ADMIN = -2;
    /** Inherit the parent's default level. */
    public static final int DEFAULT_INHERIT = -3;

    private final @Nullable PermissionNode parent;
    private final int defaultLevel;

    PermissionNode(@Nullable PermissionNode parent, int defaultLevel) {
        this.parent = parent;
        this.defaultLevel = defaultLevel;
    }

    public @Nullable PermissionNode parent() {
        return parent;
    }

    /** Declared default level, or {@link #DEFAULT_INHERIT} when unset. */
    public int defaultLevel() {
        return defaultLevel;
    }

    /** True when this node has no parent (a category root). */
    public boolean isRoot() {
        return parent == null;
    }

    /** The root of this node's chain. */
    public PermissionNode root() {
        PermissionNode node = this;
        while (node.parent != null) {
            node = node.parent;
        }
        return node;
    }

    /** Effective default level: nearest ancestor (including self) that declares one. */
    public int effectiveDefaultLevel() {
        PermissionNode node = this;
        while (node.defaultLevel == DEFAULT_INHERIT) {
            node = Objects.requireNonNull(node.parent()); // roots never inherit
        }
        return node.defaultLevel;
    }

    /** All children of this node, in declaration order. */
    public List<PermissionNode> children() {
        List<PermissionNode> out = new ArrayList<>();
        for (PermissionNode node : values()) {
            if (node.parent == this) {
                out.add(node);
            }
        }
        return List.copyOf(out);
    }

    /** All root nodes, in declaration order. */
    public static List<PermissionNode> roots() {
        List<PermissionNode> out = new ArrayList<>();
        for (PermissionNode node : values()) {
            if (node.isRoot()) {
                out.add(node);
            }
        }
        return List.copyOf(out);
    }

    /** Dotted id for config/serialization, e.g. {@code editor.use}. */
    public String id() {
        return name().toLowerCase(java.util.Locale.ROOT).replace('_', '.');
    }
}
