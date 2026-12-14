package com.myriad.client.firstperson.dagger;

import com.myriad.character.skills.cendu.CenduVfx;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.input.MeleeAssistInput;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;

import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Client ticks own the clocks. Rendering samples the same actor track in either camera. */
public final class CenduMotion {
    enum Cue { REST, PICK, PLANT, WATCH, KILL, WIN, POKE, LIFT, SIDE, HEAVY, SHORT,
        SEND, RETREAT, BRACE, RECOIL, TURN, SWEEP, RUSH, CHARGE }
    record Frame(Cue cue, float age, float weight, float speed, float lateral, float retreat,
                 float stop, float land, float turn, boolean full, float clock) {
        float push() {
            return switch(cue) {
                case POKE,LIFT,SIDE,HEAVY,SHORT,SEND,TURN,RUSH -> weight;
                case RECOIL -> -weight;
                default -> 0;
            };
        }
    }

    private static final WeakHashMap<Player,CenduMotion> tracks = new WeakHashMap<>();
    private Cue cue = Cue.REST;
    private long fullUntil;
    private int crestCount;
    private long joined=Long.MIN_VALUE;
    static float surge(Player p) {
        var t=track(p);
        return t.joined==Long.MIN_VALUE ? 1 : Math.clamp((p.level().getGameTime()-t.joined)/10f,0,1);
    }
    private int start, length, idle, combo, previous = -100, lastTick = -1, pendingKill = -100;
    private float speed, lateral, retreat, stop, land, turn, ready, point, close;
    private boolean grounded, swinging;
    private static CenduMotion track(Player p) { return tracks.computeIfAbsent(p, ignored -> new CenduMotion()); }
    private static boolean holding(Player p) {
        return p.isAlive() && !p.isSpectator() && p.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get());
    }
    private void begin(Cue next, int tick, int duration) {
        cue = next;
        start = tick;
        length = duration;
        idle = 0;
    }
    private static double distance(Minecraft mc) {
        if (!(mc.hitResult instanceof EntityHitResult hit) || !ClientDataHolder.canFight()
                || !MeleeAssistInput.hasAttackTarget(mc)) return -1;
        if (hit.getEntity() instanceof Player opponent && ClientDataHolder.faction() != null) {
            int team = ClientDataHolder.faction().ordinal() + 1;
            if (MatchTabOverlay.players().stream().noneMatch(e -> e.id().equals(opponent.getUUID())
                    && e.faction() > 0 && e.faction() != team && e.respawnTick() <= 0)) return -1;
        }
        return mc.player.getEyePosition().distanceTo(hit.getLocation());
    }
    static boolean attack(Player p) {
        var t = track(p);
        if (t.previous == p.tickCount) return t.cue == Cue.SHORT;
        double d = p == Minecraft.getInstance().player ? distance(Minecraft.getInstance()) : -1;
        boolean shortGrip = d > 0 && d < com.myriad.character.skills.cendu.TideRange.NORMAL;
        t.combo = p.tickCount - t.previous <= Math.max(22,p.getCurrentItemAttackStrengthDelay()+10)
                && t.cue != Cue.SHORT ? (t.combo+1)%4 : 0;
        t.previous = p.tickCount;
        t.begin(shortGrip ? Cue.SHORT : switch(t.combo) {
            case 1 -> Cue.LIFT;
            case 2 -> Cue.SIDE;
            case 3 -> Cue.HEAVY;
            default -> Cue.POKE;
        }, p.tickCount, shortGrip ? 10 : 14);
        t.pendingKill = -100;
        return shortGrip;
    }
    public static void kill(UUID id) {
        var mc = Minecraft.getInstance();
        var p = mc.level == null ? null : mc.level.getPlayerByUUID(id);
        if (p != null && holding(p))
            track(p).pendingKill = p.tickCount;
    }
    static void receive(AbilityVfxPayload v) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(v.owner()) instanceof Player p) || !holding(p)
                || com.myriad.character.ability.AbilityVisualLifetime.expired(v, mc.level.getGameTime())) return;
        if (v.kind() == CANCEL && (v.angle()==0 || v.theme()==CenduVfx.THEME)) {
            var active = tracks.get(p);
            if (active!=null && (v.angle()==0 || active.cue==Cue.CHARGE || active.cue==Cue.BRACE)) {
                active.begin(Cue.REST,p.tickCount,0);
                active.previous = active.pendingKill = -100;
            }
            return;
        }
        if (v.theme()!=CenduVfx.THEME) return;
        var t = track(p);
        if (CenduVfx.crestPose(v)) {
            if (v.angle()==3 && t.crestCount<3) t.joined=v.started();
            t.crestCount=(int)v.angle();
            t.fullUntil=v.started()+v.life();
            return;
        }
        if (v.kind()==BURST && CenduVfx.basic(v.angle()) && p!=mc.player) {
            if (v.from().distanceTo(p.getEyePosition())<com.myriad.character.skills.cendu.TideRange.NORMAL)
                t.begin(Cue.SHORT,p.tickCount,10);
            return;
        }
        if (v.kind()==TRAIL && v.variant()==0) return;
        if (v.kind()==BEAM && (v.angle()==CenduVfx.PREVIEW || v.angle()==CenduVfx.CREST_WAVE || v.angle()==CenduVfx.SPIRAL)) return;
        Cue next = switch(v.kind()) {
            case CHARGE -> Cue.CHARGE;
            case ARC -> v.life()>3 ? Cue.SWEEP : Cue.CHARGE;
            case BURST -> v.variant()==4 ? Cue.RECOIL : null;
            case TRAIL -> v.variant()==3 ? Cue.RETREAT : v.variant()==5 ? Cue.TURN : Cue.RUSH;
            case BEAM -> v.variant()==4 ? Cue.BRACE : v.variant()==5 ? Cue.TURN
                    : v.angle()==CenduVfx.LOCKED ? Cue.CHARGE : Cue.SEND;
            default -> null;
        };
        if (next == null || next==Cue.BRACE && t.cue==Cue.RECOIL && p.tickCount<t.start+t.length) return;
        t.previous = t.pendingKill = -100;
        int duration = Math.max(10,v.life());
        if (t.cue==next && p.tickCount<t.start+t.length && (v.kind()==TRAIL || next==Cue.BRACE || next==Cue.CHARGE))
            t.length = p.tickCount-t.start+duration;
        else t.begin(next,p.tickCount,duration);
    }
    static void tick(Minecraft mc) {
        if (mc.level==null || mc.player==null || !ClientDataHolder.modEnabled()) { tracks.clear(); return; }
        if (mc.isPaused()) return;
        tracks.keySet().removeIf(p -> p.level()!=mc.level || p.isRemoved() || !holding(p));
        for (var p : mc.level.players()) {
            if (!holding(p) || p != mc.player && (p.isInvisibleTo(mc.player) || !FogOfWarClient.shouldRenderPlayer(p.getId()))) continue;
            track(p).advance(p,mc);
        }
    }
    private void advance(Player p, Minecraft mc) {
        int n = p.tickCount;
        if (lastTick == n) return;
        boolean first = lastTick < 0;
        lastTick = n;
        boolean local = p==mc.player;
        var vel = p.position().subtract(p.xo,p.yo,p.zo);
        double yaw = Math.toRadians(p.getYRot());
        float rate = (float)Math.min(1,vel.horizontalDistance()*4);
        stop = Math.max(stop*.64f,speed-rate);
        speed = rate;
        lateral = (float)Math.clamp((vel.x*Math.cos(yaw)+vel.z*Math.sin(yaw))*4,-1,1);
        retreat = (float)Math.clamp((vel.x*Math.sin(yaw)-vel.z*Math.cos(yaw))*4,0,1);
        land = !first && !grounded && p.onGround() ? 1 : land*.65f;
        grounded = p.onGround();
        turn = .5f*turn+.5f*Math.clamp(Mth.wrapDegrees(p.getYRot()-p.yRotO)/24,-1,1);
        if (local && (ClientDataHolder.buffTicks("g1_stun")>0 || ClientDataHolder.syncedCounter("hero_respawn")>0)) {
            begin(Cue.REST,n,0);
            pendingKill = -100;
            return;
        }
        if (p.isSwinging() && !swinging && n-previous>2 && (cue.ordinal()<Cue.POKE.ordinal() || n>=start+length))
            attack(p);
        swinging = p.isSwinging();
        double d = local ? distance(mc) : -1;
        ready += ((d>0 ? 1:0)-ready)*.38f;
        point += ((d>=com.myriad.character.skills.cendu.TideRange.TIP ? 1:0)-point)*.38f;
        close += ((d>0 && d<com.myriad.character.skills.cendu.TideRange.NORMAL ? 1:0)-close)*.38f;
        if (first && cue==Cue.REST) begin(Cue.PICK,n,18);
        if (n>=start+length) {
            if (cue==Cue.PICK) begin(Cue.PLANT,n,22);
            else cue=Cue.REST;
        }
        if (cue.ordinal()>=Cue.POKE.ordinal()) return;
        if (speed>.08 || Math.abs(turn)>.2 || d>0 || p.isUsingItem() || p.hurtTime>0 || local && ClientDataHolder.isChanneling()) {
            begin(Cue.REST,n,0);
            return;
        }
        if (pendingKill>=n-25 && cue==Cue.REST) {
            begin(Cue.KILL,n,18);
            pendingKill = -100;
        }
        var result = com.myriad.client.state.MatchResultsStore.latest();
        if (local && cue!=Cue.WIN && mc.gui.screen() instanceof com.myriad.client.gui.MatchResultsScreen
                && result != null
                && ClientDataHolder.faction()!=null && ClientDataHolder.faction().getName().equals(result.winner()))
            begin(Cue.WIN,n,100);
        if (cue==Cue.REST && ++idle>=120) begin(Cue.WATCH,n,60);
    }
    static int crests(Player p) {
        var t=track(p);
        return p==Minecraft.getInstance().player ? ClientDataHolder.syncedCounter("g1_cendu_crest")
                : p.level().getGameTime()<t.fullUntil ? t.crestCount : 0;
    }
    static Frame frame(Player p,float partial) {
        var t=track(p);
        float age = (p.tickCount-t.start)+partial;
        float u = Math.clamp(age/Math.max(1,t.length),0,1);
        float w = Math.min(1,Math.min(u*4,(1-u)*3));
        w = w*w*(3-2*w);
        boolean full=crests(p)>=3;
        return new Frame(t.cue,age,w,t.speed,t.lateral,t.retreat,t.stop,t.land,t.turn,full,p.tickCount+partial);
    }
    static void stance(Player p, Frame frame, CenduSpearPrototype proto) {
        var t=track(p);
        float watch = switch(frame.cue) {
            case WATCH,PICK,KILL -> frame.weight;
            default -> 0;
        };
        proto.stance(t.ready,t.point,t.close,frame.full?1:0,watch,
                (float)(1.9*Math.sin(frame.age*.079))*watch);
    }
}
