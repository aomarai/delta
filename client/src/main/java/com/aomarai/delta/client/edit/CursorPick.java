package com.aomarai.delta.client.edit;

import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

/**
 * The cursor ray-pick utility (#151): the crosshair is unusable for
 * tool interaction (the editor UI covers it), so picks run through the
 * RAW mouse position — NDC offsets from the screen centre applied to the
 * camera basis, then the vanilla block clip ({@code Level.clip}, the
 * same call {@code Entity.pick} makes). Returns the hit block position
 * or empty when the ray hits nothing within reach.
 *
 * <p>The reach is a fixed UI ergonomics constant (8 blocks), not a
 * gameplay limit — AGENTS L86's configuration rule covers the latter;
 * P0 keeps the former simple and deterministic for the nightly capture
 * (documented deferral: a config key if players need it).
 *
 * <p>Client thread only (§hard rule 3); called from screen event
 * handlers. The NDC math assumes guiWidth/guiHeight in the SAME
 * coordinate space as mouseX/mouseY (both GUI-scaled — uniform scale,
 * so the aspect ratio is space-invariant).
 */
public final class CursorPick {

    /** Fixed pick reach in blocks (class javadoc). */
    static final double REACH = 8.0;

    private CursorPick() {}

    /**
     * The block under the mouse cursor, or empty.
     *
     * @param mouseX mouse X in GUI pixels (screen coordinate space)
     * @param mouseY mouse Y in GUI pixels (screen coordinate space)
     * @param guiWidth screen width in the same space
     * @param guiHeight screen height in the same space
     */
    public static Optional<BlockPos> pickAtMouse(Minecraft minecraft,
            double mouseX, double mouseY, int guiWidth, int guiHeight) {
        if (minecraft.level == null || minecraft.player == null
                || guiWidth <= 0 || guiHeight <= 0) {
            return Optional.empty();
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        // Vertical half-FOV tangent; the horizontal follows from the aspect.
        double halfV = Math.tan(Math.toRadians(minecraft.options.fov().get()) / 2.0);
        double halfH = halfV * ((double) guiWidth / guiHeight);
        // NDC: x right-positive, y up-positive (screen y runs downward).
        double ndcX = mouseX / guiWidth * 2.0 - 1.0;
        double ndcY = 1.0 - mouseY / guiHeight * 2.0;
        Vector3fc forward = camera.forwardVector();
        Vector3fc left = camera.leftVector();
        Vector3fc up = camera.upVector();
        Vec3 origin = camera.position();
        // Right = -left; the offsets scale with the half-angle tangents so
        // the ray lands on the screen point under the cursor.
        Vec3 direction = new Vec3(
                forward.x() - left.x() * (ndcX * halfH) + up.x() * (ndcY * halfV),
                forward.y() - left.y() * (ndcX * halfH) + up.y() * (ndcY * halfV),
                forward.z() - left.z() * (ndcX * halfH) + up.z() * (ndcY * halfV));
        BlockHitResult result = minecraft.level.clip(new ClipContext(
                origin, direction.normalize().scale(REACH),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE,
                minecraft.player));
        return result.getType() == HitResult.Type.BLOCK
                ? Optional.of(result.getBlockPos())
                : Optional.empty();
    }
}
