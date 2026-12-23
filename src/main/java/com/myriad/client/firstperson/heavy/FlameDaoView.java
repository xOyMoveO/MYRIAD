package com.myriad.client.firstperson.heavy;

import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.character.skills.fenjue.FurnaceFeedback;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.firstperson.FirstPersonArmVisibility;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.dagger.NightDaggerArmModel;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.HitResult;
import com.myriad.client.platform.AttackInput;
import com.myriad.client.platform.HandRenderContext;

/** Fenjue-only first-person cosmetics. No packets, attack cancellation, hit logic or player-model edits. */
public final class FlameDaoView {
    private static final FlameDaoContact CONTACT = new FlameDaoContact();
    private static final FlameDaoMotion MOTION=new FlameDaoMotion();
    private static final FlameSlashMotion SLASH=new FlameSlashMotion();
    private static final FlameStepMotion STEP=new FlameStepMotion();
    private static final FlameSkillMotion SKILL=new FlameSkillMotion();
    private static Object owner,world;
    private static final ModelPart[] ARMS=new ModelPart[2];
    private FlameDaoView(){}
    private static boolean enabled(Minecraft mc){
        return mc.player!=null&&mc.level!=null&&FlameDaoRig.allowed(ClientDataHolder.modEnabled(),
                ClientDataHolder.characterId(),mc.player.isAlive()&&!mc.player.isSpectator()
                &&!RespawnSpectatorView.isActive()&&ClientDataHolder.syncedCounter("hero_respawn")<=0
                &&mc.getCameraEntity()==mc.player&&mc.options.getCameraType().isFirstPerson(),
                mc.player.getMainHandItem().is(ModItems.LIEYANJIAN.get()));
    }
    private static boolean busy(Minecraft mc){
        return mc.gui.screen()!=null||mc.player.isUsingItem()||(mc.gameMode!=null&&mc.gameMode.isDestroying())
                ||ClientDataHolder.placementType()!=0||ClientDataHolder.isChanneling()||ClientDataHolder.buffTicks("g1_stun")>0;
    }
    private static boolean hardBusy(Minecraft mc){return mc.gui.screen()!=null||mc.player.isUsingItem()
            ||mc.gameMode!=null&&mc.gameMode.isDestroying();}
    private static boolean inspectFlickPlayed;
    private static void playInspectBeats(Minecraft mc, double progress) {
        if (progress <= 0) { inspectFlickPlayed = false; return; }
        if (progress >= 0.64 && !inspectFlickPlayed && mc.level != null && mc.player != null) {
            inspectFlickPlayed = true;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    com.myriad.registry.ModSounds.FENJUE_SLASH_BLADE.get(), net.minecraft.sounds.SoundSource.PLAYERS, .22f, .96f, false);
        }
    }
    public static void reset(){MOTION.reset();CONTACT.reset();SLASH.reset();STEP.reset();SKILL.reset();inspectFlickPlayed=false;owner=null;world=null;}
    public static void inspect(){
        var mc=Minecraft.getInstance();
        if(!enabled(mc)||busy(mc)||mc.player.isSprinting())return;
        checkOwner(mc);
        double now=mc.player.tickCount+mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if(SKILL.presenting(now)||SLASH.active(now)||STEP.active(now))return;
        if(MOTION.inspect(now)&&mc.level!=null){
            mc.level.playLocalSound(mc.player.getX(),mc.player.getEyeY(),mc.player.getZ(),
                    com.myriad.registry.ModSounds.foley("fire"),net.minecraft.sounds.SoundSource.PLAYERS,.30f,.92f,false);
        }
    }
    public static void receive(com.myriad.network.payload.FlameSkillViewPayload cue){
        var mc=Minecraft.getInstance();if(!enabled(mc)||hardBusy(mc))return;checkOwner(mc);
        double now=mc.player.tickCount,elapsed=Math.max(0,mc.level.getGameTime()-cue.started());
        var fallback=STEP.active(now)?STEP.frame(now).pose():SLASH.active(now)?SLASH.frame(now).pose():MOTION.sample(CONTACT.sample(now));
        if(SKILL.accept(cue,now,elapsed,fallback,ClientDataHolder.placementType()==104)){
            MOTION.reset();CONTACT.cancel();SLASH.interrupt();STEP.interrupt();
        }
    }
    public static void receive(com.myriad.network.payload.AbilityVfxPayload cue){
        var mc=Minecraft.getInstance();
        if(!enabled(mc)||busy(mc)||cue.owner()!=mc.player.getId())return;
        checkOwner(mc);double now=mc.player.tickCount,elapsed=Math.max(0,mc.level.getGameTime()-cue.started());
        if (FurnaceFeedback.contact(cue)) {
            if (cue.valid() && ClientPreferences.Option.FENJUE_HIT_STOP.on())
                CONTACT.confirm(cue.started(), mc.level.getGameTime(), now, cue.radius() > 1);
            return;
        }
        var fallback=STEP.active(now)?STEP.frame(now):SLASH.active(now)?SLASH.frame(now):MOTION.frame(CONTACT.sample(now));
        if(STEP.accept(cue,now,elapsed,fallback)){
            MOTION.reset();CONTACT.cancel();
            if(cue.kind()==com.myriad.character.ability.AbilityVfxGeometry.CANCEL)SLASH.accept(cue,now,elapsed,fallback);
            else {SLASH.interrupt();SKILL.finishRecovery();}
            return;
        }
        if(SLASH.accept(cue,now,elapsed,fallback)){MOTION.reset();CONTACT.cancel();STEP.interrupt();SKILL.finishRecovery();}
    }
    private static void checkOwner(Minecraft mc){
        if(owner!=mc.player||world!=mc.level){reset();owner=mc.player;world=mc.level;}
    }
    public static void tick(){
        var mc=Minecraft.getInstance();
        if(!enabled(mc)||hardBusy(mc)){reset();return;}checkOwner(mc);
        CONTACT.rate(mc.player.tickCount, actionRate());
        updateGesture(mc.player.tickCount);
        SKILL.vertical(mc.player.tickCount,mc.player.getDeltaMovement().y);
        if(mc.player.isSprinting())MOTION.cancelInspect(mc.player.tickCount);
        if(busy(mc)){MOTION.reset();CONTACT.cancel();SLASH.interrupt();STEP.interrupt();}
    }
    private static void updateGesture(double now){
        if(ClientDataHolder.buffTicks("g1_stun")>0||ClientDataHolder.buffTicks("g1_silence")>0)SKILL.interrupt(now);
        else SKILL.aiming(ClientDataHolder.placementType()==104,now);
    }
    /** Lowest-priority observer: a consumed click, weak attempt or mining never advances the chain. */
    public static void onAttack(AttackInput event){
        var mc=Minecraft.getInstance();
        if(!event.isAttack()||event.isCanceled()||!event.shouldSwingHand()||!enabled(mc)||busy(mc)
                ||mc.player.getAttackStrengthScale(.5f)<1)return;
        if(!event.isMeleeAssist()&&mc.hitResult!=null&&mc.hitResult.getType()==HitResult.Type.BLOCK)return;
        checkOwner(mc);if(SKILL.active(mc.player.tickCount)||SLASH.active(mc.player.tickCount)||STEP.active(mc.player.tickCount))return;
        double now=mc.player.tickCount;
        updateGesture(now);
        if (MOTION.started() == now) return;
        if(SKILL.recovering(now)){
            MOTION.attack(now,mc.player.getCurrentItemAttackStrengthDelay(),SKILL.frame(now));
            SKILL.finishRecovery();
        } else {
            // Carry the pose and tangent actually shown during hit-stop, then start the new clock.
            double prior = CONTACT.sample(now - com.myriad.client.firstperson.MeleeStrokeTiming.ENTRY_SAMPLE);
            MOTION.attack(now, mc.player.getCurrentItemAttackStrengthDelay(), CONTACT.sample(now), prior);
        }
        CONTACT.begin(now, mc.level.getGameTime());
        CONTACT.rate(now, actionRate());
    }

    private static double actionRate() {
        int percent = ClientDataHolder.syncedCounter("g1_keheng_rate");
        return percent > 0 ? Math.min(1, percent / 100d) : 1;
    }
    public static boolean currentCutConfirmed() {
        return CONTACT.confirmed();
    }

    public static boolean render(HandRenderContext event){
        var mc=Minecraft.getInstance();
        if(!enabled(mc)){reset();return false;}
        if(event.isCanceled())return false;
        if(hardBusy(mc)){reset();return false;}
        checkOwner(mc);
        double now=mc.player.tickCount+event.getPartialTick();
        updateGesture(now);
        if(SKILL.presenting(now)){
            if(event.getHand()==InteractionHand.OFF_HAND){
                if(!mc.player.getOffhandItem().isEmpty())return false;
                event.setCanceled(true);return true;
            }
            if(!event.getItemStack().is(ModItems.LIEYANJIAN.get()))return false;
            WeaponMicroMotion.apply(event, .55, true);
            var frame=SKILL.frame(now);
            renderSkill(event,frame,now);event.setCanceled(true);return true;
        }
        if(busy(mc)&&ClientDataHolder.buffTicks("g1_stun")<=0)return false;
        // Real offhand maps/items retain their own renderer; never duplicate or hide that hand.
        if(event.getHand()!=InteractionHand.MAIN_HAND||!event.getItemStack().is(ModItems.LIEYANJIAN.get()))return false;
        boolean left=mc.player.getMainArm()==HumanoidArm.LEFT,slim=mc.player.getSkin().model()==PlayerModelType.SLIM;
        boolean slash=SLASH.active(now),step=STEP.active(now);
        double weaponTime = CONTACT.sample(now);
        var frame=step?STEP.frame(now):slash?SLASH.frame(now):MOTION.frame(weaponTime);
        boolean inspecting = !step && !slash && MOTION.inspecting(weaponTime);
        boolean active = step || slash || frame.cut() >= 0 || inspecting;
        WeaponMicroMotion.apply(event, .55, active);
        if (active) event.holdEquipped();
        arm(event,FlameDaoRig.hand(frame.pose(),event.getEquipProgress(),left),slim,left);
        double extraRoll = inspecting ? MOTION.inspectRoll(weaponTime) : 0;
        double inspectProg = inspecting ? MOTION.inspectProgress(weaponTime) : 0;
        playInspectBeats(mc, inspectProg);
        var bladeTransform = FlameDaoRig.wrist(frame.pose(),event.getEquipProgress(),left).mul(FlameDaoRig.blade(frame,left,extraRoll));
        blade(event, bladeTransform, now, inspectProg);
        if(step)AttackTrailRenderer.submit(event,FlameStepTrail.mesh(STEP,now,left,event.getEquipProgress()));
        else if(!slash && ClientPreferences.Option.FENJUE_TRAIL.on())AttackTrailRenderer.submit(event,FlameBasicTrail.mesh(MOTION,weaponTime,left,event.getEquipProgress()));
        event.setCanceled(true);return true;
    }
    private static void blade(HandRenderContext event, org.joml.Matrix4f transform, double now) {
        blade(event, transform, now, 0);
    }
    private static void blade(HandRenderContext event, org.joml.Matrix4f transform, double now, double inspectProgress) {
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(transform);
            com.myriad.client.platform.ClientItemRenderer.submit(Minecraft.getInstance().player, event.getItemStack(),
                    ItemDisplayContext.NONE, stack, event.getSubmitNodeCollector(), event.getPackedLight());
        } finally {
            stack.popPose();
        }
        int state = ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY);
        AttackTrailRenderer.submit(event, FlameDaoHeat.mesh(transform, state, now));
        if (inspectProgress > 0) {
            AttackTrailRenderer.submit(event, FlameDaoHeat.inspectMesh(transform, state, inspectProgress, now,
                    com.myriad.client.LobbyClient.reducedMotion()));
        }
    }

    private static void renderSkill(HandRenderContext event,FlameSkillMotion.Frame f,double now){
        var mc=Minecraft.getInstance();boolean left=mc.player.getMainArm()==HumanoidArm.LEFT,slim=mc.player.getSkin().model()==PlayerModelType.SLIM;
        arm(event,FlameDaoRig.hand(f.main(),0,left),slim,left);
        if(f.showBlade()){
            blade(event, FlameSkillRig.main(f,left).mul(FlameSkillRig.blade(f,left)), now);
        }
        if(f.showOff() && mc.player.getOffhandItem().isEmpty())arm(event,FlameSkillRig.off(f,left),slim,!left);
        AttackTrailRenderer.submit(event,FlameSkillHandVfx.build(f,now,left));
    }
    private static void arm(HandRenderContext event,org.joml.Matrix4f hand,boolean slim,boolean left){
        if (FirstPersonArmVisibility.hidePlayerArms()) return;
        var mc=Minecraft.getInstance();int index=slim?1:0;
        if(ARMS[index]==null)ARMS[index]=NightDaggerArmModel.bake(slim);
        var model=ARMS[index].getChild(left?"left_arm":"right_arm");
        model.resetPose();model.setPos(0,0,0);model.setRotation(0,0,0);model.visible=true;
        model.getChild(left?"left_sleeve":"right_sleeve").visible=mc.player.isModelPartShown(left?PlayerModelPart.LEFT_SLEEVE:PlayerModelPart.RIGHT_SLEEVE);
        var stack=event.getPoseStack();stack.pushPose();try{
            stack.mulPose(new org.joml.Matrix4f(hand).mul(FlameDaoRig.arm(slim,left)));
            event.getSubmitNodeCollector().submitModelPart(model,stack,RenderTypes.entityTranslucent(mc.player.getSkin().body().texturePath()),event.getPackedLight(),OverlayTexture.NO_OVERLAY,null);
        }finally{stack.popPose();}
    }
}
