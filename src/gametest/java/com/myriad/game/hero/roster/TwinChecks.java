package com.myriad.character.skills.huzuo;

import com.myriad.character.*;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.game.GameTestArena;
import com.myriad.game.ModState;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.*;
import com.myriad.player.*;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import io.netty.buffer.Unpooled;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

public final class TwinChecks {
    private TwinChecks() {}

    /** Read-only scorekeeping for the match fixture. Each victim's lockout exceeds the sample interval. */
    public static int newRelays(ServerPlayer player, Map<Object, Long> sampled) {
        var s = TwinState.ACTIVE.get(player.getUUID());
        if (s == null) return 0;
        int count = 0;
        for (var mark : s.chain.marks.values()) {
            if (mark.last < 0 || sampled.getOrDefault(mark, -1L) == mark.last) continue;
            sampled.put(mark, mark.last);
            count++;
        }
        return count;
    }

    /** Drive the active body through the same generation and serial checks as a client. */
    public static boolean pressureInput(ServerPlayer player, int key) {
        var state = TwinState.of(player);
        var rhythm = state.wei ? state.attack.wei : state.attack.zuo;
        double previous = rhythm.remaining;
        TwinState.input(player, new TwinInputPayload(state.sequence, state.lastInput + 1, key, false));
        return rhythm.remaining > previous;
    }

