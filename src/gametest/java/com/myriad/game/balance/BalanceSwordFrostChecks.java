package com.myriad.game.balance;

import com.myriad.game.GameTestArena;
import com.myriad.game.Faction;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.google.gson.Gson;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.MagicBullet;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Server settlement on fixed terrain with separately observed cast identity, HP and control. */
public final class BalanceSwordFrostChecks {
    private static final Gson JSON = new Gson();
    private record Strike(long tick, String skill, int cast, boolean direct, float amount) {}

    private final GameTestHelper h;
    private final GameTestArena arena;
    private final long started;

    private BalanceSwordFrostChecks(GameTestHelper h) {
        this.h = h;
        this.arena = GameTestArena.open(h, "balance_roster_sword_frost");
        this.started = arena.startGameTime();
    }

    public static void run(GameTestHelper h) {
        new BalanceSwordFrostChecks(h).start();
    }

    private void start() {
        try {
            Vec3 frostStart = lane(0, 2);
            var frost = actor(CharacterType.HANZE, frostStart, Faction.GUARDIAN);
            var first = enemy("frost_primary", frostStart.add(0, 0, 2.6));
            var second = enemy("frost_secondary", frostStart.add(0, 0, 4.3));
            var ally = actor(CharacterType.LINGYUAN, frostStart.add(2, 0, 1), Faction.GUARDIAN);
            learn(frost, 0, 2, 5, 7);

            Vec3 fieldStart = lane(1, 2);
            var swordField = actor(CharacterType.LINGYUAN, fieldStart, Faction.GUARDIAN);
            var inside = enemy("sword_field_stays", fieldStart.add(0, 0, 4));
            var moves = enemy("sword_field_leaves", fieldStart.add(2, 0, 4));
            learn(swordField, 6);

            Vec3 chopStart = lane(2, 2);
            var swordChop = actor(CharacterType.LINGYUAN, chopStart, Faction.GUARDIAN);
            var chop = enemy("sword_chop", chopStart.add(0, 0, 4));
            learn(swordChop, 7);

            Vec3 prepStart = lane(3, 2);
            var swordPrep = actor(CharacterType.LINGYUAN, prepStart, Faction.GUARDIAN);
            var prepared = enemy("sword_heart_preloaded", prepStart.add(0, 0, 2));
            learn(swordPrep, 0);
            swordHeartState(swordPrep, prepared, 2);

            Vec3 zeroStart = lane(4, 2);
            var swordZero = actor(CharacterType.LINGYUAN, zeroStart, Faction.GUARDIAN);
            var zero = enemy("sword_heart_zero", zeroStart.add(0, 0, 2));
            learn(swordZero, 0);
            swordHeartState(swordZero, zero, 0);

            Vec3 frozenStart = lane(5, 2);
            var frostField = actor(CharacterType.HANZE, frozenStart, Faction.GUARDIAN);
            var frozen = enemy("frozen_expanse_indirect", frozenStart.add(0, 0, 4));
            learn(frostField, 0, 6);
            Vec3 frozenCenter = frozenStart.add(0, 0, 4);
            h.assertTrue(!GameTestArena.chunkOf(frostStart)
                    .equals(GameTestArena.chunkOf(frozenStart)),
                    "Frozen Expanse lane spans distant chunks from lane 0");

            for (int tick = 1; tick <= 165; tick++) {
                int age = tick;
                arena.scheduleTick(age, () -> {
                    PlayerDataProvider.get(first.target()).tickBuffs();
                    PlayerDataProvider.get(second.target()).tickBuffs();
                    if (age == 1) {
                        ActionTime.apply(frost.getUUID(), frost.getUUID(), "sword_frost_interleave", .5,
                                h.getLevel().getGameTime() + 28);
                        cast(frost, 2);
                        swordField.setXRot((float) Math.toDegrees(Math.atan2(swordField.getEyeHeight(), 4)));
                        cast(swordField, 6);
                        AbilityRuntime.confirm(swordField);
                        near(PlayerDataProvider.get(swordField).getMana(), 540, "Ground confirmation spends R-A mana");
                        frostField.setXRot((float) Math.toDegrees(Math.atan2(frostField.getEyeHeight(), 4)));
                        cast(frostField, 6);
                        AbilityRuntime.confirm(frostField);
                        cast(swordChop, 7);
                        swordChop.setYRot(90);
                        near(PlayerDataProvider.get(swordChop).getMana(), 550, "R-B pays at start of charge");
                        DamageGrowthChecks.swing(swordPrep, prepared.target());
                        DamageGrowthChecks.swing(swordZero, zero.target());
                    }
                    if (age == 7) cast(frost, 5);
                    if (age == 27) moves.target().setPos(fieldStart.add(12, 0, 4));
                    if (age == 30) {
                        cast(frost, 7);
                        near(ModShieldSystem.value(frost), 147.0, "Winter Bastion shields caster");
                        near(ModShieldSystem.value(ally), 147.0, "Winter Bastion shields nearby visible ally separately");
                        trace("winter_bastion", "shield", age, Map.of("selfHp", ModShieldSystem.value(frost),
                                "allyHp", ModShieldSystem.value(ally)));
                    }
                    if (age == 35 || age == 65 || age == 95 || age == 125 || age == 157) basic(frost);
                    if (age == 92) first.target().setPos(frostStart.add(-4, 0, 2.6));
                    if (age == 153) {
                        first.target().setPos(frostStart.add(0, 0, 2.6));
                        second.target().setPos(frostStart.add(4, 0, 4.3));
                    }
                    for (var player : List.of(first.target(), second.target(), inside.target(), moves.target(), chop.target(),
                            prepared.target(), zero.target(), frozen.target())) player.damageCooldownTime = 0;
                    for (var player : List.of(frost, swordField, swordChop, swordPrep, swordZero, frostField))
                        AbilityRuntime.tick(player);
                    MagicBullet.tickBullets(frost, PlayerDataProvider.get(frost));
                    if (age == 21 || age == 41 || age == 61 || age == 81 || age == 101) {
                        int pulse = (age - 1) / 20;
                        arena.assertChunksReady("Frozen Expanse pulse " + pulse, frostField.position(), frozen.target().position());
                        arena.assertPulseHit(frozen, frostField, frozenCenter, 7.0, "g2_hanze_ua", age, pulse, 25.3, 0.25,
                                "Frozen Expanse pulse " + pulse + " (expected tick " + age + ")");
                    }
                    if (age == 29) {
                        long shots = count(first, "g2_hanze_n1");
                        h.assertTrue(shots >= 3, "All three ice shards must actually land with the lance interleaved: " + first.hits());
                        h.assertTrue(first.hits().stream().filter(hit -> hit.skill().equals("g2_hanze_n1"))
                                .map(GameTestArena.DamageHit::cast).distinct().count() == 1, "The three shards share one cast identity");
                    }
                    if (age == 30) {
                        logTarget(first, age);
                        logTarget(second, age);
                        h.assertTrue(count(chop, "g2_lingyuan_ub") == 0, "Chop has no hit during the first 29 ticks");
                    }
                    if (age == 39 || age == 68 || age == 130 || age == 162) {
                        logTarget(first, age);
                        logTarget(second, age);
                    }
                    if (age == 39) {
                        h.assertTrue(PlayerDataProvider.get(first.target()).getBuff("g1_root") > 5,
                                "Bastion direct Brittle freeze extends control past tick 39");
                        h.assertTrue(com.myriad.character.skills.hanze.FrostShatter.isBrittle(frost, first.target()),
                                "Bastion direct Brittle freeze marks first target Brittle");
                    }
                    if (age == 165) {
                        h.assertTrue(arena.renewCount() >= 8,
                                "Long-running 165t suite must periodically renew chunk tickets past 60t TTL; renewCount=" + arena.renewCount());
                        for (var target : List.of(inside, moves, chop, prepared, zero, frozen)) logTarget(target, age);
                        near(frozen.initialHp() - frozen.target().getHealth(), 164.9, "Five actual ice field pulses plus end shatter (126.5 + 38.4)");
                        h.assertTrue(frozen.hits().stream().noneMatch(GameTestArena.DamageHit::direct),
                                "Ice field pulses never enter the direct-hit path");
                        near(inside.initialHp() - inside.target().getHealth(), 382.3, "Four sword rain pulses plus 4 converging swords on staying target");
                        near(moves.initialHp() - moves.target().getHealth(), 62.2, "Leaving sword rain skips later pulses and convergence");
                        near(chop.initialHp() - chop.target().getHealth(), 336, "Paid chop strikes the starting direction once");
                        h.assertTrue(chop.hits().getFirst().gameTime() >= started + 30, "Chop lands after charge and follow-through");
                        h.assertTrue(count(prepared, "g2_lingyuan_pa") > 0 && count(zero, "g2_lingyuan_pa") == 0,
                                "Third basic with two preloaded stacks fires sword wave while first basic does not");
                        arena.succeed("[MYRIAD-SWORD-FROST] PASS: 6 isolated lanes & Frozen Expanse 5-pulse timing verified");
                    }
                });
            }
        } catch (RuntimeException | Error failure) {
            arena.failFirst(failure);
            throw failure;
        }
    }

