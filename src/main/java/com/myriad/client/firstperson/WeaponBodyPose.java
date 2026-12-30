package com.myriad.client.firstperson;

import com.myriad.client.gui.lobby.HeroStage;

import com.myriad.client.firstperson.ranged.KehengView;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.YikeClientState;
import com.myriad.client.state.QinuoClient;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import java.util.HashMap;
import java.util.Map;
import org.joml.Matrix4f;

/** Transient hand and shoulder keyframes for the cannon, rapier and three crescent cuts. */
public final class WeaponBodyPose {
    public record Pose(float lift,float sweep,float roll,float reach,float support,float step,float thrust) {
        public Pose(float lift,float sweep,float roll,float reach,float support,float step) {
            this(lift,sweep,roll,reach,support,step,0);
        }
        Pose times(double t){return new Pose((float)(lift*t),(float)(sweep*t),(float)(roll*t),
                (float)(reach*t),(float)(support*t),(float)(step*t),(float)(thrust*t));}
        Pose plus(Pose b){return new Pose(lift+b.lift,sweep+b.sweep,roll+b.roll,reach+b.reach,
                Math.max(support,b.support),step+b.step,thrust+b.thrust);}
        public Matrix4f wrist(boolean left){
            int side=left?-1:1;
            return new Matrix4f().translate(side*sweep*.045f,lift*.045f,-reach*.19f)
                    .rotateY(side*sweep*.28f).rotateZ(side*roll*.34f).rotateX(-lift*.25f);
        }
    }
    public static final Pose IDLE=new Pose(0,0,0,0,0,0);
    private static final class Track {
        final LivingEntity entity;
        final Item weapon;
        WeaponPosePayload action, accent, field;
        Pose previous=IDLE;
        Track(LivingEntity entity){this.entity=entity;weapon=entity.getMainHandItem().getItem();}
    }
    private static final Map<Integer,Track> tracks=new HashMap<>();
    private WeaponBodyPose(){}

