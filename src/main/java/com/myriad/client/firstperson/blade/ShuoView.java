package com.myriad.client.firstperson.blade;

import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.network.payload.ShuoViewPayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.HitResult;
import com.myriad.client.platform.AttackInput;
import com.myriad.client.platform.HandRenderContext;
import org.joml.Matrix4f;

/** Shuo only: handless first-person pair with shared grip and scabbard motion. */
public final class ShuoView {
    private static final ShuoMotion MOTION=new ShuoMotion();
    private static double inspectStart=-1000,impact=-1000;
    private static long lastImpact=-1, stampFloor=-1;
    private static float sprint, priorSprint;
    private static double cameraStart=-1000;
    private static float strength;
    public static void applyImpact(com.mojang.blaze3d.vertex.PoseStack pose) {
        var mc=Minecraft.getInstance();
        if(!enabled(mc)||menu(mc)||com.myriad.client.LobbyClient.reducedMotion())return;
        double age=mc.player.tickCount+mc.getDeltaTracker().getGameTimeDeltaPartialTick(false)-cameraStart;
        if(age<=0||age>=3)return;
        double envelope=Math.sin(Math.PI*age/3)*(1-age/3);
        float roll=(float)(envelope*strength*com.myriad.client.state.ClientPreferences.Option.CAMERA.value()/100);
        pose.rotateDegrees(com.mojang.math.Axis.ZP,mc.player.getMainArm()==HumanoidArm.LEFT?-roll:roll);
    }
    public static void contact(long stamp){
        var mc=Minecraft.getInstance();
        if(!enabled(mc)||stamp<=lastImpact||stamp<stampFloor||mc.level.getGameTime()-stamp>2)return;
        double now=mc.player.tickCount;
        if(!MOTION.active(now)||MOTION.progress(now)>.76||MOTION.action(now)==ShuoViewPayload.SHEATHE
                ||MOTION.action(now)==ShuoViewPayload.CHARGE)return;
        lastImpact=stamp;
        impact=Math.max(now,MOTION.started()+.6);
        cameraStart=impact;
        strength=ShuoViewPayload.basicAction(MOTION.action(now))?.24f:.48f;
    }
    private static Object owner,world;private static boolean predictedDrawn;
    private ShuoView(){}
    private static boolean enabled(Minecraft mc){return mc.player!=null&&mc.level!=null&&ClientDataHolder.modEnabled()
        &&"shuo".equals(ClientDataHolder.characterId())&&mc.player.isAlive()&&!mc.player.isSpectator()
        &&!RespawnSpectatorView.isActive()&&ClientDataHolder.syncedCounter("hero_respawn")<=0
        &&mc.getCameraEntity()==mc.player&&mc.options.getCameraType().isFirstPerson()
        &&mc.player.getMainHandItem().is(ModItems.SHUO_SWORD.get());}
    private static boolean menu(Minecraft mc){return mc.gui.screen()!=null||mc.player.isUsingItem()||mc.gameMode!=null&&mc.gameMode.isDestroying();}
    private static boolean drawn(){return ClientDataHolder.syncedCounter("g1_shuo_drawn")>0;}
    public static void reset(){cameraStart=impact=inspectStart=-1000;lastImpact=stampFloor=-1;sprint=priorSprint=0;MOTION.reset();owner=world=null;predictedDrawn=false;}
    private static void check(Minecraft mc){if(owner!=mc.player||world!=mc.level){reset();owner=mc.player;world=mc.level;}}
    public static void receive(ShuoViewPayload p){var mc=Minecraft.getInstance();if(!enabled(mc)||menu(mc))return;check(mc);
        double now=mc.player.tickCount;boolean old=drawn()||predictedDrawn;
        if(MOTION.accept(p,now,Math.max(0,mc.level.getGameTime()-p.started()),old)){
            stampFloor=Math.max(stampFloor,p.started());
            cameraStart=impact=-1000;
            if(p.action()==ShuoViewPayload.COUNTER||p.action()==ShuoViewPayload.RIPOSTE){
                cameraStart=now;
                strength=.52f;
            }
            if(ShuoViewPayload.moonCut(p.action())||ShuoViewPayload.basicAction(p.action())||p.action()==ShuoViewPayload.FLASH||p.action()>=ShuoViewPayload.CUT_LEFT&&p.action()<=ShuoViewPayload.CUT_DOWN)predictedDrawn=true;
            if(p.action()==ShuoViewPayload.RIPOSTE)predictedDrawn=false;
            if(p.action()==ShuoViewPayload.CANCEL)predictedDrawn=drawn();
        }
    }
    public static void tick(){var mc=Minecraft.getInstance();if(!enabled(mc)||menu(mc)){reset();return;}check(mc);
        if(ClientDataHolder.buffTicks("g1_stun")>0){reset();return;}
        priorSprint=sprint;
        boolean wantSprint = mc.player.isSprinting() && !MOTION.active(mc.player.tickCount);
        float sRate = wantSprint ? .38f : .62f;
        sprint += ((wantSprint ? 1f : 0f) - sprint) * sRate;
        if (sprint < 1e-3f && !wantSprint) sprint = 0f;
        boolean inspect=com.myriad.MyriadClient.KEY_INSPECT.consumeClick();
        if(MOTION.active(mc.player.tickCount)||mc.options.keyAttack.isDown()||mc.options.keyUse.isDown()
                ||mc.player.isSprinting()||ClientDataHolder.buffTicks("g1_stun")>0)inspectStart=-1000;
        else {
            predictedDrawn=drawn();
            if(inspect)inspectStart=mc.player.tickCount;
        }
    }
    public static void onAttack(AttackInput e){var mc=Minecraft.getInstance();
        if(!e.isAttack()||e.isCanceled()||!e.shouldSwingHand()||!enabled(mc)||menu(mc)||ClientDataHolder.isChanneling()
            ||ClientDataHolder.buffTicks("g1_stun")>0||ClientDataHolder.buffTicks("g1_shuo_sheathing")>0||mc.player.getAttackStrengthScale(.5f)<1
            ||!e.isMeleeAssist()&&mc.hitResult!=null&&mc.hitResult.getType()==HitResult.Type.BLOCK)return;
        check(mc);
        double now=mc.player.tickCount;
        double previous=MOTION.started();
        MOTION.basic(now,now+1,drawn()||predictedDrawn,mc.player.getCurrentItemAttackStrengthDelay());
        if(previous!=MOTION.started()){stampFloor=mc.level.getGameTime();impact=-1000;}
    }
    public static boolean render(HandRenderContext e){var mc=Minecraft.getInstance();if(!enabled(mc)){reset();return false;}
        if(e.isCanceled()||menu(mc))return false;check(mc);
        boolean free=mc.player.getOffhandItem().isEmpty();
        if(e.getHand()==InteractionHand.OFF_HAND){if(free)e.setCanceled(true);return free;}
        if (!e.getItemStack().is(ModItems.SHUO_SWORD.get())) return false;
        double now=mc.player.tickCount+e.getPartialTick();boolean held=drawn()||predictedDrawn;
        if(impact>=MOTION.started()&&now>=impact&&now<impact+3&&com.myriad.client.state.ClientPreferences.Option.HIT_STOP.on())
            now-=Math.min(now-impact,impact+3-now)*.8;
        var f=MOTION.frame(now,held);
        double elapsed=now-inspectStart;
        if(!MOTION.active(now)&&elapsed>=0&&elapsed<44){
            float lift=(float)Math.sin(Math.PI*elapsed/44);
            if(!held)f=ShuoRig.guided(ShuoViewPayload.CHARGE,.5f*lift);
            else {
                var axis=new org.joml.Vector3f(f.axis()).lerp(new org.joml.Vector3f(-1,.09f,-.18f),lift).normalize();
                f=new ShuoRig.Frame(new org.joml.Vector3f(f.palm()).add(0,.31f*lift,-.27f*lift),axis,
                    new org.joml.Vector3f(f.edge()).rotateAxis(lift*2.5f,axis.x,axis.y,axis.z),f.mouth(),f.sheathAxis(),lift,f.action(),-1);
            }
        } else if(!held&&!MOTION.active(now)&&ClientDataHolder.syncedCounter("g1_shuo_gauge")>=100)
            f=ShuoRig.frame(ShuoViewPayload.CHARGE,1,false);
        if(com.myriad.client.state.ClientPreferences.Option.WEAPON_MOTION.on())
            WeaponMicroMotion.apply(e,.57,MOTION.active(now));
        boolean mirror=mc.player.getMainArm()==HumanoidArm.LEFT;
        var stack=e.getPoseStack();stack.pushPose();
        try {
        float run=priorSprint+(sprint-priorSprint)*e.getPartialTick();
        if(run>1e-3f&&com.myriad.client.state.ClientPreferences.Option.WEAPON_MOTION.on()){
            stack.translate((mirror?-1:1)*(held?.105:-.05)*run,-.11*run,.04*run);
            stack.rotate(com.mojang.math.Axis.ZP.rotationDegrees((mirror?1:-1)*run*(held?20:4)));
        }
        if(!free){
            // Keep the closed pair on the weapon side when the other hand carries a real item.
            stack.translate(ShuoRig.occupiedOffset(f,mirror),0,0);
        }
        item(e,ShuoRig.sheath(f,mirror),ModItems.SHUO_SCABBARD.get().getDefaultInstance());
        boolean finish=ClientDataHolder.buffTicks("g1_shuo_finish")>0;
        int edge=ClientDataHolder.syncedCounter("g1_shuo_gauge");
        boolean glimpse=elapsed>=0 && elapsed<44;
        if((finish||ClientDataHolder.buffTicks("g1_shuo_eclipse")>0||!held&&edge>=25)
                &&com.myriad.client.state.ClientPreferences.Option.EFFECTS.value()>0)
            AttackTrailRenderer.submit(e,ShuoBladeLight.inlay(ShuoRig.sheath(f,mirror),now*.88,finish,ClientDataHolder.buffTicks("g1_shuo_eclipse")>0?100:edge));
        var blade=ShuoRig.blade(f,mirror);
        item(e,blade,e.getItemStack());
        if(!MOTION.active(now) && (glimpse || now%157<9 || !held))
            AttackTrailRenderer.submit(e,ShuoBladeLight.build(blade,ShuoBladeLight.exposure(f),now/12,.5f,true));
        AttackTrailRenderer.submit(e,ShuoTrail.build(MOTION,now,held,mirror,!free));
        AttackTrailRenderer.submit(e,ShuoSkillTrail.build(MOTION,now,mirror));
        } finally {stack.popPose();}
        e.setCanceled(true);return true;
    }
    private static void item(HandRenderContext e,Matrix4f at,net.minecraft.world.item.ItemStack item){var mc=Minecraft.getInstance();var stack=e.getPoseStack();stack.pushPose();try{
        stack.mulPose(at);com.myriad.client.platform.ClientItemRenderer.submit(mc.player,item,ItemDisplayContext.NONE,stack,e.getSubmitNodeCollector(),e.getPackedLight());
    }finally{stack.popPose();}}
}
