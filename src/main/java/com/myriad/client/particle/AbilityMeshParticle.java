package com.myriad.client.particle;

import com.myriad.character.ability.AbilityVisualLifetime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.keheng.KehengVfx;
import com.myriad.character.skills.qinuo.OrbitPose;
import com.myriad.character.ability.FrostHerbLayers;
import com.myriad.character.skills.qingluo.HerbVfxGeometry;
import com.myriad.character.ability.StaffHandCues;
import com.myriad.character.skills.cendu.CenduGeometry;
import com.myriad.character.skills.huzuo.OperaGeometry;
import com.myriad.character.skills.chixiao.WarVfxGeometry;
import com.myriad.character.skills.tianxing.ThunderVfxGeometry;
import com.myriad.character.skills.cendu.CenduVfx;
import com.myriad.client.firstperson.hand.StaffHandView;
import com.myriad.character.skills.lingyuan.LingyuanHandCues;
import com.myriad.character.skills.lingyuan.SwordVfxGeometry;
import com.myriad.client.firstperson.blade.LingyuanHandView;
import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.client.firstperson.hand.WarSpiritHandView;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.*;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.fabricmc.fabric.api.client.particle.v1.ParticleGroupRegistry;

/** One recipe particle owns a whole authored mesh instead of dozens of networked dust particles. */
public final class AbilityMeshParticle extends SingleQuadParticle {
    public static final ParticleRenderType GROUP=new ParticleRenderType("myriad:ability_mesh","XM");
    private static SpriteSet sprites;
    private static final AbilityVisualLifetime LIFETIME = new AbilityVisualLifetime();
    private final AbilityVisualLifetime.Generation generation;
    private static AABB visualBounds(AbilityVfxPayload p){
        if (OrbitPose.drone(p) && p.anchor()>=0) return new AABB(p.from(),p.to()).inflate(3.5);
        if(com.myriad.character.skills.hanze.IceVfxGeometry.usesSpikeModel(p))
            return new AABB(p.from(),p.to()).inflate(3);
        if(com.myriad.character.skills.xuanchen.InkVfxGeometry.portalFrame(p))
            return new AABB(p.from().add(-1.7,-.12,-1.7),p.from().add(1.7,2.58,1.7));
        if(p.theme()==13&&p.radius()>1.0f&&(p.kind()==AbilityVfxGeometry.WALL
                ||p.kind()==AbilityVfxGeometry.RETICLE||p.kind()==AbilityVfxGeometry.INVALID))
            return new AABB(p.from().add(-4.2,-.5,-4.2),p.from().add(4.2,3.4,4.2));
        if(com.myriad.character.skills.shuo.ShuoSkillVfx.owns(p))return com.myriad.character.skills.shuo.ShuoSkillVfx.bounds(p);
        if(p.theme()==0)return com.myriad.character.skills.yingxiao.NightVfxGeometry.bounds(p);
        if(p.theme()==1)return com.myriad.character.skills.tianxing.ThunderVfxGeometry.bounds(p);
        if(p.theme()==2)return com.myriad.character.skills.fenjue.vfx.FlameVfxGeometry.bounds(p);
        if(p.theme()==11)return KehengVfx.bounds(p);
        if(p.theme()==16&&p.kind()==AbilityVfxGeometry.PILLAR&&p.angle()>0)
            return new AABB(p.from(),p.to()).inflate(Math.max(p.radius()*2.2,3.6));
        return com.myriad.character.skills.lingyuan.HeavenSwordVfx.owns(p)
                ?com.myriad.character.skills.lingyuan.HeavenSwordVfx.bounds(p)
                :new AABB(p.from(),p.to()).inflate(Math.max(p.radius()+.5,p.theme()==5?5:2));
    }
    private AbilityVfxPayload recipe;
    private AbilityVfxPayload previousDrone;
    private final FlameSurfaceProjection flameSurface=new FlameSurfaceProjection();
    private final net.minecraft.world.phys.Vec3 anchorOrigin;
    private AbilityMeshParticle(ClientLevel level,AbilityVfxPayload recipe) {
        super(level,recipe.from().x,recipe.from().y,recipe.from().z,sprites.first());
        this.recipe=recipe;var anchor=level.getEntity(recipe.anchor());anchorOrigin=AbilityVisualLifetime.rangeRing(recipe) ? recipe.from().add(0,-.055,0)
                : com.myriad.character.skills.fenjue.vfx.FlameStepVfx.anchorOrigin(recipe,anchor==null?recipe.from():anchor.position());
        generation = LIFETIME.begin(recipe);
        lifetime=recipe.life();
        // One-tick volley and shadow-dagger bodies interpolate from receipt, so a delayed fresh
        // packet is not already in its trail-only phase. Absolute expiry still rejects old
        // packets and bounds its lifetime; an end signal still removes it immediately.
        boolean movingBody=recipe.kind()==AbilityVfxGeometry.FLIGHT
                &&(recipe.theme()==AbilityVfxPayload.HUZUO_THEME||recipe.theme()==17||recipe.theme()==5&&recipe.variant()==4||(recipe.theme()==0||recipe.theme()==1||recipe.theme()==3
                    ||recipe.theme()==4||recipe.theme()==11||recipe.theme()==14||FrostHerbLayers.owns(recipe)
                    ||com.myriad.character.ability.WarSpiritModels.flight(recipe))&&recipe.instance()>0
                ||com.myriad.character.skills.yike.YikeVfxGeometry.movingBody(recipe))
                ||recipe.theme()==16&&(recipe.kind()==AbilityVfxGeometry.TRAIL
                    ||recipe.kind()==AbilityVfxGeometry.PILLAR&&recipe.angle()>0);
        age=movingBody || KehengVfx.phantom(recipe) || (recipe.theme()==AbilityVfxPayload.HUZUO_THEME && OperaGeometry.ropeSegment(recipe))
                ? 0 : (int)Math.clamp(level.getGameTime()-recipe.started(),0,lifetime);
        hasPhysics=false;gravity=0;xd=yd=zd=0;
        setBoundingBox(com.myriad.character.skills.fenjue.vfx.FlameStepVfx.sides(recipe)&&anchor!=null
                ?visualBounds(recipe).move(anchor.position().subtract(anchorOrigin)):visualBounds(recipe));
    }
    private static AbilityVfxPayload jieGuide;
    public static AbilityVfxPayload jieGuide(long now) {
        return jieGuide != null && now >= jieGuide.started() - 2 && now < jieGuide.started() + jieGuide.life()
                ? jieGuide : null;
    }

    /** Already authorized, detached world effects never sample the hidden owner's current body. */
    public static boolean independentPosition(AbilityVfxPayload p) {
        if (p.anchor() >= 0) return false;
        return p.theme() == 12 || com.myriad.character.skills.rivet.RivetVfx.stationary(p)
                || !p.personal() && KehengVfx.rewindRibbon(p)
                || com.myriad.character.skills.xuanchen.InkVfxGeometry.stationaryWorld(p)
                || OrbitPose.independent(p)
                || p.theme() == 16 && (p.kind() == AbilityVfxGeometry.SEAL || p.kind() == AbilityVfxGeometry.PILLAR
                || p.kind() == AbilityVfxGeometry.WALL || p.kind() == AbilityVfxGeometry.TRAIL);
    }

