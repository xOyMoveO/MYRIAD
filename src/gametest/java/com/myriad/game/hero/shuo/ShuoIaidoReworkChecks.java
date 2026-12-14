package com.myriad.game.hero.shuo;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.skills.shuo.CrescentGesture;
import com.myriad.character.skills.shuo.DuanLiuSkill;
import com.myriad.character.skills.shuo.NaDaoSkill;
import com.myriad.character.skills.shuo.ShuoBladeMarks;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.shuo.WuShengSkill;
import com.myriad.character.skills.shuo.YiShanSkill;
import com.myriad.combat.DamageCalc;
import com.myriad.player.ModShieldSystem;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.CrescentInputPayload.Edge;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * P2 居合·朔特色化重做专项验收：
 * 1) 藏锋满势 + Q潜步刀势补贴 + 满势一闪 10 格深痕 + 归鞘落锁 +20% 断生引爆 vs 未归鞘到期基础结算；
 * 2) 见切鞘返格挡 → 二段反击命中瞬速归鞘（保留见切+刷新零前摇追拔窗口）→ 零前摇满势断流触发破招沉默 0.5s；反例挥空出鞘无护盾；
 * 3) 满势无声一线 40% 斩杀上限 + 25% 无视护甲；
 * 4) 满势残月三式 5.5 格追斩 + 末斩月痕随收尾归鞘落锁引爆 + clear 清理。
 */
public final class ShuoIaidoReworkChecks {
    private ShuoIaidoReworkChecks() {}

    public static void run(GameTestHelper h) {
        boolean prevEnabled = ModState.isEnabled();
        boolean prevTraining = TrainingMode.isEnabled();
        boolean prevNoMana = TrainingMode.isNoMana();
        boolean prevNoCd = TrainingMode.isNoCooldown();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);

        // 静态校验：满势无声一线 40% 斩杀公式边界
        h.assertTrue(Math.abs(WuShengSkill.executionScale(50, 100, WuShengSkill.EMPOWERED_MISSING_HP_SCALE) - 1.20f) < 1E-5,
                "Empowered Silent Line half-health bonus must be +20%");
        h.assertTrue(Math.abs(WuShengSkill.executionScale(0, 100, WuShengSkill.EMPOWERED_MISSING_HP_SCALE) - 1.40f) < 1E-5,
                "Empowered Silent Line cap must be +40%");

        var players = new ArrayList<ServerPlayer>();
        var targets = new ArrayList<LivingEntity>();
        var origins = new ArrayList<Vec3>();

