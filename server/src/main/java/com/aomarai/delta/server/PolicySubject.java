package com.aomarai.delta.server;

import java.util.function.Predicate;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionSet;

/**
 * The actor side of a block policy decision (§33.9 scoping, §25.3
 * audit): identity for the audit line, plus permission-group
 * membership for {@code @group:}-scoped rules. The console is the
 * trusted operator channel (§19.5) but holds NO permission groups —
 * scoped rules never apply to it, while unscoped rules bind it like
 * everyone (§33.9: enforcement is server-side, on every channel).
 *
 * <p>Public because pipeline callers span packages (the dev harnesses
 * in {@code server.dev} submit console-shaped ops); factory and
 * audit helpers stay package-private.
 */
public record PolicySubject(String actorId, String actorName, Predicate<String> hasGroup) {

    /** The console actor (§19.5): no groups, audit label "console". */
    public static final PolicySubject CONSOLE =
            new PolicySubject("console", "console", group -> false);

    /** A player actor: group membership via permission atoms (§19.4). */
    static PolicySubject ofPlayer(ServerPlayer player) {
        PermissionSet permissions = player.permissions();
        return new PolicySubject(player.getUUID().toString(), player.getName().getString(),
                group -> {
                    try {
                        return permissions.hasPermission(
                                Permission.Atom.create(Identifier.parse(group)));
                    } catch (RuntimeException e) {
                        // Malformed group node in config: the rule cannot
                        // apply. §26.1 philosophy — warn-and-skip, never
                        // crash a request; the ruleset build already warns
                        // on entry syntax.
                        return false;
                    }
                });
    }

    /** Audit label (§25.3 field notes): "uuid (name)". */
    String auditLabel() {
        return actorId + " (" + actorName + ")";
    }
}
