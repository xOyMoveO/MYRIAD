package com.myriad.client.firstperson.hand;

import com.myriad.character.skills.chixiao.ChixiaoAudio;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.FirstPersonArmVisibility;
import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.client.firstperson.WeaponCastLight;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.dagger.NightDaggerArmModel;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

import static com.myriad.character.ability.WarSpiritHandCues.SPIRIT;
import static com.myriad.character.ability.WarSpiritHandCues.WAR;

public final class WarSpiritHandView {
    private static final WarSpiritHandMotion DAO=new WarSpiritHandMotion(true);
    private static final WarSpiritHandMotion BELL=new WarSpiritHandMotion(false);
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static int theme;
    private static long newest=Long.MIN_VALUE;
    private static int inspectLockSound;
    private static int spiritInspectSound;
    private static ModelPart slimArms,wideArms;

    private WarSpiritHandView() {}

    private static int available(Minecraft mc) {
        if(mc.level==null || mc.player==null || !ClientDataHolder.modEnabled() || !mc.player.isAlive()
                || mc.player.isSpectator() || mc.getCameraEntity()!=mc.player || !mc.options.getCameraType().isFirstPerson()
                || RespawnSpectatorView.isActive() || ClientDataHolder.syncedCounter("hero_respawn")>0
                || mc.gui.screen()!=null || mc.player.isUsingItem()
                || mc.gameMode!=null && mc.gameMode.isDestroying()) return 0;
        String role=ClientDataHolder.characterId();
        ItemStack stack=mc.player.getMainHandItem();
        if("chixiao".equals(role) && correct(stack,WAR)) return WAR;
        if("yunsheng".equals(role) && correct(stack,SPIRIT)) return SPIRIT;
        return 0;
    }

    private static boolean correct(ItemStack stack,int id) {
        return stack.is(id==WAR?ModItems.CHIXIAO_BLADE.get():ModItems.YUNSHENG_BELL.get());
    }

    private static void attach(Minecraft mc,int id) {
        if(owner==mc.player && world==mc.level && theme==id)return;
        reset();owner=mc.player;world=mc.level;theme=id;
    }

    private static WarSpiritHandMotion motion() {return theme==WAR?DAO:BELL;}

    public static void reset() {
        DAO.reset();BELL.reset();owner=null;world=null;theme=0;newest=Long.MIN_VALUE;inspectLockSound=0;spiritInspectSound=0;
        SpiritBellView.reset();
        com.myriad.client.firstperson.blade.WarBladeView.reset();
    }
    public static void clearOwner(int id) {
        if(owner!=null && owner.getId()==id)reset();
        SpiritBellView.clearOwner(id);
        com.myriad.client.firstperson.blade.WarBladeView.clearOwner(id);
    }
    public static void cancelSkill(AbilityVfxPayload p) {
        if(p.theme()==SPIRIT){SpiritBellView.cancelSkill(p);return;}
        if(p.theme()==WAR){com.myriad.client.firstperson.blade.WarBladeView.cancelSkill(p);return;}
        if(owner!=null && p.owner()==owner.getId() && p.theme()==theme)motion().cancel(p.variant(),owner.tickCount);
    }

    public static void tick() {
        SpiritBellView.tick();
        com.myriad.client.firstperson.blade.WarBladeView.tick();
        var mc=Minecraft.getInstance();int id=available(mc);
        if(id==0 || id==SPIRIT || id==WAR){if(owner!=null)reset();return;}
        attach(mc,id);
        if(mc.player.isSprinting())motion().cancelInspect(owner.tickCount);
        if(ClientDataHolder.buffTicks("g1_stun")>0)motion().abort(owner.tickCount);
    }

