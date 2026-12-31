package com.myriad.character.skills.qinuo;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.combat.DamageCalc;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.player.PlayerDataProvider;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.ModState;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.*;
import com.myriad.registry.ModItems;
import io.netty.buffer.Unpooled;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.skills.qinuo.OrbitRules.*;

public final class QinuoChecks {
    private QinuoChecks() {}
    private static void verifyDronePose(GameTestHelper h) {
        var body = new net.minecraft.world.phys.AABB(4.2,65,10.4,4.8,66.8,11);
        var core = new Vec3(4.5,66.4667,10.7617);
        h.assertTrue(!OrbitPose.renderOperator(body,core)
                && !OrbitPose.renderOperator(body,core.add(.36,0,0))
                && OrbitPose.renderOperator(body,core.add(0,0,1))
                && OrbitPose.renderOperator(body,core.add(0,1,-4)),
                "Cull only the intersected operator, retain the operator at remote cameras");
        var origin=new Vec3(8,66,12);
        var look=new Vec3(0,0,1);
        for (int side=0;side<2;side++) {
            var follow=new AbilityVfxPayload(42,42,17,3,AbilityVfxGeometry.PILLAR,
                    origin,origin,.52f,side,7,1,false);
            for (int i=0;i<=12;i++) {
                float t=i/12f;
                Vec3 eye=origin.add(t*2,t*.15,0);
                var pose=OrbitPose.sample(follow,null,eye,t*90,look,t);
                Vec3 offset=pose.from().subtract(eye);
                h.assertTrue(Math.abs(offset.horizontalDistance()-.84)<1e-5 && Math.abs(offset.y-.26)<1e-5
                        && pose.to().subtract(pose.from()).distanceTo(look)<1e-5,"Shoulder follows each frame");
                if (i==0) h.assertTrue((side==0?1:-1)*offset.x>.83,"Correct shoulder");
                if (i==12) h.assertTrue((side==0?1:-1)*offset.z>.83,"Quarter turn");
            }
            var flight=new AbilityVfxPayload(42,-1,17,3,AbilityVfxGeometry.PILLAR,
                    origin,origin.add(look),.52f,side,4,2,false);
            var next=new AbilityVfxPayload(42,-1,17,3,AbilityVfxGeometry.PILLAR,
                    origin.add(look),origin.add(look.scale(2)),.52f,side,4,3,false);
            var placed=new AbilityVfxPayload(42,-1,17,3,AbilityVfxGeometry.PILLAR,
                    origin,origin.add(look),.72f,side,7,6,false);
            h.assertTrue(OrbitPose.same(follow,flight) && OrbitPose.same(flight,placed),"One model across phases");
            h.assertTrue(OrbitPose.sample(next,flight,Vec3.ZERO,0,look,.5f).from().distanceTo(origin.add(0,0,.5))<1e-6,
                    "Interpolate consecutive server positions");
            h.assertTrue(OrbitPose.sample(placed,next,Vec3.ZERO,90,look,.5f).from().equals(origin),"Placed cannons stay in world space");
            var other=new AbilityVfxPayload(42,42,17,3,AbilityVfxGeometry.PILLAR,origin,origin,.52f,1-side,7,3,false);
            h.assertTrue(!OrbitPose.same(follow,other),"Left and right may coexist");
            var near=OrbitGeometry.build(placed,1.25f,false);
            var far=OrbitGeometry.build(placed,1.25f,true);
            h.assertTrue(near.size()>far.size() && far.size()>120 && near.size()<=AbilityVfxGeometry.maxQuads(placed)
                    && far.size()<=384,"Full and reduced meshes fit their render budgets");
        }
    }

