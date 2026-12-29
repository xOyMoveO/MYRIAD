package com.myriad.game;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.duel.Duels;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.resources.Identifier;
import com.myriad.player.PlayerDataProvider;
import com.myriad.network.payload.UiFeedbackPayload;

/** Server-authoritative home shop and departure haste. No client position claims. */
public final class BaseRules {
    static final double SHOP_RADIUS = 10.0;
    private static final Identifier HASTE=Identifier.parse("myriad:base_haste");
    private static final class State { boolean inside; UiFeedbackPayload.ShopAccess shopAccess; long until,combatUntil; }
    private static final Map<UUID,State> STATES=new HashMap<>();
    private static Faction factionOf(ServerPlayer player) {
        var manager = GameManager.get();
        return manager == null ? null : manager.factionOf(player);
    }

    private static boolean inside(ServerPlayer player, BlockPos base) {
        return MatchArena.isArenaLevel(player.level()) && base != null
                && player.position().distanceToSqr(net.minecraft.world.phys.Vec3.atBottomCenterOf(base)) <= SHOP_RADIUS * SHOP_RADIUS;
    }
    public static boolean canBuyAttributes(ServerPlayer player) {
        if (Duels.participant(player.getUUID())) return false;
        if (GameManager.get() != null && GameManager.get().canPrepare(player)) return true;
        return TrainingGround.canFight(player) && (TrainingMode.isEnabled(player)
                || HeroRespawnSystem.isWaiting(player) || player.isAlive() && !player.isSpectator());
    }

    public static boolean canBuySupplies(ServerPlayer player) {
        if (Duels.participant(player.getUUID())) return false;
        if (com.myriad.game.intro.Trial.owns(player)) return player.isAlive() && player.getZ() < 26;
        if (GameManager.get() != null && GameManager.get().canPrepare(player)) return true;
        return TrainingGround.canFight(player) && (TrainingMode.isEnabled(player)
                || !HeroRespawnSystem.isWaiting(player) && player.isAlive() && !player.isSpectator() && inside(player, LaneSystem.fountainPoint(factionOf(player))));
    }

    static void syncShopAccess(ServerPlayer player) {
        var s = STATES.computeIfAbsent(player.getUUID(), id -> new State());
        syncShopAccess(player, s);
    }

    private static void syncShopAccess(ServerPlayer player, State s) {
        var access = new UiFeedbackPayload.ShopAccess(canBuyAttributes(player), canBuySupplies(player));
        if (!access.equals(s.shopAccess)) {
            s.shopAccess = access;
            UiFeedbackPayload.shopAccess(player, access);
        }
    }

    public static void tick(ServerPlayer player){
        if (Duels.participant(player.getUUID())) {
            var s = STATES.computeIfAbsent(player.getUUID(), id -> new State());
            if (s.inside || s.until != 0) stop(player, s);
            s.inside = false;
            syncShopAccess(player, s);
            return;
        }
        RecallSystem.tick(player);
        long now=player.level().getGameTime();var s=STATES.computeIfAbsent(player.getUUID(),id->new State());
        boolean inside = inside(player, LaneSystem.respawnPoint(factionOf(player)));
        syncShopAccess(player, s);
        boolean active=ModState.isActiveFor(player) && !TrainingGround.isTraining(player) && TrainingGround.canFight(player);
        if(active&&s.inside&&!inside&&now>=s.combatUntil&&player.isAlive()&&!player.isSpectator())s.until=now+100;
        s.inside=inside;
        if(!active||!player.isAlive()||player.isSpectator()||now>=s.until)stop(player,s);
        else {
            var speed=player.getAttribute(Attributes.MOVEMENT_SPEED);
            if(speed!=null&&!speed.hasModifier(HASTE))speed.addTransientModifier(new AttributeModifier(HASTE,1.80,AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            PlayerDataProvider.get(player).setBuff("base_haste",(int)(s.until-now));
        }
    }
    public static void combat(Entity victim,Entity attacker){
        RecallSystem.cancel(victim);RecallSystem.cancel(attacker);cancel(victim);if(attacker!=victim)cancel(attacker);
    }
    private static void cancel(Entity entity){if(entity instanceof ServerPlayer p){var s=STATES.computeIfAbsent(p.getUUID(),id->new State());s.combatUntil=p.level().getGameTime()+100;stop(p,s);}}
    private static void stop(ServerPlayer p,State s){s.until=0;var speed=p.getAttribute(Attributes.MOVEMENT_SPEED);if(speed!=null)speed.removeModifier(HASTE);PlayerDataProvider.get(p).setBuff("base_haste",0);}
    public static void logout(ServerPlayer p){RecallSystem.cancel(p);var s=STATES.remove(p.getUUID());if(s!=null)stop(p,s);}
    public static void clear(){RecallSystem.clear();STATES.clear();}
}
