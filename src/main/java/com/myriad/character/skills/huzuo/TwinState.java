package com.myriad.character.skills.huzuo;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.combat.effect.*;
import com.myriad.game.arena.*;
import com.myriad.game.lane.*;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.training.*;
import com.myriad.network.Packets;
import com.myriad.network.payload.*;
import com.myriad.player.*;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.*;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

/** One per hero life. Body indices never follow the camera. The player is the sole economic participant. */
public final class TwinState {
    static final Map<UUID,TwinState> ACTIVE=new HashMap<>();
    private static long epoch;
    static long newEpoch() { return ++epoch; }
    ServerPlayer p;
    final PlayerData data;
    final ServerLevel level;
    final Duet.Chain chain=new Duet.Chain();
    final OperaLines lines=new OperaLines(this);
    final Solo solo=new Solo(this);
    final Company company=new Company(this);
    final TwinAttack attack=new TwinAttack(this);
    final Partner partner=new Partner(this);
    ActorEntity actor;
    boolean wei,close,enhanced,inherit,buffer;
    long sequence=++epoch, ready, ban, arrival, trickReady, hasteUntil, bridgeHaste, rollUntil,
            veilUntil, disguise, ambush, ropeUntil, lineUntil, alarm, warning, busy, last=-1;
    long pressed=-1, toggle, lastInput, launch, partnerStrikeUntil;
    int lesson, swapDuration;
    double work;
    TwinRules.Switch transition;
    LivingEntity rope;
    Vec3 lineA,lineB;
    final Set<UUID> lineCaught=new HashSet<>();
    Opening.Show show;
    float reserve,previousMax;
    boolean inFlightBasic;
    private TwinState(ServerPlayer p) {
        this.p=p;
        data=PlayerDataProvider.get(p);
        level=p.level();
        previousMax=reserve=p.getMaxHealth();
        actor=spawn(p.position().subtract(forward().scale(2)),false);
        actor.setYRot(p.getYRot());
        actor.setXRot(p.getXRot());
        stats();
    }
    public static TwinViewPayload spectatorView(ServerPlayer player) {
        var state = ACTIVE.get(player.getUUID());
        return state == null ? null : state.snapshot();
    }

    static TwinState of(ServerPlayer p) {
        return ACTIVE.computeIfAbsent(p.getUUID(),id->new TwinState(p));
    }
    ActorEntity spawn(Vec3 at,boolean paper) {
        if (!legal(at)) at=nearest(at,3);
        if (at==null) at=p.position();
        var e=new ActorEntity(ModEntities.ACTOR.get(),level);
        e.state=this;
        e.paper=paper;
        if (!paper) e.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(1);
        e.setPos(at);
        e.setYRot(p.getYRot());
        e.look(!wei,false,false,false);
        level.addFreshEntity(e);
        return e;
    }
    public static ServerPlayer owner(Entity e) {
        if (e instanceof ActorEntity a && a.state!=null) return a.state.p;
        return e instanceof ServerPlayer hero?hero:null;
    }
    /** Server-side visibility subjects only. Never publish the ownership or reserves to an opponent. */
    public static List<ActorEntity> actors(ServerPlayer owner) {
        var state = ACTIVE.get(owner.getUUID());
        if (state == null || state.p != owner || state.level != owner.level()) return List.of();
        var result = new ArrayList<ActorEntity>();
        if (state.actor != null && state.actor.isAlive()) result.add(state.actor);
        for (var paper : state.company.papers) if (paper.actor().isAlive()) result.add(paper.actor());
        return List.copyOf(result);
    }

    /** Opponents see the same costumes on the reserve and the paper actors. Do not expose
     * identity, owner-side flags, health or even a preferred ordering to the observer. */
    public static List<Vec3> visibleActors(ServerPlayer viewer, ServerPlayer owner) {
        var s = ACTIVE.get(owner.getUUID());
        if (s == null || s.p != owner || s.level != viewer.level() || SkillTargets.sameTeam(viewer, owner)) return List.of();
        var points = new ArrayList<Vec3>();
        addVisibleActor(viewer, s.actor, points);
        for (var paper : s.company.papers) addVisibleActor(viewer, paper.actor(), points);
        if (points.size() > 1) {
            points.sort(Comparator.comparingDouble(Vec3::x).thenComparingDouble(Vec3::y).thenComparingDouble(Vec3::z));
        }
        return List.copyOf(points);
    }

