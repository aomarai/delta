package com.aomarai.delta.server.dev;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * A {@link CommandSourceStack} that records every success/failure string
 * the command path sends, then delegates to the real source (console
 * sink) — capture proves the notification arrived at the source, the
 * delegation keeps production behaviour intact. Shared by the dev
 * harnesses (extracted from {@link EndToEndHarness}'s nested class in
 * #70 so the benchmark leg reuses it instead of duplicating it).
 */
final class CapturingSource extends CommandSourceStack {

    private final List<String> sent = new ArrayList<>();

    CapturingSource(MinecraftServer server, ServerLevel level, Entity entity, String name) {
        super(server, Vec3.ZERO, Vec2.ZERO, level, LevelBasedPermissionSet.OWNER, name,
                Component.literal(name), server, entity);
    }

    @Override
    public void sendSuccess(Supplier<Component> supplier, boolean overlay) {
        sent.add(supplier.get().getString());
        super.sendSuccess(supplier, overlay);
    }

    @Override
    public void sendFailure(Component message) {
        sent.add(message.getString());
        super.sendFailure(message);
    }

    boolean sawKey(String key) {
        for (String s : sent) {
            if (s.contains(key)) {
                return true;
            }
        }
        return false;
    }
}