    private static void verifyLastHit(GameTestHelper h, net.minecraft.server.level.ServerPlayer shooter) {
        var target = ShuoChecks.player(h, shooter.position().add(0, 0, 2), new ArrayList<>());
        var players = shooter.level().getServer().getPlayerList().getPlayersByUUID();
        players.put(shooter.getUUID(), shooter);
        shooter.level().addNewPlayer(target);
        var crit = shooter.getAttribute(com.myriad.registry.ModAttributes.CRIT_CHANCE);
        double original = crit.getBaseValue();
        try {
            crit.setBaseValue(0);
            target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1000);
            for (var gun : Gun.values()) {
                var s = QinuoState.of(shooter);
                for (int side = 0; side < 2; side++) {
                    if ((gun.ordinal() & (1 << side)) != 0) s.guns[side].phase = Drone.Phase.PLACED;
                }
                for (boolean perfect : new boolean[]{false, true}) {
                    if (perfect) {
                        s.mag.begin(gun);
                        s.mag.advance(gun.perfect - 1);
                        h.assertTrue(s.mag.attempt(), "Perfect reload window");
                        s.mag.advance(1);
                    }
                    target.setHealth(1000);
                    int units = s.mag.units();
                    float predicted = com.myriad.combat.LastHitEstimate.damage(shooter, target);
                    h.assertTrue(predicted > 0 && predicted == com.myriad.combat.LastHitEstimate.damage(shooter, target)
                                    && s.mag.units() == units, "Preview cannot spend ammunition or the reload bonus");
                    s.lastAttack = -1;
                    s.recovery = 0;
                    QinuoState.input(shooter, new QinuoInputPayload(s.sequence, 5));
                    var shot = s.shots.getLast();
                    shot.step();
                    float loss = 1000 - target.getHealth();
                    h.assertTrue(Math.abs(loss - predicted) < .001 && s.mag.units() == units - gun.cost(),
                            gun + " perfect=" + perfect + " predicted " + predicted + " actual " + loss);
                }
                QinuoState.clear(shooter);
            }
        } finally {
            crit.setBaseValue(original);
            QinuoState.clear(shooter);
            players.remove(shooter.getUUID(), shooter);
            shooter.level().removePlayerImmediately(target, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        }
    }

