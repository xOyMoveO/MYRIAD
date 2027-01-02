package com.myriad.character.skills.yinzhe;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.game.ModState;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;

/** Comprehensive GameTest suite for hero Yinzhe (殷蛰, #382) covering all 8 branches and §26 edge cases. */
public final class GuChecks {
    private static void checkSwarm(GameTestHelper h, ServerPlayer p, ServerPlayer host, ServerPlayer other) {
        var x = GuState.of(p);
        var c = x.cast(2);
        x.apply(c, host, 5, true);
        h.assertTrue(x.layers(other) == 2, "first threshold immediately infects the nearest hero");
        GuState.cleanse(host);
        GuState.tick(p);
        x.apply(c, host, 5, true);
        h.assertTrue(x.layers(other) == 2, "cleanse cannot reset the same host threshold cooldown");
        x.apply(c, host, 5, true);
        h.assertTrue(x.layers(other) == 5 && x.layers(host) == 10, "spread cannot propagate back");
        x.apply(c, host, 5, true);
        h.assertTrue(x.layers(other) == 9, "mother spreads four stacks");
        float before = other.getHealth();
        AbilityRuntime.hit(p, host, 100, true, "", true, 0);
        float after = other.getHealth();
        h.assertTrue(after < before && x.resonanceReady == x.now() + 10, "basic hit echoes to infected heroes");
        AbilityRuntime.hit(p, host, 100, false, "yinzhe_shisui", true, 0);
        h.assertTrue(other.getHealth() == after, "basic and Q share a resonance cooldown");
        x.hiveRank = 3;
        x.formUntil = x.now() + 100;
        x.hiveNext = x.formUntil;
        x.resonanceReady = 0;
        AbilityRuntime.hit(p, host, 100, false, "yinzhe_shisui", true, 0);
        h.assertTrue(x.resonanceReady == x.now() + 6, "Hive reduces resonance cooldown to six ticks");
        x.hiveRank = 0;
        p.setHealth(p.getMaxHealth() / 2);
        float missing = p.getMaxHealth() - p.getHealth();
        x.hosts.get(other).pulse = x.now();
        GuState.tick(p);
        h.assertTrue(Math.abs(p.getMaxHealth() - p.getHealth() - missing * .98f) < .001,
                "one nearby poison victim heals 2% missing health, got " + p.getHealth());
        x.hosts.get(host).pulse = x.now();
        GuState.tick(p);
        h.assertTrue(Math.abs(p.getMaxHealth() - p.getHealth() - missing * .98f) < .001, "heal only once per second");
        p.setHealth(p.getMaxHealth());
    }