    public static void inspect() {
        var mc=Minecraft.getInstance();
        if (SpiritBellView.isYunshengLocal(mc)) {
            SpiritBellView.inspect();
            return;
        }
        if (com.myriad.client.firstperson.blade.WarBladeView.isChixiaoActor(mc)) {
            com.myriad.client.firstperson.blade.WarBladeView.inspect();
            return;
        }
        int id=available(mc);
        if((id!=WAR && id!=SPIRIT) || mc.player.isSprinting() || ClientDataHolder.isChanneling()
                || ClientDataHolder.placementType()!=0 || ClientDataHolder.buffTicks("g1_stun")>0) return;
        attach(mc,id);
        double now=owner.tickCount+mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if(id==WAR) {
            if(DAO.inspect(now) && mc.level!=null) {
                mc.level.playLocalSound(owner.getX(),owner.getEyeY(),owner.getZ(),
                        ModSounds.foley("blade"),net.minecraft.sounds.SoundSource.PLAYERS,.32f,.82f,false);
            }
        } else if(BELL.inspect(now) && mc.level!=null) {
            spiritInspectSound=0;
            mc.level.playLocalSound(owner.getX(),owner.getEyeY(),owner.getZ(),
                    net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                    net.minecraft.sounds.SoundSource.PLAYERS,.30f,1.38f,false);
        }
    }

    public static void attack(Minecraft mc) {
        if (com.myriad.client.firstperson.blade.WarBladeView.isChixiaoActor(mc)) {
            com.myriad.client.firstperson.blade.WarBladeView.onAttack(mc);
            return;
        }
        if (!(available(mc) == WAR)) return;
        attach(mc, WAR);
        DAO.cue(0, com.myriad.character.ability.WarSpiritHandCues.BASIC, mc.player.tickCount, 9,
                mc.player.getCurrentItemAttackStrengthDelay());
        mc.player.playSound(ModSounds.COMBAT_SWING.get(), ChixiaoAudio.SWING_VOLUME, ChixiaoAudio.SWING_PITCH);
    }

    public static void receive(AbilityVfxPayload cue) {
        if (cue.theme() == SPIRIT) {
            SpiritBellView.receiveLegacyCue(cue);
            return;
        }
        if (cue.theme() == WAR) {
            com.myriad.client.firstperson.blade.WarBladeView.receiveLegacyCue(cue);
            return;
        }
        var mc=Minecraft.getInstance();int id=available(mc);
        if(id==0 || cue.theme()!=id || cue.owner()!=mc.player.getId())return;
        attach(mc,id);
        if(cue.started()<newest)return;
        newest=cue.started();
        if (id == WAR && (int)cue.angle() == com.myriad.character.ability.WarSpiritHandCues.BASIC) return; // Local input already owns the basic.
        motion().cue(cue.variant(),(int)cue.angle(),owner.tickCount,cue.life(),cue.radius());
    }

