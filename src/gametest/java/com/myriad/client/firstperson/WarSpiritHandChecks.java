package com.myriad.client.firstperson;

import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.google.gson.JsonParser;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.character.skills.chixiao.ChixiaoAudio;
import com.myriad.character.skills.chixiao.CrimsonParrySkill;
import com.myriad.character.skills.chixiao.MountainCleaveSkill;
import com.myriad.character.skills.chixiao.RendingWaveSkill;
import com.myriad.character.skills.chixiao.UnreturningLeapSkill;
import com.myriad.character.skills.chixiao.WarVfxGeometry;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.client.firstperson.hand.WarBladeValorGeometry;
import com.myriad.client.firstperson.hand.WarSpiritHandMotion;
import com.myriad.client.firstperson.hand.WarSpiritHandRig;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.CombatImpactProfile;
import com.myriad.combat.MagicBullet;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import static com.myriad.character.ability.WarSpiritHandCues.*;

public final class WarSpiritHandChecks {
    private record Actor(ServerPlayer player,String role,List<AbilityVfxPayload> cues) {
        long count(int slot,int kind) {return cues.stream().filter(p->p.variant()==slot&&p.angle()==kind).count();}
    }

    public static void run(GameTestHelper h) {
        verifyPoses(h);
        verifyChixiaoValorBladeAndAudio(h);
        verifyWarIndicators(h);
        verifySpiritIndicators(h);
        verifyWarLayers(h);
        boolean enabled=ModState.isEnabled(),training=TrainingMode.isEnabled();
        ModState.setEnabled(true);TrainingMode.setEnabled(true);
        var war=actor(h,"chixiao",24);
        var bell=actor(h,"yunsheng",42);
        var cancelled=actor(h,"yunsheng",58);
        var emptyParry=actor(h,"chixiao",72);
        var jumper=actor(h,"chixiao",86);
        var courier=actor(h,"yunsheng",100);
        var actors=List.of(war,bell,cancelled,emptyParry,jumper,courier);
        var landing=BlockPos.containing(jumper.player.position().add(0,-1,5));
        var oldLanding=h.getLevel().getBlockState(landing);
        h.getLevel().setBlockAndUpdate(landing,Blocks.STONE.defaultBlockState());
        var dummy=h.spawn(EntityTypes.PIG,new BlockPos(7,24,12));
        dummy.setNoAi(true);dummy.setNoGravity(true);
        var tether=h.spawn(EntityTypes.PIG,new BlockPos(7,42,13));
        tether.setNoAi(true);tether.setNoGravity(true);
        Runnable clean=()->{
            dummy.discard();
            tether.discard();
            h.getLevel().setBlockAndUpdate(landing,oldLanding);
            for(var a:actors){AbilityRuntime.clear(a.player);MagicBullet.clearFor(a.player.getUUID());BasicAttackSystem.clearFor(a.player.getUUID());a.player.discard();}
            ModState.setEnabled(enabled);TrainingMode.setEnabled(training);
        };
        try {
            var timer=net.minecraft.world.entity.LivingEntity.class.getDeclaredField("attackStrengthTicker");
            timer.setAccessible(true);
            dummy.setPos(war.player.position().add(0,0,1.1));
            timer.setInt(war.player,0);
            h.assertTrue(PlayerDataProvider.onPlayerAttack(war.player,dummy),"Melee callback rejects an uncharged swing");
            h.assertTrue(war.count(0,BASIC)==0,"Rejected near swing must not advance the blade combo");
            timer.setInt(war.player,200);
            war.player.attack(dummy);
            h.assertTrue(war.count(0,BASIC)==1,"One accepted melee swing advances the blade combo once");
            MagicBullet.tryFire(bell.player,bell.player.getMainHandItem());
            MagicBullet.tryFire(bell.player,bell.player.getMainHandItem());
            h.assertTrue(bell.count(0,BASIC)==1,"One spawned spirit bullet, no cue on cooldown rejection");
            tether.setPos(bell.player.position().add(0,.85,2));
            var aim=FirstGroupSkills.node(bell.role,4);
            var data=PlayerDataProvider.get(bell.player);data.setSkillLevel(aim.getId(),1);data.setMana(700);
            AbilityRuntime.request(bell.player,data,aim);AbilityRuntime.cancel(bell.player);
            h.assertTrue(bell.count(4,AIM)==1&&bell.count(4,STOP)==1&&bell.count(4,CAST)==0&&data.getMana()==700,
                    "Cancelled beacon preview has no release or mana cost");
            cast(war,2);
            h.assertTrue(war.count(2,HOLD)==1 && war.count(2,CAST)==0, "Q raises first and strikes after windup");
            cast(war,3);
            var parry=cast(war,4);parry.skill.incomingMultiplier(parry);
            cast(war,5);cast(war,7);cast(emptyParry,4);
            cast(bell,2);cast(bell,3);cast(bell,4);cast(courier,5);cast(bell,6);cast(bell,7);
            var abort=cast(cancelled,6);abort.cancelCast();
            cast(jumper,6);
            h.assertTrue(cancelled.count(6,HOLD)==1&&cancelled.count(6,STOP)==1&&cancelled.count(6,CAST)==0,"Cancelled chorus only recovers");
        } catch (Throwable e) {clean.run();throw new IllegalStateException(e);}

        boolean[] done={false};
        for(int t=1;t<=43;t++){
            int tick=t;
            h.runAfterDelay(t,()->{
                if(done[0])return;
                try {
                    if(jumper.count(6,FINISH)==0)jumper.player.setPos(jumper.player.position().add(jumper.player.getDeltaMovement()));
                    for(var a:actors)AbilityRuntime.tick(a.player);
                    if(tick!=43)return;
                    h.assertTrue(war.count(2,CAST)==1&&war.count(5,CAST)==1&&war.count(7,CAST)==1,"Distinct war release cues");
                    h.assertTrue(war.count(3,MOVE)>0&&war.count(3,FINISH)==1,"Pursuit starts and actually stops once");
                    h.assertTrue(war.count(4,FOLLOW)==1&&emptyParry.count(4,FOLLOW)==1,"Reworked E-A always follows through at brace end");
                    h.assertTrue(jumper.count(6,MOVE)>1&&jumper.count(6,FINISH)==1,"Leap lands with exactly one impact cue after flight");
                    h.assertTrue(bell.count(2,CAST)==1&&bell.count(3,CAST)==1&&bell.count(4,CAST)==1&&bell.count(7,CAST)==1,
                            "Crane, tether, beacon and shelter each release once");
                    h.assertTrue(courier.count(5,MOVE)>0&&courier.count(5,FINISH)==1,"Cloud escort applies the travel and arrival poses once");
                    h.assertTrue(bell.count(6,HOLD)>1&&bell.count(6,CAST)==1,"Actual chorus windup progress and one release");
                    for(var a:actors)for(var p:a.cues)h.assertTrue(p.valid()&&AbilityVfxGeometry.build(p,.5f,false).isEmpty(),"No presentation cue becomes a world mesh");
                    done[0]=true;clean.run();
                    System.out.println("[MYRIAD-WAR-SPIRIT-HANDS] PASS: 18 actions, shared grip, private cues, valid attacks, movement and cancellation");
                    h.succeed();
                }catch(Throwable e){done[0]=true;clean.run();throw e;}
            });
        }
    }