    private static boolean visibleToObserver(ClientLevel level, AbilityVfxPayload p, int self) {
        if (p.anchor() >= 0 && p.anchor() != self && FogOfWarClient.hiddenActor(level.getEntity(p.anchor())))
            return false;
        return p.owner() == self || !p.personal() && (independentPosition(p)
                || FogOfWarClient.shouldRenderPlayer(p.owner()) && !FogOfWarClient.hiddenActor(level.getEntity(p.owner())));
    }

    public static void receive(AbilityVfxPayload p) {
        var mc=Minecraft.getInstance();
        if(!p.valid())return;
        if (com.myriad.character.skills.cendu.CenduVfx.hint(p)) {
            com.myriad.client.input.TideInput.hint(p);
            return;
        }
        com.myriad.client.firstperson.heavy.RivetWeaponView.receive(p);
        com.myriad.client.firstperson.dagger.CenduSpearView.receive(p);
        com.myriad.client.render.HeroGarbMotion.receiveVfx(p);
        if (com.myriad.character.skills.cendu.CenduVfx.crestPose(p)) return;
        if (com.myriad.character.skills.rivet.RivetVfx.basicContact(p)) return;
        if (com.myriad.character.skills.sulan.WindCastAnimation.basicContact(p)) {
            if (mc.level != null && mc.player != null && p.owner() == mc.player.getId()
                    && !AbilityVisualLifetime.expired(p, mc.level.getGameTime()))
                com.myriad.client.firstperson.hand.WindBladeView.receive(p);
            return;
        }
        if(p.kind()==AbilityVfxGeometry.CANCEL){
            com.myriad.client.firstperson.blade.ShuoHeldLight.receive(p);
            if(p.angle()==0){
                com.myriad.client.firstperson.hand.InkFlagView.clearOwner(p.owner());
                com.myriad.client.firstperson.hand.WindBladeView.clearOwner(p.owner());
                com.myriad.client.firstperson.hand.SulanMotion.clearOwner(p.owner());
                StaffHandView.clearOwner(p.owner());
                com.myriad.client.firstperson.hand.HerbStaffView.clearOwner(p.owner());
                com.myriad.client.firstperson.hand.FrostStaffView.clearOwner(p.owner());
                com.myriad.client.firstperson.blade.JadeSwordView.clearOwner(p.owner());
                com.myriad.client.firstperson.dagger.ShadowDaggerView.clearOwner(p.owner());
                com.myriad.client.firstperson.blade.ThunderBladeView.clearOwner(p.owner());
                LingyuanHandView.clearOwner(p.owner());
                WarSpiritHandView.clearOwner(p.owner());
                com.myriad.client.firstperson.ranged.YikeWeaponView.clearOwner(p.owner());
                com.myriad.client.firstperson.ranged.KehengView.clearOwner(p.owner());
                com.myriad.client.render.HeroGarbMotion.clearOwner(p.owner());
            } else if (p.theme()==4 && p.angle()==1) {
                com.myriad.client.firstperson.hand.SulanMotion.receive(p);
            }
            if(p.angle()==1){
                WarSpiritHandView.cancelSkill(p);
                com.myriad.client.firstperson.blade.JadeSwordView.cancelSkill(p);
            }
            LIFETIME.cancel(p, mc.level == null ? p.started() : mc.level.getGameTime());
            return;
        }
        if(mc.level==null||mc.player==null||!ClientDataHolder.modEnabled())return;
        if(p.personal()&&p.owner()!=mc.player.getId())return;
        if (!SwordVfxGeometry.retires(p) && !visibleToObserver(mc.level, p, mc.player.getId())) return;
        if (p.theme() == 0 && p.kind() == AbilityVfxGeometry.BURST
                && p.angle() == com.myriad.character.skills.yingxiao.NightBasicVisuals.HIT
                && !AbilityVisualLifetime.expired(p, mc.level.getGameTime())) {
            com.myriad.client.firstperson.dagger.ShadowDaggerView.receiveBasicContact(p.owner(), p.started());
        }
        if (p.theme() == 1 && p.kind() == AbilityVfxGeometry.BURST
                && p.angle() == com.myriad.character.skills.tianxing.ThunderBasicVisuals.HIT
                && !AbilityVisualLifetime.expired(p, mc.level.getGameTime())) {
            com.myriad.client.firstperson.blade.ThunderBladeView.receiveBasicContact(p.owner(), p.started());
        }
        if (p.theme()==17 && p.kind()==AbilityVfxGeometry.SHIELD) {
            com.myriad.client.state.QinuoClient.armor(p.owner(),p.angle()/100f,p.started());
        }
        if (p.theme()==17 && p.personal() && p.variant()==3
                && !com.myriad.client.state.ClientPreferences.Option.QINUO_PREVIEW.on()) return;
        if (p.theme()==16 && p.personal() && p.kind()==AbilityVfxGeometry.RETICLE
                && (p.variant()==5 || p.variant()==4 && p.radius()!=3.5f)) jieGuide = p;
        if (p.theme()==CenduVfx.THEME && p.kind()==AbilityVfxGeometry.TRAIL
                && com.myriad.client.state.ClientPreferences.Option.TIDE_AIR.on()
                && com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.value()>=2
                && mc.options.particles().get()==net.minecraft.server.level.ParticleStatus.ALL
                && mc.player.distanceToSqr(p.to())<256) {
            var pos=net.minecraft.core.BlockPos.containing(p.to().add(0,-.45,0));
            var floor=mc.level.getBlockState(pos);
            var drift=p.from().subtract(p.to()).scale(.1);
            net.minecraft.core.particles.ParticleOptions material;
            if (mc.level.isRainingAt(pos.above()) || !mc.level.getFluidState(pos.above()).isEmpty())
                material=net.minecraft.core.particles.ParticleTypes.SPLASH;
            else if (floor.is(net.minecraft.tags.BlockTags.ICE))
                material=net.minecraft.core.particles.ParticleTypes.SNOWFLAKE;
            else if (floor.is(net.minecraft.world.level.block.Blocks.MUD)
                    || floor.is(net.minecraft.world.level.block.Blocks.STONE_BRICKS)
                    || floor.is(net.minecraft.world.level.block.Blocks.STONE)
                    || floor.is(net.minecraft.world.level.block.Blocks.COBBLESTONE)
                    || floor.is(net.minecraft.world.level.block.Blocks.DEEPSLATE)
                    || floor.getSoundType() == net.minecraft.world.level.block.SoundType.STONE
                    || floor.getSoundType() == net.minecraft.world.level.block.SoundType.MUD)
                material=new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK,floor);
            else material=net.minecraft.core.particles.ParticleTypes.FALLING_WATER;
            mc.level.addParticle(material,p.to().x,p.to().y-.26,p.to().z,drift.x,.08,drift.z);
        }
        if(WarSpiritHandCues.owns(p)){
            if(!AbilityVisualLifetime.expired(p,mc.level.getGameTime()))
                WarSpiritHandView.receive(p);
            return;
        }
        if (p.theme() == WarSpiritHandCues.WAR && !p.personal()
                && !AbilityVisualLifetime.expired(p, mc.level.getGameTime())
                && mc.level.getEntity(p.owner()) instanceof net.minecraft.world.entity.LivingEntity actor) {
            com.myriad.client.firstperson.blade.WarBladeView.observeWorldVfx(p, actor);
        }
        if (p.theme() == 2 && !p.personal()
                && !AbilityVisualLifetime.expired(p, mc.level.getGameTime())
                && mc.level.getEntity(p.owner()) instanceof net.minecraft.world.entity.LivingEntity actor) {
            com.myriad.client.firstperson.heavy.FlameDaoView.observeWorldVfx(p, actor);
        }
        if(LingyuanHandCues.owns(p)){
            if(!AbilityVisualLifetime.expired(p,mc.level.getGameTime()))
                com.myriad.client.firstperson.blade.JadeSwordView.receiveLegacyCue(p);
            return;
        }
        if(StaffHandCues.owns(p)){
            if(!AbilityVisualLifetime.expired(p,mc.level.getGameTime())) {
                if (p.theme() == StaffHandCues.HERB) {
                    com.myriad.client.firstperson.hand.HerbStaffView.receiveCue(p);
                } else if (p.theme() == StaffHandCues.FROST) {
                    com.myriad.client.firstperson.hand.FrostStaffView.receiveCue(p);
                } else {
                    StaffHandView.receive(p);
                }
            }
            return;
        }
        if(com.myriad.character.skills.xuanchen.InkCastAnimation.cue(p)
                ||com.myriad.character.skills.xuanchen.InkCastAnimation.firstPersonCue(p)){
            if(p.owner()==mc.player.getId()&&!AbilityVisualLifetime.expired(p,mc.level.getGameTime())) {
                com.myriad.client.firstperson.hand.InkFlagView.receive(p);
                com.myriad.client.firstperson.hand.InkHeldView.receive(p);
            }
            return;
        }
        if (p.theme() == 3 && !AbilityVisualLifetime.expired(p, mc.level.getGameTime())) {
            com.myriad.client.firstperson.hand.InkHeldView.receive(p);
        }
        if(com.myriad.character.skills.sulan.WindCastAnimation.cue(p)){
            if(!AbilityVisualLifetime.expired(p,mc.level.getGameTime())) {
                if(p.owner()==mc.player.getId()) {
                    com.myriad.client.firstperson.hand.SulanMotion.receive(p);
                    com.myriad.client.firstperson.hand.WindBladeView.receive(p);
                } else if (!p.personal() && FogOfWarClient.shouldRenderPlayer(p.owner())) {
                    com.myriad.client.firstperson.hand.SulanMotion.receive(p);
                }
            }
            return;
        }
        if(p.theme()==10 && p.personal() && p.angle()==com.myriad.character.skills.shuo.ShuoSkillVfx.CHAIN){
            com.myriad.client.hud.CombatHudOverlay.chain(p.anchor(),p.variant()+1,p.started()+p.life());
            return;
        }
        if(sprites==null)return;
        // Removal carries no world position and only discards a previously accepted instance.
        if (SwordVfxGeometry.retires(p)) {
            mc.particleEngine.add(new AbilityMeshParticle(mc.level,p));
            return;
        }
        if(mc.player.position().distanceToSqr(p.from())>Math.pow(80+p.radius(),2))return;
        LIFETIME.prune(mc.level.getGameTime());
        if(AbilityVisualLifetime.expired(p,mc.level.getGameTime())||LIFETIME.finished(p,mc.level.getGameTime()))return;
        if(p.personal() && p.anchor()==mc.player.getId()) {
            int ticks=com.myriad.character.skills.yingxiao.NightVfxGeometry.markTicks(p);
            if(ticks>0)com.myriad.client.hud.CombatHudOverlay.nightMark(p.started()+ticks,p.started()+p.life());
        }
        if(p.theme()==10 && p.personal() && p.angle()==com.myriad.character.skills.shuo.ShuoSkillVfx.MARK)
            com.myriad.client.hud.CombatHudOverlay.wound(p.anchor(),p.variant()+1,p.started()+p.life());
        if(p.theme()==10&&p.owner()==mc.player.getId()&&p.radius()>.3f&&p.angle()==com.myriad.character.skills.shuo.ShuoSkillVfx.CONTACT)
            com.myriad.client.firstperson.blade.ShuoView.contact(p.started());
        if(p.theme()==11&&p.owner()==mc.player.getId()&&p.kind()==AbilityVfxGeometry.BURST&&p.angle()==KehengVfx.BASIC)
            com.myriad.client.firstperson.ranged.KehengView.contact(p.started());
        com.myriad.client.firstperson.blade.ShuoHeldLight.receive(p);
        if(p.theme()==12&&(p.angle()==com.myriad.character.skills.yike.YikeVfx.MUZZLE
                ||p.angle()==com.myriad.character.skills.yike.YikeVfx.LAST_MUZZLE))
            com.myriad.client.state.YikeClientState.onMuzzle(p.owner(),p.started());
        // The rope is continuous even at low effect density. Only Q's body is retired on impact.
        if (p.theme()==AbilityVfxPayload.HUZUO_THEME && p.kind()==AbilityVfxGeometry.FLIGHT) {
            boolean local = mc.player.getId()==p.owner();
            var rope = OperaGeometry.ropeTrail(p,
                    local ? mc.player.getEyePosition() : null, mc.player.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT);
            if (rope!=null) mc.particleEngine.add(new AbilityMeshParticle(mc.level,rope));
        }
        // Thin only supplementary wakes. Primary telegraphs, projectiles and status cues are unconditional.
        int density = com.myriad.client.state.ClientPreferences.Option.EFFECTS.value();
        int percentage=switch(density){case 0->10;case 1->35;case 2->70;default->100;};
        if(p.owner()!=mc.player.getId())percentage=percentage*com.myriad.client.state.ClientPreferences.Option.OTHER_FX.value()/100;
        if(p.theme()==10 && p.angle()==com.myriad.character.skills.shuo.ShuoSkillVfx.ECHO){
            if(p.owner()!=mc.player.getId() && com.myriad.client.state.ClientPreferences.Option.OTHER_FX.value()==0)return;
            if(density<=1 && (p.variant()==6?p.radius()!=.5f:p.radius()!=0))return;
        }
        if (Math.floorMod(p.started()*37+p.owner()*13L,100)<percentage) {
            // Keep a short, purely planar record of each received thunder flight segment.
            // It is not a FLIGHT body: new samples/end signals still kill the model immediately,
            // while this absolute-TTL wake dissipates in 0.30/0.35s. Owner/skill epochs clear both.
            var wake=com.myriad.character.skills.tianxing.ThunderVfxGeometry.wakeForFlight(p);
            if(wake!=null&&!AbilityVisualLifetime.expired(wake,mc.level.getGameTime()))
                mc.particleEngine.add(new AbilityMeshParticle(mc.level,wake));
            var chronometricWake=KehengVfx.wakeForFlight(p);
            if(chronometricWake!=null&&!AbilityVisualLifetime.expired(chronometricWake,mc.level.getGameTime()))
                mc.particleEngine.add(new AbilityMeshParticle(mc.level,chronometricWake));
            var rainbowWake=com.myriad.character.skills.yike.YikeVfxGeometry.wakeForFlight(p);
            if(rainbowWake!=null&&!AbilityVisualLifetime.expired(rainbowWake,mc.level.getGameTime()))
                mc.particleEngine.add(new AbilityMeshParticle(mc.level,rainbowWake));
            var chime = com.myriad.character.skills.yunsheng.SpiritVfxGeometry.chimeWake(p);
            if (chime != null && !AbilityVisualLifetime.expired(chime,mc.level.getGameTime()))
                mc.particleEngine.add(new AbilityMeshParticle(mc.level,chime));
            var warWake = WarVfxGeometry.wakeForFlight(p);
            if (warWake != null && !AbilityVisualLifetime.expired(warWake, mc.level.getGameTime()))
                mc.particleEngine.add(new AbilityMeshParticle(mc.level, warWake));
            var frostHerbWake=FrostHerbLayers.wakeForFlight(p);
            if(frostHerbWake!=null&&!AbilityVisualLifetime.expired(frostHerbWake,mc.level.getGameTime()))
                mc.particleEngine.add(new AbilityMeshParticle(mc.level,frostHerbWake));
            var inkWake=com.myriad.character.skills.xuanchen.InkVfxGeometry.wakeForFlight(p);
            if(inkWake!=null&&!AbilityVisualLifetime.expired(inkWake,mc.level.getGameTime()))
                mc.particleEngine.add(new AbilityMeshParticle(mc.level,inkWake));
            var windWake=com.myriad.character.skills.sulan.WindVfxGeometry.wakeForFlight(p);
            if(windWake!=null&&!AbilityVisualLifetime.expired(windWake,mc.level.getGameTime()))
                mc.particleEngine.add(new AbilityMeshParticle(mc.level,windWake));
            var nightWake=com.myriad.character.skills.yingxiao.NightVfxGeometry.wakeForFlight(p);
            if(nightWake!=null&&!AbilityVisualLifetime.expired(nightWake,mc.level.getGameTime()))
                mc.particleEngine.add(new AbilityMeshParticle(mc.level,nightWake));
        }
        mc.particleEngine.add(new AbilityMeshParticle(mc.level,p));
    }
    public static void reset(){jieGuide=null;com.myriad.client.hud.CombatHudOverlay.clearWounds();LIFETIME.clear();com.myriad.client.firstperson.hand.InkFlagView.reset();com.myriad.client.firstperson.hand.InkHeldView.reset();com.myriad.client.firstperson.hand.InkBannerCamera.reset();com.myriad.client.firstperson.ranged.KehengView.reset();com.myriad.client.firstperson.ranged.KehengHeldView.reset();com.myriad.client.firstperson.hand.WindBladeView.reset();StaffHandView.reset();com.myriad.client.firstperson.hand.HerbStaffView.reset();com.myriad.client.firstperson.hand.FrostStaffView.reset();com.myriad.client.firstperson.blade.JadeSwordView.reset();com.myriad.client.firstperson.dagger.ShadowDaggerView.reset();com.myriad.client.firstperson.blade.ThunderBladeView.reset();LingyuanHandView.reset();WarSpiritHandView.reset();com.myriad.client.firstperson.blade.ShuoHeldLight.reset();com.myriad.client.state.YikeClientState.reset();com.myriad.client.firstperson.ranged.YikeWeaponView.reset();com.myriad.client.firstperson.ranged.LuoxiaBowView.reset();com.myriad.client.firstperson.heavy.RivetWeaponView.reset();com.myriad.client.firstperson.dagger.CenduSpearView.reset();}
    public static void registerGroup(){ParticleGroupRegistry.register(GROUP,Group::new);}
    @Override public ParticleRenderType getGroup(){return GROUP;}
    @Override protected Layer getLayer(){return Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        var owner=level.getEntity(recipe.owner());
        if(!LIFETIME.alive(generation, recipe, level.getGameTime())){remove();return;}
        LIFETIME.prune(level.getGameTime());
        var anchor=level.getEntity(recipe.anchor());
        if(recipe.anchor()>=0){if(anchor==null||!anchor.isAlive()||FogOfWarClient.hiddenActor(anchor)){remove();return;}
            setBoundingBox(visualBounds(recipe)
                    .move(anchor.position().subtract(anchorOrigin)));}
        if(age++>=lifetime||!ClientDataHolder.modEnabled()
                ||!OrbitPose.independent(recipe) && !(owner == null && KehengVfx.rewindRibbon(recipe) && !recipe.personal())
                && !com.myriad.character.skills.rivet.RivetVfx.survivesOwner(
                        recipe,owner!=null,owner!=null&&owner.isAlive()))remove();
    }
    @Override public void extract(QuadParticleRenderState state,Camera camera,float partial) {
        if(!(state instanceof AbilityMeshState mesh)||!ClientDataHolder.modEnabled())return;
        if(!isAlive()||!LIFETIME.alive(generation, recipe, level.getGameTime()))return;
        var mc=Minecraft.getInstance();if(mc.player==null)return;
        if (AbilityVisualLifetime.selecting(recipe) && ClientDataHolder.placementType() != 100 + recipe.variant()) return;
        if (recipe.theme() == 16 && recipe.variant() == 0 && recipe.kind() == AbilityVfxGeometry.SEAL
                && recipe.personal() && !com.myriad.client.state.JieHearing.active()) return;
        if (!visibleToObserver(level, recipe, mc.player.getId())) return;
        // The local bow's serving already signals a full draw. Keep the remote/world flash for other cameras.
        if (recipe.theme() == 14 && mc.player != null
                && com.myriad.client.firstperson.ranged.LuoxiaBowPrototype.replacesWorldCharge(recipe, mc.player.getId(),
                        mc.options.getCameraType().isFirstPerson() && mc.getCameraEntity() == mc.player
                        && mc.player.isAlive() && !mc.player.isSpectator() && ClientDataHolder.modEnabled()
                        && "luoxia".equals(ClientDataHolder.characterId())
                        && mc.player.getMainHandItem().is(com.myriad.registry.ModItems.GUIXIA_BOW.get()))) return;
        boolean drone=OrbitPose.drone(recipe);
        var anchor=level.getEntity(recipe.anchor());
        AbilityVfxPayload displayed=recipe;
        if (drone) {
            // Escort barrels sit across the near plane. The inspection pose supplies both
            // models in first person. Flight, placement and remote views stay visible.
            if (anchor==mc.player && mc.getCameraEntity()==mc.player && mc.options.getCameraType().isFirstPerson()
                    && com.myriad.client.state.QinuoClient.eye()==null) return;
            if (recipe.anchor()>=0 && (anchor==null || !anchor.isAlive())) return;
            displayed=OrbitPose.sample(recipe,previousDrone,anchor==null?recipe.from():anchor.getEyePosition(partial),
                    anchor==null?0:anchor.getViewYRot(partial),anchor==null?net.minecraft.world.phys.Vec3.ZERO:anchor.getViewVector(partial),partial);
        } else if(anchor!=null) {
            var offset=anchor.getPosition(partial).subtract(anchorOrigin);
            displayed=new AbilityVfxPayload(recipe.owner(),recipe.anchor(),recipe.theme(),recipe.variant(),recipe.kind(),
                    recipe.from().add(offset),recipe.to().add(offset),recipe.radius(),recipe.angle(),recipe.life(),recipe.started(),recipe.personal(),recipe.instance());
        }
        double distance=camera.position().distanceTo(drone?displayed.from():recipe.from());
        boolean reduced=AbilityVfxGeometry.useReducedDetail(
                mc.options.particles().get()==net.minecraft.server.level.ParticleStatus.ALL,
                distance,
                com.myriad.client.LobbyClient.reducedMotion());
        if (recipe.theme()==AbilityVfxPayload.HUZUO_THEME && recipe.personal() && recipe.kind()==AbilityVfxGeometry.BEAM
                && !(recipe.variant()==0?com.myriad.client.state.ClientPreferences.Option.TWIN_THREAD:
                    com.myriad.client.state.ClientPreferences.Option.TWIN_PATH).on()) return;
        if (recipe.theme()==AbilityVfxPayload.HUZUO_THEME) reduced |= com.myriad.client.state.ClientPreferences.Option.EFFECTS.value()<=1 || mesh.remaining()<1024;
        if (recipe.theme()==17) {
            reduced |= com.myriad.client.state.ClientPreferences.Option.EFFECTS.value()<=1 || mesh.remaining()<(drone?OrbitPose.NEAR_QUADS:384);
            if (recipe.kind()==AbilityVfxGeometry.PILLAR && recipe.owner()==mc.player.getId()
                    && com.myriad.client.state.QinuoClient.eye()!=null && distance<.9) return;
        }
        if (recipe.theme() == 8) {
            reduced |= com.myriad.client.state.ClientPreferences.Option.EFFECTS.value() <= 1 || mesh.remaining() < 192;
        }
        boolean cendu=recipe.theme()==CenduVfx.THEME;
        if(recipe.theme()==10){
            int quality=com.myriad.client.state.ClientPreferences.Option.EFFECTS.value();
            reduced|=quality<=1||distance>24||mesh.remaining()<256;
            if(recipe.personal()&&recipe.angle()==com.myriad.character.skills.shuo.ShuoSkillVfx.MARK
                    &&(level.getEntity(recipe.anchor())==null||!mc.player.hasLineOfSight(level.getEntity(recipe.anchor()))))return;
        }
        int cenduQuality = cendu ? com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.value() : 2;
        if (cendu) {
            if (cenduQuality==0 && recipe.kind()==AbilityVfxGeometry.TRAIL && recipe.variant()==0) return;
            reduced |= cenduQuality==0 || cenduQuality==1 && distance>12 || mesh.remaining()<CenduGeometry.BUDGET;
        }
        if (recipe.theme()==4) {
            int sulanQuality = com.myriad.client.state.ClientPreferences.Option.SULAN_QUALITY.value();
            reduced |= sulanQuality==0 || sulanQuality==1 && distance>14;
        }
        if (com.myriad.character.skills.fenjue.vfx.FlameRouteVfx.owns(recipe))
            reduced |= mesh.remaining() < 192 || com.myriad.client.state.ClientPreferences.Option.EFFECTS.value() <= 1;
        boolean thunderModel=com.myriad.character.skills.tianxing.ThunderVfxGeometry.usesProjectileModel(recipe);
        boolean rosterModel=KehengVfx.usesProjectileModel(recipe)
                ||com.myriad.character.skills.yike.YikeVfxGeometry.prismModel(recipe)
                ||(recipe.theme()==12||recipe.theme()==14)&&recipe.kind()==AbilityVfxGeometry.FLIGHT
                ||(recipe.theme()==4||FrostHerbLayers.owns(recipe))&&recipe.kind()==AbilityVfxGeometry.FLIGHT
                ||com.myriad.character.skills.hanze.IceVfxGeometry.usesSpikeModel(recipe)
                ||com.myriad.character.skills.xuanchen.InkVfxGeometry.usesModel(recipe)
                ||com.myriad.character.skills.rivet.RivetVfx.usesModel(recipe)
                ||com.myriad.character.ability.WarSpiritModels.owns(recipe);
        boolean rivetPreview=com.myriad.character.skills.rivet.RivetVfx.isPreviewModel(recipe);
        if((recipe.theme()==17||recipe.theme()==5||thunderModel||rosterModel||recipe.theme()==0&&recipe.kind()==AbilityVfxGeometry.FLIGHT&&recipe.variant()==2)&&(!recipe.personal()||rivetPreview)){
            int budget=recipe.theme()==5?4096:thunderModel?1200:recipe.theme()==6?768:recipe.theme()==12?AbilityVfxGeometry.maxQuads(recipe):
                    com.myriad.character.ability.WarSpiritModels.flight(recipe)?320:192;
            if(mesh.remaining()<(recipe.theme()==5?256:thunderModel?320:64))return;
            reduced|=distance>20||mesh.remaining()<budget;
        }
        float near=recipe.kind()==AbilityVfxGeometry.RETICLE||recipe.kind()==AbilityVfxGeometry.INVALID?1:
                (float)Math.clamp(distance/.9,.42,1);
        if (recipe.theme() == KehengVfx.THEME) {
            reduced |= com.myriad.client.state.ClientPreferences.Option.EFFECTS.value()<=1 || mesh.remaining()<192;
            near *= KehengVfx.cameraOpacity(displayed, camera.position());
            if (near <= 0) return;
        }
        if (SwordVfxGeometry.planted(recipe)) {
            near *= SwordVfxGeometry.markerOpacity(recipe,camera.position());
            if (near<=0) return;
        }
        // A muzzle at the camera must not dim the entire 22-block beam to 42% opacity.
        // Its solid core already starts outside the near plane; retain full beam visibility.
        if(com.myriad.character.skills.yike.YikeVfxGeometry.continuousBeam(recipe))near=1;
        if(com.myriad.character.skills.xuanchen.InkVfxGeometry.bannerField(recipe))near=1;
        if(cendu&&mc.options.getCameraType().isFirstPerson()&&mc.getCameraEntity()==mc.player
                &&mc.player.getId()==recipe.owner()&&(recipe.kind()==AbilityVfxGeometry.SHIELD
                    ||recipe.kind()==AbilityVfxGeometry.CHARGE))near*=.70f;
        if(com.myriad.player.LevelUpBeamGeometry.owns(recipe)&&mc.options.getCameraType().isFirstPerson()
                &&mc.getCameraEntity()!=null&&mc.getCameraEntity().getId()==recipe.owner())near*=.22f;
        if(recipe.theme()==1 && (recipe.kind()!=AbilityVfxGeometry.SHIELD || recipe.anchor()==recipe.owner())
                &&mc.options.getCameraType().isFirstPerson()
                &&mc.getCameraEntity()!=null&&mc.getCameraEntity().getId()==recipe.owner())
            near*=com.myriad.character.skills.tianxing.ThunderVfxGeometry.ownerOpacity(recipe.kind());
        if(recipe.theme()==2&&mc.options.getCameraType().isFirstPerson()
                &&mc.getCameraEntity()!=null&&mc.getCameraEntity().getId()==recipe.owner())
            near=com.myriad.character.skills.fenjue.vfx.FlameVfxGeometry.firstPersonOpacity(recipe,near);
        if(recipe.theme()==10&&mc.options.getCameraType().isFirstPerson()&&mc.getCameraEntity()!=null&&mc.getCameraEntity().getId()==recipe.owner())
            near*=com.myriad.character.skills.shuo.ShuoDashVfx.ownerOpacity(recipe);
        if(com.myriad.character.skills.shuo.ShuoVfx.owns(recipe)&&mc.options.getCameraType().isFirstPerson()
                &&mc.getCameraEntity()==mc.player&&mc.getCameraEntity().getId()==recipe.owner())return;
        if(com.myriad.character.skills.shuo.ShuoSkillVfx.ownerHidden(recipe)&&mc.options.getCameraType().isFirstPerson()
                &&mc.getCameraEntity()!=null&&mc.getCameraEntity().getId()==recipe.owner())return;
        if (recipe.theme()==9 && recipe.variant()==0 && (recipe.kind()==AbilityVfxGeometry.FLIGHT
                || recipe.kind()==AbilityVfxGeometry.TRAIL) && recipe.owner()==mc.player.getId()
                && mc.options.getCameraType().isFirstPerson() && mc.getCameraEntity()==mc.player)
            near*=Math.clamp(distance/2.4,.16,1);
        if (recipe.theme()==AbilityVfxPayload.HUZUO_THEME && recipe.kind()==AbilityVfxGeometry.BURST) {
            if (com.myriad.client.state.ClientPreferences.Option.FLASH_LIMIT.on()) near*=.52f;
            if (recipe.owner()==mc.player.getId() && mc.options.getCameraType().isFirstPerson()
                    && mc.getCameraEntity()==mc.player && distance<1.8) near*=.62f;
        }
        if(recipe.theme()==10&&com.myriad.client.state.ClientPreferences.Option.FLASH_LIMIT.on()
                &&recipe.kind()==AbilityVfxGeometry.BURST)near*=.45f;
        if (recipe.theme()==13 && recipe.variant()==5 && recipe.kind()==AbilityVfxGeometry.BEAM
                && level.getEntity(recipe.owner()) instanceof net.minecraft.world.entity.LivingEntity actor) {
            var port = com.myriad.client.firstperson.heavy.RivetHeldView.launcher(actor,partial);
            displayed=new AbilityVfxPayload(recipe.owner(),recipe.anchor(),recipe.theme(),recipe.variant(),recipe.kind(),
                    port,recipe.to(),recipe.radius(),recipe.angle(),recipe.life(),recipe.started(),recipe.personal(),recipe.instance());
        }
        // A recall sample expires next world tick, before it can reach particle age one.
        boolean recall=SwordVfxGeometry.recallSample(recipe);
        float visualAge=drone ? Math.clamp(level.getGameTime()-recipe.started()+partial,0f,recipe.life()-.001f)
                : recall ? partial : AbilityVisualLifetime.visualAge(recipe,level.getGameTime(),partial,age);
        // Interpolate the tip and its rope on the same receipt tick. Hold the last
        // confirmed tip until replaced or cancelled, never project it past a wall.
        if (recipe.theme()==AbilityVfxPayload.HUZUO_THEME && OperaGeometry.ropeDart(recipe))
            visualAge = Math.min(Math.nextDown(1f),age+partial);
        if (visualAge < 0) return;
        var rivetLod = displayed.theme()==com.myriad.character.skills.rivet.RivetVfx.THEME
                ? com.myriad.character.skills.rivet.RivetVfx.lodTier(distance,
                        com.myriad.client.state.ClientPreferences.Option.EFFECTS.value(),
                        com.myriad.client.LobbyClient.reducedMotion())
                : null;
        var geometry = rivetLod != null
                ? com.myriad.character.skills.rivet.RivetVfx.build(displayed, visualAge, reduced, rivetLod)
                : cendu
                ? CenduGeometry.build(displayed, visualAge, reduced, reduced ? 0 : cenduQuality)
                : com.myriad.character.skills.fenjue.vfx.FlameCrossSlashVfx.owns(displayed)
                ? com.myriad.character.skills.fenjue.vfx.FlameCrossSlashVfx.forView(displayed, visualAge, reduced, camera.position())
                : OperaGeometry.needsView(displayed)
                ? OperaGeometry.forView(displayed,visualAge,reduced,camera.position())
                : AbilityVfxGeometry.build(displayed, visualAge, reduced);
        boolean warning=recipe.theme()==10 && recipe.angle()==com.myriad.character.skills.shuo.ShuoSkillVfx.CHARGING
                && recipe.owner()!=mc.player.getId();
        boolean heldRivet=recipe.theme()==13&&mc.options.getCameraType().isFirstPerson()&&mc.getCameraEntity()==mc.player
                &&mc.player.getId()==recipe.owner()&&"rivet".equals(ClientDataHolder.characterId())
                &&mc.player.getMainHandItem().is(com.myriad.registry.ModItems.RIVET_HAMMER.get());
        boolean ownerHoldingHammer=recipe.theme()==13
                &&level.getEntity(recipe.owner()) instanceof net.minecraft.world.entity.LivingEntity wielder
                &&wielder.isAlive()&&!wielder.isSpectator()
                &&wielder.getMainHandItem().is(com.myriad.registry.ModItems.RIVET_HAMMER.get());
        if(heldRivet)
            geometry=com.myriad.character.skills.rivet.RivetVfx.firstPerson(recipe,geometry);
        else if(ownerHoldingHammer)
            geometry=com.myriad.character.skills.rivet.RivetVfx.withoutDuplicateHammer(recipe,geometry);
        if(recipe.theme()==AbilityVfxPayload.HUZUO_THEME||recipe.theme()==1||recipe.theme()==3||recipe.theme()==4||FrostHerbLayers.owns(recipe)||recipe.theme()==8||recipe.theme()==9||recipe.theme()==11||recipe.theme()==12||recipe.theme()==13||com.myriad.player.LevelUpBeamGeometry.owns(recipe)
                ||cendu||com.myriad.character.skills.shuo.ShuoSkillVfx.owns(recipe))mesh.sortTranslucent();
        if (drone) mesh.sortTranslucent();
        if((drone||recipe.theme()==5||thunderModel||rosterModel||recipe.theme()==0&&recipe.kind()==AbilityVfxGeometry.FLIGHT&&recipe.variant()==2)&&(!recipe.personal()||rivetPreview)){
            if(!mesh.addModelBatch(geometry,camera.position(),sprites,near)&&!reduced){
                var fallback = rivetLod != null
                        ? com.myriad.character.skills.rivet.RivetVfx.build(displayed, visualAge, true, com.myriad.character.skills.rivet.RivetVfx.LodTier.FAR)
                        : AbilityVfxGeometry.build(displayed, visualAge, true);
                if(heldRivet)fallback=com.myriad.character.skills.rivet.RivetVfx.firstPerson(recipe,fallback);
                else if(ownerHoldingHammer)fallback=com.myriad.character.skills.rivet.RivetVfx.withoutDuplicateHammer(recipe,fallback);
                mesh.addModelBatch(fallback,camera.position(),sprites,near);
            }
            return;
        }
        boolean flameRoute = com.myriad.character.skills.fenjue.vfx.FlameRouteVfx.owns(recipe);
        boolean majorFlame = com.myriad.character.skills.fenjue.vfx.FlameMajorVfx.owns(recipe) || flameRoute;
        for(var original:geometry){
            var q=original;
            if(warning && q.material()==0 && q.color()!=0xFFFFFF){
                q=new AbilityVfxGeometry.Quad(q.a(),q.b(),q.c(),q.d(),0xFF554F,
                        q.alpha(),q.material(),q.reverseV(),q.startU(),q.endU(),q.startV(),q.endV());
            }
            if(majorFlame&&(com.myriad.character.ability.AbilityVfxMaterials.flameGround(q.material())
                    ||(q.material()==com.myriad.character.ability.AbilityVfxMaterials.FENJUE_HD_FIRE
                        ||q.material()==com.myriad.character.ability.AbilityVfxMaterials.FENJUE_PIXEL_STREAM)&&recipe.kind()!=AbilityVfxGeometry.SHIELD&&recipe.kind()!=AbilityVfxGeometry.TRAIL)){
                boolean ground = com.myriad.character.ability.AbilityVfxMaterials.flameGround(q.material());
                q = flameRoute ? flameSurface.route(q, level, displayed, ground)
                        : flameSurface.project(q, level, displayed.from().y, ground);
                if(q==null)continue;
            }
            int light=0xF000F0;
            if(recipe.theme()==2){
                var center=q.a().add(q.b()).add(q.c()).add(q.d()).scale(.25);var pos=net.minecraft.core.BlockPos.containing(center);
                int block=level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,pos),sky=level.getBrightness(net.minecraft.world.level.LightLayer.SKY,pos);
                light=majorFlame?com.myriad.character.skills.fenjue.vfx.FlameMajorVfx.sceneLight((block<<4)|(sky<<20),com.myriad.character.ability.AbilityVfxMaterials.flameGround(q.material()))
                        :com.myriad.character.skills.fenjue.vfx.FlameCrossSlashVfx.sceneLight((block<<4)|(sky<<20),q.color());
            }
            mesh.addMesh(q,camera.position(),sprites.get(Math.clamp(q.material(),0,
                    com.myriad.character.ability.AbilityVfxMaterials.MAX),com.myriad.character.ability.AbilityVfxMaterials.MAX),near,light,
                    recipe.theme()==2||majorFlame||com.myriad.character.skills.fenjue.vfx.FlameHitVfx.owns(recipe));
        }
    }
    public static final class Provider implements ParticleProvider<SimpleParticleType> {
        public Provider(SpriteSet set){sprites=set;}
        @Override public Particle createParticle(SimpleParticleType type,ClientLevel level,double x,double y,double z,
                double dx,double dy,double dz,RandomSource random){return null;}
    }
    private static final class Group extends ParticleGroup<AbilityMeshParticle> {
        private final AbilityMeshState state=new AbilityMeshState();
        private Group(ParticleEngine engine){super(engine);}
        @Override public boolean add(Particle particle) {
            if(!(particle instanceof AbilityMeshParticle))return false;
            var incoming=(AbilityMeshParticle)particle;
            if (!LIFETIME.alive(incoming.generation, incoming.recipe, incoming.level.getGameTime())) return false;
            if (AbilityVisualLifetime.warningRim(incoming.recipe)) {
                if (particles.stream().anyMatch(old -> AbilityVisualLifetime.sameWarningRim(incoming.recipe, old.recipe)
                        && old.recipe.started() >= incoming.recipe.started())) return false;
                particles.removeIf(old -> {
                    if (!AbilityVisualLifetime.sameWarningRim(incoming.recipe, old.recipe)) return false;
                    old.remove();
                    return true;
                });
            }
            // Admit just one visible model per owner and side, including transitions.
            if (OrbitPose.drone(incoming.recipe)) {
                for (var old:particles) {
                    if (!old.isAlive() || !OrbitPose.same(incoming.recipe,old.recipe)) continue;
                    if (old.recipe.started()>=incoming.recipe.started()) return false;
                    incoming.previousDrone=old.recipe;
                    old.remove();
                }
            }
            if (SwordVfxGeometry.planted(incoming.recipe)) {
                var merged = SwordVfxGeometry.mergeMarker(incoming.recipe, particles, old -> old.recipe, old -> old.remove());
                if (merged==null) return false;
                incoming.recipe = merged;
            }
            if (WarVfxGeometry.indicator(incoming.recipe)) {
                // Replace on admission to the render group. Queued packets must not hide the current frame.
                if (particles.stream().anyMatch(old -> WarVfxGeometry.sameIndicator(incoming.recipe, old.recipe)
                        && old.recipe.started() > incoming.recipe.started())) return false;
                particles.removeIf(old -> {
                    if (!WarVfxGeometry.sameIndicator(incoming.recipe, old.recipe)) return false;
                    old.remove();
                    return true;
                });
                if (WarVfxGeometry.clearsIndicator(incoming.recipe)) return false;
            }
            if (ThunderVfxGeometry.wedge(incoming.recipe)) {
                particles.removeIf(old -> {
                    if (!ThunderVfxGeometry.sameWedge(incoming.recipe, old.recipe)) return false;
                    old.remove();
                    return true;
                });
            }
            if (ThunderVfxGeometry.overload(incoming.recipe) || ThunderVfxGeometry.collapse(incoming.recipe)) {
                particles.removeIf(old -> {
                    if (!ThunderVfxGeometry.retires(incoming.recipe, old.recipe)) return false;
                    old.remove();
                    return true;
                });
            }
            if(CenduGeometry.refreshes(incoming.recipe)){
                if(particles.stream().anyMatch(old->CenduGeometry.replaces(incoming.recipe,old.recipe)
                        &&incoming.recipe.started()<old.recipe.started()))return false;
                particles.removeIf(old->{boolean replace=CenduGeometry.replaces(incoming.recipe,old.recipe);
                    if(replace)old.remove();return replace;});
            }
            if(com.myriad.character.skills.shuo.ShuoSilentLineVfx.owns(incoming.recipe)){
                if(particles.stream().anyMatch(old->com.myriad.character.skills.shuo.ShuoSilentLineVfx.replaces(incoming.recipe,old.recipe)
                        &&incoming.recipe.started()<old.recipe.started()))return false;
                particles.removeIf(old->{boolean replace=com.myriad.character.skills.shuo.ShuoSilentLineVfx.replaces(incoming.recipe,old.recipe);
                    if(replace)old.remove();return replace;});
            }
            if(incoming.recipe.theme()==13){
                if(particles.stream().anyMatch(old->com.myriad.character.skills.rivet.RivetVfx.replaces(incoming.recipe,old.recipe)&&incoming.recipe.started()<old.recipe.started()))return false;
                particles.removeIf(old->{boolean replace=com.myriad.character.skills.rivet.RivetVfx.replaces(incoming.recipe,old.recipe);if(replace)old.remove();return replace;});
            }
            if(incoming.recipe.theme()==11||incoming.recipe.theme()==12){
                if(particles.stream().anyMatch(old->incoming.recipe.theme()==11
                        ?KehengVfx.obsolete(incoming.recipe,old.recipe)
                        :com.myriad.character.skills.yike.YikeVfxGeometry.obsolete(incoming.recipe,old.recipe)))return false;
                particles.removeIf(old->{boolean replace=incoming.recipe.theme()==11
                        ?KehengVfx.replaces(incoming.recipe,old.recipe)
                        :com.myriad.character.skills.yike.YikeVfxGeometry.replaces(incoming.recipe,old.recipe);
                    if(replace)old.remove();return replace;});
            }
            if(com.myriad.character.skills.fenjue.vfx.FlameMajorVfx.owns(incoming.recipe)){
                if(particles.stream().anyMatch(old->com.myriad.character.skills.fenjue.vfx.FlameVisualMerge.obsolete(incoming.recipe,old.recipe)))return false;
                particles.removeIf(old->{boolean replace=com.myriad.character.skills.fenjue.vfx.FlameVisualMerge.replaces(incoming.recipe,old.recipe);
                    if(replace)old.remove();return replace;});
            }
            if(com.myriad.player.LevelUpBeamGeometry.owns(incoming.recipe))
                particles.removeIf(old->{boolean same=com.myriad.player.LevelUpBeamGeometry.owns(old.recipe)&&old.recipe.owner()==incoming.recipe.owner();
                    if(same)old.remove();return same;});
            if (HerbVfxGeometry.refreshed(incoming.recipe)) {
                if (particles.stream().anyMatch(old -> HerbVfxGeometry.replaces(incoming.recipe, old.recipe)
                        && old.recipe.started() > incoming.recipe.started())) return false;
                particles.removeIf(old -> {
                    if (!HerbVfxGeometry.replaces(incoming.recipe, old.recipe)) return false;
                    old.remove();
                    return true;
                });
            }
            if(incoming.recipe.kind()==AbilityVfxGeometry.FLIGHT&&incoming.recipe.instance()>0){
                particles.removeIf(old->{boolean same=old.recipe.kind()==AbilityVfxGeometry.FLIGHT&&old.recipe.owner()==incoming.recipe.owner()
                        &&old.recipe.theme()==incoming.recipe.theme()&&old.recipe.variant()==incoming.recipe.variant()&&old.recipe.instance()==incoming.recipe.instance();
                    if(same)old.remove();return same;});
            }
            if(com.myriad.character.skills.xuanchen.InkVfxGeometry.portalFrame(incoming.recipe)){
                particles.removeIf(old->{boolean same=com.myriad.character.skills.xuanchen.InkVfxGeometry.portalFrame(old.recipe)
                        &&old.recipe.owner()==incoming.recipe.owner()&&old.recipe.from().equals(incoming.recipe.from())
                        &&old.recipe.to().equals(incoming.recipe.to());
                    if(same)old.remove();return same;});
            }
            if((incoming.recipe.theme()==5 || ThunderVfxGeometry.judgmentAim(incoming.recipe))
                    && incoming.recipe.kind()==AbilityVfxGeometry.CHARGE)
                particles.removeIf(old->{boolean same=old.recipe.theme()==incoming.recipe.theme()&&old.recipe.kind()==AbilityVfxGeometry.CHARGE
                        &&old.recipe.owner()==incoming.recipe.owner()&&old.recipe.variant()==incoming.recipe.variant();
                    if(same)old.remove();return same;});
            if(incoming.recipe.theme()==5&&incoming.recipe.kind()==AbilityVfxGeometry.FLIGHT&&incoming.recipe.instance()==0)
                particles.removeIf(old->{boolean contiguous=old.recipe.theme()==5&&old.recipe.kind()==AbilityVfxGeometry.FLIGHT
                        &&old.recipe.owner()==incoming.recipe.owner()&&old.recipe.variant()==incoming.recipe.variant()
                        &&old.recipe.to().distanceToSqr(incoming.recipe.from())<1E-8;
                    if(contiguous)old.remove();return contiguous;});
            if(!incoming.recipe.personal()&&incoming.recipe.kind()==AbilityVfxGeometry.WALL&&incoming.recipe.theme()!=13)
                particles.removeIf(old->{boolean same=old.recipe.owner()==incoming.recipe.owner()
                        &&old.recipe.variant()==incoming.recipe.variant()&&old.recipe.kind()==AbilityVfxGeometry.WALL;
                    if(same)old.remove();return same;});
            if(!incoming.recipe.personal()&&incoming.recipe.theme()==4&&incoming.recipe.variant()==7
                    &&incoming.recipe.kind()==AbilityVfxGeometry.SEAL&&incoming.recipe.anchor()>=0){
                if(particles.stream().anyMatch(old->old.recipe.theme()==4&&old.recipe.variant()==7
                        &&old.recipe.kind()==AbilityVfxGeometry.SEAL&&old.recipe.anchor()>=0
                        &&old.recipe.owner()==incoming.recipe.owner()
                        &&incoming.recipe.started()<old.recipe.started()))return false;
                particles.removeIf(old->{boolean same=old.recipe.theme()==4&&old.recipe.variant()==7
                        &&old.recipe.kind()==AbilityVfxGeometry.SEAL&&old.recipe.anchor()>=0
                        &&old.recipe.owner()==incoming.recipe.owner();
                    if(same)old.remove();return same;});
            }
            if(!incoming.recipe.personal()&&incoming.recipe.kind()==AbilityVfxGeometry.SEAL&&incoming.recipe.angle()!=359){
                boolean covered=particles.stream().anyMatch(old->old.recipe.owner()==incoming.recipe.owner()
                        &&old.recipe.variant()==incoming.recipe.variant()&&old.recipe.kind()==AbilityVfxGeometry.SEAL
                        &&!old.recipe.personal()&&old.recipe.life()>=20
                        &&(old.recipe.anchor()==old.recipe.owner()||old.recipe.from().distanceToSqr(incoming.recipe.from())<.0025)
                        &&Math.abs(old.recipe.radius()-incoming.recipe.radius())<.05);
                if(covered&&incoming.recipe.life()<20)return false;
            }
            if(!incoming.recipe.personal()&&incoming.recipe.anchor()>=0&&incoming.recipe.kind()==AbilityVfxGeometry.SHIELD
                    && !HerbVfxGeometry.persistent(incoming.recipe))
                particles.removeIf(old->{boolean same=old.recipe.owner()==incoming.recipe.owner()&&old.recipe.anchor()==incoming.recipe.anchor()
                        &&!HerbVfxGeometry.persistent(old.recipe)
                        &&old.recipe.variant()==incoming.recipe.variant()&&old.recipe.kind()==incoming.recipe.kind();
                    if(same)old.remove();return same;});
            if (AbilityVisualLifetime.selecting(incoming.recipe)) {
                if (particles.stream().anyMatch(old -> AbilityVisualLifetime.selecting(old.recipe)
                        && old.recipe.owner() == incoming.recipe.owner()
                        && old.recipe.started() > incoming.recipe.started())) return false;
                particles.removeIf(old -> {
                    if (!AbilityVisualLifetime.replacesSelection(incoming.recipe, old.recipe)) return false;
                    old.remove();
                    return true;
                });
            } else if(incoming.recipe.personal()&&incoming.recipe.kind()!=AbilityVfxGeometry.CANCEL)
                particles.removeIf(old->{
                    boolean boneRipple = incoming.recipe.theme()==16 && incoming.recipe.variant()==0
                            && incoming.recipe.kind()==AbilityVfxGeometry.SEAL;
                    // KehengVfx already replaces a whole path by timestamp. Neither another
                    // segment nor the landing silhouette may collapse it to one particle.
                    boolean same=old.recipe.personal()&&!KehengVfx.rewindRibbon(old.recipe)
                        &&!AbilityVisualLifetime.selecting(old.recipe)&&old.recipe.owner()==incoming.recipe.owner()
                        &&old.recipe.variant()==incoming.recipe.variant()
                        &&(!boneRipple || old.recipe.instance()==incoming.recipe.instance())
                        &&(old.recipe.kind()==incoming.recipe.kind()
                        ||((old.recipe.kind()==AbilityVfxGeometry.RETICLE||old.recipe.kind()==AbilityVfxGeometry.INVALID)
                        &&(incoming.recipe.kind()==AbilityVfxGeometry.RETICLE||incoming.recipe.kind()==AbilityVfxGeometry.INVALID)));
                    if(same)old.remove();return same;});
            if(particles.size()>=256) {
                // Reserve previews by retiring a decorative effect first.
                var disposable=particles.stream().filter(p->!p.recipe.personal()).findFirst().orElse(null);
                if(disposable==null)return false;
                disposable.remove();particles.remove(disposable);
            }
            return super.add(particle);
        }
        @Override public ParticleGroupRenderState extractRenderState(Frustum frustum,Camera camera,float partial) {
            state.clear();
            for(var particle:particles)if(particle.recipe.personal()&&frustum.isVisible(particle.getBoundingBox()))particle.extract(state,camera,partial);
            for(var particle:particles)if(!particle.recipe.personal()&&(particle.recipe.kind()==AbilityVfxGeometry.SEAL
                    ||particle.recipe.kind()==AbilityVfxGeometry.WALL||particle.recipe.kind()==AbilityVfxGeometry.CHARGE)
                    &&frustum.isVisible(particle.getBoundingBox()))particle.extract(state,camera,partial);
            for(var particle:particles)if(!particle.recipe.personal()&&particle.recipe.kind()!=AbilityVfxGeometry.SEAL
                    &&particle.recipe.kind()!=AbilityVfxGeometry.WALL&&particle.recipe.kind()!=AbilityVfxGeometry.CHARGE
                    &&frustum.isVisible(particle.getBoundingBox()))particle.extract(state,camera,partial);
            return state;
        }
    }
}
