package com.myriad.game.lobby;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.training.TrainingGround;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.chat.Component;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerCues;

/** Server-authoritative recall; no teleport destination is accepted from clients. */
public final class RecallSystem {
    public static final String DURATION_KEY = "recall_duration";
    private record Channel(Vec3 origin, long until, Faction faction, int duration) { }
    private static final Map<UUID, Channel> CHANNELS = new HashMap<>();
    private RecallSystem() { }
    private static boolean eligible(ServerPlayer p) {
        if (com.myriad.game.realm.worlds.RealmTrial.crewControls(p)) return false;
        if (com.myriad.game.duel.Duels.participant(p.getUUID())) return false;
        if (com.myriad.character.skills.jie.JieState.isolated(p)) return false;
        return p.isAlive() && !p.isSpectator() && !p.isPassenger() && ModState.isActiveFor(p)
                && (com.myriad.game.intro.Trial.owns(p) ? com.myriad.game.intro.Trial.canRecall(p) : com.myriad.game.arena.MatchArena.isArenaLevel(p.level()))
                && TrainingGround.canFight(p)
                && com.myriad.character.CharacterType.byId(PlayerDataProvider.get(p).getCharacterId()) != null;
    }
    public static int durationTicks() {
        return MatchArena.active() == MatchArena.Mode.DUEL ? 5 * 20 : 8 * 20;
    }
    public static void request(ServerPlayer p) {
        if (CHANNELS.containsKey(p.getUUID())) { cancel(p); return; }
        if (!eligible(p)||com.myriad.character.ability.SkillChargeSystem.active(p)) return;
        Faction faction = GameManager.get()==null ? PlayerDataProvider.get(p).getFaction() : GameManager.get().factionOf(p);
        if (!com.myriad.game.intro.Trial.owns(p) && LaneSystem.respawnPoint(faction)==null) {
            p.sendSystemMessage(Component.translatable("message.myriad.recall_no_base"));return;
        }
        int duration = durationTicks();
        CHANNELS.put(p.getUUID(),new Channel(p.position(),p.level().getGameTime()+duration,faction,duration));
        PlayerDataProvider.get(p).setBuff("recall",duration);
        PlayerDataProvider.syncToClient(p);
    }
    public static void tick(ServerPlayer p) {
        Channel c=CHANNELS.get(p.getUUID());if(c==null)return;
        Faction faction=GameManager.get()==null?PlayerDataProvider.get(p).getFaction():GameManager.get().factionOf(p);
        if(!eligible(p)||faction!=c.faction||p.position().distanceToSqr(c.origin)>.0225){cancel(p);return;}
        long remaining=c.until-p.level().getGameTime();
        if(remaining<=0){
            if (com.myriad.game.intro.Trial.owns(p)) {
                cancel(p);
                com.myriad.game.intro.Trial.recall(p);
                return;
            }
            var base=LaneSystem.respawnPoint(c.faction);
            cancel(p);
            if(base==null)return;
            Vec3 destination=Vec3.atBottomCenterOf(base).add(0,1,0);
            if(!p.level().noCollision(p,p.getBoundingBox().move(destination.subtract(p.position())))) {
                p.sendSystemMessage(Component.translatable("message.myriad.recall_blocked"));return;
            }
            if ("jie".equals(PlayerDataProvider.get(p).getCharacterId())) com.myriad.character.skills.jie.JieAudio.voice(p,"harvest");
            p.teleportTo(destination.x,destination.y,destination.z);
            p.setDeltaMovement(Vec3.ZERO);p.resetFallDistance();
            PlayerCues.arrival(p);
            return;
        }
        PlayerDataProvider.get(p).setBuff("recall",(int)remaining);
        if(remaining%5==0){
            PlayerCues.recallRing(p);
            PlayerDataProvider.syncToClient(p);
        }
    }
    public static int channelDuration(ServerPlayer p) {
        Channel channel = CHANNELS.get(p.getUUID());
        return channel == null ? 0 : channel.duration();
    }
    public static long pause(ServerPlayer p) {
        var channel=CHANNELS.remove(p.getUUID());
        if (channel==null) return 0;
        PlayerDataProvider.get(p).setBuff("recall",0);
        return channel.until;
    }
    public static void resume(ServerPlayer p,Vec3 at,long until) {
        var faction=PlayerDataProvider.get(p).getFaction();
        CHANNELS.put(p.getUUID(),new Channel(at,until,faction,MatchArena.active()==MatchArena.Mode.DUEL?100:160));
    }
    public static boolean isChanneling(ServerPlayer p) {
        return p != null && CHANNELS.containsKey(p.getUUID());
    }

    public static void cancel(Entity entity) {
        if(entity instanceof ServerPlayer p && CHANNELS.remove(p.getUUID())!=null){
            PlayerDataProvider.get(p).setBuff("recall",0);PlayerDataProvider.syncToClient(p);
        }
    }
    public static void clear(){CHANNELS.clear();}
}