    private static void verifyDevices(GameTestHelper h, QinuoState s) {
        var owner = ShuoChecks.player(h, s.p.position().add(6, 0, 0), new ArrayList<>());
        var builder = ShuoChecks.player(h, s.p.position().add(-6, 0, 0), new ArrayList<>());
        var players = s.level.getServer().getPlayerList().getPlayersByUUID();
        players.put(builder.getUUID(), builder);
        PlayerDataProvider.get(builder).setCharacterId("rivet");
        AbilityRuntime.context(builder, FirstGroupSkills.node("rivet", 3));
        players.put(owner.getUUID(), owner);
        players.put(s.p.getUUID(), s.p);
        var at = s.p.position().add(0, 0, 2);
        var aim = new Vec3(0, 0, 1);
        try {
            for (Gun gun : Gun.values()) {
                PlayerDataProvider.get(owner).setCharacterId("yike");
                var prism = RefractionPrisms.spawn(AbilityRuntime.context(owner, FirstGroupSkills.node("yike", 3)), at, aim);
                h.assertTrue(prism != null, "spawn hostile prism");
                for (int i = 1; i <= gun.shots * 2; i++) {
                    OrbitShot.fire(s, s.context(2), s.p.getEyePosition(), aim, gun.range, gun.scale, 1,
                            gun.weight(), null, null);
                    var shot = s.shots.removeLast();
                    h.assertTrue(!shot.step(), "even fractional contacts stop on the prism");
                    shot.close();
                    h.assertTrue(prism.hitsTaken() == i / gun.shots, gun + " prism hit " + i);
                }
                h.assertTrue(RefractionPrisms.count(owner) == 0, gun + " breaks prism in two attack cycles");
                var wall = RivetBarricades.spawn(builder, at, aim, s.now() + 100);
                var id = UUID.randomUUID();
                var eye = s.p.getEyePosition();
                for (int repeat = 0; repeat < 3; repeat++)
                    RivetBarricades.onBasicSegment(s.p, eye, eye.add(aim.scale(3)), .1, id, .5);
                h.assertTrue(wall.remainingHits() == 3, "duplicate contacts do not spend another half hit");
                RivetBarricades.refreshDurability(builder);
                for (int i = 1; i <= gun.shots * 3; i++) {
                    OrbitShot.fire(s, s.context(2), s.p.getEyePosition(), aim, gun.range, gun.scale, 1,
                            gun.weight(), null, null);
                    var shot = s.shots.removeLast();
                    h.assertTrue(!shot.step(), "wall blocks " + gun + " round " + i);
                    shot.close();
                    h.assertTrue(wall.hitsTaken() == i / gun.shots, gun + " wall hit " + i);
                }
                h.assertTrue(RivetBarricades.active(builder) == null, gun + " breaks wall in three cycles");
            }
            AbilityRuntime.clear(owner);
            PlayerDataProvider.get(owner).setCharacterId("qinuo");
            var defense = QinuoState.of(owner);
            defense.guns[0].pos = at.add(-4, 1, 0);
            defense.guns[1].pos = at.add(4, 1, 0);
            defense.base = new Fortress.Base(defense, 1, at.add(0, 1, 5));
            double full = defense.base.wall;
            for (int i = 0; i <= 6; i++) {
                OrbitShot.fire(s, s.context(2), s.p.getEyePosition(), aim, 16, .15, 1,
                        i == 0 ? 0 : Gun.RAPID.weight(), i == 0 ? s.guns[0] : null, null);
                var shot = s.shots.removeLast();
                h.assertTrue(!shot.step(), "barrier intercepts drone and rifle fire");
                shot.close();
                h.assertTrue(Math.abs(defense.base.wall - (full - i / 6.0)) < 1e-6,
                        "escort adds no extra durability cost, rifle contributes one sixth");
            }
        } finally {
            QinuoState.clear(owner);
            RefractionPrisms.clear(owner);
            RivetBarricades.clear(builder);
            players.remove(builder.getUUID(), builder);
            players.remove(owner.getUUID(), owner);
            players.remove(s.p.getUUID(), s.p);
            QinuoState.clear(s.p);
        }
    }

    private static void verifyHitMotion(GameTestHelper h, QinuoState s) {
        var target=ShuoChecks.player(h,s.p.position().add(0,0,2),new ArrayList<>());
        var players=s.level.getServer().getPlayerList().getPlayersByUUID();
        players.put(s.p.getUUID(),s.p);
        s.level.addNewPlayer(target);
        try {
            target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1000);
            target.setHealth(1000);
            target.syncVelocity=false;
            QinuoState.input(s.p,new QinuoInputPayload(s.sequence,5));
            var gun=s.guns[0];
            gun.pos=s.p.getEyePosition();
            gun.fire(s,target.getBoundingBox().getCenter(),false);
            h.assertTrue(s.shots.size()==2,"Rifle and escort each launch a shot");
            for (var shot:s.shots) {
                target.hurtTime=0;
                float before=target.getHealth();
                h.assertTrue(!shot.step() && target.getHealth()<before && target.hurtTime>0,
                        "Each rapid hit damages the player and retains hurt feedback");
                h.assertTrue(!target.syncVelocity,"Rapid shots must not reset client movement");
            }
            Vec3 push=new Vec3(.4,.2,0);
            h.assertTrue(KnockbackBuffer.apply(target,push),"Explicit skill knockback remains available");
            float before=target.getHealth();
            gun.fire(s,target.getBoundingBox().getCenter(),false);
            h.assertTrue(!s.shots.getLast().step() && target.getHealth()<before
                            && target.syncVelocity && target.getDeltaMovement().equals(push),
                    "A simultaneous hit preserves the pending skill impulse");
            target.syncVelocity=false;
            gun.shoot(s,target.getBoundingBox().getCenter(),gun.damage(),true,false);
            h.assertTrue(!s.shots.getLast().step() && target.syncVelocity,
                    "A skill-ordered volley still requests velocity sync");
            target.syncVelocity=false;
            DamageCalc.dealRapidBasic(s.p,target,5,.5);
            h.assertTrue(target.syncVelocity,"Other rapid basic callers keep vanilla impact");
            s.camera(1);
            QinuoState.hurt(s.p, target, 1);
            h.assertTrue(!QinuoState.bodyLocked(s.p) && s.mode == 0, "Enemy hit releases pilot");
        } finally {
            KnockbackBuffer.clear(target.getUUID());
            players.remove(s.p.getUUID(),s.p);
            s.level.removePlayerImmediately(target,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            QinuoState.clear(s.p);
        }
    }