    private static boolean visibleBody(ServerPlayer viewer, ActorEntity body) {
        return VisionSystem.tactical(viewer) ? VisionSystem.canSee(viewer, body)
                : VisionSystem.canSeePosition(viewer, body.position());
    }

    private static void addVisibleActor(ServerPlayer viewer, ActorEntity body, List<Vec3> points) {
        if (body != null && SkillTargets.enemy(viewer, body) && !VisionSystem.invisibleTo(viewer,body)
                && viewer.distanceToSqr(body) <= VisionSystem.PLAYER_VISION_RADIUS * VisionSystem.PLAYER_VISION_RADIUS
                && visibleBody(viewer, body) && viewer.hasLineOfSight(body)) {
            points.add(body.getBoundingBox().getCenter());
        }
    }

    public static boolean remoteLeech(ServerPlayer p) {
        var s=ACTIVE.get(p.getUUID());
        return s!=null && s.inFlightBasic;
    }
    public static float healPartner(ServerPlayer p,float amount) {
        var s=ACTIVE.get(p.getUUID());
        if (s==null || !s.partnerAlive()) return 0;
        float heal=Math.max(0,Math.min(amount,p.getMaxHealth()-s.reserve));
        s.reserve+=heal;
        return heal;
    }
    public static boolean isPartner(Entity e) { return e instanceof ActorEntity a && !a.paper; }
    public static void clear(ServerPlayer p) {
        var s=ACTIVE.remove(p.getUUID());
        if (s==null) return;
        s.attack.clear();
        s.company.clear();
        s.removeActor();
        s.reveal();
        s.modifiers(false);

        if (p.connection!=null && !p.isRemoved()) Packets.sendToPlayer(p,TwinViewPayload.reset(++epoch));
    }
    void removeActor() {
        if (actor==null) return;
        ModShieldSystem.clearFor(actor.getUUID());
        SilenceSystem.clearFor(actor.getUUID());
        ActionTime.clearTarget(actor.getUUID());
        KnockbackBuffer.clear(actor.getUUID());
        actor.discard();
        actor=null;
    }
    public static void clearAll() {
        for (var s:List.copyOf(ACTIVE.values())) clear(s.p);
        TwinReconnect.clear();
    }
    public static void refill(ServerPlayer p) {
        var s=ACTIVE.get(p.getUUID());
        if (s!=null) { s.ready=0; s.attack.reset(); }
    }
    public static void tick(ServerPlayer p) {
        if (!"huzuo".equals(PlayerDataProvider.get(p).getCharacterId())) {
            if (ACTIVE.containsKey(p.getUUID())) clear(p);
            return;
        }
        if (!TrainingGround.canFight(p) || !p.isAlive() || p.isSpectator() || com.myriad.game.HeroRespawnSystem.isWaiting(p)) return;
        var s=of(p);
        if (s.level!=p.level() || s.p!=p) { clear(s.p); return; }
        if (s.last==s.now()) return;
        s.last=s.now();
        s.update();
    }
    public static void finishTick(net.minecraft.server.MinecraftServer server) {
        for (var s : List.copyOf(ACTIVE.values())) {
            if (s.level.getServer() == server && !com.myriad.game.duel.Duels.participant(s.p.getUUID())) s.solo.resolve();
        }
    }

    public static void finishDuelTick(ServerPlayer player) {
        var s = ACTIVE.get(player.getUUID());
        if (s != null && s.p == player) s.solo.resolve();
    }

