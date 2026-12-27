package com.myriad.game.balance;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.Faction;
import com.myriad.game.GameTestArena;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * Six-second L4 samples. The actors use the server's player physics adapter, not the AI brains.
 * No match, free purchases, refill, forced hits, cooldown override or preloaded character resource.
 */
public final class RosterPressureChecks {
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final Path REPORT = Path.of("../build/reports/roster-pressure.jsonl");
    private static final int LANES = 16;
    private static final int TICKS = 120;
    private static final int BATCH_TICKS = TICKS + 3;
    private final GameTestHelper helper;
    private final GameTestArena terrain;
    private final Vec3[] origins = new Vec3[LANES];
    private final List<PressureTrial> active = new ArrayList<>();
    private GameTestArena batch;
    private BufferedWriter writer;
    private int completed;

    private RosterPressureChecks(GameTestHelper helper) {
        this.helper = helper;
        terrain = GameTestArena.open(helper, "roster_pressure");
        boolean freeGold = TrainingMode.isNoGoldCost();
        TrainingMode.setNoGoldCost(false);
        terrain.onCleanup(() -> TrainingMode.setNoGoldCost(freeGold));
    }

    public static void run(GameTestHelper helper) {
        new RosterPressureChecks(helper).start();
    }

    private void start() {
        try {
            String profile = System.getProperty("myriad.rosterPressureProfile",
                    System.getenv().getOrDefault("MYRIAD_ROSTER_PRESSURE_PROFILE", "full")).toLowerCase(Locale.ROOT);
            List<Exclusion> exclusions = new ArrayList<>();
            List<Setup> cases = cases(profile, exclusions);
            helper.assertTrue(!cases.isEmpty(), "roster pressure requires at least one active role");
            Files.createDirectories(REPORT.getParent());
            writer = Files.newBufferedWriter(REPORT);
            var header = new java.util.LinkedHashMap<String, Object>(Map.of("event", "begin", "format", 2,
                    "profile", profile, "count", cases.size(),
                    "window", TICKS, "burstWindow", 30, "pressureInterval", 20,
                    "pressureRawFraction", PressureTrial.PRESSURE, "target", "luoxia", "ally", "luoxia"));
            header.put("roles", cases.stream().map(c -> c.role.getId()).distinct().toList());
            header.put("specializations", java.util.Arrays.stream(Option.values()).map(o -> o.id).toList());
            if (profile.equals("full")) header.put("exclusions", exclusions);
            header.put("sourceId", System.getProperty("myriad.aiSourceId"));
            String rulesHash = System.getProperty("myriad.rulesSha256");
            if (rulesHash != null) header.put("rulesSha256", rulesHash);
            header.put("movingTarget", profile.equals("strafe") || profile.equals("late"));
            header.put("aimDelay", profile.equals("strafe") || profile.equals("late") ? 5 : 0);
            header.put("sweetDelay", profile.equals("late") ? 8 : 0);
            if (profile.equals("burst")) header.put("pressureInterval", 40);
            header.put("hitsPerPulse", profile.equals("burst") ? 2 : 1);
            emit(header);
            for (int i = 0; i < LANES; i++) {
                // Separate lanes vertically as well as horizontally. No area or flight can span 64 blocks.
                origins[i] = terrain.allocateFloor("pressure-" + i,
                        new BlockPos(4 + 72 * (i % 4), 52 + 64 * (i / 4), 4),
                        -8, 8, -18, 22, 8);
            }
            var sequence = helper.startSequence();
            int batches = Math.ceilDiv(cases.size(), LANES);
            for (int frame = 0; frame < batches * BATCH_TICKS; frame++) {
                int index = frame;
                sequence.thenExecuteAfter(1, () -> runFrame(index, cases));
            }
            sequence.thenExecuteAfter(1, () -> finish(cases.size()));
        } catch (IOException e) {
            abort(e);
            throw new UncheckedIOException(e);
        } catch (RuntimeException | Error e) {
            abort(e);
            throw e;
        }
    }

