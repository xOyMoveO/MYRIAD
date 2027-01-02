package com.myriad.game.ai;

import com.myriad.Myriad;
import com.myriad.combat.InputFailure;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.ai.engine.AiAllyEffects;
import com.myriad.game.ai.engine.AiSkillWarnings;
import com.myriad.game.ai.tactics.AiBrainFactory;
import com.myriad.game.ai.tactics.BuildAdaptation;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.game.lobby.MatchSpectators;
import com.myriad.network.RoomProtocol.*;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** A human seat never changes type. A controller lease and an offline body have separate lifetimes. */
public final class MatchControl {
    private MatchControl() {}
    private static final Map<UUID,Lease> leases=new LinkedHashMap<>();
    private static UUID round,organizer;
    private static boolean open=true;
    public static boolean canWatch(ServerPlayer p) { return !active() || open || MatchRooms.admin(p); }
    public static void seatOrganizer(MinecraftServer server) {
        if (organizer==null) return;
        var p=server.getPlayerList().getPlayer(organizer);
        if (p!=null && canWatch(p) && !MatchSpectators.watching(p)) MatchSpectators.enter(p);
        organizer=null;
    }
    private static long resumeAt=-1, savedAt;
    private static final Map<UUID,Hero> restored=new HashMap<>();
    private record Hero(com.myriad.player.PlayerData data,double x,double y,double z,float yaw,float pitch,
                        float health,boolean taken,int count,int ticks) {
        void apply(ServerPlayer p) {
            PlayerDataProvider.set(p,data);
            var role=com.myriad.character.CharacterType.byId(data.getCharacterId());
            if (role!=null) {
                com.myriad.character.CharacterType.applyInitialAttributes(p,role);
                com.myriad.player.LevelSystem.applyLevelAttributes(p,data.getLevel());
                com.myriad.character.FirstGroupGrowth.apply(p,data);
                com.myriad.player.InitialLoadout.applyWeaponLock(p,data);
            }
            var arena=MatchArena.arenaLevel(p.level().getServer());
            if (p instanceof AiHeroPlayer) p.snapTo(x,y,z,yaw,pitch);
            else if (GameManager.get().getPhase()==GameManager.Phase.PLAYING || GameManager.get().queuePreparationDeadline()>=0)
                p.teleportTo(arena,x,y,z,Set.of(),yaw,pitch,true);
            p.setHealth(health);
        }
    }
    private record Checkpoint(UUID match,long time,boolean cloud,boolean open,Bot config,List<MatchSeat> seats,Map<UUID,Hero> heroes) {}
    public static boolean recovering() { return resumeAt>=0 && active(); }

    public static com.google.gson.JsonElement checkpoint(MinecraftServer server) {
        var heroes=new HashMap<>(restored);
        for (var seat:AiMatchRuntime.seats()) {
            var id=seat.playerId();
            var l=leases.get(id);
            var p=l==null ? AiMatchRuntime.aiPlayer(id) : l.actor;
            if (p!=null) heroes.put(id,new Hero(PlayerDataProvider.get(p),p.getX(),p.getY(),p.getZ(),p.getYRot(),
                    p.getXRot(),p.getHealth(),l!=null && l.brain!=null,l==null?0:l.takeovers,l==null?0:l.ticks));
        }
        return MatchProgress.JSON.toJsonTree(new Checkpoint(round,server.overworld().getGameTime(),MatchArena.cloudforge(),
                open,config,AiMatchRuntime.seats(),heroes));
    }

