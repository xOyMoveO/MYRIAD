package com.myriad.game.duel;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.character.skills.jie.JieState;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.character.skills.qinuo.QinuoState;
import com.myriad.character.skills.yinzhe.GuState;
import com.myriad.combat.DeathEventSystem;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.player.EntityState;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerLifecycleSystem;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

/** Combat lasts through the end of the decision tick. A lethal hit never starts a normal respawn. */
public final class DuelCombat {
    private static final Map<UUID, Exposure[]> EXPOSURES = new HashMap<>();
    private static final Set<UUID> FALLEN = new HashSet<>();
    private static final Map<Entity,UUID> OBJECTS = new HashMap<>();

    private DuelCombat() {}

    /** Each real body owns its partial second, escalation and consecutive time back inside. */
    static final class Exposure {
        private int outside;
        private int safe;

        float step(Vec3 foot, Vec3 center, double radius, float maximum) {
            double dx = foot.x - center.x, dz = foot.z - center.z;
            if (dx * dx + dz * dz <= radius * radius) {
                if (++safe >= 40) outside = 0;
                return 0;
            }
            safe = 0;
            if (++outside % 20 != 0) return 0;
            // 2/40, 3/40, 4/40, 5/40, then 6/40. Do not round before subtracting.
            return maximum * Math.min(6, outside / 20 + 1) / 40f;
        }
    }

    /** A hit on the opening tick must already see both of a twin hero's real bodies. */
    public static void begin() {
        for (var player : Duels.players()) TwinState.tick(player);
    }

    public static void tick(ServerPlayer player) {
        if (!Duels.fighting() || Duels.elapsed() < 1200 || FALLEN.contains(player.getUUID())) return;
        var bodies = EXPOSURES.computeIfAbsent(player.getUUID(), id -> new Exposure[]{new Exposure(), new Exposure()});
        var twins = TwinControls.read(player);
        int current = twins != null && twins.wei() ? 1 : 0;
        var center = DuelArena.center();
        double radius = Duels.radius();
        float max = player.getMaxHealth();
        if (twins != null && twins.partner() != null) {
            float loss = bodies[1 - current].step(twins.partner(), center, radius, max);
            if (loss > 0) twins.loseHealth(loss);
        }
        float loss = bodies[current].step(player.position(), center, radius, max);
        if (loss <= 0) return;
        // Environmental HP loss bypasses shield absorption, mitigation, leech and damage attribution.
        player.setHealth(Math.max(0, player.getHealth() - loss));
        if (player.getHealth() <= 0) DeathEventSystem.onLivingDeath(player, player.damageSources().generic());
    }

    /** Called after BOTH ring samples and all normal attacks, before any scoring. */
    public static void resolve() {
        for (var player : Duels.players()) TwinState.finishDuelTick(player);
    }

    public static double healthRatio(ServerPlayer player) {
        if (FALLEN.contains(player.getUUID())) return 0;
        var twins = TwinControls.read(player);
        double hp = player.getHealth();
        double max = player.getMaxHealth();
        if (twins != null) {
            hp += twins.partnerHealth();
            max *= 2;
        }
        return hp / max;
    }

    /** Keep the vanilla entity alive until both seats have finished this tick. */
    public static void died(ServerPlayer player, Entity killer) {
        player.setHealth(1);
        if (!Duels.fighting() || !Duels.players().contains(player) || !FALLEN.add(player.getUUID())) return;
        if (killer instanceof ServerPlayer enemy && enemy != player && Duels.participant(enemy.getUUID())) {
            AbilityRuntime.onHeroKilled(enemy, player);
        }
        Duels.died(player);
    }

    /** Only objects created during this fight are ours. No dimension-wide sweep at round change. */
    public static void track(Entity entity, ServerLevel level) {
        if (Duels.fighting() && entity instanceof Projectile projectile) {
            var owner = projectile.getOwner();
            if (owner != null && level == DuelArena.level(level.getServer())) trackOwned(projectile, owner.getUUID());
        }
    }

    public static void trackOwned(Entity entity, UUID owner) {
        if (Duels.fighting() && Duels.participant(owner)) OBJECTS.put(entity, owner);
    }

