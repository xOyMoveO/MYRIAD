package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.character.skills.rivet.StationArmor;
import com.myriad.character.skills.shuo.ShuoBladeMarks;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.shuo.ShuoWeaponState;
import com.myriad.character.skills.tianxing.ThunderCircuit;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.character.skills.yike.RainbowCalibration;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.character.skills.yingxiao.DeathMark;
import com.myriad.character.skills.yingxiao.ShadowClones;
import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.QinuoClient;
import static com.myriad.client.state.QinuoClient.phase;
import com.myriad.client.state.LuoxiaPoseClient;
import com.myriad.client.state.YikeClientState;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Dynamic, skill-coupled third-person cosmetics for MYRIAD heroes.
 * Uses per-bone Blockbench sub-models plus fullbright dynamic ribbon/arc/aura geometry.
 */
public final class HeroGarbRenderer {
    public static final List<String> CHIXIAO_PARTS = List.of(
            "chixiao_garb_topknot", "chixiao_garb_banner", "chixiao_garb_shoulder_l",
            "chixiao_garb_shoulder_r", "chixiao_garb_tassets");
    public static final List<String> TIANXING_PARTS = List.of(
            "tianxing_garb_ponytail", "tianxing_garb_clasp", "tianxing_garb_ring",
            "tianxing_garb_shoulder_l", "tianxing_garb_shoulder_r", "tianxing_garb_coat");
    public static final List<String> LINGYUAN_PARTS = List.of(
            "lingyuan_garb_hairknot", "lingyuan_garb_halo", "lingyuan_garb_sword_orb",
            "lingyuan_garb_shoulder_l", "lingyuan_garb_shoulder_r", "lingyuan_garb_robe");
    public static final List<String> HANZE_PARTS = List.of(
            "hanze_garb_hair", "hanze_garb_collar", "hanze_garb_crystal",
            "hanze_garb_shoulder_l", "hanze_garb_shoulder_r", "hanze_garb_cloak");
    public static final List<String> YUNSHENG_PARTS = List.of(
            "yunsheng_garb_hair", "yunsheng_garb_collar", "yunsheng_garb_crane",
            "yunsheng_garb_shoulder_l", "yunsheng_garb_shoulder_r", "yunsheng_garb_sash", "yunsheng_garb_belt");
    public static final List<String> SHUO_PARTS = List.of(
            "shuo_garb_topknot", "shuo_garb_collar", "shuo_garb_crest",
            "shuo_garb_shoulder_l", "shuo_garb_shoulder_r", "shuo_garb_haori", "shuo_garb_belt");
    public static final List<String> RIVET_PARTS = List.of(
            "rivet_garb_goggles", "rivet_garb_collar", "rivet_garb_pack",
            "rivet_garb_coil", "rivet_garb_shoulder_l", "rivet_garb_shoulder_r");
    public static final List<String> YINGXIAO_PARTS = List.of(
            "yingxiao_garb_hood", "yingxiao_garb_collar", "yingxiao_garb_crest",
            "yingxiao_garb_shoulder_l", "yingxiao_garb_shoulder_r", "yingxiao_garb_cloak");
    public static final List<String> QINGLUO_PARTS = List.of(
            "qingluo_garb_hair", "qingluo_garb_collar", "qingluo_garb_bud",
            "qingluo_garb_shoulder_l", "qingluo_garb_shoulder_r", "qingluo_garb_skirt", "qingluo_garb_belt");
    public static final List<String> XUANCHEN_PARTS = List.of(
            "xuanchen_garb_crown", "xuanchen_garb_collar", "xuanchen_garb_talisman",
            "xuanchen_garb_shoulder_l", "xuanchen_garb_shoulder_r", "xuanchen_garb_robe", "xuanchen_garb_belt");
    public static final List<String> YIKE_PARTS = List.of(
            "yike_garb_optic", "yike_garb_collar", "yike_garb_fin", "yike_garb_prism",
            "yike_garb_shoulder_l", "yike_garb_shoulder_r", "yike_garb_cape");
    public static final List<String> LUOXIA_PARTS = List.of(
            "luoxia_garb_hair", "luoxia_garb_cowl", "luoxia_garb_quiver", "luoxia_garb_feather",
            "luoxia_garb_shoulder_l", "luoxia_garb_shoulder_r", "luoxia_garb_cloak");
    public static final List<String> KEHENG_PARTS = List.of(
            "keheng_garb_hair", "keheng_garb_collar", "keheng_garb_arc", "keheng_garb_hand",
            "keheng_garb_shoulder_l", "keheng_garb_shoulder_r", "keheng_garb_coat", "keheng_garb_belt");

    public static final List<String> JIE_PARTS = List.of(
            "jie_garb_hair", "jie_garb_tail", "jie_garb_tunic", "jie_garb_straw", "jie_garb_ear",
            "jie_garb_coat", "jie_garb_sleeve", "jie_garb_halo", "jie_garb_grip", "jie_garb_orb");
    public static final List<String> YINZHE_PARTS = List.of(
            "yinzhe_garb_mask", "yinzhe_garb_crown", "yinzhe_garb_skirt", "yinzhe_garb_robe",
            "yinzhe_garb_hair", "yinzhe_garb_sleeve", "yinzhe_garb_mother", "yinzhe_garb_child",
            "yinzhe_garb_king", "yinzhe_garb_leg", "yinzhe_garb_tip", "yinzhe_garb_needle",
            "yinzhe_garb_blood");

    public static final Map<String, List<String>> ALL_GARB_PARTS = Map.ofEntries(
            Map.entry("chixiao", CHIXIAO_PARTS),
            Map.entry("tianxing", TIANXING_PARTS),
            Map.entry("lingyuan", LINGYUAN_PARTS),
            Map.entry("hanze", HANZE_PARTS),
            Map.entry("yunsheng", YUNSHENG_PARTS),
            Map.entry("huzuo",List.of("opera_zuo_hair","opera_zuo_mask","opera_zuo_coat","opera_zuo_arm",
                    "opera_zuo_leg","opera_zuo_ribbon","opera_wei_hair","opera_wei_mask","opera_wei_coat",
                    "opera_wei_arm","opera_wei_leg","opera_wei_ribbon")),
            Map.entry("qinuo",List.of("qinuo_garb_hair","qinuo_garb_visor","qinuo_garb_terminal",
                    "qinuo_garb_jacket","qinuo_garb_boot","qinuo_garb_wing","qinuo_garb_spine",
                    "qinuo_garb_pod","qinuo_garb_mask","qinuo_garb_arm","qinuo_garb_blade",
                    "qinuo_garb_sleeve","qinuo_garb_trouser","qinuo_garb_greave","qinuo_garb_chest","qinuo_garb_booster")),
            Map.entry("yinzhe", YINZHE_PARTS),
            Map.entry("jie", JIE_PARTS),
            Map.entry("shuo", SHUO_PARTS),
            Map.entry("rivet", RIVET_PARTS),
            Map.entry("yingxiao", YINGXIAO_PARTS),
            Map.entry("qingluo", QINGLUO_PARTS),
            Map.entry("xuanchen", XUANCHEN_PARTS),
            Map.entry("yike", YIKE_PARTS),
            Map.entry("luoxia", LUOXIA_PARTS),
            Map.entry("keheng", KEHENG_PARTS));

    private HeroGarbRenderer() {}

