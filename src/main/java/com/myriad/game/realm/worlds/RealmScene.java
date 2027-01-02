package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmTerrain;
import java.util.List;
import java.util.Map;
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

    record Frame(Site site, long tick, List<Member> members, Set<UUID> presses, Map<UUID,String> issued) {
        public Frame {
            members = List.copyOf(members);
            presses = Set.copyOf(presses);
            issued = Map.copyOf(issued);
            if (!issued.isEmpty() && !issued.keySet().equals(presses))
                throw new IllegalArgumentException("Each live press requires one issued action");
        }

        /** Direct fixture actions have no earlier network frame. */
        public Frame(Site site, long tick, List<Member> members, Set<UUID> presses) {
            this(site,tick,members,presses,Map.of());
        }

        /** Only the server supplies action keys, based on the last offer authorizing the input. */
        public static Frame live(Site site, long tick, List<Member> members, Map<UUID,String> commands) {
            return new Frame(site,tick,members,commands.keySet(),commands);
        }

        public boolean pressed(Member member) { return member.canAct() && presses.contains(member.id()); }

        public boolean matches(Member member,String action) {
            return pressed(member) && (issued.isEmpty() || action.equals(issued.get(member.id())));
        }
    }

    /** Only public or personally visible points. A missing hint revokes the previous offer. */
    record Hint(String key, Vec3 point, int remaining, boolean actionable) {}

    /** Decorative material only. The shared corridor and the footprint remain owned by TrialGround. */
    default RealmTerrain.Tile floor(Site s,int x,int z,RealmTerrain.Tile base) { return base; }

    default List<RealmTerrain.Cell> layout(Site site) { return List.of(); }
    void tick(Frame frame);
    Hint hint(Member viewer);
    default boolean allows(ServerPlayer viewer, ServerPlayer target) { return true; }
    default boolean allowsBody(ServerPlayer viewer, net.minecraft.world.entity.Entity body) { return true; }
    default com.myriad.game.realm.Worldbearer.Pose beast(ServerPlayer viewer) { return null; }
    default net.minecraft.core.Direction localUp(ServerPlayer viewer) { return null; }
    default com.myriad.game.realm.RealmGate.Window window(ServerPlayer viewer) { return null; }
    default com.myriad.game.realm.TideBasin.View water(ServerPlayer viewer) { return null; }
    default boolean seated(UUID actor) { return false; }
    /** Restore temporary player flags before vanilla saves a departing player. */
    default void disconnect(ServerPlayer player) {}
    default void close(Site site) {}
}