    private static boolean visible(LivingEntity e) {
        var mc=Minecraft.getInstance();
        return e.level()==mc.level && !e.isRemoved() && e.isAlive() && !e.isSpectator() && mc.player!=null
                && FogOfWarClient.canTrack(e, mc.player);
    }
    private static boolean valid(Track t) {
        return visible(t.entity) && t.entity.getMainHandItem().is(t.weapon) && ClientDataHolder.modEnabled();
    }
    public static void tick(){
        tracks.values().removeIf(t->!valid(t));
        com.myriad.client.firstperson.hand.InkHeldView.tick();
        com.myriad.client.firstperson.hand.HerbStaffPoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.ranged.OrbitPoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.hand.SpiritBellPoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.blade.JadeSwordPoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.blade.ThunderBladePoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.ranged.LuoxiaBowPoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.ranged.YikeCannonPoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.blade.WarBladePoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.prune(Minecraft.getInstance());
        com.myriad.client.firstperson.ranged.KehengRapierPoseTracker.prune(Minecraft.getInstance());
    }
    public static void receive(WeaponPosePayload p) {
        var level=Minecraft.getInstance().level;
        if(level==null || !(level.getEntity(p.owner()) instanceof LivingEntity actor) || !visible(actor)
                || !ClientDataHolder.modEnabled() || level.getGameTime()-p.started()>p.duration()/Math.max(.1f,p.rate()))return;
        if(actor.getMainHandItem().is(ModItems.QUEYUE.get())) JieView.receive(p,actor);
        if(actor.getMainHandItem().is(ModItems.QIANYA.get())) QianyaView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.RED_THREAD.get())) com.myriad.client.firstperson.dagger.OperaView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.ORBIT.get())) com.myriad.client.firstperson.ranged.OrbitPoseTracker.receive(p,actor);
        if(actor.getMainHandItem().is(ModItems.QINGLUO_STAFF.get())) com.myriad.client.firstperson.hand.HerbStaffView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.SHUANGBING.get())) com.myriad.client.firstperson.hand.FrostStaffView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.YUNSHENG_BELL.get())) com.myriad.client.firstperson.hand.SpiritBellView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.LINGYUAN_SWORD.get())) com.myriad.client.firstperson.blade.JadeSwordView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.YINGCI.get())) com.myriad.client.firstperson.dagger.ShadowDaggerView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.LEITINGJIAN.get())) com.myriad.client.firstperson.blade.ThunderBladeView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.HONG_LIE.get())) com.myriad.client.firstperson.ranged.YikeWeaponView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.CHIXIAO_BLADE.get())) com.myriad.client.firstperson.blade.WarBladeView.receivePose(p,actor);
        if(actor.getMainHandItem().is(ModItems.HENGKE.get())) KehengView.receivePose(p, actor);
        var t=tracks.get(p.owner());
        if(t!=null && t.entity==actor && t.action!=null && p.started()<t.action.started())return;
        if(t==null || t.entity!=actor || !valid(t)){t=new Track(actor);tracks.put(p.owner(),t);}
        if(p.move().accent()){t.accent=p;return;}
        if(p.move()==Move.FOLLOW){t.field=p;return;}
        if(p.move()==Move.CLOSE_FIELD || p.move()==Move.DROP_FIELD)t.field=null;
        if (actor==Minecraft.getInstance().player && actor.getMainHandItem().is(ModItems.HENGKE.get())
                && p.move()!=Move.RAPIER) KehengView.interruptStroke(actor.tickCount);
        t.previous=action(t,level.getGameTime());
        t.action=p;
    }
    private static double smooth(double n){n=Math.clamp(n,0,1);return n*n*(3-2*n);}
    private static Pose frame(WeaponPosePayload p,double now){
        if(p==null)return IDLE;
        double elapsed=Math.max(0,now-p.started()),t=p.progress()+elapsed*p.rate()/p.duration();
        if(t>=1)return IDLE;
        double beat=smooth(t/.20)*(1-smooth((t-.34)/.66));
        double wind=.24+.76*smooth(t);
        return switch(p.move()){
            case MARK_TICK -> new Pose(.02f,0,.12f,0,0,0).times(beat);
            case CALIBRATE,ECHO -> new Pose(.04f,0,.22f,0,.20f,0).times(beat);
            case BARRIER,FIELD_SHIELD -> new Pose(.12f,.05f,-.23f,0,.64f,0).times(beat);
            case CANNON_BASIC -> new Pose(.27f,0,.08f,-.40f,.12f,0).times(beat);
            case CANNON_SHOT -> new Pose(.42f,0,.14f,-.70f,.60f,0).times(beat);
            case FIXED_SHOT -> new Pose(.58f,0,.16f,-.85f,.95f,.16f).times(beat);
            case MOBILE_SHOT -> new Pose(.28f,.10f,.12f,-.42f,.48f,0).times(beat);
            case HEAVY_FIRE -> new Pose(.70f,0,.20f,-1,.85f,.16f).times(beat);
            case DENIAL,BOUNDARY -> new Pose(-.24f,-.3f,.30f,.27f,.86f,0).times(beat);
            case RAPIER,NEEDLE -> new Pose(.26f,-.16f,.26f,1,.22f,0,1).times(beat);
            case NEEDLE_READY -> new Pose(.24f,.17f,-.44f,-.25f,.34f,0).times(wind);
            case STEP,PURSUE -> new Pose(-.31f,.41f,-.24f,-.25f,.08f,.8f).times(beat);
            case FOLLOW_READY -> new Pose(.18f,.44f,.38f,.12f,.62f,0).times(wind);
            case FOLLOW -> new Pose(.14f,.16f,.14f,.05f,.28f,0);
            case CLOSE_FIELD -> new Pose(.35f,-.49f,-.4f,.22f,.6f,0).times(beat);
            case DOME -> new Pose(.75f,.55f,.29f,.2f,1,.16f).times(beat);
            case LINE_READY -> new Pose(.60f,-.28f,-.32f,-.15f,.85f,.16f).times(wind);
            case LINE -> new Pose(.8f,-.08f,.12f,1,.95f,.24f,1).times(beat);
            case MOON_READY -> new Pose(.13f,-.35f,.24f,-.12f,.4f,.10f).times(wind);
            case FIRST,SECOND -> {
                float side=p.move()==Move.FIRST?-1:1;
                double swing=smooth(elapsed/4);
                yield new Pose(.33f,(float)(side*(2*swing-1)),side*.44f,.36f,.16f,.18f)
                        .times(1-smooth((t-.92)/.08));
            }
            case THIRD -> new Pose((float)(.75-1.3*smooth(t/.6)),-.30f,.7f,.42f,.3f,.3f).times(1-smooth((t-.65)/.35));
            case FINAL -> new Pose(.40f,(float)(.98-1.96*smooth(t/.65)),.64f,.56f,.12f,.16f).times(1-smooth((t-.65)/.35));
            case SHEATHE -> new Pose(-.18f,-.55f,-.31f,-.35f,.22f,0).times(beat);
            case IAI_READY -> new Pose(.31f,.49f,-.27f,0,.34f,.34f).times(smooth(t*32));
            case IAI_GUARD -> new Pose(1.06f,.73f,-.5f,.21f,.94f,.42f).times(smooth(t*5)*(1-smooth((t-.76)*4.2)));
            case IAI_DASH -> new Pose(-.7f,-.36f,.32f,-.8f,.5f,1.32f).times(beat);
            case IAI_RIPOSTE -> new Pose(.86f,(float)(.94-1.92*smooth(t/.48)),-.5f,.8f,.58f,.65f)
                    .times(1-smooth((t-.52)/.48));
            case IAI_LOW,IAI_RISE,IAI_BACK,IAI_SWEEP -> {
                float side=p.move()==Move.IAI_BACK||p.move()==Move.IAI_RISE?-1:1;
                float slice=(float)smooth((t-.08)/.42);
                float lift=p.move()==Move.IAI_RISE ? -.3f+1.6f*slice :
                        p.move()==Move.IAI_LOW ? 1.48f-1.8f*slice : .84f;
                yield new Pose(lift,side*(1.15f-2.3f*slice),side*.48f,.59f,.2f,.55f)
                        .times(1-smooth((t-.58)/.42));
            }
            case IAI_PICK,IAI_WIN,IAI_FINISH -> {
                float swing=(float)smooth((t-.23)/.32);
                float high=p.move()==Move.IAI_WIN?2.1f:1.05f;
                yield new Pose(high*(1-swing)-.15f,.96f-1.85f*swing,.48f,.58f,.68f,.4f)
                        .times(smooth(t/.23)*(1-smooth((t-.72)/.28)));
            }
            case IAI_SPAWN -> new Pose(.46f,.57f,-.25f,.18f,.45f,.22f).times(beat);
            case IAI_WATCH -> new Pose(.96f,.34f,(float)Math.sin(t*Math.PI)*.9f,.24f,.26f,0)
                    .times(smooth(t/.3)*(1-smooth((t-.63)/.37)));
            case CLEAVE_READY -> new Pose(1.18f, .92f, .58f, .20f, .42f, .12f).times(smooth(t * 2));
            case CLEAVE -> new Pose(.82f, (float)(.9 - 1.85 * smooth(t * 2)), -.38f, .72f, .32f, .34f)
                    .times(1 - smooth((t - .48) / .52));
            case RECAST_LIFT -> new Pose(1.32f, .38f, .28f, .16f, .66f, -.14f)
                    .times(smooth(t / .35) * (1 - smooth((t - .55) / .45)));
            case RELAX,DROP_FIELD,REMOTE_CONTROL -> IDLE;
        };
    }
    private static Pose action(Track t,double now){
        if(t.action==null)return IDLE;
        double blend=smooth((now-t.action.started())/2);
        return t.previous.times(1-blend).plus(frame(t.action,now).times(blend));
    }
    public static float aimingTurn(LivingEntity actor) {
        var t=tracks.get(actor.getId());
        if(t==null || t.action==null || t.action.move()!=Move.LINE_READY && t.action.move()!=Move.LINE
                || frame(t.action,actor.level().getGameTime())==IDLE)return 0;
        return (float)Math.toRadians(Math.clamp(Mth.wrapDegrees(t.action.yaw()-actor.getYRot()),-80,80));
    }
    public static Pose firstPersonRapier(LivingEntity actor,float partial) {
        var track=tracks.get(actor.getId());
        if (track!=null && valid(track) && track.action!=null && track.action.move()==Move.RAPIER) {
            double now=actor.level().getGameTime()+partial;
            return frame(track.accent,now).plus(frame(track.field,now));
        }
        return sample(actor,partial);
    }
    public static Pose firstPersonCannon(LivingEntity actor,float partial) {
        return sample(actor, partial, true);
    }

    public static double cannonShotAge(LivingEntity actor,float partial) {
        var track = tracks.get(actor.getId());
        return track != null && valid(track) && track.action != null && cannonShot(track.action.move())
                ? actor.level().getGameTime() + partial - track.action.started() : Double.POSITIVE_INFINITY;
    }

    public static double cannonBasicAge(LivingEntity actor, float partial) {
        var track = tracks.get(actor.getId());
        if (track == null || !valid(track) || track.action == null || track.action.move() != Move.CANNON_BASIC)
            return Double.POSITIVE_INFINITY;
        double age = actor.level().getGameTime() + partial - track.action.started();
        return age >= 0 && age < com.myriad.character.skills.yike.YikeWeaponAnimation.BASIC_CYCLE_TICKS
                ? age : Double.POSITIVE_INFINITY;
    }

    public static float cannonBasicAimBlend(LivingEntity actor, float partial) {
        double age = cannonBasicAge(actor, partial);
        if (!Double.isFinite(age)) return 0;
        return (float)(.95 * smooth(age / .45) * (1 - smooth((age - 2.2) / 2.8)));
    }

    public static double cannonKick(LivingEntity actor, double age) {
        if (!Double.isFinite(age) || age < 0 || age >= 6) return 0;
        var track = tracks.get(actor.getId());
        if (track == null || track.action == null) return 0;
        double kick = switch (track.action.move()) {
            case CANNON_BASIC -> .035;
            case CANNON_SHOT -> .065;
            case FIXED_SHOT -> .102;
            case MOBILE_SHOT -> .049;
            case HEAVY_FIRE -> .151;
            default -> 0;
        };
        double length = track.action.move() == Move.MOBILE_SHOT ? 2.7 : track.action.move() == Move.HEAVY_FIRE ? 6 : 4;
        return kick * smooth(age / .55) * (1 - smooth((age - .55) / (length - .55)));
    }

    private static boolean cannonShot(Move move) {
        return switch (move) {
            case CANNON_BASIC, CANNON_SHOT, FIXED_SHOT, MOBILE_SHOT, HEAVY_FIRE -> true;
            default -> false;
        };
    }

    public static Pose sample(LivingEntity actor,float partial){
        return sample(actor, partial, false);
    }

    private static Pose sample(LivingEntity actor,float partial,boolean firstPersonCannon) {
        double now=actor.level().getGameTime()+partial;
        var t=tracks.get(actor.getId());
        Pose p=IDLE;
        if (t!=null && valid(t)) {
            // In the local cannon view the committed shot has one axial recoil channel.
            boolean axial = firstPersonCannon && t.action!=null && cannonShot(t.action.move());
            p=(axial?IDLE:action(t,now)).plus(frame(t.accent,now)).plus(frame(t.field,now));
        }
        boolean cannon=actor.getMainHandItem().is(ModItems.HONG_LIE.get());
        if(cannon){
            var s=YikeClientState.get(actor.getId());
            if(s!=null){
                float brace=s.mode()==1?.86f:s.mode()==2?.45f:s.mode()==3?.92f:0;
                float aim=s.windup()>=2?s.progress():0;
                p=p.plus(new Pose(aim*(s.windup()==6?.95f:.42f),s.mode()==2?.22f:0,s.steady()?.06f:0,
                        aim*.12f,Math.max(brace,aim),s.mode()==1?.28f:s.mode()==2?.12f:0));
            }
        }
        if(actor==Minecraft.getInstance().player && ClientDataHolder.placementType()!=0)
            p=p.plus(new Pose(-.17f,-.12f,.18f,0,.60f,0));
        return p;
    }
    public static float unsheathed(LivingEntity actor, float partial) {
        var track=tracks.get(actor.getId());
        if(track==null||!valid(track)||track.action==null)return -1;
        var cue=track.action;
        double t=(actor.level().getGameTime()+partial-cue.started())/cue.duration();
        if(t<0||t>=1)return -1;
        return (float)switch(cue.move()){
            case IAI_GUARD -> .3*smooth(t/.2)*(1-smooth((t-.75)/.25));
            case IAI_PICK, IAI_WIN, IAI_WATCH, IAI_FINISH -> smooth(t/.24)*(1-smooth((t-.66)/.34));
            case IAI_RIPOSTE -> (.3+.7*smooth(t/.19))*(1-smooth((t-.54)/.42));
            case SHEATHE -> cue.duration()==10 ? 1-smooth((t-.5)/.3) : 1-smooth((t-.35)/.45);
            default -> -1;
        };
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState state) {
        var level=Minecraft.getInstance().level;
        if(level==null || !(state instanceof AvatarRenderState avatar) || state.isInvisible || avatar.isSpectator
                || !(HeroStage.actor(avatar) instanceof LivingEntity actor) || !HeroStage.isPreview(state) && !visible(actor))return;
        var held=actor.getMainHandItem();
        if (held.is(ModItems.LEITINGJIAN.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.blade.ThunderBladeHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.CHIXIAO_BLADE.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.blade.WarBladeHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.LIEYANJIAN.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.heavy.FlameHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.LIANGCHAO_SPEAR.get())) {
            com.myriad.client.firstperson.dagger.CenduHeldView.pose(model,state);
            return;
        }
        if (held.is(ModItems.FENGREN.get())) {
            com.myriad.client.firstperson.hand.SulanHeldView.pose(model,state);
            return;
        }
        if (held.is(ModItems.ZHENQI.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.hand.InkHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.RIVET_HAMMER.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.heavy.RivetHeldView.pose(model,state,actor);
            return;
        }
        if (held.is(ModItems.QUEYUE.get()) && ClientDataHolder.modEnabled()) {
            JieHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.RED_THREAD.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.dagger.OperaHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.QIANYA.get()) && ClientDataHolder.modEnabled()) {
            QianyaHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.ORBIT.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.ranged.OrbitHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.QINGLUO_STAFF.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.hand.HerbStaffHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.SHUANGBING.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.hand.FrostStaffHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.YUNSHENG_BELL.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.hand.SpiritBellHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.LINGYUAN_SWORD.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.blade.JadeSwordHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.YINGCI.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.dagger.ShadowDaggerHeldView.pose(model, state, actor);
            return;
        }
        if (held.is(ModItems.HENGKE.get()) && ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.ranged.KehengHeldView.pose(model, state, actor);
            return;
        }
        if(!held.is(ModItems.SHUO_SWORD.get()))return;
        var p=sample(actor,state.ageInTicks-(float)Math.floor(state.ageInTicks));
        boolean left=state.mainArm==HumanoidArm.LEFT;
        var main=left?model.leftArm:model.rightArm;var other=left?model.rightArm:model.leftArm;int sign=left?-1:1;
        if(held.is(ModItems.SHUO_SWORD.get()) && !actor.isSwimming() && !actor.isFallFlying()){
            boolean closed=!com.myriad.character.skills.shuo.ShuoWeaponState.drawn(held);
            float run=actor.isSprinting()?1:0;
            float turn=sign*((closed?.32f:.14f)+p.sweep()*.32f);
            model.body.yRot+=turn;
            model.body.xRot+=run*.3f+p.step()*.21f;
            model.head.yRot-=turn*.45f;
            float brace=(actor.onGround()?.18f:.32f)+p.step()*.42f;
            model.leftLeg.xRot+=sign*brace;
            model.rightLeg.xRot-=sign*brace;
            model.leftLeg.zRot-=brace*.3f;
            model.rightLeg.zRot+=brace*.3f;
            main.xRot=main.xRot*.25f-(closed?.39f:.24f)+run*.53f;
            main.yRot+=sign*(closed?.59f:-.19f);
            if(actor.getOffhandItem().isEmpty()){
                other.xRot=other.xRot*.24f-.37f;
                other.yRot-=sign*.26f;
            }
        }
        main.xRot-=p.lift()+p.reach()*.38f;main.yRot+=p.sweep()*sign;main.zRot+=p.roll()*sign;
        var track=tracks.get(actor.getId());
        if (track != null && valid(track) && track.action != null && frame(track.action, level.getGameTime()) != IDLE) {
            var move = track.action.move();
            if (move == Move.LINE_READY || move == Move.LINE || move == Move.CLEAVE_READY || move == Move.CLEAVE)
                main.yRot += (float)Math.toRadians(Mth.wrapDegrees(track.action.yaw() - state.bodyRot));
        }
        if(actor.getOffhandItem().isEmpty()){
            other.xRot-=p.support()*1.12f;other.yRot-=sign*p.support()*.58f;other.zRot+=sign*p.support()*.22f;
        }
        if(track!=null && track.action!=null && track.action.move()==Move.STEP && p.step()>0){
            double angle=Math.toRadians(Mth.wrapDegrees(track.action.yaw()-state.bodyRot));
            model.body.zRot+=Math.sin(angle)*p.step()*.25f;
            model.body.xRot+=Math.cos(angle)*p.step()*.18f;
        }
        model.body.yRot+=sign*p.sweep()*.18f;model.body.xRot+=p.step()*.12f;
        model.leftLeg.xRot+=sign*p.step()*.22f;model.rightLeg.xRot-=sign*p.step()*.22f;
    }
}