    private static AbilityRuntime.Cast cast(Actor actor,int index) {
        var skill=FirstGroupSkills.node(actor.role,index);
        var c=AbilityRuntime.context(actor.player,skill);
        c.point=actor.player.position().add(0,0,5);
        skill.release(c);skill.present(c);return c;
    }

    private static Actor actor(GameTestHelper h,String role,int y) {
        var p=(ServerPlayer)h.makeMockServerPlayer(GameType.SURVIVAL);
        List<AbilityVfxPayload> cues=new ArrayList<>();
        var connection=new Connection(PacketFlow.SERVERBOUND);new EmbeddedChannel(connection);
        p.connection=new ServerGamePacketListenerImpl(h.getLevel().getServer(),connection,p,
                CommonListenerCookie.createInitial(p.getGameProfile(),false)){
            @Override public void send(Packet<?> packet){
                if(packet instanceof ClientboundCustomPayloadPacket custom&&custom.payload() instanceof AbilityVfxPayload cue
                        &&cue.owner()==p.getId()&&WarSpiritHandCues.owns(cue))cues.add(cue);
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        PlayerDataProvider.get(p).setCharacterId(role);
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(7,y,11))));
        p.setNoGravity(true);p.setYRot(0);p.setXRot(0);
        var weapon=new ItemStack(role.equals("chixiao")?ModItems.CHIXIAO_BLADE.get():ModItems.YUNSHENG_BELL.get());
        weapon.set(DataComponents.UNBREAKABLE,net.minecraft.util.Unit.INSTANCE);
        p.setItemSlot(EquipmentSlot.MAINHAND,weapon);
        return new Actor(p,role,cues);
    }

    private static void verifyPoses(GameTestHelper h) {
        var crown=bellPartCenter("jade_loop_joint_2");
        var shell=bellPartCenter("cap_plate");
        for(boolean war:new boolean[]{true,false}) {
            var motion=new WarSpiritHandMotion(war);
            var hits=new HashSet<Vec3>();
            Vec3 opening=null;
            for(int i=0;i<3;i++){
                motion.cue(0,BASIC,12*i,9,13);hits.add(motion.pose(12*i+3.1).grip());
                if(i==0)opening=motion.pose(3.1).grip();
                verifyGrip(h,motion,war,12*i,crown,shell);
            }
            h.assertTrue(hits.size()==3,"Three separate attacks per role");
            motion.cue(0,BASIC,85,9,13);
            h.assertTrue(motion.pose(88.1).grip().distanceToSqr(opening)<1e-12,"Expired combo reopens with the first attack");
            var skills=new HashSet<Vec3>();
            for(int i=2;i<=7;i++){
                motion.reset();double begin=0;
                if(war&&i==2){motion.cue(i,HOLD,0,20,0);begin=4;motion.cue(i,CAST,begin,10,0);}
                else if(war&&i==3||!war&&i==5){motion.cue(i,MOVE,0,7,0);begin=2;motion.cue(i,FINISH,begin,7,0);}
                else if(war&&i==4){motion.cue(i,HOLD,0,20,0);begin=2;motion.cue(i,FOLLOW,begin,8,0);}
                else if(war&&i==6){motion.cue(i,MOVE,0,7,.8);begin=2;motion.cue(i,FINISH,begin,7,0);}
                else motion.cue(i,CAST,0,10,0);
                verifyGrip(h,motion,war,begin,crown,shell);
                var grip=motion.pose(begin+2).grip();skills.add(grip);
                h.assertTrue(grip.y<-.3&&grip.z<-.65,"Cast stays low and in front of the camera");
                motion.cancel(i,begin+3);
                var idle=new WarSpiritHandMotion(war).pose(0);
                h.assertTrue(motion.pose(begin+9).equals(idle),"Cancellation restores the idle grip");
            }
            h.assertTrue(skills.size()==6,"All six casts have their own primary movement");
        }
    }

    private static void verifyGrip(GameTestHelper h,WarSpiritHandMotion motion,boolean war,double start,Vector3f crown,Vector3f shell){
        for(boolean left:new boolean[]{true,false})for(boolean slim:new boolean[]{true,false})for(int frame=0;frame<32;frame++){
            double now=start+frame*.25;
            var pose=motion.pose(now);
            var item=WarSpiritHandRig.item(motion,now,war,left,.15f);
            var arm=WarSpiritHandRig.arm(pose,item,war,left,false,slim,.15f);
            var palm=arm.transformPosition(new Vector3f((left?1:-1)*(slim?.5f:1f)/16,8f/16,0));
            var grip=item.transformPosition(war?new Vector3f():new Vector3f(crown));
            h.assertTrue(item.determinant3x3()>.2f&&grip.distance(palm)<1e-5,
                    "Both hands and sleeve widths keep the native grip in the palm");
            if(!war)h.assertTrue(item.transformPosition(new Vector3f(shell)).y<grip.y-.20f,
                    "The shell hangs beneath the top grip throughout every pose");
        }
    }

    private static void verifyWarLayers(GameTestHelper h) {
        var forward = new Vec3(0, 0, 1);
        var cut = new AbilityVfxPayload(1, -1, 8, 2, AbilityVfxGeometry.ARC,
                Vec3.ZERO, forward, 6, 100, 8, 100, false);
        for (boolean low : new boolean[]{false, true}) {
            var mesh = AbilityVfxGeometry.build(cut, 2, low);
            var edge = mesh.stream().filter(q -> !q.reverseV() && q.material() == AbilityVfxMaterials.WAR_HD_EDGE).toList();
            h.assertTrue(edge.size() >= 10 && mesh.size() < AbilityVfxGeometry.maxQuads(cut),
                    "A complete curved edge fits the normal and reduced budgets");
            for (int i = 1; i < edge.size(); i++) {
                var before = edge.get(i - 1);
                var after = edge.get(i);
                h.assertTrue(before.endU() == after.startU() && before.b().equals(after.a())
                                && before.c().equals(after.d()), "No UV or geometry gaps between blade segments");
            }
            h.assertTrue(mesh.stream().anyMatch(q -> q.material() == AbilityVfxMaterials.WAR_HD_RIBBON
                            && q.a().horizontalDistance() < 2 && q.b().horizontalDistance() < 2),
                    "The near blade remains visible inside the Q sector");
            var brace = new AbilityVfxPayload(1, 1, 8, 4, AbilityVfxGeometry.CHARGE,
                    Vec3.ZERO, forward, 7, 100, 4, 100, false);
            var refreshed = new AbilityVfxPayload(1, 1, 8, 4, AbilityVfxGeometry.CHARGE,
                    Vec3.ZERO, forward, 7, 100, 4, 102, false);
            var warning = AbilityVfxGeometry.build(brace, 2, low);
            h.assertTrue(WarVfxGeometry.sameIndicator(brace, refreshed)
                    && warning.equals(AbilityVfxGeometry.build(refreshed, 0, low)), "Guard renewal retains phase");
            for (int sign : new int[]{-1, 1}) {
                var tip = new Vec3(sign * 1.1, .055, Math.sqrt(49 - 1.1 * 1.1));
                h.assertTrue(warning.stream().flatMap(q -> java.util.stream.Stream.of(q.a(), q.b(), q.c(), q.d()))
                        .anyMatch(vertex -> vertex.distanceTo(tip) < .05), "Guard rails meet the seven-block arc");
            }
        }
        var landing = new AbilityVfxPayload(1, -1, 8, 6, AbilityVfxGeometry.SEAL, Vec3.ZERO, Vec3.ZERO, 4.5f, 359, 4, 1, false);
        var fill = new AbilityVfxPayload(1, -1, 8, 6, AbilityVfxGeometry.SEAL, Vec3.ZERO, Vec3.ZERO, 2, 358, 4, 1, false);
        var stop = new AbilityVfxPayload(1, -1, 8, 6, AbilityVfxGeometry.SEAL, Vec3.ZERO, Vec3.ZERO, 0, 359, 4, 2, false);
        h.assertTrue(WarVfxGeometry.sameIndicator(landing, stop) && !WarVfxGeometry.sameIndicator(fill, stop)
                && WarVfxGeometry.clearsIndicator(stop) && AbilityVfxGeometry.build(stop, 0, false).isEmpty(),
                "Leap warning and progress retire separately without flashing on cancellation");
        var flight = new AbilityVfxPayload(1, -1, 8, 5, AbilityVfxGeometry.FLIGHT, Vec3.ZERO, forward, .22f, 0, 3, 1, false, 7);
        var wake = WarVfxGeometry.wakeForFlight(flight);
        h.assertTrue(wake != null && wake.instance() == 0 && WarVfxGeometry.wakeForFlight(wake) == null
                && AbilityVfxGeometry.build(wake, wake.life(), false).isEmpty(), "Short planar wave wake expires independently");
        var trail = AbilityVfxGeometry.build(wake, 1, false);
        h.assertTrue(!trail.isEmpty() && trail.stream().noneMatch(q -> q.material() == AbilityVfxMaterials.WAR_HD_WAVE_MODEL)
                && trail.stream().flatMap(q -> java.util.stream.Stream.of(q.a(), q.b(), q.c(), q.d()))
                        .allMatch(v -> v.z >= 0 && v.z <= 1), "No extrapolation beyond the intercepted flight segment");
    }

    /** Check the wire signals at both detail levels, independent of the user's particle setting. */
    private static void verifySpiritIndicators(GameTestHelper h) {
        Vec3 forward = new Vec3(0, 0, 1);
        var main = new AbilityVfxPayload(1, -1, 9, 2, AbilityVfxGeometry.FLIGHT, Vec3.ZERO, forward, .22f, 0, 3, 1, false, 1);
        var mirror = new AbilityVfxPayload(1, -1, 9, 2, AbilityVfxGeometry.FLIGHT, Vec3.ZERO, forward, .22f, 21, 3, 1, false, 2);
        var silence = new AbilityVfxPayload(1, 2, 9, 2, AbilityVfxGeometry.BURST, Vec3.ZERO, forward, 1.35f, 24, 12, 1, false);
        var slow = new AbilityVfxPayload(1, 2, 9, 2, AbilityVfxGeometry.BURST, Vec3.ZERO, forward, 1.35f, 25, 12, 1, false);
        var field = new AbilityVfxPayload(1, -1, 9, 6, AbilityVfxGeometry.SEAL, Vec3.ZERO, forward, 5.5f, 360, 80, 1, false);
        var following = new AbilityVfxPayload(1, 2, 9, 6, AbilityVfxGeometry.SEAL, Vec3.ZERO, forward, 5.5f, 31, 4, 1, false);
        for (boolean low : new boolean[]{false, true}) {
            for (var cue : List.of(main, mirror, silence, slow, field, following)) {
                var mesh = AbilityVfxGeometry.build(cue, 1, low);
                h.assertTrue(!mesh.isEmpty() && mesh.size() <= AbilityVfxGeometry.maxQuads(cue)
                        && AbilityVfxGeometry.build(cue, cue.life(), low).isEmpty(), "Visible, bounded, expires: " + cue.angle());
            }
            long solid = craneFaces(main, low), hollow = craneFaces(mirror, low);
            h.assertTrue(solid > hollow && hollow > 0, "Mirror keeps a closed crane body with open wing folds");
            h.assertTrue(AbilityVfxGeometry.build(silence, 6, low).stream().anyMatch(q -> q.a().y > .85)
                    && AbilityVfxGeometry.build(slow, 6, low).stream().allMatch(q -> q.a().y < .5),
                    "Silence clasp stays high, substitute slow stays near the ground");
            h.assertTrue(AbilityVfxGeometry.build(field, 1, low).stream().anyMatch(q -> q.material() == AbilityVfxMaterials.SPIRIT_HD_RIM)
                    && AbilityVfxGeometry.build(following, 1, low).stream().noneMatch(q -> q.material() == AbilityVfxMaterials.SPIRIT_HD_RIM),
                    "Only the fixed field has a solid rim");
        }
    }

    private static long craneFaces(AbilityVfxPayload cue, boolean low) {
        return AbilityVfxGeometry.build(cue, 1, low).stream()
                .filter(q -> q.material() == AbilityVfxMaterials.SPIRIT_HD_CRANE_MODEL).count();
    }

    private static void verifyWarIndicators(GameTestHelper h) {
        AbilityVfxPayload previous = null;
        for (int left = 4; left >= 0; left--) {
            var mark = new AbilityVfxPayload(1, 1, 8, 7, AbilityVfxGeometry.SEAL,
                    Vec3.ZERO, new Vec3(0, 0, 1), .62f, left, 8, 5L * (4 - left), false);
            h.assertTrue(WarVfxGeometry.indicator(mark)
                    && WarVfxGeometry.build(mark, 0, false).size() == left * 2, "Zero marks remove all geometry");
            if (previous != null) {
                h.assertTrue(WarVfxGeometry.sameIndicator(mark, previous), "New count replaces live marks");
            }
            previous = mark;
        }
        var dust = new AbilityVfxPayload(1, 1, 8, 0, AbilityVfxGeometry.SHIELD, Vec3.ZERO,
                new Vec3(0, 0, 1), .55f, WarVfxGeometry.VALOR_DUST, 6, 1, false);
        h.assertTrue(!AbilityVfxGeometry.build(dust, .5f, false).isEmpty()
                && AbilityVfxGeometry.build(dust, .5f, true).isEmpty(), "Reduced motion omits decorative dust");
        var warning = new AbilityVfxPayload(1, 1, 8, 2, AbilityVfxGeometry.CHARGE, Vec3.ZERO,
                new Vec3(0, 0, 1), 6, 100, 2, 1, false);
        h.assertTrue(WarVfxGeometry.indicator(warning) && !WarVfxGeometry.sameIndicator(warning, previous)
                && !WarVfxGeometry.sameIndicator(dust, previous), "Q and dust never retire War Blade marks");
        var edge = AbilityVfxGeometry.build(warning, .5f, true);
        for (int side : new int[]{-1, 1}) {
            double yaw = Math.toRadians(side * 50);
            Vec3 tip = new Vec3(6 * Math.sin(yaw), .055, 6 * Math.cos(yaw));
            h.assertTrue(edge.stream().flatMap(q -> java.util.stream.Stream.of(q.a(), q.b(), q.c(), q.d()))
                            .anyMatch(vertex -> vertex.distanceTo(tip) < .08),
                    "Reduced Q retains both 6-block cone boundaries");
        }
        int[] tiers = {0, 49, 50, 99, 100};
        for (int i = 0; i < tiers.length; i++) {
            int flags = EnemyHealthPayload.IMMUNE | EnemyHealthPayload.inlayFlags(ChixiaoValor.inlaySegments(tiers[i]));
            var sample = new EnemyHealthPayload.Entry(1, java.util.UUID.randomUUID(), 100, 100, false, 0,
                    EnemyHealthPayload.Controls.NONE, EnemyHealthPayload.Kind.HERO, 1,
                    EnemyHealthPayload.Resource.MANA, 43, flags);
            h.assertTrue(sample.inlays() == i && sample.percent() == 43 && sample.has(EnemyHealthPayload.IMMUNE)
                    && WarBladeValorGeometry.segments(new org.joml.Matrix4f(), i, 0, true)
                    .equals(WarBladeValorGeometry.mesh(new org.joml.Matrix4f(), tiers[i], 0, true)),
                    "Public inlays match first person without replacing mana or status bits");
        }
        verifyWarInspect(h);
    }

    private static void verifyWarInspect(GameTestHelper h) {
        var dao = new WarSpiritHandMotion(true);
        var idle = WarSpiritHandRig.item(dao, 0, true, false, 0);
        h.assertTrue(dao.inspect(10.0) && dao.inspecting(10.0), "Chixiao inspect starts when idle");
        h.assertTrue(!dao.inspect(15.0), "Duplicate Chixiao inspect ignored while active");
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(WarSpiritHandMotion.WAR_INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 10.0 + WarSpiritHandMotion.WAR_INSPECT_DURATION * i / steps;
                var right = WarSpiritHandRig.item(dao, t, true, false, 0);
                var left = WarSpiritHandRig.item(dao, t, true, true, 0);
                h.assertTrue(right.isFinite() && left.isFinite() && right.determinant() > 0 && left.determinant() > 0,
                        "Chixiao inspect finite and positive-handed at fps=" + fps);
                var rg = right.getTranslation(new Vector3f());
                var lg = left.getTranslation(new Vector3f());
                h.assertTrue(Math.abs(rg.x + lg.x) < 1e-5f && Math.abs(rg.y - lg.y) < 1e-5f && Math.abs(rg.z - lg.z) < 1e-5f,
                        "Chixiao inspect bilateral grip mirror");
                var rt = right.transformPosition(new Vector3f(0, 1.474f, 0));
                var lt = left.transformPosition(new Vector3f(0, 1.474f, 0));
                h.assertTrue(Math.abs(rt.x + lt.x) < 1e-4f && Math.abs(rt.y - lt.y) < 1e-4f && Math.abs(rt.z - lt.z) < 1e-4f,
                        "Chixiao inspect bilateral tip mirror");
                h.assertTrue(rg.z <= -.25f && rt.z < -.10f, "Chixiao inspect clears near plane");
                h.assertTrue(right.equals(WarSpiritHandRig.item(dao, t, true, false, 0), 1e-6f),
                        "Chixiao inspect single-frame idempotence");
            }
        }
        h.assertTrue(!dao.inspecting(10.0 + WarSpiritHandMotion.WAR_INSPECT_DURATION)
                && WarSpiritHandRig.item(dao, 10.0 + WarSpiritHandMotion.WAR_INSPECT_DURATION, true, false, 0).equals(idle, 1e-5f),
                "Chixiao inspect returns cleanly to idle");
        dao.inspect(100.0);
        var before = WarSpiritHandRig.item(dao, 120.0, true, false, 0);
        dao.cue(0, BASIC, 120.0, 9, 13);
        h.assertTrue(!dao.inspecting(120.0) && WarSpiritHandRig.item(dao, 120.0, true, false, 0).equals(before, 1e-4f),
                "Chixiao attack interrupts inspect continuously");
        dao.reset();
        dao.inspect(200.0);
        var cancelStart = dao.pose(218.0);
        dao.cancelInspect(218.0);
        h.assertTrue(dao.pose(218.0).equals(cancelStart) && WarSpiritHandRig.item(dao, 224.0, true, false, 0).equals(idle, 1e-5f),
                "Chixiao inspect cancel blends cleanly to idle");

        // Yunsheng bell uses its own distinct "Listen & Call Crane" inspect trajectory.
        var bell = new WarSpiritHandMotion(false);
        var bellIdle = WarSpiritHandRig.item(bell, 0, false, false, 0);
        h.assertTrue(bell.inspectDuration() != dao.inspectDuration(), "Yunsheng inspect has distinct duration from Chixiao");
        h.assertTrue(bell.inspect(10.0) && bell.inspecting(10.0), "Yunsheng bell inspect starts when idle");
        h.assertTrue(!bell.inspect(15.0), "Duplicate Yunsheng inspect ignored while active");
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(WarSpiritHandMotion.SPIRIT_INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 10.0 + WarSpiritHandMotion.SPIRIT_INSPECT_DURATION * i / steps;
                var right = WarSpiritHandRig.item(bell, t, false, false, 0);
                var left = WarSpiritHandRig.item(bell, t, false, true, 0);
                h.assertTrue(right.isFinite() && left.isFinite() && right.determinant() > 0 && left.determinant() > 0,
                        "Yunsheng inspect finite and positive-handed at fps=" + fps);
                var rg = right.transformPosition((7.8025f - 8f) / 16f, (30.12f - 8f) / 16f, 0f, new Vector3f());
                var lg = left.transformPosition((7.8025f - 8f) / 16f, (30.12f - 8f) / 16f, 0f, new Vector3f());
                h.assertTrue(Math.abs(rg.x + lg.x) < 1e-4f && Math.abs(rg.y - lg.y) < 1e-4f && Math.abs(rg.z - lg.z) < 1e-4f,
                        "Yunsheng inspect bilateral grip mirror");
                var rt = right.transformPosition(new Vector3f(0, 0.45f, 0));
                h.assertTrue(rg.z <= -.25f && rt.z < -.10f, "Yunsheng inspect clears near plane");
                h.assertTrue(right.equals(WarSpiritHandRig.item(bell, t, false, false, 0), 1e-6f),
                        "Yunsheng inspect single-frame idempotence");
            }
        }
        var bloom = WarSpiritHandRig.spiritInspectBloom(
                WarSpiritHandRig.item(bell, 35.0, false, false, 0), 0.40, 35.0, false);
        var bloomReduced = WarSpiritHandRig.spiritInspectBloom(
                WarSpiritHandRig.item(bell, 35.0, false, false, 0), 0.40, 35.0, true);
        h.assertTrue(!bloom.isEmpty() && bloom.size() > bloomReduced.size() && !bloomReduced.isEmpty(),
                "Yunsheng inspect bloom produces finite reduced & full geometry");
        h.assertTrue(!bell.inspecting(10.0 + WarSpiritHandMotion.SPIRIT_INSPECT_DURATION)
                && WarSpiritHandRig.item(bell, 10.0 + WarSpiritHandMotion.SPIRIT_INSPECT_DURATION, false, false, 0).equals(bellIdle, 1e-5f),
                "Yunsheng inspect returns cleanly to idle");
        bell.inspect(100.0);
        var bellBefore = WarSpiritHandRig.item(bell, 118.0, false, false, 0);
        bell.cue(0, BASIC, 118.0, 9, 13);
        h.assertTrue(!bell.inspecting(118.0) && WarSpiritHandRig.item(bell, 118.0, false, false, 0).equals(bellBefore, 1e-4f),
                "Yunsheng attack interrupts inspect continuously");
        bell.reset();
        bell.inspect(200.0);
        var bellCancelStart = bell.pose(216.0);
        bell.cancelInspect(216.0);
        h.assertTrue(bell.pose(216.0).equals(bellCancelStart)
                && WarSpiritHandRig.item(bell, 222.0, false, false, 0).equals(bellIdle, 1e-5f),
                "Yunsheng inspect cancel blends cleanly to idle");
    }

    private static void verifyChixiaoValorBladeAndAudio(GameTestHelper h) {
        // Seam C: Audio routing contract (empty swing low-freq whoosh, shield hard clang, flesh heavy thud).
        h.assertTrue(ChixiaoAudio.SWING_PITCH < 0.85f && ChixiaoAudio.SWING_VOLUME > 0f,
                "Chixiao empty swing uses a low-frequency wind whoosh");
        h.assertTrue(CombatImpactProfile.choose(CharacterType.CHIXIAO, 0, false, false, true) == CombatImpactProfile.SHIELD,
                "Chixiao plain shield hit routes to SHIELD impact profile");
        h.assertTrue(CombatImpactProfile.choose(CharacterType.CHIXIAO, 0, false, false, false) == CombatImpactProfile.BLUNT,
                "Chixiao flesh hit routes to BLUNT impact profile");

        // Seam C: Q shatter VFX separates crack-only partial shatter from shard-burst full break.
        var crackPayload = new AbilityVfxPayload(1, -1, 8, 2, AbilityVfxGeometry.BURST,
                new Vec3(0, 1, 0), new Vec3(0, 1, 1), 0.72f, MountainCleaveSkill.SHATTER_CRACK_ANGLE, 7, 1L, false);
        var breakPayload = new AbilityVfxPayload(1, -1, 8, 2, AbilityVfxGeometry.BURST,
                new Vec3(0, 1, 0), new Vec3(0, 1, 1), 1.05f, MountainCleaveSkill.SHATTER_BREAK_ANGLE, 10, 1L, false);
        var crackQuads = WarVfxGeometry.build(crackPayload, 0.2f, false);
        var breakQuads = WarVfxGeometry.build(breakPayload, 0.2f, false);
        var breakReduced = WarVfxGeometry.build(breakPayload, 0.2f, true);
        h.assertTrue(!crackQuads.isEmpty() && crackQuads.stream().noneMatch(q -> q.material() == AbilityVfxMaterials.WAR_HD_FLAKES),
                "Partial shatter renders crack sigils without full-break shards");
        h.assertTrue(breakQuads.stream().anyMatch(q -> q.material() == AbilityVfxMaterials.WAR_HD_FLAKES),
                "Full shield break renders shard flakes");
        h.assertTrue(breakReduced.size() <= breakQuads.size(), "Reduced motion simplifies full-break shard count");

        // Seam D: E-A sweetspot beam matches 2.2b (half-width 1.1) and separates stunned vs non-stunned control line.
        var sweetPlain = new AbilityVfxPayload(1, -1, 8, 4, AbilityVfxGeometry.BEAM,
                new Vec3(0, 0.35, 0), new Vec3(0, 0.35, 7), (float) CrimsonParrySkill.SWEETSPOT_HALF_WIDTH,
                CrimsonParrySkill.SWEETSPOT_ANGLE, 6, 1L, false);
        var sweetStun = new AbilityVfxPayload(1, -1, 8, 4, AbilityVfxGeometry.BEAM,
                new Vec3(0, 0.35, 0), new Vec3(0, 0.35, 7), (float) CrimsonParrySkill.SWEETSPOT_HALF_WIDTH,
                CrimsonParrySkill.SWEETSPOT_STUN_ANGLE, 6, 1L, false);
        var plainQuads = WarVfxGeometry.build(sweetPlain, 0.2f, false);
        var stunQuads = WarVfxGeometry.build(sweetStun, 0.2f, false);
        double plainSpanX = plainQuads.stream()
                .flatMap(q -> java.util.stream.Stream.of(q.a().x, q.b().x, q.c().x, q.d().x))
                .mapToDouble(Double::doubleValue).max().orElse(0.0)
                - plainQuads.stream()
                .flatMap(q -> java.util.stream.Stream.of(q.a().x, q.b().x, q.c().x, q.d().x))
                .mapToDouble(Double::doubleValue).min().orElse(0.0);
        h.assertTrue(plainSpanX >= 2.15 && plainSpanX <= 2.65,
                "E-A sweetspot beam spans ~2.2b width: spanX=" + plainSpanX);
        boolean plainHasIvory = plainQuads.stream().anyMatch(q -> (q.color() & 0xFFFFFF) == 0xFFF5DF);
        boolean stunHasIvory = stunQuads.stream().anyMatch(q -> (q.color() & 0xFFFFFF) == 0xFFF5DF);
        h.assertTrue(!plainHasIvory && stunHasIvory,
                "Only stunned E-A sweetspot shows ivory control line (plain=" + plainHasIvory + " stun=" + stunHasIvory + ")");

        // Seam D: E-B wave front clearly differentiates low, half, and full Valor tiers, and sunder mark renders sigil.
        var waveLow = WarVfxGeometry.build(new AbilityVfxPayload(1, -1, 8, 5, AbilityVfxGeometry.ARC,
                new Vec3(0, 0.65, 0), new Vec3(0, 0.65, 1), 3.0f, RendingWaveSkill.WAVE_LOW_ANGLE, 8, 1L, false), 0.2f, false);
        var waveHalf = WarVfxGeometry.build(new AbilityVfxPayload(1, -1, 8, 5, AbilityVfxGeometry.ARC,
                new Vec3(0, 0.65, 0), new Vec3(0, 0.65, 1), 3.0f, RendingWaveSkill.WAVE_HALF_ANGLE, 8, 1L, false), 0.2f, false);
        var waveFull = WarVfxGeometry.build(new AbilityVfxPayload(1, -1, 8, 5, AbilityVfxGeometry.ARC,
                new Vec3(0, 0.65, 0), new Vec3(0, 0.65, 1), 3.0f, RendingWaveSkill.WAVE_FULL_ANGLE, 8, 1L, false), 0.2f, false);
        h.assertTrue(!waveLow.isEmpty() && waveHalf.size() > waveLow.size() && waveFull.size() > waveHalf.size(),
                "E-B wave front scales visibly low<half<full: " + waveLow.size() + "/" + waveHalf.size() + "/" + waveFull.size());
        var sunderQuads = WarVfxGeometry.build(new AbilityVfxPayload(1, -1, 8, 5, AbilityVfxGeometry.SEAL,
                new Vec3(0, 0.8, 0), new Vec3(0, 0.8, 1), 0.65f, RendingWaveSkill.SUNDER_MARK_ANGLE, 14, 1L, false), 0.2f, false);
        var sunderReduced = WarVfxGeometry.build(new AbilityVfxPayload(1, -1, 8, 5, AbilityVfxGeometry.SEAL,
                new Vec3(0, 0.8, 0), new Vec3(0, 0.8, 1), 0.65f, RendingWaveSkill.SUNDER_MARK_ANGLE, 14, 1L, false), 0.2f, true);
        h.assertTrue(sunderQuads.stream().anyMatch(q -> q.material() == AbilityVfxMaterials.WAR_HD_SIGIL),
                "E-B sunder mark renders WAR_HD_SIGIL");
        h.assertTrue(sunderReduced.size() <= sunderQuads.size(),
                "Reduced motion keeps E-B sunder mark compact");

        // Seam E: U-A execute burst & recast-ready seal, and U-B exact 4->3->2->1 cleave ticks.
        var execQuads = WarVfxGeometry.build(new AbilityVfxPayload(1, -1, 8, 6, AbilityVfxGeometry.BURST,
                new Vec3(0, 0.8, 0), new Vec3(0, 0.8, 1), 1.2f, UnreturningLeapSkill.EXECUTE_HIT_ANGLE, 10, 1L, false), 0.2f, false);
        h.assertTrue(!execQuads.isEmpty() && execQuads.stream().anyMatch(q -> (q.color() & 0xFFFFFF) == 0xFFF5DF),
                "U-A execute hit burst highlights with ivory lethal accent");
        var recastQuads = WarVfxGeometry.build(new AbilityVfxPayload(1, -1, 8, 6, AbilityVfxGeometry.SEAL,
                new Vec3(0, 0.8, 0), new Vec3(0, 0.8, 1), 1.2f, UnreturningLeapSkill.RECAST_READY_ANGLE, 16, 1L, false), 0.2f, false);
        var recastReduced = WarVfxGeometry.build(new AbilityVfxPayload(1, -1, 8, 6, AbilityVfxGeometry.SEAL,
                new Vec3(0, 0.8, 0), new Vec3(0, 0.8, 1), 1.2f, UnreturningLeapSkill.RECAST_READY_ANGLE, 16, 1L, false), 0.2f, true);
        h.assertTrue(recastQuads.stream().anyMatch(q -> q.material() == AbilityVfxMaterials.WAR_HD_SIGIL),
                "U-A recast-ready seal renders WAR_HD_SIGIL");
        h.assertTrue(recastReduced.size() <= recastQuads.size(), "Reduced motion simplifies U-A recast-ready seal");

        int[] tickCounts = new int[5];
        for (int marks = 1; marks <= 4; marks++) {
            var tickQuads = WarVfxGeometry.build(new AbilityVfxPayload(1, 1, 8, 7, AbilityVfxGeometry.SEAL,
                    new Vec3(0, 0, 0), new Vec3(0, 0, 1), 0.62f, marks, 7, 1L, false), 0.2f, false);
            tickCounts[marks] = (int) tickQuads.stream().filter(q -> q.material() == AbilityVfxMaterials.WAR_HD_SIGIL).count();
        }
        // Each double-sided sigil frame emits 2 quads (front + back), so 1..4 ticks produce 2/4/6/8 quads.
        h.assertTrue(tickCounts[1] == 2 && tickCounts[2] == 4 && tickCounts[3] == 6 && tickCounts[4] == 8,
                "U-B cleave seal renders exact 1/2/3/4 ticks (double-sided quads 2/4/6/8): "
                        + tickCounts[1] + "/" + tickCounts[2] + "/" + tickCounts[3] + "/" + tickCounts[4]);

        // Seam B: Segmented gold spine inlay driven by exact server Valor thresholds (0, 49, 50, 99, 100).
        var identity = new org.joml.Matrix4f();
        var q0 = WarBladeValorGeometry.mesh(identity, 0, 1.0, false);
        var q49 = WarBladeValorGeometry.mesh(identity, 49, 1.0, false);
        var q50 = WarBladeValorGeometry.mesh(identity, 50, 1.0, false);
        var q99 = WarBladeValorGeometry.mesh(identity, 99, 1.0, false);
        var q100 = WarBladeValorGeometry.mesh(identity, 100, 1.0, false);
        h.assertTrue(q0.isEmpty(), "0 Valor shows no glowing gold spine inlay");
        h.assertTrue(!q49.isEmpty() && q49.size() < q50.size(), "49 Valor stays below half-empowered inlays");
        h.assertTrue(!WarBladeValorGeometry.hasFullSpineLine(q49), "49 Valor has no full spine line");
        h.assertTrue(!WarBladeValorGeometry.hasFullSpineLine(q50), "50 Valor keeps a visible half-threshold gap");
        h.assertTrue(!WarBladeValorGeometry.hasFullSpineLine(q99), "99 Valor keeps an unclosed gap before full Valor");
        h.assertTrue(q99.size() > q50.size(), "99 Valor illuminates more segments than 50 Valor");
        h.assertTrue(WarBladeValorGeometry.hasFullSpineLine(q100), "100 Valor closes into a single full spine line");
        h.assertTrue(q100.size() > q99.size(), "100 Valor adds the linking spine line over 99 Valor");

        // Reduced motion disables dynamic pulsing (identical quads across ticks).
        var rA = WarBladeValorGeometry.mesh(identity, 100, 0.0, true);
        var rB = WarBladeValorGeometry.mesh(identity, 100, 37.5, true);
        h.assertTrue(rA.size() == rB.size(), "Reduced motion keeps spine inlay quad count stable");
        for (int i = 0; i < rA.size(); i++) {
            h.assertTrue(Math.abs(rA.get(i).alpha() - rB.get(i).alpha()) < 1e-6f,
                    "Reduced motion disables spine inlay pulsing");
        }

        // All spine quads stay strictly on the back/spine side (never covering the silver cutting edge at +X).
        for (var q : q100) {
            for (var v : new Vec3[]{q.a(), q.b(), q.c(), q.d()}) {
                h.assertTrue(Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z),
                        "Spine inlay vertex must be finite");
                h.assertTrue(v.x < 0.03, "Spine inlay must not cover the outer silver cutting edge: x=" + v.x);
            }
        }

        // Continuity across 30/60/120 fps sampling for Chixiao's 3-hit heavy dao combo.
        var motion = new WarSpiritHandMotion(true);
        for (int fps : new int[]{30, 60, 120}) {
            double step = 20.0 / fps;
            motion.reset();
            for (int hit = 0; hit < 3; hit++) {
                double start = hit * 10.0;
                motion.cue(0, BASIC, start, 9, 13);
                Vec3 prev = null;
                for (double now = start; now < start + 9.0; now += step) {
                    var item = WarSpiritHandRig.item(motion, now, true, false, 0f);
                    var pos = item.transformPosition(new Vector3f());
                    h.assertTrue(Float.isFinite(pos.x) && Float.isFinite(pos.y) && Float.isFinite(pos.z),
                            "Heavy dao grip matrix must stay finite at " + fps + "fps");
                    h.assertTrue(pos.z < -0.25f, "Heavy dao must stay clear of near clipping plane: z=" + pos.z);
                    Vec3 cur = new Vec3(pos.x, pos.y, pos.z);
                    if (prev != null) {
                        h.assertTrue(cur.distanceTo(prev) < 0.65,
                                "Heavy dao stroke must stay continuous at " + fps + "fps: jump=" + cur.distanceTo(prev));
                    }
                    prev = cur;
                }
            }
        }
    }

    private static Vector3f bellPartCenter(String name){
        try(var file=WarSpiritHandChecks.class.getResourceAsStream("/assets/myriad/models/item/yunsheng_bell.json")){
            var elements=JsonParser.parseReader(new InputStreamReader(file,StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("elements");
            for(var element:elements){
                var e=element.getAsJsonObject();if(!name.equals(e.get("name").getAsString()))continue;
                var min=e.getAsJsonArray("from");var max=e.getAsJsonArray("to");
                return new Vector3f((min.get(0).getAsFloat()+max.get(0).getAsFloat()-16)/32,
                        (min.get(1).getAsFloat()+max.get(1).getAsFloat()-16)/32,
                        (min.get(2).getAsFloat()+max.get(2).getAsFloat()-16)/32);
            }
        }catch(IOException e){throw new IllegalStateException(e);}
        throw new IllegalStateException("Missing bell model part: "+name);
    }
}
