package com.myriad.character.skills.qinuo;

import com.myriad.character.*;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.game.GameTestArena;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.network.payload.QinuoInputPayload;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Matched single-target zero-purchase probes. These are not win-rate or human evaluation data. */
public final class QinuoWindows {
    private QinuoWindows() {}
    private record Trial(ServerPlayer p, LivingEntity dummy, String label, int level, int mask, boolean prepared) {}

    public static void run(GameTestHelper h) {
        var arena=GameTestArena.open(h,"qinuo_windows");
        var trials=new ArrayList<Trial>();
        try {
            for (int level:new int[]{4,12,20}) {
                add(h,arena,trials,level,-1,false);
                for (int mask=0;mask<(level==20?8:1);mask++) {
                    add(h,arena,trials,level,mask,false);
                    add(h,arena,trials,level,mask,true);
                }
            }
            for (int n=1;n<=240;n++) {
                final int tick=n;
                arena.scheduleTick(n,()->{
                    for (var trial:trials) advance(h,trial,tick);
                    if (tick==240) arena.succeed("[MYRIAD-QINUO] 23 matched single-target probes, 30/120/240 ticks");
                });
            }
        } catch (Throwable error) { arena.cleanup(); throw error; }
    }
    private static void add(GameTestHelper h, GameTestArena arena,List<Trial> trials,int level,int mask,boolean prepared) {
        var role=mask<0?CharacterType.LUOXIA:CharacterType.QINUO;
        String label=mask<0?"luoxia":String.format(Locale.ROOT,"%d%d%d",1+(mask>>2),1+((mask>>1)&1),1+(mask&1));
        int i=trials.size();
        Vec3 at=arena.allocateFloor("window-"+i,new BlockPos(5+(i%3)*40,60+(i/3)*34,5),
                -5,5,-2,13,4);
        ServerPlayer p=arena.trackActor(ShuoChecks.player(h,at,new ArrayList<>()),false);
        var data=PlayerDataProvider.get(p);
        data.setCharacterId(role.getId());
        data.setLevel(level);
        PlayerDataProvider.applyChosenCharacter(p,data);
        p.setPos(at);
        p.setYRot(0);
        p.setXRot(0);
        p.setOnGround(true);
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.level().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(),p);
        int[] ranks=level==4?new int[]{2,1,1,1,1}:level==12?new int[]{4,4,3,2,3}:new int[]{5,5,5,7,3};
        int[] nodes=mask<0?new int[]{1,2,3,4,6}:new int[]{mask>>2,2,3,4+((mask>>1)&1),6+(mask&1)};
        for (int j=0;j<nodes.length;j++) data.setSkillLevel(FirstGroupSkills.node(role.getId(),nodes[j]).getId(),ranks[j]);
        h.assertTrue(FirstGroupSkills.spentPoints(data.getSkillLevels(),true)==level,"Legal points "+label);
        var dummy=JiarenManager.createPracticeTarget(p);
        h.assertTrue(dummy!=null,"Target created");
        arena.onCleanup(()->JiarenManager.discardPracticeTarget(p,dummy));
        dummy.setNoGravity(true);
        dummy.setPos(at.add(0,0,8));
        JiarenManager.setDefenses(dummy,45,45);
        if (mask>=0) {
            var s=QinuoState.of(p);
            if (prepared) {
                s.energy=80;
                if ((mask&1)==1) for (var g:s.guns) {
                    g.pos=at.add(g.id==0?4:-4,1,5);
                    g.set(s,Drone.Phase.PLACED);
                    g.landed=s.now()-40;
                    s.charges=0;
                    s.nextCharge=s.now()+s.recharge();
                }
            }
        }
        trials.add(new Trial(p,dummy,label,level,mask,prepared));
    }
    private static void advance(GameTestHelper h,Trial trial,int tick) {
        var p=trial.p;
        if (trial.mask<0) {
            if (!LuoxiaBow.drawing(p)) BasicAttackSystem.tryAttack(p,LuoxiaBow.PRESS);
            else if (LuoxiaBow.inSweetSpot(p)) BasicAttackSystem.tryAttack(p,LuoxiaBow.RELEASE);
        } else {
            var s=QinuoState.of(p);
            if (trial.prepared && tick==1) press(s,3);
            if (tick==25 && trial.prepared) h.assertTrue((trial.mask&1)==0?s.mode==3:s.base!=null,"Prepared R "+trial.label);
            if (tick==1 && !trial.prepared || tick==30 && trial.prepared || tick==170) press(s,0);
            if (s.mode==0 && s.mag.loading() && !s.mag.tried() && s.mag.progress()>=s.mag.source().perfect-2) press(s,4);
            if (tick==182 && s.mode==3) press(s,3);
            press(s,5);
        }
        AbilityRuntime.tick(p);
        if (tick==30 || tick==120 || tick==240) {
            double loss=JiarenManager.MAX_HP-JiarenManager.hp(trial.dummy.getUUID());
            h.assertTrue(loss>0 && Double.isFinite(loss),"Measured damage "+trial.label+" at "+tick);
            System.out.printf(Locale.ROOT,"[QINUO-WINDOW] %s,%d,%s,%d,%.3f,%.2f,%.3f%n",trial.label,trial.level,
                    trial.prepared?"prepared":"cold",tick,loss,p.getAttributeValue(ModAttributes.PHYSICAL_ATTACK),
                    p.getAttributeValue(ModAttributes.ATTACK_SPEED));
        }
    }
    /** Use the live input generation in the roster probe, including tap-to-deploy. */
    public static boolean pressureInput(ServerPlayer player, int key) {
        var state = QinuoState.of(player);
        var drone = state.piloting() ? state.guns[state.mode - 1] : null;
        double previousWait = drone == null ? 0 : drone.wait;
        long previousShot = state.lastShot;
        int charges = state.charges;
        press(state, key);
        if (key == 1 && state.hold >= 0) press(state, 6);
        return state.lastShot != previousShot || state.charges != charges
                || drone != null && drone.wait > previousWait;
    }

    private static void press(QinuoState s,int key) {
        QinuoState.input(s.p,new QinuoInputPayload(s.sequence,key));
    }
}