    public static void run(GameTestHelper h) {
        verifyDronePose(h);
        for (var gun:Gun.values()) {
            var mag=new Magazine();
            double gain=0;
            for (int i=0;i<gun.shots;i++) { mag.fire(gun); gain+=3*gun.weight(); }
            h.assertTrue(Math.abs(gain-3)<1e-6 && mag.units()==120,"One cycle: "+gun);
            for (int i=0;i<20;i++) for (var next:Gun.values()) {
                h.assertTrue(mag.rounds(next)==120/next.cost() && mag.units()==120,"Switching never mints ammo");
            }
            for (int i=0;i<gun.shots*2;i++) mag.fire(gun);
            mag.begin(gun);
            mag.advance(gun.perfect-1);
            h.assertTrue(mag.attempt() && !mag.attempt() && mag.advance(1)==5 && mag.advance(1)==0,"Single latch reward");
            h.assertTrue(mag.fire(gun)==1.2 && mag.fire(gun)==1,"One empowered shot");
            mag.begin(gun);
            h.assertTrue(!mag.attempt(),"Early latch loses the attempt");
            mag.advance(gun.perfect);
            h.assertTrue(!mag.attempt() && mag.loading(),"Cannot retry");
        }
        h.assertTrue(OrbitShot.towerSupport(1,324,true) && !OrbitShot.towerSupport(1,324.01,true)
                && !OrbitShot.towerSupport(0,25,true) && !OrbitShot.towerSupport(39,25,false),
                "Tower fire requires a live order, nearby body and allied wave");
        for (int mask=0;mask<8;mask++) {
            var ranks=new HashMap<String,Integer>();
            for (int i:new int[]{mask>>2,2,3,4+(mask>>1&1),6+(mask&1)}) {
                var node=FirstGroupSkills.node("qinuo",i);
                ranks.put(node.getId(),node.maxRank());
            }
            h.assertTrue(FirstGroupSkills.spentPoints(ranks,true)==20,"Build "+mask);
        }
        var panel=FirstGroupGrowth.innateStats(CharacterType.QINUO,20);
        h.assertTrue(panel.physicalAttack()==362 && panel.physicalDefense()==155
                && panel.magicResistance()==161 && Math.abs(panel.attackSpeed()-1.555)<1e-6
                && FirstGroupGrowth.health("qinuo",20)==1785,"Level twenty panel");
        int[] energies={25,39,40,79,80,100}, tiers={0,0,1,1,2,2};
        for (int i=0;i<energies.length;i++) {
            int t=tier(energies[i]);
            h.assertTrue(t==tiers[i],"Tier at "+energies[i]);
        }
        boolean mod=ModState.isEnabled(), training=TrainingMode.isEnabled();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        Vec3 origin=Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(22,80,20)));
        var p=ShuoChecks.player(h,origin,new ArrayList<>());
        try {
            var data=com.myriad.player.PlayerDataProvider.get(p);
            data.setCharacterId("qinuo");
            p.setItemInHand(InteractionHand.MAIN_HAND,ModItems.ORBIT.get().getDefaultInstance());
            for (var node:FirstGroupSkills.candidates("qinuo")) if (node.index()!=0 && node.index()!=4 && node.index()!=6)
                data.setSkillLevel(node.getId(),node.maxRank());
            verifyDevices(h, QinuoState.of(p));
            verifyLastHit(h, p);
            verifyHitMotion(h,QinuoState.of(p));
            var s=QinuoState.of(p);
            for (var gun:Gun.values()) {
                OrbitView.rifle(p,gun);
                var held=p.getMainHandItem();
                String expected=new String[]{"orbit_rifle","orbit_pierce","orbit_suppress","orbit_rail"}[gun.ordinal()];
                h.assertTrue(held.is(ModItems.ORBIT.get()) && held.get(net.minecraft.core.component.DataComponents.ITEM_MODEL)
                        .getPath().equals(expected),"Equipment shows "+gun+" without replacing the item");
            }
            OrbitView.rifle(p,Gun.RAPID);
            var ground=BlockPos.containing(origin.add(0,-1,4));
            var original=h.getLevel().getBlockState(ground);
            try {
                h.getLevel().setBlockAndUpdate(ground,net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
                p.setXRot(22);
                QinuoState.input(p,new QinuoInputPayload(s.sequence,1));
                h.assertTrue(s.hold==s.now() && s.charges==2,"W press previews without payment");
                QinuoState.input(p,new QinuoInputPayload(s.sequence,6));
                h.assertTrue(s.hold<0 && s.charges==1 && s.guns[0].phase==Drone.Phase.FLIGHT,
                        "W release pays once and launches Falcon");
                QinuoState.input(p,new QinuoInputPayload(s.sequence,6));
                h.assertTrue(s.charges==1,"Duplicate release cannot deploy another gun");
            } finally { h.getLevel().setBlockAndUpdate(ground,original); p.setXRot(0); }
            for (var g:s.guns) {
                g.pos=origin.add(g.id==0?-5:5,1,7);
                g.set(s,Drone.Phase.PLACED);
            }
            h.assertTrue(Fortress.legal(s) && !triangle(origin,origin.add(1,0,0),origin.add(4,0,1)),"Triangle");
            s.base=new Fortress.Base(s,3,origin.add(0,1,0));
            var b=s.base;
            h.assertTrue(b.intercept(origin.add(0,1,10),origin.add(0,1,4))!=null
                    && b.intercept(origin.add(0,1,4),origin.add(0,1,10))==null
                    && b.intercept(origin.add(9,1,10),origin.add(9,1,4))==null,"One-way wall with open flank");
            s.camera(4);
            var buf=new FriendlyByteBuf(Unpooled.buffer());
            try {
                var packet=OrbitView.snapshot(s);
                QinuoViewPayload.CODEC.encode(buf,packet);
                h.assertTrue(packet.equals(QinuoViewPayload.CODEC.decode(buf)) && packet.eye().equals(b.core),"View roundtrip");
                var stale=new QinuoInputPayload(s.sequence,4);
                QinuoInputPayload.CODEC.encode(buf,stale);
                b.hp=0;
                Fortress.tick(s);
                s.mag.fire(Gun.RAPID);
                QinuoState.input(p,QinuoInputPayload.CODEC.decode(buf));
                h.assertTrue(s.mode==0 && !s.mag.loading() && s.sequence>stale.sequence() && s.base==null,"Core destruction and stale input");
            } finally { buf.release(); }
            s.camera(1);
            s.expires=s.now()+120;
            float yaw = p.getYRot(), pitch = p.getXRot();
            var aim = new QinuoInputPayload(s.sequence, QinuoInputPayload.AIM, 90, 12);
            var input = new FriendlyByteBuf(Unpooled.buffer());
            try {
                QinuoInputPayload.CODEC.encode(input, aim);
                QinuoState.input(p, QinuoInputPayload.CODEC.decode(input));
            } finally { input.release(); }
            Vec3 wanted = Vec3.directionFromRotation(12, 90);
            h.assertTrue(QinuoState.bodyLocked(p) && s.aim().distanceTo(wanted) < .001
                    && p.getYRot() == yaw && p.getXRot() == pitch, "Independent remote aim");
            QinuoState.input(p, new QinuoInputPayload(s.sequence, 5, Float.NaN, 33));
            QinuoState.input(p, new QinuoInputPayload(s.sequence, 5, 0, 91));
            h.assertTrue(s.aim().distanceTo(wanted) < .001 && s.guns[0].wait <= 0, "Reject invalid angles");
            s.guns[0].landed = s.now() - 10;
            s.guns[0].manual(s);
            h.assertTrue(s.guns[0].aim.subtract(s.guns[0].pos).normalize().distanceTo(wanted) < .001,
                    "Manual shot follows the gun");
            QinuoState.input(p, new QinuoInputPayload(s.sequence, 2, 90, 12));
            QinuoState.input(p, aim);
            h.assertTrue(!QinuoState.bodyLocked(p) && s.aim().equals(p.getLookAngle()), "Release drops stale aim");
            for (boolean death : new boolean[]{false, true}) {
                var other = ShuoChecks.player(h, origin.add(0, 0, -3), new ArrayList<>());
                var state = QinuoState.of(other);
                try {
                    state.data.setCharacterId("qinuo");
                    state.guns[0].pos = origin;
                    state.guns[0].set(state, Drone.Phase.PLACED);
                    state.expires = state.now() + 120;
                    state.camera(1);
                    if (death) other.setHealth(0);
                    else state.data.setBuff("g1_stun", 20);
                    QinuoState.tick(other);
                    h.assertTrue(!QinuoState.bodyLocked(other) && state.mode == 0, "Interrupted by death=" + death);
                } finally {
                    QinuoState.clear(other);
                    other.discard();
                }
            }
            s.camera(1);
            s.guns[0].pos=origin.add(19,1,0);
            QinuoState.tick(p);
            h.assertTrue(s.mode==0 && !OrbitView.snapshot(s).remote(),"Link lost restores camera");
            for (var g:s.guns) g.hit(s,4);
            data.setSkillLevel("qinuo_fort",0);
            data.setSkillLevel("qinuo_armor",3);
            var armor=s.context(6);
            h.assertTrue(s.usable()==0 && !armor.skill.canRelease(armor) && !Fortress.legal(s),"Both ultimates blocked");
            s.guns[0].repair();
            h.assertTrue(s.usable()==1 && armor.skill.canRelease(armor),"Single gun can assemble");
            h.assertTrue(Math.abs(shield(1)-.50)<1e-9 && Math.abs(shield(2)-.65)<1e-9 && Math.abs(shield(3)-.80)<1e-9,"Shield by rank");
            var clock=(net.minecraft.world.level.storage.ServerLevelData)s.level.getLevelData();
            long start=s.now();
            try {
                armor.skill.release(armor);
                for (int i=1;i<=18;i++) {
                    clock.setGameTime(start+i);
                    QinuoState.tick(p);
                }
                h.assertTrue(s.mode==3 && Math.abs(com.myriad.player.ModShieldSystem.sourceValue(p,SkyArmor.SHIELD)-p.getMaxHealth()*.80f)<.01f,"Single gun grants full shield");
                com.myriad.player.ModShieldSystem.removeSource(p,SkyArmor.SHIELD);
                clock.setGameTime(start+19);
                QinuoState.tick(p);
                h.assertTrue(s.mode==0 && s.suit==null,"Shield loss ends armor");
            } finally { clock.setGameTime(start); }
            AbilityRuntime.clear(p);
            h.assertTrue(!QinuoState.ACTIVE.containsKey(p.getUUID()),"Lifecycle cleanup");
            h.succeed();
        } finally {
            AbilityRuntime.clear(p); p.discard(); TrainingMode.setEnabled(training); ModState.setEnabled(mod);
        }
    }
}