    private void learn(ServerPlayer player, int... indices) {
        for (int i : indices) {
            PlayerDataProvider.get(player).setSkillLevel(FirstGroupSkills.node(
                    PlayerDataProvider.get(player).getCharacterId(), i).getId(), 1);
        }
    }

    private static void cast(ServerPlayer player, int index) {
        var skill = FirstGroupSkills.node(PlayerDataProvider.get(player).getCharacterId(), index);
        SkillSystem.cast(player, skill.slot());
    }

    private static void basic(ServerPlayer player) {
        MagicBullet.tryFire(player, player.getMainHandItem());
    }

    private void swordHeartState(ServerPlayer actor, GameTestArena.DamageTracker target, int stacks) {
        var passive = FirstGroupSkills.node("lingyuan", 0);
        var memory = AbilityRuntime.context(actor, passive).memory();
        memory.count = stacks;
        trace(target.label(), "setup", 0, Map.of("preloadedStacks", stacks));
    }

    private Vec3 lane(int index, int border) {
        Vec3 origin = arena.allocateFloor("lane-" + index, new BlockPos(4 + 29 * index, 120, 4),
                -border, border, -2, 8, 3);
        arena.preparePoint(origin.add(12, 0, 3), 8);
        return origin;
    }

    private ServerPlayer actor(CharacterType role, Vec3 position, Faction faction) {
        // Depending on the test origin, the field target can be across a chunk edge from the lane anchor.
        arena.preparePoint(position, 8);
        var player = ShuoChecks.player(h, position, new ArrayList<>());
        var data = PlayerDataProvider.get(player);
        data.setCharacterId(role.getId());
        data.setLevel(1);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(player, data);
        player.setPos(position);
        player.setOnGround(true);
        player.setYRot(0);
        player.setXRot(0);
        player.setHealth(player.getMaxHealth());
        player.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        data.setMana(700);
        h.getLevel().addNewPlayer(player);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        return arena.trackActor(player, true);
    }

