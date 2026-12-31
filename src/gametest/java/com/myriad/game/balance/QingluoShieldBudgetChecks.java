package com.myriad.game.balance;

import com.google.gson.Gson;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.combat.DamageCalc;
import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.GameTestArena;
import com.myriad.game.combat.BehaviorAssertions;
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

/** Single paid E controls and late-game Q/E rotations without buds, ultimates or regeneration. */
public final class QingluoShieldBudgetChecks {
    private static final Gson JSON = new Gson();
    private static final int WARMUP = 24;
    private static final int END = 186;
    private static final List<Integer> HITS = List.of(10, 30, 50, 70, 90);
    private static final List<String> ARMS = List.of("none", "g2_qingluo_ma", "g2_qingluo_mb", "g2_yunsheng_ma");
    private record Stage(int level, int rank, int wisdom, int light, int heavy) {}
    private record Hit(int tick, int raw, double beforeShield, double consumed, double hpLost) {}
    private record Result(String arm, Stage stage, int targets, String recipient, double spellPower,
                          double absorbed, double hpLost, double effectiveHealing, List<Hit> hits) {}

    private QingluoShieldBudgetChecks() {}

    public static void run(GameTestHelper h) {
        var arena = GameTestArena.open(h, "qingluo_shield_budget");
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
            for (var stage : List.of(new Stage(4, 1, 1, 60, 300), new Stage(12, 4, 3, 220, 820),
                    new Stage(20, 7, 4, 440, 1600))) {
                for (int targets : List.of(1, 3)) {
                    for (String arm : ARMS) {
                        trials.add(new Trial(h, arena, trials.size(), stage, arm, targets, null));
                    }
                }
            }
            for (var spec : List.of(Option.MAGIC_PIERCE, Option.BLESSING)) {
                for (var arm : List.of("g2_qingluo_ma", "g2_qingluo_mb")) {
                    trials.add(new Trial(h, arena, trials.size(), new Stage(20, 7, 8, 440, 1600), arm, 1, spec));
                }
            }
            for (int delay = 1; delay <= WARMUP + END; delay++) {
                int tick = delay - WARMUP;
                arena.scheduleTick(delay, () -> {
                    h.assertTrue(h.getLevel().getGameTime() - arena.startGameTime() == tick + WARMUP,
                            "Pressure clock drift at " + tick);
                    for (Trial trial : trials) trial.step(tick);
                    if (tick == END) arena.succeed("[QINGLUO-SHIELD-BUDGET] PASS trials=" + trials.size());
                });
            }
        } catch (RuntimeException | Error failure) {
            arena.failFirst(failure);
            throw failure;
        }
    }

    private static final class Trial {
        private final GameTestHelper h;
        private final Stage stage;
        private final String arm;
        private final Vec3 center;
        private final ServerPlayer caster, enemy;
        private final List<ServerPlayer> actors = new ArrayList<>();
        private final List<Recipient> recipients = new ArrayList<>();
        private final AbilitySkill skill;
        private final Option spec;

        Trial(GameTestHelper h, GameTestArena arena, int index, Stage stage, String arm, int count, Option spec) {
            this.spec = spec;
            this.h = h;
            this.stage = stage;
            this.arm = arm;
            skill = arm.equals("none") ? null : FirstGroupSkills.byId(arm);
            center = arena.allocateFloor(arm + index, new BlockPos(5 + index % 4 * 20,
                    85 + index / 8 * 12, 5 + index / 4 % 2 * 20), -5, 5, -7, 8, 4);
            // Aim along Z. The two buds stay 3.5 blocks to either side, beyond pickup distance.
            caster = actor(arena, skill == null ? "qingluo" : skill.role(), count == 1 ? -6 : -2.5, Faction.GUARDIAN);
            enemy = actor(arena, "yingxiao", 7, Faction.DESTRUCTION);
            var ally = actor(arena, "chixiao", 0, Faction.GUARDIAN);
            if (spec != null) ally.setHealth(ally.getMaxHealth() * .75f);
            recipients.add(new Recipient(ally));
            if (count == 3) {
                recipients.add(new Recipient(caster));
                recipients.add(new Recipient(actor(arena, "tianxing", 2.5, Faction.GUARDIAN)));
            }
            var data = PlayerDataProvider.get(caster);
            data.setGold(spec == null ? 2000 : 10000);
            for (int i = 0; i < stage.wisdom; i++) {
                if (i == AttributeSpecializations.UNLOCK_RANK && spec != null) {
                    h.assertTrue(AttributeSpecializations.choose(caster, data, spec, i), "Paid wisdom unlock " + spec);
                }
                h.assertTrue(FirstGroupGrowth.buy(caster, data, "wisdom"), "Paid wisdom purchase " + i);
            }
            if (spec != null) {
                PlayerDataProvider.upgradeSkill(caster, "g2_qingluo_pa");
                for (int i = 0; i < 5; i++) PlayerDataProvider.upgradeSkill(caster, "g2_qingluo_n1");
                h.assertTrue(data.skillLevel("g2_qingluo_n1") == 5 && data.skillLevel("g2_qingluo_pa") == 5,
                        "Full-rank Q and Kind Herbalist");
            }
            if (skill != null) {
                for (int i = 0; i < stage.rank; i++) PlayerDataProvider.upgradeSkill(caster, arm);
                h.assertTrue(data.skillLevel(arm) == stage.rank, "Legal E rank for " + arm);
            }
        }

        private ServerPlayer actor(GameTestArena arena, String role, double z, Faction side) {
            var player = arena.trackActor(ShuoChecks.player(h, center.add(0, 0, z), new ArrayList<>()), true);
            actors.add(player);
            arena.onCleanup(() -> BaseRules.logout(player));
            var data = PlayerDataProvider.get(player);
            data.setCharacterId(role);
            data.setFaction(side);
            data.setLevel(stage.level);
            data.refundAllSkillPointsForTraining();
            PlayerDataProvider.applyChosenCharacter(player, data);
            player.getAttribute(ModAttributes.HEALTH_REGEN).setBaseValue(0);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
            h.getLevel().addNewPlayer(player);
            return player;
        }

        void step(int tick) {
            if (tick == 0 && skill != null) {
                Vec3 target = skill.needsPoint() ? center : recipients.getFirst().player.getBoundingBox().getCenter();
                Vec3 delta = target.subtract(caster.getEyePosition());
                caster.setYRot(0);
                caster.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
                var pre = BehaviorAssertions.castAndConfirm(h, caster, skill.slot(), skill.role(), skill.needsPoint(), arm);
                var data = PlayerDataProvider.get(caster);
                h.assertTrue(data.getCooldown(arm) > 0 && data.getMana() < pre.manaBefore(), "Paid cast " + arm);
            }
            if (spec != null && (tick == 8 || tick == 175)) {
                var ally = recipients.getFirst().player;
                var delta = ally.getBoundingBox().getCenter().subtract(caster.getEyePosition());
                caster.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
                float before = ally.getHealth();
                var cast = BehaviorAssertions.castAndConfirm(h, caster, 0, "qingluo", false, arm + spec);
                var data = PlayerDataProvider.get(caster);
                h.assertTrue(data.getMana() < cast.manaBefore() && ally.getHealth() > before, "Paid direct heal");
                if (tick == 8) {
                    double expected = FirstGroupSkills.byId("g2_qingluo_n1").supportAmounts().getFirst()
                            .value(5, 475, 0) * (spec == Option.BLESSING ? 1.10 : 1);
                    h.assertTrue(Math.abs(ally.getHealth() - before - expected) < .02, "Direct heal with " + spec);
                }
            }
            for (var p : actors) {
                // Stationary targets. Keep vanilla damage recovery and the real skill/task clock.
                p.setDeltaMovement(Vec3.ZERO);
                p.doTick();
                PlayerDataProvider.onPlayerTick(p);
            }
            if (tick < 0) return;
            for (var recipient : recipients) {
                if (HITS.contains(tick)) recipient.hit(tick, tick == 30 || tick == 70 ? stage.heavy : stage.light);
                if (tick == END) recipient.finish();
            }
        }

        private final class Recipient {
            final ServerPlayer player;
            final List<Hit> hits = new ArrayList<>();
            final float startingHp;
            double absorbed, lost, previousShield;

            Recipient(ServerPlayer player) {
                this.player = player;
                startingHp = player.getHealth();
            }

            void hit(int tick, int raw) {
                String label = arm + " Lv" + stage.level + " t=" + tick + " " + PlayerDataProvider.get(player).getCharacterId();
                var before = BehaviorAssertions.snapshotTarget(player, label);
                if (arm.equals("g2_qingluo_ma") || arm.equals("g2_yunsheng_ma")) {
                    // Each refresh keeps the stronger amount without adding either layer twice.
                    float full = skill.supportAmounts().getFirst().value(AbilityRuntime.context(caster, skill));
                    boolean qingluo = arm.equals("g2_qingluo_ma");
                    if (player == caster) full *= qingluo ? .45f : .60f;
                    else if (spec == Option.BLESSING) full *= 1.10f;
                    double refresh = qingluo ? .22 : .40;
                    double expected = hits.isEmpty() ? full : Math.max(previousShield, refresh * full);
                    h.assertTrue(Math.abs(before.shield() - expected) < .02,
                            label + " single source " + before.shield() + "/" + expected);
                }
                var roll = DamageCalc.dealDamage(enemy, player, raw, DamageCalc.Kind.PHYSICAL);
                previousShield = ModShieldSystem.value(player);
                double spent = before.shield() - previousShield;
                double damage = before.hp() - player.getHealth();
                h.assertTrue(roll.damage() > 0 && Math.abs(spent + damage - roll.damage()) < .05,
                        label + " lost=" + damage + " shield=" + spent + " rolled=" + roll.damage());
                absorbed += spent;
                lost += damage;
                hits.add(new Hit(tick, raw, before.shield(), spent, damage));
            }

            void finish() {
                String role = PlayerDataProvider.get(player).getCharacterId();
                double healed = Math.max(0, player.getHealth() - startingHp + lost);
                h.assertTrue(hits.size() == HITS.size() && player.isAlive() && ModShieldSystem.value(player) == 0,
                        arm + " all hits and shield expiration on " + role);
                boolean thread = arm.equals("g2_qingluo_mb");
                boolean protectedTarget = skill != null && (!thread || player == recipients.getFirst().player);
                h.assertTrue(protectedTarget == (absorbed > 0), arm + " unexpected absorption " + role + " " + absorbed);
                if (spec != null) {
                    h.assertTrue(SpiritBuds.count(caster) == (thread ? 0 : 2), "No bud pickup or detonation");
                    System.out.println("QINGLUO_SUSTAIN " + arm + " " + spec + " start=" + startingHp
                            + " end=" + player.getHealth() + " max=" + player.getMaxHealth()
                            + " absorbed=" + absorbed + " healed=" + healed);
                    return;
                }
                h.assertTrue(thread && protectedTarget ? healed > 0 : Math.abs(healed) < .05,
                        arm + " unexpected healing on " + role + " " + healed);
                System.out.println("QINGLUO_SHIELD_BUDGET " + JSON.toJson(new Result(arm, stage, recipients.size(),
                        role, caster.getAttributeValue(ModAttributes.SPELL_POWER), absorbed, lost, healed, hits)));
            }
        }
    }
}