    public static boolean frozen(Entity entity) {
        if (!Duels.paused()) return false;
        ServerPlayer owner = TwinState.owner(entity);
        return owner != null ? Duels.participant(owner.getUUID()) : OBJECTS.containsKey(entity);
    }

    public static void freeze(ServerPlayer player) {
        if (!Duels.paused()) {
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
        }
        if (player.connection != null) player.connection.resetPosition();
    }

    /** Runtime tasks and projectiles outlive the old connection. Only rebind this authenticated seat. */
    public static void reconnect(ServerPlayer oldPlayer, ServerPlayer player) {
        if (!Duels.participant(player.getUUID()) || !oldPlayer.getUUID().equals(player.getUUID())
                || oldPlayer.level() != player.level()) return;
        AbilityRuntime.reconnect(oldPlayer, player);
        TacticalSupplySystem.reconnect(oldPlayer, player);
        SkillChargeSystem.reconnect(player);
        TwinState.reconnect(oldPlayer, player);
        BorrowedLife.reconnect(oldPlayer, player);
        QinuoState.reconnect(oldPlayer, player);
        GuState.reconnect(oldPlayer, player);
        JieState.reconnect(oldPlayer, player);
        com.myriad.character.skills.xuanchen.InkPortals.reconnect(oldPlayer, player);
        com.myriad.character.skills.hanze.FrostShatter.reconnect(oldPlayer, player);
        com.myriad.character.skills.cendu.CenduTideCrests.reconnect(oldPlayer, player);
        com.myriad.character.skills.shuo.ShuoCombat.reconnect(oldPlayer, player);
        com.myriad.character.skills.luoxia.LuoxiaBow.reconnect(oldPlayer, player);
        com.myriad.character.skills.rivet.RivetPush.reconnect(oldPlayer, player);
        OBJECTS.forEach((entity, owner) -> {
            if (entity instanceof Projectile projectile && owner.equals(player.getUUID()) && !entity.isRemoved())
                projectile.setOwner(player);
        });
        player.removeAllEffects();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            player.getInventory().setItem(i, oldPlayer.getInventory().getItem(i).copy());
        }
        player.containerMenu.broadcastChanges();
        for (var effect : oldPlayer.getActiveEffects()) {
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(effect));
        }
        player.setRemainingFireTicks(oldPlayer.getRemainingFireTicks());
        player.damageCooldownTime = oldPlayer.damageCooldownTime;
        player.fallDistance = oldPlayer.fallDistance;
        player.setDeltaMovement(oldPlayer.getDeltaMovement());
        player.syncVelocity = true;
    }

    public static void clear(ServerPlayer player) {
        UUID id = player.getUUID();
        com.myriad.game.lane.VisionSystem.clearDuelSight(player);
        PlayerLifecycleSystem.clearMatchPlayerState(player);
        TacticalSupplySystem.clearPlayer(player);
        KnockbackBuffer.clear(id);
        ActionTime.clearTarget(id);
        com.myriad.combat.effect.DeathRecaps.forget(id);
        com.myriad.combat.effect.ControlStatusSystem.forget(id);
        DeathEventSystem.beginHeroLife(id);
        var data = PlayerDataProvider.get(player);
        data.clearSkillCooldowns();
        data.clearPursuit();
        data.setStealthBonus(false);
        data.setLastCombatGameTime(-10000);
        for (var key : data.getBuffs().keySet()) data.setBuff(key, 0);
        var tags = EntityState.data(player);
        tags.remove("myriad_last_hero");
        tags.remove("myriad_last_hero_at");
        player.clearFire();
        player.removeAllEffects();
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        player.damageCooldownTime = 0;
        EXPOSURES.remove(id);
        FALLEN.remove(id);
        for (var object : List.copyOf(OBJECTS.keySet())) {
            if (!OBJECTS.remove(object, id)) continue;
            if (object instanceof Projectile) AbilityRuntime.untrackProjectile(object.getUUID());
            if (!object.isRemoved()) object.discard();
        }
        DuelClock.reset();
    }

    public static void stopped(MinecraftServer server) {
        FALLEN.clear();
        EXPOSURES.clear();
        OBJECTS.clear();
        DuelClock.reset();
    }
}