    private GameTestArena.DamageTracker enemy(String name, Vec3 position) {
        var player = actor(CharacterType.CHIXIAO, position, Faction.DESTRUCTION);
        player.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(10000);
        player.setHealth(10000);
        return arena.watchDamage(name, player);
    }

    private static long count(GameTestArena.DamageTracker target, String skill) {
        return target.count(skill);
    }

    private void logTarget(GameTestArena.DamageTracker target, int age) {
        var root = PlayerDataProvider.get(target.target()).getBuff("g1_root");
        trace(target.label(), "target", age, Map.of("hpLoss", target.initialHp() - target.target().getHealth(),
                "rootTicks", root, "hits", target.hits().stream().map(hit -> new Strike(hit.gameTime() - started, hit.skill(),
                        hit.cast(), hit.direct(), hit.amount())).toList()));
    }

    private void near(double actual, double expected, String message) {
        h.assertTrue(Math.abs(actual - expected) <= .05, message + " " + actual + " vs " + expected);
    }

    private static void trace(String scene, String event, int tick, Map<String, ?> values) {
        var data = new LinkedHashMap<String, Object>();
        data.put("scenario", scene);
        data.put("event", event);
        data.put("tick", tick);
        data.putAll(values);
        System.out.println("MYRIAD_SWORD_FROST " + JSON.toJson(data));
    }
}
