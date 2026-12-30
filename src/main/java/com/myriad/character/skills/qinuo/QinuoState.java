package com.myriad.character.skills.qinuo;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.training.*;
import com.myriad.network.Packets;
import com.myriad.network.payload.*;
import com.myriad.player.*;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.phys.*;
import static com.myriad.character.skills.qinuo.OrbitRules.*;

/** Per-life server state. Only camera changes issue an input generation. */
public final class QinuoState {
    static final Map<UUID,QinuoState> ACTIVE = new HashMap<>();
    private static long generation;
    ServerPlayer p;
    final PlayerData data;
    final ServerLevel level;
    final Magazine mag = new Magazine();
    final Drone[] guns = {new Drone(0),new Drone(1)};
    final Map<LivingEntity,Long> shredded = new HashMap<>();
    // A cast or flight owns its receipt. Do not pin the target, caster or finished actions.
    final List<Set<Object>> seen = java.util.stream.IntStream.range(0,4)
            .mapToObj(i -> Collections.newSetFromMap(new WeakHashMap<Object,Boolean>())).toList();
    boolean assembling;
    long voice, lastAttack=-1;
    final List<OrbitShot> shots = new ArrayList<>();
    long sequence = ++generation;
    int selected, charges = 2, stacks, lesson, alarm;
    public static int trainingStep(ServerPlayer p) {
        var s=ACTIVE.get(p.getUUID());
        return s==null?0:s.lesson;
    }
    public static void resumeTraining(ServerPlayer p,int step) {
        if (step>0 && TrainingGround.isTraining(p) && "qinuo".equals(PlayerDataProvider.get(p).getCharacterId())) of(p).lesson=step;
    }
    public static void refill(ServerPlayer p) {
        var s=ACTIVE.get(p.getUUID());
        if (s==null) return;
        s.charges=2;
        s.repairReady=s.overclockReady=0;
        for (var gun:s.guns) gun.qReady=gun.wReady=0;
        if (s.suit!=null) { s.suit.charges=2; s.suit.q=s.suit.w=0; }
        if (s.base!=null) s.base.q=s.base.w=0;
    }
    long nextCharge, repairReady, overclockReady, pairReady, stackUntil, lastShot = -100,
        focusUntil, boostUntil, markUntil, enhanceUntil, combat, lastHit, linkBlocked, hold = -1;
    double energy = 25, supply, recovery, regroup, lift, spread, incoming;
    boolean lastRifle, recallAll;
    LivingEntity resonating, mark, tracked, aggressor, building;
    long followUntil, trackUntil;
    Vec3 markedAt, anchor;
    private Vec3 remoteAim;
    private float remoteYaw;

    public static boolean bodyLocked(ServerPlayer player) {
        var s = ACTIVE.get(player.getUUID());
        return s != null && s.p == player && s.level == player.level() && s.anchor != null && player.isAlive();
    }

    Vec3 aim() { return remoteAim == null ? p.getLookAngle() : remoteAim; }

    Vec3 forward(double distance) {
        return Vec3.directionFromRotation(0, remoteAim == null ? p.getYRot() : remoteYaw).scale(distance);
    }

    private void pose(boolean controlling) {
        if (p.connection != null && !p.isRemoved())
            WeaponPosePayload.play(p, controlling ? WeaponPosePayload.Move.REMOTE_CONTROL : WeaponPosePayload.Move.RELAX,
                    controlling ? 10 : 3);
    }

    int mode; // 0 rifle, 1 Falcon, 2 Chongming, 3 armor, 4 core
    long expires, switchAt;
    int switching;
    Fortress.Base base;
    SkyArmor.Suit suit;
    private double castLeft;
    private Runnable release, cancel;
    private double interruptBelow;
    private long lastTick = Long.MIN_VALUE;
    private QinuoState(ServerPlayer player) {
        p = player;
        level = player.level();
        data = PlayerDataProvider.get(p);
        combat = now();
    }
    public static QinuoViewPayload spectatorView(ServerPlayer player) {
        var state = ACTIVE.get(player.getUUID());
        return state == null ? null : OrbitView.snapshot(state);
    }