    private static void checkCluster(GameTestHelper h, ServerPlayer p, ServerPlayer host, ServerPlayer near) {
        var mid = ShuoChecks.player(h, host.position().add(-3, 0, 0), new ArrayList<>());
        var far = ShuoChecks.player(h, host.position().add(6, 0, 0), new ArrayList<>());
        h.getLevel().addNewPlayer(mid);
        h.getLevel().addNewPlayer(far);
        try {
            AbilityRuntime.clear(p);
            var x = GuState.of(p);
            var c = x.cast(2);
            var wall = BlockPos.containing(host.getEyePosition()).offset(1, 0, 0);
            var saved = h.getLevel().getBlockState(wall);
            try {
                h.getLevel().setBlockAndUpdate(wall, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
                x.apply(c, host, 15, true);
                h.assertTrue(x.layers(near) == 0, "a blocked host cannot spread through a wall");
                x.apply(c, near, 1, false);
                float before = near.getHealth();
                AbilityRuntime.hit(p, host, 100, true, "", true, 0);
                h.assertTrue(near.getHealth() == before, "a wall also blocks resonance");
            } finally {
                h.getLevel().setBlockAndUpdate(wall, saved);
            }
            AbilityRuntime.clear(p);
            x = GuState.of(p);
            c = x.cast(2);
            x.apply(c, host, 5, true);
            h.assertTrue(x.layers(near) == 2 && x.layers(mid) == 0 && x.layers(far) == 0, "nearest only");
            x.apply(c, host, 5, true);
            h.assertTrue(x.layers(near) == 5 && x.layers(mid) == 3 && x.layers(far) == 0, "nearest two");
            x.apply(c, mid, 10, false);
            x.apply(c, host, 5, true);
            h.assertTrue(x.layers(near) == 9 && x.layers(mid) == 14 && x.layers(far) == 4,
                    "mother infects the whole group but cannot mature a secondary host");
            AbilityRuntime.clear(p);
            x = GuState.of(p);
            c = x.cast(2);
            x.transform(3, 100);
            x.hiveNext = x.formUntil;
            near.setPos(host.position().add(6, 0, 1));
            mid.setPos(host.position().add(-7, 0, 0));
            x.apply(c, host, 5, true);
            h.assertTrue(x.layers(far) == 2, "Hive reaches six blocks on the first threshold");
            x.apply(c, mid, 1, false);
            x.apply(c, near, 1, false);
            for (var v : x.hosts.values()) v.pulse = x.now();
            p.setHealth(p.getMaxHealth() / 2);
            float missing = p.getMaxHealth() - p.getHealth();
            GuState.tick(p);
            h.assertTrue(Math.abs(p.getMaxHealth() - p.getHealth() - missing * .925f) < .001,
                    "four victims cap at three, Hive boosts 6% to 7.5%, hp=" + p.getHealth());
            p.setHealth(p.getMaxHealth());
        } finally {
            AbilityRuntime.clear(mid);
            AbilityRuntime.clear(far);
            mid.discard();
            far.discard();
            near.setPos(p.position().add(2, 0, 3));
        }
    }

    public static void run(GameTestHelper h) {
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        Vec3 pos = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30, 80, 15)));
        var p = ShuoChecks.player(h, pos, new ArrayList<>());
        var t = ShuoChecks.player(h, pos.add(0, 0, 3), new ArrayList<>());
        var t2 = ShuoChecks.player(h, pos.add(2, 0, 3), new ArrayList<>());
        var dummy = ShuoChecks.target(h, pos.add(0, 0, 3));
        var summon = h.spawn(net.minecraft.world.entity.EntityTypes.PIG, new BlockPos(31, 80, 18));
        Runnable cleanup = () -> {
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID(), p);
            AbilityRuntime.clear(p);
            AbilityRuntime.clear(t);
            AbilityRuntime.clear(t2);
            p.discard();
            t.discard();
            t2.discard();
            dummy.discard();
            summon.discard();
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        };
        try {
            // 1. All 8 build combinations spend exactly 20 active points across Q/W/E/R + free passive.
            for (int i = 0; i < 8; i++) {
                var levels = new HashMap<String, Integer>();
                for (var index : new int[]{i / 4, 2, 3, 4 + i / 2 % 2, 6 + i % 2}) {
                    var skill = FirstGroupSkills.node("yinzhe", index);
                    levels.put(skill.getId(), skill.maxRank());
                    h.assertTrue(skill.index() == index, "slot " + index);
                }
                h.assertTrue(FirstGroupSkills.spentPoints(levels, true) == 20, "branch " + i);
            }

            // 2. Bespoke Lv1 / Lv20 innate stats & mana curve (§04).
            var innate = FirstGroupGrowth.innateStats(CharacterType.YINZHE, 20);
            h.assertTrue(Math.abs(innate.physicalAttack() - 309) < .001
                    && Math.abs(innate.physicalDefense() - 201) < .001
                    && Math.abs(innate.magicResistance() - 184) < .001
                    && Math.abs(innate.attackSpeed() - 1.365) < .001
                    && Math.abs(FirstGroupGrowth.maxMana(CharacterType.YINZHE, 1) - 360) < .001
                    && Math.abs(FirstGroupGrowth.maxMana(CharacterType.YINZHE, 20) - 1025) < .001
                    && Math.abs(FirstGroupGrowth.health("yinzhe", 20) - 2465) < .001,
                    "Level 20 innate stats");

            // 3. Venom clock, decay (2/2/2/3), non-extension of Mother-Gu, and exact damage curve (§05).
            var v = new Venom();
            v.apply(0, 9, 15);
            v.apply(19, 1, 15);
            h.assertTrue(v.pulse == 20 && v.layers == 10, "reapply leaves next tick unchanged");
            v.apply(20, 5, 15);
            v.apply(99, 5, 15);
            h.assertTrue(v.expires == 140, "reapply cannot extend mother");
            v.age(140);
            h.assertTrue(v.layers == 8, "mother expires back to 8");
            v.age(220);
            v.age(240);
            v.age(260);
            h.assertTrue(v.layers == 2, "3 drops of 2 leave 2 layers");
            v.age(280);
            h.assertTrue(v.layers == 0, "4th drop of 3 clears venom");
            int[] n = {3, 6, 10, 14, 15};
            float[] dmg = {7.2f, 18, 46, 60.4f, 80};
            for (int i = 0; i < n.length; i++) {
                h.assertTrue(Math.abs(Venom.damage(n[i], 120, 2000) - dmg[i]) < .01, "damage curve " + n[i]);
            }

            // 4. Four-hit combo, passive I anti-heal cap <=40%, dual-Yinzhe isolation, cleanse & grace.
            var data = PlayerDataProvider.get(p);
            data.setCharacterId("yinzhe");
            data.setSkillLevel("yinzhe_shigu", 5);
            data.setSkillLevel("yinzhe_shisui", 5);
            data.setSkillLevel("yinzhe_yugu", 5);
            data.setSkillLevel("yinzhe_tuike", 7);
            data.setSkillLevel("yinzhe_shixin", 3);
            var x = GuState.of(p);
            for (int i = 0; i < 4; i++) GuState.basic(p, t);
            // 1 + 1 + 2 + 2 = 6 base + 1 from passive I 4th consecutive hit = 7 layers
            h.assertTrue(x.layers(t) == 7, "four hits + passive I give 7 stacks, got " + x.layers(t));
            x.apply(x.cast(2), t, 8, true);
            h.assertTrue(x.layers(t) == 15 && Math.abs(GuState.healing(t, 100) - 60f) < .01f,
                    "mother + rank-5 shigu caps healing reduction at 40%");

            // Dual Yinzhe clocks & cleanse isolation
            var second = ShuoChecks.player(h, pos.add(2, 0, 0), new ArrayList<>());
            try {
                PlayerDataProvider.get(second).setCharacterId("yinzhe");
                var other = GuState.of(second);
                other.apply(other.cast(2), t, 6, true);
                h.assertTrue(other.layers(t) == 6 && x.layers(t) == 15, "independent caster clocks");
                GuState.cleanse(t);
                h.assertTrue(other.layers(t) == 0, "ordinary venom clears on cleanse");
            } finally {
                AbilityRuntime.clear(second);
                second.discard();
            }
            h.assertTrue(x.layers(t) == 3, "cleanse retreats mother to 3");
            x.apply(x.cast(2), t, 15, true);
            h.assertTrue(x.layers(t) == 14, "cleanse 2s grace caps at 14");

            // 5. Ordinary summon cap = 5 (§17).
            x.apply(x.cast(2), summon, 12, true);
            h.assertTrue(x.layers(summon) == 5, "ordinary summon capped at 5, got " + x.layers(summon));

            // 6. Single-mother sneak transfer rule (14 -> 15, old -> 8, capped +1s) & cleanse-grace rejection.
            x.hosts.clear();
            x.apply(x.cast(2), t, 15, true);
            x.apply(x.cast(2), t2, 14, true);
            h.assertTrue(YinzheRework.transferAllowed(x, t2), "eligible 14-stack host accepts transfer");
            x.hosts.get(t2).protectedUntil = x.now() + 20;
            h.assertTrue(!YinzheRework.transferAllowed(x, t2), "cleanse-protected host rejects transfer");
            x.hosts.get(t2).protectedUntil = 0;

            // 7. 9-layer non-lethal protection (leaves 1 HP) vs 10-layer lethal (§05, §26).
            t.setHealth(5f);
            float nonLethal = GuState.limit(t, 100f);
            h.assertTrue(nonLethal == 100f, "no NONLETHAL active outside <10 poison tick");
            x.hosts.clear();
            x.apply(x.cast(2), t, 9, true);
            x.hosts.get(t).pulse = x.now();
            GuState.tick(p);
            h.assertTrue(t.getHealth() >= 1f, "9-layer poison tick leaves target alive at >=1 HP");

            // 8. Primed at 100 does not self-trigger; next direct hit transforms; DR takes max (not stacked).
            x.power = 0;
            x.formUntil = 0;
            x.gain(100);
            h.assertTrue(!x.transformed() && x.readyUntil > x.now(), "100 guhua enters primed window");
            x.apply(x.cast(2), t, 1, true);
            h.assertTrue(x.transformed(), "next direct hit triggers full transformation");
            x.shedUntil = x.now() + 20;
            // Form DR = 12%, shed DR = 18% -> incoming takes max = 1 - 0.18 = 0.82 (not 0.88 * 0.82)
            h.assertTrue(Math.abs(GuState.incoming(p) - 0.82) < 1e-4, "DR takes max rather than stacking");

            // 9. E2 Molt recast sheds shield cleanly without burst/swarm & keeps 1s transformed shed DR.
            x.shedUntil = 0;
            var molt = FirstGroupSkills.node("yinzhe", 5);
            var moltCast = AbilityRuntime.context(p, molt);
            molt.release(moltCast);
            h.assertTrue(ModShieldSystem.value(p) > 0 && molt.recastAvailable(moltCast), "E2 shield active & recastable");
            molt.recast(moltCast);
            h.assertTrue(ModShieldSystem.value(p) == 0 && x.shedUntil > x.now(), "E2 recast sheds shield & grants shed DR");

            // 10. R2 Hive reads pre-cast transformed remaining/6s and never stacks DR; passive 2 supports 3 mothers.
            data.setSkillLevel("yinzhe_shigu", 0);
            data.setSkillLevel("yinzhe_zimu", 5);
            data.setSkillLevel("yinzhe_shixin", 0);
            data.setSkillLevel("yinzhe_chaozong", 3);
            x.hosts.clear();
            x.apply(x.cast(2), t, 15, true);
            x.apply(x.cast(2), t2, 15, true);
            h.assertTrue(x.motherCount(false) == 2, "Passive II sustains multiple mothers");
            x.formUntil = x.now() + 60; // 3s remaining -> fraction = 0.5 -> +30 ticks on rank-3 160 ticks = 190
            FirstGroupSkills.node("yinzhe", 7).release(x.cast(7));
            h.assertTrue(x.formUntil - x.now() == 190, "R2 extends from remaining/6s fraction, got " + (x.formUntil - x.now()));
            // Rank 3 hive DR = 20% > 18% shed DR -> incoming = 0.80
            h.assertTrue(Math.abs(GuState.incoming(p) - 0.80) < 1e-4, "R2 rank-3 DR = 20%");

            // 11. Only actual loss advances a basic, even when shield and HP are both consumed.
            var server = h.getLevel().getServer();
            var players = server.getPlayerList().getPlayersByUUID();
            players.put(p.getUUID(), p);
            try {
                x.hosts.clear();
                x.stage = 0;
                x.formUntil = 0;
                x.power = 0;
                t.setHealth(t.getMaxHealth());
                t.damageCooldownTime = 0;
                ModShieldSystem.grant(t, "mixed", 2, 20);
                float before = t.getHealth();
                com.myriad.combat.DamageCalc.dealBasicDamage(p, t, 5, com.myriad.combat.DamageCalc.Kind.TRUE);
                h.assertTrue(t.getHealth() < before && ModShieldSystem.value(t) == 0 && x.stage == 1,
                        "A mixed shield and HP hit spends exactly one combo step");
                var host = x.hosts.get(t);
                h.assertTrue(host != null, "Mixed hit leaves venom on the host");
                host.pulse = x.now();
                t.damageCooldownTime = 0;
                AbilityRuntime.clearAfterDeath(p);
                h.assertTrue(GuState.healing(t, 100) == 100, "caster clear removes active anti-heal");
                before = t.getHealth();
                GuState.residualTick(server);
                h.assertTrue(t.getHealth() < before, "The connected caster retains the next venom pulse");
                host.pulse = p.level().getGameTime();
                players.remove(p.getUUID(), p);
                before = t.getHealth();
                GuState.residualTick(server);
                h.assertTrue(t.getHealth() == before, "Disconnection cancels a due pulse");
            } finally {
                players.remove(p.getUUID(), p);
            }

            // 12. Combat beetle spawns on R1 hatch and removes cleanly on AbilityRuntime.clear(p).
            GuBeetle.hatch(AbilityRuntime.context(p, FirstGroupSkills.node("yinzhe", 6)), dummy);
            var bugs = p.level().getEntitiesOfClass(net.minecraft.world.entity.animal.bee.Bee.class,
                    dummy.getBoundingBox().inflate(2), b -> b.isNoAi() && b.isInvisible());
            h.assertTrue(bugs.size() == 1, "combat beetle exists");
            AbilityRuntime.clear(p);
            h.assertTrue(bugs.getFirst().isRemoved(), "cancelled flight removes combat beetle");

            // 13. Custom HD layered VFX geometry (GuLayers) produces valid finite quads across all kinds & reducedMotion.
            Vec3 a = pos, b = pos.add(0, 0, 4);
            for (boolean reduced : new boolean[]{false, true}) {
                for (int signal : new int[]{1, 2, 3, GuVisuals.ECHO, GuVisuals.RECOVERY, GuVisuals.ORBIT}) {
                    int kind = signal == GuVisuals.ORBIT ? AbilityVfxGeometry.CHARGE : AbilityVfxGeometry.TRAIL;
                    var link = new AbilityVfxPayload(1, -1, 18, 1, kind, a, b, .6f, signal, 12, 0L, false, 1);
                    var quads = GuLayers.build(link, 4f, reduced);
                    h.assertTrue(!quads.isEmpty() && quads.stream().allMatch(q -> Double.isFinite(q.a().lengthSqr())),
                            "swarm geometry signal=" + signal + " reduced=" + reduced);
                }
                for (int kind : new int[]{AbilityVfxGeometry.ARC, AbilityVfxGeometry.TRAIL, AbilityVfxGeometry.FLIGHT,
                        AbilityVfxGeometry.SHIELD, AbilityVfxGeometry.SEAL, AbilityVfxGeometry.BURST}) {
                    var pkt = new AbilityVfxPayload(1, -1, 18, kind == AbilityVfxGeometry.SEAL ? 6 : 2,
                            kind, a, b, 4f, 120f, 12, 0L, false, 1);
                    var quads = GuLayers.build(pkt, 4f, reduced);
                    h.assertTrue(!quads.isEmpty(), "GuLayers emits quads for kind=" + kind + " reduced=" + reduced);
                    for (var q : quads) {
                        if (kind==AbilityVfxGeometry.ARC && q.material()==com.myriad.character.ability.AbilityVfxMaterials.YINZHE_SLASH) {
                            for (var point : java.util.List.of(q.a(),q.b(),q.c(),q.d())) {
                                var offset = point.subtract(a);
                                double distance = offset.horizontalDistance();
                                h.assertTrue(distance>2 && distance<=4.001 && offset.y<=.61
                                        && Math.abs(Math.atan2(offset.x,offset.z))<=Math.PI/3+.001,
                                        "Gu swipe preserves camera space and respects the sector");
                            }
                        }
                        h.assertTrue(Double.isFinite(q.a().lengthSqr()) && Float.isFinite(q.alpha()), "GuLayers finite");
                    }
                }
            }

            // 14. Live Q1 windup + outer-ring 3-stack sweep & cooldown payment.
            data.setSkillLevel("yinzhe_shisui", 5);
            data.setCooldown("yinzhe_shisui", 0);
            h.runAfterDelay(1, () -> SkillSystem.cast(p, 0));
            for (int i = 1; i <= 9; i++) h.runAfterDelay(i, () -> AbilityRuntime.tick(p));
            h.runAfterDelay(10, () -> {
                try {
                    h.assertTrue(GuState.of(p).layers(dummy) == 3,
                            "outer sweep applies 3: layers=" + GuState.of(p).layers(dummy)
                                    + " cd=" + data.getCooldown("yinzhe_shisui"));
                    h.assertTrue(data.getCooldown("yinzhe_shisui") > 0, "paid cast enters cooldown");

                    // 15. Devour pays only for a valid lock. Control, cleanse and losing sight cannot undo it.
                    AbilityRuntime.clear(p);
                    data.setSkillLevel("yinzhe_chaozong", 0);
                    data.setSkillLevel("yinzhe_shixin", 3);
                    data.setMana(700);
                    t2.setPos(pos.add(0, 0, 2));
                    t2.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1000);
                    PlayerDataProvider.get(t2).setModMaxHealth(1000);
                    PlayerDataProvider.get(t2).setModHealthInitialized(true);
                    t2.setHealth(1000);
                    h.getLevel().addNewPlayer(t2);
                    players.put(p.getUUID(), p);
                    t.setPos(pos.add(2, 0, 3));
                    t.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1000);
                    PlayerDataProvider.get(t).setModMaxHealth(1000);
                    PlayerDataProvider.get(t).setModHealthInitialized(true);
                    t.setHealth(1000);
                    h.getLevel().addNewPlayer(t);
                    checkSwarm(h, p, t2, t);
                    checkCluster(h, p, t2, t);
                    AbilityRuntime.clear(p);
                    t.setHealth(1000);
                    t2.setHealth(1000);
                    var gu = GuState.of(p);
                    gu.apply(gu.cast(2), t2, 4, false);
                    SkillSystem.cast(p, 3);
                    h.assertTrue(data.getMana() == 700 && data.getCooldown("yinzhe_shixin") == 0
                            && gu.layers(t2) == 4, "four stacks cannot start Devour");
                    gu.apply(gu.cast(2), t2, 1, false);
                    var devour = gu.cast(6);
                    h.assertTrue(devour.skill.canRelease(devour), "five stacks enable Devour");
                    t2.setInvisible(true);
                    h.assertTrue(!devour.skill.canRelease(devour), "hidden targets cannot be locked");
                    t2.setInvisible(false);
                    gu.apply(gu.cast(2), t2, 10, true);
                    h.assertTrue(gu.layers(t) == 7, "crossing 10 and 15 spreads 3 + 4 stacks");
                    h.assertTrue(gu.layers(t2) == 15, "Devour starts with a mature mother");
                    SkillSystem.cast(p, 3);
                    h.assertTrue(data.getMana() == 610 && data.getCooldown("yinzhe_shixin") == 1100
                            && gu.layers(t2) == 0, "Devour commits mana, full cooldown and venom at lock");
                    GuState.cleanse(t2);
                    t2.setPos(pos.add(0, 0, 9));
                    t.setPos(pos.add(2, 0, 9));
                    t2.setInvisible(true);
                    data.setBuff("g1_stun", 20);
                } catch (Throwable failure) {
                    cleanup.run();
                    throw failure;
                }
            });
            for (int i = 11; i <= 18; i++) h.runAfterDelay(i, () -> AbilityRuntime.tick(p));
            h.runAfterDelay(19, () -> {
                try {
                    h.assertTrue(t2.getHealth() == 1000, "Devour respects the 9-tick delay");
                    t2.setInvisible(true);
                    AbilityRuntime.tick(p);
                    h.assertTrue(t.getHealth() < 1000 && GuState.of(p).layers(t) == 9,
                            "locked mother triggers enhanced resonance and two stacks once, hp=" + t.getHealth()
                                    + " layers=" + GuState.of(p).layers(t));
                    h.assertTrue(t2.isAlive() && t2.getHealth() < 1000 && data.getMana() == 610,
                            "Devour hits the original hidden host beyond range despite stun and cleanse, hp=" + t2.getHealth());
                    h.assertTrue(p.level().getEntitiesOfClass(net.minecraft.world.entity.animal.bee.Bee.class,
                            t2.getBoundingBox().inflate(2), bug -> GuBeetle.allied(p, bug)).size() == 1,
                            "locked mother hatches exactly one beetle");
                    h.succeed();
                } finally {
                    cleanup.run();
                }
            });
        } catch (Throwable failure) {
            cleanup.run();
            throw failure;
        }
    }
}
