package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.server.OpAdmission.PermissionSettings;
import com.aomarai.delta.server.OpAdmission.PlayerFacts;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PermissionsChangedEvent;

/**
 * Runtime permission changes (§19.4, #144): when a player's permission
 * level changes (op/deop, the vanilla permission commands, a permission
 * mod's handler through the node API), the server
 * <ol>
 * <li>revalidates the player's queued and running editor jobs — queued
 * jobs cancel before their first unit, running jobs after their current
 * one, and applied work stays undoable ({@link OpJob}'s cancellation
 * seam), and</li>
 * <li>re-sends the permission summary (§19.3 item 2, protocol v5) so the
 * client UI gate (§19.3 item 4) matches enforcement immediately — the
 * same summary shape the accepted handshake carries.</li>
 * </ol>
 *
 * <p>Game-bus event; {@code @EventBusSubscriber} — the {@code :server}
 * pattern {@link OpScheduler} proved. Fires on the main thread; all job
 * state is touched from there (§AGENTS.md). Re-validation re-gathers
 * facts PER JOB: an undo job (toolKey null) resolves {@code
 * history.undo}; a tool job resolves the mutation gate with the job's
 * own tool key (§19.5), so a job submitted under {@code editor.tool.cut}
 * is re-checked against {@code editor.tool.cut}, never against whatever
 * tool the player last used.
 */
@EventBusSubscriber(modid = DeltaMod.MODID)
public final class PermissionEvents {

    private PermissionEvents() {}

    @SubscribeEvent
    public static void onPermissionsChanged(PermissionsChangedEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // Facts gathered AFTER the change: the event carries the new
        // LevelBasedPermissionSet pair, but every gate reads the
        // player's COMPOSED set (nodes + level + mod handlers) — the
        // same shared fact gathering the request channels use.
        PlayerFacts facts = OpRequestHandler.playerFacts(player, null);
        PermissionSettings policy = OpRequestHandler.permissionsFromConfig();
        int cancelled = OpScheduler.cancelJobsOf(player.getUUID(),
                job -> jobStillAllowed(player, job, facts, policy));
        if (cancelled > 0) {
            DeltaMod.LOGGER.info(
                    "Delta permission change cancelled jobs (§19.4): actor={} ({}) "
                            + "oldLevel={} newLevel={} cancelled={}",
                    player.getUUID(), player.getName().getString(),
                    event.getOldLevel().level().id(), event.getNewLevel().level().id(),
                    cancelled);
        }
        PermissionSummary.send(player);
    }

    /**
     * Whether a job's gate still passes under the player's CURRENT facts:
     * undo jobs resolve {@code history.undo}; tool jobs resolve the
     * mutation gate ({@code use} + the job's own {@code editor.tool.<key>}
     * + creative) with facts re-gathered for that tool key.
     */
    private static boolean jobStillAllowed(ServerPlayer player, OpJob job,
            PlayerFacts baseFacts, PermissionSettings policy) {
        String toolKey = job.toolKey();
        if (toolKey == null) {
            return OpAdmission.hasHistoryUndo(baseFacts, policy);
        }
        return OpAdmission.hasMutation(OpRequestHandler.playerFacts(player, toolKey), policy);
    }
}