    public static void restore(MinecraftServer server,com.google.gson.JsonElement json) {
        var saved=MatchProgress.JSON.fromJson(json,Checkpoint.class);
        var gm=GameManager.get();
        if (saved==null || saved.cloud!=MatchArena.cloudforge() || !gm.sameRoster(saved.match,saved.seats)
                || !MatchArena.refreshReadiness(server)) throw new IllegalStateException("Invalid room checkpoint");
        clear();
        round=saved.match; open=saved.open; config=saved.config; savedAt=saved.time;
        restored.putAll(saved.heroes);
        AiMatchRuntime.registerSeats(round,saved.seats);
        for (var seat:AiMatchRuntime.humanSeats()) {
            var l=new Lease();
            var h=restored.get(seat.playerId());
            if (h!=null) { l.ticks=h.ticks; l.takeovers=h.count; }
            leases.put(seat.playerId(),l);
        }
        resumeAt=server.overworld().getGameTime()+2400;
        for (var p:server.getPlayerList().getPlayers()) if (leases.containsKey(p.getUUID())) reconnect(p);
    }

    /** Only room clocks advance while waiting for original clients. Combat resumes once. */
    public static boolean waitForPlayers(MinecraftServer server) {
        if (!recovering()) return false;
        long now=server.overworld().getGameTime();
        boolean observer=viewers(server);
        boolean ready=leases.isEmpty()?observer:leases.values().stream().allMatch(l->l.loaded && l.actor!=null && l.disconnected<0);
        if (!ready && now<resumeAt) return true;
        resumeAt=-1;
        if (!ready && leases.values().stream().noneMatch(l->l.loaded && l.disconnected<0)
                && (!observer || config==null)) return stop();
        var gm=GameManager.get();
        gm.resumeAfterWait(now-savedAt);
        HeroRespawnSystem.delay(now-savedAt);
        boolean live=gm.getPhase()==GameManager.Phase.PLAYING;
        var arena=MatchArena.arenaLevel(server);
        try {
            if (live || gm.queuePreparationDeadline()>=0) {
                for (var ai:AiMatchRuntime.spawnAiHeroes(server,arena,null)) {
                    var h=restored.remove(ai.getUUID());
                    if (h!=null) h.apply(ai);
                }
            }
            for (var e:leases.entrySet()) {
                var l=e.getValue();
                var h=restored.remove(e.getKey());
                boolean online=server.getPlayerList().getPlayer(e.getKey())!=null;
                if (!online && live && h!=null) {
                    var seat=AiMatchRuntime.seat(e.getKey());
                    var profile=new com.mojang.authlib.GameProfile(seat.playerId(),seat.profileName());
                    l.actor=l.body=new AiHeroPlayer(server,arena,profile,round,seat.seatIndex(),seat.displayName());
                    h.apply(l.body); AiMatchRuntime.retain(l.body);
                    l.body.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                    l.disconnected=now-100;
                }
                if (!online) gm.pickDisconnect(e.getKey());
                if (live && (h!=null && h.taken || !online) && config!=null) {
                    l.away=true;
                    l.take();
                    if (h!=null && h.taken) l.takeovers=h.count;
                }
                l.last=now;
                if (online) MatchRooms.sync(l.actor);
            }
            restored.clear();
            graceUsed=!ready;
            MatchProgress.save(server);
            return false;
        } catch (RuntimeException ex) {
            Myriad.LOGGER.error("Failed to resume match {}",round,ex);
            return stop();
        }
    }
    private static Bot config;
    private static long epoch=System.currentTimeMillis(), grace=-1, unattended=-1;
    private static boolean all, graceUsed;
    private static final class Lease {
        long generation=++epoch, last=-1, disconnected=-1, sequence;
        boolean away, dead, loaded;
        int takeovers,ticks;
        ServerPlayer actor;
        AiHeroPlayer body;
        MatchSeat decision;
        AiSeatController brain;
        final AiMotionController movement=new AiMotionController();
        final AiSkillWarnings warnings=new AiSkillWarnings();
        final AiAllyEffects benefits=new AiAllyEffects();
        final BuildAdaptation adaptation=new BuildAdaptation();
        private void revokeTrialInputs() {
            if (actor==null) return;
            var trial=GameManager.realmTrial();
            var sky=GameManager.skyBattle();
            if (trial!=null) trial.handoff(actor);
            if (sky!=null) sky.handoff(actor);
        }
        void take() {
            if (brain!=null || config==null || actor==null) return;
            revokeTrialInputs();
            var original=AiMatchRuntime.seat(actor.getUUID());
            decision=new MatchSeat(round,original.seatIndex(),ParticipantType.AI,original.playerId(),
                    original.profileName(),original.displayName(),original.faction(),original.lockedCharacterId(),
                    config.difficulty(),config.assist());
            brain=AiBrainFactory.create(decision);
            takeovers++;
            brain.onSpawn(actor,decision);
            generation=++epoch;
        }
        void release() {
            revokeTrialInputs();
            if (brain!=null && actor!=null) brain.onCleanup(actor,decision);
            brain=null; decision=null; generation=++epoch;
            movement.clearLifeState(); warnings.clear(); benefits.clear();
            if (actor!=null) {
                actor.xxa=actor.zza=0;
                actor.setJumping(false);
                actor.setLastClientInput(net.minecraft.world.entity.player.Input.EMPTY);
            }
        }
    }
    public static void begin(MinecraftServer server,Bot settings,boolean spectators,UUID external) {
        clear(); open=spectators; organizer=external;
        config=settings;
        round=AiMatchRuntime.activeMatchId();
        for (var seat:AiMatchRuntime.humanSeats()) {
            Lease lease=new Lease();
            lease.actor=server.getPlayerList().getPlayer(seat.playerId());
            leases.put(seat.playerId(),lease);
        }
        MatchProgress.save(server);
    }
    public static boolean active() { return round!=null && round.equals(AiMatchRuntime.activeMatchId()); }
    public static void clear() {
        for (var l:leases.values()) if (l.brain!=null) l.release();
        restored.clear(); resumeAt=-1; open=true; organizer=null;
        leases.clear(); round=null; config=null; all=graceUsed=false; grace=unattended=-1;
    }
    public static boolean driving(ServerPlayer p) {
        if (p==null || !active()) return false;
        Lease l=leases.get(p.getUUID());
        return l!=null && l.actor==p && l.brain!=null && GameManager.get().getPhase()==GameManager.Phase.PLAYING;
    }
    /** A temporary controller gets the same observation contract as a regular AI.
     * The public seat, team and reward owner remain unchanged. */
    public static MatchSeat decisionSeat(UUID id) {
        var l=leases.get(id);
        return l!=null && l.decision!=null && driving(l.actor)?l.decision:AiMatchRuntime.seat(id);
    }

