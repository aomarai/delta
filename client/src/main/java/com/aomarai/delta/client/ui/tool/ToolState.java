package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.core.BlockDescriptor;
import java.util.Objects;

/**
 * The editor's tool state (#151): selection region, per-tool settings and
 * the own-session history — held by {@code ShellSession} so it survives
 * mode exit within the session (§32.3) but not restarts (persistence is
 * the ShellConfig surface; tool state is not part of it — documented
 * deferral). Pure: no Minecraft types, no bootstrap.
 *
 * <p>The block palette's search/tag/favorites model lives screen-side
 * (it needs the registry enumeration at first open); {@link OwnHistory}
 * and the settings here are the durable core.
 */
public final class ToolState {

    private final SelectionState selection = new SelectionState();
    private final OwnHistory history = new OwnHistory();
    private FillSettings fill;
    private ReplaceSettings replace;
    private PasteSettings paste = new PasteSettings(0, null, false);
    private MoveSettings move = new MoveSettings(false);
    private ShapeSettings shape = ShapeSettings.DEFAULT;
    private BrushSettings brush = BrushSettings.DEFAULT;

    public SelectionState selection() {
        return selection;
    }

    public OwnHistory history() {
        return history;
    }

    /** The fill target, or null until a palette pick lands. */
    public FillSettings fill() {
        return fill;
    }

    public void setFill(FillSettings fill) {
        this.fill = Objects.requireNonNull(fill, "fill");
    }

    /** Clear the fill target back to the unset state (Reset buttons). */
    public void clearFill() {
        fill = null;
    }

    /** The replace mask pair, or null until both palette picks land. */
    public ReplaceSettings replace() {
        return replace;
    }

    public void setReplace(ReplaceSettings replace) {
        this.replace = Objects.requireNonNull(replace, "replace");
    }

    /** Clear the replace mask pair back to the unset state (Reset). */
    public void clearReplace() {
        replace = null;
    }

    public PasteSettings paste() {
        return paste;
    }

    public void setPaste(PasteSettings paste) {
        this.paste = Objects.requireNonNull(paste, "paste");
    }

    public MoveSettings move() {
        return move;
    }

    public void setMove(MoveSettings move) {
        this.move = Objects.requireNonNull(move, "move");
    }

    /** The select tool's shape settings (#216). */
    public ShapeSettings shape() {
        return shape;
    }

    public void setShape(ShapeSettings shape) {
        this.shape = Objects.requireNonNull(shape, "shape");
    }

    /** The brush tool's settings (#232). */
    public BrushSettings brush() {
        return brush;
    }

    public void setBrush(BrushSettings brush) {
        this.brush = Objects.requireNonNull(brush, "brush");
    }

    /** Palette-pick convenience for the fill tool. */
    public void selectFillTarget(BlockDescriptor target) {
        setFill(new FillSettings(target));
    }

    /** Palette-pick convenience for the replace tool's to-slot. */
    public void selectReplaceTarget(BlockDescriptor to) {
        ReplaceSettings current = replace;
        setReplace(new ReplaceSettings(
                current == null ? to : current.from(), to));
    }
}