    public static boolean render(HandRenderContext event) {
        if (SpiritBellView.render(event)) return true;
        if (com.myriad.client.firstperson.blade.WarBladeView.render(event)) return true;
        var mc=Minecraft.getInstance();int id=available(mc);
        if(id==0 || id==SPIRIT || id==WAR || event.isCanceled())return false;
        attach(mc,id);
        if(event.getHand()!=InteractionHand.MAIN_HAND || !correct(event.getItemStack(),id))return false;
        double now=owner.tickCount+event.getPartialTick();
        WeaponMicroMotion.apply(event,id==WAR ? .48 : .80,motion().active(now));
        if (motion().active(now)) event.holdEquipped();
        float equip=event.getEquipProgress();
        boolean left=owner.getMainArm()==HumanoidArm.LEFT;
        var pose=motion().pose(now);
        var item=WarSpiritHandRig.item(motion(),now,id==WAR,left,equip);
        var stack=event.getPoseStack();stack.pushPose();
        try {
            stack.mulPose(item);
            ClientItemRenderer.submit(owner,event.getItemStack(),ItemDisplayContext.NONE,stack,
                    event.getSubmitNodeCollector(),event.getPackedLight());
        } finally {stack.popPose();}
        if (id==WAR) {
            int valor = ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_VALOR);
            double inspectProg = DAO.inspectProgress(now);
            if (inspectProg > 0) {
                int lockStage = inspectProg >= 0.56 ? 4 : inspectProg >= 0.43 ? 3 : inspectProg >= 0.30 ? 2 : inspectProg >= 0.17 ? 1 : 0;
                if (lockStage > inspectLockSound && mc.level != null) {
                    inspectLockSound = lockStage;
                    mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                            ModSounds.foley("blade"), net.minecraft.sounds.SoundSource.PLAYERS,
                            lockStage == 4 ? .24f : .16f, 0.92f + lockStage * 0.14f, false);
                }
                AttackTrailRenderer.submit(event, WarBladeValorGeometry.inspectMesh(item,
                        valor, inspectProg, now, LobbyClient.reducedMotion()));
            } else {
                inspectLockSound = 0;
                AttackTrailRenderer.submit(event, WarBladeValorGeometry.mesh(item,
                        valor, now, LobbyClient.reducedMotion()));
            }
            AttackTrailRenderer.submit(event,MeleeBladeLight.swept(now,DAO.basicStart(now),.36,2.8,
                    MeleeBladeLight.COPPER,new org.joml.Vector3f(0,.30f,0),new org.joml.Vector3f(0,1.474f,0),
                    at->WarSpiritHandRig.item(DAO,at,true,left,equip)));
        } else {
            double inspectProg = BELL.inspectProgress(now);
            if (inspectProg > 0) {
                int stage = inspectProg >= 0.42 ? 2 : inspectProg >= 0.24 ? 1 : 0;
                if (stage > spiritInspectSound && mc.level != null) {
                    spiritInspectSound = stage;
                    mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                            stage == 2 ? net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_RESONATE
                                    : net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                            net.minecraft.sounds.SoundSource.PLAYERS,
                            stage == 2 ? .28f : .24f, stage == 2 ? 1.48f : 1.62f, false);
                }
                AttackTrailRenderer.submit(event, WarSpiritHandRig.spiritInspectBloom(item, inspectProg, now, LobbyClient.reducedMotion()));
            } else {
                spiritInspectSound = 0;
            }
            WeaponCastLight.submit(event,item,new org.joml.Vector3f(0,.47f,0),new org.joml.Vector3f(0,-1,0),
                    motion().releaseAge(now),3.1,.065,.045,0xFBE1A7);
        }
        drawArm(event,pose,item,left,false);
        if(owner.getOffhandItem().isEmpty() && pose.palm().y> -1.10)drawArm(event,pose,item,left,true);
        event.setCanceled(true);
        return true;
    }

    private static void drawArm(HandRenderContext event,WarSpiritHandMotion.Pose pose,Matrix4f item,boolean left,boolean off) {
        if (FirstPersonArmVisibility.hidePlayerArms()) return;
        boolean slim=owner.getSkin().model()==PlayerModelType.SLIM, armLeft=left!=off;
        if(slim && slimArms==null)slimArms=NightDaggerArmModel.bake(true);
        if(!slim && wideArms==null)wideArms=NightDaggerArmModel.bake(false);
        String side=armLeft?"left":"right";
        var arm=(slim?slimArms:wideArms).getChild(side+"_arm");
        arm.getChild(side+"_sleeve").visible=owner.isModelPartShown(
                armLeft?PlayerModelPart.LEFT_SLEEVE:PlayerModelPart.RIGHT_SLEEVE);
        var stack=event.getPoseStack();stack.pushPose();
        try {
            stack.mulPose(WarSpiritHandRig.arm(pose,item,theme==WAR,left,off,slim,event.getEquipProgress()));
            var type=RenderTypes.entityTranslucent(owner.getSkin().body().texturePath());
            event.getSubmitNodeCollector().submitModelPart(arm,stack,type,event.getPackedLight(),OverlayTexture.NO_OVERLAY,null);
        } finally {stack.popPose();}
    }
}