    private void runFrame(int frame, List<Setup> cases) {
        try {
            int tick = frame % BATCH_TICKS;
            terrain.renewTickets(frame);
            if (tick == 0) {
                batch = GameTestArena.open(helper, "pressure-batch-" + frame / BATCH_TICKS);
                int offset = frame / BATCH_TICKS * LANES;
                for (int i = 0; i < LANES && offset + i < cases.size(); i++) {
                    Setup setup = cases.get(offset + i);
                    Vec3 origin = origins[i];
                    double distance = setup.distance();
                    var caster = spawn(setup.role(), setup.level(), origin, Faction.GUARDIAN, i * 3);
                    setup.equip(caster);
                    var enemy = spawn(CharacterType.LUOXIA, setup.level(), origin.add(0, 0, distance),
                            Faction.DESTRUCTION, i * 3 + 1);
                    var ally = spawn(CharacterType.LUOXIA, setup.level(), origin.add(-2.2, 0, 1.4),
                            Faction.GUARDIAN, i * 3 + 2);
                    var trial = new PressureTrial(setup, caster, enemy, ally);
                    batch.onCleanup(trial::detach);
                    active.add(trial);
                }
            } else if (tick <= TICKS) {
                for (var trial : active) trial.step(tick);
            } else if (tick == TICKS + 1) {
                for (var trial : active) {
                    emit(trial.report());
                    completed++;
                }
                writer.flush();
                active.clear();
                batch.cleanup();
                batch = null;
                if (completed % 256 == 0 || completed == cases.size()) {
                    System.out.println("[roster-pressure] " + completed + " / " + cases.size());
                }
            }
        } catch (IOException e) {
            abort(e);
            throw new UncheckedIOException(e);
        } catch (RuntimeException | Error e) {
            abort(e);
            throw e;
        }
    }

    private AiHeroPlayer spawn(CharacterType role, int level, Vec3 pos, Faction faction, int index) {
        var world = helper.getLevel();
        var server = world.getServer();
        var profile = new GameProfile(UUID.randomUUID(), "Pressure" + index);
        var actor = new AiHeroPlayer(server, world, profile, new UUID(0, 1), index, profile.name());
        actor.setPos(pos);
        batch.trackActor(actor, true);
        batch.onCleanup(() -> {
            HeroRespawnSystem.reset(server, List.of(actor.getUUID()));
            com.myriad.game.BaseRules.logout(actor);
            com.myriad.combat.effect.DeathRecaps.forget(actor.getUUID());
            com.myriad.combat.DeathEventSystem.beginHeroLife(actor.getUUID());
            actor.discardEphemeralResources();
        });
        // GameTest's server default can be creative. Mirror the real seat entry before applying stats.
        actor.setGameMode(GameType.ADVENTURE);
        actor.setYRot(faction == Faction.GUARDIAN ? 0 : 180);
        actor.setXRot(0);
        actor.setOnGround(true);
        actor.getRandom().setSeed(8257L);
        var data = PlayerDataProvider.get(actor);
        data.setCharacterId(role.getId());
        data.setLevel(level);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(actor, data);
        actor.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        world.addNewPlayer(actor);
        actor.aiConnection().resetPosition();
        helper.assertTrue(!actor.isCreative() && !actor.isSpectator()
                && !actor.isInvulnerableTo(world, actor.damageSources().generic()), "pressure actor must be vulnerable");
        server.getPlayerList().getPlayersByUUID().put(actor.getUUID(), actor);
        return actor;
    }

    private void emit(Object row) throws IOException {
        writer.write(JSON.toJson(row));
        writer.newLine();
    }

    private void finish(int expected) {
        try {
            helper.assertTrue(completed == expected && active.isEmpty() && batch == null,
                    "every pressure trial reported exactly once and released its lane");
            emit(Map.of("event", "end", "count", completed));
            writer.close();
            terrain.succeed("[roster-pressure] PASS " + completed + " trials " + REPORT);
        } catch (IOException e) {
            abort(e);
            throw new UncheckedIOException(e);
        } catch (RuntimeException | Error e) {
            abort(e);
            throw e;
        }
    }