    static QinuoState of(ServerPlayer p) {
        return ACTIVE.computeIfAbsent(p.getUUID(), id -> new QinuoState(p));
    }
    public static void reconnect(ServerPlayer oldPlayer, ServerPlayer player) {
        for (var state : ACTIVE.values()) {
            if (state.p == oldPlayer) {
                state.p = player;
                state.sequence = ++generation;
            }
            if (state.resonating == oldPlayer) state.resonating = player;
            if (state.mark == oldPlayer) state.mark = player;
            if (state.tracked == oldPlayer) state.tracked = player;
            if (state.aggressor == oldPlayer) state.aggressor = player;
            var until = state.shredded.remove(oldPlayer);
            if (until != null) state.shredded.put(player, until);
        }
    }

    public static void clear(ServerPlayer p) {
        var s = ACTIVE.remove(p.getUUID());
        if (s == null) return;
        if (s.anchor != null) s.pose(false);
        s.mode = 0;
        OrbitView.rifle(p,Gun.RAPID);
        s.suit = null;
        s.modifiers(0,0);
        Matrix.expire(s,Long.MAX_VALUE);
        ModShieldSystem.removeSource(p,SkyArmor.SHIELD);
        for (var shot : s.shots) shot.close();
        if (p.connection != null && !p.isRemoved()) Packets.sendToPlayer(p,QinuoViewPayload.reset(++generation));
    }
    public static void clearAll() {
        for (var s : List.copyOf(ACTIVE.values())) clear(s.p);
    }
    long now() { return DuelClock.now(p); }
    int rank(int index) { return data.skillLevel(FirstGroupSkills.node("qinuo",index).getId()); }
    Cast context(int index) { return AbilityRuntime.context(p,FirstGroupSkills.node("qinuo",index)); }
    boolean free() { return mode == 0 && release == null && switching == 0; }
    boolean stunned() { return data.getBuff("g1_stun") > 0 || p.isSpectator() || !p.isAlive(); }
    boolean piloting() { return mode == 1 || mode == 2; }
    boolean marked() { return mark != null && mark.isAlive() && markUntil > now(); }
    int usable() { return (guns[0].broken()?0:1) + (guns[1].broken()?0:1); }
    Gun gun() { return Gun.values()[(guns[0].placed()?1:0) + (guns[1].placed()?2:0)]; }
    int recharge() {
        return AbilityRuntime.effectiveCooldownTicks(p,data,FirstGroupSkills.node("qinuo",3).getCooldownTicks(rank(3)));
    }
    double speed() { return p.getAttributeValue(ModAttributes.ATTACK_SPEED); }
    double ad() { return p.getAttributeValue(ModAttributes.PHYSICAL_ATTACK); }
    double capacity() {
        double extra = p.getAttributeValue(ModAttributes.MAX_MANA) - FirstGroupGrowth.maxMana(CharacterType.QINUO,data.getLevel());
        return 100 + Math.clamp(Math.floor(extra/20),0,20);
    }
    double breath() { return AttributeSpecializations.Option.BREATH.value(data); }
    double floor() {
        double bonus = p.getAttributeValue(ModAttributes.MANA_REGEN) - breath()
                - FirstGroupGrowth.innateStats(CharacterType.QINUO,data.getLevel()).manaRegen();
        return 25 + Math.clamp(bonus,0,10);
    }
    void gain(double amount) {
        if (suit != null) return;
        energy = Math.min(capacity(),energy + amount * (1 + .02 * breath()));
        if (energy >= 100) lesson(4);
    }
    boolean pay(double cost) {
        if (energy < cost || suit != null) return false;
        energy -= cost;
        return true;
    }
    public static boolean needsSupply(ServerPlayer p) {
        var s = ACTIVE.get(p.getUUID());
        return s != null && s.suit == null && s.energy < s.capacity();
    }
    public static void supply(ServerPlayer p, double mana, boolean start) {
        var s = ACTIVE.get(p.getUUID());
        if (s == null) return;
        if (start) s.supply = 0;
        if (s.suit != null) return;
        double amount = Math.min(10-s.supply,mana/20);
        s.supply += amount;
        s.energy = Math.min(s.capacity(),s.energy+amount);
    }
    public static void takedown(ServerPlayer p) {
        var s = ACTIVE.get(p.getUUID());
        if (s != null) { s.combat = s.now(); s.gain(12); }
    }
    public static void hurt(ServerPlayer p,Entity source,float amount) {
        var s = ACTIVE.get(p.getUUID());
        if (s == null || !(source instanceof ServerPlayer enemy) || !SkillTargets.hostile(p,enemy) || amount <= 0) return;
        s.lastHit = s.combat = s.now();
        if (!com.myriad.game.lane.VisionSystem.tactical(p)
                || com.myriad.game.lane.VisionSystem.personallySeesHero(p,enemy)) {
            s.aggressor = enemy;
            s.incoming = Math.toDegrees(Math.atan2(p.getX()-enemy.getX(),enemy.getZ()-p.getZ()));
        } else s.aggressor = null;
        if (s.piloting()) s.leave();
    }
    void lesson(int step) {
        if (lesson == step && TrainingGround.isTraining(p)) lesson++;
    }
    void camera(int next) {
        boolean wasLocked = anchor != null;
        remoteAim = null;
        mode = next;
        sequence = ++generation;
        hold = -1;
        switching = 0;
        anchor = piloting() || next==4 ? p.position() : null;
        if (wasLocked || anchor != null) pose(anchor != null);
        sync();
    }
    void leave() {
        if (mode == 3) SkyArmor.exit(this);
        else {
            release = cancel = null;
            camera(0);
        }
    }
    void sync() {
        if (p.connection != null) Packets.sendToPlayer(p,OrbitView.snapshot(this));
    }
    void windup(int ticks,int interruptible,Runnable done,Runnable interrupted) {
        castLeft = ticks;
        interruptBelow = ticks - interruptible;
        release = done;
        cancel = interrupted;
    }
    double remaining() { return release == null ? 0 : castLeft; }
    private void advanceCast(double rate) {
        if (release == null) return;
        boolean abort = stunned() && castLeft > interruptBelow;
        if (!abort && (castLeft -= rate) > 1e-6) return;
        Runnable callback = abort ? cancel : release;
        release = cancel = null;
        callback.run();
    }
    Drone aimed(double range) {
        Vec3 from = p.getEyePosition();
        Vec3 end = AbilityGeometry.clip(p,from,from.add(p.getLookAngle().scale(range)));
        Drone best = null;
        for (var g : guns) if (g.placed() && g.pos.distanceToSqr(from) <= range*range
                && g.box().inflate(.28).clip(from,end).isPresent()
                && (best == null || from.distanceToSqr(g.pos) < from.distanceToSqr(best.pos))) best = g;
        return best;
    }
    void special() {
        if (!free()) return;
        if (p.isShiftKeyDown()) {
            if (repairReady > now()) return;
            var g = guns[selected].broken() ? guns[selected] : guns[1-selected];
            if (!g.broken() || !pay(30)) return;
            g.repair();
            repairReady = now()+400;
            OrbitView.sound(this,"repair");
        } else if (mag.loading()) {
            if (mag.attempt()) WeaponPosePayload.play(p, WeaponPosePayload.Move.MARK_TICK, 5);
        } else if (mag.begin(gun())) {
            OrbitView.sound(this,"reload");
            WeaponPosePayload.play(p, WeaponPosePayload.Move.CALIBRATE, gun().reload);
        }
    }
    public static void input(ServerPlayer p,QinuoInputPayload input) {
        var s = ACTIVE.get(p.getUUID());
        if (s == null || s.p != p || s.level != p.level() || s.sequence != input.sequence()
                || !AbilityRuntime.valid(p) || !"qinuo".equals(s.data.getCharacterId())
                || !BasicAttackSystem.canAttackNow(p,s.data) || s.stunned()
                || !p.getMainHandItem().is(ModItems.ORBIT.get())) return;
        if (!input.valid()) return;
        int key = input.key();
        if (s.piloting() || s.mode == 4) {
            s.remoteYaw = input.yaw();
            s.remoteAim = Vec3.directionFromRotation(input.pitch(), input.yaw());
        }
        if (key == QinuoInputPayload.AIM) return;
        if (key == 5) { if (s.lastAttack!=s.now()) { s.lastAttack=s.now(); s.attack(); } return; }
        if (SilenceSystem.isSilenced(p) || key < 0 || key > 6) return;
        if (key == 6) {
            if (s.hold >= 0 && s.now()-s.hold < 8) {
                s.hold = -1;
                Formation.confirm(s,false);
            }
            return;
        }
        if (s.mode != 0) { s.derived(key); return; }
        if (!s.free()) return;
        if (key == 4) { s.special(); return; }
        if (key == 1 && !p.isShiftKeyDown()) {
            if (s.rank(3)==0) { InputFailure.UNLEARNED.send(p); return; }
            if (s.hold < 0) s.hold = s.now();
            return;
        }
        if (key>=0 && key<4) {
            var selected=FirstGroupSkills.resolve(CharacterType.QINUO,key,s.data.getSkillLevels());
            if (selected==null || s.data.skillLevel(selected.getId())<=0) { InputFailure.UNLEARNED.send(p); return; }
        }
        if (key == 3 && s.base != null) { Fortress.enter(s); return; }
        SkillSystem.cast(p,key);
    }
    private void derived(int key) {
        if (switching != 0 || key >= 4) return;
        if (piloting()) NeuralLink.command(this,key);
        else if (release == null && mode == 3) SkyArmor.command(this,key);
        else if (release == null && mode == 4) Fortress.command(this,key);
    }
    private static final double ARMOR_SHOT_SCALE = .18;