    public static boolean taken(UUID id) {
        var l=leases.get(id);
        return l!=null && l.brain!=null && active();
    }

    // Store the controller on the action, not on the target. Entity attachments survive chunk reloads.
    private static final String LAUNCH = "myriad_launch_controller";
    public static void trackLaunch(net.minecraft.world.entity.Entity entity,net.minecraft.server.level.ServerLevel level) {
        if (config==null || !(entity instanceof net.minecraft.world.entity.projectile.Projectile projectile)
                || !(projectile.getOwner() instanceof ServerPlayer p) || !leases.containsKey(p.getUUID())) return;
        var tag=com.myriad.player.EntityState.data(entity);
        if (!tag.contains(LAUNCH)) tag.putBoolean(LAUNCH, origin(p,null));
    }
    public static boolean origin(ServerPlayer actor,net.minecraft.world.entity.Entity direct) {
        if (config==null || !leases.containsKey(actor.getUUID())) return false;
        if (direct instanceof net.minecraft.world.entity.projectile.Projectile) {
            var tag=com.myriad.player.EntityState.data(direct);
            if (tag.contains(LAUNCH)) return tag.getBooleanOr(LAUNCH,false);
        }
        return com.myriad.character.ability.AbilityRuntime.sourceController(actor,driving(actor));
    }
    static AiStatAssist offensiveAssist() {
        return config==null?AiStatAssist.NONE:config.assist();
    }
    public static AiStatAssist assist(ServerPlayer p) { return driving(p)?config.assist():AiStatAssist.NONE; }
    public static AiMotionController motion(ServerPlayer p) {
        return p instanceof AiHeroPlayer ai?ai.motion():leases.get(p.getUUID()).movement;
    }
    public static AiSkillWarnings warnings(ServerPlayer p) {
        return p instanceof AiHeroPlayer ai?ai.aiConnection().warnings():leases.get(p.getUUID()).warnings;
    }
    public static AiAllyEffects benefits(ServerPlayer p) {
        return p instanceof AiHeroPlayer ai?ai.aiConnection().benefits():leases.get(p.getUUID()).benefits;
    }
    public static BuildAdaptation adaptation(ServerPlayer p) {
        return p instanceof AiHeroPlayer ai?ai.adaptation():leases.get(p.getUUID()).adaptation;
    }
    static InputFailure poll(ServerPlayer p) { return p instanceof AiHeroPlayer ai?ai.pollInputFailure():null; }
    static long sequence(ServerPlayer p) { return p instanceof AiHeroPlayer ai?ai.nextProgressSequence():++leases.get(p.getUUID()).sequence; }
    public static void observe(ServerPlayer p,CustomPacketPayload payload) {
        if (!driving(p)) return;
        if (payload instanceof com.myriad.network.payload.AbilityMotionPayload command) motion(p).acceptBoundedMotion(command);
        else if (payload instanceof com.myriad.network.NetworkSetup.DashPayload dash)
            motion(p).acceptDash(dash.dirX(),dash.dirY(),dash.dirZ(),dash.ticks());
        else if (payload instanceof com.myriad.network.NetworkSetup.ParabolicMotionPayload a)
            motion(p).acceptParabola(a.deltaX(),a.deltaY(),a.deltaZ(),a.arcHeight(),a.ticks());
        else if (payload instanceof com.myriad.network.NetworkSetup.StarPullMotionPayload pull)
            motion(p).acceptStarPull(pull.centerX(),pull.centerZ(),pull.strength(),pull.velocityBlend(),pull.ticks());
        else if (payload instanceof AbilityVfxPayload cue) {
            warnings(p).accept(p,cue); benefits(p).accept(p,cue);
        }
    }
    public static Control view(UUID id) {
        var l=leases.get(id);
        if (l==null || !active() || GameManager.get().getPhase()==GameManager.Phase.ENDED) return Control.NONE;
        if (recovering()) return new Control(l.generation,false,false,
                (int)Math.max(1,(resumeAt-(l.actor==null?savedAt:l.actor.level().getServer().overworld().getGameTime())+19)/20));
        return new Control(l.generation,l.brain!=null,l.last>=0 && !l.away && !l.dead && l.actor!=null
                && l.actor.level().getServer().overworld().getGameTime()-l.last>=600,0);
    }
    public static boolean allowAction(ServerPlayer p) {
        var l=leases.get(p.getUUID());
        if (l!=null && active() && (l.actor!=p || driving(p) || recovering())) return false;
        if (l!=null && active() && GameManager.get().getPhase()==GameManager.Phase.PLAYING) {
            l.last=p.level().getServer().overworld().getGameTime();
            l.away=false;
        }
        MatchRooms.activity(p);
        return true;
    }
    public static void input(ServerPlayer p,RoomRequest r) {
        Lease l=leases.get(p.getUUID());
        if (!active() || l==null || l.actor!=p || r.revision()!=l.generation) return;
        if (r.op()==Op.LOADED) { l.loaded=true; return; }
        if (recovering()) return;
        if (GameManager.get().getPhase()!=GameManager.Phase.PLAYING) return;
        if (l.brain!=null) {
            if (r.op()!=Op.WAKE || !l.loaded) return;
            l.release();
            l.away=false;
            l.last=p.level().getServer().overworld().getGameTime();
            notifyControl(p,false);
            all=false;
            MatchRooms.sync(p);
            MatchProgress.save(p.level().getServer());
        }
        l.last=p.level().getServer().overworld().getGameTime(); l.away=false;
    }
    private static void notifyControl(ServerPlayer actor,boolean taken) {
        if (actor==null) return;
        var message=net.minecraft.network.chat.Component.translatable(taken?"room.myriad.take":"room.myriad.release",actor.getName());
        for (var viewer:actor.level().getServer().getPlayerList().getPlayers()) {
            if (viewer!=actor && ModState.isActiveFor(viewer) && (GameManager.get().isParticipant(viewer.getUUID())
                    || MatchSpectators.watching(viewer))) viewer.sendSystemMessage(message);
        }
    }
    public static String tag(UUID id,boolean result) {
        var l=leases.get(id);
        if (l==null || config==null) return "";
        if (result) return l.takeovers>0?"AI ×"+l.takeovers+" · "+l.ticks/20+"s":"";
        var a=config.assist();
        return l.brain==null?"":"AI · "+config.difficulty().id()+(a.isDefault()?"":" "+a.damagePercent()+"/"+
                a.tankinessPercent()+"/"+a.incomePercent()+"/"+a.xpPercent()+"%");
    }
    public static boolean absent(UUID id) {
        var l=leases.get(id);
        return active() && l!=null && (l.away || l.disconnected>=0 || l.brain!=null);
    }
    public static boolean allAbsent() { return active() && all && (config!=null || leases.isEmpty()); }
    private static boolean viewers(MinecraftServer server) {
        for (var p:server.getPlayerList().getPlayers())
            if (!GameManager.get().isParticipant(p.getUUID()) && ModState.isActiveFor(p)
                    && MatchSpectators.watching(p) && MatchArena.isArenaLevel(p.level())) return true;
        return false;
    }
    private static boolean stop() { GameManager.get().interrupted(GameManager.get().serverForCheckpoint()); return true; }
    public static boolean draft(MinecraftServer server) {
        return leases.isEmpty() && !viewers(server) && stop();
    }
    private static void copy(ServerPlayer from,ServerPlayer to) {
        PlayerDataProvider.set(to,PlayerDataProvider.get(from));
        to.getAttributes().assignAllValues(from.getAttributes());
        to.setHealth(from.getHealth());
        to.setDeltaMovement(from.getDeltaMovement());
        for (int i=0;i<Math.min(from.getInventory().getContainerSize(),to.getInventory().getContainerSize());i++)
            to.getInventory().setItem(i,from.getInventory().getItem(i).copy());
        for (var effect:from.getActiveEffects())
            to.addEffect(new net.minecraft.world.effect.MobEffectInstance(effect));
    }
    public static boolean disconnect(ServerPlayer p) {
        Lease l=leases.get(p.getUUID());
        if (l==null || !active() || l.actor!=p || GameManager.get().getPhase()!=GameManager.Phase.PLAYING) return false;
        l.disconnected=p.level().getServer().overworld().getGameTime();
        l.loaded=false; l.generation=++epoch;
        return true;
    }
    private static void retain(MinecraftServer server,Lease l) {
        var old=l.actor;
        var seat=AiMatchRuntime.seat(old.getUUID());
        var body=new AiHeroPlayer(server,old.level(),old.getGameProfile(),round,seat.seatIndex(),seat.displayName());
        body.snapTo(old.position(),old.getYRot(),old.getXRot());
        copy(old,body);
        l.actor=l.body=body;
        AiMatchRuntime.retain(body);
        body.setGameMode(old.gameMode.getGameModeForPlayer());
    }
    /** Detach the offline actor BEFORE vanilla registers another entity with the same UUID. */
    public static void beforeLogin(ServerPlayer p) {
        var l=leases.get(p.getUUID());
        if (l!=null && l.body!=null) { AiMatchRuntime.release(l.body); l.body=null; }
    }
    public static void reconnect(ServerPlayer p) {
        var l=leases.get(p.getUUID());
        if (l==null || !active()) return;
        var old=l.actor;
        beforeLogin(p);
        l.actor=p; l.generation=++epoch; l.loaded=false;
        var snapshot=restored.get(p.getUUID());
        if (recovering() && snapshot!=null) snapshot.apply(p);
        else if (l.disconnected>=0 && old!=null && old!=p) {
            p.teleportTo(old.level(),old.getX(),old.getY(),old.getZ(),Set.of(),old.getYRot(),old.getXRot(),true);
            copy(old,p);
            p.setGameMode(old.gameMode.getGameModeForPlayer());
        }
        l.disconnected=-1;
        if (l.brain==null) { l.away=false; l.last=-1; }
    }
    public static boolean tick(MinecraftServer server,long now) {
        boolean wasAll=all, lastDrop=false;
        all=true;
        for (var entry:leases.entrySet()) {
            var l=entry.getValue();
            var p=server.getPlayerList().getPlayer(entry.getKey());
            if (p==null && l.disconnected<0) l.disconnected=now;
            if (p==null && l.body==null && l.actor!=null) {
                if (!MatchArena.isArenaLevel(l.actor.level())) {
                    var data=PlayerDataProvider.get(l.actor);
                    var slot=AiMatchRuntime.seat(entry.getKey());
                    var body=new AiHeroPlayer(server,MatchArena.arenaLevel(server),l.actor.getGameProfile(),
                            round,slot.seatIndex(),slot.displayName());
                    l.actor=l.body=body;
                    PlayerDataProvider.set(body,data);
                    AiMatchRuntime.retain(body);
                    GameManager.get().onPlayerJoin(body);
                } else retain(server,l);
            }
            if (p!=null && p!=l.actor) reconnect(p);
            if (l.last<0) l.last=now;
            boolean dead=l.actor==null || !l.actor.isAlive() || HeroRespawnSystem.isWaiting(l.actor);
            if (dead && p!=null) l.last++;
            if (l.dead && !dead && p!=null) l.last=Math.max(l.last,now-1000);
            if (!l.dead && dead && l.brain!=null) l.brain.onDeath(l.actor,l.decision);
            l.dead=dead;
            boolean due=p==null ? now-l.disconnected>=100 : !dead && now-l.last>=1200;
            if (!l.away && due) {
                l.away=true;
                lastDrop=p==null;
                if (!lastDrop) GameManager.get().idleSince(entry.getKey(),l.last);
                l.take();
                if (p!=null) MatchRooms.sync(p);
                if (l.brain!=null) notifyControl(l.actor,true);
                MatchProgress.save(server);
            }
            if (config!=null ? l.brain==null : !absent(entry.getKey())) all=false;
            if (l.brain!=null) l.ticks++;
            if (l.brain!=null && !dead) {
                try {
                    var sky=GameManager.skyBattle();
                    var trial=GameManager.realmTrial();
                    if (sky!=null && sky.guide(l.actor,now) || trial!=null && trial.guide(l.actor,now))
                        l.brain.tickProgressionOnly(l.actor,l.decision,AiActionGateway.INSTANCE,now);
                    else l.brain.tick(l.actor,l.decision,motion(l.actor),AiActionGateway.INSTANCE,now);
                    if (l.body==null) l.movement.step(l.actor,now);
                } catch (RuntimeException e) {
                    Myriad.LOGGER.error("Controller failed for {}",entry.getKey(),e);
                    return stop();
                }
            }
            if (l.body!=null) l.body.tickAuthoritative(now);
        }
        if (!all) { grace=unattended=-1; return false; }
        if (config==null && !leases.isEmpty()) {
            if (unattended<0) unattended=now;
            return now-unattended>=1200 && stop();
        }
        if (viewers(server)) { grace=-1; return false; }
        if (!wasAll && !graceUsed && lastDrop) { grace=now+600; graceUsed=true; }
        return now>=grace && stop();
    }
}