    private static void run(GameTestHelper h, java.util.function.Consumer<TwinState> check) {
        boolean enabled=ModState.isEnabled(), training=TrainingMode.isEnabled();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        var level=h.getLevel();
        var center=h.absolutePos(new BlockPos(20,78,20));
        var floor=BlockPos.betweenClosedStream(center.offset(-4,-1,-4),center.offset(4,-1,6)).map(BlockPos::immutable).toList();
        var old=floor.stream().map(level::getBlockState).toList();
        var p=ShuoChecks.player(h,Vec3.atBottomCenterOf(center),new ArrayList<>());
        try {
            for (var pos:floor) level.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());
            var d=PlayerDataProvider.get(p);
            d.setCharacterId("huzuo");
            d.setLevel(20);
            LevelSystem.applyLevelAttributes(p,20);
            p.setItemInHand(InteractionHand.MAIN_HAND,ModItems.RED_THREAD.get().getDefaultInstance());
            for (int i:new int[]{0,2,3,4,6}) {
                var skill=TwinState.node(i);
                d.setSkillLevel(skill.getId(),skill.maxRank());
            }
            PlayerHealthSystem.fill(p);
            var state=TwinState.of(p);
            check.accept(state);
            var actor=state.actor;
            AbilityRuntime.clear(p);
            h.assertTrue(!TwinState.ACTIVE.containsKey(p.getUUID()) && (actor==null || actor.isRemoved()),"No lingering actor");
        } finally {
            AbilityRuntime.clear(p);
            p.discard();
            for (int i=0;i<floor.size();i++) level.setBlockAndUpdate(floor.get(i),old.get(i));
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        }
    }
    private static void follow(GameTestHelper h) {
        run(h, s -> {
            var p = s.p;
            p.setYRot(0);
            s.actor.setPos(p.position().add(0, 0, -4));
            var wall = BlockPos.betweenClosedStream(p.blockPosition().offset(-1, 0, -2),
                    p.blockPosition().offset(1, 2, -2)).map(BlockPos::immutable).toList();
            var old = wall.stream().map(s.level::getBlockState).toList();
            try {
                for (var pos : wall) s.level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                s.partner.order(1);
                TwinState.input(p, new TwinInputPayload(s.sequence, s.lastInput + 1, 4, true));
                s.pressed -= TwinRules.HOLD_TICKS;
                TwinState.input(p, new TwinInputPayload(s.sequence, s.lastInput + 1, 6, true));
                h.assertTrue(s.partner.mode == 0, "Wheel accepted follow");
                double side = 0;
                for (int i = 0; i < 100; i++) {
                    var before = s.actor.position();
                    s.partner.tick();
                    side = Math.max(side, Math.abs(s.actor.getX() - p.getX()));
                    h.assertTrue(s.actor.position().distanceTo(before) < .3, "Walk the detour without teleporting");
                }
                h.assertTrue(s.partner.mode == 0 && !s.partner.blocked && s.actor.distanceToSqr(p) < 9
                                && side > 1.75 && s.clear(p.getEyePosition(), s.actor.getEyePosition()),
                        "Follow around wall covering rear slot, mode=" + s.partner.mode + " blocked="
                                + s.partner.blocked + " offset=" + s.actor.position().subtract(p.position()));

                // A ground order must finish on the far side and hold, even as the leader turns away.
                s.actor.setPos(p.position().add(0, 0, -4));
                p.setXRot((float)Math.toDegrees(Math.atan2(p.getEyeHeight(), 4)));
                s.partner.order(2);
                var goal = s.partner.destination;
                h.assertTrue(s.partner.mode == 2 && goal != null && goal.distanceTo(p.position().add(0, 0, 4)) < .1,
                        "Aim at a real ground point beyond the wall");
                p.setYRot(180);
                for (int i = 0; i < 100; i++) {
                    var before = s.actor.position();
                    s.partner.tick();
                    h.assertTrue(s.actor.position().distanceTo(before) < .3, "Point orders cannot teleport");
                }
                h.assertTrue(s.partner.mode == 1 && !s.partner.blocked && s.actor.position().distanceTo(goal) < .6,
                        "Detour to a fixed destination and hold, offset=" + s.actor.position().subtract(goal));
            } finally {
                for (int i = 0; i < wall.size(); i++) s.level.setBlockAndUpdate(wall.get(i), old.get(i));
            }
        });
        run(h, s -> {
            var p = s.p;
            p.setYRot(0);
            var origin = p.blockPosition().offset(0, 0, 4);
            var cage = BlockPos.betweenClosedStream(origin.offset(-1, 0, -1), origin.offset(1, 2, 1))
                    .filter(pos -> pos.getX() != origin.getX() || pos.getZ() != origin.getZ())
                    .map(BlockPos::immutable).toList();
            var old = cage.stream().map(s.level::getBlockState).toList();
            try {
                for (var pos : cage) s.level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                var start = Vec3.atBottomCenterOf(origin);
                s.actor.setPos(start);
                p.setYRot(180);
                p.setXRot((float)Math.toDegrees(Math.atan2(p.getEyeHeight(), 3)));
                s.partner.order(2);
                h.assertTrue(s.partner.mode == 2, "Accept a visible goal beyond the trapped partner");
                for (int i = 0; i < 80; i++) s.partner.tick();
                h.assertTrue(s.partner.mode == 1 && s.partner.blocked && s.actor.position().equals(start),
                        "A blocked point falls back to hold without using follow recovery");
                p.setYRot(0);
                s.partner.order(0);
                s.actor.control(100, true);
                for (int i = 0; i < 80; i++) s.partner.tick();
                h.assertTrue(s.actor.position().equals(start), "Follow cannot escape stun");
                s.actor.stun = 0;
                for (int i = 0; i < 45; i++) s.partner.tick();
                h.assertTrue(s.partner.mode == 0 && (s.snapshot().alert() & 1) == 0, "Keep trying past old timeout");
                s.partner.order(4);
                for (int i = 0; i < 80; i++) s.partner.tick();
                h.assertTrue(s.actor.position().equals(start), "Cancel also stops recovery");
                s.partner.order(0);
                for (int i = 0; i < 100; i++) s.partner.tick();
                h.assertTrue(s.partner.mode == 0 && s.legal(s.actor.position())
                        && s.actor.position().distanceTo(p.position().add(0, 0, -2)) < .6, "Rejoin from a sealed cell");
            } finally {
                for (int i = 0; i < cage.size(); i++) s.level.setBlockAndUpdate(cage.get(i), old.get(i));
            }
        });
        run(h, s -> {
            var departed = s.actor;
            s.partner.order(1);
            departed.remove(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
            departed.setPos(s.p.position().add(4096, 0, 0));
            h.assertTrue(!s.level.hasChunkAt(departed.blockPosition()) && s.snapshot().canOrder(0),
                    "An unloaded reserve still accepts follow");
            TwinState.input(s.p, new TwinInputPayload(s.sequence, s.lastInput + 1, 4, true));
            s.pressed -= TwinRules.HOLD_TICKS;
            TwinState.input(s.p, new TwinInputPayload(s.sequence, s.lastInput + 1, 6, true));
            for (int i = 0; i < 100; i++) s.partner.tick();
            h.assertTrue(s.partnerAlive() && s.actor != departed && s.actor.distanceToSqr(s.p) < 9
                            && !s.level.hasChunkAt(departed.blockPosition()),
                    "Restore the reserve without loading its old chunk");
        });
        run(h, s -> {
            var arena = GameTestArena.open(h, "twin_follow");
            try {
                var start = arena.allocateFloor("cross chunks", new BlockPos(20, 88, 20), -2, 2, -3, 64, 3);
                var p = s.p;
                p.setYRot(0);
                p.setPos(start.add(0, 0, 62));
                s.actor.setPos(start);
                s.partner.order(0);
                for (int x = -2; x <= 2; x++)
                    arena.setBlock(BlockPos.containing(start).offset(x, 0, 12), Blocks.STONE.defaultBlockState());
                boolean climbed = false;
                for (int i = 0; i < 340; i++) {
                    var before = s.actor.position();
                    s.partner.tick();
                    var after = s.actor.position();
                    climbed |= after.y > start.y + .9 && Math.abs(after.z - start.z - 12) < 1;
                    h.assertTrue(after.subtract(before).horizontalDistanceSqr() < .49,
                            "Walk the long route, tick=" + i + " offset=" + before.subtract(start));
                }
                h.assertTrue(climbed && s.actor.position().distanceTo(start.add(0, 0, 60)) < .6,
                        "Follow beyond navigation range over a full step, offset=" + s.actor.position().subtract(start));
            } finally {
                arena.cleanup();
            }
        });
    }
    private static double dartLength(AbilityVfxPayload flight, boolean low) {
        var z = AbilityVfxGeometry.build(flight,.5f,low).stream()
                .filter(face -> face.material()==AbilityVfxMaterials.OPERA_STEEL)
                .flatMap(face -> java.util.stream.Stream.of(face.a(),face.b(),face.c(),face.d()))
                .mapToDouble(pos -> pos.z).summaryStatistics();
        return z.getMax()-z.getMin();
    }
    private static void controlVisuals(GameTestHelper h) {
        var origin=Vec3.ZERO;
        var axis=new Vec3(0,0,1);
        var paper=new AbilityVfxPayload(1,-1,19,3,AbilityVfxGeometry.SEAL,origin,axis,3,OperaCues.LAND,10,0,false);
        var hush=new AbilityVfxPayload(1,-1,19,5,AbilityVfxGeometry.SEAL,origin,axis,3.5f,OperaCues.HUSH,8,0,false);
        var stage=new AbilityVfxPayload(1,-1,19,7,AbilityVfxGeometry.SEAL,origin,axis,4,OperaCues.STAGE,20,0,false);
        var line=new AbilityVfxPayload(1,-1,19,4,AbilityVfxGeometry.BEAM,origin,axis.scale(7),.065f,OperaCues.TRIP_LINE,3,0,false);
        for (boolean low:new boolean[]{false,true}) {
            for (var packet:List.of(paper,hush,stage)) {
                for (float age:new float[]{0,packet.life()/2f,packet.life()-.25f}) {
                    var quads=AbilityVfxGeometry.build(packet,age,low);
                    h.assertTrue(quads.size()<=(low?96:212) && quads.stream().anyMatch(q -> q.material()==0
                            && Math.abs(q.c().horizontalDistance()-packet.radius())<.001),
                            "Stationary outer edge in both detail modes "+packet.angle());
                    if (packet!=stage) h.assertTrue(quads.stream().noneMatch(q ->
                            q.material()==AbilityVfxMaterials.OPERA_FACES || q.material()==AbilityVfxMaterials.OPERA_STAGE),
                            "Short pulses cannot masquerade as a persistent stage");
                }
                h.assertTrue(AbilityVfxGeometry.build(packet,packet.life(),low).isEmpty(),"No expired rim");
            }
            var thread=AbilityVfxGeometry.build(line,1,low);
            h.assertTrue(thread.stream().anyMatch(q -> Math.abs(Math.abs(q.a().x)-TwinRules.LINE_WIDTH)<.02),
                    "Show the horizontal trip margin");
            var signatures=new HashSet<>();
            for (var signal:new int[]{OperaCues.THREAD_LOCK,OperaCues.PIERCE,OperaCues.TRIP,OperaCues.SILENCE,
                    OperaCues.STUN,OperaCues.BIND,OperaCues.CLOSE,OperaCues.ARRIVE}) {
                var hit=new AbilityVfxPayload(1,3,19,0,AbilityVfxGeometry.BURST,origin,axis,.7f,signal,8,0,false);
                var mesh=AbilityVfxGeometry.build(hit,3,low);
                h.assertTrue(!mesh.isEmpty() && mesh.size()<=96 && signatures.add(mesh),
                        "Unique control cue "+signal+" reduced="+low);
                if (signal==OperaCues.SILENCE) {
                    var view=OperaGeometry.forView(hit,3,low,new Vec3(4,1.6,0));
                    h.assertTrue(OperaGeometry.needsView(hit) && view.stream().anyMatch(q ->
                            q.material()==AbilityVfxMaterials.OPERA_FACES && Math.abs(q.a().z)>.35
                            && Math.abs(q.c().z)>.35),"Side camera sees the mask outside the victim silhouette");
                }
            }
        }
        var camera=new Vec3(2.68,1.45,2.68);
        var near=OperaGeometry.forView(stage,6,false,camera);
        var far=OperaGeometry.forView(stage,6,false,null);
        h.assertTrue(near.size()<far.size() && near.stream().noneMatch(q ->
                        q.material()==AbilityVfxMaterials.OPERA_FACES && q.a().distanceTo(camera)<1.5),
                "Hide nearby ornaments but preserve the stage outline");
    }

    private static void dartVisuals(GameTestHelper h) {
        var tip = new Vec3(0,0,2.34);
        var basic = new AbilityVfxPayload(1,-1,19,2,AbilityVfxGeometry.FLIGHT,Vec3.ZERO,tip,.12f,0,4,20,false);
        var shot = new AbilityVfxPayload(1,-1,19,2,AbilityVfxGeometry.FLIGHT,Vec3.ZERO,tip,.22f,0,3,20,false,7);
        var rope = OperaGeometry.ropeTrail(shot,null,false);
        h.assertTrue(OperaGeometry.ropeTrail(basic,null,false)==null && rope!=null && rope.instance()==0
                && rope.valid() && rope.from().equals(shot.from()) && rope.to().equals(shot.to()),
                "Only Q leaves an independent, clipped rope segment");
        for (boolean low : new boolean[]{false,true}) {
            double length = dartLength(basic,low);
            h.assertTrue(length>0 && Math.abs(dartLength(shot,low)-2*length)<1e-6,"Double only Q's dart model");
            var mesh = AbilityVfxGeometry.build(rope,5,low);
            h.assertTrue(!mesh.isEmpty() && mesh.size()<=32 && mesh.stream().allMatch(face ->
                    face.a().z>=0 && face.a().z<=tip.z) && AbilityVfxGeometry.build(rope,rope.life(),low).isEmpty(),
                    "Rope persists behind the clipped dart then expires, low="+low);
        }
    }
    private static void sprint(GameTestHelper h) {
        run(h, s -> {
            var arena = GameTestArena.open(h, "twin_sprint");
            try {
                Vec3 start = arena.allocateFloor("sprint", new BlockPos(20, 88, 20), -2, 2, -3, 96, 4);
                var p = s.p;
                p.setYRot(0);
                p.setSprinting(true);
                var speed = p.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
                speed.setBaseValue(.1);
                p.setPos(start.add(0, 0, 90));
                s.actor.setPos(start);
                s.partner.order(0);
                int jumps = 0;
                for (int i = 0; i < 96; i++) {
                    Vec3 before = s.actor.position();
                    s.partner.tick();
                    Vec3 after = s.actor.position();
                    if (before.y == start.y && after.y > start.y) jumps++;
                    h.assertTrue(s.actor.isSprinting() && after.y <= start.y + 1.26
                                    && after.subtract(before).horizontalDistance() < .7,
                            "Continuous swept sprint jump at tick " + i + ", position=" + after.subtract(start));
                }
                double ran = s.actor.getZ() - start.z;
                h.assertTrue(jumps == 8 && ran > 31 && ran < 35 && Math.abs(s.actor.getY() - start.y) < .01,
                        "Eight running jumps finish grounded, jumps=" + jumps + " travel=" + ran);
                speed.setBaseValue(.28);
                for (int i = 0; i < 24; i++) {
                    s.partner.tick();
                    h.assertTrue(s.actor.isSprinting() && s.actor.getY() == start.y,
                            "Fast travel uses ground sprint without double-counting the owner's sprint");
                }
                double boosted = s.actor.getZ() - start.z - ran;
                h.assertTrue(boosted > 18 && boosted < 19, "Departure pace in 24 ticks=" + boosted);
                com.myriad.Myriad.LOGGER.info("[twin-sprint] jumps={} normal96={} boosted24={}", jumps, ran, boosted);
                speed.setBaseValue(.1);
                s.actor.setPos(start);
                s.partner.order(0);
                double largest = 0;
                for (int i = 1; i <= 200; ++i) {
                    p.setPos(start.add(0, 0, 2 + .35 * i));
                    var before = s.actor.position();
                    s.partner.tick();
                    largest = Math.max(largest, p.position().subtract(s.actor.position()).horizontalDistance());
                    h.assertTrue(s.actor.position().subtract(before).horizontalDistance() < .7,
                            "Follow by moving, without recovery teleports");
                }
                h.assertTrue(largest < 9, "Stay in quick-swap range for 200 ticks, largest gap=" + largest);
                com.myriad.Myriad.LOGGER.info("[twin-distance] ticks=200 leader=70 maxGap={}", largest);
                p.setPos(start.add(0, 0, 90));
                s.actor.setPos(start);
                s.partner.order(0);
                arena.setBlock(BlockPos.containing(start).offset(0, 2, 2), Blocks.STONE.defaultBlockState());
                for (int i = 0; i < 8; ++i) {
                    s.partner.tick();
                    h.assertTrue(s.actor.getY() == start.y && s.actor.isSprinting(),
                            "Low ceiling permits sprinting but vetoes the arc");
                }
                s.actor.setPos(start.add(0, 0, 8));
                s.partner.order(0);
                s.partner.tick();
                h.assertTrue(s.actor.getY() > start.y, "Resume jumping once clear");
                var at = s.actor.position();
                s.partner.order(1);
                for (int i = 0; i < 20; ++i) s.partner.tick();
                h.assertTrue(!s.actor.isSprinting() && s.actor.getY() == start.y
                                && s.actor.position().subtract(at).horizontalDistanceSqr() < .0001,
                        "Hold cancels horizontal travel in flight and still lands");
            } finally {
                arena.cleanup();
            }
        });
    }

    public static void relay(GameTestHelper h) {
        dartVisuals(h);
        controlVisuals(h);
        follow(h);
        sprint(h);
        run(h, s -> {
            int[] order = {6,8,9,TwinRules.STOP,7};
            for (int i=0; i<5; i++) {
                double a = Math.PI*2*i/5;
                int sector = com.myriad.client.state.TacticalBeltPolicy.wheelSector(
                        Math.sin(a)*65, -Math.cos(a)*65, 25, 5);
                h.assertTrue(TwinRules.wheelKey(sector)==order[i], "Mouse sector "+i);
            }
            h.assertTrue(TwinRules.wheelKey(-1)==TwinRules.DISMISS, "Center keeps partner order");
            var p = s.p;
            s.partner.order(0);
            for (int key : new int[]{TwinRules.DISMISS,TwinRules.STOP,7,TwinRules.TAP}) {
                TwinState.input(p,new TwinInputPayload(s.sequence,s.lastInput+1,4,true));
                if (key==TwinRules.DISMISS || key==TwinRules.TAP) s.pressed-=TwinRules.HOLD_TICKS;
                TwinState.input(p,new TwinInputPayload(s.sequence,s.lastInput+1,key,true));
                h.assertTrue(s.pressed<0 && s.partner.mode==0 && s.transition==null,
                        "No order on dismissal, early selection, or delayed tap: "+key);
            }
            for (int key : new int[]{7,6,TwinRules.STOP}) {
                TwinState.input(p,new TwinInputPayload(s.sequence,s.lastInput+1,4,true));
                s.pressed-=TwinRules.HOLD_TICKS;
                var release = new TwinInputPayload(s.sequence,s.lastInput+1,key,true);
                TwinState.input(p,release);
                int expected = key==6 ? 0 : 1;
                h.assertTrue(s.partner.mode==expected && s.transition==null && s.pressed<0, "One order "+key);
                TwinState.input(p,release);
                TwinState.input(p,new TwinInputPayload(s.sequence,s.lastInput+1,TwinRules.TAP,true));
                h.assertTrue(s.partner.mode==expected && s.transition==null, "No duplicate release");
            }
        });
        run(h, s -> {
            s.wei = true;
            s.p.setXRot(-80f);
            s.attack.start();
            double recovery = s.attack.wei.remaining;
            h.assertTrue(recovery > 0 && !s.p.isSwinging() && s.attack.wei.count == 0,
                    "Empty Hu Wei slash keeps recovery without a swing or a hit");
            s.attack.start();
            h.assertTrue(s.attack.wei.remaining == recovery && !s.p.isSwinging(),
                    "Repeated empty input cannot restart a slash");
            s.wei = false;
            s.attack.start();
            h.assertTrue(s.attack.darts.size() == 1 && s.p.isSwinging(),
                    "Hu Zuo still throws a dart without a selected target");
        });
        double[] distances={10,10.001,25,25.001,40,40.001};
        int[] ticks={3,5,5,10,10,30},cd={40,80,80,100,100,160};
        for (int i=0;i<ticks.length;i++) {
            var tier=TwinRules.tier(distances[i],0,false);
            h.assertTrue(tier.ticks()==ticks[i] && tier.cooldown()==cd[i] && tier.close()==(i<3)
                    && tier.lockUltimate()==(i==5),"Range threshold "+distances[i]);
        }
        h.assertTrue(TwinRules.tier(16,5,true).ticks()==3 && !TwinRules.tier(26,5,true).close(),"Low health speedup");
        for (int rank=1;rank<=5;rank++) {
            double expected = 0.08 + 0.02 * rank;
            h.assertTrue(Math.abs(TwinRules.trickShield(rank) - expected) < 1e-9, "Trick shield scaling rank " + rank);
        }
        var mark=new Duet.Mark();
        h.assertTrue(!mark.relay(false,true,0) && mark.relay(true,false,1) && !mark.relay(true,true,2)
                && !mark.relay(false,true,50) && mark.relay(false,false,51) && mark.until==0,"Alternation and lockout");
        for (int mask=0;mask<8;mask++) {
            var ranks=new HashMap<String,Integer>();
            for (int i:new int[]{mask>>2,2,3,4+(mask>>1&1),6+(mask&1)}) {
                var node=TwinState.node(i);
                ranks.put(node.getId(),node.maxRank());
            }
            h.assertTrue(FirstGroupSkills.spentPoints(ranks,true)==20,"Build "+mask);
        }
        run(h,s->{
            var p=s.p;
            var start=p.position();
            var end=s.actor.position();
            // The unattended NoAI body must land even though possession orders it to hold.
            p.setPos(start.add(0,1.18,0));
            for (int i=0;i<3;i++) {
                long serial=s.lastInput;
                TwinState.input(p,new TwinInputPayload(s.sequence,serial+1,4,false));
                TwinState.input(p,new TwinInputPayload(s.sequence,serial+2,10,false));
                h.assertTrue(s.snapshot().progress()==3 && s.snapshot().duration()==3,"Transition "+i);
                s.launch--;
                for (int tick=0;tick<3;tick++) s.update();
                h.assertTrue(s.wei==(i%2==0) && s.snapshot().swap()==40 && s.snapshot().duration()==40,"Cooldown "+i);
                h.assertTrue(p.getMaxHealth()==1710 && TwinState.max(s.actor)==1710
                        && s.ad(false)==412 && s.ad(true)==418
                        && s.bonusAd(false)==342 && s.bonusAd(true)==342
                        && p.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE)==(s.wei?139:137)
                        && s.actor.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE)==(s.wei?137:139)
                        && p.getAttributeValue(ModAttributes.MAGIC_RESISTANCE)==104
                        && s.actor.getAttributeValue(ModAttributes.MAGIC_RESISTANCE)==104,"Level 20 after swap "+i);
                for (int tick=0;tick<10;tick++) s.partner.tick();
                h.assertTrue(s.actor.position().distanceTo(i%2==0?start:end)<.01,"Reserve lands on floor "+i);
                s.ready=s.now()+1;
                s.begin();
                h.assertTrue(s.transition==null && s.snapshot().swap()==1,"Last cooldown tick");
                s.ready=s.now();
            }
        });
        run(h,s->{
            var p=s.p;
            var start=p.position();
            var end=s.actor.position();
            var d=s.data;
            var q=TwinState.node(2).getId();
            d.setCooldown(q,76);
            var pose=new TwinPosePayload(p.getId(),true,false,false);
            var old=new TwinInputPayload(s.sequence,1,4,false);
            var buf=new FriendlyByteBuf(Unpooled.buffer());
            try {
                TwinPosePayload.CODEC.encode(buf,pose);
                h.assertTrue(TwinPosePayload.CODEC.decode(buf).equals(pose),"Public costume wire");
                TwinInputPayload.CODEC.encode(buf,old);
                h.assertTrue(TwinInputPayload.CODEC.decode(buf).equals(old),"Command wire");
                var view=s.snapshot();
                TwinViewPayload.CODEC.encode(buf,view);
                h.assertTrue(TwinViewPayload.CODEC.decode(buf).equals(view) && buf.readableBytes()==0,"Private HUD wire");
            } finally { buf.release(); }
            d.setBuff("g1_root",10);
            s.begin();
            h.assertTrue(s.transition==null,"Root forbids swapping");
            d.setBuff("g1_root",0);
            s.actor.control(20,true);
            // Three manual updates share one level tick. On a regen boundary the wounded
            // reserve would otherwise heal twice before the exchange we are measuring.
            p.getAttribute(ModAttributes.HEALTH_REGEN).setBaseValue(0);
            s.reserve=p.getMaxHealth()*.6f;
            float oldBody=p.getHealth(),newBody=s.reserve;
            s.attack.start();
            TwinState.input(p,old);
            TwinState.input(p,new TwinInputPayload(s.sequence,2,10,false));
            h.assertTrue(s.transition!=null && s.attack.darts.size()==1,"Short tap during flight "+s.transition+" "+s.attack.darts.size()+" "+s.now()+" "+s.pressed+" "+s.lastInput+" "+s.controlled()+" "+s.legal(s.actor.position())+" "+s.partnerAlive()+" "+s.free());
            s.launch--;
            // These synthetic updates share a world tick. Partner.tick may regenerate on both
            // preparation steps. Check those ticks separately and transfer the exact live HP.
            for (int i=0;i<2;i++) {
                if (s.now()%20==0) newBody=(float)Math.min(p.getMaxHealth(),
                        newBody+p.getAttributeValue(ModAttributes.HEALTH_REGEN)*.5);
                s.update();
                h.assertTrue(!s.wei && s.reserve==newBody && p.getHealth()==oldBody,"Reserve before transfer");
            }
            s.update();
            h.assertTrue(s.wei && p.position().distanceTo(end)<.01 && s.actor.position().distanceTo(start)<.01,"Possession only");
            h.assertTrue(p.getHealth()==newBody && s.reserve==oldBody && d.getBuff("g1_stun")>0,
                    "Body health and stun: hp="+p.getHealth()+"/"+newBody+" reserve="+s.reserve+"/"+oldBody
                    +" stun="+d.getBuff("g1_stun")+" now="+s.now());
            h.assertTrue(d.getCooldown(q)==0 && s.cd(2,false)==76 && s.body(false)==s.actor,"Dart source and Q timer");
            TwinState.input(p,new TwinInputPayload(old.sequence(),3,4,false));
            h.assertTrue(s.pressed<0,"Stale input");
            s.company.add(start.add(1,0,0),false,Company.Kind.RUNNER,80,Vec3.ZERO);
            var paper=s.company.papers.getFirst().actor();
            TwinState.hurtActor(paper,null,1);
            h.assertTrue(paper.isRemoved() && s.reserve==oldBody && s.company.papers.isEmpty(),"Paper has no shared health");
            s.solo.paid=true;
            TwinReconnect.store(s);
            AbilityRuntime.clear(p);
            d.setCooldown(q,777);
            TwinReconnect.restore(p);
            var restored=TwinState.of(p);
            h.assertTrue(restored.wei && restored.solo.paid && restored.sequence!=s.sequence
                    && restored.snapshot().duration()==40 && restored.snapshot().swap()==40
                    && restored.cd(2,false)==76 && restored.cd(2,true)==0 && restored.reserve==oldBody
                    && restored.actor.position().distanceTo(start)<.01,"Reconnect restores body, clocks and receipt");
            var vfx=new AbilityVfxPayload(p.getId(),-1,AbilityVfxPayload.HUZUO_THEME,2,9,start,end,.1f,0,4,s.now(),false);
            h.assertTrue(vfx.valid() && vfx.theme()==19 && AbilityVfxPayload.YINZHE_THEME==18, "Distinct twin and Gu wire themes");
            var mesh=com.myriad.character.ability.AbilityVfxGeometry.build(vfx,.5f,false);
            h.assertTrue(mesh.size()>100 && mesh.size()<1024,"Dart geometry and flight budget");
            for (int kind : new int[]{2,3,4,5,6,7,8,9,10}) {
                var pfx = new AbilityVfxPayload(p.getId(),-1,19,6,kind,start,end,1,13,10,100,false);
                for (boolean low : new boolean[]{true,false}) {
                    var quads = com.myriad.character.ability.AbilityVfxGeometry.build(pfx, .75f, low);
                    h.assertTrue(!quads.isEmpty() && quads.size()<=1024, "Twin geometry budget "+kind);
                    if (kind==com.myriad.character.ability.AbilityVfxGeometry.BURST) {
                        var masks = quads.stream().filter(face -> face.material()==
                                com.myriad.character.ability.AbilityVfxMaterials.OPERA_FACES).toList();
                        h.assertTrue(masks.size()==4, "Duet keeps two double-sided masks");
                        for (var face : masks) {
                            var relative = face.a().lerp(face.c(),.5).subtract(start);
                            h.assertTrue(relative.y>1.1 && relative.y<1.4 && relative.horizontalDistance()>.43,
                                    "Duet masks stay outside the central target silhouette");
                        }
                    }
                    h.assertTrue(quads.stream().allMatch(face -> face.material()==0 ||
                            face.material()>=com.myriad.character.ability.AbilityVfxMaterials.OPERA_SILK),
                            "Only authored twin materials "+kind);
                    h.assertTrue(com.myriad.character.ability.AbilityVfxGeometry.build(pfx,10,low).isEmpty(),
                            "Expired twin effect "+kind);
                }
            }
        });
        run(h, s -> {
            var p = s.p;
            var d = s.data;
            var start = p.position();
            var q = TwinState.node(2).getId();
            var foe = ShuoChecks.player(h, start.add(0, 0, 5.5), new ArrayList<>());
            try {
                // Trick passive: shattering a TRICK paper shields both bodies for 10% + 2% per rank (60 ticks), 4s lockout.
                d.setSkillLevel(TwinState.node(0).getId(), 0);
                d.setSkillLevel(TwinState.node(1).getId(), 1);
                s.trickReady = 0;
                s.company.add(start.add(1, 0, 0), false, Company.Kind.TRICK, 30, Vec3.ZERO);
                TwinState.hurtActor(s.company.papers.getFirst().actor(), foe, 1);
                float expected1 = p.getMaxHealth() * .10f;
                h.assertTrue(Math.abs(ModShieldSystem.sourceValue(p, Trick.SHIELD) - expected1) < .01f
                        && Math.abs(ModShieldSystem.sourceValue(s.actor, Trick.SHIELD) - expected1) < .01f
                        && s.trickReady == s.now() + 80, "Rank 1 trick shatter shields both bodies for 10% max HP");
                // Second shatter during 4s lockout does not upgrade shield.
                d.setSkillLevel(TwinState.node(1).getId(), 5);
                s.company.add(start.add(1, 0, 0), false, Company.Kind.TRICK, 30, Vec3.ZERO);
                TwinState.hurtActor(s.company.papers.getFirst().actor(), foe, 1);
                h.assertTrue(Math.abs(ModShieldSystem.sourceValue(p, Trick.SHIELD) - expected1) < .01f,
                        "Trick shatter respects 4s cooldown");
                // After cooldown, rank 5 grants 18% max HP shield to both bodies.
                s.trickReady = 0;
                s.company.add(start.add(1, 0, 0), false, Company.Kind.TRICK, 30, Vec3.ZERO);
                TwinState.hurtActor(s.company.papers.getFirst().actor(), foe, 1);
                float expected5 = p.getMaxHealth() * .18f;
                h.assertTrue(Math.abs(ModShieldSystem.sourceValue(p, Trick.SHIELD) - expected5) < .01f
                        && Math.abs(ModShieldSystem.sourceValue(s.actor, Trick.SHIELD) - expected5) < .01f,
                        "Rank 5 trick shatter shields both bodies for 18% max HP");
                // Hu Wei any relay (Q or basic) refreshes Hu Wei Q cooldown; Hu Zuo relay does not; no Hu Wei Q recast.
                s.wei = true;
                d.setSkillLevel(TwinState.node(1).getId(), 0);
                d.setSkillLevel(TwinState.node(0).getId(), 5);
                d.setCooldown(q, 100);
                s.chain.contact(s, foe, false, true, false, false);
                h.assertTrue(s.chain.contact(s, foe, true, false, false, false) && d.getCooldown(q) == 0,
                        "Hu Wei basic relay refreshes Hu Wei Q cooldown");
                h.assertTrue(!s.context(2).skill.recastAvailable(s.context(2)),
                        "Hu Wei Q has no follow-up recast after relay");
                s.chain.marks.remove(foe);
                d.setCooldown(q, 90);
                s.chain.contact(s, foe, true, true, false, false);
                h.assertTrue(s.chain.contact(s, foe, false, true, false, false) && d.getCooldown(q) == 90,
                        "Hu Zuo relay does not refresh Hu Wei Q cooldown");
            } finally {
                foe.discard();
            }
        });
        h.succeed();
    }
    public static void solo(GameTestHelper h) {
        h.assertTrue(TwinRules.rescue(true,40,true)==TwinRules.Rescue.HOME
                && TwinRules.rescue(false,40,true)==TwinRules.Rescue.MASK,"Rescue precedence");
        run(h,s->{
            float mana=s.data.getMana();
            s.data.setCooldown(TwinState.node(6).getId(),901);
            TwinState.hurtActor(s.actor,null,s.reserve);
            s.solo.resolve();
            h.assertTrue(s.solo() && s.actor==null && s.solo.deadline==s.now()+300,"First down");
            s.solo.channel=39;
            s.solo.interrupt();
            s.solo.resolve();
            h.assertTrue(s.solo.channel==0,"Direct damage interrupts mask");
            s.solo.interrupted=-1;
            s.solo.deadline=s.now();
            s.solo.channel=39;
            s.solo.kill=true;
            s.solo.resolve();
            h.assertTrue(!s.solo() && s.partnerAlive() && Math.abs(s.reserve-.45*s.p.getMaxHealth())<.01
                    && s.data.getMana()==mana && s.cd(6,s.wei)==901,"Mask wins on last tick without refund "+s.now()+" "+s.solo.deadline+" "+s.partnerAlive()+" "+s.reserve+"/"+s.p.getMaxHealth()+" "+s.solo.channel+" "+s.solo.mask+" "+s.p.position());
            h.assertTrue(s.solo.fatigue==s.now()+600,"Exhaustion");
            s.solo.fatigue=0;
            Solo.intercept(s.p,null);
            s.solo.resolve();
            h.assertTrue(s.wei && s.solo() && s.p.getHealth()>1,"Forced takeover");
            Solo.takedown(s.p);
            s.solo.resolve();
            h.assertTrue(Math.abs(s.reserve-.35*s.p.getMaxHealth())<.01 && !s.solo(),"Kill participation");
            TwinState.hurtActor(s.actor,null,s.reserve);
            s.solo.resolve();
            h.assertTrue(s.solo.finalizing && !TwinState.ACTIVE.containsKey(s.p.getUUID()),"Death during exhaustion");
            var next=TwinState.of(s.p);
            Solo.intercept(s.p,null);
            TwinState.hurtActor(next.actor,null,next.reserve);
            next.solo.resolve();
            h.assertTrue(next.solo.finalizing && !next.solo() && !next.solo.paid,"Same-tick deaths bypass advance");
        });
        h.succeed();
    }
}