    /** One projectile hitting its first target. Never instantiate state, roll spread or spend ammunition. */
    public static float previewBasicDamage(ServerPlayer player, double attack) {
        var state = ACTIVE.get(player.getUUID());
        if (state == null) return (float) (attack * Gun.RAPID.scale);
        if (state.p != player || state.level != player.level()) return 0;
        if (state.mode == 3) return (float) (attack * ARMOR_SHOT_SCALE);
        if (state.mode != 0) return 0; // Remote and fortress shots are skills.
        var gun = state.gun();
        return (float) (attack * (gun.scale * state.mag.nextMultiplier(gun)));
    }

    private void attack() {
        if (release != null || switching != 0 || regroup > 0 || recovery > 0 || AbilityRuntime.channeling(p)) return;
        if (piloting()) { guns[mode-1].manual(this); return; }
        var gun = gun();
        boolean rifle = mode == 0;
        double multiplier = rifle ? mag.fire(gun) : 1;
        if (multiplier == 0) {
            if (mag.begin(gun)) {
                OrbitView.sound(this,"reload",.44f,1f);
                WeaponPosePayload.play(p, WeaponPosePayload.Move.CALIBRATE, gun.reload);
            }
            return;
        }
        if (rifle || mode == 3) com.myriad.combat.BasicAttackSystem.released(p);
        else if (mode == 4) base.revealedUntil = now() + com.myriad.game.lane.VisionSystem.COMBAT_REVEAL_TICKS;
        var c = context(rifle?2:mode==3?6:7);
        double scale = rifle ? gun.scale*multiplier : mode==3 ? ARMOR_SHOT_SCALE : .24*k(base.rank);
        double rate = rifle ? speed()*gun.shots : mode==3 ? speed()*6 : 4;
        recovery = Math.max(-.99,recovery)+20/Math.max(.1,rate);
        var shotMove = mode == 3 ? WeaponPosePayload.Move.MOBILE_SHOT
                : rifle && gun == Gun.RAIL ? WeaponPosePayload.Move.CANNON_SHOT
                : WeaponPosePayload.Move.CANNON_BASIC;
        WeaponPosePayload.play(p, shotMove, shotMove == WeaponPosePayload.Move.CANNON_SHOT ? 6 : 4);
        if (rifle && mag.loading()) {
            // Last round emptied the magazine and mag.fire() silently began reloading: broadcast reload cue & audio.
            OrbitView.sound(this, "reload", .44f, 1f);
            WeaponPosePayload.play(p, WeaponPosePayload.Move.CALIBRATE, gun.reload);
        }
        lastShot = now();
        Vec3 aim = aim();
        if (rifle) {
            double cone = gun == Gun.RAPID ? .012 : gun == Gun.SUPPRESS ? .014 + spread : 0;
            cone *= (focusUntil>now()?.5:1)*(p.isShiftKeyDown()?.4:1);
            aim = aim.add(p.getRandom().nextGaussian()*cone,p.getRandom().nextGaussian()*cone,
                    p.getRandom().nextGaussian()*cone).normalize();
            spread = Math.min(.07,spread+.012);
        }
        OrbitShot.fire(this,c,mode==4?base.core:p.getEyePosition(),aim,rifle?gun.range:mode==3?12:20,
                scale,rifle && gun==Gun.PIERCE?2:1,rifle?gun.weight():mode==3?1.0/6:0,null,null,
                IncomingDamage.Impact.KEEP_PLAYER_MOTION);
        if (rifle) switch (gun) {
            case RAIL -> OrbitView.sound(this,"rail",.62f,1f);
            case PIERCE -> OrbitView.sound(this,"pierce",.46f,1.04f);
            case SUPPRESS -> OrbitView.sound(this,"shot",.20f,1.14f);
            default -> OrbitView.sound(this,"shot",.25f,1f);
        } else if (mode == 3) OrbitView.sound(this,"shot",.28f,.88f);
        else OrbitView.sound(this,base.core,"pierce",.42f,.86f);
    }
    private static void modify(AttributeInstance attr,String suffix,double bonus) {
        if (attr == null) return;
        Identifier id = Identifier.parse("myriad:qinuo_"+suffix);
        var old = attr.getModifier(id);
        if ((old==null?0:old.amount()) == bonus) return;
        attr.removeModifier(id);
        if (bonus != 0) attr.addTransientModifier(new AttributeModifier(id,bonus,AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }
    void modifiers(double speed,double movement) {
        modify(p.getAttribute(ModAttributes.ATTACK_SPEED),"speed",speed);
        modify(p.getAttribute(Attributes.MOVEMENT_SPEED),"move",movement);
    }
    public static void tick(ServerPlayer p) {
        var old = ACTIVE.get(p.getUUID());
        if (old!=null && (p.level()!=old.level || old.p!=p || old.data!=PlayerDataProvider.get(p)
                || !"qinuo".equals(old.data.getCharacterId()))) clear(old.p);
        if (!"qinuo".equals(PlayerDataProvider.get(p).getCharacterId()) || !TrainingGround.canFight(p)) return;
        of(p).advance();
    }
    private void advance() {
        long t = now();
        if (t == lastTick) return;
        lastTick = t;
        double rate = ActionTime.multiplier(p.getUUID(),t);
        if (hold>=0 && (stunned() || SilenceSystem.isSilenced(p) || !p.getMainHandItem().is(ModItems.ORBIT.get()))) hold=-1;
        if (hold >= 0 && t-hold>=8) {
            hold = -1;
            Formation.confirm(this,true);
        }
        if (charges<2 && t>=nextCharge) { charges++; nextCharge = t+recharge(); }
        if (recovery > 0) recovery -= rate; else recovery = 0;
        regroup = Math.max(0,regroup-rate);
        if (lastShot+5<t) spread = Math.max(0,spread-.01);
        if (t>stackUntil) stacks = 0;
        Matrix.expire(this,t);
        if (suit==null) {
            if (mag.loading() && !assembling) {
                int reward = mag.advance(rate);
                if (!mag.loading() && mag.perfect()) {
                    if (reward>0) { gain(reward); lesson(0); }
                    OrbitView.sound(this,"perfect");
                }
            } else if (mag.rounds(gun())==0 && mag.begin(gun())) {
                OrbitView.sound(this,"reload",.44f,1f);
                WeaponPosePayload.play(p, WeaponPosePayload.Move.CALIBRATE, gun().reload);
            }
            energy = Math.min(energy,capacity());
            if (t-combat>120 && energy>floor()) energy = Math.max(floor(),energy-.25);
        }
        if (piloting() && (stunned() || expires<=t || !guns[mode-1].linked(this))) leave();
        if (mode==4 && (stunned() || base==null)) leave();
        if (switching!=0 && stunned()) leave();
        if (anchor!=null) {
            if (p.distanceToSqr(anchor)>.25) leave();
            else {
                p.setDeltaMovement(Vec3.ZERO);
                if (t % 5 == 0) pose(true);
            }
        }
        if (switching != 0 && t>=switchAt) {
            if (switching==4 && base!=null && !stunned() && p.distanceToSqr(base.core)<=9) camera(4);
            else camera(0);
        }
        if (suit != null && (t >= expires || !ModShieldSystem.hasSource(p, SkyArmor.SHIELD))) {
            release = cancel = null;
            SkyArmor.exit(this);
        }
        advanceCast(rate);
        if (suit!=null) SkyArmor.tick(this);
        if (base!=null) Fortress.tick(this);
        double passive = stacks * (rank(0)>0?resonanceSpeed(rank(0)):0);
        double as = passive + (suit!=null?.15+suit.tier*.10:0) + (base!=null && base.inside(p.position())?fortBonus(base.rank):0);
        modifiers(as,passive*.5+(suit!=null?.1+suit.tier*.05:0));
        if (t%4==0) alarm = 0;
        for (var g : guns) g.tick(this,rate);
        for (var shot : List.copyOf(shots)) if (!shot.step()) { shot.close(); shots.remove(shot); }
        if (t%2 == 0 || lastShot==t) sync();
        OrbitView.devices(this);
    }
}