        // Arena 0: 藏锋满势 + Q 潜步 +35 刀势 + 一闪 10 格深痕 + 归鞘落锁 +20%
        var o0 = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30, 120, 10)));
        var p0 = ShuoChecks.player(h, o0, new ArrayList<>());
        var d0 = PlayerDataProvider.get(p0);
        d0.setSkillLevel("shuo_cangfeng", 1);
        d0.setSkillLevel("shuo_nadao", 1);
        d0.setSkillLevel("shuo_yishan", 1);
        var t0 = ShuoChecks.target(h, o0.add(0, 0, 9.0)); // 超过普通 8 格，仅满势 10 格能打到！
        players.add(p0); targets.add(t0); origins.add(o0);

        // Arena 1: 见切鞘返瞬反命中瞬归 + 零前摇满势断流破招沉默 + 挥空反例
        var o1 = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30, 130, 10)));
        var p1 = ShuoChecks.player(h, o1, new ArrayList<>());
        var d1 = PlayerDataProvider.get(p1);
        d1.setSkillLevel("shuo_jianqie", 1);
        d1.setSkillLevel("shuo_qiaofan", 1);
        d1.setSkillLevel("shuo_duanliu", 1);
        var t1 = ShuoChecks.target(h, o1.add(0, 0, 2.5));
        players.add(p1); targets.add(t1); origins.add(o1);

        // Arena 2: 鞘返二段挥空反例（无护盾、不瞬归、保持出鞘）
        var o2 = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30, 140, 10)));
        var p2 = ShuoChecks.player(h, o2, new ArrayList<>());
        var d2 = PlayerDataProvider.get(p2);
        d2.setSkillLevel("shuo_jianqie", 1);
        d2.setSkillLevel("shuo_qiaofan", 1);
        var t2 = ShuoChecks.target(h, o2.add(0, 0, 2.5));
        players.add(p2); targets.add(t2); origins.add(o2);

        // Arena 3: 满势无声一线（带护甲目标验证 25% 无视护甲 + 40% 斩杀）
        var o3 = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30, 150, 10)));
        var p3 = ShuoChecks.player(h, o3, new ArrayList<>());
        var d3 = PlayerDataProvider.get(p3);
        d3.setSkillLevel("shuo_cangfeng", 1);
        d3.setSkillLevel("shuo_wusheng", 1);
        var t3 = ShuoChecks.target(h, o3.add(0, 0, 5.0));
        t3.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
        t3.setHealth(500); // 50% missing HP -> empowered scale 1.20
        players.add(p3); targets.add(t3); origins.add(o3);

        // Arena 4: 满势残月三式 5.5 格追斩 + 末斩月痕随收尾归鞘落锁引爆
        var o4 = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30, 160, 10)));
        var p4 = ShuoChecks.player(h, o4, new ArrayList<>());
        var d4 = PlayerDataProvider.get(p4);
        d4.setSkillLevel("shuo_cangfeng", 1);
        d4.setSkillLevel("shuo_canyue", 1);
        var t4 = ShuoChecks.target(h, o4.add(0, 0, 2.5));
        players.add(p4); targets.add(t4); origins.add(o4);

        // Arena 5: 刀痕自然到期（不归鞘）只结算基础伤害 + 硬控打断归鞘不触发落锁
        var o5 = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30, 170, 10)));
        var p5 = ShuoChecks.player(h, o5, new ArrayList<>());
        var d5 = PlayerDataProvider.get(p5);
        d5.setSkillLevel("shuo_yishan", 1);
        var t5 = ShuoChecks.target(h, o5.add(0, 0, 5.0));
        players.add(p5); targets.add(t5); origins.add(o5);

        var cancel=ShuoChecks.player(h,o5.add(0,10,0),new ArrayList<>());
        var cancelData=PlayerDataProvider.get(cancel);
        cancelData.setSkillLevel("shuo_cangfeng",1);
        cancelData.setSkillLevel("shuo_duanliu",1);
        players.add(cancel);
        origins.add(cancel.position());
        var inputs = new ArrayList<ServerPlayer>();
        for (int i = 0; i < 6; i++) {
            var p = ShuoChecks.player(h, o5.add(0, 20 + 8*i, 0), new ArrayList<>());
            var data = PlayerDataProvider.get(p);
            data.setSkillLevel("shuo_qiaofan", 1);
            data.setSkillLevel("shuo_canyue", 1);
            data.setSkillLevel("shuo_cangfeng", 1);
            inputs.add(p);
            players.add(p);
            origins.add(p.position());
        }
        var sweep = ShuoChecks.player(h, o5.add(0, 75, 0), new ArrayList<>());
        players.add(sweep);
        origins.add(sweep.position());
        PlayerDataProvider.get(sweep).setSkillLevel("shuo_qiaofan", 1);
        var front = ShuoChecks.target(h, sweep.position().add(0, 0, 2));
        var behind = ShuoChecks.target(h, sweep.position().add(0, 0, -2));
        targets.add(front);
        targets.add(behind);
        float[] a0AfterDash = {0};
        float[] a4AfterThird = {0};
        boolean[] done = {false};

        Runnable cleanup = () -> {
            for (var p : players) {
                AbilityRuntime.clear(p);
                ModShieldSystem.clearFor(p);
                p.discard();
            }
            for (var t : targets) t.discard();
            ModState.setEnabled(prevEnabled);
            TrainingMode.setEnabled(prevTraining);
            TrainingMode.setNoMana(prevNoMana);
            TrainingMode.setNoCooldown(prevNoCd);
        };

        for (int n = 1; n <= 110; n++) {
            int age = n;
            h.runAfterDelay(n, () -> {
                if (done[0]) return;
                try {
                    checkBuffer(h, inputs, age);
                    if(age==2){
                        ShuoCombat.addGauge(cancel,100);
                        SkillSystem.cast(cancel,2);
                        h.assertTrue(AbilityRuntime.channeling(cancel)&&cancelData.getMana()==620,"Paid empowered windup opens");
                        h.assertTrue(ShuoCombat.requestSheathe(cancel)&&!ShuoCombat.requestSheathe(cancel),
                                "Right-click cancels the charge exactly once");
                        h.assertTrue(cancelData.getMana()==700 && cancelData.getCooldown("shuo_duanliu")==30
                                && ShuoCombat.hasEmpoweredDraw(cancel),"Cancel refunds E, retains full Edge and sets 30 ticks");
                    }
                    if(age==10)h.assertTrue(!ShuoCombat.drawn(cancel)&&!AbilityRuntime.channeling(cancel),
                            "Cancelled charge cannot fire later");
                    // Arena 0: tick 2 潜步 Q (+35 刀势), 然后补满 100 刀势在 tick 15 放满势一闪
                    if (age == 2) {
                        SkillSystem.cast(p0, 0); // Q 收鞘潜步
                    }
                    if (age == 12) {
                        h.assertTrue(ShuoCombat.gauge(p0) >= NaDaoSkill.SHEATHED_GAUGE_BONUS,
                                "Sheathed NaDao must grant +35 gauge to CangFeng, actual=" + ShuoCombat.gauge(p0));
                        ShuoCombat.addGauge(p0, 100);
                        h.assertTrue(ShuoCombat.hasEmpoweredDraw(p0), "100 gauge must prime empowered draw");
                        h.assertTrue(ShuoCombat.effectiveWindup(p0, YiShanSkill.WINDUP_TICKS) == 3,
                                "Empowered YiShan windup must halve to 3 ticks");
                        p0.setPos(o0); // reset to origin so 9-block target tests 10-block empowered dash
                        SkillSystem.cast(p0, 2); // E-A 满势一闪
                    }
                    if (age == 22) {
                        h.assertTrue(t0.getHealth() < 1000 && ShuoBladeMarks.countOnTarget(p0, t0.getUUID()) == 1,
                                "Empowered 10-block YiShan must hit 9-block target and apply deep Blade Mark; hp=" + t0.getHealth() + " marks=" + ShuoBladeMarks.countOnTarget(p0, t0.getUUID()));
                        a0AfterDash[0] = t0.getHealth();
                        h.assertTrue(ShuoCombat.requestSheathe(p0), "Manual resheathe should start after YiShan");
                    }
                    if (age == 32) {
                        float expectedLockBurst = 47.6f * YiShanSkill.EMPOWERED_WOUND_SCALE * (1 + ShuoBladeMarks.SHEATHE_LOCK_BONUS);
                        float actualBurst = a0AfterDash[0] - t0.getHealth();
                        h.assertTrue(Math.abs(actualBurst - expectedLockBurst) < 0.2f && ShuoBladeMarks.count(p0) == 0,
                                "Sheathe lock must detonate deep mark with +20% bonus: expected=" + expectedLockBurst + " actual=" + actualBurst);
                    }

                    // Arena 1: 见切鞘返格挡 → 二段反击命中瞬归 → 零前摇满势断流破招沉默
                    if (age == 2) {
                        SkillSystem.cast(p1, 1); // W 鞘返
                        h.assertTrue(ShuoCombat.parry(p1, p1.damageSources().mobAttack(t1), DamageCalc.Kind.PHYSICAL),
                                "Parry should succeed");
                        h.assertTrue(d1.getBuff(ShuoCombat.HUD_FOLLOWUP_KEY)==60,"Perfect guard opens three seconds of pursuit");
                        h.assertTrue(ShuoCombat.inFollowupWindow(p1), "Parry must open zero-windup follow-up window");
                        SkillSystem.cast(p1, 1); // W 二段反击命中
                        h.assertTrue(!ShuoCombat.drawn(p1), "Landed counter must immediately resheathe");
                        h.assertTrue(ModShieldSystem.value(p1) > 50, "Landed counter must grant shield");
                        h.assertTrue(ShuoCombat.hasEmpoweredDraw(p1) && ShuoCombat.effectiveWindup(p1, DuanLiuSkill.WINDUP_TICKS) == 0,
                                "Landed counter must preserve JianQie empowered draw and refresh zero-windup window");
                    }
                    if (age == 3) {
                        t1.damageCooldownTime = 0;
                        SkillSystem.cast(p1, 2);
                        h.assertTrue(!ShuoCombat.drawn(p1) && d1.getCooldown("shuo_duanliu")==0,
                                "Counter link must wait for global recovery");
                    }
                    if (age == 6) {
                        // Buffered at age 3, released after recovery without another press.
                        h.assertTrue(t1.getHealth() < 850, "Zero-windup DuanLiu first hit must land immediately; hp=" + t1.getHealth());
                    }
                    if (age == 12) {
                        // 满势加速二段（4t）在 tick 10 已命中
                        h.assertTrue(t1.getHealth() < 780, "Empowered DuanLiu accelerated second hit must land by tick 12; hp=" + t1.getHealth());
                    }

                    // Arena 2: 鞘返二段挥空反例
                    if (age == 2) {
                        SkillSystem.cast(p2, 1);
                        h.assertTrue(ShuoCombat.parry(p2, p2.damageSources().mobAttack(t2), DamageCalc.Kind.PHYSICAL), "A2 parry");
                        t2.setPos(o2.add(0, 0, 10)); // 移走目标使二段挥空
                        SkillSystem.cast(p2, 1);
                        h.assertTrue(ShuoCombat.drawn(p2) && ModShieldSystem.value(p2) == 0 && !ShuoCombat.inFollowupWindow(p2),
                                "Missed counter must leave blade drawn with no shield and no follow-up window");
                    }

                    // Arena 3: 满势无声一线（护甲 100，半血 500 -> 1.20x 斩杀 + 无视 25% 护甲）
                    if (age == 2) {
                        ShuoCombat.addGauge(p3, 100);
                        // Synthetic pre-existing wound. Armor 100 halves the 120 lock burst to 60.
                        ShuoBladeMarks.apply(AbilityRuntime.context(p3, FirstGroupSkills.node("shuo", 4)), t3, 100, 0, 0);
                        h.assertTrue(ShuoCombat.effectiveWindup(p3, WuShengSkill.WINDUP_TICKS) == 7,
                                "Empowered WuSheng windup must halve to 7 ticks");
                        SkillSystem.cast(p3, 3);
                    }
                    if (age == 24) {
                        h.assertTrue(t3.getHealth() == 500 && ShuoCombat.drawn(p3) && ShuoBladeMarks.count(p3) == 1,
                                "Silent Line must skip ordinary eight-tick lock, hp=" + t3.getHealth());
                    }
                    if (age == 30) {
                        // 基础伤害 368 + 藏锋满势 52 = 420；56% 缺血满势 1.224x = 514.08；
                        // 护甲 100 无视 25% 后有效护甲 75 -> 减免 100/175 = 0.571428 -> 预期伤害 293.76，加上普通刀痕 60
                        float actualDamage = 500f - t3.getHealth();
                        h.assertTrue(Math.abs(actualDamage - 353.76f) < 1.0f,
                                "Empowered WuSheng must apply 40%-cap execute and 25% armor ignore: expected ~353.76, actual=" + actualDamage);
                    }

                    // Arena 4: 满势残月三式（验证 5.5 格追斩与末斩月痕随收尾归鞘引爆）
                    if (age == 2) {
                        ShuoCombat.addGauge(p4, 100);
                        SkillSystem.cast(p4, 3); // 首段（满势 2t 前摇）
                    }
                    if (age == 7) {
                        t4.setPos(o4.add(0, 0, 6.2)); // 拉远到 6.2 格，测试满势 5.5 格追斩
                        CrescentGesture.input(p4, age, Edge.PRESS);
                    }
                    if (age == 10) {
                        CrescentGesture.input(p4, 7, Edge.HOLD);
                    }
                    if (age == 20) {
                        CrescentGesture.input(p4, age, Edge.PRESS);
                        CrescentGesture.input(p4, age, Edge.TAP);
                    }
                    if (age == 26) {
                        h.assertTrue(ShuoBladeMarks.countOnTarget(p4, t4.getUUID()) == 1,
                                "Empowered third crescent must apply Moon Blade Mark");
                        a4AfterThird[0] = t4.getHealth();
                    }
                    if (age == 45) {
                        float expectedMoonLock = 187f * 0.35f * (1 + ShuoBladeMarks.SHEATHE_LOCK_BONUS);
                        float actualMoonBurst = a4AfterThird[0] - t4.getHealth();
                        h.assertTrue(!ShuoCombat.drawn(p4) && Math.abs(actualMoonBurst - expectedMoonLock) < 0.5f,
                                "Resheathing after empowered Three Crescents must detonate Moon Mark: expected=" + expectedMoonLock + " actual=" + actualMoonBurst);
                    }

                    // Arena 5: 刀痕自然到期（不归鞘）只结算基础伤害 47.6
                    if (age == 2) {
                        SkillSystem.cast(p5, 2); // 普通收鞘一闪
                    }
                    if (age == 20) {
                        h.assertTrue(Math.abs(t5.getHealth() - 928.6f) < 0.1f && ShuoBladeMarks.countOnTarget(p5, t5.getUUID()) == 1,
                                "Without resheathing, YiShan mark must remain pending at tick 20");
                    }
                    if (age == 76) {
                        h.assertTrue(Math.abs(t5.getHealth() - 881.0f) < 0.2f && ShuoBladeMarks.count(p5) == 0,
                                "Expired Blade Mark without resheathing must deal base 47.6 damage only; hp=" + t5.getHealth()
                                        + " marks=" + ShuoBladeMarks.count(p5) + " alive=" + t5.isAlive()
                                        + " dist=" + t5.distanceTo(p5) + " time=" + p5.level().getGameTime());
                    }

                    // 推进所有 arena 位移与 runtime tick
                    for (int i = 0; i < players.size(); i++) {
                        var p = players.get(i);
                        if (AbilityRuntime.moving(p)) {
                            Vec3 end = switch (i) {
                                case 0 -> age < 12 ? origins.get(0).add(0, 0, -3) : origins.get(0).add(0, 0, 10);
                                case 3 -> origins.get(3).add(0, 0, 15);
                                case 4 -> origins.get(4).add(0, 0, 5.5);
                                case 5 -> origins.get(5).add(0, 0, 8);
                                default -> p.position();
                            };
                            p.move(MoverType.SELF, AbilityTargeting.clampPrediction(p.position(), end, p.getDeltaMovement()));
                        }
                        AbilityRuntime.tick(p);
                    }

                    checkExtension(h, sweep, front, behind, age);
                    if (age == 104) {
                        var cast = AbilityRuntime.context(p0, FirstGroupSkills.node("shuo", 4));
                        float before = t0.getHealth();
                        for(int amount : new int[]{10,20,30,40,50}) ShuoBladeMarks.apply(cast,t0,amount,0,0);
                        h.assertTrue(Math.abs(before-t0.getHealth()-10)<.01 && ShuoBladeMarks.count(p0)==4,
                                "Fifth mark settles oldest at base damage");
                        h.assertTrue(ShuoBladeMarks.detonateAll(p0,true)==4 && Math.abs(before-t0.getHealth()-178)<.1
                                && ShuoBladeMarks.detonateAll(p0,true)==0,"Only remaining four marks receive lock bonus once");
                        // 清理验证
                        ShuoBladeMarks.apply(AbilityRuntime.context(p0, FirstGroupSkills.node("shuo", 4)), t0, 50, 0, 0);
                        h.assertTrue(ShuoBladeMarks.count(p0) == 1, "Mark applied before clear");
                        AbilityRuntime.clear(p0);
                        h.assertTrue(ShuoBladeMarks.count(p0) == 0 && !ShuoCombat.inFollowupWindow(p0),
                                "AbilityRuntime.clear must wipe ShuoBladeMarks and followup state");
                        done[0] = true;
                        cleanup.run();
                        System.out.println("[MYRIAD-SHUO-IAIDO-REWORK] PASS: full-edge deep wound + sheathe-lock +20%, JianQie counter instant-resheathe + zero-windup DuanLiu, empowered WuSheng 40% execute + 25% armor ignore, empowered CanYue 5.5-block chase + moon mark lock, expiry fallback, 100t extension cap, buffered links & clear cleanup");
                        h.succeed();
                    }
                } catch (Throwable e) {
                    done[0] = true;
                    cleanup.run();
                    throw e;
                }
            });
        }
    }

    // Inject the initial marks and bypass cooldown to exercise three real sweep hit tests.
    private static void checkExtension(GameTestHelper h, ServerPlayer p, LivingEntity front, LivingEntity behind, int age) {
        if (age == 2) {
            ShuoCombat.basic(p);
            var cast = AbilityRuntime.context(p, FirstGroupSkills.node("shuo", 4));
            ShuoBladeMarks.apply(cast, front, 10, 0, 0);
            ShuoBladeMarks.apply(cast, behind, 10, 0, 0);
        }
        if (age == 10 || age == 25 || age == 40) {
            var sweep = FirstGroupSkills.node("shuo", 3);
            sweep.release(AbilityRuntime.context(p, sweep));
        }
        if (age == 62) h.assertTrue(ShuoBladeMarks.countOnTarget(p, behind.getUUID()) == 0
                && Math.abs(behind.getHealth() - 990) < .1, "Missed mark expires at 60 ticks");
        if (age == 101) h.assertTrue(ShuoBladeMarks.countOnTarget(p, front.getUUID()) == 1,
                "Swept mark survives through tick 99");
        if (age == 102) h.assertTrue(ShuoBladeMarks.count(p) == 0,
                "Repeated sweeps cannot extend a mark past tick 100");
    }

    private static void checkBuffer(GameTestHelper h, java.util.List<ServerPlayer> actors, int age) {
        if (age == 20) {
            for (var p : actors.subList(0, 4)) {
                AbilityRuntime.clear(p);
                var data = PlayerDataProvider.get(p);
                data.setMana(700);
                data.setCooldown("shuo_qiaofan", 0);
                ShuoCombat.basic(p);
                ShuoCombat.sheathe(p);
            }
        }
        if (age == 26) {
            for (var p : actors.subList(0, 4)) SkillSystem.cast(p, 1);
            AbilityRuntime.cancel(actors.get(0));
            AbilityRuntime.clear(actors.get(1));
            PlayerDataProvider.get(actors.get(2)).setCooldown("shuo_qiaofan", 40);
            PlayerDataProvider.get(actors.get(3)).setMana(0);
            SkillSystem.cast(actors.get(3), 3);
            PlayerDataProvider.get(actors.get(3)).setMana(700);
        }
        if (age == 30) {
            for (int i = 0; i < 3; i++) h.assertTrue(PlayerDataProvider.get(actors.get(i)).getMana() == 700,
                    "Cancel, reset and new cooldown must prevent payment, case " + i);
            h.assertTrue(PlayerDataProvider.get(actors.get(3)).getCooldown("shuo_qiaofan") > 0,
                    "An unaffordable later press must not displace a valid one");
        }
        var moon = actors.get(4);
        var replace = actors.get(5);
        if (age == 2) {
            for (var p : actors.subList(0, 4)) {
                ShuoCombat.basic(p);
                ShuoCombat.sheathe(p);
            }
            for (var p : actors.subList(4, 6)) {
                ShuoCombat.addGauge(p, 100);
                SkillSystem.cast(p, 3);
                CrescentGesture.input(p, 1, Edge.PRESS);
                CrescentGesture.input(p, 1, Edge.TAP);
            }
            SkillSystem.cast(replace, 1);
        }
        if (age == 5) {
            h.assertTrue(AbilityRuntime.channeling(moon), "Accelerated first cut must accept a buffered tap");
            CrescentGesture.input(moon, 1, Edge.PRESS);
            SkillSystem.cast(actors.get(0), 1); // Five ticks before lock
        }
        if (age == 7) {
            for (var p : actors.subList(1, 4)) SkillSystem.cast(p, 1);
            PlayerDataProvider.get(actors.get(2)).setMana(0);
            PlayerDataProvider.get(actors.get(3)).setBuff("g1_stun", 1);
        }
        if (age == 8) PlayerDataProvider.get(actors.get(3)).setBuff("g1_stun", 0);
        if (age == 11) {
            for (int i = 0; i < 4; i++) {
                var data = PlayerDataProvider.get(actors.get(i));
                h.assertTrue((data.getCooldown("shuo_qiaofan") > 0) == (i == 1),
                        "Only an affordable, uninterrupted press within three ticks fires, case " + i);
            }
            h.assertTrue(PlayerDataProvider.get(moon).getBuff("g1_shuo_moon_2") > 0
                    && !AbilityRuntime.channeling(moon), "Duplicate gesture cannot start a third cut");
            h.assertTrue(PlayerDataProvider.get(replace).getCooldown("shuo_qiaofan") > 0
                    && PlayerDataProvider.get(replace).getBuff("g1_shuo_moon_2") == 0,
                    "Latest W replaces buffered R and waits for recovery");
        }
    }
}