    /** Returns true when the costume replaces the vanilla held item. */
    public static boolean submit(
            Object parent, ArmedEntityRenderState state, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector out, int light) {
        if (!(parent instanceof PlayerModel model) || arm != state.mainArm
                || !(state instanceof AvatarRenderState avatar)
                || avatar.isInvisible || avatar.isSpectator || !ClientDataHolder.modEnabled()) {
            return false;
        }
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(avatar.id) instanceof AbstractClientPlayer actor)
                || !actor.isAlive()) {
            return false;
        }
        if (actor != mc.player && !FogOfWarClient.shouldRenderPlayer(avatar.id)) return false;
        double distance = mc.player == null ? 0.0 : mc.player.distanceTo(actor);
        if (distance > 32.0 && QinuoClient.armor(actor, state.ageInTicks % 1) == 0) return false;

        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        boolean local = actor == mc.player;
        boolean reduced = LobbyClient.reducedMotion();

        int layers = com.myriad.client.firstperson.QianyaView.stage(actor, true);
        if (layers > 0) {
            var mark = new GarbKit(actor, ModItems.QIANYA.get(), "yinzhe_garb_", stack, out, light);
            float t = reduced ? 0f : state.ageInTicks;
            float bob = reduced ? 0f : (float) Math.sin(t * .21f) * .45f;
            if (layers == 15) {
                // Iconic black-gold Mother-Gu perched prominently over the host's shoulder so visible from front & back!
                mark.part(model.body, "mother", -5.2f, -1.6f + bob * .6f, 1.8f,
                        .24f, -.35f, -.22f + bob * .10f, 1.18f, 1.18f);
                if (!reduced && distance <= 26.0) {
                    var halo = new ArrayList<Quad>(8);
                    double a = t * .12;
                    for (int i = 0; i < 4; i++) {
                        double ang = a + i * (Math.PI * 0.5);
                        addDiamond(halo, new Vec3(Math.cos(ang) * .48, -.05 + Math.sin(ang * 2) * .06, Math.sin(ang) * .48),
                                .055, i % 2 == 0 ? 0xFFD266 : 0xBA55FF, .85f);
                    }
                    submitBoneQuads(model.body, halo, stack, out);
                }
            } else {
                float orbit = t * (layers >= 10 ? .18f : .11f);
                float rad = layers >= 10 ? 8.6f : 7.8f;
                float size = layers >= 10 ? .66f : .52f;
                mark.part(model.body, layers >= 10 ? "blood" : "needle",
                        (float) Math.cos(orbit) * rad, 1.4f + bob, (float) Math.sin(orbit) * rad,
                        .25f, -orbit, bob * .35f, size, size);
            }
        }
        if (item.is(ModItems.RED_THREAD.get())) {
            var look=com.myriad.client.state.TwinClient.pose(actor.getId());
            if (look==null) return false;
            boolean wei=look.wei();
            var kit=new GarbKit(actor,ModItems.RED_THREAD.get(),wei?"opera_wei_":"opera_zuo_",stack,out,light);
            var dir=com.myriad.client.firstperson.dagger.OperaPoseTracker.ribbonDirective(actor,partial);
            float age=actor.tickCount+partial;
            float ribbonPhase=reduced?0f:HeroGarbMotion.advancePhase(actor,0,partial,dir.flutterSpeed());
            float wave=reduced?0:(float)Math.sin(ribbonPhase)*dir.flutterAmp();
            float wave2=reduced?0:(float)Math.cos(ribbonPhase*0.82f)*dir.flutterAmp()*0.7f;
            kit.part(model.body,"coat",0,6,0,0,0,0,1,1);
            kit.part(model.head,"hair",0,-4,0,0,0,0,1,1);
            float maskTilt=wei || look.solo()?0f:(.13f + wave*0.18f);
            kit.part(model.head,"mask",0,-4,-4.92f,0,0,maskTilt,1,1);
            for (int sign:new int[]{-1,1}) {
                var bone=sign>0?model.leftArm:model.rightArm;
                kit.part(bone,"arm",sign,4,0,0,0,0,1,1);
                kit.part(sign>0?model.leftLeg:model.rightLeg,"leg",0,6,0,0,0,0,1,1);
                // Dynamic silk shoulder ribbons: positive pitch sweeps hanging ribbons BACKWARD (+Z)
                // cleanly clear of torso and swinging legs during sprint, flaring out on strikes.
                float sideWave = sign > 0 ? wave : wave2;
                float rPitch = Math.max(0.18f, dir.sweepBack() + sideWave * 0.55f);
                float rYaw = sign * (0.16f + dir.veilTuck() * 0.22f) + sideWave * 0.24f;
                float rRoll = -sign * (dir.flareOut() + sideWave * 0.50f);
                float rZ = 4.0f + Math.max(0f, dir.sweepBack() - 0.24f) * 1.1f;
                kit.part(model.body,"ribbon",sign*5.25f,1.0f,rZ,rPitch,rYaw,rRoll,1,1);
            }
            if (look.solo()) {
                var partnerMask=new GarbKit(actor,ModItems.RED_THREAD.get(),"",stack,out,light);
                float bob = reduced ? 0f : (float) Math.sin(age * 0.14f) * 1.1f;
                partnerMask.part(model.body,wei?"opera_zuo_mask":"opera_wei_mask",
                        9.4f,2.6f+bob,-1.2f,0.06f,-0.28f,wave*0.45f,.68f,.68f);
            }
            return false;
        }
        if (item.is(ModItems.ORBIT.get())) {
            if (!ClientPreferences.Option.QINUO_COSMETICS.on()) return false;
            var kit = new GarbKit(actor, ModItems.ORBIT.get(), "qinuo_garb_", stack, out, light);
            var weaponKit = new GarbKit(actor, ModItems.ORBIT.get(), "", stack, out, light);
            float liveLock = QinuoClient.armor(actor, partial);
            var track = com.myriad.client.firstperson.ranged.OrbitPoseTracker.get(actor);
            float lock = (float) track.armorDisengageLock(actor.tickCount + partial, liveLock);
            renderQinuo(kit, weaponKit, model, actor, HeroGarbMotion.frame(actor, partial), partial, reduced, distance, lock, stack, out);
            return lock >= .28f;
        }
        if (item.is(ModItems.QIANYA.get())) {
            if (ClientPreferences.Option.YINZHE_COSMETICS.on()) {
                renderYinzhe(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.CHIXIAO_BLADE.get())) {
            if (ClientPreferences.Option.CHIXIAO_COSMETICS.on()) {
                renderChixiao(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.LEITINGJIAN.get())) {
            if (ClientPreferences.Option.TIANXING_COSMETICS.on()) {
                renderTianxing(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.LINGYUAN_SWORD.get())) {
            if (ClientPreferences.Option.LINGYUAN_COSMETICS.on()) {
                renderLingyuan(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.SHUANGBING.get())) {
            if (ClientPreferences.Option.HANZE_COSMETICS.on()) {
                renderHanze(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.YUNSHENG_BELL.get())) {
            if (ClientPreferences.Option.YUNSHENG_COSMETICS.on()) {
                renderYunsheng(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.QUEYUE.get())) {
            if (ClientPreferences.Option.JIE_COSMETICS.on()) {
                renderJie(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.SHUO_SWORD.get())) {
            if (ClientPreferences.Option.SHUO_COSMETICS.on()) {
                renderShuo(model, actor, item, HeroGarbMotion.frame(actor, partial), local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.RIVET_HAMMER.get())) {
            if (ClientPreferences.Option.RIVET_COSMETICS.on()) {
                renderRivet(model, actor, HeroGarbMotion.frame(actor, partial), local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.YINGCI.get())) {
            if (ClientPreferences.Option.YINGXIAO_COSMETICS.on()) {
                renderYingxiao(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.QINGLUO_STAFF.get())) {
            if (ClientPreferences.Option.QINGLUO_COSMETICS.on()) {
                renderQingluo(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.ZHENQI.get())) {
            if (ClientPreferences.Option.XUANCHEN_COSMETICS.on()) {
                renderXuanchen(model, actor, HeroGarbMotion.frame(actor, partial), local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.HONG_LIE.get())) {
            if (ClientPreferences.Option.YIKE_COSMETICS.on()) {
                renderYike(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.GUIXIA_BOW.get())) {
            if (ClientPreferences.Option.LUOXIA_COSMETICS.on()) {
                renderLuoxia(model, actor, HeroGarbMotion.frame(actor, partial), partial, local, reduced, distance, stack, out, light);
            }
        } else if (item.is(ModItems.HENGKE.get())) {
            if (ClientPreferences.Option.KEHENG_COSMETICS.on()) {
                renderKeheng(model, actor, HeroGarbMotion.frame(actor, partial), local, reduced, distance, stack, out, light);
            }
        }
        return false;
    }

    // =========================================================================
    // 1. CHIXIAO (破军·赤霄) — War Banner, Hematite Lamellar Armor, Valor Locks
    // =========================================================================
    private static void renderChixiao(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f,
            float partial, boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.CHIXIAO_BLADE.get(), "chixiao_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        var dir = com.myriad.client.firstperson.blade.WarBladePoseTracker.garbDirective(p, partial);

        int inlays;
        boolean warGod;
        int cleaves;
        boolean shielded;
        boolean recastReady;
        if (local) {
            int valor = ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_VALOR);
            inlays = ChixiaoValor.inlaySegments(valor);
            warGod = ClientDataHolder.buffTicks(ChixiaoValor.BUFF_UB_FORM) > 0 || f.ultWeight() > 0.05f;
            cleaves = ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_UB_CLEAVES);
            recastReady = ClientDataHolder.buffTicks(ChixiaoValor.BUFF_UA_RECAST) > 0;
            var pd = ClientDataHolder.get();
            shielded = (pd != null && pd.shield() > 0.5f)
                    || ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_MA_SHIELD) > 0
                    || ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_PB_SHIELD) > 0
                    || ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_UB_SHIELD) > 0;
        } else {
            var sample = EnemyHealthBars.visible(p);
            inlays = sample == null ? 0 : sample.inlays();
            warGod = f.ultWeight() > 0.05f;
            cleaves = warGod ? 4 : 0;
            recastReady = false;
            shielded = sample != null && sample.shield() > 0.5f;
        }

        if (!hasHelmet) {
            kit.part(model.head, "topknot", 0f, -7.75f, 0.5f, 0f, 0f, 0f, 1f, 1f);
        }

        float motion = reduced ? 0f : 1f;
        float warLift = (warGod ? 0.14f : 0f) + (recastReady ? 0.12f : 0f) + (inlays >= 4 ? 0.06f : 0f);
        float bannerPitch = 0.05f
                + motion * (0.28f * f.speed() + 0.16f * f.dashWeight() + 0.12f * f.stop()
                + 0.10f * f.land() - 0.14f * f.chargeWeight() - warLift - 0.10f * f.burstWeight()
                + dir.bannerPitchBoost()
                + 0.025f * (float) Math.sin(f.clock() * 0.15f));
        float bannerRoll = motion * (f.capeLag() * 0.24f + f.swingPulse() * 0.10f + dir.bannerRollKick());
        kit.part(model.body, "banner", 0f, 2.5f, 2.5f, bannerPitch, 0f, bannerRoll, 1f, 1f);

        float tassetPitch = 0.03f + motion * (0.22f * f.speed() + 0.12f * f.land() + 0.08f * f.stop() + dir.tassetFlare());
        float tassetRoll = motion * (f.capeLag() * 0.14f + dir.bannerRollKick() * 0.35f);
        kit.part(model.body, "tassets", 0f, 9.75f, 0f, tassetPitch, 0f, tassetRoll, 1f, 1f);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        float pauldronLift = motion * dir.pauldronLift();
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f - pauldronLift * 1.4f, 0f, 0f, 0f, -pauldronLift * 0.45f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f - pauldronLift * 1.4f, 0f, 0f, 0f, pauldronLift * 0.45f, armWidth, 1f);

        if (distance <= 26.0) {
            var quads = chixiaoDynamicQuads(f, inlays, warGod || dir.wingSpread() > 0.35f, cleaves,
                    shielded || f.guardWeight() > 0.05f || dir.inspectGlow() > 0.25f,
                    recastReady || dir.inspectGlow() > 0.40f, bannerPitch, bannerRoll, reduced);
            submitBoneQuads(model.body, quads, stack, out);
        }
    }

    /** Pure-math dynamic quads for Chixiao's valor spine locks, banner pennants, and War God aura. */
    public static List<Quad> chixiaoDynamicQuads(
            HeroGarbMotion.Frame f, int inlays, boolean warGod, int cleaves,
            boolean shielded, boolean recastReady, float bannerPitch, float bannerRoll, boolean reduced) {
        var quads = new ArrayList<Quad>(36);
        float t = reduced ? 0f : f.clock();
        float pulse = reduced ? 0.92f : 0.84f + 0.16f * (float) Math.sin(t * 0.28f);

        // Banner local matrix matches banner bone attachment at (0, 2.5/16, 2.5/16).
        Matrix4f bannerM = new Matrix4f()
                .translate(0f, 2.5f / 16f, 2.5f / 16f)
                .rotateZ(bannerRoll)
                .rotateX(bannerPitch);

        // 1. Four Valor spine lock inlays along back rack (aligning with banner studs).
        int activeLocks = Math.clamp(inlays, 0, 4);
        if (warGod && activeLocks < 3) activeLocks = 3;
        float[] lockYs = {1.75f, 3.125f, 4.5f, 5.875f};
        for (int i = 0; i < activeLocks; i++) {
            float y0 = (lockYs[i] - 2.5f - 0.35f) / 16f;
            float y1 = (lockYs[i] - 2.5f + 0.50f) / 16f;
            float z = (3.38f - 2.5f) / 16f;
            int col = activeLocks == 4 || warGod ? 0xFFE38E : (activeLocks >= 2 ? 0xEAB54E : 0xC68646);
            addTransformedPlane(quads, bannerM, -0.68f / 16f, 0.68f / 16f, y0, y1, z, col, 0.90f * pulse);
        }
        if (activeLocks == 4 || warGod || recastReady) {
            float z = (3.44f - 2.5f) / 16f;
            addTransformedPlane(quads, bannerM, -0.26f / 16f, 0.26f / 16f,
                    (1.2f - 2.5f) / 16f, (6.5f - 2.5f) / 16f, z, 0xFFF2B8, 0.96f * pulse);
        }

        // 2. Twin dynamic war-banner cloth pennants with graceful vertical S-drape at idle and fierce sweep at speed.
        int segs = reduced ? 3 : 6;
        float vigor = Math.max(f.speed(), Math.max(f.dashWeight(), Math.max(f.burstWeight(), warGod ? 0.65f : 0f)));
        for (int idx = 0; idx < 2; idx++) {
            Vec3 anchor = idx == 0
                    ? new Vec3(6.2 / 16.0, (-13.125 - 2.5) / 16.0, (4.6 - 2.5) / 16.0)
                    : new Vec3(1.85 / 16.0, (-14.25 - 2.5) / 16.0, (4.65 - 2.5) / 16.0);
            Vec3 node = transformPoint(bannerM, anchor);
            double totalLen = idx == 0 ? 0.78 : 0.62;
            for (int s = 1; s <= segs; s++) {
                double u = (double) s / segs;
                double idleS = 0.18 * Math.sin(u * Math.PI * 1.45 + idx * 1.1);
                double flutter = reduced ? 0.0 : (0.14 + 0.34 * vigor) * Math.sin(t * 0.30 - s * 0.65 + idx * 1.9);
                Vec3 dir = new Vec3(
                        (idx == 0 ? 0.24 - 0.14 * u : 0.12 - 0.06 * u) + idleS * (1.0 - 0.5 * vigor)
                                + f.ribbonLag() * 0.55 + flutter * 0.42,
                        0.78 - 0.48 * vigor - 0.16 * f.land() - (warGod ? 0.14 : 0.0),
                        0.28 + 0.74 * vigor + 0.24 * f.stop()
                ).normalize();
                Vec3 next = node.add(dir.scale(totalLen / segs));
                Vec3 across = new Vec3(0.052 - 0.020 * u, 0.012, 0.010);
                int col = (warGod || activeLocks == 4) && u > 0.50 ? 0xF5C96B
                        : (u < 0.40 ? 0x8C1F24 : (u < 0.80 ? 0xC23332 : 0xE6B15C));
                addDoubleStrip(quads, node, next, across, col, (float) (0.94 - 0.16 * u));
                node = next;
            }
        }

        // 3. War God form (R-B 横刀镇岳): high-contrast dual-tier crimson-gold martial wings & cleave seals.
        if (warGod) {
            float flare = reduced ? 0.85f : 0.78f + 0.22f * (float) Math.sin(t * 0.42f);
            for (int side : new int[]{-1, 1}) {
                Vec3 base = new Vec3(side * 0.22, 0.02, 0.28);
                Vec3 mid = new Vec3(side * (0.64 + 0.06 * flare), -0.22, 0.38);
                Vec3 tip = new Vec3(side * (0.98 + 0.08 * flare), -0.54, 0.44);
                addDoubleStrip(quads, base, mid, new Vec3(0, 0.11, 0.024), 0xB82D30, 0.84f * flare);
                addDoubleStrip(quads, mid, tip, new Vec3(0, 0.072, 0.018), 0xFFD972, 0.94f * flare);
                // Secondary lower crimson-gold wing tier framing shoulders
                Vec3 lowBase = new Vec3(side * 0.24, 0.20, 0.30);
                Vec3 lowTip = new Vec3(side * (0.76 + 0.06 * flare), 0.06, 0.40);
                addDoubleStrip(quads, lowBase, lowTip, new Vec3(0, 0.065, 0.016), 0xD94B38, 0.80f * flare);
            }
            int orbs = Math.clamp(cleaves, 0, 4);
            for (int i = 0; i < orbs; i++) {
                double a = (reduced ? 0.0 : t * 0.14) + i * (Math.PI * 2.0 / Math.max(1, orbs));
                Vec3 c = new Vec3(Math.cos(a) * 0.40, 0.06 + Math.sin(a) * 0.22, 0.38);
                addDiamond(quads, c, 0.078, 0xFFE699, 0.96f);
            }
        }

        // 4. Shield / Brace geometric copper-gold shoulder guard arcs framing pauldrons from both front & back.
        if (shielded || f.chargeWeight() > 0.05f) {
            float sw = shielded ? 0.86f : f.chargeWeight();
            for (int side : new int[]{-1, 1}) {
                Vec3 a = new Vec3(side * 0.50, -0.04, 0.16);
                Vec3 b = new Vec3(side * 0.56, 0.26, 0.02);
                Vec3 c = new Vec3(side * 0.48, 0.56, 0.14);
                addDoubleStrip(quads, a, b, new Vec3(0.024, 0.0, 0.030), 0xD9A24E, 0.84f * sw);
                addDoubleStrip(quads, b, c, new Vec3(0.020, 0.0, 0.024), 0xFFE394, 0.78f * sw);
            }
        }
        return quads;
    }

    // =========================================================================
    // 2. TIANXING (雷部·天刑) — Midnight Ponytail, Spinning Thunder Wheel, Live Arcs
    // =========================================================================
    private static void renderTianxing(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f,
            float partial, boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.LEITINGJIAN.get(), "tianxing_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        var dir = com.myriad.client.firstperson.blade.ThunderBladePoseTracker.garbDirective(p, partial);

        int wedges = local ? Math.clamp(ClientDataHolder.syncedCounter(ThunderCircuit.WEDGE_COUNTER_KEY), 0, 2) : 0;
        int paStacks = local ? Math.clamp(ClientDataHolder.syncedCounter(ThunderCircuit.PA_STACKS_KEY), 0, 2) : 0;
        boolean pbReady = local && ClientDataHolder.buffTicks("g1_tianxing_pb") > 0;

        float motion = reduced ? 0f : 1f;
        if (!hasHelmet) {
            float hairPitch = 0.14f + motion * (0.58f * f.speed() + 0.32f * f.dashWeight()
                    + 0.22f * f.land() + 0.18f * f.stop() + dir.hairKick()
                    + 0.05f * (float) Math.sin(f.clock() * 0.24f));
            float hairRoll = motion * (f.ribbonLag() * 0.44f);
            kit.part(model.head, "clasp", 0f, -6.75f, 4.25f, 0f, 0f, 0f, 1f, 1f);
            kit.part(model.head, "ponytail", 0f, -6.75f, 4.25f, hairPitch, 0f, hairRoll, 1f, 1f);
            if (distance <= 24.0) {
                submitBoneQuads(model.head, tianxingHeadRibbons(f, pbReady, reduced), stack, out);
            }
        }

        // Dynamic spinning & floating Thunder Conductor Wheel behind back.
        // Uses monotonic PhaseIntegrator to prevent phase-multiplication twitching on energy/speed changes.
        float energy = Math.clamp(
                paStacks * 0.25f + (pbReady ? 0.55f : 0f) + f.guardWeight() * 0.85f
                        + f.chargeWeight() * 0.90f + f.ultWeight() * 1.0f + f.burstWeight() * 0.70f,
                0f, 1.4f);
        float spinRate = 0.045f + 0.095f * energy + 0.04f * f.swingPulse() + dir.wheelSpinBoost();
        float wheelSpin = reduced ? (pbReady || f.ultWeight() > 0.05f ? 0.785f : 0f)
                : HeroGarbMotion.advancePhase(p, 0, partial, spinRate);
        float bob = reduced ? 0f : 0.45f * (float) Math.sin(f.clock() * 0.16f);
        float wheelScale = 0.92f + 0.16f * Math.max(f.guardWeight(), f.ultWeight())
                + 0.08f * f.burstWeight() + dir.wheelScaleBoost();
        float wheelPitch = motion * (0.12f * f.speed() + 0.10f * f.dashWeight());
        float wheelYaw = motion * (-f.capeLag() * 0.22f);
        kit.part(model.body, "ring", 0f, 3.0f + bob, 4.5f + 0.6f * f.guardWeight(),
                wheelPitch, wheelYaw, wheelSpin, wheelScale, wheelScale);

        float coatPitch = 0.08f + motion * (0.50f * f.speed() + 0.35f * f.dashWeight()
                + 0.22f * f.stop() + 0.15f * f.land() + dir.coatFlare()
                + 0.04f * (float) Math.sin(f.clock() * 0.20f));
        float coatRoll = motion * (f.capeLag() * 0.30f);
        kit.part(model.body, "coat", 0f, 5.5f, 2.5f, hemPitch(model, 5.5f, coatPitch), 0f, coatRoll, 1f, 1f);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        if (distance <= 26.0) {
            var quads = tianxingDynamicQuads(f, wedges, paStacks, pbReady, wheelSpin, bob, wheelScale, reduced, dir.arcIntensity());
            submitBoneQuads(model.body, quads, stack, out);
        }
    }

    private static List<Quad> tianxingHeadRibbons(HeroGarbMotion.Frame f, boolean pbReady, boolean reduced) {
        var quads = new ArrayList<Quad>(24);
        int segs = reduced ? 3 : 6;
        float t = reduced ? 0f : f.clock();
        float vigor = Math.max(f.speed(), Math.max(f.dashWeight(), pbReady ? 0.5f : 0f));
        for (int side : new int[]{-1, 1}) {
            Vec3 node = new Vec3(side * 0.10, -0.42, 0.29);
            double len = side < 0 ? 0.84 : 0.70;
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double crackle = reduced ? 0.0 : (0.14 + 0.32 * vigor) * Math.sin(t * 0.32 - i * 0.70 + side * 1.7);
                Vec3 dir = new Vec3(
                        side * (0.34 - 0.44 * u) + f.ribbonLag() * 0.58 + crackle * 0.42,
                        0.72 - 0.38 * vigor - 0.16 * f.land(),
                        0.26 + 0.72 * vigor + 0.22 * f.stop()
                ).normalize();
                Vec3 next = node.add(dir.scale(len / segs));
                Vec3 across = new Vec3(0.042 - 0.016 * u, 0.009 * side, 0.006);
                int col = pbReady && u > 0.45 ? 0xE8FBFF : (u < 0.35 ? 0x2A69C4 : (u < 0.75 ? 0x57DCFF : 0xE8FBFF));
                addDoubleStrip(quads, node, next, across, col, (float) (0.92 - 0.16 * u));
                node = next;
            }
        }
        return quads;
    }

    /** Pure-math live crackling arcs, wedge resonance crystals, and Thunder Guard halo for Tianxing. */
    public static List<Quad> tianxingDynamicQuads(
            HeroGarbMotion.Frame f, int wedges, int paStacks, boolean pbReady,
            float wheelSpin, float bob, float wheelScale, boolean reduced) {
        return tianxingDynamicQuads(f, wedges, paStacks, pbReady, wheelSpin, bob, wheelScale, reduced, 0f);
    }

    public static List<Quad> tianxingDynamicQuads(
            HeroGarbMotion.Frame f, int wedges, int paStacks, boolean pbReady,
            float wheelSpin, float bob, float wheelScale, boolean reduced, float extraArcIntensity) {
        var quads = new ArrayList<Quad>(48);
        float t = reduced ? 0f : f.clock();
        float cx = 0f;
        float cy = (3.0f + bob) / 16f;
        float cz = (5.15f + 0.5f * f.guardWeight()) / 16f;
        float r = (5.4f / 16f) * wheelScale;

        // 1. Live jagged crackling lightning arcs cleanly behind the 4 rotating wheel pylons.
        float intensity = Math.clamp(0.55f + 0.18f * paStacks + (pbReady ? 0.35f : 0f)
                + 0.45f * Math.max(f.guardWeight(), Math.max(f.ultWeight(), f.chargeWeight()))
                + 0.30f * f.burstWeight() + 0.20f * f.swingPulse() + extraArcIntensity * 0.45f, 0.5f, 1.0f);
        int seed = reduced ? 0 : (int) Math.floor(t * 0.5f);
        int arcs = reduced ? 2 : 4;
        for (int i = 0; i < arcs; i++) {
            double a0 = wheelSpin + i * (Math.PI * 0.5);
            double a1 = wheelSpin + (i + 1) * (Math.PI * 0.5);
            Vec3 p0 = new Vec3(cx + Math.cos(a0) * r, cy + Math.sin(a0) * r, cz);
            Vec3 p1 = new Vec3(cx + Math.cos(a1) * r, cy + Math.sin(a1) * r, cz);
            addLightningArc(quads, p0, p1, seed + i * 17, 0.056 * intensity,
                    pbReady || f.ultWeight() > 0.1f ? 0xE8FBFF : 0x57DCFF, 0.92f * intensity, reduced ? 2 : 4);
        }

        // 2. Core corona diamond flash when Resonance (P-B), Charge, Burst, or Ult is active.
        if (pbReady || f.chargeWeight() > 0.05f || f.burstWeight() > 0.05f || f.ultWeight() > 0.05f) {
            float glow = Math.max(pbReady ? 0.75f : 0f, Math.max(f.chargeWeight(), Math.max(f.burstWeight(), f.ultWeight())));
            addDiamond(quads, new Vec3(cx, cy, cz + 0.03), 0.12 + 0.07 * glow, 0xE8FBFF, 0.96f * glow);
            addDiamond(quads, new Vec3(cx, cy, cz + 0.02), 0.20 + 0.09 * glow, 0x42BDFF, 0.70f * glow);
        }

        // 3. Field Thunder Wedge resonance diamonds (0..2) orbiting outside the wheel.
        for (int w = 0; w < Math.clamp(wedges, 0, 2); w++) {
            double ang = (reduced ? 0.4 : -t * 0.11) + w * Math.PI;
            Vec3 node = new Vec3(cx + Math.cos(ang) * (r + 0.20), cy + Math.sin(ang) * (r + 0.20), cz + 0.03);
            addDiamond(quads, node, 0.078, 0x7AE9FF, 0.96f);
            addLightningArc(quads, new Vec3(cx, cy, cz + 0.02), node, seed + 41 + w * 13,
                    0.034, 0xA8F2FF, 0.80f, 3);
        }

        // 4. Thunder Guard (E-A 天雷护体) expanding concentric electric ring around torso.
        if (f.guardWeight() > 0.05f) {
            float gw = f.guardWeight();
            double ringR = 0.56 + 0.06 * (reduced ? 0.5 : Math.sin(t * 0.45));
            int steps = reduced ? 6 : 10;
            for (int i = 0; i < steps; i++) {
                double a0 = (reduced ? 0 : t * 0.18) + i * (Math.PI * 2.0 / steps);
                double a1 = (reduced ? 0 : t * 0.18) + (i + 1) * (Math.PI * 2.0 / steps);
                Vec3 q0 = new Vec3(Math.cos(a0) * ringR, 0.30 + 0.04 * Math.sin(a0 * 2), Math.sin(a0) * ringR);
                Vec3 q1 = new Vec3(Math.cos(a1) * ringR, 0.30 + 0.04 * Math.sin(a1 * 2), Math.sin(a1) * ringR);
                addDoubleStrip(quads, q0, q1, new Vec3(0, 0.026 * gw, 0), i % 2 == 0 ? 0x57DCFF : 0xE8FBFF, 0.85f * gw);
            }
        }
        return quads;
    }

    // =========================================================================
    // 3. LINGYUAN (御剑·凌渊) — Silver Hairknot, Sword-Disc, 4-8 Orbiting Jians
    // =========================================================================
    private static void renderLingyuan(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f,
            float partial, boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.LINGYUAN_SWORD.get(), "lingyuan_garb_", stack, out, light);
        var garb = com.myriad.client.firstperson.blade.JadeSwordPoseTracker.garbFor(p, partial);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        int fieldSwords;
        boolean uaCap;
        boolean pbReady;
        boolean shielded;
        if (local) {
            var pd = ClientDataHolder.get();
            fieldSwords = pd == null ? 0 : Math.clamp(pd.flyingSwords(), 0, 8);
            uaCap = ClientDataHolder.syncedCounter(EmbeddedSwords.UA_CAP_KEY) == 8
                    || ClientDataHolder.buffTicks("g2_lingyuan_ua_recast") > 0
                    || f.ultWeight() > 0.05f;
            pbReady = ClientDataHolder.buffTicks("g2_lingyuan_pb_ready") > 0;
            shielded = (pd != null && pd.shield() > 0.5f) || f.guardWeight() > 0.05f || garb.guardOrbit() > 0.15f;
        } else {
            var sample = EnemyHealthBars.visible(p);
            fieldSwords = 0;
            uaCap = f.ultWeight() > 0.05f;
            pbReady = false;
            shielded = (sample != null && sample.shield() > 0.5f) || f.guardWeight() > 0.05f || garb.guardOrbit() > 0.15f;
        }

        if (!hasHelmet) {
            kit.part(model.head, "hairknot", 0f, -7.25f, 0.5f, 0f, 0f, 0f, 1f, 1f);
        }

        float motion = reduced ? 0f : 1f;
        float t = reduced ? 0f : f.clock();

        // Accumulate the base rotation continuously; bounded pose cues add the Lingyuan-specific offsets.
        float haloRate = 0.035f + (uaCap ? 0.075f : 0f) + 0.06f * Math.max(f.guardWeight(), f.chargeWeight());
        float haloSpin = reduced ? 0f : (HeroGarbMotion.advancePhase(p, 0, partial, haloRate)
                + 0.45f * garb.swordDrive()
                + 0.85f * garb.inspectBlend()
                + 0.65f * garb.convergePull());
        float haloBob = reduced ? 0f : (0.35f * (float) Math.sin(t * 0.13f) - 0.55f * garb.gatherLift());
        kit.part(model.body, "halo", 0f, 3.5f + haloBob, 3.5f, 0f, motion * (-f.capeLag() * 0.18f), haloSpin, 1f, 1f);

        // Multi-instance orbiting mini Returning-Jian blades (4 default, up to 6-8 during skills/ult!).
        int swordCount = uaCap ? 8 : Math.clamp(4 + Math.min(2, fieldSwords / 2), 4, 6);
        float guardOrbit = Math.max(Math.max(f.guardWeight(), garb.guardOrbit()), shielded ? 0.72f : 0f);
        float chargeUp = Math.max(f.chargeWeight(), garb.gatherLift());
        float ultWheel = uaCap ? Math.max(0.85f, f.ultWeight()) : f.ultWeight();
        float chopDrop = garb.chopDrop();
        float convergePull = garb.convergePull();

        for (int i = 0; i < swordCount; i++) {
            float frac = swordCount == 1 ? 0f : (i / (float) (swordCount - 1)) * 2f - 1f; // -1..+1
            float phase = i * 1.15f;
            float bob = reduced ? 0f : 0.55f * (float) Math.sin(t * 0.16f + phase);

            float px, py, pz, pitch, yaw, roll;
            if (guardOrbit > 0.35f) {
                // W 归剑化甲: wide 360° sword-mantle ring orbiting cleanly outside arms & pauldrons!
                double ang = (reduced ? 0.0 : t * 0.14) + i * (Math.PI * 2.0 / swordCount);
                float orbitR = 12.0f + 1.4f * f.speed() + 0.8f * Math.max(f.burstWeight(), garb.fanSpread());
                px = (float) (Math.cos(ang) * orbitR);
                pz = (float) (Math.sin(ang) * orbitR);
                py = 3.6f + bob;
                yaw = (float) (-ang + Math.PI * 0.5);
                pitch = 0.30f;
                roll = 0.38f;
            } else if (ultWheel > 0.25f) {
                // R-A 三千归宗: majestic wide 8-sword radial wheel clearing head & shoulders, snapping inward on recast!
                double ang = (reduced ? 0.0 : t * 0.085) + i * (Math.PI * 2.0 / swordCount);
                float wheelR = (8.4f + 1.0f * Math.max(f.burstWeight(), garb.fanSpread())) * (1f - 0.24f * convergePull);
                px = (float) (Math.cos(ang) * wheelR);
                py = 3.6f + (float) (Math.sin(ang) * wheelR);
                pz = 4.65f - 0.9f * convergePull;
                pitch = 0.12f * motion * f.speed() + 0.35f * convergePull;
                yaw = motion * (-f.ribbonLag() * 0.25f);
                roll = (float) (ang + Math.PI * 0.5);
            } else if (chargeUp > 0.15f || chopDrop > 0.15f) {
                // R-B 一剑开天: blades rise overhead toward sky-blade apex during gather, then drive forward-down on chop!
                float gather = chargeUp;
                px = frac * (5.8f - 2.0f * gather + 1.8f * chopDrop);
                py = -4.2f - 2.8f * gather + 5.8f * chopDrop + Math.abs(frac) * 2.0f + bob * 0.45f;
                pz = 4.0f - 1.0f * gather + 0.9f * chopDrop;
                pitch = -0.38f * gather + 0.72f * chopDrop;
                yaw = 0f;
                roll = -frac * (0.34f * gather - 0.24f * chopDrop);
            } else {
                // Default wide swordmaster fan cleanly framing outside head & shoulders, linked to pose tracker!
                float fanSpread = 0.88f + 0.22f * Math.max(f.burstWeight(), garb.fanSpread())
                        + (pbReady ? 0.12f : 0f) + 0.22f * garb.inspectBlend();
                float fanAng = frac * fanSpread;
                float fanR = 8.4f + 1.0f * Math.max(f.burstWeight(), garb.fanSpread()) + 0.7f * garb.inspectBlend();
                px = (float) Math.sin(fanAng) * fanR + motion * f.ribbonLag() * 1.4f;
                py = 4.6f - (float) Math.cos(fanAng) * 3.4f - 0.8f * garb.inspectBlend() + bob;
                pz = 4.65f + Math.abs(frac) * 0.8f + 1.1f * Math.max(f.dashWeight(), garb.swordDrive());
                pitch = (pbReady ? -0.32f : 0.08f)
                        + motion * (0.30f * f.speed() + 0.42f * Math.max(f.dashWeight(), garb.swordDrive()));
                yaw = motion * (-f.ribbonLag() * 0.25f);
                roll = fanAng * 0.88f + motion * (f.swingPulse() + 0.65f * garb.swordDrive()) * 0.16f * Math.signum(frac == 0f ? 1f : frac);
            }
            float sc = 0.74f + (uaCap ? 0.06f : 0f) + (pbReady ? 0.06f : 0f) + 0.05f * garb.inspectBlend();
            if (guardOrbit <= 0.35f) pz = rearDepth(px, pz, 0.6f + 6.25f * Math.abs((float) Math.sin(pitch)), f);
            kit.part(model.body, "sword_orb", px, py, pz, pitch, yaw, roll, sc, sc);
        }

        float robePitch = 0.07f + motion * (0.44f * f.speed() + 0.28f * Math.max(f.dashWeight(), garb.swordDrive())
                + 0.18f * f.stop() + 0.14f * f.land() + 0.035f * (float) Math.sin(t * 0.16f));
        float robeRoll = motion * (f.capeLag() * 0.28f);
        kit.part(model.body, "robe", 0f, 6.0f, 2.5f, hemPitch(model, 6.0f, robePitch), 0f, robeRoll, 1f, 1f);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        if (distance <= 26.0) {
            var quads = lingyuanDynamicQuads(f, fieldSwords, uaCap, pbReady, shielded, haloBob, reduced, garb);
            submitBoneQuads(model.body, quads, stack, out);
        }
    }

    /** Pure-math flowing jade-gold immortal ribbons & sword resonance halo for Lingyuan. */
    public static List<Quad> lingyuanDynamicQuads(
            HeroGarbMotion.Frame f, int fieldSwords, boolean uaCap, boolean pbReady,
            boolean shielded, float haloBob, boolean reduced) {
        return lingyuanDynamicQuads(f, fieldSwords, uaCap, pbReady, shielded, haloBob, reduced,
                com.myriad.client.firstperson.blade.JadeSwordPoseTracker.GarbDirective.NEUTRAL);
    }

    public static List<Quad> lingyuanDynamicQuads(
            HeroGarbMotion.Frame f, int fieldSwords, boolean uaCap, boolean pbReady,
            boolean shielded, float haloBob, boolean reduced,
            com.myriad.client.firstperson.blade.JadeSwordPoseTracker.GarbDirective garb) {
        var g = garb == null ? com.myriad.client.firstperson.blade.JadeSwordPoseTracker.GarbDirective.NEUTRAL : garb;
        var quads = new ArrayList<Quad>(44);
        float t = reduced ? 0f : f.clock();
        float vigor = Math.max(f.speed(), Math.max(Math.max(f.dashWeight(), g.swordDrive()),
                Math.max(Math.max(f.burstWeight(), g.fanSpread()), uaCap ? 0.55f : 0f)));

        // 1. Twin graceful jade-and-antique-gold Daoist immortal ribbons (仙绶飘带) in a soft S-loop drape.
        int segs = reduced ? 3 : 6;
        for (int side : new int[]{-1, 1}) {
            Vec3 node = new Vec3(side * 0.28, 0.08, 0.22);
            double totalLen = 0.82;
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double wave = reduced ? 0.0 : (0.14 + 0.30 * vigor) * Math.sin(t * 0.22 - i * 0.58 + side * 1.4);
                Vec3 dir = new Vec3(
                        side * (0.42 - 0.56 * u + 0.14 * g.inspectBlend()) + f.ribbonLag() * 0.60 + wave * 0.38,
                        0.78 - 0.42 * vigor - 0.14 * f.land() - 0.22 * Math.max(f.chargeWeight(), g.gatherLift()),
                        0.24 + 0.72 * vigor + 0.24 * f.stop()
                ).normalize();
                Vec3 next = node.add(dir.scale(totalLen / segs));
                Vec3 across = new Vec3(0.046 - 0.016 * u, 0.011 * side, 0.008);
                int col = pbReady && u > 0.45 ? 0xF2D48A
                        : (u < 0.32 ? 0x26616E : (u < 0.72 ? 0x67D4E8 : 0xE6F7F7));
                addDoubleStrip(quads, node, next, across, col, (float) (0.90 - 0.16 * u));
                node = next;
            }
        }

        // 2. Luminous resonance ring cleanly behind the sword-disc cuboids, brightening with field swords / ult / P-B.
        float cy = (3.5f + haloBob) / 16f;
        float cz = 4.05f / 16f;
        float ringAlpha = Math.clamp(0.45f + 0.07f * fieldSwords + (uaCap ? 0.38f : 0f)
                + (pbReady ? 0.35f : 0f) + 0.32f * Math.max(Math.max(f.chargeWeight(), g.gatherLift()),
                Math.max(f.burstWeight(), g.inspectBlend())), 0.42f, 0.96f);
        double ringR = 0.30 + (uaCap ? 0.16 : 0.0) + 0.08 * Math.max(f.burstWeight(), g.fanSpread())
                + 0.05 * g.inspectBlend() - 0.06 * g.convergePull();
        int ringSteps = reduced ? 6 : 10;
        int ringCol = pbReady ? 0xF5D587 : (uaCap ? 0xB8FAFC : 0x67D4E8);
        for (int i = 0; i < ringSteps; i++) {
            double a0 = (reduced ? 0.0 : -t * 0.09) + i * (Math.PI * 2.0 / ringSteps);
            double a1 = (reduced ? 0.0 : -t * 0.09) + (i + 1) * (Math.PI * 2.0 / ringSteps);
            Vec3 q0 = new Vec3(Math.cos(a0) * ringR, cy + Math.sin(a0) * ringR, cz);
            Vec3 q1 = new Vec3(Math.cos(a1) * ringR, cy + Math.sin(a1) * ringR, cz);
            addDoubleStrip(quads, q0, q1, new Vec3(0, 0, 0.042), ringCol, ringAlpha);
        }

        // 3. Protective sword-mantle dual jade rings clearing arms & pauldrons when W 归剑化甲 / shield is active.
        if (shielded || f.guardWeight() > 0.05f || g.guardOrbit() > 0.05f) {
            float gw = Math.max(Math.max(f.guardWeight(), g.guardOrbit()), shielded ? 0.80f : 0f);
            double mr = 0.72;
            int steps = reduced ? 6 : 10;
            for (int tier = 0; tier < 2; tier++) {
                double yPos = tier == 0 ? 0.24 : 0.42;
                double spin = (reduced ? 0 : t * (tier == 0 ? 0.14 : -0.10));
                int col = tier == 0 ? 0x7CE6F2 : 0xDDFBFF;
                for (int i = 0; i < steps; i++) {
                    double a0 = spin + i * (Math.PI * 2.0 / steps);
                    double a1 = spin + (i + 1) * (Math.PI * 2.0 / steps);
                    addDoubleStrip(quads,
                            new Vec3(Math.cos(a0) * mr, yPos, Math.sin(a0) * mr),
                            new Vec3(Math.cos(a1) * mr, yPos, Math.sin(a1) * mr),
                            new Vec3(0, (tier == 0 ? 0.048 : 0.028) * gw, 0), col, (tier == 0 ? 0.86f : 0.68f) * gw);
                }
            }
        }
        return quads;
    }

    // =========================================================================
    // 4. HANZE (霜部·寒泽) — Silver Hair, High Glacial Collar, 4-6 Orbiting Crystals
    // =========================================================================
    private static void renderHanze(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f,
            float partial, boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.SHUANGBING.get(), "hanze_garb_", stack, out, light);
        var directive = com.myriad.client.firstperson.hand.FrostStaffPoseTracker.garbFor(p, partial);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        boolean wallActive;
        boolean bastionActive;
        boolean uaActive;
        boolean shielded;
        if (local) {
            var pd = ClientDataHolder.get();
            wallActive = ClientDataHolder.buffTicks(IceBarriers.BUFF_WALL) > 0 || directive.barrierWeight() > 0.25f;
            bastionActive = ClientDataHolder.buffTicks(IceBarriers.BUFF_BASTION) > 0;
            uaActive = ClientDataHolder.buffTicks("g2_hanze_ua_recast") > 0 || f.ultWeight() > 0.05f || directive.ultWeight() > 0.25f;
            shielded = (pd != null && pd.shield() > 0.5f) || f.guardWeight() > 0.05f || directive.barrierWeight() > 0.25f;
        } else {
            var sample = EnemyHealthBars.visible(p);
            wallActive = directive.barrierWeight() > 0.25f;
            bastionActive = false;
            uaActive = f.ultWeight() > 0.05f || directive.ultWeight() > 0.25f;
            shielded = (sample != null && sample.shield() > 0.5f) || f.guardWeight() > 0.05f || directive.barrierWeight() > 0.25f;
        }

        float motion = reduced ? 0f : 1f;
        float t = reduced ? 0f : f.clock();
        float runFactor = Math.max(f.speed(), directive.sprintWeight());

        if (!hasHelmet) {
            float hairPitch = 0.06f + motion * (0.28f * runFactor + 0.14f * f.land() + 0.12f * f.stop()
                    + 0.03f * (float) Math.sin(t * 0.18f));
            float hairRoll = motion * (f.ribbonLag() * 0.24f);
            kit.part(model.head, "hair", 0f, -5.5f, 3.5f, hairPitch, 0f, hairRoll, 1f, 1f);
        }

        // Iconic tall glacial-navy collar & crystalline clasp on torso.
        kit.part(model.body, "collar", 0f, 0.5f, 0f, 0f, 0f, 0f, 1f, 1f);

        // Multi-instance dynamic floating glacial crystal shards (4 default, 6 on R-A / R-B / inspect bloom).
        int crystalCount = (uaActive || bastionActive || directive.inspectWeight() > 0.35f) ? 6 : 4;
        float guardOrbit = Math.max(Math.max(f.guardWeight(), directive.barrierWeight()), shielded ? 0.78f : 0f);
        float implode = Math.max(f.chargeWeight(), directive.chargeWeight());
        float explode = Math.max(f.burstWeight(), directive.burstWeight());
        float lanceAim = Math.max(f.dashWeight(), directive.lanceWeight());
        float inspOrbit = directive.inspectWeight();

        float crystalSpinRate = reduced ? 0f : (0.06f + 0.20f * implode + 0.09f * (uaActive ? 1f : 0f) + 0.10f * inspOrbit);
        float crystalSpinBase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 0, partial, crystalSpinRate);
        float crystalOrbitRate = reduced ? 0f : (uaActive ? 0.12f : (inspOrbit > 0.25f ? 0.10f : 0.085f));
        float crystalOrbitBase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 1, partial, crystalOrbitRate);

        for (int i = 0; i < crystalCount; i++) {
            float phase = i * 1.45f;
            float bob = reduced ? 0f : 0.65f * (float) Math.sin(t * 0.14f + phase);
            float selfSpin = reduced ? i * 0.6f : crystalSpinBase + phase;

            float px, py, pz, pitch, yaw, roll;
            if (guardOrbit > 0.35f || uaActive || inspOrbit > 0.25f) {
                // Shielded / R-A 千里冰封 / R-B 玄冬壁垒 / 检视环舞: wide hexagonal orbital frost crystal ring.
                double ang = (reduced ? 0.0 : crystalOrbitBase) + i * (Math.PI * 2.0 / crystalCount);
                float orbitR = (uaActive ? 12.0f : (inspOrbit > 0.25f ? 9.8f : 10.6f)) + 1.6f * explode - 2.8f * implode;
                orbitR = Math.max(orbitR, 11f + 1.75f * f.speed() + 1.8f * lanceAim);
                px = (float) (Math.cos(ang) * orbitR);
                pz = (float) (Math.sin(ang) * orbitR);
                py = 2.6f + bob + (i % 2 == 0 ? -1.1f : 1.1f) - 1.2f * inspOrbit;
                pitch = 0.14f * (float) Math.sin(ang) - 0.80f * lanceAim;
                yaw = selfSpin;
                roll = 0.12f * (float) Math.cos(ang);
            } else {
                // Default asymmetric crystalline wing cluster cleanly framing outside pauldrons & cloak!
                float side = (i % 2 == 0) ? -1f : 1f;
                int tier = i / 2; // 0 = upper outer, 1 = lower outer
                float spread = (tier == 0 ? 9.8f : 7.6f) * (1f - 0.58f * implode + 0.36f * explode);
                px = side * spread + motion * f.ribbonLag() * 1.1f;
                py = (tier == 0 ? -1.8f : 5.2f) + bob - 1.0f * lanceAim;
                pz = (tier == 0 ? 5.6f : 5.8f) + 1.2f * explode - 1.6f * implode - 2.4f * lanceAim;
                // Aim crystal spears forward when casting Q 冰锥术 / E-B 裂冰长棱!
                pitch = -1.32f * lanceAim + motion * 0.22f * runFactor;
                yaw = selfSpin;
                roll = side * ((tier == 0 ? 0.34f : 0.24f) + 0.20f * explode);
            }
            float sc = (i % 2 == 0 ? 0.88f : 0.74f) + 0.14f * explode + (uaActive ? 0.08f : 0f);
            if (guardOrbit <= 0.35f && !uaActive && inspOrbit <= 0.25f) pz = rearDepth(px, pz, 1f + 3.6f * Math.abs((float) Math.sin(pitch)), f);
            kit.part(model.body, "crystal", px, py, pz, pitch, yaw, roll, sc, sc);
        }

        float cloakPitch = 0.08f + motion * (0.50f * runFactor + 0.22f * f.stop()
                + 0.16f * f.land() - 0.14f * f.vertical() + 0.04f * (float) Math.sin(t * 0.16f));
        float cloakRoll = motion * (f.capeLag() * 0.26f);
        kit.part(model.body, "cloak", 0f, 2.0f, 2.5f, hemPitch(model, 2.0f, cloakPitch), 0f, cloakRoll, 1f, 1f);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        if (distance <= 26.0) {
            var quads = hanzeDynamicQuads(f, wallActive, bastionActive, uaActive, shielded, reduced);
            submitBoneQuads(model.body, quads, stack, out);
        }
    }

    /** Pure-math polar aurora frost ribbons & crystalline refraction links for Hanze. */
    public static List<Quad> hanzeDynamicQuads(
            HeroGarbMotion.Frame f, boolean wallActive, boolean bastionActive,
            boolean uaActive, boolean shielded, boolean reduced) {
        var quads = new ArrayList<Quad>(44);
        float t = reduced ? 0f : f.clock();
        float vigor = Math.max(f.speed(), Math.max(f.burstWeight(), uaActive ? 0.65f : 0f));

        // 1. Twin Polar Aurora Frost Ribbons in a graceful S-drape behind the high collar.
        int segs = reduced ? 3 : 6;
        for (int side : new int[]{-1, 1}) {
            Vec3 node = new Vec3(side * 0.26, 0.04, 0.22);
            double totalLen = 0.80;
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double wave = reduced ? 0.0 : (0.14 + 0.28 * vigor) * Math.sin(t * 0.20 - i * 0.62 + side * 1.5);
                Vec3 dir = new Vec3(
                        side * (0.38 - 0.48 * u) + f.ribbonLag() * 0.55 + wave * 0.38,
                        0.76 - 0.40 * vigor - 0.16 * f.land(),
                        0.26 + 0.68 * vigor + 0.22 * f.stop()
                ).normalize();
                Vec3 next = node.add(dir.scale(totalLen / segs));
                Vec3 across = new Vec3(0.045 - 0.015 * u, 0.011 * side, 0.008);
                int col = u < 0.35 ? 0x6CC9F7 : (u < 0.72 ? (uaActive ? 0x9AA8FF : 0xB5EEFF) : 0xEEFBFF);
                addDoubleStrip(quads, node, next, across, col, (float) (0.88 - 0.16 * u));
                node = next;
            }
        }

        // 2. Wide crystalline frost barrier / aurora refraction hex ring clearing arms & pauldrons.
        if (shielded || wallActive || bastionActive || uaActive || f.chargeWeight() > 0.05f || f.burstWeight() > 0.05f) {
            float power = Math.clamp(
                    (uaActive ? 0.94f : 0f) + (shielded ? 0.80f : 0f)
                            + (wallActive || bastionActive ? 0.55f : 0f)
                            + Math.max(f.chargeWeight(), f.burstWeight()),
                    0.50f, 1.0f);
            double ringR = (uaActive ? 0.74 : 0.66) * (1.0 - 0.32 * f.chargeWeight() + 0.18 * f.burstWeight());
            int sides = 6; // Hexagonal snowflake geometry!
            for (int i = 0; i < sides; i++) {
                double a0 = (reduced ? 0.0 : t * (uaActive ? 0.10 : 0.07)) + i * (Math.PI * 2.0 / sides);
                double a1 = (reduced ? 0.0 : t * (uaActive ? 0.10 : 0.07)) + (i + 1) * (Math.PI * 2.0 / sides);
                Vec3 q0 = new Vec3(Math.cos(a0) * ringR, 0.24, Math.sin(a0) * ringR);
                Vec3 q1 = new Vec3(Math.cos(a1) * ringR, 0.24, Math.sin(a1) * ringR);
                int col = i % 2 == 0 ? 0xB5EEFF : (uaActive ? 0x9AA8FF : 0xEEFBFF);
                addDoubleStrip(quads, q0, q1, new Vec3(0, 0.042 * power, 0), col, 0.86f * power);
            }
        }

        // 3. Glacial core diamond glint behind collar on Absolute Zero charge or Shatter burst.
        if (f.chargeWeight() > 0.05f || f.burstWeight() > 0.05f) {
            float w = Math.max(f.chargeWeight(), f.burstWeight());
            addDiamond(quads, new Vec3(0, 0.18, 0.30), 0.09 + 0.09 * w, 0xEEFBFF, 0.94f * w);
            addDiamond(quads, new Vec3(0, 0.18, 0.29), 0.16 + 0.10 * w, 0x6CC9F7, 0.65f * w);
        }
        return quads;
    }

    // =========================================================================
    // 5. YUNSHENG (灵契·云笙) — Indigo Ceramic Bun, Orbiting Origami Cranes, Covenant Ribbons
    // =========================================================================
    private static void renderYunsheng(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f, float partial,
            boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.YUNSHENG_BELL.get(), "yunsheng_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        var garb = com.myriad.client.firstperson.hand.SpiritBellPoseTracker.garbFor(p, partial);

        boolean linked;
        boolean beaconActive;
        boolean tempBell;
        boolean ultActive;
        boolean shielded;
        if (local) {
            int covState = ClientDataHolder.syncedCounter(CovenantLink.BUFF_STATE);
            linked = covState == CovenantLink.STATE_LINKED || covState == CovenantLink.STATE_BELL_READY;
            beaconActive = ClientDataHolder.buffTicks(CovenantLink.BUFF_BEACON) > 0;
            tempBell = ClientDataHolder.buffTicks(CovenantLink.BUFF_TEMP) > 0;
            ultActive = ClientDataHolder.buffTicks(CovenantLink.BUFF_UB_RECAST) > 0 || f.ultWeight() > 0.05f;
            var pd = ClientDataHolder.get();
            shielded = (pd != null && pd.shield() > 0.5f) || f.guardWeight() > 0.15f;
        } else {
            linked = f.guardWeight() > 0.08f || f.burstWeight() > 0.10f;
            beaconActive = f.guardWeight() > 0.30f;
            tempBell = f.chargeWeight() > 0.08f;
            ultActive = f.ultWeight() > 0.05f;
            shielded = f.guardWeight() > 0.20f;
        }

        float t = reduced ? 0f : f.clock();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.14);

        if (!hasHelmet) {
            float hairPitch = 0.04f + 0.10f * f.runBlend() - 0.06f * f.land() + 0.02f * breath;
            float hairRoll = -f.ribbonLag() * 0.14f;
            kit.part(model.head, "hair", 0f, -7.75f, 0.75f, hairPitch, 0f, hairRoll, 1f, 1f);
        }

        kit.part(model.body, "collar", 0f, 1.0f, 0f, 0.02f * breath, 0f, 0f, 1f, 1f);

        // Orbiting 3D origami paper cranes (2 idle flanking upper back -> 3 linked/casting -> 4 ultimate fan), linked to bell pose.
        int craneCount = (ultActive || garb.haloScale() > 0.72f) ? 4
                : (linked || beaconActive || tempBell || f.burstWeight() > 0.15f || garb.craneSpread() > 0.25f ? 3 : 2);
        float orbitSpeed = reduced ? 0f : (ultActive ? 0.115f : linked ? 0.085f : 0.060f)
                + 0.03f * f.speed() + 0.065f * garb.chimeEnergy();
        float cranePhase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 0, partial, orbitSpeed);
        float orbitR = (ultActive ? 12.6f : linked ? 11.4f : 10.6f) + 1.0f * f.burstWeight()
                + 2.2f * garb.craneSpread() - 1.4f * garb.inspectBlend();
        for (int i = 0; i < craneCount; i++) {
            // Distribute evenly across a wide rear-flanking arc so every crane remains visible from both rear and front views.
            float slotU = craneCount == 1 ? 0.5f : (float) i / (craneCount - 1);
            float baseAng = -0.35f + slotU * ((float) Math.PI + 0.70f);
            float sway = reduced ? 0f : (float) Math.sin(cranePhase + i * 1.9f) * (0.24f + 0.14f * garb.chimeEnergy());
            float ang = baseAng + sway;
            float cx = (float) Math.cos(ang) * orbitR;
            float cz = 4.6f + Math.abs((float) Math.sin(ang)) * (3.8f + 1.2f * garb.craneSpread()) - 1.8f * garb.inspectBlend();
            float cy = (ultActive ? -0.8f : 0.4f) - (i % 2 == 0 ? 0.8f : -0.6f)
                    + (float) Math.sin(t * 0.18 + i * 2.05) * (reduced ? 0.25f : 1.15f)
                    - 1.0f * f.ultWeight() - 1.35f * garb.haloScale();
            // Crane local nose points -Z; orient gently gliding around the player.
            float yaw = (cx >= 0 ? -0.55f : 0.55f) + sway * 1.4f;
            float pitch = (float) Math.cos(t * 0.18 + i * 2.05) * (reduced ? 0.05f : 0.22f)
                    - 0.18f * f.dashWeight() - 0.24f * garb.craneSpread();
            float roll = (cx >= 0 ? 0.24f : -0.24f) + 0.12f * (float) Math.sin(t * 0.22 + i * 1.4) + f.turn() * 0.18f;
            float scale = (ultActive ? 0.92f : 0.80f) + 0.10f * garb.haloScale();
            cz = rearDepth(cx, cz, 2.3f, f);
            kit.part(model.body, "crane", cx, cy, cz, pitch, yaw, roll, scale, scale);
        }

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        float move = Math.clamp(Math.max(Math.max(f.runBlend(), f.dashWeight()), f.speed() * 1.1f), 0f, 1f);
        float sashPitch = 0.06f + 0.28f * move + 0.05f * f.stop()
                + 0.08f * garb.sashFlare() * (1f - 0.5f * move)
                + 0.03f * (float) Math.sin(t * 0.18);
        float sashRoll = -f.capeLag() * 0.24f;
        kit.part(model.body, "belt", 0f, 10.5f, 2.5f, 0f, 0f, 0f, 1f, 1f);
        kit.part(model.body, "sash", 0f, 10.5f, 2.5f, hemPitch(model, 10.5f, sashPitch), 0f, sashRoll, 1f, 1f);

        if (distance <= 28.0) {
            submitBoneQuads(model.body,
                    yunshengDynamicQuads(f, linked, beaconActive, tempBell, ultActive, shielded, reduced, garb),
                    stack, out);
        }
    }

    public static List<Quad> yunshengDynamicQuads(
            HeroGarbMotion.Frame f, boolean linked, boolean beaconActive, boolean tempBell,
            boolean ultActive, boolean shielded, boolean reduced) {
        return yunshengDynamicQuads(f, linked, beaconActive, tempBell, ultActive, shielded, reduced,
                com.myriad.client.firstperson.hand.SpiritBellPoseTracker.GarbDirective.NEUTRAL);
    }

    public static List<Quad> yunshengDynamicQuads(
            HeroGarbMotion.Frame f, boolean linked, boolean beaconActive, boolean tempBell,
            boolean ultActive, boolean shielded, boolean reduced,
            com.myriad.client.firstperson.hand.SpiritBellPoseTracker.GarbDirective garb) {
        var quads = new ArrayList<Quad>(48);
        float t = reduced ? 0f : f.clock();
        float gFlare = garb == null ? 0f : garb.sashFlare();
        float gHalo = garb == null ? 0f : garb.haloScale();
        float gChime = garb == null ? 0f : garb.chimeEnergy();
        float vigor = Math.max(f.speed(), Math.max(f.dashWeight(), Math.max(f.burstWeight(),
                Math.max(ultActive ? 0.65f : 0f, Math.max(gFlare, gChime * 0.7f)))));

        // 1. Twin airy cloud-blue & ivory spirit silk ribbons in soft S-drape behind collar with Z-depth wave.
        int segs = reduced ? 3 : 6;
        for (int side : new int[]{-1, 1}) {
            Vec3 node = new Vec3(side * 0.18, 0.06, 0.26);
            double totalLen = 0.80;
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double wave = reduced ? 0.0 : (0.14 + 0.30 * vigor) * Math.sin(t * 0.19 - i * 0.58 + side * 1.35);
                double zWave = 0.12 * Math.sin(u * Math.PI * 1.5);
                Vec3 dir = new Vec3(
                        side * (0.34 - 0.46 * u) + f.ribbonLag() * 0.52 + wave * 0.36,
                        0.76 - 0.36 * vigor - 0.14 * f.land(),
                        0.32 + zWave + 0.62 * vigor + 0.22 * f.stop()
                ).normalize();
                Vec3 next = node.add(dir.scale(totalLen / segs));
                Vec3 across = new Vec3(0.044 - 0.014 * u, 0.011 * side, 0.008);
                int col = u < 0.38 ? 0xE7F4FF : (u < 0.74 ? (ultActive ? 0xF5D98E : 0x8ED4F5) : 0x8CEFD9);
                addDoubleStrip(quads, node, next, across, col, (float) (0.86 - 0.18 * u));
                node = next;
            }
        }

        // 2. Crisp celadon-gold covenant halo behind upper back clearly readable from third-person rear.
        if (linked || beaconActive || tempBell || ultActive || shielded || f.burstWeight() > 0.08f || gHalo > 0.12f) {
            float power = Math.clamp(
                    (ultActive ? 0.96f : 0f) + (linked ? 0.62f : 0f)
                            + (beaconActive || tempBell ? 0.45f : 0f) + f.burstWeight() * 0.55f + gHalo * 0.65f,
                    0.50f, 1.0f);
            double r = (ultActive ? 0.48 : 0.36) + 0.09 * gHalo;
            int ringSegs = reduced ? 10 : 18;
            for (int i = 0; i < ringSegs; i++) {
                double a0 = (reduced ? 0.0 : t * 0.06) + i * (Math.PI * 2.0 / ringSegs);
                double a1 = (reduced ? 0.0 : t * 0.06) + (i + 1) * (Math.PI * 2.0 / ringSegs);
                Vec3 p0 = new Vec3(Math.cos(a0) * r, 0.02 + Math.sin(a0) * r, 0.38);
                Vec3 p1 = new Vec3(Math.cos(a1) * r, 0.02 + Math.sin(a1) * r, 0.38);
                int col = (i % 3 == 0 && (ultActive || beaconActive)) ? 0xFBE1A7 : 0x8CEFD9;
                addDoubleStrip(quads, p0, p1, new Vec3(0, 0.042 * power, 0.008), col, 0.88f * power);
            }
        }

        // 3. Covenant domain / shelter starlight diamonds framing the outer covenant halo cleanly.
        if (ultActive || f.ultWeight() > 0.05f) {
            float uw = Math.max(f.ultWeight(), ultActive ? 0.88f : 0f);
            int nodes = reduced ? 4 : 8;
            double orbitR = 0.62;
            for (int i = 0; i < nodes; i++) {
                double a = (reduced ? 0.0 : -t * 0.08) + i * (Math.PI * 2.0 / nodes);
                Vec3 pt = new Vec3(Math.cos(a) * orbitR, 0.02 + Math.sin(a) * orbitR, 0.42);
                addDiamond(quads, pt, 0.085, i % 2 == 0 ? 0xFBE1A7 : 0xA8E8FF, 0.94f * uw);
            }
        }
        return quads;
    }

    // =========================================================================
    // Qinuo — Sky Armor & Tactical Exoskeleton
    // =========================================================================
    /** 18 ticks. Feet brace, chest and arms clamp in, visor drops, engines fan out, arm cannons & blades mount. */
    private static void renderQinuo(GarbKit kit, GarbKit weaponKit, PlayerModel model, AbstractClientPlayer actor,
                                    HeroGarbMotion.Frame f, float partial, boolean reduced, double distance,
                                    float lock, PoseStack stack, SubmitNodeCollector out) {
        double now = actor.tickCount + partial;
        float motion = reduced ? 0f : 1f;
        float idle = motion * (float) Math.sin(now * .12) * .07f;
        float travel = reduced ? 0f : 1f;
        float legs = phase(lock, 0, .35f);
        float hull = phase(lock, .13f, .55f);
        float fists = phase(lock, .22f, .62f);
        float racks = phase(lock, .34f, .74f);
        float visor = phase(lock, .53f, .88f);
        float wings = phase(lock, .57f, 1);
        float barrels = phase(lock, .54f, .92f);
        float recoil = travel * (float) Math.sin(Math.PI * phase(lock, .74f, 1));

        var track = com.myriad.client.firstperson.ranged.OrbitPoseTracker.peek(actor);
        float dashPulse = 0f, qCharge = 0f, rCharge = 0f, w1 = 0f, w2 = 0f, leftShot = 0f, rightShot = 0f;
        if (track != null) {
            double da = track.dashAge(now);
            if (Double.isFinite(da) && da < 9.0) dashPulse = (float) com.myriad.client.firstperson.ranged.OrbitRifleKinematics.pulse(da, 0.8, 2.8);
            qCharge = (float) track.qChargeProgress(now);
            rCharge = (float) track.rChargeProgress(now);
            w1 = (float) track.wFirstProgress(now);
            w2 = (float) track.wSecondProgress(now);
            double ls = track.leftArmorShotAge(now);
            double rs = track.rightArmorShotAge(now);
            if (Double.isFinite(ls) && ls < 6.0) leftShot = (float) com.myriad.client.firstperson.ranged.OrbitRifleKinematics.pulse(ls, 0.3, 1.3);
            if (Double.isFinite(rs) && rs < 6.0) rightShot = (float) com.myriad.client.firstperson.ranged.OrbitRifleKinematics.pulse(rs, 0.3, 1.3);
        }
        float hoverAir = (!actor.onGround() && lock > 0.5f) ? 1f : 0f;
        float speedSweep = f.speed() * (1f - lock * 0.5f);
        float powerFlare = Math.max(rCharge, Math.max(dashPulse, hoverAir * 0.7f));

        if (hull < 1) kit.part(model.body, "jacket", 0, 6, 0, 0, 0, 0, 1, 1);
        kit.part(model.body, "spine", 0, 6, 3 + lock, 0, 0, 0, 1, 1);
        if (fists < 1) kit.part(model.leftArm, "terminal", 1, 8, 0, 0, 0, 0, 1, 1);
        if (visor < 1) {
            kit.part(model.head, "hair", 0, -4, 0, 0, 0, 0, 1, 1);
            kit.part(model.head, "visor", 2, -4, -4.65f, idle + motion * f.turn() * .06f, 0, 0, 1, 1);
        }
        if (hull > 0) {
            float gap = travel * (1 - hull);
            kit.part(model.body, "chest", 0, 6 - 5 * gap, -11 * gap, -.45f * gap, 0, 0, hull, hull);
        }

        for (int s : new int[]{-1, 1}) {
            var leg = s > 0 ? model.leftLeg : model.rightLeg;
            var arm = s > 0 ? model.leftArm : model.rightArm;
            if (legs < 1) {
                kit.part(leg, "trouser", s * .16f, 4, 0, 0, 0, 0, 1, 1);
                kit.part(leg, "boot", s * .16f, 9.9f, 0, 0, 0, 0, 1, 1);
            }
            if (legs > 0) {
                float gap = travel * (1 - legs);
                kit.part(leg, "greave", s * (.94f + 8 * gap), 6 + 3 * gap, 4 * gap, 0, 0, -s * .7f * gap, legs, legs);
            }
            if (fists < 1) kit.part(arm, "sleeve", s, 2.3f, 0, 0, 0, 0, 1, 1);
            if (fists > 0) {
                float gap = travel * (1 - fists);
                kit.part(arm, "arm", s * (1.36f + 10 * gap), 6.65f + 4 * gap, -5 * gap, -.58f * gap, s * gap, 0, fists, fists);
            }
            // Forearm-mounted heavy cannons matching first-person Sky Armor (left: suppress, right: rail)
            if (barrels > 0.02f) {
                float armRecoil = (s > 0 ? leftShot : rightShot) * 2.4f * motion;
                float bScale = 0.56f * barrels;
                weaponKit.part(arm, s > 0 ? "orbit_suppress" : "orbit_rail",
                        s * 4.35f, 6.2f + 2.8f * barrels - armRecoil, -0.6f,
                        -1.5708f, 3.1416f, 0f, bScale, bScale);
            }
            // Third-person dual plasma blades during Sky Armor W two-stage combo!
            if (lock > 0.5f && (w1 > 0f || w2 > 0f)) {
                float bladeExt = 0f;
                if (w2 > 0f) {
                    bladeExt = (float) (com.myriad.client.firstperson.ranged.OrbitRifleKinematics.smooth(w2 / 0.16)
                            * (1.0 - com.myriad.client.firstperson.ranged.OrbitRifleKinematics.smooth((w2 - 0.72) / 0.28)));
                } else if (w1 > 0f) {
                    float raw = (float) (com.myriad.client.firstperson.ranged.OrbitRifleKinematics.smooth(w1 / 0.16)
                            * (1.0 - com.myriad.client.firstperson.ranged.OrbitRifleKinematics.smooth((w1 - 0.76) / 0.24)));
                    bladeExt = s < 0 ? raw : raw * 0.75f;
                }
                if (bladeExt > 0.03f) {
                    kit.part(arm, "blade", s * 1.4f, 11.2f + 4.8f * bladeExt, -1.0f,
                            -1.5708f, 3.1416f, 0f, 1.15f * bladeExt, 1.55f * bladeExt);
                }
            }
            if (racks > 0) {
                float gap = travel * (1 - racks);
                float podFlare = (rCharge * 1.6f + qCharge * 0.7f) * motion;
                float podVib = reduced ? 0f : (float) Math.sin(now * 2.6 + s) * 0.25f * Math.max(rCharge, qCharge);
                kit.part(model.body, "pod", s * (9.1f + 10 * gap + podFlare), .3f - 10 * gap + recoil * .8f + podVib, 7 * gap,
                        -gap * .72f - rCharge * .18f, s * (.17f + podFlare * .05f), s * (gap * .9f + .12f + podFlare * .12f), racks, racks);
            }
            // Dynamic exo-wings: breathe in idle, sweep back while running, flare wide on dash / Sky Armor!
            float wingPitch = .22f + idle + motion * (0.28f * speedSweep + 0.16f * dashPulse - 0.12f * hoverAir);
            float wingRoll = s * (.28f + idle + lock * 1.75f + motion * (-0.18f * speedSweep + 0.42f * dashPulse + 0.22f * f.ribbonLag() * s));
            kit.part(model.body, "wing", s * (3.65f + 3 * lock + 0.9f * dashPulse), 3, 4 + 2 * lock + 1.2f * speedSweep,
                    wingPitch, motion * (-0.12f * s * speedSweep), wingRoll, 1, 1 + lock * .38f + 0.12f * dashPulse);
            if (hull > 0) {
                float boostPitch = -.32f - motion * (0.24f * powerFlare + 0.15f * f.speed());
                float roll = s * (.12f + wings * .68f + recoil * .15f + idle * .45f + motion * (0.24f * powerFlare));
                kit.part(model.body, "booster", s * (4 + 6.8f * wings + 1.2f * rCharge), 5 - 8 * wings, 6.7f + 2 * (1 - wings),
                        boostPitch, 0, roll, hull, hull);
            }
        }
        if (visor > 0) {
            float gap = travel * (1 - visor);
            kit.part(model.head, "mask", 0, -4 - 10 * gap, -3 * gap, -gap * .53f, 0, 0, visor, visor);
        }

        if (distance <= 28.0) {
            var quads = qinuoDynamicQuads(f, lock, dashPulse, powerFlare, reduced);
            if (!quads.isEmpty()) submitBoneQuads(model.body, quads, stack, out);
        }
    }

    public static List<Quad> qinuoDynamicQuads(HeroGarbMotion.Frame f, float lock, float dashPulse,
                                               float powerFlare, boolean reduced) {
        var quads = new ArrayList<Quad>(12);
        float t = reduced ? 0f : f.clock();
        float thrust = Math.clamp(0.18f + 0.55f * f.speed() + 0.85f * dashPulse + 0.70f * powerFlare, 0f, 1.5f);
        if (lock > 0.45f) {
            // Sky Armor twin thruster plumes aligned to the dorsal booster nozzles
            float plumeLen = (reduced ? 0.18f : (0.28f + 0.30f * thrust + 0.05f * (float) Math.sin(t * 1.4f))) * lock;
            float width = 0.048f + 0.022f * powerFlare;
            int outerCol = powerFlare > 0.35f ? 0xFFB84D : 0x4ED8FF;
            for (int s : new int[]{-1, 1}) {
                Vec3 root = new Vec3(s * 0.43, 0.06, 0.46);
                Vec3 tip = root.add(-s * (0.14 + 0.05 * powerFlare), 0.24 + plumeLen * 0.72, 0.16 + plumeLen * 0.55);
                addDoubleStrip(quads, root, tip, new Vec3(width, 0, 0), outerCol, 0.58f * lock);
                addDoubleStrip(quads, root, root.lerp(tip, 0.52), new Vec3(width * 0.46, 0, 0), 0xE8FBFF, 0.80f * lock);
            }
        } else if (f.speed() > 0.25f || dashPulse > 0.05f) {
            // Subtle exo-wing contrail ribbons during tactical sprint or Pulse Boost
            float len = reduced ? 0.18f : (0.22f + 0.38f * f.speed() + 0.48f * dashPulse);
            float alpha = Math.clamp((0.28f * f.speed() + 0.65f * dashPulse) * (1f - lock * 2f), 0f, 0.78f);
            if (alpha > 0.04f) {
                int col = dashPulse > 0.15f ? 0xFFB84D : 0x5CE1FF;
                for (int s : new int[]{-1, 1}) {
                    Vec3 root = new Vec3(s * (0.28 + 0.08 * dashPulse), 0.22, 0.30);
                    Vec3 tip = root.add(s * (0.10 + 0.06 * dashPulse) + f.ribbonLag() * 0.08, 0.12, 0.20 + len);
                    addDoubleStrip(quads, root, tip, new Vec3(0.026, 0, 0), col, alpha);
                }
            }
        }
        return quads;
    }

    private static void renderYinzhe(PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f,
                                     float partial, boolean local, boolean reduced, double distance,
                                     PoseStack stack, SubmitNodeCollector out, int light) {
        int stage = com.myriad.client.firstperson.QianyaView.stage(p, false);
        if (local) {
            int power = ClientDataHolder.syncedCounter("yz_power");
            int formTicks = ClientDataHolder.buffTicks("yz_form");
            if (formTicks > 0) stage = Math.max(stage, 3);
            else if (power >= 60) stage = Math.max(stage, 2);
            else if (power >= 30) stage = Math.max(stage, 1);
        }
        boolean form = stage >= 3;
        boolean hive = stage >= 4;
        var kit = new GarbKit(p, ModItems.QIANYA.get(), "yinzhe_garb_", stack, out, light);
        float time = reduced ? 0f : (p.tickCount + partial);
        float motion = reduced ? 0f : 1f;
        float drift = motion * (float) Math.sin(time * .09f) * .09f;
        float hairSway = motion * (0.14f + 0.42f * f.speed() + 0.24f * f.dashWeight() + drift);

        kit.part(model.body, "robe", 0f, 6f, 0f, 0f, 0f, 0f, 1.03f, 1.05f);
        if (p.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) {
            kit.part(model.head, "crown", 0f, -4f, 0f, 0f, 0f, 0f, 1.01f, 1.01f);
            kit.part(model.head, "hair", 0f, .2f, 4.7f, hairSway, 0f, motion * f.ribbonLag() * .32f, 1.02f, 1.06f);
            if (form) kit.part(model.head, "mask", 0f, -4f, 0f, 0f, 0f, 0f, 1.02f, 1.02f);
        }
        kit.part(model.leftLeg, "skirt", .10f, 4.1f, 0f, 0.04f * f.speed(), 0f, -drift * .45f, 1.01f, 1.02f);
        kit.part(model.rightLeg, "skirt", -.10f, 4.1f, 0f, 0.04f * f.speed(), 0f, drift * .45f, 1.01f, 1.02f);
        kit.part(model.leftArm, "sleeve", 1f, 1.65f, 0f, 0f, 0f, 0f, 1f, 1f);
        kit.part(model.rightArm, "sleeve", -1f, 1.65f, 0f, 0f, 0f, 0f, 1f, 1f);

        // Dorsal Mother-Gu nest emblem escalating into the towering hovering Royal Gu King above crown during R-II Hive.
        var qTrack = com.myriad.client.firstperson.QianyaPoseTracker.track(p);
        float actionPulse = qTrack != null ? qTrack.actionIntensity(time) : 0f;
        float legDir = qTrack != null ? qTrack.legDirective(time) : 0f;
        float sprintW = qTrack != null ? (float) qTrack.sprintWeight : (p.isSprinting() ? 1f : 0f);
        if (hive) {
            float hover = motion * ((float) Math.sin(time * .14f) * .85f - actionPulse * 1.1f);
            kit.part(model.body, "king", 0f, -14.2f + hover, 3.8f - actionPulse * 0.8f,
                    .12f + actionPulse * 0.14f, 0f, drift * .5f, 1.32f + actionPulse * 0.12f, 1.32f + actionPulse * 0.12f);
        } else {
            kit.part(model.body, "mother", 0f, 3.4f + drift * 3f - actionPulse * 0.7f, 4.35f,
                    .06f + actionPulse * 0.10f, 0f, drift * .45f,
                    (form ? 1.06f : .90f) + actionPulse * 0.08f, (form ? 1.06f : .90f) + actionPulse * 0.08f);
        }

        // Orbiting active gu beetles positioned cleanly outside & behind shoulders/arms so they never
        // clip the head, sleeves, swinging limbs, or spider legs during movement, sprint, or casts.
        float orbitSpeed = reduced ? 0f : ((hive ? .16f : form ? .12f : .08f) + actionPulse * 0.08f);
        float bugPhaseBase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 0, partial, orbitSpeed);
        float orbitRad = (hive ? 13.4f : form ? 12.6f : 11.8f) + actionPulse * 1.4f;
        for (int side : new int[]{-1, 1}) {
            float phase = side * bugPhaseBase + (side > 0 ? 0f : (float) Math.PI);
            float bx = side * orbitRad + (float) Math.sin(phase) * 1.5f;
            float by = -3.8f + (float) Math.cos(phase * 1.35f) * 1.6f + drift * 6f - actionPulse * 1.1f;
            float bz = 4.6f + (float) Math.cos(phase) * 1.6f + actionPulse * 1.4f + sprintW * 2.2f;
            float bScale = (hive ? 0.90f : form ? 0.84f : 0.80f) + actionPulse * 0.08f;
            kit.part(model.body, "child", bx, by, bz, .20f + actionPulse * 0.16f, side * -0.25f, side * .28f + drift, bScale, bScale);
        }

        // Four mirror-symmetrical arching chitin spider back-legs reacting dynamically to sprint, attacks, and Molt guard.
        if (stage >= 2) {
            float reach = (hive ? 1.15f : form ? 1.02f : 0.66f) * (1.0f + actionPulse * 0.08f);
            float legPitchBase = -0.14f - sprintW * 0.32f + Math.max(0f, legDir) * 0.30f + Math.min(0f, legDir) * 0.42f;
            for (int side : new int[]{-1, 1}) {
                for (int row = 0; row < 2; row++) {
                    float legWave = motion * (float) Math.sin(time * (hive ? .16f : .11f) + row * 1.4f) * (.09f + actionPulse * 0.06f);
                    float flare = Math.max(0f, legDir) * 0.24f - Math.min(0f, legDir) * 0.34f - sprintW * 0.16f;
                    float roll = side * (0.68f + row * 0.48f + legWave - flare);
                    float x = side * 3.8f;
                    float y = 1.8f + row * 3.2f;
                    float z = 4.5f;
                    kit.part(model.body, "leg", x, y, z, legPitchBase, 0f, roll, reach, reach);
                    float femurLen = 11.4f * reach;
                    float elbowX = x + femurLen * (float) Math.sin(roll);
                    float elbowY = y - femurLen * (float) Math.cos(roll);
                    float elbowZ = z + (1.4f - legPitchBase * 3.0f) * reach;
                    float tipRoll = side * (2.28f + row * 0.14f - legWave * 0.8f - Math.max(0f, legDir) * 0.28f + Math.min(0f, legDir) * 0.36f);
                    kit.part(model.body, "tip", elbowX, elbowY, elbowZ, 0.12f + legDir * 0.28f, 0f, tipRoll, reach, reach);
                }
            }
        }

        if (distance <= 28.0) {
            submitBoneQuads(model.body, yinzheDynamicQuads(f, stage, form, hive, reduced), stack, out);
        }
    }

    public static List<Quad> yinzheDynamicQuads(HeroGarbMotion.Frame f, int stage, boolean form, boolean hive, boolean reduced) {
        var quads = new ArrayList<Quad>(hive ? 36 : form ? 24 : 10);
        float t = reduced ? 0f : f.clock();
        // Idle ambient emerald-gold venom motes & slender chitin-silk filaments behind shoulders.
        int motes = reduced ? 2 : (hive ? 8 : form ? 6 : 3);
        double rad = hive ? 0.62 : form ? 0.48 : 0.36;
        for (int i = 0; i < motes; i++) {
            double a = (Math.PI * 2.0 * i / motes) + t * (hive ? 0.14 : 0.08);
            Vec3 pt = new Vec3(Math.cos(a) * rad, 0.16 + Math.sin(a * 1.5 + i) * 0.14, 0.30 + Math.sin(a) * 0.10);
            int col = (i % 3 == 0) ? 0x36DB91 : (i % 3 == 1 ? 0xBA58F8 : 0xF7D778);
            addDiamond(quads, pt, hive ? 0.056 : form ? 0.048 : 0.036, col, hive ? 0.90f : 0.72f);
        }
        // Flowing silk trail threads behind the mantle (present in idle, amplified on movement/form).
        if (!reduced) {
            for (int side : new int[]{-1, 1}) {
                double sway = Math.sin(t * 0.11 + side) * 0.06 + f.ribbonLag() * 0.08;
                Vec3 a = new Vec3(side * 0.24, 0.10, 0.24);
                Vec3 b = new Vec3(side * (0.30 + (form ? 0.12 : 0.0)) + sway, 0.58 + f.speed() * 0.12, 0.34);
                addDoubleStrip(quads, a, b, new Vec3(0.022, 0, 0), form ? 0xBD56F8 : 0x35C98E, form ? 0.78f : 0.46f);
            }
        }
        // Transformed / Hive dorsal Nanjiang gu-sigil halo & violet energy arcs across back-leg arch.
        if (stage >= 2 || form || hive) {
            int segs = reduced ? 6 : 12;
            double haloR = hive ? 0.56 : form ? 0.44 : 0.34;
            double spin = reduced ? 0.0 : t * (hive ? 0.09 : 0.05);
            Vec3 prev = null;
            for (int i = 0; i <= segs; i++) {
                double a = spin + (Math.PI * 2.0 * i / segs);
                Vec3 cur = new Vec3(Math.cos(a) * haloR, 0.14 + Math.sin(a) * haloR, 0.35);
                if (prev != null) {
                    int col = hive ? (i % 2 == 0 ? 0xFFD972 : 0xCA5CFF) : (i % 2 == 0 ? 0xB84EF5 : 0x3EF0A6);
                    addDoubleStrip(quads, prev, cur, new Vec3(0, 0.018, 0), col, hive ? 0.88f : 0.68f);
                }
                prev = cur;
            }
            if (hive && !reduced) {
                addLightningArc(quads, new Vec3(-0.48, -0.18, 0.32), new Vec3(0.48, -0.18, 0.32),
                        (int) t, 0.06, 0xF9DA82, 0.84f, 6);
            }
        }
        return quads;
    }

    private static void renderJie(PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f,
                                  float partial, boolean local, boolean reduced, double distance,
                                  PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.QUEYUE.get(), "jie_garb_", stack, out, light);
        float time = p.tickCount + partial;
        float motion = reduced ? 0f : 1f;
        float vigor = Math.max(f.speed(), Math.max(f.dashWeight(), Math.max(f.burstWeight(), f.ultWeight())));
        float drift = motion * (float) Math.sin(time * .085) * (.07f + .05f * vigor);
        float sway = motion * (0.14f + 0.48f * f.runBlend() + 0.34f * f.dashWeight()
                + 0.18f * f.stop() + 0.14f * f.land() + drift);
        float tailRoll = motion * (f.ribbonLag() * 0.42f + f.swingPulse() * 0.14f);
        if (p.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) {
            kit.part(model.head, "hair", 0f, -4f, 0f, 0f, 0f, 0f, 1f, 1f);
            kit.part(model.head, "tail", 0f, -5.2f, 5.2f, sway, 0f, tailRoll, 1f, 1.25f);
        }
        kit.part(model.body, "tunic", 0f, 6f, 0f, 0f, 0f, 0f, 1f, 1f);
        kit.part(model.leftArm, "sleeve", 0f, 4f, 0f, 0f, 0f, 0f, 1f, 1f);
        kit.part(model.rightArm, "sleeve", 0f, 4f, 0f, 0f, 0f, 0f, 1f, 1f);
        kit.part(model.rightArm, "straw", -0.4f, 0.8f, 0f, 0.08f * f.speed() + 0.06f * f.dashWeight(), 0f, .08f, 1f, 1f);
        for (int i = 0; i < 3; i++) {
            float earPitch = .16f + drift + motion * (.34f * f.speed() + .22f * f.dashWeight() + .14f * f.swingPulse());
            float earRoll = drift + motion * f.capeLag() * 0.24f;
            kit.part(model.rightArm, "ear", -1.9f + i * .85f, 3.4f + i * .45f, 2.75f,
                    earPitch, 0f, earRoll, 1f, 1f);
        }
        float coatPitch = motion * (0.14f * f.runBlend() + 0.12f * f.dashWeight() + 0.08f * f.stop());
        kit.part(model.leftLeg, "coat", 0f, 5f, 0f, coatPitch, 0f, -drift * .35f - motion * f.capeLag() * .16f, 1f, 1f);
        kit.part(model.rightLeg, "coat", 0f, 5f, 0f, coatPitch, 0f, drift * .35f - motion * f.capeLag() * .16f, 1f, 1f);

        var fx = com.myriad.client.firstperson.JieView.regalia(p, partial);
        boolean barrierOn = (local && ClientDataHolder.buffTicks("jie_barrier_wave") > 0) || f.guardWeight() > 0.12f;
        boolean crescentOn = local && ClientDataHolder.buffTicks("jie_crescent") > 0;
        int chain = com.myriad.client.firstperson.JieView.chainTier(p);
        boolean duel = com.myriad.client.firstperson.JieView.inDuel(p) || f.ultWeight() > 0.15f;

        float haloBoost = (barrierOn ? 1.0f : 0f) + (crescentOn ? 0.8f : 0f) + f.chargeWeight() * 1.4f + f.burstWeight() * 1.2f;
        float haloRadius = fx.radius() + haloBoost + (reduced ? 0f : (float) Math.sin(time * .11) * .45f);
        float haloSpin = fx.spin() + motion * (f.chargeWeight() * 0.65f + f.burstWeight() * 0.55f);
        float haloPitch = motion * (0.14f * f.runBlend() + 0.20f * f.dashWeight() + fx.tilt());
        // 6 obsidian halo shards orbit behind upper torso, reacting cleanly to run inertia, charges, bursts, and duel state.
        for (int i = 0; i < 6; i++) {
            float a = i * (float) Math.PI / 3f + haloSpin;
            float hx = haloRadius * (float) Math.sin(a);
            float hy = 1.6f - haloRadius * (float) Math.cos(a);
            kit.part(model.body, "halo", hx, hy, 5.2f + motion * 0.6f * f.runBlend(),
                    haloPitch, -model.body.yRot * 0.45f, a, fx.scale(), fx.scale());
        }

        boolean showAura = duel || chain > 0 || barrierOn || crescentOn || f.chargeWeight() > 0.12f || f.burstWeight() > 0.18f;
        if (!reduced && distance <= 26.0 && showAura) {
            var quads = new ArrayList<Quad>(24);
            double r = haloRadius / 16.0;
            int nodes = (duel || barrierOn || f.chargeWeight() > 0.15f) ? 6 : Math.min(6, Math.max(2, 1 + chain));
            int color = (duel || crescentOn) ? 0xF2DBFF : (barrierOn || chain >= 4) ? 0xD294FF : 0xB496FF;
            float alpha = duel ? 0.90f : (crescentOn || barrierOn ? 0.82f : 0.72f);
            for (int i = 0; i < nodes; i++) {
                double a = i * (Math.PI * 2.0 / nodes) + haloSpin;
                Vec3 pt = new Vec3(Math.sin(a) * r, 0.10 - Math.cos(a) * r, 0.34);
                addDiamond(quads, pt, duel ? 0.085 : 0.065, color, alpha);
            }
            submitBoneQuads(model.body, quads, stack, out);
        }
    }

    private static void renderShuo(
            PlayerModel model, AbstractClientPlayer p, ItemStack mainItem, HeroGarbMotion.Frame f,
            boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.SHUO_SWORD.get(), "shuo_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        boolean drawn = ShuoWeaponState.drawn(mainItem);
        int gauge;
        boolean counterReady;
        int marks;
        if (local) {
            drawn = drawn || ClientDataHolder.syncedCounter("g1_shuo_drawn") > 0;
            gauge = Math.clamp(ClientDataHolder.syncedCounter("g1_shuo_gauge"), 0, 100);
            counterReady = ClientDataHolder.syncedCounter("g1_shuo_ready") > 0
                    || ClientDataHolder.buffTicks(ShuoCombat.HUD_FOLLOWUP_KEY) > 0;
            marks = ClientDataHolder.syncedCounter(ShuoBladeMarks.HUD_COUNT_KEY);
        } else {
            gauge = f.chargeWeight() > 0.1f ? 85 : (f.burstWeight() > 0.1f ? 100 : (drawn ? 60 : 25));
            counterReady = f.guardWeight() > 0.10f;
            marks = f.ultWeight() > 0.1f ? 2 : 0;
        }

        float t = reduced ? 0f : f.clock();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.14);

        if (!hasHelmet) {
            float knotPitch = 0.05f + 0.16f * f.runBlend() + 0.08f * f.dashWeight();
            float knotRoll = -f.ribbonLag() * 0.16f;
            kit.part(model.head, "topknot", 0f, -7.25f, 2.75f, knotPitch, 0f, knotRoll, 1f, 1f);
        }

        kit.part(model.body, "collar", 0f, 1.0f, 0f, 0.015f * breath, 0f, 0f, 1f, 1f);

        // Floating silver-iron crescent crest behind upper spine — rises & cants sharply on drawn/charge/ult/pose.
        var dir = com.myriad.client.firstperson.blade.ShuoBladePoseTracker.garbDirective(p, 0.5f);
        float crestLift = (drawn ? -1.0f : 0f) - 1.3f * f.chargeWeight() - 1.6f * f.ultWeight()
                + dir.crestLift()
                + (reduced ? 0f : (float) Math.sin(t * 0.15) * 0.45f);
        float crestRoll = -0.24f + (drawn ? 0.34f : 0f) + 0.55f * f.burstWeight()
                + 0.40f * f.dashWeight() + dir.crestRoll()
                + (reduced ? 0f : (float) Math.sin(t * 0.09) * 0.08f);
        float crestScale = 1.0f + 0.12f * (gauge / 100f) + 0.16f * f.ultWeight()
                + 0.08f * dir.bladeGlow() + 0.06f * dir.inspectGlow();
        kit.part(model.body, "crest", 0.5f, 2.5f + crestLift, 4.75f,
                0.06f * f.runBlend() + 0.05f * dir.haoriBoost(), 0.08f * f.turn() + 0.12f * dir.ribbonSweep(),
                crestRoll, crestScale, crestScale);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        float haoriPitch = computeShuoHaoriPitch(
                f.runBlend(), f.dashWeight(), f.stop(), dir.haoriBoost(),
                reduced ? 0f : (float) Math.sin(t * 0.18));
        float haoriRoll = -f.capeLag() * 0.32f + dir.ribbonSweep() * 0.16f;
        kit.part(model.body, "belt", 0f, 10.5f, 2.5f, 0f, 0f, 0f, 1f, 1f);
        kit.part(model.body, "haori", 0f, 10.5f, 2.5f, hemPitch(model, 10.5f, haoriPitch), 0f, haoriRoll, 1f, 1f);

        if (distance <= 28.0) {
            int effGauge = Math.max(gauge, (int) (dir.inspectGlow() * 85f));
            submitBoneQuads(model.body,
                    shuoDynamicQuads(f, drawn, effGauge, counterReady || dir.bladeGlow() > 0.6f, marks, crestLift, crestRoll, reduced),
                    stack, out);
        }
    }

    /** Pure-math Shuo haori rear pitch guaranteed >= 0.08 rad so the coat clears the legs during sprint/iai. */
    public static float computeShuoHaoriPitch(
            float runBlend, float dashWeight, float stop, float haoriBoost, float wave) {
        float pitch = 0.08f + 0.56f * Math.max(0f, runBlend) + 0.30f * Math.max(0f, dashWeight)
                + 0.22f * Math.max(0f, stop) + 0.24f * Math.max(0f, haoriBoost) + 0.03f * wave;
        return Math.max(0.08f, Math.min(1.15f, pitch));
    }

    public static List<Quad> shuoDynamicQuads(
            HeroGarbMotion.Frame f, boolean drawn, int gauge, boolean counterReady, int marks,
            float crestLift, float crestRoll, boolean reduced) {
        var quads = new ArrayList<Quad>(42);
        float t = reduced ? 0f : f.clock();
        float vigor = Math.max(f.speed(), Math.max(f.dashWeight(), Math.max(f.burstWeight(), f.ultWeight())));

        // 1. Twin restrained slate-blue cloth tie streamers clearing the center crescent crest.
        int segs = reduced ? 3 : 5;
        for (int side : new int[]{-1, 1}) {
            Vec3 node = new Vec3(side * 0.22, -0.06, 0.24);
            double totalLen = 0.44;
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double wave = reduced ? 0.0 : (0.10 + 0.24 * vigor) * Math.sin(t * 0.22 - i * 0.62 + side * 1.2);
                Vec3 dir = new Vec3(
                        side * (0.34 - 0.14 * u) + f.ribbonLag() * 0.44 + wave * 0.28,
                        0.84 - 0.40 * vigor - 0.12 * f.land(),
                        0.22 + 0.68 * vigor + 0.20 * f.stop()
                ).normalize();
                Vec3 next = node.add(dir.scale(totalLen / segs));
                Vec3 across = new Vec3(0.026 - 0.008 * u, 0.008 * side, 0.006);
                int col = (gauge >= 100 || counterReady) ? 0xFFE7AB : (drawn ? 0x86CFFF : 0x6B84A3);
                addDoubleStrip(quads, node, next, across, col, (float) (0.82 - 0.20 * u));
                node = next;
            }
        }

        // 2. Crisp pale-blue / silver-gold crescent moon rim arc cleanly framing the back crest.
        float gaugeFrac = Math.clamp(gauge / 100f, 0f, 1f);
        float rimPower = Math.clamp(0.46f + 0.40f * gaugeFrac + (drawn ? 0.24f : 0f)
                + (counterReady ? 0.25f : 0f) + Math.max(f.burstWeight(), f.ultWeight()) * 0.45f, 0.42f, 1.0f);
        double arcSpan = Math.PI * (0.72 + 0.48 * gaugeFrac + (drawn ? 0.16 : 0.0) + 0.20 * f.ultWeight());
        double arcR = 0.38 + 0.06 * f.ultWeight() + 0.04 * f.burstWeight();
        double cy = (2.2 + crestLift) / 16.0;
        double cz = 5.40 / 16.0;
        int arcSegs = reduced ? 7 : 12;
        int arcCol = (gauge >= 100 || counterReady || marks > 0 || f.ultWeight() > 0.12f) ? 0xFFE7AB : 0x86CFFF;
        for (int i = 0; i < arcSegs; i++) {
            double u0 = (double) i / arcSegs;
            double u1 = (double) (i + 1) / arcSegs;
            double a0 = -arcSpan * 0.5 + u0 * arcSpan + crestRoll + Math.PI * 0.85;
            double a1 = -arcSpan * 0.5 + u1 * arcSpan + crestRoll + Math.PI * 0.85;
            Vec3 p0 = new Vec3(0.03 + Math.cos(a0) * arcR, cy + Math.sin(a0) * arcR, cz);
            Vec3 p1 = new Vec3(0.03 + Math.cos(a1) * arcR, cy + Math.sin(a1) * arcR, cz);
            double taper = Math.sin(((u0 + u1) * 0.5) * Math.PI);
            Vec3 radial = new Vec3(Math.cos((a0 + a1) * 0.5), Math.sin((a0 + a1) * 0.5), 0).scale(0.046 * taper * rimPower);
            addDoubleStrip(quads, p0, p1, radial, arcCol, (float) (0.92 * rimPower * (0.45 + 0.55 * taper)));
        }

        // 3. Sharp iaido slash afterimage crescent on dash / burst / ultimate.
        if (f.burstWeight() > 0.08f || f.ultWeight() > 0.08f || f.dashWeight() > 0.12f) {
            float sw = Math.max(f.ultWeight(), Math.max(f.burstWeight(), f.dashWeight()));
            int slashSegs = reduced ? 6 : 10;
            double sr = 0.54 + 0.10 * sw;
            for (int i = 0; i < slashSegs; i++) {
                double u0 = (double) i / slashSegs;
                double u1 = (double) (i + 1) / slashSegs;
                double a0 = -1.15 + u0 * 2.30;
                double a1 = -1.15 + u1 * 2.30;
                Vec3 p0 = new Vec3(Math.cos(a0) * sr, 0.16 + Math.sin(a0) * sr * 0.55, 0.36);
                Vec3 p1 = new Vec3(Math.cos(a1) * sr, 0.16 + Math.sin(a1) * sr * 0.55, 0.36);
                double taper = Math.sin(((u0 + u1) * 0.5) * Math.PI);
                addDoubleStrip(quads, p0, p1, new Vec3(0, 0.032 * taper, 0.008),
                        f.ultWeight() > 0.1f ? 0xFFF2C9 : 0xB8E8FF, (float) (0.85 * sw * taper));
            }
        }
        return quads;
    }

    // =========================================================================
    // 7. RIVET (铆钉·战场筑垒师) — Lifted Amber Goggles, Hydraulic Exo-Pack, Dual Spinning Coils
    // =========================================================================
    private static void renderRivet(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f,
            boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.RIVET_HAMMER.get(), "rivet_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        boolean anchorActive;
        boolean towing;
        boolean fortified;
        boolean holdActive;
        boolean overload;
        if (local) {
            anchorActive = ClientDataHolder.syncedCounter("g1_rivet_anchor_active") > 0;
            towing = ClientDataHolder.syncedCounter("g1_rivet_towing") > 0;
            var armorDisplay = StationArmor.Display.decode(ClientDataHolder.syncedCounter(StationArmor.Display.KEY));
            var pd = ClientDataHolder.get();
            fortified = armorDisplay.fortified() || (pd != null && pd.shield() > 0.5f) || f.guardWeight() > 0.15f;
            holdActive = ClientDataHolder.buffTicks("g1_rivet_hold_ticks") > 0 || f.ultWeight() > 0.08f;
            overload = ClientDataHolder.buffTicks("g1_rivet_q_charge") > 0
                    || ClientDataHolder.buffTicks("g1_rivet_rhythm") > 0
                    || ClientDataHolder.buffTicks("g1_rivet_inertia") > 0
                    || f.chargeWeight() > 0.08f || f.burstWeight() > 0.10f;
        } else {
            anchorActive = f.burstWeight() > 0.10f || f.dashWeight() > 0.10f;
            towing = f.dashWeight() > 0.12f;
            fortified = f.guardWeight() > 0.10f;
            holdActive = f.ultWeight() > 0.08f;
            overload = f.chargeWeight() > 0.08f || f.burstWeight() > 0.12f;
        }

        float t = reduced ? 0f : f.clock();

        if (!hasHelmet) {
            float goggleBounce = -0.04f * f.land() + 0.02f * f.swingPulse();
            kit.part(model.head, "goggles", 0f, -6.75f, -4.0f, goggleBounce, 0f, 0f, 1f, 1f);
        }

        kit.part(model.body, "collar", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);

        // Heavy hydraulic magnetic exo-pack with grounded mechanical recoil & landing compression.
        float packPitch = 0.04f * f.runBlend() - 0.10f * f.land() + 0.08f * f.swingPulse() + 0.10f * f.chargeWeight();
        float packRoll = -f.capeLag() * 0.08f;
        kit.part(model.body, "pack", 0f, 2.5f + 0.35f * f.land(), 2.5f, packPitch, 0f, packRoll, 1f, 1f);

        // Twin spinning magnetic induction coils flanking the exo-pack cleanly clear of side exhausts.
        float flare = (anchorActive ? 0.55f : 0f) + (towing || overload ? 0.75f : 0f)
                + (holdActive || fortified ? 0.65f : 0f) + 0.5f * f.dashWeight();
        float spinRate = reduced ? 0f : (0.08f + 0.22f * Math.min(1.6f, flare));
        float coilPhase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 0, f.clock() - (float) Math.floor(f.clock()), spinRate);
        float coilX = 5.8f + Math.min(2.0f, flare * 1.05f);
        float coilZ = 5.4f + Math.min(0.8f, flare * 0.35f);
        float coilY = 3.7f - Math.min(0.8f, flare * 0.38f);
        kit.part(model.body, "coil", coilX, coilY, coilZ, 0.12f * flare, 0.18f * flare, coilPhase, 0.90f, 0.90f);
        kit.part(model.body, "coil", -coilX, coilY, coilZ, 0.12f * flare, -0.18f * flare, -coilPhase, 0.90f, 0.90f);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        if (distance <= 28.0) {
            submitBoneQuads(model.body,
                    rivetDynamicQuads(f, anchorActive, towing, fortified, holdActive, overload, coilX, coilY, coilZ, reduced),
                    stack, out);
        }
    }

    public static List<Quad> rivetDynamicQuads(
            HeroGarbMotion.Frame f, boolean anchorActive, boolean towing, boolean fortified,
            boolean holdActive, boolean overload, float coilX, float coilY, float coilZ, boolean reduced) {
        var quads = new ArrayList<Quad>(46);
        float t = reduced ? 0f : f.clock();
        float cx = coilX / 16f;
        float cy = coilY / 16f;
        float cz = (coilZ + 1.4f) / 16f;
        Vec3 core = new Vec3(0.0, 4.2 / 16.0, 6.45 / 16.0);

        // 1. Magnetic capacitor core status glow & twin coil energy conduit arcs (cyan idle -> amber overload).
        int primaryCol = (overload || towing) ? 0xFFC966 : 0x7AF0F8;
        int secondaryCol = (holdActive || fortified) ? 0x7AF0F8 : 0xEBAF4C;
        float pulse = reduced ? 0.78f : (0.68f + 0.24f * (float) Math.sin(t * 0.30));
        addDiamond(quads, core, 0.055 + (overload || holdActive ? 0.025 : 0.0), primaryCol, pulse);

        int seedBase = reduced ? 1 : (int) (t * 0.75);
        int arcSegs = reduced ? 2 : 4;
        double jitter = (anchorActive || towing || overload || holdActive) ? 0.042 : 0.018;
        for (int side : new int[]{-1, 1}) {
            Vec3 pod = new Vec3(side * cx, cy, cz);
            addLightningArc(quads, core, pod, seedBase + side * 7, jitter, primaryCol,
                    (anchorActive || overload || holdActive) ? 0.90f : 0.62f, arcSegs);
            if ((overload || towing || holdActive) && !reduced) {
                addLightningArc(quads, pod, pod.add(side * 0.08, -0.10, 0.05), seedBase + side * 19,
                        0.030, secondaryCol, 0.78f, 3);
            }
        }

        // 2. Industrial hydraulic exhaust jets from twin pack vents on sprint / dash / charge / burst / overload.
        float jetPower = Math.max(f.dashWeight(), Math.max(f.chargeWeight(), Math.max(f.burstWeight(),
                towing ? 0.92f : (overload || holdActive ? 0.72f : f.runBlend() * 0.45f))));
        if (jetPower > 0.12f) {
            int plumeSegs = reduced ? 2 : 3;
            for (int side : new int[]{-1, 1}) {
                Vec3 vent = new Vec3(side * 3.7 / 16.0, 0.65 / 16.0, 6.1 / 16.0);
                double jetLen = 0.34 + 0.36 * jetPower;
                Vec3 dir = new Vec3(side * 0.48, -0.58 + 0.20 * f.dashWeight(), 0.72).normalize();
                Vec3 prev = vent;
                for (int i = 1; i <= plumeSegs; i++) {
                    double u = (double) i / plumeSegs;
                    Vec3 next = vent.add(dir.scale(jetLen * u));
                    Vec3 across = new Vec3(0.052 * (1.15 - 0.50 * u), 0.022, 0.012);
                    int col = u < 0.45 ? 0xFFF4C4 : (towing ? 0x7AF0F8 : 0xF09B38);
                    addDoubleStrip(quads, prev, next, across, col, (float) (0.92 * jetPower * (1.05 - 0.48 * u)));
                    prev = next;
                }
            }
        }

        // 3. Vertical industrial hexagonal force-field shield pylons flanking the body cleanly outside the exo-pack.
        if (holdActive || fortified) {
            float power = holdActive ? 0.96f : 0.82f;
            double ringR = holdActive ? 0.94 : 0.84;
            int sides = 6;
            for (int i = 0; i < sides; i++) {
                double a = (reduced ? 0.0 : t * 0.05) + i * (Math.PI * 2.0 / sides) + Math.PI / 6.0;
                double px = Math.cos(a) * ringR;
                double pz = Math.sin(a) * ringR;
                Vec3 top = new Vec3(px, -0.02, pz);
                Vec3 bot = new Vec3(px, 0.52, pz);
                Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a)).scale(0.042 * power);
                int col = i % 2 == 0 ? 0x7AF0F8 : 0xF4C54C;
                addDoubleStrip(quads, top, bot, tangent, col, 0.82f * power);
            }
        }
        return quads;
    }

    // =========================================================================
    // 8. YINGXIAO (夜影) — Charcoal Hood & Mask, Swallowtail Shadow Cloak, Phantom Dagger Crest
    // =========================================================================
    private static void renderYingxiao(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f, float partial,
            boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.YINGCI.get(), "yingxiao_garb_", stack, out, light);
        var garb = com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.garbFor(p, partial);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        int clones;
        boolean recastReady;
        boolean markActive;
        boolean backstabMark;
        boolean veilActive;
        if (local) {
            clones = Math.clamp(ClientDataHolder.syncedCounter(ShadowClones.BUFF_COUNT), 0, 3);
            recastReady = ClientDataHolder.buffTicks("g1_yingxiao_ua_recast") > 0
                    || ClientDataHolder.buffTicks("g1_yingxiao_mb_recast") > 0;
            markActive = ClientDataHolder.buffTicks(DeathMark.BUFF_TTL) > 0 || f.ultWeight() > 0.08f;
            backstabMark = ClientDataHolder.syncedCounter(DeathMark.BUFF_BACKSTAB) > 0;
            veilActive = ClientDataHolder.buffTicks("g1_yingxiao_n2") > 0
                    || ClientDataHolder.buffTicks("g1_yingxiao_ub") > 0
                    || f.guardWeight() > 0.10f;
        } else {
            clones = f.ultWeight() > 0.10f ? 2 : ((f.dashWeight() > 0.10f || f.burstWeight() > 0.12f) ? 1 : 0);
            recastReady = f.dashWeight() > 0.15f;
            markActive = f.ultWeight() > 0.08f || f.chargeWeight() > 0.10f;
            backstabMark = f.ultWeight() > 0.25f;
            veilActive = f.guardWeight() > 0.10f;
        }

        float t = reduced ? 0f : f.clock();
        float motion = reduced ? 0f : 1f;

        if (!hasHelmet) {
            kit.part(model.head, "hood", 0f, -7.75f, 0f, 0f, 0f, 0f, 1f, 1f);
        }

        kit.part(model.body, "collar", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);

        // Split swallowtail assassin cloak billows sharply on dash, stealth, burst, sprint & pose cues.
        float cloakPitch = 0.08f + motion * (0.34f * f.runBlend() + 0.30f * f.dashWeight()
                + 0.18f * f.burstWeight() + 0.14f * f.land() + 0.10f * f.swingPulse()
                + garb.cloakBillow() * 0.48f
                + (veilActive ? 0.14f : 0f) + 0.03f * (float) Math.sin(t * 0.18f));
        float cloakRoll = motion * (f.capeLag() * 0.28f + f.swingPulse() * 0.10f + garb.cloakRoll() * 0.55f);
        kit.part(model.body, "cloak", 0f, 2.0f, 2.5f, hemPitch(model, 2.0f, cloakPitch), 0f, cloakRoll, 1f, 1f);

        // Floating phantom shadow-dagger & crescent crest centered cleanly on upper-mid spine (clear of collar/hood).
        float activeLift = Math.min(1.40f, (markActive ? 0.55f : 0f) + (recastReady ? 0.30f : 0f)
                + Math.min(0.45f, clones * 0.22f) + 0.45f * f.ultWeight() + 0.30f * f.dashWeight()
                + garb.crestLift() * 0.65f);
        float crestLift = -activeLift + motion * 0.32f * (float) Math.sin(t * 0.14f);
        float crestBack = 0.55f + 0.45f * f.runBlend() + 0.50f * f.dashWeight() + (markActive ? 0.35f : 0f)
                + garb.cloakBillow() * 0.35f;
        float crestRoll = motion * (0.07f * (float) Math.sin(t * 0.11f) + f.turn() * 0.12f
                + garb.crestSpin() * 0.72f
                + (markActive ? 0.10f * (float) Math.sin(t * 0.30f) : 0f));
        float crestScale = 0.94f + (markActive ? 0.08f : 0f) + 0.05f * f.burstWeight() + 0.06f * garb.shadowPulse();
        kit.part(model.body, "crest", 0f, 3.2f + crestLift, 4.75f + crestBack,
                0.06f * f.runBlend(), motion * 0.12f * (float) Math.sin(t * 0.10f), crestRoll, crestScale, crestScale);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        if (distance <= 28.0) {
            submitBoneQuads(model.body,
                    yingxiaoDynamicQuads(f, clones, recastReady, markActive, backstabMark, veilActive,
                            crestLift, crestBack, crestRoll, reduced, garb),
                    stack, out);
        }
    }

    public static List<Quad> yingxiaoDynamicQuads(
            HeroGarbMotion.Frame f, int clones, boolean recastReady, boolean markActive,
            boolean backstabMark, boolean veilActive, float crestLift, float crestBack,
            float crestRoll, boolean reduced) {
        return yingxiaoDynamicQuads(f, clones, recastReady, markActive, backstabMark, veilActive,
                crestLift, crestBack, crestRoll, reduced,
                com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.GarbDirective.NEUTRAL);
    }

    public static List<Quad> yingxiaoDynamicQuads(
            HeroGarbMotion.Frame f, int clones, boolean recastReady, boolean markActive,
            boolean backstabMark, boolean veilActive, float crestLift, float crestBack,
            float crestRoll, boolean reduced,
            com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.GarbDirective garb) {
        var g = garb == null
                ? com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.GarbDirective.NEUTRAL
                : garb;
        var quads = new ArrayList<Quad>(48);
        float t = reduced ? 0f : f.clock();
        float flow = Math.max(f.runBlend(), Math.max(f.dashWeight(), Math.max(f.burstWeight(),
                Math.max(g.shadowPulse() * 0.85f, (markActive || veilActive) ? 0.65f : 0.20f))));

        // 1. Twin restrained dark-violet & silver-lavender shadow wisps trailing from swallowtail cloak tips.
        int segs = reduced ? 2 : 4;
        for (int side : new int[]{-1, 1}) {
            Vec3 anchor = new Vec3(side * 3.25 / 16.0, 14.5 / 16.0, (3.4 + 1.2 * f.runBlend()) / 16.0);
            Vec3 prev = anchor;
            double wispLen = 0.24 + 0.36 * flow + (veilActive ? 0.14 : 0.0);
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double sway = reduced ? 0.0 : Math.sin(t * 0.24 - u * 2.6 + side * 1.1) * (0.045 + 0.04 * flow) * u;
                double dx = side * (0.05 + 0.08 * u) + f.ribbonLag() * 0.14 * u + sway;
                double dy = wispLen * 0.58 * u - (0.14 * f.dashWeight() + 0.08 * f.runBlend()) * u;
                double dz = (0.12 + 0.26 * flow) * u;
                Vec3 next = anchor.add(dx, dy, dz);
                Vec3 halfW = new Vec3(0.036 * (1.15 - 0.55 * u), 0.006, 0.012);
                int col = (markActive && u > 0.5) ? 0xD8B8FF : (u < 0.55 ? 0x6A3A9E : 0xB892F8);
                addDoubleStrip(quads, prev, next, halfW, col, (float) ((0.76 + 0.20 * flow) * (1.0 - 0.45 * u)));
                prev = next;
            }
        }

        // 2. Smooth upper crescent shadow halo arching ABOVE the crest (model.body +Y is downward).
        double cx = 0.0;
        double cy = (3.2 + crestLift) / 16.0;
        double cz = (5.45 + crestBack) / 16.0;
        boolean empowered = markActive || backstabMark || recastReady || f.ultWeight() > 0.08f;
        int rimCol = backstabMark ? 0xD98BFF : (empowered ? 0xB88EF8 : 0x6E42A8);
        int coreCol = backstabMark ? 0xF4DCFF : 0xDCE6FF;
        double arcR = empowered ? 0.36 : 0.27;
        int arcSegs = reduced ? 6 : 10;
        float rimAlpha = empowered ? 0.84f : 0.44f;
        double startA = -Math.PI * 0.82 + crestRoll;
        double endA = -Math.PI * 0.18 + crestRoll;
        Vec3 prevA = null;
        for (int i = 0; i <= arcSegs; i++) {
            double u = (double) i / arcSegs;
            double a = startA + (endA - startA) * u;
            Vec3 pt = new Vec3(cx + Math.cos(a) * arcR, cy + Math.sin(a) * arcR * 0.72 + 0.06, cz);
            if (prevA != null) {
                double taper = Math.sin(u * Math.PI);
                Vec3 rad = new Vec3(Math.cos(a), Math.sin(a) * 0.72, 0).scale((empowered ? 0.030 : 0.018) * (0.35 + 0.85 * taper));
                addDoubleStrip(quads, prevA, pt, rad, rimCol, rimAlpha * (float) (0.40 + 0.60 * taper));
                if (empowered && taper > 0.55) {
                    addDoubleStrip(quads, prevA, pt, rad.scale(0.42), coreCol, 0.72f * (float) taper);
                }
            }
            prevA = pt;
        }
        // Subtle silver-violet apex star above crest hilt when empowered
        if (empowered) {
            addDiamond(quads, new Vec3(cx, cy - arcR * 0.72 + 0.06, cz + 0.02), 0.045, coreCol, 0.88f);
        }

        // 3. Rear-flanking shadow clone echo daggers well clear of the arms when clones/recast/ult are active.
        int echoCount = Math.min(3, Math.max(clones, (recastReady || f.ultWeight() > 0.10f) ? 2 : 0));
        if (echoCount > 0) {
            for (int i = 0; i < echoCount; i++) {
                double spread = echoCount == 1 ? 0.0 : ((double) i / (echoCount - 1) * 2.0 - 1.0);
                double bob = reduced ? 0.0 : Math.sin(t * 0.22 + i * 2.1) * 0.055;
                double ex = spread * (0.64 + 0.08 * f.dashWeight());
                double ey = 0.06 + Math.abs(spread) * 0.08 + bob;
                double ez = (5.8 + 0.8 * (1.0 - Math.abs(spread))) / 16.0;
                Vec3 tip = new Vec3(ex + spread * 0.05, ey - 0.18, ez);
                Vec3 mid = new Vec3(ex, ey + 0.02, ez + 0.03);
                Vec3 tail = new Vec3(ex - spread * 0.04, ey + 0.22, ez + 0.07);
                addDoubleStrip(quads, tip, mid, new Vec3(0.024, 0.0, 0.010), 0xE6EEFF, 0.88f);
                addDoubleStrip(quads, mid, tail, new Vec3(0.030, 0.0, 0.012), 0x7A46B8, 0.78f);
                addDiamond(quads, tip, 0.034, 0xF5F8FF, 0.90f);
            }
        }

        // 4. Smooth ascending Shadow Veil ribbons curving softly outside the clone echoes (W Vanish / R-B ShadowShield).
        if (veilActive || f.guardWeight() > 0.08f) {
            float power = veilActive ? 0.82f : Math.min(1f, f.guardWeight() * 0.95f);
            int veilSegs = reduced ? 3 : 5;
            for (int side : new int[]{-1, 1}) {
                Vec3 prevV = null;
                for (int i = 0; i <= veilSegs; i++) {
                    double u = (double) i / veilSegs;
                    double wave = reduced ? 0.0 : Math.sin(t * 0.22 + u * 3.0 + side * 1.4) * 0.035;
                    double vx = side * (0.76 - 0.14 * Math.sin(u * Math.PI * 0.85)) + wave;
                    double vy = 0.56 - 0.62 * u;
                    double vz = 0.26 + 0.14 * Math.sin(u * Math.PI);
                    Vec3 pt = new Vec3(vx, vy, vz);
                    if (prevV != null) {
                        double taper = Math.sin(u * Math.PI);
                        int col = u > 0.55 ? 0xB892F8 : 0x5B328E;
                        addDoubleStrip(quads, prevV, pt, new Vec3(0.024 * (0.4 + 0.7 * taper), 0.006, 0.012),
                                col, 0.68f * power * (float) (0.35 + 0.65 * taper));
                    }
                    prevV = pt;
                }
            }
        }
        return quads;
    }

    // =========================================================================
    // 9. QINGLUO (丹心·青萝) — Twin High Buns, Jade Gourd Collar, Orbiting Spirit Dew-Buds
    // =========================================================================
    private static void renderQingluo(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f, float partial,
            boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.QINGLUO_STAFF.get(), "qingluo_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        int fieldBuds;
        int ripeBuds;
        int pbStacks;
        boolean uaRecast;
        boolean warded;
        boolean overdraft;
        if (local) {
            int cap = ClientDataHolder.syncedCounter("g2_qingluo_buds_cap") == 5 ? 5 : 3;
            fieldBuds = Math.clamp(ClientDataHolder.syncedCounter("g2_qingluo_buds"), 0, cap);
            ripeBuds = Math.clamp(ClientDataHolder.syncedCounter("g2_qingluo_buds_ripe"), 0, fieldBuds);
            pbStacks = Math.clamp(ClientDataHolder.syncedCounter("g2_qingluo_pb_stacks"), 0, 3);
            uaRecast = ClientDataHolder.buffTicks("g2_qingluo_ua_recast") > 0 || f.ultWeight() > 0.08f;
            warded = ClientDataHolder.buffTicks("g2_qingluo_ub_ward") > 0;
            overdraft = ClientDataHolder.buffTicks("g2_qingluo_ub_overdraft") > 0;
        } else {
            fieldBuds = f.ultWeight() > 0.10f ? 4 : (f.guardWeight() > 0.12f || f.burstWeight() > 0.12f ? 2 : 0);
            ripeBuds = f.ultWeight() > 0.12f || f.burstWeight() > 0.25f ? 2 : 0;
            pbStacks = f.burstWeight() > 0.15f ? 2 : 0;
            uaRecast = f.ultWeight() > 0.08f;
            warded = f.guardWeight() > 0.25f && f.ultWeight() > 0.10f;
            overdraft = false;
        }

        float t = reduced ? 0f : f.clock();
        float motion = reduced ? 0f : 1f;
        float breath = reduced ? 0f : (float) Math.sin(t * 0.14);
        var garb = com.myriad.client.firstperson.hand.HerbStaffPoseTracker.garbFor(p, partial);

        if (!hasHelmet) {
            float hairPitch = 0.03f + motion * (0.14f * f.runBlend() - 0.06f * f.land() + 0.02f * breath - 0.04f * garb.bloomLift());
            float hairRoll = motion * (-f.ribbonLag() * 0.16f);
            kit.part(model.head, "hair", 0f, -7.75f, 0.5f, hairPitch, 0f, hairRoll, 1f, 1f);
        }

        kit.part(model.body, "collar", 0f, 1.0f, 0f, 0.015f * breath, 0f, 0f, 1f, 1f);

        // Orbiting 3D Spirit Dew-Buds (2 idle flanking upper back -> 3-4 active buds -> 5 on Spring Grove / Borrowed Life / active bursts).
        boolean canopy = warded || overdraft || f.guardWeight() > 0.25f || garb.canopyAura() > 0.35f;
        int budCount = (uaRecast || warded || overdraft || garb.goldenAura() > 0.70f || garb.canopyAura() > 0.70f)
                ? 5 : Math.clamp(2 + fieldBuds + (garb.activeGlow() > 0.45f ? 1 : 0), 2, 4);
        float orbitSpeed = reduced ? 0f : ((uaRecast || overdraft) ? 0.125f : canopy ? 0.095f : 0.062f)
                + 0.03f * f.speed() + 0.055f * garb.orbitSpeedBoost();
        float budPhase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 0, partial, orbitSpeed);
        float budYawPhase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 1, partial, 0.09f + 0.08f * garb.orbitSpeedBoost());
        float orbitR = (canopy || uaRecast ? 12.2f : 10.6f) + 0.9f * f.burstWeight() + 2.4f * garb.orbitExpand();
        for (int i = 0; i < budCount; i++) {
            float slotU = budCount == 1 ? 0.5f : (float) i / (budCount - 1);
            float baseAng = -0.32f + slotU * ((float) Math.PI + 0.64f);
            float sway = reduced ? 0f : (float) Math.sin(budPhase + i * 1.75f) * (0.22f + 0.12f * garb.orbitSpeedBoost());
            float ang = baseAng + sway;
            float bx = (float) Math.cos(ang) * orbitR;
            float bz = 4.6f + Math.abs((float) Math.sin(ang)) * (3.6f + 0.8f * garb.orbitExpand());
            float by = (canopy ? -1.4f : 0.6f) - (i % 2 == 0 ? 1.0f : -0.8f)
                    + (float) Math.sin(t * 0.16 + i * 2.1) * (reduced ? 0.2f : 1.05f)
                    - 1.1f * f.ultWeight() - 2.6f * garb.bloomLift();
            if (budCount == 5 && i == 2) {
                by -= 2.2f + 1.0f * garb.canopyAura();
                bz += 1.0f;
            }
            float bloomTilt = (ripeBuds > 0 || uaRecast || overdraft ? 0.34f : 0.16f)
                    + 0.20f * f.burstWeight() + 0.24f * garb.activeGlow();
            float yaw = reduced ? i * 0.7f : budYawPhase + i * 1.3f;
            float pitch = -bloomTilt + motion * 0.18f * f.runBlend();
            float roll = (bx >= 0 ? 0.26f : -0.26f) + motion * f.ribbonLag() * 0.20f;
            float sc = ((ripeBuds > 0 || uaRecast || overdraft) ? 0.94f : 0.80f) + 0.14f * garb.activeGlow();
            bz = rearDepth(bx, bz, 2f, f);
            kit.part(model.body, "bud", bx, by, bz, pitch, yaw, roll, sc, sc);
        }

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        float skirtPitch = 0.08f + motion * (0.48f * f.runBlend() + 0.22f * f.stop()
                + 0.18f * f.dashWeight() + 0.14f * f.land() + 0.16f * garb.ribbonFlutter()
                + 0.04f * (float) Math.sin(t * 0.17));
        float skirtRoll = motion * (-f.capeLag() * 0.30f);
        kit.part(model.body, "belt", 0f, 10.625f, 2.5f, 0f, 0f, 0f, 1f, 1f);
        kit.part(model.body, "skirt", 0f, 10.625f, 2.5f, hemPitch(model, 10.625f, skirtPitch), 0f, skirtRoll, 1f, 1f);

        if (distance <= 28.0) {
            submitBoneQuads(model.body,
                    qingluoDynamicQuads(f, fieldBuds, ripeBuds, pbStacks, uaRecast, warded, overdraft, reduced, garb),
                    stack, out);
        }
    }

    /** Pure-math botanical silk ribbons, nectar dew halo, and Borrowed Life canopy/overdraft aura for Qingluo. */
    public static List<Quad> qingluoDynamicQuads(
            HeroGarbMotion.Frame f, int fieldBuds, int ripeBuds, int pbStacks,
            boolean uaRecast, boolean warded, boolean overdraft, boolean reduced) {
        return qingluoDynamicQuads(f, fieldBuds, ripeBuds, pbStacks, uaRecast, warded, overdraft, reduced,
                com.myriad.client.firstperson.hand.HerbStaffPoseTracker.GarbDirective.NEUTRAL);
    }

    public static List<Quad> qingluoDynamicQuads(
            HeroGarbMotion.Frame f, int fieldBuds, int ripeBuds, int pbStacks,
            boolean uaRecast, boolean warded, boolean overdraft, boolean reduced,
            com.myriad.client.firstperson.hand.HerbStaffPoseTracker.GarbDirective garb) {
        var g = garb == null ? com.myriad.client.firstperson.hand.HerbStaffPoseTracker.GarbDirective.NEUTRAL : garb;
        var quads = new ArrayList<Quad>(56);
        float t = reduced ? 0f : f.clock();
        float vigor = Math.max(f.speed(), Math.max(f.dashWeight(), Math.max(f.burstWeight(),
                Math.max(g.ribbonFlutter(), (uaRecast || overdraft) ? 0.70f : 0f))));

        // 1. Twin botanical celadon-and-cream silk ribbons draping gracefully behind shawl.
        int segs = reduced ? 3 : 6;
        for (int side : new int[]{-1, 1}) {
            Vec3 node = new Vec3(side * 0.22, 0.04, 0.25);
            double totalLen = 0.82 + 0.10 * g.ribbonFlutter();
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double wave = reduced ? 0.0 : (0.14 + 0.30 * vigor) * Math.sin(t * 0.22 - i * 0.58 + side * 1.4);
                Vec3 dir = new Vec3(
                        side * (0.36 - 0.46 * u) + f.ribbonLag() * 0.54 + wave * 0.36,
                        0.76 - 0.38 * vigor - 0.14 * f.land() - 0.12 * g.bloomLift(),
                        0.30 + 0.64 * vigor + 0.22 * f.stop()
                ).normalize();
                Vec3 next = node.add(dir.scale(totalLen / segs));
                Vec3 across = new Vec3(0.044 - 0.015 * u, 0.010 * side, 0.008);
                int col = overdraft ? (u < 0.5 ? 0xFFB05C : 0xFF7B42)
                        : ((ripeBuds > 0 || uaRecast || pbStacks >= 3 || g.goldenAura() > 0.45f) && u > 0.55 ? 0xFFF4B0
                        : (u < 0.35 ? 0xE5DEC7 : (u < 0.72 ? 0x86B853 : 0xA8E89E)));
                addDoubleStrip(quads, node, next, across, col, (float) (0.88 - 0.16 * u));
                node = next;
            }
        }

        // 2. Botanical vine-and-dew halo behind upper back brightening with buds / Heart Pill Array / Spring Grove / active casts.
        if (fieldBuds > 0 || ripeBuds > 0 || pbStacks > 0 || uaRecast || warded || overdraft
                || f.guardWeight() > 0.08f || f.burstWeight() > 0.08f || g.activeGlow() > 0.18f) {
            float power = Math.clamp(
                    (uaRecast || overdraft || warded ? 0.96f : 0f) + 0.16f * fieldBuds
                            + 0.22f * ripeBuds + 0.14f * pbStacks
                            + Math.max(f.guardWeight(), f.burstWeight()) * 0.60f
                            + g.activeGlow() * 0.72f,
                    0.46f, 1.0f);
            double r = ((uaRecast || warded || overdraft) ? 0.45 : 0.36) + 0.08 * g.orbitExpand();
            int ringSegs = reduced ? 8 : 16;
            for (int i = 0; i < ringSegs; i++) {
                double a0 = (reduced ? 0.0 : t * 0.08) + i * (Math.PI * 2.0 / ringSegs);
                double a1 = (reduced ? 0.0 : t * 0.08) + (i + 1) * (Math.PI * 2.0 / ringSegs);
                double am = 0.5 * (a0 + a1);
                Vec3 p0 = new Vec3(Math.cos(a0) * r, 0.12 - 0.08 * g.bloomLift() + Math.sin(a0) * r, 0.37);
                Vec3 p1 = new Vec3(Math.cos(a1) * r, 0.12 - 0.08 * g.bloomLift() + Math.sin(a1) * r, 0.37);
                int col = overdraft ? (i % 2 == 0 ? 0xFFB05C : 0xFF7B42)
                        : ((warded || g.canopyAura() > 0.55f) ? (i % 2 == 0 ? 0xA8F5C8 : 0xD8FFF0)
                        : ((ripeBuds > 0 || uaRecast || g.goldenAura() > 0.45f) && i % 3 == 0 ? 0xFFF4B0 : 0x86B853));
                Vec3 rad = new Vec3(Math.cos(am), Math.sin(am), 0.0).scale(0.030 * power);
                addDoubleStrip(quads, p0, p1, rad, col, 0.86f * power);
            }
        }

        // 3. Ripe nectar & Verdant Dew floating bloom diamonds orbiting outside the halo.
        int glints = Math.clamp(Math.max(ripeBuds, pbStacks) + (uaRecast ? 3 : 0) + (warded || overdraft ? 2 : 0)
                + (g.goldenAura() > 0.50f ? 2 : g.activeGlow() > 0.40f ? 1 : 0), 0, 6);
        for (int i = 0; i < glints; i++) {
            double a = (reduced ? 0.3 : -t * 0.095) + i * (Math.PI * 2.0 / Math.max(1, glints));
            double gr = 0.58 + 0.08 * g.orbitExpand();
            Vec3 pt = new Vec3(Math.cos(a) * gr, 0.04 - 0.08 * g.bloomLift() + Math.sin(a) * gr, 0.41);
            int col = overdraft ? 0xFFE394 : ((warded || g.canopyAura() > 0.55f) ? 0xD8FFF0 : 0xFFF4B0);
            addDiamond(quads, pt, 0.068 + ((uaRecast || overdraft || g.goldenAura() > 0.60f) ? 0.020 : 0.0), col, 0.92f);
        }
        return quads;
    }

    // =========================================================================
    // 10. XUANCHEN (玄阵·墨尘) — Scholar Crown, Jade Clasp, Orbiting Folded Paper Talismans
    // =========================================================================
    private static void renderXuanchen(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f,
            boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.ZHENQI.get(), "xuanchen_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        boolean portalActive;
        boolean refractReady;
        boolean arrayActive;
        var dir = com.myriad.client.firstperson.hand.InkBannerPoseTracker.sampleGarb(p, 0f);
        if (local) {
            portalActive = ClientDataHolder.buffTicks(InkPortals.BUFF_PORTAL) > 0;
            refractReady = ClientDataHolder.syncedCounter(InkPortals.BUFF_REFRACT_READY) > 0
                    || ClientDataHolder.buffTicks(InkPortals.BUFF_REFRACT_READY) > 0;
            arrayActive = f.guardWeight() > 0.08f || f.ultWeight() > 0.08f
                    || dir.arrayIntensity() > 0.10f || dir.ultIntensity() > 0.10f;
        } else {
            portalActive = f.dashWeight() > 0.12f || f.guardWeight() > 0.12f || dir.arrayIntensity() > 0.25f;
            refractReady = f.burstWeight() > 0.18f || dir.activatePulse() > 0.15f;
            arrayActive = f.guardWeight() > 0.08f || f.ultWeight() > 0.08f
                    || dir.arrayIntensity() > 0.10f || dir.ultIntensity() > 0.10f;
        }
        float castLift = Math.max(f.burstWeight(), dir.castIntensity());
        float ultLive = Math.max(f.ultWeight(), dir.ultIntensity());
        float sprintLive = Math.max(f.runBlend(), dir.sprintWeight());
        float inspectLive = dir.inspectIntensity();
        float actPulse = dir.activatePulse();

        float t = reduced ? 0f : f.clock();
        float motion = reduced ? 0f : 1f;
        float breath = reduced ? 0f : (float) Math.sin(t * 0.13);

        if (!hasHelmet) {
            float crownPitch = 0.02f + motion * (0.08f * sprintLive - 0.04f * f.land() - 0.03f * ultLive);
            kit.part(model.head, "crown", 0f, -7.75f, 0.5f, crownPitch, 0f, motion * (-f.ribbonLag() * 0.08f), 1f, 1f);
        }

        kit.part(model.body, "collar", 0f, 1.0f, 0f, 0.015f * breath, 0f, 0f, 1f, 1f);

        // Orbiting 3D Folded Paper Talismans (3 idle semicircle -> 4 paired gate pillars on Ink Portals -> 5 radial wheel on Ult!).
        boolean ultWheel = ultLive > 0.15f;
        int slipCount = ultWheel ? 5 : (portalActive || arrayActive ? 4 : 3);
        for (int i = 0; i < slipCount; i++) {
            float phase = i * 1.35f;
            float bob = reduced ? 0f : (0.65f + 0.35f * inspectLive) * (float) Math.sin(t * 0.14f + phase);
            float px, py, pz, pitch, yaw, roll;
            if (ultWheel) {
                // R-A 周天覆阵 / R-B 墨境封界: majestic slow-rotating 5-talisman radial array wheel cleanly inside portal pillars!
                double ang = (reduced ? 0.0 : t * (0.075 + 0.05 * ultLive)) + i * (Math.PI * 2.0 / slipCount);
                float r = 8.0f + 0.8f * castLift + 0.6f * actPulse;
                px = (float) Math.cos(ang) * r;
                py = 2.4f + (float) Math.sin(ang) * r;
                pz = 5.4f;
                pitch = motion * 0.10f * sprintLive;
                yaw = motion * (-f.ribbonLag() * 0.20f);
                roll = (float) (ang + Math.PI * 0.5);
            } else if (portalActive && castLift < 0.25f) {
                // W 双向墨门: four talismans pair into twin vertical gate-pillars framing left & right shoulders!
                float side = (i % 2 == 0) ? -1f : 1f;
                int tier = i / 2; // 0 = upper gate pair, 1 = lower gate pair
                px = side * (10.4f + (refractReady ? 0.8f : 0f) + 0.5f * inspectLive) + motion * f.ribbonLag() * 0.8f;
                py = (tier == 0 ? -1.4f : 5.2f) + bob;
                pz = 5.2f + (tier == 0 ? 0f : 0.5f);
                pitch = motion * 0.14f * Math.max(f.speed(), sprintLive);
                yaw = side * 0.28f + (reduced ? 0f : 0.12f * (float) Math.sin(t * 0.16f + phase));
                roll = side * (refractReady ? 0.18f : 0.08f);
            } else {
                // Default scholarly rear semicircle (center talisman raised cleanly above collar; snaps forward on casts!)
                float frac = slipCount == 1 ? 0f : (i / (float) (slipCount - 1)) * 2f - 1f;
                float fanAng = frac * (0.95f + 0.12f * inspectLive);
                float r = 10.6f + 0.9f * castLift + 0.5f * inspectLive;
                px = (float) Math.sin(fanAng) * r + motion * f.ribbonLag() * 1.1f;
                py = 2.8f - (float) Math.cos(fanAng) * 2.6f + bob;
                pz = 5.2f + Math.abs(frac) * 0.9f;
                if (slipCount == 3 && i == 1) {
                    py -= 2.6f;
                    pz += 0.9f;
                }
                pitch = -0.95f * castLift + motion * 0.18f * sprintLive;
                yaw = -fanAng * 0.45f + (reduced ? 0f : 0.14f * (float) Math.sin(t * 0.15f + phase));
                roll = fanAng * 0.32f;
            }
            float sc = ultWheel ? 0.92f : (refractReady || actPulse > 0.15f ? 0.88f : 0.80f);
            pz = rearDepth(px, pz, 0.5f + 3f * Math.abs((float) Math.sin(pitch)), f);
            kit.part(model.body, "talisman", px, py, pz, pitch, yaw, roll, sc, sc);
        }

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        // Strictly >= 0.08 rad rearward so the rear robe hem never clips forward into thighs/legs.
        float robePitch = computeXuanchenRobePitch(sprintLive, f.stop(), f.dashWeight(), f.land(), castLift, t, reduced);
        float robeRoll = motion * (-f.capeLag() * 0.28f);
        kit.part(model.body, "belt", 0f, 10.75f, 2.5f, 0f, 0f, 0f, 1f, 1f);
        kit.part(model.body, "robe", 0f, 10.75f, 2.5f, hemPitch(model, 10.75f, robePitch), 0f, robeRoll, 1f, 1f);

        if (distance <= 28.0) {
            submitBoneQuads(model.body,
                    xuanchenDynamicQuads(f, portalActive, refractReady, arrayActive, reduced),
                    stack, out);
        }
    }

    /** Pure-math rear robe pitch for Xuanchen: strictly rearward ({@code >= 0.08 rad}) so hem clears legs. */
    public static float computeXuanchenRobePitch(
            float sprintWeight, float stopWeight, float dashWeight,
            float landWeight, float castWeight, float clock, boolean reduced) {
        float motion = reduced ? 0f : 1f;
        float raw = 0.11f + motion * (0.46f * sprintWeight + 0.24f * stopWeight
                + 0.22f * dashWeight + 0.14f * landWeight + 0.10f * castWeight
                + 0.03f * (float) Math.sin(clock * 0.15f));
        return Math.max(0.08f, Math.min(0.95f, raw));
    }

    /** Pure-math parchment crown ribbons, ink-and-brass array circles, and twin portal brackets for Xuanchen. */
    public static List<Quad> xuanchenDynamicQuads(
            HeroGarbMotion.Frame f, boolean portalActive, boolean refractReady,
            boolean arrayActive, boolean reduced) {
        var quads = new ArrayList<Quad>(52);
        float t = reduced ? 0f : f.clock();
        float vigor = Math.max(f.speed(), Math.max(f.dashWeight(), Math.max(f.burstWeight(), f.ultWeight())));

        // 1. Twin long ivory-parchment & dry-ink crown ribbons (墨韵冠带) flowing in calligraphic S-curves.
        int segs = reduced ? 3 : 6;
        for (int side : new int[]{-1, 1}) {
            Vec3 node = new Vec3(side * 0.16, -0.02, 0.26);
            double totalLen = 0.86;
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double wave = reduced ? 0.0 : (0.12 + 0.28 * vigor) * Math.sin(t * 0.18 - i * 0.56 + side * 1.3);
                Vec3 dir = new Vec3(
                        side * (0.30 - 0.34 * u) + f.ribbonLag() * 0.50 + wave * 0.34,
                        0.78 - 0.38 * vigor - 0.12 * f.land(),
                        0.28 + 0.66 * vigor + 0.20 * f.stop()
                ).normalize();
                Vec3 next = node.add(dir.scale(totalLen / segs));
                Vec3 across = new Vec3(0.040 - 0.012 * u, 0.009 * side, 0.008);
                int col = (refractReady || f.ultWeight() > 0.15f) && u > 0.55 ? 0xFAE9B8
                        : (u < 0.45 ? 0xF3ECDA : (u < 0.78 ? 0xC49F64 : 0x3E3B45));
                addDoubleStrip(quads, node, next, across, col, (float) (0.88 - 0.16 * u));
                node = next;
            }
        }

        // 2. Calligraphic ink-and-brass Bagua array ring cleanly behind upper spine.
        float arrayPower = Math.clamp(
                0.42f + (portalActive ? 0.28f : 0f) + (refractReady ? 0.25f : 0f)
                        + (arrayActive ? 0.35f : 0f) + f.burstWeight() * 0.30f,
                0.40f, 1.0f);
        double ringR = (f.ultWeight() > 0.12f || arrayActive) ? 0.46 : 0.33;
        int ringSegs = reduced ? 8 : 12;
        for (int i = 0; i < ringSegs; i++) {
            // Subtle calligraphic break on every 4th segment at idle; seals solid on array/ult!
            if (!arrayActive && !portalActive && i % 4 == 0) continue;
            double a0 = (reduced ? 0.0 : t * 0.045) + i * (Math.PI * 2.0 / ringSegs);
            double a1 = (reduced ? 0.0 : t * 0.045) + (i + 1) * (Math.PI * 2.0 / ringSegs);
            double am = 0.5 * (a0 + a1);
            Vec3 p0 = new Vec3(Math.cos(a0) * ringR, 0.14 + Math.sin(a0) * ringR, 0.39);
            Vec3 p1 = new Vec3(Math.cos(a1) * ringR, 0.14 + Math.sin(a1) * ringR, 0.39);
            int col = (refractReady || f.ultWeight() > 0.15f) && i % 2 == 0 ? 0xFAE9B8
                    : (i % 3 == 0 ? 0xC49F64 : 0xDFD5BE);
            Vec3 rad = new Vec3(Math.cos(am), Math.sin(am), 0.0).scale(0.028 * arrayPower);
            addDoubleStrip(quads, p0, p1, rad, col, 0.84f * arrayPower);
        }

        // 3. Twin flanking vertical bronze-parchment Portal Gate Brackets cleanly framing outside the talisman wheel.
        if (portalActive || refractReady || arrayActive) {
            float gw = Math.max(refractReady ? 0.94f : 0.72f, Math.max(f.guardWeight(), f.ultWeight()));
            int gateCol = refractReady ? 0xFAE9B8 : 0xC49F64;
            for (int side : new int[]{-1, 1}) {
                Vec3 top = new Vec3(side * 0.72, -0.20, 0.38);
                Vec3 bot = new Vec3(side * 0.72, 0.52, 0.38);
                addDoubleStrip(quads, top, bot, new Vec3(0.022 * gw, 0, 0.012), gateCol, 0.84f * gw);
                addDiamond(quads, top, 0.055, refractReady ? 0xFFF2D6 : 0xCBD9C7, 0.90f * gw);
                addDiamond(quads, bot, 0.048, 0x9E3E33, 0.86f * gw);
            }
        }
        return quads;
    }

    // =========================================================================
    // 11. YIKE (虹轨·伊珂) — Right-Temple Optic, Articulated Photonic Fin, Orbiting Violet Prisms
    // =========================================================================
    private static void renderYike(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f, float partial,
            boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.HONG_LIE.get(), "yike_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        var yike = YikeClientState.get(p.getId());
        var directive = com.myriad.client.firstperson.ranged.YikeCannonPoseTracker.garbDirective(p, partial);
        int mode = yike == null ? 0 : yike.mode(); // 0=travel, 1=fixed, 2=mobile, 3=beam
        boolean winding = yike != null && yike.windup() >= 0;
        boolean steady = (yike != null && yike.steady()) || directive.steady();
        int fieldPrisms;
        int marks;
        if (local) {
            fieldPrisms = Math.clamp(ClientDataHolder.syncedCounter(RefractionPrisms.COUNTER_KEY), 0, 3);
            marks = Math.clamp(ClientDataHolder.syncedCounter(RainbowCalibration.MARKS_COUNTER), 0, 3);
            var pd = ClientDataHolder.get();
            steady = steady || (pd != null && pd.shield() > 0.5f);
        } else {
            fieldPrisms = mode >= 2 ? 2 : (mode == 1 ? 1 : 0);
            marks = f.burstWeight() > 0.2f ? 2 : 0;
        }

        float t = reduced ? 0f : f.clock();
        float motion = reduced ? 0f : 1f;
        float fixedW = directive.fixedWeight();
        float mobileW = directive.mobileWeight();
        float beamW = Math.max(directive.beamWeight(), f.ultWeight() > 0.12f ? 1f : 0f);
        float chargeW = Math.max(directive.beamChargeWeight(), Math.max(directive.heavyChargeWeight(), f.chargeWeight()));
        float inspectBloom = directive.inspectProgress() > 0f
                ? (float) Math.sin(Math.PI * directive.inspectProgress()) : 0f;

        if (!hasHelmet) {
            kit.part(model.head, "optic", 0f, -6.75f, 0f, 0f, 0f, 0f, 1f, 1f);
        }

        kit.part(model.body, "collar", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);

        // Articulated Portrait-Signature Left-Back Photonic Focusing Fin — smoothly tracks artillery & inspect!
        float finPitch = 0.04f + 0.20f * mobileW - 0.14f * fixedW - 0.16f * directive.recoilKick()
                + motion * (0.18f * Math.max(f.runBlend(), directive.sprintWeight()) + 0.14f * f.dashWeight()
                - 0.10f * f.burstWeight());
        float finYaw = 0.06f + 0.16f * Math.max(fixedW, beamW) + 0.10f * inspectBloom
                + motion * (-f.capeLag() * 0.16f);
        float finRoll = 0.04f + 0.26f * fixedW + 0.10f * mobileW + 0.36f * beamW
                + 0.14f * chargeW + 0.18f * inspectBloom
                + motion * (0.04f * (float) Math.sin(t * 0.18f)
                + (beamW > 0.2f ? 0.03f * (float) Math.sin(t * 0.75f) * beamW : 0f));
        float finScale = 1.0f + 0.06f * fixedW + 0.12f * beamW + 0.05f * inspectBloom;
        kit.part(model.body, "fin", 3.0f, 1.0f, 3.5f, finPitch, finYaw, finRoll, finScale, finScale);

        // Orbiting/Spinning Faceted Violet Refraction Prisms (monotonic phase shared with laser triangle!).
        boolean beamMode = mode == 3 || beamW > 0.15f;
        int prismCount = beamMode ? 3 : Math.clamp(1 + Math.max(fieldPrisms, mode > 0 || inspectBloom > 0.2f ? 1 : 0), 1, 3);
        float orbitSpeed = reduced ? 0f : (0.065f + 0.065f * beamW + 0.04f * chargeW + 0.03f * inspectBloom);
        float spinSpeed = reduced ? 0f : (0.07f + 0.17f * beamW + 0.11f * chargeW + 0.08f * inspectBloom);
        float yikePt = f.clock() - (float) Math.floor(f.clock());
        float prismOrbitPhase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 0, yikePt, orbitSpeed);
        float prismSpinPhase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 1, yikePt, spinSpeed);
        float orbitR = 7.8f + 1.0f * beamW + 0.45f * inspectBloom;
        for (int i = 0; i < prismCount; i++) {
            float bob = reduced ? 0f : 0.45f * (float) Math.sin(t * 0.18f + i * 2.1f);
            float px, py, pz;
            if (prismCount == 1) {
                px = -2.5f;
                py = 2.4f + bob;
                pz = 5.6f;
            } else {
                // Clean collimated refraction triangle behind back clear of head, arms & focusing fin!
                double ang = (reduced ? 0.0 : prismOrbitPhase) + i * (Math.PI * 2.0 / prismCount) - Math.PI * 0.5;
                px = (float) Math.cos(ang) * orbitR;
                py = 2.6f + (float) Math.sin(ang) * (orbitR * 0.72f) + bob;
                pz = 5.8f + 0.6f * beamW;
            }
            float pScale = 0.78f + 0.12f * beamW + 0.05f * inspectBloom;
            pz = rearDepth(px, pz, 1.5f, f);
            kit.part(model.body, "prism", px, py, pz,
                    0.20f * (float) Math.sin(t * 0.12 + i), prismSpinPhase + i * 1.1f,
                    (0.14f + 0.18f * beamW) * (i % 2 == 0 ? 1f : -1f), pScale, pScale);
        }

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        float capePitch = 0.08f + motion * (0.42f * Math.max(f.runBlend(), directive.sprintWeight())
                + 0.24f * mobileW + 0.12f * directive.recoilKick()
                + 0.24f * f.dashWeight() + 0.18f * f.burstWeight() + 0.14f * f.stop()
                + 0.04f * (float) Math.sin(t * 0.22));
        float capeRoll = motion * (f.capeLag() * 0.28f + 0.10f * directive.denialWeight());
        kit.part(model.body, "cape", 0f, 6.5f, 2.75f, hemPitch(model, 6.5f, capePitch), 0f, capeRoll, 1f, 1f);

        if (distance <= 28.0) {
            submitBoneQuads(model.body,
                    yikeDynamicQuads(f, mode, fieldPrisms, marks, winding || chargeW > 0.12f,
                            steady, finRoll, prismOrbitPhase, reduced),
                    stack, out);
        }
    }

    /** Pure-math live photonic optical conduits, charge collimation rings, and octagonal tech reticle for Yike. */
    public static List<Quad> yikeDynamicQuads(
            HeroGarbMotion.Frame f, int mode, int fieldPrisms, int marks,
            boolean winding, boolean steady, float finRoll, boolean reduced) {
        float t = reduced ? 0f : f.clock();
        boolean beamMode = mode == 3 || f.ultWeight() > 0.15f;
        float fallbackOrbit = reduced ? 0f : t * (beamMode ? 0.13f : 0.065f);
        return yikeDynamicQuads(f, mode, fieldPrisms, marks, winding, steady, finRoll, fallbackOrbit, reduced);
    }

    /** Phase-locked overload sharing the monotonic 3D prism orbit phase so conduits stay welded to prisms. */
    public static List<Quad> yikeDynamicQuads(
            HeroGarbMotion.Frame f, int mode, int fieldPrisms, int marks,
            boolean winding, boolean steady, float finRoll, float prismOrbitPhase, boolean reduced) {
        var quads = new ArrayList<Quad>(52);
        float t = reduced ? 0f : f.clock();
        boolean beamMode = mode == 3 || f.ultWeight() > 0.15f;
        float energy = Math.clamp(
                0.50f + (mode > 0 ? 0.25f : 0f) + (beamMode ? 0.35f : 0f)
                        + 0.10f * fieldPrisms + 0.10f * marks + Math.max(f.chargeWeight(), f.burstWeight()) * 0.40f,
                0.45f, 1.0f);

        // 1. Live photonic light-path conduit linking dorsal core to articulated left focusing fin!
        Vec3 core = new Vec3(0.0, 4.0 / 16.0, 4.65 / 16.0);
        double finAng = finRoll;
        Vec3 finTip = new Vec3((5.4 + 2.2 * Math.sin(finAng)) / 16.0, (-4.2 + 1.2 * Math.sin(finAng)) / 16.0, 4.85 / 16.0);
        int conduitCol = beamMode ? 0xF1FCFF : (marks >= 2 ? 0xB394E8 : 0x5DDEFF);
        addDoubleStrip(quads, core, finTip, new Vec3(0.018 * energy, 0.014 * energy, 0.008), conduitCol, 0.88f * energy);
        addDiamond(quads, core, 0.056 + 0.024 * energy, 0xF1FCFF, 0.94f * energy);
        addDiamond(quads, finTip, 0.050 + (beamMode ? 0.032 : 0.0), beamMode ? 0xFF72B6 : 0x5DDEFF, 0.92f * energy);

        // 2. Clean refracted prism-to-prism laser triangle phase-locked with the 3D prisms!
        if (mode > 0 || fieldPrisms > 0 || beamMode || f.burstWeight() > 0.10f) {
            int nodes = 3;
            double r = beamMode ? 0.52 : 0.46;
            Vec3[] pts = new Vec3[nodes];
            for (int i = 0; i < nodes; i++) {
                double a = (reduced ? 0.0 : prismOrbitPhase) + i * (Math.PI * 2.0 / nodes) - Math.PI * 0.5;
                pts[i] = new Vec3(Math.cos(a) * r, 0.18 + Math.sin(a) * r * 0.72,
                        rearDepth((float) (Math.cos(a) * r * 16), 6.4f, 1.5f, f) / 16f);
            }
            for (int i = 0; i < nodes; i++) {
                Vec3 p0 = pts[i];
                Vec3 p1 = pts[(i + 1) % nodes];
                Vec3 d = p1.subtract(p0);
                Vec3 perp = new Vec3(-d.y, d.x, 0.0).normalize().scale(0.016 * energy);
                int col = beamMode ? (i == 0 ? 0x5DDEFF : (i == 1 ? 0xB394E8 : 0xFF72B6))
                        : (i % 2 == 0 ? 0x5DDEFF : 0xB394E8);
                addDoubleStrip(quads, p0, p1, perp, col, 0.86f * energy);
            }
        }

        // 3. Steady Barrier / Fixed Artillery / Charge octagonal optical reticle with crisp radial normals.
        if (steady || mode == 1 || winding || f.guardWeight() > 0.08f || f.chargeWeight() > 0.08f) {
            float power = Math.clamp((steady || mode == 1 ? 0.86f : 0f) + Math.max(f.guardWeight(), f.chargeWeight()), 0.55f, 1.0f);
            double reticleR = (winding || f.chargeWeight() > 0.08f)
                    ? 0.44 - 0.12 * Math.max(f.chargeWeight(), 0.40f)
                    : 0.52;
            int oct = 8;
            for (int i = 0; i < oct; i++) {
                double a0 = (reduced ? 0.0 : -t * 0.07) + i * (Math.PI * 2.0 / oct);
                double a1 = (reduced ? 0.0 : -t * 0.07) + (i + 0.68) * (Math.PI * 2.0 / oct);
                double am = 0.5 * (a0 + a1);
                Vec3 p0 = new Vec3(Math.cos(a0) * reticleR, 0.18 + Math.sin(a0) * reticleR, 0.42);
                Vec3 p1 = new Vec3(Math.cos(a1) * reticleR, 0.18 + Math.sin(a1) * reticleR, 0.42);
                int col = i % 2 == 0 ? 0x5DDEFF : 0xF1FCFF;
                Vec3 rad = new Vec3(Math.cos(am), Math.sin(am), 0.0).scale(0.022 * power);
                addDoubleStrip(quads, p0, p1, rad, col, 0.84f * power);
            }
        }
        return quads;
    }

    // =========================================================================
    // 12. LUOXIA (落霞) — Side Braid, Setting-Sun Cowl, Diagonal Quiver & Fanning Sunset Plumes
    // =========================================================================
    private static void renderLuoxia(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f, float partial,
            boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.GUIXIA_BOW.get(), "luoxia_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        var dir = com.myriad.client.firstperson.ranged.LuoxiaBowPoseTracker.garbDirective(p, partial);
        boolean sweetSpot = LuoxiaPoseClient.inSweetSpot(p);
        boolean stepping = LuoxiaPoseClient.stepping(p);
        boolean chained = LuoxiaPoseClient.chained(p);
        float recoil = Math.max(LuoxiaPoseClient.recoil(p, partial), dir.recoilWeight());
        boolean instantSweet;
        int chaseStacks;
        boolean duskMark;
        if (local) {
            instantSweet = ClientDataHolder.buffTicks("g1_luoxia_instant_sweet") > 0;
            chaseStacks = Math.clamp(ClientDataHolder.syncedCounter("g1_luoxia_chase_stacks"), 0, 5);
            duskMark = ClientDataHolder.buffTicks("g1_luoxia_dusk_mark") > 0;
        } else {
            instantSweet = chained;
            chaseStacks = chained ? 3 : (f.burstWeight() > 0.15f ? 2 : 0);
            duskMark = f.burstWeight() > 0.25f;
        }

        float t = reduced ? 0f : f.clock();
        float motion = reduced ? 0f : 1f;
        float sprintW = Math.max(f.runBlend(), dir.sprintWeight());
        float stepW = dir.stepWeight();
        float drawW = dir.drawWeight();
        float ultW = Math.max(f.ultWeight(), dir.ultWeight());
        float inspectW = dir.inspectWeight();
        float featherPhase = reduced ? 0f : HeroGarbMotion.advancePhase(
                p, 0, partial, 0.18f + 0.08f * drawW + 0.14f * ultW + 0.10f * inspectW);

        if (!hasHelmet) {
            float hairPitch = 0.04f + motion * (0.20f * sprintW + 0.14f * f.dashWeight() + 0.16f * stepW);
            float hairRoll = motion * (-f.ribbonLag() * 0.20f - 0.10f * dir.stepSide());
            kit.part(model.head, "hair", 0f, -7.25f, 0.5f, hairPitch, 0f, hairRoll, 1f, 1f);
        }

        kit.part(model.body, "cowl", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);

        // Articulated back-mounted Sunset-Feather Quiver & cloak — smoothly driven by PoseTracker
        // weights so sprint lean, archery draw, recoil kick, and Slant Step stay clear of legs/back.
        float cloakPitch = 0.08f + motion * (0.32f * sprintW + 0.22f * stepW
                + 0.18f * f.dashWeight() + 0.14f * f.stop() + 0.10f * f.land()
                + 0.06f * drawW + 0.03f * (float) Math.sin(t * 0.19));
        float cloakRoll = motion * (f.capeLag() * 0.22f - 0.14f * dir.stepSide());
        float quiverPitch = 0.04f + cloakPitch * 0.52f + motion * (0.10f * f.land() - 0.14f * recoil + 0.12f * stepW);
        float quiverRoll = motion * (f.capeLag() * 0.16f + 0.14f * dir.stepSide());
        kit.part(model.body, "quiver", 0f, 2.5f + 0.3f * f.land(), 3.2f, quiverPitch, 0f, quiverRoll, 1f, 1f);

        // Orbiting/Fanning 3D Sunset Feather Plumes (2 idle dusk feathers -> 3-4 on sweet-spot/chase -> 5 radial sunrise fan on Ult!).
        boolean empowered = sweetSpot || instantSweet || chained || duskMark || dir.sweetWeight() > 0.25f;
        boolean ultFan = ultW > 0.12f;
        int featherCount = ultFan ? 5 : Math.clamp(2 + (empowered ? 1 : 0) + (chaseStacks >= 3 ? 1 : 0), 2, 4);
        for (int i = 0; i < featherCount; i++) {
            float frac = featherCount == 1 ? 0f : (i / (float) (featherCount - 1)) * 2f - 1f;
            float bob = reduced ? 0f : 0.55f * (float) Math.sin(featherPhase + i * 1.45f);
            float spread = (ultFan ? 1.15f : (empowered ? 0.96f : 0.78f)) + 0.10f * drawW + 0.08f * inspectW;
            float ang = frac * spread;
            float r = (ultFan ? 12.2f : empowered ? 10.6f : 9.4f) + 1.0f * f.burstWeight() + 0.9f * drawW;
            float fx = (float) Math.sin(ang) * r + motion * (f.ribbonLag() * 1.2f - 0.9f * dir.stepSide());
            float fy = (ultFan ? 2.6f : 4.2f) - (float) Math.cos(ang) * (ultFan ? 4.8f : 2.8f) + bob;
            float fz = 5.6f + Math.abs(frac) * 0.9f + 1.2f * stepW + 0.6f * sprintW;
            float fPitch = -0.68f * recoil + motion * (0.26f * sprintW + 0.32f * f.dashWeight() + 0.10f * drawW);
            float fYaw = motion * (-f.ribbonLag() * 0.22f);
            float fRoll = ang * 0.92f + (reduced ? 0f : 0.08f * (float) Math.sin(featherPhase * 1.3f + i));
            float sc = (ultFan ? 0.96f : (empowered ? 0.88f : 0.76f)) * (1f + 0.08f * inspectW);
            fz = rearDepth(fx, fz, 0.4f + 2.5f * Math.abs((float) Math.sin(fPitch)), f);
            kit.part(model.body, "feather", fx, fy, fz, fPitch, fYaw, fRoll, sc, sc);
        }

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        kit.part(model.body, "cloak", 0f, 2.0f, 2.7f, hemPitch(model, 2.0f, cloakPitch), 0f, cloakRoll, 1f, 1f);

        if (distance <= 28.0) {
            submitBoneQuads(model.body,
                    luoxiaDynamicQuads(f, sweetSpot, instantSweet, stepping || stepW > 0.2f, chained, chaseStacks, duskMark, reduced),
                    stack, out);
        }
    }

    /** Pure-math sunset courier ribbons, sweet-spot half-sun horizon halo, and Chase Dusk feather sparks for Luoxia. */
    public static List<Quad> luoxiaDynamicQuads(
            HeroGarbMotion.Frame f, boolean sweetSpot, boolean instantSweet, boolean stepping,
            boolean chained, int chaseStacks, boolean duskMark, boolean reduced) {
        var quads = new ArrayList<Quad>(52);
        float t = reduced ? 0f : f.clock();
        float vigor = Math.max(f.speed(), Math.max(f.dashWeight(), Math.max(f.burstWeight(),
                (stepping || f.ultWeight() > 0.1f) ? 0.78f : 0f)));

        // 1. Twin dusk-gradient sunset courier ribbons streaming behind shoulders (violet -> coral -> gold -> warm ivory).
        int segs = reduced ? 3 : 6;
        for (int side : new int[]{-1, 1}) {
            Vec3 node = new Vec3(side * 0.24, 0.06, 0.26);
            double totalLen = stepping || f.ultWeight() > 0.1f ? 0.92 : 0.78;
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double wave = reduced ? 0.0 : (0.14 + 0.32 * vigor) * Math.sin(t * 0.24 - i * 0.60 + side * 1.45);
                Vec3 dir = new Vec3(
                        side * (0.36 - 0.44 * u) + f.ribbonLag() * 0.56 + wave * 0.40,
                        0.74 - 0.42 * vigor - 0.14 * f.land(),
                        0.30 + 0.68 * vigor + 0.22 * f.stop()
                ).normalize();
                Vec3 next = node.add(dir.scale(totalLen / segs));
                Vec3 across = new Vec3(0.044 - 0.015 * u, 0.010 * side, 0.008);
                int col = u < 0.28 ? 0x624A83 : (u < 0.58 ? 0xFF765B : (u < 0.84 ? 0xFFC65D : 0xFFF2CB));
                addDoubleStrip(quads, node, next, across, col, (float) (0.90 - 0.16 * u));
                node = next;
            }
        }

        // 2. Luminous Half-Sun Sunset Horizon Arc behind upper back on Sweet-Spot / Instant-Sweet / Chained / Ult!
        if (sweetSpot || instantSweet || chained || duskMark || f.chargeWeight() > 0.08f || f.ultWeight() > 0.08f) {
            float power = Math.clamp(
                    (sweetSpot || f.ultWeight() > 0.10f ? 0.96f : 0f) + (instantSweet || chained ? 0.78f : 0f)
                            + (duskMark ? 0.55f : 0f) + f.chargeWeight() * 0.75f,
                    0.50f, 1.0f);
            double arcR = f.ultWeight() > 0.10f ? 0.56 : 0.42;
            int arcSegs = reduced ? 6 : 12;
            double startA = -Math.PI * 0.92;
            double endA = -Math.PI * 0.08;
            Vec3 prev = null;
            for (int i = 0; i <= arcSegs; i++) {
                double u = (double) i / arcSegs;
                double a = startA + (endA - startA) * u;
                Vec3 pt = new Vec3(Math.cos(a) * arcR, 0.20 + Math.sin(a) * arcR, 0.40);
                if (prev != null) {
                    double taper = Math.sin(u * Math.PI);
                    int col = sweetSpot ? 0xFFF2CB : (u > 0.25 && u < 0.75 ? 0xFFC65D : 0xFF765B);
                    Vec3 rad = new Vec3(Math.cos(a), Math.sin(a), 0).scale(0.044 * power * (0.4 + 0.7 * taper));
                    addDoubleStrip(quads, prev, pt, rad, col, 0.92f * power * (float) (0.45 + 0.55 * taper));
                }
                prev = pt;
            }
            if (sweetSpot || f.ultWeight() > 0.10f) {
                addDiamond(quads, new Vec3(0, 0.20 - arcR, 0.42), 0.072, 0xFFF2CB, 0.96f);
            }
        }

        // 3. Orbiting Sunset-Gold & Coral Chase Dusk feather glints (matching stacks or ultimate fan).
        int pips = Math.clamp(chaseStacks + (f.ultWeight() > 0.10f ? 3 : 0), 0, 5);
        for (int i = 0; i < pips; i++) {
            double frac = pips == 1 ? 0.0 : ((double) i / (pips - 1) * 2.0 - 1.0);
            double a = -Math.PI * 0.5 + frac * 1.15;
            double r = 0.62 + 0.05 * (reduced ? 0.0 : Math.sin(t * 0.24 + i));
            Vec3 pt = new Vec3(Math.cos(a) * r, 0.18 + Math.sin(a) * r, 0.42);
            addDiamond(quads, pt, 0.058, i % 2 == 0 ? 0xFFC65D : 0xFF765B, 0.90f);
        }
        return quads;
    }

    // =========================================================================
    // 13. KEHENG (时律·刻衡) — High Brass Collar, Broken Timing Arc, Escapement-Ticking Needle
    // =========================================================================
    private static void renderKeheng(
            PlayerModel model, AbstractClientPlayer p, HeroGarbMotion.Frame f,
            boolean local, boolean reduced, double distance,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(p, ModItems.HENGKE.get(), "keheng_garb_", stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        int charges;
        boolean follow;
        boolean echo;
        boolean foresight;
        int restoration;
        if (local) {
            charges = Math.clamp(ClientDataHolder.syncedCounter("g1_keheng_charges"), 0, 3);
            follow = ClientDataHolder.buffTicks("g1_keheng_field") > 0;
            echo = ClientDataHolder.buffTicks("g1_keheng_echo") > 0;
            foresight = ClientDataHolder.buffTicks("g1_keheng_preview") > 0;
            restoration = Math.clamp(ClientDataHolder.syncedCounter("g1_keheng_heal") / 125, 0, 4);
        } else {
            charges = f.burstWeight() > 0.15f ? 2 : (f.dashWeight() > 0.15f ? 1 : 0);
            follow = f.dashWeight() > 0.25f;
            echo = f.guardWeight() > 0.20f;
            foresight = f.burstWeight() > 0.22f;
            restoration = f.guardWeight() > 0.12f ? 2 : 0;
        }

        float t = reduced ? 0f : f.clock();
        float motion = reduced ? 0f : 1f;

        if (!hasHelmet) {
            kit.part(model.head, "hair", 0f, -7.25f, 0.5f, 0.02f * motion * f.runBlend(), 0f, 0f, 1f, 1f);
        }

        kit.part(model.body, "collar", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);

        // Dynamic Broken ~240° Precision Brass Timing Arc + Independently Escapement-Ticking Needle Hand!
        var poseGarb = com.myriad.client.firstperson.ranged.KehengRapierPoseTracker.sampleGarb(
                p, f.clock() - (float) Math.floor(f.clock()));
        boolean highChrono = follow || echo || foresight || f.ultWeight() > 0.10f || f.guardWeight() > 0.10f
                || poseGarb.ultWeight() > 0.10f || poseGarb.chronoPulse() > 0.35f;
        float bob = reduced ? 0f : 0.32f * (float) Math.sin(t * 0.14f);
        float arcScale = 0.96f + 0.04f * charges + (highChrono ? 0.10f : 0f)
                + 0.08f * Math.max(f.chargeWeight(), poseGarb.chargeLock());
        float arcRoll = reduced
                ? charges * 0.22f
                : escapementStep(t * 0.06f) * 0.14f + 0.08f * f.turn();
        kit.part(model.body, "arc", 0f, 2.5f + bob, 4.75f,
                motion * 0.08f * f.runBlend(), motion * (-f.capeLag() * 0.16f), arcRoll, arcScale, arcScale);

        // True watchmaker escapement needle: crisp discrete ratchet ticks accelerating with charges/theft/ult,
        // locking razor-upright when charging Independent Time (R-B)!
        float tickFreq = 0.10f + 0.045f * charges + (foresight || follow ? 0.12f : 0f)
                + (echo ? 0.08f : 0f) + 0.14f * Math.max(Math.max(f.ultWeight(), f.guardWeight()), poseGarb.ultWeight())
                + 0.10f * poseGarb.chronoPulse();
        float tickPhase = reduced ? 0f : HeroGarbMotion.advancePhase(p, 0, f.clock() - (float) Math.floor(f.clock()), tickFreq);
        float handRoll = Math.max(f.chargeWeight(), poseGarb.chargeLock()) > 0.20f
                ? 0f
                : reduced ? (charges * 0.52f + (follow ? 1.04f : 0f))
                : escapementStep(tickPhase) * ((float) Math.PI / 6f); // 30° crisp horological notch per beat!
        kit.part(model.body, "hand", 0f, 2.5f + bob, 5.25f,
                motion * 0.08f * f.runBlend(), motion * (-f.capeLag() * 0.16f), handRoll, arcScale, arcScale);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, 0f, armWidth, 1f);

        float coatPitch = computeKehengCoatPitch(f.runBlend(), f.dashWeight(), f.stop(), f.land(), f.swingPulse(),
                poseGarb.dashBias(), poseGarb.coatLift(), t, motion);
        float coatRoll = motion * (-f.capeLag() * 0.26f);
        kit.part(model.body, "belt", 0f, 10.5f, 2.5f, 0f, 0f, 0f, 1f, 1f);
        kit.part(model.body, "coat", 0f, 10.5f, 2.5f, hemPitch(model, 10.5f, coatPitch), 0f, coatRoll, 1f, 1f);

        if (distance <= 28.0) {
            submitBoneQuads(model.body,
                    kehengDynamicQuads(f, charges, follow, echo, foresight, restoration, arcRoll, handRoll, bob, reduced),
                    stack, out);
        }
    }

    /** Pure-math rear coat pitch for Keheng; keeps swallowtail hem strictly >= 0.08 rad rearward to avoid leg clipping. */
    public static float computeKehengCoatPitch(
            float runBlend, float dashWeight, float stop, float land, float swingPulse,
            float poseDashBias, float poseCoatLift, float clock, float motion) {
        float wave = 0.025f * (float) Math.sin(clock * 0.18f);
        float pitch = 0.10f + motion * (0.44f * runBlend + 0.30f * Math.max(dashWeight, poseDashBias)
                + 0.20f * stop + 0.14f * land + 0.14f * swingPulse + poseCoatLift + wave);
        return Math.clamp(pitch, 0.08f, 0.98f);
    }

    /** Pure-math chronometric vernier light-arcs, 3 Time-Mark ticks, frozen echo shards, and needle streaks for Keheng. */
    public static List<Quad> kehengDynamicQuads(
            HeroGarbMotion.Frame f, int charges, boolean follow, boolean echo, boolean foresight,
            int restoration, float arcRoll, float handRoll, float bob, boolean reduced) {
        var quads = new ArrayList<Quad>(52);
        float t = reduced ? 0f : f.clock();
        boolean highChrono = follow || echo || foresight || f.ultWeight() > 0.10f || f.chargeWeight() > 0.10f;
        double cy = (2.5 + bob) / 16.0;
        double cz = 5.45 / 16.0;

        // 1. Broken luminous chronometric-teal & brass vernier arc locked directly to the enlarged 5.25px 3D brass dial!
        float arcPower = Math.clamp(0.48f + 0.14f * charges + (highChrono ? 0.34f : 0f) + 0.30f * f.guardWeight(), 0.45f, 1.0f);
        double r = 0.35 + (highChrono ? 0.03 : 0.0);
        int segs = reduced ? 6 : 10;
        double startA = Math.PI * 0.42 + arcRoll;
        double span = Math.PI * 1.38; // Open broken arc (~248°), NEVER a closed full clock!
        Vec3 prev = null;
        for (int i = 0; i <= segs; i++) {
            double u = (double) i / segs;
            double a = startA + span * u;
            Vec3 pt = new Vec3(Math.cos(a) * r, cy + Math.sin(a) * r, cz);
            if (prev != null) {
                int col = (highChrono && i % 2 == 0) ? 0xF1C76B : 0x42D9BD;
                Vec3 rad = new Vec3(Math.cos(a), Math.sin(a), 0).scale(0.022 * arcPower);
                addDoubleStrip(quads, prev, pt, rad, col, 0.86f * arcPower);
            }
            prev = pt;
        }

        // 2. Three discrete Time-Mark radial vernier diamonds lighting up individually as charges climb 1 -> 3!
        int litMarks = Math.clamp(charges + (follow ? 3 : 0), 0, 3);
        for (int i = 0; i < litMarks; i++) {
            double a = startA + span * (0.18 + i * 0.32);
            Vec3 pt = new Vec3(Math.cos(a) * (r + 0.09), cy + Math.sin(a) * (r + 0.09), cz + 0.02);
            addDiamond(quads, pt, 0.052 + (litMarks == 3 ? 0.014 : 0.0),
                    (litMarks == 3 || follow) ? 0xF1C76B : 0x42D9BD, 0.94f);
        }

        // 3. Needle-hand chronometric tip glint aligned with the ticking brass pointer.
        double handA = handRoll - Math.PI * 0.5;
        Vec3 hub = new Vec3(0.0, cy, cz + 0.02);
        Vec3 tip = new Vec3(Math.cos(handA) * (r + 0.03), cy + Math.sin(handA) * (r + 0.03), cz + 0.02);
        addDoubleStrip(quads, hub, tip, new Vec3(-Math.sin(handA) * 0.013, Math.cos(handA) * 0.013, 0.005),
                highChrono ? 0xF2F6EA : 0x42D9BD, 0.82f * arcPower);
        addDiamond(quads, tip, 0.042, highChrono ? 0xF1C76B : 0x42D9BD, 0.92f);

        // 4. Frozen-time restoration echo shards orbiting silently during Delayed Boundary (E-A) / Beyond One Second (R-A).
        int shards = Math.clamp(restoration + (f.guardWeight() > 0.12f ? 2 : 0), 0, 4);
        for (int i = 0; i < shards; i++) {
            double ang = (reduced ? 0.4 : -escapementStep(t * 0.08f) * 0.35) + i * (Math.PI * 2.0 / Math.max(1, shards));
            Vec3 pt = new Vec3(Math.cos(ang) * 0.62, cy + Math.sin(ang) * 0.46, 0.40);
            addDiamond(quads, pt, 0.056, i % 2 == 0 ? 0x8C7CA6 : 0x42D9BD, 0.88f);
        }

        // 5. Sleek concentric outer broken gold-and-ivory vernier arc on Graze / Time Theft / Independent Time!
        if (echo || foresight || follow || f.chargeWeight() > 0.10f || f.ultWeight() > 0.10f) {
            float fw = Math.clamp((echo || foresight || follow ? 0.88f : 0f) + Math.max(f.chargeWeight(), f.ultWeight()), 0.60f, 1.0f);
            double outerR = 0.50;
            int outerSegs = reduced ? 6 : 10;
            double outerStart = startA - 0.18;
            double outerSpan = Math.PI * 1.24;
            Vec3 prevO = null;
            for (int i = 0; i <= outerSegs; i++) {
                double u = (double) i / outerSegs;
                double a = outerStart + outerSpan * u;
                Vec3 pt = new Vec3(Math.cos(a) * outerR, cy + Math.sin(a) * outerR, cz + 0.02);
                if (prevO != null && i % 4 != 0) {
                    double taper = Math.sin(u * Math.PI);
                    int col = i % 2 == 0 ? 0xF1C76B : 0xF2F6EA;
                    Vec3 rad = new Vec3(Math.cos(a), Math.sin(a), 0).scale(0.020 * fw * (0.45 + 0.55 * taper));
                    addDoubleStrip(quads, prevO, pt, rad, col, 0.86f * fw * (float) (0.50 + 0.50 * taper));
                }
                prevO = pt;
            }
            addDiamond(quads, new Vec3(Math.cos(outerStart) * outerR, cy + Math.sin(outerStart) * outerR, cz + 0.03),
                    0.048, 0xF2F6EA, 0.92f * fw);
            addDiamond(quads, new Vec3(Math.cos(outerStart + outerSpan) * outerR, cy + Math.sin(outerStart + outerSpan) * outerR, cz + 0.03),
                    0.048, 0xF1C76B, 0.92f * fw);
        }
        return quads;
    }

    private static float escapementStep(float phase) {
        double whole = Math.floor(phase);
        double frac = phase - whole;
        double snap = frac < 0.72 ? 0.0 : HeroGarbMotion.smooth((float) ((frac - 0.72) / 0.28));
        return (float) (whole + snap);
    }

    // =========================================================================
    // Shared Rendering & Geometry Primitives
    // =========================================================================
    private static void submitBoneQuads(ModelPart bone, List<Quad> quads, PoseStack stack, SubmitNodeCollector out) {
        if (quads.isEmpty()) return;
        stack.pushPose();
        try {
            bone.translateAndRotate(stack);
            AttackTrailRenderer.submit(stack, out, quads);
        } finally {
            stack.popPose();
        }
    }

    private static void addDoubleStrip(List<Quad> out, Vec3 a, Vec3 b, Vec3 halfW, int color, float alpha) {
        float al = Math.clamp(alpha, 0f, 1f);
        out.add(new Quad(a.subtract(halfW), b.subtract(halfW), b.add(halfW), a.add(halfW),
                color, al, 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
        out.add(new Quad(a.add(halfW), b.add(halfW), b.subtract(halfW), a.subtract(halfW),
                color, al, 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
    }

    private static void addTransformedPlane(List<Quad> out, Matrix4f m,
                                            float x0, float x1, float y0, float y1, float z,
                                            int color, float alpha) {
        float al = Math.clamp(alpha, 0f, 1f);
        Vec3 a = transformPoint(m, new Vec3(x0, y0, z));
        Vec3 b = transformPoint(m, new Vec3(x1, y0, z));
        Vec3 c = transformPoint(m, new Vec3(x1, y1, z));
        Vec3 d = transformPoint(m, new Vec3(x0, y1, z));
        out.add(new Quad(a, b, c, d, color, al, 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
        out.add(new Quad(d, c, b, a, color, al, 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
    }

    private static void addDiamond(List<Quad> out, Vec3 c, double r, int color, float alpha) {
        float al = Math.clamp(alpha, 0f, 1f);
        Vec3 n = c.add(0, -r, 0);
        Vec3 e = c.add(r, 0, 0);
        Vec3 s = c.add(0, r, 0);
        Vec3 w = c.add(-r, 0, 0);
        out.add(new Quad(n, e, s, w, color, al, 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
        out.add(new Quad(w, s, e, n, color, al, 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
    }

    private static void addLightningArc(List<Quad> out, Vec3 start, Vec3 end, int seed,
                                        double jitter, int color, float alpha, int segs) {
        Vec3 delta = end.subtract(start);
        Vec3 perp = new Vec3(-delta.y, delta.x, 0.0);
        if (perp.lengthSqr() < 1e-6) perp = new Vec3(1, 0, 0);
        else perp = perp.normalize();
        Vec3 prev = start;
        for (int i = 1; i <= segs; i++) {
            double u = (double) i / segs;
            Vec3 pt = start.add(delta.scale(u));
            if (i < segs) {
                double h = Math.sin((seed * 31 + i * 17) * 1.61803398875);
                double hz = Math.cos((seed * 19 + i * 29) * 1.317);
                pt = pt.add(perp.scale(h * jitter)).add(0, 0, hz * jitter * 0.35);
            }
            addDoubleStrip(out, prev, pt, perp.scale(0.028), color, alpha);
            prev = pt;
        }
    }

    private static Vec3 transformPoint(Matrix4f m, Vec3 p) {
        var v = m.transformPosition((float) p.x, (float) p.y, (float) p.z, new org.joml.Vector3f());
        return new Vec3(v.x, v.y, v.z);
    }

    // Body-local pixels, +Y down, +Z back. The thigh swings around y=12.
    // A shoulder cape has more room above the leg than a waist-mounted tail.
    private static float hemPitch(PlayerModel model, float anchorY, float authored) {
        return hemPitch(anchorY, authored, model.body.xRot, model.leftLeg.xRot, model.rightLeg.xRot);
    }

    public static float hemPitch(float anchorY, float authored, float body, float left, float right) {
        float rearSwing = Math.clamp(Math.max(left, right) - body, 0f, 1.35f);
        float leverage = 8f / (8f + Math.max(0f, 12f - anchorY));
        return Math.max(authored, 0.06f + rearSwing * leverage);
    }

    // Fade out the clearance beyond the shoulders. Full circular orbits
    // instead keep their radius, including while passing in front of the hero.
    public static float rearDepth(float x, float z, float halfDepth, HeroGarbMotion.Frame frame) {
        float shoulder = Math.clamp((12f - Math.abs(x)) / 3f, 0f, 1f);
        float movement = Math.max(frame.speed(), Math.max(frame.runBlend(), frame.dashWeight()));
        float clearance = 4.8f + halfDepth + 2.25f * movement + Math.abs(frame.turn());
        return z + shoulder * Math.max(0f, clearance - z);
    }

    private record GarbKit(AbstractClientPlayer p, Item baseItem, String prefix,
                           PoseStack stack, SubmitNodeCollector out, int light) {
        void part(ModelPart bone, String name, float x, float y, float z,
                  float pitch, float yaw, float roll, float scaleX, float scaleYZ) {
            var mesh = baseItem.getDefaultInstance();
            mesh.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", prefix + name));
            stack.pushPose();
            try {
                bone.translateAndRotate(stack);
                stack.translate(x / 16f, y / 16f, z / 16f);
                stack.mulPose(new Matrix4f()
                        .rotateY(yaw)
                        .rotateZ(roll)
                        .rotateX(pitch)
                        .scale(scaleX, -scaleYZ, -scaleYZ));
                ClientItemRenderer.submit(p, mesh, ItemDisplayContext.NONE, stack, out, light);
            } finally {
                stack.popPose();
            }
        }
    }
}
