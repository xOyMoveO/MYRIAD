package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmTerrain;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** One server-thread experiment on a verified arena. Implementations are never draft-pool entries. */
public interface RealmScene {
    record Site(ServerLevel level, UUID session, boolean cherry, boolean strong, long seed, Vec3 center) {}

    record Member(ServerPlayer player, boolean guardian, boolean canAct, boolean interrupted) {
        public UUID id() { return player.getUUID(); }
        public Vec3 feet() { return player.position(); }
    }

    record Frame(Site site, long tick, List<Member> members, Set<UUID> presses) {
        public Frame {
            members = List.copyOf(members);
            presses = Set.copyOf(presses);
        }

        public boolean pressed(Member member) { return member.canAct() && presses.contains(member.id()); }
    }

    /** Only public or personally visible points. A missing hint revokes the previous offer. */
    record Hint(String key, Vec3 point, int remaining, boolean actionable) {}

    default List<RealmTerrain.Cell> layout(Site site) { return List.of(); }
    void tick(Frame frame);
    Hint hint(Member viewer);
    default boolean allows(ServerPlayer viewer, ServerPlayer target) { return true; }
    default boolean seated(UUID actor) { return false; }
    default void close(Site site) {}
}
