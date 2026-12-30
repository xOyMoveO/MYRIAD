package com.myriad.game.balance;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.DamageCalc;
import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.GameTestArena;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/** Equal-budget, scripted server pressure. A surviving target is right-censored, never a zero TTK. */
public final class QingluoPressure {
    private static final int END = 440, WARMUP = 24;
    private enum Route { NONE, ARRAY, THREAD, GROVE, WARD }

    public static void run(GameTestHelper h) {
        var arena = GameTestArena.open(h, "qingluo_pressure");
        var rules = h.getLevel().getGameRules();
        boolean regen = rules.get(GameRules.NATURAL_HEALTH_REGENERATION);
        boolean free = TrainingMode.isNoGoldCost();
        arena.onCleanup(() -> {
            rules.set(GameRules.NATURAL_HEALTH_REGENERATION, regen, h.getLevel().getServer());
            TrainingMode.setNoGoldCost(free);
        });
        try {
            rules.set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());
            TrainingMode.setNoGoldCost(false);
            var trials = new ArrayList<Trial>();
            for (int level : List.of(12, 20))
                for (int attackers : List.of(1, 2))
                    for (boolean burst : List.of(false, true))
                        for (var route : Route.values())
                            trials.add(new Trial(h, arena, trials.size(), level, attackers, burst, route));
            for (int delay = 1; delay <= WARMUP + END; delay++) {
                int tick = delay - WARMUP;
                arena.scheduleTick(delay, () -> {
                    for (Trial trial : trials) trial.step(tick);
                    if (tick == END) arena.succeed("[QINGLUO-PRESSURE] PASS " + trials.size());
                });
            }
        } catch (RuntimeException | Error failure) {
            arena.failFirst(failure);
            throw failure;
        }
    }

    private static final class Trial {
        final GameTestHelper h;
        final int level, attackers;
        final boolean burst;
        final Route route;
        final Vec3 center;
        final List<ServerPlayer> actors = new ArrayList<>();
        final ServerPlayer caster, target, first, second;
        final float start;
        double damage, absorbed;
        int killed = -1, casts, hits, ultimates;
        final String[] ids;

        Trial(GameTestHelper h, GameTestArena arena, int index, int level, int attackers, boolean burst, Route route) {
            this.h = h;
            this.level = level;
            this.attackers = attackers;
            this.burst = burst;
            this.route = route;
            center = arena.allocateFloor("trial" + index, new BlockPos(5 + index % 4 * 22,
                    85 + index / 8 * 18, 5 + index / 4 % 2 * 22), -5, 5, -7, 8, 4);
            caster = actor(arena, "qingluo", -6, Faction.GUARDIAN);
            target = actor(arena, "chixiao", 0, Faction.GUARDIAN);
            first = actor(arena, "yingxiao", 2.4, Faction.DESTRUCTION);
            second = actor(arena, "tianxing", 4, Faction.DESTRUCTION);
            int points = level == 12 ? 4 : 8;
            for (var player : actors) {
                var data = PlayerDataProvider.get(player);
                data.setGold(level == 12 ? 2000 : 6500);
                for (int i = 0; i < points; i++)
                    h.assertTrue(FirstGroupGrowth.buy(player, data, player == caster ? "wisdom" : "strength"), "purchase");
            }
            var data = PlayerDataProvider.get(caster);
            h.assertTrue(AttributeSpecializations.choose(caster, data, Option.BLESSING, points), "blessing");
            boolean link = route == Route.THREAD || route == Route.WARD;
            ids = new String[]{"g2_qingluo_n1", "g2_qingluo_n2", link ? "g2_qingluo_mb" : "g2_qingluo_ma",
                    link ? "g2_qingluo_ub" : "g2_qingluo_ua"};
            PlayerDataProvider.upgradeSkill(caster, "g2_qingluo_pa");
            int[] ranks = level == 12 ? new int[]{4, 1, 4, 3} : new int[]{5, 5, 7, 3};
            for (int i = 0; i < 4; i++) {
                for (int k = 0; k < ranks[i]; k++) PlayerDataProvider.upgradeSkill(caster, ids[i]);
                h.assertTrue(data.skillLevel(ids[i]) == ranks[i], "legal " + ids[i]);
            }
            start = target.getHealth();
        }

        private ServerPlayer actor(GameTestArena arena, String role, double z, Faction side) {
            var player = arena.trackActor(ShuoChecks.player(h, center.add(0, 0, z), new ArrayList<>()), true);
            actors.add(player);
            arena.onCleanup(() -> BaseRules.logout(player));
            var data = PlayerDataProvider.get(player);
            data.setCharacterId(role);
            data.setFaction(side);
            data.setLevel(level);
            data.refundAllSkillPointsForTraining();
            PlayerDataProvider.applyChosenCharacter(player, data);
            player.getAttribute(ModAttributes.HEALTH_REGEN).setBaseValue(0);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
            h.getLevel().addNewPlayer(player);
            return player;
        }

        void cast(int slot) {
            var d = PlayerDataProvider.get(caster);
            var skill = FirstGroupSkills.byId(ids[slot]);
            if (d.getCooldown(ids[slot]) > 0 || d.getMana() < skill.getManaCost() || d.getBuff("g1_stun") > 0) return;
            Vec3 aim = skill.needsPoint() ? target.position()
                    : (slot == 1 ? first : target).getBoundingBox().getCenter();
            Vec3 delta = aim.subtract(caster.getEyePosition());
            caster.setYRot((float) -Math.toDegrees(Math.atan2(delta.x, delta.z)));
            caster.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
            com.myriad.character.SkillSystem.cast(caster, slot);
            if (skill.needsPoint() && d.getPlacementType() != 0) AbilityRuntime.confirm(caster);
            if (d.getCooldown(ids[slot]) > 0) {
                casts++;
                if (slot == 3) ultimates++;
            }
        }

        void hit(ServerPlayer source, int tick) {
            float hp = target.getHealth(), shield = ModShieldSystem.value(target);
            float ad = (float) source.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
            var roll = DamageCalc.dealUncriticalSkillDamage(source, target, ad * (burst ? 3.6f : 1.65f),
                    DamageCalc.Kind.PHYSICAL, 0);
            absorbed += Math.min(roll.damage(), Math.max(0, shield - ModShieldSystem.value(target)));
            // Some fixtures immediately restore a defeated player. Never count that as a heal.
            boolean rescued = com.myriad.character.skills.qingluo.BorrowedLife.isOverdraft(target);
            if (!rescued && (roll.damage() >= hp + shield || !target.isAlive()
                    || PlayerDataProvider.get(target).getBuff("hero_respawn") > 0)) {
                killed = tick;
                damage += hp;
            } else damage += Math.max(0, hp - target.getHealth());
            hits++;
        }

        void step(int tick) {
            if (killed < 0 && tick <= (burst ? 80 : END)) {
                if (tick >= 0 && route != Route.NONE) {
                    if (tick == 0 || tick == 306) cast(2);
                    if (tick == 8 || tick == 202 || tick == 396) cast(1);
                    if (tick == 26 || tick == 182 || tick == 332) cast(0);
                    if (tick == 36 && (route == Route.GROVE || route == Route.WARD)) cast(3);
                    if (tick == 175) PlayerDataProvider.get(caster).setBuff("g1_stun", 18);
                }
                // Step into the field edge to collect a bud, then return to the lane.
                if (tick == 50 || tick == 75)
                    target.setPos(center.add(tick == 50 ? 3.3 : 0, 0, 0));
                for (var player : actors) {
                    player.setDeltaMovement(Vec3.ZERO);
                    player.doTick();
                    PlayerDataProvider.onPlayerTick(player);
                }
                if (tick >= 10 && (!burst || tick <= 80) && target.isAlive()) {
                    int phase = (tick - 10) % (burst ? 20 : 28);
                    if (phase == 0) hit(first, tick);
                    if (attackers == 2 && phase == (burst ? 10 : 14)) hit(second, tick);
                }
                if (!target.isAlive()) killed = tick;
            }
            if (tick == (burst ? 80 : END)) {
                h.assertTrue(route != Route.NONE || Math.abs(damage - (start - (killed < 0 ? target.getHealth() : 0))) < .1,
                        "No healing in control " + level + " " + damage + " " + target.getHealth());
                h.assertTrue(hits > 0 && (route == Route.NONE ? casts == 0 : casts > 0), "pressure " + route);
                h.assertTrue(ultimates == (route == Route.GROVE || route == Route.WARD ? 1 : 0), "ultimate " + route);
                double net = start - (killed < 0 ? target.getHealth() : 0);
                System.out.printf(java.util.Locale.ROOT,
                        "QL_COMPARE %d %d %s %s %.2f %.2f %.2f %d %d %d%n",
                        level, attackers, burst ? "burst" : "long", route, Math.max(0, damage - net),
                        absorbed, net, killed, casts, hits);
            }
        }
    }
}