    public static void reconnect(ServerPlayer oldPlayer, ServerPlayer player) {
        for (var s : ACTIVE.values()) {
            if (s.p == oldPlayer) {
                s.p = player;
                s.sequence = newEpoch();
                s.lastInput = 0;
                s.stats();
            }
            if (s.solo.killer == oldPlayer) s.solo.killer = player;
            if (s.solo.last == oldPlayer) s.solo.last = player;
            if (s.show != null && s.show.target == oldPlayer) s.show.target = player;
            if (s.rope == oldPlayer) s.rope = player;
            var mark = s.chain.marks.remove(oldPlayer);
            if (mark != null) s.chain.marks.put(player, mark);
        }
    }
    long now() { return DuelClock.now(p); }
    int rank(int index) { return data.skillLevel(node(index).getId()); }
    static AbilitySkill node(int i) { return FirstGroupSkills.node("huzuo",i); }
    Cast context(int i) { return AbilityRuntime.context(p,node(i)); }
    boolean solo() { return solo.deadline>0; }
    boolean partnerAlive() { return actor!=null && actor.isAlive() && reserve>0; }
    boolean controlled() {
        return data.getBuff("g1_root")>0 || data.getBuff("g1_stun")>0 || SilenceSystem.isSilenced(p)
                || KnockbackBuffer.recentlyForced(p) || p.hasEffect(MobEffects.LEVITATION);
    }
    boolean free() { return !solo.pending() && transition==null && show==null && busy<=now(); }
    LivingEntity body(boolean forWei) { return forWei==wei?p:actor; }
    double ad(boolean forWei) {
        double active=p.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
        if (forWei==wei) return active;
        return active+(forWei?TwinRules.WEI_ATTACK_BONUS:-TwinRules.WEI_ATTACK_BONUS);
    }
    double bonusAd() { return bonusAd(wei); }
    double bonusAd(boolean fromWei) {
        return ad(fromWei)-CharacterType.HUZUO.initialAd()-(fromWei ? TwinRules.WEI_ATTACK_BONUS : 0);
    }
    static float hp(LivingEntity e) {
        if (isPartner(e)) return ((ActorEntity)e).state.reserve;
        return JiarenManager.isJiaren(e.getUUID())?JiarenManager.hp(e.getUUID()):e.getHealth();
    }
    static float max(LivingEntity e) {
        if (isPartner(e)) return owner(e).getMaxHealth();
        return JiarenManager.isJiaren(e.getUUID())?JiarenManager.MAX_HP:e.getMaxHealth();
    }
    void bonus(LivingEntity t,double amount) {
        if (t.isAlive()) context(0).damage(t,(float)amount,DamageCalc.Kind.PHYSICAL,false);
    }
    void refundE() {
        var key=node(rank(5)>0?5:4).getId()+(wei?"":"_reserve");
        data.setCooldown(key,(int)Math.ceil(.6*data.getCooldown(key)));
    }
    void resetWeiQ() {
        var key=node(2).getId()+(wei?"":"_reserve");
        data.setCooldown(key,0);
        PlayerDataProvider.syncToClient(p);
    }
    void cue(String name,Vec3 at) {
        cue(name,at,.62f,1f);
    }
    void cue(String name,Vec3 at,float volume,float pitch) {
        level.playSound(null,BlockPos.containing(at),ModSounds.opera(name),net.minecraft.sounds.SoundSource.PLAYERS,volume,pitch);
    }
    void learn(int step) { if (step==lesson && TrainingGround.isTraining(p)) lesson++; }
    Vec3 forward() { return Vec3.directionFromRotation(0,p.getYRot()); }
    Vec3 home() {
        if (com.myriad.game.duel.Duels.participant(p.getUUID())) return null;
        var pos=TrainingGround.isTraining(p)?TrainingGroundMap.SPAWN:LaneSystem.fountainPoint(data.getFaction());
        return pos==null?null:Vec3.atBottomCenterOf(pos);
    }
    boolean home(Vec3 at) {
        var base=home();
        return base!=null && base.distanceToSqr(at)<=Math.pow(TrainingGround.isTraining(p)?2:LaneSystem.FOUNTAIN_RADIUS,2);
    }
    boolean legal(Vec3 at) {
        if (com.myriad.game.duel.Duels.participant(p.getUUID())) {
            return at != null && com.myriad.game.duel.DuelArena.allowed(at) && AbilityTargeting.canStand(p, at);
        }
        return at!=null && (TrainingMode.isEnabled(p) || !MatchArena.isArenaLevel(level) || MapSystem.contains(at.x,at.z))
                && AbilityTargeting.canStand(p,at);
    }
    Vec3 nearest(Vec3 at,int radius) {
        if (legal(at)) return at;
        for (int i=1;i<=radius;i++) for (int y:new int[]{0,1,-1}) for (int a=0;a<8;a++) {
            var v=at.add(Math.sin(a*Math.PI/4)*i,y,Math.cos(a*Math.PI/4)*i);
            if (legal(v)) return v;
        }
        return null;
    }
    boolean clear(Vec3 a,Vec3 b) {
        return level.clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS;
    }
    void move(Vec3 to,float yaw,float pitch) {
        p.teleportTo(level,to.x,to.y,to.z,Set.of(),yaw,pitch,true);
        p.setDeltaMovement(Vec3.ZERO);
        p.resetFallDistance();
    }
    void reveal() {
        if (veilUntil!=0) p.removeEffect(MobEffects.INVISIBILITY);
        veilUntil=ambush=0;
    }
    void hide(int ticks) {
        veilUntil=now()+ticks;
        p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY,ticks,0,false,false));
    }
    void enter() {
        reveal();
        if (!wei && arrival>now() && !solo()) {
            company.add(p.position(),false,Company.Kind.ENTRY,30,Vec3.ZERO);
            if (enhanced) company.add(p.position().add(forward().z,0,-forward().x),false,Company.Kind.ENTRY,30,Vec3.ZERO);
            cue("paper",p.position(),.46f,1.08f);
            arrival=0;
        }
    }
    public static void input(ServerPlayer p,TwinInputPayload input) {
        var s=ACTIVE.get(p.getUUID());
        if (s==null || p!=s.p || p.level()!=s.level || s.sequence!=input.sequence() || input.serial()<=s.lastInput
                || !AbilityRuntime.valid(p) || !"huzuo".equals(s.data.getCharacterId())
                || !p.getMainHandItem().is(ModItems.RED_THREAD.get()) || !BasicAttackSystem.canAttackNow(p,s.data)) return;
        s.lastInput=input.serial();
        if (s.solo.pending()) return;
        int key=input.key();
        if (key==4) {
            if (s.free() && !s.solo() && s.pressed<0) {
                if (p.isShiftKeyDown()) {
                    if (s.now()>=s.toggle) { s.toggle=s.now()+20; s.partner.order(s.partner.mode==0?1:0); }
                } else s.pressed=s.now();
            }
            return;
        }
        if (key>=6 && key<=TwinRules.STOP) {
            long since=s.pressed;
            s.pressed=-1;
            if (since<0 || !s.free() || s.solo()) return;
            // Never reinterpret an early order as a swap or a delayed tap as a stop.
            if (s.now()-since >= TwinRules.HOLD_TICKS) {
                if (key == TwinRules.STOP) s.partner.order(4);
                else if (key <= 9) s.partner.order(key-6);
            } else if (key == TwinRules.TAP) {
                s.inherit=input.inherit();
                s.begin();
            }
            return;
        }
        if (key==5 && s.transition!=null && s.transition.close()) { s.buffer=true; return; }
        if (!s.free() || s.data.getBuff("g1_stun")>0) return;
        if (key==5) s.attack.start();
        if (key>=0 && key<4 && !SilenceSystem.isSilenced(p)) SkillSystem.cast(p,key);
    }
    void begin() {
        if (!free() || !partnerAlive() || controlled() || now()<ready || AbilityRuntime.channeling(p)
                || AbilityRuntime.moving(p) || AbilityRuntime.winding(p)!=null || !legal(actor.position())) return;
        transition=TwinRules.tier(p.distanceTo(actor),rank(1),reserve<.3*p.getMaxHealth());
        work=transition.ticks();
        launch=now();
        buffer=false;
        if (!transition.close()) transferCue();
        if (transition.lockUltimate()) cue("mask_swap",actor.position(),.52f,.95f);
    }
    // Renew against actual action progress. Never publish the path between the bodies.
    private void transferCue() {
        var c=context(0);
        int progress=(int)Math.round(99*(1-work/transition.ticks()));
        int life=Math.clamp((int)Math.ceil(work),1,3);
        AbilityVisuals.following(c,AbilityVfxGeometry.CHARGE,p,.55,progress,life);
        if (transition.lockUltimate())
            AbilityVisuals.following(c,AbilityVfxGeometry.PILLAR,actor,new Vec3(0,1.9,0),.75,2+progress,life);
    }
    void swap(boolean forced) {
        var from=p.position();
        var to=actor.position();
        float yaw=p.getYRot(),pitch=p.getXRot(),hp=p.getHealth();
        float otherYaw=actor.getYRot(),otherPitch=actor.getXRot();
        // The entity IDs stay with the hit boxes. Existing marks and ropes follow their original bodies.
        for (var other:ACTIVE.values()) {
            var marks=other.chain.marks;
            var mine=marks.remove(p);
            var theirs=marks.remove(actor);
            if (mine!=null && !forced) marks.put(actor,mine);
            if (theirs!=null) marks.put(p,theirs);
            if (other.rope==p) other.rope=forced?null:actor;
            else if (other.rope==actor) other.rope=p;
        }
        partner.exchange();
        LaneSystem.swapActor(p,actor);
        actor.setPos(from);
        actor.setYRot(yaw);
        actor.setXRot(pitch);
        wei=!wei;
        move(to,inherit&&!forced?yaw:otherYaw,inherit&&!forced?pitch:otherPitch);
        p.setHealth(reserve);
        reserve=forced?0:hp;
        partner.order(1);
        stats();
        sequence=++epoch;
        pressed=-1;
        if (!forced) {
            swapDuration=transition.cooldown();
            ready=now()+swapDuration;
            close=transition.close();
            if (transition.lockUltimate()) ban=now()+40;
            if (!close) AbilityVisuals.emit(context(0),AbilityVfxGeometry.BURST,to,to.add(forward()),
                    .65,OperaCues.ARRIVE,8,false);
            arrival=close?now()+40:0;
            enhanced=close && chain.enhanced;
            if (close) chain.enhanced=false;
            if (rank(1)>0) company.add(from,!wei,Company.Kind.TRICK,30,Vec3.ZERO);
            OperaCues.costume(context(0),to,wei ? OperaCues.SWAP_JADE : OperaCues.SWAP_RED,true);
            learn(0);
            cue(wei?"swap_wei":"bell",to,wei?.70f:.62f,1f);
            WeaponPosePayload.play(p, WeaponPosePayload.Move.IAI_PICK, 10);
            lines.say(wei?"to_wei":"to_zuo",false);
        }
        transition=null;
        PlayerDataProvider.syncToClient(p);
        if (!forced && buffer && !controlled()) attack.start();
        buffer=false;
    }
    public static void hurt(ServerPlayer p,Entity source,float amount) {
        var s=ACTIVE.get(p.getUUID());
        if (s==null || amount<=0 || !(source instanceof ServerPlayer) || source==p) return;
        s.reveal();
        s.solo.interrupt();
        if (s.transition!=null && !s.transition.close()) s.interruptTransfer();
    }
    public static float hurtActor(ActorEntity a, Entity source,float amount) {
        var s=a.state;
        if (s==null || a.isRemoved() || amount<=0 || !Float.isFinite(amount)) return 0;
        if (a.paper) { s.company.breakPaper(a,source); return 0; }
        float dealt=Math.min(s.reserve,amount);
        s.reserve-=dealt;
        a.damageCooldownTime=3;
        s.warning=s.now()+40;
        s.partner.recall=0;
        if (s.reserve<=0) s.solo.down(false,source);
        return dealt;
    }
    void interruptTransfer() {
        if (transition!=null && !transition.close()) {
            var c=context(0);
            AbilityVisuals.emit(c,AbilityVfxGeometry.BURST,p.position(),p.position().add(forward()),
                    .52,OperaCues.SHATTER,6,true);
        }
        transition=null;
        buffer=false;
    }
    void update() {
        long now=now();
        if (solo.pending()) return;
        if (pressed>=0 && now-pressed>200) pressed=-1;
        if (transition!=null) {
            if (controlled() || !partnerAlive()) interruptTransfer();
            else if (now>launch && (work-=ActionTime.multiplier(p.getUUID(),now))<=0) {
                if (legal(actor.position()) && actor.level()==level) swap(false); else interruptTransfer();
            } else if (!transition.close() && now>launch && (now-launch)%3==0) transferCue();
        }
        if (actor!=null && reserve>0) {
            partner.tick();
            if (now%4==0 && p.distanceToSqr(actor)<64*64) {
                var foot=p.position().add(0,.16,0);
                var dest=actor.position().add(0,.16,0);
                if (clear(foot,dest)) AbilityVisuals.emit(context(0),AbilityVfxGeometry.BEAM,foot,dest,.036,0,5,true);
                if (partner.walking && partner.waypoint!=null)
                    AbilityVisuals.emit(context(1),AbilityVfxGeometry.BEAM,dest,partner.waypoint.add(0,.16,0),.055,0,5,true);
            }
        }
        if (show!=null) show.tick();
        if (ropeUntil>now) {
            if (!Invitation.linked(this)) ropeUntil=0;
            else if ((ropeUntil-now)%4==TwinRules.ROPE_WINDOW_TICKS%4 && ropeUntil-now<TwinRules.ROPE_WINDOW_TICKS)
                OperaCues.accent(this,rope,OperaCues.THREAD_LOCK,(int)Math.min(4,ropeUntil-now));
        }
        if (lineUntil>now) Tightrope.trip(this);
        if (veilUntil>now) {
            boolean seen=!context(3).enemies(p.position(),3).stream().filter(t->t instanceof ServerPlayer).toList().isEmpty();
            if (seen) p.removeEffect(MobEffects.INVISIBILITY);
            else if (!p.hasEffect(MobEffects.INVISIBILITY)) hide((int)(veilUntil-now));
        }
        lines.tick();
        company.tick();
        chain.tick(now);
        attack.tick();
        stats();
        if (now%3==0 || now==launch+3 || now==launch+5) publishCostumes();
        if (p.connection!=null && (now%2==0 || transition!=null || now==launch+3))
            Packets.sendToPlayer(p,snapshot());
    }
    private void publishCostumes() {
        for (var viewer:level.players()) {
            boolean ally=viewer==p || SkillTargets.sameTeam(viewer,p);
            boolean flip=!ally && disguise>now();
            if (viewer.distanceToSqr(p)<=96*96 && (ally || VisionSystem.canSee(viewer,p)))
                Packets.sendToPlayer(viewer,new TwinPosePayload(p.getId(),wei^flip,false,solo()));
            if (actor!=null) costume(viewer,actor,!wei^flip,ally);
            for (var paper:company.papers) costume(viewer,paper.actor(),paper.wei(),ally);
        }
    }
    private void costume(ServerPlayer viewer,ActorEntity body,boolean form,boolean ally) {
        if (viewer.distanceToSqr(body)<=96*96 && (ally || visibleBody(viewer, body)))
            Packets.sendToPlayer(viewer,new TwinPosePayload(body.getId(),form,ally && body.paper(),false));
    }
    int cd(int i,boolean forWei) { return data.getCooldown(node(i).getId()+(wei==forWei?"":"_reserve")); }
    int left(long until) { return (int)Math.max(0,until-now()); }
    private int orderMask() {
        // An unloaded reserve cannot be swapped into, but can still be called back.
        if (!free() || solo() || actor==null || reserve<=0) return 0;
        if (!partnerAlive()) return (1<<0) | (1<<1) | (1<<4);
        int available = (1<<0) | (1<<1) | (1<<4);
        if (home()!=null) available |= 1<<3;
        if (pressed>=0 && legal(AbilityTargeting.ground(p,32,true))) available |= 1<<2;
        return available;
    }

    Duet.Mark displayedMark() {
        return chain.marks.values().stream().max(Comparator.comparingLong(m->Math.max(m.until,m.applause))).orElse(null);
    }
    TwinViewPayload snapshot() {
        var at=solo()?solo.mask:actor.position();
        var vec=at.subtract(p.position());
        int flags=(partner.blocked?1:0)|(warning>now()?2:0)|(alarm>now()?4:0)|(actor!=null && actor.controlled()?8:0)|(partner.recall>0?16:0);
        int e=rank(5)>0?5:4,r=rank(7)>0?7:6;
        var marked=displayedMark();
        int recast=(!wei && ropeUntil>now())?1:0;
        if (!wei && company.target(false)!=null) recast|=2;
        if (company.target(true)!=null) recast|=8;
        return new TwinViewPayload(sequence,wei?1:0,Math.round(p.getHealth()),Math.round(p.getMaxHealth()),Math.round(reserve),
                (int)Math.round(vec.length()),(int)Math.toDegrees(Math.atan2(-vec.x,vec.z)),actor==null?0:(int)actor.getYRot(),
                cd(2,false),cd(3,false),cd(e,false),cd(2,true),cd(3,true),cd(e,true),cd(r,wei),left(ready),
                transition==null?0:(int)Math.ceil(work),transition==null?(ready>now()?swapDuration:0):transition.ticks(),partner.mode,flags,
                left(solo.deadline),solo.channel,left(solo.fatigue),TrainingGround.isTraining(p)?lesson+1:0,
                marked==null?0:left(marked.until),marked==null?0:left(marked.applause),recast,company.swaps,
                (wei?attack.wei:attack.zuo).count,orderMask());
    }
    void stats() {
        modifiers(true);
        if (actor==null) return;
        float max=p.getMaxHealth();
        if (max>previousMax && data.getLevel()==partner.priorLevel && reserve>0) reserve+=max-previousMax;
        partner.priorLevel=data.getLevel();
        previousMax=max;
        reserve=Math.min(max,reserve);
        actor.setHealth(Math.max(1,1000*reserve/max));
        actor.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(p.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE)+(wei?-TwinRules.WEI_DEFENSE_BONUS:TwinRules.WEI_DEFENSE_BONUS));
        actor.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(p.getAttributeValue(ModAttributes.MAGIC_RESISTANCE));
        actor.look(!wei,disguise>now(),partner.walking,now()<partnerStrikeUntil);
    }
    private void modifiers(boolean live) {
        modify(p.getAttribute(ModAttributes.PHYSICAL_ATTACK),live&&wei?TwinRules.WEI_ATTACK_BONUS:0,false);
        modify(p.getAttribute(ModAttributes.PHYSICAL_DEFENSE),live&&wei?TwinRules.WEI_DEFENSE_BONUS:0,false);
        double boost=(now()<hasteUntil?TwinRules.speed(rank(1)):0)+(now()<bridgeHaste?.06+.02*rank(4):0)
                +(now()<ambush?.175+.025*rank(3):0)+solo.speed();
        modify(p.getAttribute(Attributes.MOVEMENT_SPEED),live?boost:0,true);
    }
    private static final Identifier MOD=Identifier.parse("myriad:opera");
    private static void modify(AttributeInstance attr,double amount,boolean scale) {
        if (attr==null) return;
        var old=attr.getModifier(MOD);
        if (old!=null && old.amount()==amount) return;
        if (old!=null) attr.removeModifier(MOD);
        if (amount!=0) attr.addTransientModifier(new AttributeModifier(MOD,amount,scale?
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL:AttributeModifier.Operation.ADD_VALUE));
    }
}