    private void abort(Throwable cause) {
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException e) {
                cause.addSuppressed(e);
            }
        }
        if (batch != null) batch.cleanup();
        terrain.failFirst(cause);
    }

    private record Exclusion(String role, int level, int branch, String specialization, int points,
            double distance, int blockedPoint, String reason) {}

    private static List<Setup> cases(String profile, List<Exclusion> exclusions) {
        boolean smoke = "smoke".equals(profile);
        boolean full = "full".equals(profile);
        boolean wide = "range".equals(profile) || "strafe".equals(profile) || "late".equals(profile);
        if (!smoke && !full && !wide && !"core".equals(profile) && !"basic".equals(profile)
                && !"burst".equals(profile)) {
            throw new IllegalArgumentException("Unknown roster pressure profile " + profile);
        }
        List<Setup> cases = new ArrayList<>();
        for (int level : smoke ? new int[]{12} : new int[]{4, 12, 20}) {
            for (int branch : smoke ? new int[]{0, 7} : new int[]{0, 1, 2, 3, 4, 5, 6, 7}) {
                for (CharacterType role : CharacterType.values()) {
                    if (!FirstGroupSkills.active(role.getId())) continue;
                    double distance = wide ? 7.5 : 2.5;
                    cases.add(new Setup(role, level, branch, null, 0, distance, profile));
                    if (full && level >= 12) {
                        for (var choice : Option.values()) {
                            var setup = new Setup(role, level, branch, choice, level == 12 ? 4 : 8, distance, profile);
                            int blocked = setup.blockedSpeedPoint();
                            if (blocked == 0) {
                                cases.add(setup);
                            } else {
                                exclusions.add(new Exclusion(role.getId(), level, branch, choice.id, setup.rank(),
                                        distance, blocked, "attack_speed_cap"));
                            }
                        }
                    }
                }
            }
        }
        return cases;
    }

    record Setup(CharacterType role, int level, int branch, Option option, int rank, double distance, String profile) {
        boolean strafe() { return profile.equals("strafe") || profile.equals("late"); }
        // buy() checks the gain before spending gold. The choice applies only after buying point four.
        int blockedSpeedPoint() {
            if (option == null || !FirstGroupGrowth.ATTACK_SPEED.equals(option.attribute)) return 0;
            for (int paid = 0; paid < rank; paid++) {
                int selected = paid < AttributeSpecializations.UNLOCK_RANK ? 0 : option.choice;
                if (FirstGroupGrowth.nextAttackSpeedGain(role, level, paid, selected) == 0) return paid + 1;
            }
            return 0;
        }

        long cost() {
            long gold = 0;
            for (int i = 0; i < rank; i++) gold += FirstGroupGrowth.price(option.attribute, i);
            return gold;
        }

        int passive() { return branch & 1; }
        int major() { return 4 + (branch >> 1 & 1); }
        int ultimate() { return 6 + (branch >> 2 & 1); }

        void equip(AiHeroPlayer player) {
            var data = PlayerDataProvider.get(player);
            int[] indices = {passive(), 2, 3, major(), ultimate()};
            int[] ranks = switch (level) {
                case 4 -> new int[]{1, 1, 1, 1, 1};
                case 12 -> new int[]{1, 3, 3, 4, 2};
                case 20 -> new int[]{1, 5, 5, 7, 3};
                default -> throw new IllegalArgumentException("unsupported level " + level);
            };
            data.setSkillPoints(level);
            for (int i = 0; i < indices.length; i++) {
                String id = FirstGroupSkills.node(role.getId(), indices[i]).getId();
                for (int r = 0; r < ranks[i]; r++) {
                    String error = FirstGroupSkills.learnError(role.getId(), data.getSkillLevels(),
                            data.getSkillPoints(), level, id);
                    if (error != null) throw new IllegalStateException(id + " " + error);
                    PlayerDataProvider.upgradeSkill(player, id);
                }
            }
            if (data.getSkillPoints() != 0 || data.spentSkillPoints() != level
                    || data.skillLevel(FirstGroupSkills.node(role.getId(), passive()).getId())
                    != FirstGroupSkills.passiveRank(level)) {
                throw new IllegalStateException("skill budget " + this);
            }
            data.setGold(Math.toIntExact(cost()));
            for (int i = 1; i <= rank; i++) {
                if (!FirstGroupGrowth.buy(player, data, option.attribute)) {
                    throw new IllegalStateException("purchase " + this + " point " + i);
                }
                if (i == AttributeSpecializations.UNLOCK_RANK && !AttributeSpecializations.choose(player, data, option, i)) {
                    throw new IllegalStateException("specialization " + this);
                }
            }
            if (data.getGold() != 0) throw new IllegalStateException("price mismatch " + this);
        }
    }
}
