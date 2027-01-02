package com.myriad.game.combat;

import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.GameRules;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.arena.MatchBalance;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.ModState;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.NpcNavigation;
import com.myriad.game.training.TrainingMode;
import com.myriad.client.HudSyncChecks;
import com.myriad.client.TeamHudChecks;
import com.myriad.client.TrainingUiChecks;
import com.myriad.client.firstperson.InkCastAnimationChecks;
import com.myriad.client.firstperson.LingyuanHandCueChecks;
import com.myriad.client.firstperson.WarSpiritHandChecks;
import com.myriad.client.firstperson.WindCastAnimationChecks;
import com.myriad.game.balance.BalanceCalibrationDamageChecks;
import com.myriad.game.balance.BalanceControlSupplyChecks;
import com.myriad.game.balance.BalanceDamageSupportChecks;
import com.myriad.game.balance.BalanceSwordFrostChecks;
import com.myriad.game.balance.BalanceVerticalChecks;
import com.myriad.game.balance.BattleTuningChecks;
import com.myriad.game.balance.CalibrationSupportChecks;
import com.myriad.game.balance.CherryFirstTenDamageChecks;
import com.myriad.game.balance.CherryHeroDamageChecks;
import com.myriad.game.balance.DamageGrowthChecks;
import com.myriad.game.balance.MageSupportBalanceChecks;
import com.myriad.game.balance.ModeSupplyChecks;
import com.myriad.game.balance.SmallModeBalanceChecks;
import com.myriad.game.battlefield.BattlefieldBuildingChecks;
import com.myriad.game.battlefield.BattlefieldLaneChecks;
import com.myriad.game.battlefield.BattlefieldMonsterChecks;
import com.myriad.game.battlefield.CherryFlatLaneChecks;
import com.myriad.game.battlefield.CherryRiftCampChecks;
import com.myriad.game.battlefield.LanePreviewChecks;
import com.myriad.game.battlefield.RiftCrabMinimapChecks;
import com.myriad.game.battlefield.TowerCoverChecks;
import com.myriad.game.hero.casters.HanzeShatterChecks;
import com.myriad.game.hero.casters.QingluoBudChecks;
import com.myriad.game.hero.casters.SulanWindEyeChecks;
import com.myriad.game.hero.casters.XuanchenInkPortalChecks;
import com.myriad.game.hero.casters.YunshengCovenantChecks;
import com.myriad.game.hero.fenjue.FenjueFurnaceChecks;
import com.myriad.game.hero.fenjue.FenjueLeapChecks;
import com.myriad.game.hero.ranged.CenduChecks;
import com.myriad.game.hero.ranged.KehengChecks;
import com.myriad.game.hero.ranged.KehengTimeTheftChecks;
import com.myriad.game.hero.ranged.LuoxiaAcceptanceChecks;
import com.myriad.game.hero.ranged.LuoxiaChecks;
import com.myriad.game.hero.ranged.LuoxiaSweetSpotChecks;
import com.myriad.game.hero.ranged.YikeAcceptanceChecks;
import com.myriad.game.hero.ranged.YikeChecks;
import com.myriad.game.hero.ranged.YikeRefractionPrismChecks;
import com.myriad.game.hero.roster.FirstGroupRegressionChecks;
import com.myriad.game.hero.roster.RosterAChecks;
import com.myriad.game.hero.roster.RosterBChecks;
import com.myriad.game.hero.roster.RosterDeliveryChecks;
import com.myriad.game.hero.roster.ShuoChixiaoBalanceChecks;
import com.myriad.game.hero.roster.SulanFenjueBalanceChecks;
import com.myriad.game.hero.roster.TianxingBalanceChecks;
import com.myriad.game.hero.shuo.ShuoIaidoReworkChecks;
import com.myriad.game.hero.shuo.ShuoPilotChecks;
import com.myriad.game.hero.tianxing.TianxingCircuitChecks;
import com.myriad.game.hero.vanguard.ChixiaoLeapChecks;
import com.myriad.game.hero.vanguard.ChixiaoOpeningPaceChecks;
import com.myriad.game.hero.vanguard.ChixiaoValorChecks;
import com.myriad.game.hero.vanguard.LingyuanSwordChecks;
import com.myriad.game.hero.vanguard.RivetBarricadeWallChecks;
import com.myriad.game.hero.vanguard.RivetChecks;
import com.myriad.game.hero.vanguard.RivetIntegrationChecks;
import com.myriad.game.hero.yingxiao.YingxiaoShadowCloneChecks;
import com.myriad.game.match.ArenaSwitchRegression;
import com.myriad.game.match.FactionIdentityChecks;
import com.myriad.game.match.MapConfigCommandChecks;
import com.myriad.game.match.MatchAssistChecks;
import com.myriad.game.match.MatchEconomyChecks;
import com.myriad.game.match.MatchVoidChecks;
import com.myriad.game.match.MyriadCommandChecks;
import com.myriad.game.match.PlayerTickChecks;
import com.myriad.game.match.WorldTimeChecks;
import com.myriad.character.CharacterType;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import com.myriad.combat.NpcCombat;
import com.myriad.combat.DamageCalc;

/** Explicit /test or runGameTestServer only; never runs as part of a match. */
public final class CombatRegressionTests {
    private static final List<CharacterType> BALANCE_ROSTER_112 = List.of(
            CharacterType.TIANXING, CharacterType.SULAN, CharacterType.FENJUE);
    private static final List<CharacterType> BALANCE_ROSTER_113 = List.of(
            CharacterType.LINGYUAN, CharacterType.HANZE, CharacterType.XUANCHEN, CharacterType.YUNSHENG);

    public static void register() {
        registerCoreAndBattlefield();
        registerRoleSuites();
        registerBalanceAndCalibration();
        registerAnimationAndActionSuites();
    }

    private static void registerCoreAndBattlefield() {
        register("qingluo_pressure", com.myriad.game.balance.QingluoPressure::run);
        register("qingluo_shield_budget", com.myriad.game.balance.QingluoShieldBudgetChecks::run);
        register("ai_grid_warmup", com.myriad.game.match.AiGridWarmupChecks::run);
        register("roster_pressure", com.myriad.game.balance.RosterPressureChecks::run);
        register("ai_perception", com.myriad.game.match.AiPerceptionChecks::run);
        register("ai_ally_benefits", com.myriad.game.match.AiAllyBenefitChecks::run);
        register("ai_hero_decisions", com.myriad.game.match.AiHeroDecisionsChecks::run);
        register("ai_support_branches", com.myriad.game.match.AiPolicyFixture::supportBranches);
        register("ai_front_branches", com.myriad.game.match.AiPolicyFixture::frontBranches);
        register("ai_blade_branches", com.myriad.game.match.AiPolicyFixture::bladeBranches);
        register("ai_special_branches", com.myriad.game.match.AiPolicyFixture::specialBranches);
        register("ai_caster_policies", com.myriad.game.match.AiPolicyFixture::casters);
        register("ai_blade_policies", com.myriad.game.match.AiPolicyFixture::blades);
        register("ai_front_policies", com.myriad.game.match.AiPolicyFixture::fronts);
        register("ai_candidates", com.myriad.game.match.CandidateChecks::run);
        register("ai_duel_experiment", com.myriad.game.duel.DuelExperiment::run);
        register("ai_twin_rotation", com.myriad.game.match.AiPolicyFixture::twinRotation);
        register("ai_special_policies", com.myriad.game.match.AiPolicyFixture::special);
        register("ai_strategy", com.myriad.game.match.AiStrategyChecks::run);
        register("ai_full_match", com.myriad.game.match.AiFullMatchChecks::run);
        register("ai_frontline", com.myriad.game.match.AiFrontlineChecks::run);
        register("ai_interception", com.myriad.game.match.AiJungleTacticsChecks::interception);
        register("ai_jungle_tactics", com.myriad.game.match.AiJungleTacticsChecks::run);
        register("duel_arena", helper -> {
            com.myriad.game.match.DuelArenaChecks.run(helper);
            helper.succeed();
        });
        register("duel_combat", helper -> {
            com.myriad.game.duel.DuelCombatChecks.run(helper);
            helper.succeed();
        });
        register("duel_series", helper -> {
            com.myriad.game.duel.DuelSeriesChecks.run();
            helper.succeed();
        });
        register("duel_journey", helper -> {
            com.myriad.game.duel.DuelJourneyChecks.run(helper);
            helper.succeed();
        });
        register("duel_pursuit", com.myriad.game.duel.DuelPursuitChecks::run);
        register("keheng_duel", com.myriad.game.duel.KehengDuelChecks::run);
        register("duel_lobby", helper -> {
            com.myriad.game.duel.DuelLobbyChecks.run(helper);
            helper.succeed();
        });
        register("ai_foundation", com.myriad.game.match.AiFoundationChecks::run);
        register("ai_lobby_arbitration", com.myriad.game.match.AiLobbyArbitrationChecks::run);
        register("ai_draft_lifecycle", com.myriad.game.match.AiDraftAndLifecycleChecks::run);
        register("ai_fair_vision_micro", com.myriad.game.match.AiFairVisionAndMicroChecks::run);
        register("ai_macro_and_heroes", com.myriad.game.match.AiMacroAndHeroRosterChecks::run);
        register("ai_integration_perf", com.myriad.game.match.AiIntegrationAndPerfChecks::run);
        register("ai_load_pressure", com.myriad.game.match.AiLoadPressureChecks::run);
        register("arena_switch", ArenaSwitchRegression::run);
        register("battle_tuning", BattleTuningChecks::run);
        register("battlefield_buildings", BattlefieldBuildingChecks::run);
        register("battlefield_peng_king", BattlefieldMonsterChecks::pengKing);
        register("battlefield_rift_crab", BattlefieldMonsterChecks::crab);
        register("battlefield_rift_crab_duo", BattlefieldMonsterChecks::crabDuo);
        register("battlefield_rift_crab_trio", BattlefieldMonsterChecks::crabTrio);
        register("battlefield_small_medium_camps", BattlefieldMonsterChecks::camps);
        register("cherry_flat_lane", CherryFlatLaneChecks::run);
        register("cherry_minion_route", com.myriad.game.match.CherryMinionRouteChecks::run);
        register("realmfall", com.myriad.game.match.RealmfallChecks::run);
        register("cloudforge", com.myriad.game.match.CloudforgeChecks::run);
        register("cherry_small_teams", com.myriad.game.match.CherrySmallTeamsChecks::run);
        register("cherry_rift_camps", CherryRiftCampChecks::run);
        register("combat_feedback", CombatFeedbackChecks::run);
        register("tactical_attack", com.myriad.character.skills.qinuo.TacticalAttackChecks::run);
        register("hit_blood_health_anim", HitBloodAndHealthAnimChecks::run);
        register("combat_regression", CombatRegressionTests::run);
        register("faction_identity", FactionIdentityChecks::run);
        register("hud_sync", HudSyncChecks::run);
        register("team_hud", TeamHudChecks::run);
        register("lane_preview", LanePreviewChecks::run);
        register("long_arena_stability", LongArenaStabilityChecks::run);
        register("map_config_commands", MapConfigCommandChecks::run);
        register("match_assists", MatchAssistChecks::run);
        register("kill_announcements", com.myriad.game.match.KillAnnouncementChecks::run);
        register("match_economy", MatchEconomyChecks::run);
        register("match_void", MatchVoidChecks::run);
        register("mode_supply_cherry", ModeSupplyChecks::cherry);
        register("mode_supply_rift", ModeSupplyChecks::rift);
        register("myriad_commands", MyriadCommandChecks::run);
        register("player_tick", PlayerTickChecks::run);
        register("rift_crab_minimap", RiftCrabMinimapChecks::run);
        register("tactical_map", com.myriad.game.match.TacticalMapServerChecks::run);
        register("tower_cover", TowerCoverChecks::run);
        register("training_ui", TrainingUiChecks::run);
        register("vfx_lifecycle_visibility", VfxLifecycleAndVisibilityChecks::run);
        register("world_time", WorldTimeChecks::run);
    }

    /** Role-focused suites ordered alphabetically by character ID to reduce parallel merge conflicts. */
    private static void registerRoleSuites() {
        register("cendu", CenduChecks::run);
        register("cendu_motion", com.myriad.game.hero.ranged.CenduMotionChecks::run);
        register("cendu_builds", com.myriad.game.hero.ranged.CenduBuildChecks::run);
        register("cendu_ultimate", com.myriad.game.hero.ranged.CenduUltimateChecks::run);
        register("cendu_tide", com.myriad.game.hero.ranged.CenduTideChecks::run);
        register("chixiao_leap", ChixiaoLeapChecks::run);
        register("chixiao_opening_pace", ChixiaoOpeningPaceChecks::run);
        register("chixiao_valor", ChixiaoValorChecks::run);
        register("fenjue_furnace", FenjueFurnaceChecks::run);
        register("fenjue_routes", com.myriad.game.hero.fenjue.FlameRouteChecks::run);
        register("fenjue_builds", com.myriad.game.hero.fenjue.FenjueBuildChecks::run);
        register("fenjue_leap", FenjueLeapChecks::run);
        register("first_group", FirstGroupRegressionChecks::run);
        register("hanze_shatter", HanzeShatterChecks::run);
        register("hanze_barriers", com.myriad.game.hero.casters.HanzeBarrierZoneChecks::run);
        register("keheng", KehengChecks::run);
        register("keheng_acceptance", com.myriad.game.hero.ranged.KehengAcceptanceChecks::run);
        register("keheng_rewind", com.myriad.game.hero.ranged.KehengRewindChecks::run);
        register("keheng_time_theft", KehengTimeTheftChecks::run);
        register("lingyuan_builds", com.myriad.game.hero.vanguard.LingyuanBuildChecks::run);
        register("lingyuan_swords", LingyuanSwordChecks::run);
        register("luoxia", LuoxiaChecks::run);
        register("luoxia_acceptance", LuoxiaAcceptanceChecks::run);
        register("luoxia_sweet_spot", LuoxiaSweetSpotChecks::run);
        register("qingluo_buds", QingluoBudChecks::run);
        register("qingluo_zone_ult", com.myriad.game.hero.casters.QingluoZoneUltChecks::run);
        register("qingluo_acceptance", com.myriad.game.hero.casters.QingluoAcceptanceChecks::run);
        register("rivet", RivetChecks::run);
        register("rivet_barricade_wall", RivetBarricadeWallChecks::run);
        register("rivet_integration", RivetIntegrationChecks::run);
        register("roster_a", RosterAChecks::run);
        register("roster_b", RosterBChecks::run);
        register("roster_delivery", RosterDeliveryChecks::run);
        register("yinzhe_arts", com.myriad.character.skills.yinzhe.GuChecks::run);
        register("huzuo_control", com.myriad.game.match.AiPolicyFixture::twinControl);
        register("huzuo_relay", com.myriad.character.skills.huzuo.TwinChecks::relay);
        register("huzuo_solo", com.myriad.character.skills.huzuo.TwinChecks::solo);
        register("qinuo_windows", com.myriad.character.skills.qinuo.QinuoWindows::run);
        register("qinuo_orbit", com.myriad.character.skills.qinuo.QinuoChecks::run);
        register("jie_arts", com.myriad.game.hero.jie.JieArtsChecks::run);
        register("jie_duel", com.myriad.game.hero.jie.JieDuelChecks::run);
        register("jie_rift", com.myriad.game.hero.jie.JieRiftChecks::run);
        register("shuo_sequences", com.myriad.game.hero.shuo.ShuoSequenceChecks::run);
        register("shuo_eclipse", com.myriad.game.hero.shuo.ShuoEclipseChecks::run);
        register("shuo_pilot", ShuoPilotChecks::run);
        register("shuo_iaido_rework", ShuoIaidoReworkChecks::run);
        register("sulan_wind_eye", SulanWindEyeChecks::run);
        register("sulan_passives", com.myriad.game.hero.casters.SulanPassiveChecks::run);
        register("sulan_builds", com.myriad.game.hero.casters.SulanBuildChecks::run);
        register("sulan_drill", com.myriad.game.hero.casters.SulanDrillChecks::verify);
        register("tianxing_circuit", TianxingCircuitChecks::run);
        register("xuanchen_ink_portals", XuanchenInkPortalChecks::run);
        register("xuanchen_acceptance", com.myriad.game.hero.casters.XuanchenAcceptanceChecks::run);
        register("yike", YikeChecks::run);
        register("yike_refraction_prisms", YikeRefractionPrismChecks::run);
        register("yike_acceptance", YikeAcceptanceChecks::run);
        register("yingxiao_shadow_clones", YingxiaoShadowCloneChecks::run);
        register("yunsheng_covenant", YunshengCovenantChecks::run);
    }

    private static void registerBalanceAndCalibration() {
        register("balance_calibration_damage", BalanceCalibrationDamageChecks::run);
        register("balance_control_supply", BalanceControlSupplyChecks::run);
        register("balance_damage_support", BalanceDamageSupportChecks::run);
        register("balance_haste", BalanceVerticalChecks::hasteAndPurchases);
        register("balance_mage_support_113", MageSupportBalanceChecks::run);
        register("balance_roster_114_camps", BattlefieldMonsterChecks::fullRosterCamps);
        register("balance_roster_114_lane", BattlefieldLaneChecks::fullRoster);
        register("balance_roster_114_towers", BattlefieldBuildingChecks::fullRoster);
        register("balance_roster_camps", BattlefieldMonsterChecks::rosterCamps);
        register("balance_roster_lane", BattlefieldLaneChecks::roster);
        register("balance_roster_sword_frost", BalanceSwordFrostChecks::run);
        register("balance_roster_towers", BattlefieldBuildingChecks::roster);
        register("balance_shuo_chixiao", ShuoChixiaoBalanceChecks::run);
        register("balance_small_modes", SmallModeBalanceChecks::run);
        register("balance_sulan_fenjue", SulanFenjueBalanceChecks::run);
        register("balance_tianxing", TianxingBalanceChecks::run);
        register("balance_vertical", BalanceVerticalChecks::run);
        registerBattlefieldRoster("balance_roster_112", BALANCE_ROSTER_112);
        registerBattlefieldRoster("balance_roster_113", BALANCE_ROSTER_113);
        register("calibration_keheng", CalibrationSupportChecks::keheng);
        register("calibration_qingluo", CalibrationSupportChecks::qingluo);
        register("cherry_first_ten_damage", CherryFirstTenDamageChecks::run);
        register("cherry_hero_damage", CherryHeroDamageChecks::run);
        register("damage_growth", DamageGrowthChecks::run);
    }

    private static void registerAnimationAndActionSuites() {
        register("hero_action_time", HeroActionTimeChecks::run);
        register("ink_cast_animation", InkCastAnimationChecks::run);
        register("lingyuan_first_person", LingyuanHandCueChecks::run);
        register("melee_arc", helper -> {
            verifyMeleeArc(helper);
            helper.succeed();
        });
        register("melee_assist", MeleeAssistChecks::run);
        register("projectile_basic_assist", ProjectileBasicAssistChecks::run);
        register("staff_first_person", StaffCastChecks::run);
        register("tactical_belt_and_hub", com.myriad.client.TacticalBeltAndHubChecks::run);
        register("war_spirit_first_person", WarSpiritHandChecks::run);
        register("wind_cast_animation", WindCastAnimationChecks::run);
    }

    private static void registerBattlefieldRoster(String name, List<CharacterType> roles) {
        register(name + "_lane", helper -> BattlefieldLaneChecks.roster(helper, roles));
        register(name + "_camps", helper -> BattlefieldMonsterChecks.rosterCamps(helper, roles));
        register(name + "_towers", helper -> BattlefieldBuildingChecks.roster(helper, roles));
    }

    private static void register(String name, Consumer<GameTestHelper> function) {
        Registry.register(BuiltInRegistries.TEST_FUNCTION, Identifier.fromNamespaceAndPath("myriad", name), function);
    }

    public static LaneSystem.Layout laneFixtureLayout() {
        try {
            return (LaneSystem.Layout) field(LaneSystem.class, null, "layout");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot access lane fixture layout", e);
        }
    }

    private static Object field(Class<?> owner, Object instance, String name) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(instance);
    }

    @SuppressWarnings("unchecked")
    private static void run(GameTestHelper helper) {
        ModState.setEnabled(true);
        helper.runAfterDelay(3, () -> {
            try {
                SharedControlChecks.verifyCombatContracts(helper);
                SharedControlChecks.verifyGeometry(helper);
                verifyMeleeArc(helper);
                var level = helper.getLevel();
                BlockPos a = helper.absolutePos(new BlockPos(3, 2, 3));
                MonsterManager.spawn(level, a, MonsterType.FROST_WEB_MATRIARCH);
                MonsterManager.spawn(level, a.offset(3, 0, 0), MonsterType.SPRING_REEF_GUARDIAN);
                java.util.ArrayList<Mob> monsters = new java.util.ArrayList<>();
                for (Object state : ((Map<?, ?>) field(MonsterManager.class, null, "STATES")).values()) {
                    monsters.add((Mob) field(state.getClass(), state, "entity"));
                }
                helper.assertTrue(monsters.size() == 2, "Both medium monsters must be created");
                for (Mob mob : monsters) {
                    mob.checkDespawn();
                    helper.assertTrue(!mob.isRemoved(), "Managed monsters must survive peaceful despawn checks");
                }
                var player = (net.minecraft.server.level.ServerPlayer) helper.makeMockServerPlayer(GameType.SURVIVAL);
                player.connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(level.getServer(),
                        new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND), player,
                        net.minecraft.server.network.CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                    // The GameTest exercises server rules without a negotiated client transport.
                    @Override public void send(net.minecraft.network.protocol.Packet<?> packet) { }
                };
                player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
                player.setPos(a.getX(), a.getY(), a.getZ());
                float before = player.getHealth();
                NpcCombat.hit(player, monsters.getFirst(), 9, DamageCalc.Kind.PHYSICAL);
                helper.assertTrue(player.getHealth() < before, "NPC attack must reduce survival player health on peaceful");
                player.damageCooldownTime = 0;
                var tower = com.myriad.registry.ModEntities.DEFENSE_TOWER.get().create(level,
                        net.minecraft.world.entity.EntitySpawnReason.MOB_SUMMONED);
                before = player.getHealth();
                NpcCombat.hit(player, tower, 9, DamageCalc.Kind.PHYSICAL);
                helper.assertTrue(player.getHealth() < before, "Tower attack must reduce survival player health on peaceful");
                float towerHp = tower.getHealth();
                for (DamageCalc.Kind kind : DamageCalc.Kind.values()) {
                    DamageCalc.Roll result = DamageCalc.dealDamage(player, tower, 100, kind);
                    helper.assertTrue(result.damage() == 0 && tower.getHealth() == towerHp,
                            "All skill damage kinds must ignore towers");
                }
                tower.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.SLOWNESS, 100, 3));
                tower.setDeltaMovement(new net.minecraft.world.phys.Vec3(2, 1, 2));
                helper.assertTrue(!tower.hasEffect(net.minecraft.world.effect.MobEffects.SLOWNESS)
                        && tower.getDeltaMovement().lengthSqr() == 0
                        && !com.myriad.combat.effect.KnockbackBuffer.allow(tower),
                        "Towers must reject skill statuses and forced motion");

                // The following cases construct a three-lane, three-tier map from scratch.
                // A previous case may have persisted a two-tier profile or crystal positions.
                var levelData = (net.minecraft.world.level.storage.ServerLevelData) level.getLevelData();
                long originalTime = level.getGameTime();
                if (GameManager.get().getPhase() != GameManager.Phase.WAITING) {
                    GameManager.get().resetToLobby(level.getServer(), false);
                }
                var layout = new LaneSystem.Layout();
                layout.fountains.put(Faction.GUARDIAN, a);
                layout.fountains.put(Faction.DESTRUCTION, a.offset(30, 0, 0));
                for (var lane : LaneSystem.Lane.values()) {
                    int z = lane.ordinal() * 5;
                    layout.paths.get(lane).put(1, a.offset(0, 0, z));
                    layout.paths.get(lane).put(2, a.offset(30, 0, z));
                    layout.paths.get(lane).put(3, a.offset(0, 0, z));
                }
                LaneSystem.activateLayout(layout);
                var reversed = LaneSystem.orderedPath(LaneSystem.Lane.TOP, Faction.DESTRUCTION);
                helper.assertTrue(reversed.size() == 2 && reversed.getFirst().equals(a.offset(30, 0, 0)),
                        "Looped route must spawn from opposite bases");
                var savedTop = new java.util.LinkedHashMap<>(layout.paths.get(LaneSystem.Lane.TOP));
                layout.paths.get(LaneSystem.Lane.TOP).clear();
                helper.assertTrue(LaneSystem.orderedPath(LaneSystem.Lane.TOP, Faction.DESTRUCTION).size() == 4,
                        "Fallback route must reverse without immutable-list crash");
                layout.paths.get(LaneSystem.Lane.TOP).putAll(savedTop);
                helper.assertTrue(MatchTempo.STANDARD.firstWaveTicks() == 1400L
                        && MatchTempo.CHERRY_V1.firstWaveTicks() == 700L
                        && MatchTempo.CHERRY_V4.firstWaveTicks() == 500L
                        && MatchTempo.CHERRY_V4.waveIntervalTicks() == 600L,
                        "Map profiles retain their configured first wave delay and interval");
                helper.assertTrue(Math.abs(MatchBalance.towerScale(0, 1) - 1.30) < .0001
                        && Math.abs(MatchBalance.towerScale(0, 4) - 2.20) < .0001,
                        "Consecutive tower hits against heroes must grow by 30 percent and cap at four stacks");
                helper.assertTrue(Math.abs(MatchBalance.underdogScale(2) - 1.25) < .0001
                                && Math.abs(MatchBalance.underdogScale(99) - 2.0) < .0001,
                        "Underdog kill rewards must start at a two-level gap and cap at double");
                helper.assertTrue(com.myriad.player.PlayerDataProvider.healthRegenPulseAmount(.8) == 4
                        && com.myriad.player.PlayerDataProvider.healthRegenPulseTicks(.8) == 100,
                        "Health regeneration must floor its five-second integer pulse");
                helper.assertTrue(com.myriad.player.PlayerDataProvider.healthRegenPulseAmount(.04) == 1
                        && com.myriad.player.PlayerDataProvider.healthRegenPulseTicks(.04) == 500,
                        "Sub-one five-second regeneration must convert to the seconds needed to heal one health");
                for (BlockPos pos : BlockPos.betweenClosed(a.offset(-2, -1, -2), a.offset(45, -1, 14))) {
                    level.setBlock(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
                }
                for (BlockPos pos : BlockPos.betweenClosed(a.offset(-2, 0, -2), a.offset(45, 4, 14))) {
                    level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
                }
                long matchStart = originalTime;
                var matchSnapshot = GameManager.snapshot().getAsJsonObject();
                matchSnapshot.addProperty("phase", "PLAYING");
                matchSnapshot.addProperty("matchStartTime", matchStart);
                matchSnapshot.addProperty("tempo", MatchTempo.STANDARD.name());
                GameManager.restore(matchSnapshot, level.getServer());

                levelData.setGameTime(matchStart + 1399);
                LaneSystem.tick(level);
                helper.assertTrue(LaneSystem.snapshot().get("wave").getAsInt() == 0,
                        "No wave must spawn before the first wave tick");

                levelData.setGameTime(matchStart + 1400);
                LaneSystem.tick(level);
                helper.assertTrue(LaneSystem.snapshot().get("wave").getAsInt() == 1
                                && LaneSystem.snapshot().getAsJsonArray("units").size() == 24,
                        "First wave must spawn 4 minions for each of 6 team-lanes");

                levelData.setGameTime(matchStart + 2199);
                LaneSystem.tick(level);
                helper.assertTrue(LaneSystem.snapshot().get("wave").getAsInt() == 1,
                        "Second wave must wait for the 800-tick interval");

                levelData.setGameTime(matchStart + 2200);
                LaneSystem.tick(level);
                var wave2 = LaneSystem.snapshot();
                helper.assertTrue(wave2.get("wave").getAsInt() == 2
                                && wave2.getAsJsonArray("units").size() == 48
                                && wave2.get("nextWave").getAsLong() - (matchStart + 2200) == 800L,
                        "Wave interval must be 40 seconds (800 ticks)");

                levelData.setGameTime(matchStart + 3000);
                LaneSystem.tick(level);
                var wave3 = LaneSystem.snapshot();
                var wave3Units = wave3.getAsJsonArray("units");
                helper.assertTrue(wave3.get("wave").getAsInt() == 3 && wave3Units.size() == 72,
                        "Three waves must produce 72 live minions");
                long magic = 0, melee = 0;
                for (var entry : wave3Units) {
                    String kind = entry.getAsJsonObject().get("kind").getAsString();
                    if (kind.equals("MAGIC")) magic++;
                    if (kind.equals("MELEE")) melee++;
                }
                helper.assertTrue(magic == 6 && melee == 36, "Wave 3 replaces exactly one ranged per team-lane");

                for (int step = 1; step <= 25; step++) {
                    levelData.setGameTime(matchStart + 3000 + step);
                    LaneSystem.tick(level);
                }
                for (Mob monster : monsters) helper.assertTrue(monster.isAlive() && !monster.isRemoved(), "Monster disappeared after ticking");
                helper.assertTrue(LaneSystem.snapshot().getAsJsonArray("units").size() == 72, "Minions disappeared after ticking");
                var laneBox = new net.minecraft.world.phys.AABB(a).inflate(128);
                var liveMinions = level.getEntitiesOfClass(LaneMinionEntity.class, laneBox, Mob::isAlive);
                helper.assertTrue(liveMinions.size() == 72, "All 72 custom LaneMinionEntity instances must remain alive");

                var topMinions = liveMinions.stream()
                        .filter(m -> Math.abs(m.getZ() - (a.getZ() + 0.5)) < 2.5)
                        .toList();
                var ownMob = topMinions.stream()
                        .filter(m -> LaneSystem.factionOf(m) == Faction.GUARDIAN)
                        .findFirst().orElseThrow();
                var enemy = topMinions.stream()
                        .filter(m -> LaneSystem.factionOf(m) == Faction.DESTRUCTION)
                        .findFirst().orElseThrow();
                for (var other : topMinions) {
                    if (other != ownMob && other != enemy) other.setPos(a.getX() - 40, a.getY(), a.getZ() + 0.5);
                }
                ownMob.setPos(a.getX() + 0.5, a.getY(), a.getZ() + 0.5);
                enemy.setPos(a.getX() + 4.5, a.getY(), a.getZ() + 0.5);
                float enemyHpBefore = LaneSystem.health(enemy);
                for (int step = 26; step <= 70; step++) {
                    levelData.setGameTime(matchStart + 3000 + step);
                    LaneSystem.tick(level);
                }
                helper.assertTrue(LaneSystem.health(enemy) < enemyHpBefore,
                        "Minion must acquire and damage a nearby enemy");
                enemy.setPos(a.getX() + 40.5, a.getY(), a.getZ() + 0.5);
                float enemyHpAtEscape = LaneSystem.health(enemy);
                double ownXBefore = ownMob.getX();
                for (int step = 71; step <= 80; step++) {
                    levelData.setGameTime(matchStart + 3000 + step);
                    LaneSystem.tick(level);
                }
                helper.assertTrue(LaneSystem.health(enemy) == enemyHpAtEscape,
                        "Escaped target must be dropped without further attacks");
                helper.assertTrue(ownMob.getX() >= ownXBefore,
                        "Lost target must continue forward without retreating");
                levelData.setGameTime(originalTime);

                verifyPersistence(helper, player);
                verifyTowerAdvance(helper, a);
                RuneRemovalChecks.run(helper, player);
                verifyDashHitbox(helper, player, a);
                verifySiegeAndGrowth(helper, player, a);
                verifyProgressionAndTraining(helper, player);
                verifyRetiredCoreEffects(helper, player);

                verifyBaseAndCrystal(helper,player,a);
                ModState.setEnabled(false);
                var tabName = com.myriad.player.PlayerDataProvider.tabListName(player);
                helper.assertTrue(tabName == null,
                        "Disabled mod must leave tab names to vanilla scoreboard formatting");
                helper.succeed();
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void verifyMeleeArc(GameTestHelper helper) {
        var origin = net.minecraft.world.phys.Vec3.ZERO;
        var facing = new net.minecraft.world.phys.Vec3(0, 0, 1);
        double angle = com.myriad.combat.BasicAttackSystem.MELEE_HALF_ANGLE;
        helper.assertTrue(com.myriad.combat.BasicAttackSystem.inMeleeArc(origin, facing,
                new net.minecraft.world.phys.AABB(1, 0, 1.5, 1.6, 1.8, 2.1), 3, angle),
                "Melee must hit targets beside the crosshair inside the forward sector");
        helper.assertTrue(!com.myriad.combat.BasicAttackSystem.inMeleeArc(origin, facing,
                new net.minecraft.world.phys.AABB(-.3, 0, -2.5, .3, 1.8, -1.9), 3, angle),
                "Melee must not hit targets behind the attacker");
        helper.assertTrue(!com.myriad.combat.BasicAttackSystem.inMeleeArc(origin, facing,
                new net.minecraft.world.phys.AABB(-.3, 0, 3.1, .3, 1.8, 3.7), 3, angle),
                "Melee must not exceed its reach");
        helper.assertTrue(!com.myriad.combat.BasicAttackSystem.inMeleeArc(origin, facing,
                new net.minecraft.world.phys.AABB(-.3, 3, 1, .3, 4.8, 1.6), 3, angle),
                "Melee must not damage targets on another floor");
        helper.assertTrue(com.myriad.combat.BasicAttackSystem.inMeleeArc(origin, facing,
                new net.minecraft.world.phys.AABB(-1.6, 0, 1.5, -1, 1.8, 2.1), 3, angle),
                "Melee sector must be symmetric on the left and right");
        helper.assertTrue(!com.myriad.combat.BasicAttackSystem.inMeleeArc(origin, facing,
                new net.minecraft.world.phys.AABB(2.4, 0, -.3, 3, 1.8, .3), 3, angle),
                "Melee must not damage a target outside the sector even when it is within reach");
        helper.assertTrue(!com.myriad.combat.BasicAttackSystem.inMeleeArc(origin, facing,
                new net.minecraft.world.phys.AABB(1.9, 0, 1.25, 2.1, 1.8, 1.45), 3, angle),
                "Melee must reject a small target just outside the new 80 degree sector");
    }

    private static void verifyRetiredCoreEffects(GameTestHelper helper, net.minecraft.server.level.ServerPlayer player) {
        var data = com.myriad.player.PlayerDataProvider.get(player);
        String oldRole = data.getCharacterId();
        float oldHp = player.getHealth();
        data.setCharacterId("fenjue"); player.setHealth(player.getMaxHealth() * .2F);
        com.myriad.character.skills.fenjue.FenJuePassiveSkill.tick(player, data);
        var ad = player.getAttribute(com.myriad.registry.ModAttributes.PHYSICAL_ATTACK);
        var fury = net.minecraft.resources.Identifier.parse("myriad:fenjue_passive_ad");
        helper.assertTrue(ad.hasModifier(fury) && Math.abs(ad.getModifier(fury).amount() - .35) < .0001,
                "Fenjue passive grants 35% AD at twenty percent health");
        player.setHealth(player.getMaxHealth() * .21F);
        com.myriad.character.skills.fenjue.FenJuePassiveSkill.tick(player, data);
        helper.assertTrue(!ad.hasModifier(fury), "Fenjue passive is inactive above twenty percent health");
        data.setCharacterId(oldRole);
        com.myriad.character.skills.fenjue.FenJuePassiveSkill.tick(player, data);
        helper.assertTrue(!ad.hasModifier(fury), "Other heroes cannot inherit Fenjue passive");
        data.setLastCombatGameTime(-1); player.setHealth(oldHp);
    }

    private static void verifyProgressionAndTraining(GameTestHelper helper, net.minecraft.server.level.ServerPlayer player) {
        var data = com.myriad.player.PlayerDataProvider.get(player);
        data.setCharacterId("yingxiao"); data.setFaction(Faction.GUARDIAN);
        data.setLevel(1); data.setXp(0);
        com.myriad.player.PlayerHealthSystem.fill(player);
        player.setHealth(70); data.setMana(17);
        com.myriad.player.LevelSystem.addXp(player, data, com.myriad.player.LevelSystem.xpToNext(1));
        helper.assertTrue(data.getLevel() == 2 && player.getHealth() == 70 && data.getMana() == 17,
                "Level-up must preserve current HP and mana, not refill them");
        data.setXp(com.myriad.player.LevelSystem.xpToNext(2));
        com.myriad.player.LevelSystem.addXp(player, data, 0);
        helper.assertTrue(data.getLevel() == 3, "Stored full XP must reconcile even with zero new XP");
        var position = player.position();
        TrainingMode.setEnabled(true);
        var deathCancelled = com.myriad.player.PlayerDataProvider.onLivingDeath(player, player.damageSources().generic());
        TrainingMode.setEnabled(false);
        helper.assertTrue(deathCancelled && player.position().equals(position)
                && player.getHealth() == player.getMaxHealth() && !HeroRespawnSystem.isWaiting(player),
                "Training death must instantly revive in place without spectator countdown");
    }

    private static void verifyDashHitbox(GameTestHelper helper, net.minecraft.server.level.ServerPlayer player, BlockPos a) {
        var level = helper.getLevel();
        var from = new net.minecraft.world.phys.Vec3(a.getX(), a.getY(), a.getZ());
        var to = from.add(8,0,0);
        player.setPos(to.x,to.y,to.z);
        var one = EntityTypes.PIG.create(level, net.minecraft.world.entity.EntitySpawnReason.MOB_SUMMONED);
        var two = EntityTypes.PIG.create(level, net.minecraft.world.entity.EntitySpawnReason.MOB_SUMMONED);
        one.setPos(from.x+3,from.y,from.z+.8); two.setPos(from.x+5,from.y,from.z+.8);
        level.addFreshEntity(one);level.addFreshEntity(two);
        var hits = com.myriad.combat.DashHitbox.targets(player,from,to,1.2,java.util.Set.of());
        helper.assertTrue(hits.contains(one) && hits.contains(two), "Swept dash detects both victims between endpoint ticks");
        hits = com.myriad.combat.DashHitbox.targets(player,from,to,1.2,java.util.Set.of(one.getUUID()));
        helper.assertTrue(!hits.contains(one) && hits.contains(two), "Already-hit enemy cannot hide a new dash victim");
        one.discard();two.discard();
    }

    @SuppressWarnings("unchecked")
    private static void verifyPersistence(GameTestHelper helper, net.minecraft.server.level.ServerPlayer player)
            throws ReflectiveOperationException {
        var data = com.myriad.player.PlayerDataProvider.get(player);
        data.setCharacterId("yingxiao"); data.setLevel(9); data.setGold(1234); data.resetMatchGoldEarned(2468); data.setXp(87);
        data.setFaction(Faction.GUARDIAN); data.setSkillLevel("test_skill", 4); data.setCooldown("test_skill", 83);
        var codec = com.myriad.player.PlayerData.CODEC;
        var encoded = codec.encodeStart(net.minecraft.nbt.NbtOps.INSTANCE, data).getOrThrow();
        var restored = codec.parse(net.minecraft.nbt.NbtOps.INSTANCE, encoded).getOrThrow();
        var cloned = new com.myriad.player.PlayerData(); cloned.copyStateFrom(restored);
        helper.assertTrue("yingxiao".equals(restored.getCharacterId()) && restored.getLevel() == 9
                && restored.getGold() == 1234 && restored.getMatchGoldEarned() == 2468
                && restored.getXp() == 87 && restored.getFaction() == Faction.GUARDIAN,
                "Player progression must survive persistent attachment codec roundtrip");
        helper.assertTrue(cloned.getMatchGoldEarned() == 2468,
                "Gross match gold must survive the death-clone copy path");
        helper.assertTrue(restored.getSkillLevels().get("test_skill") == 4 && restored.getCooldown("test_skill") == 83,
                "Skills and cooldowns must persist across codec roundtrip");
        var legacyEquipment = codec.parse(net.minecraft.nbt.NbtOps.INSTANCE,
                net.minecraft.nbt.StringTag.valueOf("{\"characterId\":\"yingxiao\",\"equipment\":[\"qingfeng\",\"\"]}")).getOrThrow();
        helper.assertTrue("yingxiao".equals(legacyEquipment.getCharacterId()),
                "Legacy equipment arrays in old saves must be ignored cleanly");
        var manager = GameManager.get();
        var phase = GameManager.class.getDeclaredField("phase"); phase.setAccessible(true);
        phase.set(manager, GameManager.Phase.PLAYING);
        ((Map<java.util.UUID,Faction>) field(GameManager.class,manager,"factions")).put(player.getUUID(),Faction.GUARDIAN);
        manager.onPlayerQuit(player);
        GameManager.restore(com.google.gson.JsonParser.parseString(MatchProgress.JSON.toJson(GameManager.snapshot())),helper.getLevel().getServer());
        helper.assertTrue(GameManager.get().getPhase() == GameManager.Phase.PLAYING
                && GameManager.get().factionOf(player) == Faction.GUARDIAN, "Disconnect and world reload must preserve match and faction");
        GameManager.get().onPlayerJoin(player);
        helper.assertTrue(data.getGold() == 1234 && "yingxiao".equals(data.getCharacterId()), "Reconnect must not reset character progression");
        var lanes = com.google.gson.JsonParser.parseString(MatchProgress.JSON.toJson(LaneSystem.snapshot())).getAsJsonObject();
        lanes.getAsJsonArray("units").get(0).getAsJsonObject().addProperty("health", 17);
        LaneSystem.restore(helper.getLevel(),lanes);
        var restoredLanes = LaneSystem.snapshot();
        helper.assertTrue(restoredLanes.getAsJsonArray("units").size() == 72
                        && restoredLanes.get("wave").getAsInt() == 3,
                "World reload must restore all minions and wave number without duplicate spawning");
        boolean foundDamaged = false;
        for (var entry : restoredLanes.getAsJsonArray("units")) {
            if (entry.getAsJsonObject().get("health").getAsDouble() == 17.0) {
                foundDamaged = true;
                break;
            }
        }
        helper.assertTrue(foundDamaged, "Damaged minion health must survive world reload");
        var levelData = (net.minecraft.world.level.storage.ServerLevelData) helper.getLevel().getLevelData();
        long prevTime = helper.getLevel().getGameTime();
        levelData.setGameTime(restoredLanes.get("nextWave").getAsLong() - 1);
        LaneSystem.tick(helper.getLevel());
        helper.assertTrue(LaneSystem.snapshot().get("wave").getAsInt() == 3
                        && LaneSystem.snapshot().getAsJsonArray("units").size() == 72,
                "Ticking before nextWave after restore must not duplicate spawns");
        levelData.setGameTime(prevTime);
        var monsters = com.google.gson.JsonParser.parseString(MatchProgress.JSON.toJson(MonsterManager.snapshot())).getAsJsonObject();
        MonsterManager.restore(helper.getLevel(),monsters);
        helper.assertTrue(((Map<?,?>)field(MonsterManager.class,null,"STATES")).size() == 2,
                "World reload must restore monsters without losing or duplicating spawns");
        player.getInventory().setItem(2, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND));
        player.experienceLevel = 12;
        com.myriad.player.PlayerDataProvider.resetForHostSession(player);
        var fresh = com.myriad.player.PlayerDataProvider.get(player);
        helper.assertTrue(fresh != data && fresh.getCharacterId() == null && fresh.getFaction() == null
                && fresh.getLevel() == 1 && fresh.getXp() == 0 && fresh.getGold() == 0
                && fresh.getSkillLevels().isEmpty() && fresh.getCooldown("test_skill") == 0
, "New host session must discard all persisted player progression");
        helper.assertTrue(player.getInventory().isEmpty() && player.experienceLevel == 0
                && player.getHealth() == player.getMaxHealth(), "Host reset must clear inventory and restore baseline vitals");
        phase.set(GameManager.get(),GameManager.Phase.WAITING);
        helper.assertTrue(LaneSystem.minionReward(12, false) == 3 && LaneSystem.minionReward(18, false) == 4
                && LaneSystem.minionReward(65, true) == 65 && LaneSystem.minionReward(65, false) == 16,
                "Magic minion starts at 65 gold and non-last-hit gold rounds down at 25 percent");
        var standard = MatchTempo.STANDARD;
        var cherry = MatchTempo.CHERRY_V4;
        helper.assertTrue(LaneSystem.minionReward(19, false, true, 0, standard) == 15
                && LaneSystem.minionReward(25, false, true, 0, standard) == 20,
                "Standard non-last-hit experience rounds down at 80 percent");
        helper.assertTrue(LaneSystem.minionBaseXp(LaneSystem.Kind.MELEE) == 19
                && LaneSystem.minionBaseXp(LaneSystem.Kind.RANGED) == 25
                && LaneSystem.minionBaseXp(LaneSystem.Kind.MAGIC) == 25
                && LaneSystem.minionBaseXp(LaneSystem.Kind.SIEGE) == 53,
                "Lane XP budget across all minion types");
        helper.assertTrue(LaneSystem.minionReward(19, false, true, 0, cherry) == 37
                && LaneSystem.minionReward(25, false, true, 0, cherry) == 48,
                "Cherry V4 applies the 75 percent share and 260 percent XP before flooring");
        helper.assertTrue(LaneSystem.minionReward(12, true) == 12 && LaneSystem.minionReward(24, true) == 24,
                "Player last hits retain full rewards");
        var queued = new java.util.ArrayDeque<Long>();
        com.myriad.character.SequentialChargeTimers.enqueue(queued, 100, 20);
        com.myriad.character.SequentialChargeTimers.enqueue(queued, 105, 20);
        helper.assertTrue(queued.removeFirst() == 120 && queued.peekFirst() == 140,
                "Missing charges must recover one at a time");
        var reduced = new java.util.ArrayList<Long>();
        com.myriad.character.SequentialChargeTimers.enqueue(reduced, 100, 20);
        com.myriad.character.SequentialChargeTimers.enqueue(reduced, 105, 20);
        com.myriad.character.SequentialChargeTimers.moveFirstTo(reduced, 110);
        helper.assertTrue(reduced.get(0) == 110 && reduced.get(1) == 130,
                "Reducing the active recharge must shift later charges without parallel recovery");
    }

    private static void verifyBaseAndCrystal(GameTestHelper helper,net.minecraft.server.level.ServerPlayer player,BlockPos a) {
        var level=helper.getLevel();
        var layout=configureTowerFixture(a);
        layout.fountains.put(Faction.GUARDIAN,a);
        layout.fountains.put(Faction.DESTRUCTION,a.offset(40,0,0));
        layout.crystals.put(Faction.DESTRUCTION,a.offset(20,0,0));
        LaneSystem.activateLayout(layout);
        BaseRules.logout(player); // Independent fixture: earlier damage tests marked this mock player in combat.
        var overworld=level.getServer().overworld();
        var clock=(net.minecraft.world.level.storage.ServerLevelData)overworld.getLevelData();
        long savedTime=overworld.getGameTime();
        long now=Math.max(savedTime,4800);
        clock.setGameTime(now);
        var matchSnapshot=GameManager.snapshot().getAsJsonObject();
        matchSnapshot.addProperty("phase","PLAYING");
        matchSnapshot.addProperty("matchStartTime",now);
        matchSnapshot.addProperty("tempo",MatchTempo.STANDARD.name());
        var factionsJson=new com.google.gson.JsonObject();
        factionsJson.addProperty(player.getUUID().toString(),Faction.GUARDIAN.name());
        matchSnapshot.add("factions",factionsJson);
        GameManager.restore(matchSnapshot,level.getServer());
        com.myriad.player.PlayerDataProvider.get(player).setFaction(Faction.GUARDIAN);
        LaneSystem.tick(level);
        try {
            player.setPos(a.getX()+.5,a.getY(),a.getZ()+.5);
            helper.assertTrue(BaseRules.canBuySupplies(player),"Own base permits supply buying");
            BaseRules.tick(player);
            player.setPos(a.getX()+12,a.getY(),a.getZ()+.5);
            helper.assertTrue(!BaseRules.canBuySupplies(player),"Supply buying must be rejected outside 10 blocks");
            var data=com.myriad.player.PlayerDataProvider.get(player);int gold=data.getGold();
            helper.assertTrue(!com.myriad.game.arena.TacticalSupplySystem.buy(player,"not_a_supply")&&data.getGold()==gold,
                    "Rejected purchase cannot spend gold");
            BaseRules.tick(player);
            var haste=net.minecraft.resources.Identifier.parse("myriad:base_haste");
            helper.assertTrue(player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).hasModifier(haste),"Leaving base grants haste");
            BaseRules.combat(player,null);
            helper.assertTrue(!player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).hasModifier(haste),"Taking damage immediately removes haste");
            BaseRules.logout(player);
            player.setPos(a.getX()+.5,a.getY(),a.getZ()+.5);BaseRules.tick(player);
            player.setPos(a.getX()+12,a.getY(),a.getZ()+.5);BaseRules.tick(player);
            BaseRules.combat(null,player);
            helper.assertTrue(!player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).hasModifier(haste),"Dealing damage immediately removes haste");
            helper.assertTrue(LaneSystem.minionReward(100,true)==100,"Opening minions keep base rewards");
            var scoreLayout=layout.copy();
            scoreLayout.crystals.clear();
            LaneSystem.activateLayout(scoreLayout);
            long deadline=now+GameRules.matchDurationTicks();
            helper.assertTrue(GameManager.get().getRemainingTicks(deadline-1)==1 && GameManager.get().getRemainingTicks(deadline)==0,
                    "A score match advertises a countdown through its last tick");
            LaneSystem.activateLayout(layout);
            GameManager.get().checkTimeout(deadline);
            helper.assertTrue(GameManager.get().getRemainingTicks(deadline)==-1 && GameManager.get().getPhase()==GameManager.Phase.PLAYING,
                    "A crystal match neither expires nor advertises a time limit");
            matchSnapshot.addProperty("matchStartTime",now-2400);
            GameManager.restore(matchSnapshot,level.getServer());
            helper.assertTrue(LaneSystem.minionReward(100,true)==110
                    &&LaneSystem.minionReward(100,false)==27&&LaneSystem.minionReward(100,false,true)==88,
                    "Two minutes increases last-hit, shared gold, and shared experience rewards");
            matchSnapshot.addProperty("matchStartTime",now-4800);
            GameManager.restore(matchSnapshot,level.getServer());
            helper.assertTrue(LaneSystem.minionReward(100,true)==120,"Four minutes adds another ten percent");
            matchSnapshot.addProperty("matchStartTime",now);
            GameManager.restore(matchSnapshot,level.getServer());

            var searchBox=new net.minecraft.world.phys.AABB(a).inflate(160);
            var crystal=level.getEntitiesOfClass(Mob.class,searchBox,
                    m->m.isAlive()&&m.getType()==com.myriad.registry.ModEntities.BASE_CRYSTAL.get()).stream().findFirst().orElseThrow();
            var topTowers=level.getEntitiesOfClass(Mob.class,searchBox,
                    m->m.isAlive()&&m.getType()==com.myriad.registry.ModEntities.DEFENSE_TOWER.get()
                            &&LaneSystem.factionOf(m)==Faction.DESTRUCTION
                            &&Math.abs(m.getZ()-(a.getZ()+0.5))<2.0)
                    .stream().sorted(java.util.Comparator.comparingDouble(Mob::getX)).toList();
            helper.assertTrue(topTowers.size()==3,"Top lane must spawn all three destruction towers");

            NpcCombat.hit(crystal,player,50,DamageCalc.Kind.PHYSICAL);
            helper.assertTrue(LaneSystem.health(crystal)==LaneSystem.CRYSTAL_HEALTH,"Protected crystal must reject damage");
            NpcCombat.hit(topTowers.get(0),player,1_000_000,DamageCalc.Kind.TRUE);
            NpcCombat.hit(topTowers.get(1),player,1_000_000,DamageCalc.Kind.TRUE);
            NpcCombat.hit(crystal,player,50,DamageCalc.Kind.PHYSICAL);
            helper.assertTrue(LaneSystem.health(crystal)==LaneSystem.CRYSTAL_HEALTH,"Two towers are insufficient to unlock crystal");
            NpcCombat.hit(topTowers.get(2),player,1_000_000,DamageCalc.Kind.TRUE);
            crystal.damageCooldownTime=0;
            NpcCombat.hit(crystal,player,50,DamageCalc.Kind.PHYSICAL);
            helper.assertTrue(LaneSystem.health(crystal)<LaneSystem.CRYSTAL_HEALTH,"Three destroyed towers allow crystal damage");
            crystal.damageCooldownTime=0;
            NpcCombat.hit(crystal,player,1_000_000,DamageCalc.Kind.TRUE);
            helper.assertTrue(GameManager.get().getPhase()==GameManager.Phase.ENDED&&GameManager.get().getWinner()==Faction.GUARDIAN,
                    "Destroying the crystal must end the match for its enemy");
            BaseRules.logout(player);
            // Consume the normal deferred end-of-match cleanup before another test enables the mod.
            GameManager.get().tick(level.getServer(),level.getGameTime() + 100);
            helper.assertTrue(GameManager.get().getPhase()==GameManager.Phase.WAITING && GameManager.get().getWinner()==null,
                    "Crystal completion cleanup must finish before the next check");
            LaneSystem.tick(level);
        } finally {
            clock.setGameTime(savedTime);
        }
    }

    private static LaneSystem.Layout configureTowerFixture(BlockPos a) {
        var layout=new LaneSystem.Layout();
        for(var faction:Faction.values())for(var lane:LaneSystem.Lane.values())for(int tier=1;tier<=3;tier++)
            layout.towers.put(new LaneSystem.TowerKey(faction,lane,tier),a.offset(4+faction.ordinal()*16+tier*4,0,lane.ordinal()*5));
        return layout;
    }

    private static com.google.gson.JsonObject siegeState(com.google.gson.JsonObject snapshot, LaneMinionEntity siege) {
        return snapshot.getAsJsonArray("units").asList().stream()
                .map(com.google.gson.JsonElement::getAsJsonObject)
                .filter(unit -> unit.get("kind").getAsString().equals("SIEGE")
                        && unit.get("position").equals(MatchProgress.JSON.toJsonTree(siege.position())))
                .findFirst().orElseThrow();
    }

    private static void verifySiegeAndGrowth(GameTestHelper helper,net.minecraft.server.level.ServerPlayer player,BlockPos a) {
        var level=helper.getLevel();
        var levelData=(net.minecraft.world.level.storage.ServerLevelData)level.getLevelData();
        long savedTime=level.getGameTime();
        var layout=configureTowerFixture(a);
        layout.fountains.put(Faction.GUARDIAN,a);
        layout.fountains.put(Faction.DESTRUCTION,a.offset(40,0,0));
        LaneSystem.activateLayout(layout);

        long start=savedTime+100;
        var matchSnapshot=GameManager.snapshot().getAsJsonObject();
        matchSnapshot.addProperty("phase","PLAYING");
        matchSnapshot.addProperty("matchStartTime",start);
        matchSnapshot.addProperty("tempo",MatchTempo.STANDARD.name());
        var factionsJson=new com.google.gson.JsonObject();
        factionsJson.addProperty(player.getUUID().toString(),Faction.GUARDIAN.name());
        matchSnapshot.add("factions",factionsJson);
        GameManager.restore(matchSnapshot,level.getServer());
        com.myriad.player.PlayerDataProvider.get(player).setFaction(Faction.GUARDIAN);

        try {
            levelData.setGameTime(start+1400);
            LaneSystem.tick(level);
            var searchBox=new net.minecraft.world.phys.AABB(a).inflate(160);
            var topTowers=level.getEntitiesOfClass(Mob.class,searchBox,
                    m->m.isAlive()&&m.getType()==com.myriad.registry.ModEntities.DEFENSE_TOWER.get()
                            &&LaneSystem.factionOf(m)==Faction.DESTRUCTION
                            &&Math.abs(m.getZ()-(a.getZ()+0.5))<2.0)
                    .stream().sorted(java.util.Comparator.comparingDouble(Mob::getX)).toList();
            helper.assertTrue(topTowers.size()==3,"Siege fixture must spawn all three destruction top towers");

            NpcCombat.hit(topTowers.get(0),player,1_000_000,DamageCalc.Kind.TRUE);
            NpcCombat.hit(topTowers.get(1),player,1_000_000,DamageCalc.Kind.TRUE);
            levelData.setGameTime(start+2200);
            LaneSystem.tick(level);
            long siegeBeforeUnlock=LaneSystem.snapshot().getAsJsonArray("units").asList().stream()
                    .filter(u->u.getAsJsonObject().get("kind").getAsString().equals("SIEGE")).count();
            helper.assertTrue(siegeBeforeUnlock==0,"Two towers must not unlock siege units");

            NpcCombat.hit(topTowers.get(2),player,1_000_000,DamageCalc.Kind.TRUE);
            levelData.setGameTime(start+3000);
            LaneSystem.tick(level);
            var siegeRows=LaneSystem.snapshot().getAsJsonArray("units").asList().stream()
                    .map(com.google.gson.JsonElement::getAsJsonObject)
                    .filter(u->u.get("kind").getAsString().equals("SIEGE")).toList();
            helper.assertTrue(siegeRows.size()==1
                            && siegeRows.getFirst().get("faction").getAsString().equals(Faction.GUARDIAN.getName())
                            && siegeRows.getFirst().get("lane").getAsString().equals("TOP"),
                    "Siege unlock must replace one melee minion only on the unlocked faction and lane");

            var siegeMob=level.getEntitiesOfClass(LaneMinionEntity.class,searchBox,
                    m->m.isAlive()&&m.getType()==com.myriad.registry.ModEntities.SIEGE_MINION.get()).stream().findFirst().orElseThrow();
            helper.assertTrue(siegeMob.getBbHeight()==2F && siegeMob.getBbWidth()==1.5F,
                    "Siege dimensions must be 2 high and 1.5 wide");
            helper.assertTrue(siegeRows.getFirst().get("maxHealth").getAsFloat()==2240F*.9F
                            && siegeRows.getFirst().get("attackDamage").getAsFloat()==63F*.9F,
                    "Third-wave siege units use the 90 percent opening scale");

            var enemyHit=level.getEntitiesOfClass(LaneMinionEntity.class,searchBox,
                    m->m.isAlive()&&LaneSystem.factionOf(m)==Faction.DESTRUCTION).stream().findFirst().orElseThrow();
            NpcCombat.hit(siegeMob,enemyHit,1008,DamageCalc.Kind.TRUE);
            long fourthWaveAt = LaneSystem.snapshot().get("nextWave").getAsLong();
            levelData.setGameTime(fourthWaveAt);
            LaneSystem.tick(level);
            long fifthWaveAt = LaneSystem.snapshot().get("nextWave").getAsLong();
            levelData.setGameTime(fifthWaveAt);
            LaneSystem.tick(level);
            var fifthWave = LaneSystem.snapshot();
            helper.assertTrue(fifthWave.get("wave").getAsInt() == 5,
                    "The fixture must reach the first growth stage through real waves");
            var grownSiege = siegeState(fifthWave, siegeMob);
            helper.assertTrue(Math.abs(grownSiege.get("maxHealth").getAsFloat() - 2374.4F) < .01F
                            && Math.abs(grownSiege.get("health").getAsFloat() - 1187.2F) < .01F,
                    "Wave 5 reduced growth preserves current health ratio");

            levelData.setGameTime(start + 24000);
            LaneSystem.tick(level);
            var lateSiege = siegeState(LaneSystem.snapshot(), siegeMob);
            helper.assertTrue(Math.abs(lateSiege.get("maxHealth").getAsFloat() - 3404.8F) < .01F
                            && Math.abs(lateSiege.get("attackDamage").getAsFloat() - 110.88F) < .01F,
                    "20-minute siege spike must scale health and damage by the expected amounts");

            var second=com.myriad.registry.ModEntities.SIEGE_MINION.get().create(level,net.minecraft.world.entity.EntitySpawnReason.MOB_SUMMONED);
            level.addFreshEntity(second);
            siegeMob.setPos(a.getX()+3,a.getY(),a.getZ());second.setPos(siegeMob.getX(),siegeMob.getY(),siegeMob.getZ());
            for(int i=0;i<30;i++){NpcNavigation.separate(level,siegeMob);NpcNavigation.separate(level,second);}
            helper.assertTrue(siegeMob.distanceTo(second)>1.3,"Exactly overlapping siege constructs must separate");
            second.discard();

            var saved=LaneSystem.snapshot();
            LaneSystem.restore(level,saved);
            long nextWaveAt=saved.get("nextWave").getAsLong();
            levelData.setGameTime(nextWaveAt);
            LaneSystem.tick(level);
            long siegeAfterReload=LaneSystem.snapshot().getAsJsonArray("units").asList().stream()
                    .map(com.google.gson.JsonElement::getAsJsonObject)
                    .filter(u->u.get("kind").getAsString().equals("SIEGE")
                            && u.get("faction").getAsString().equals(Faction.GUARDIAN.getName())
                            && u.get("lane").getAsString().equals("TOP")).count();
            helper.assertTrue(siegeAfterReload>=2,"Siege unlock must survive match checkpoint reload");

            helper.assertTrue(MonsterManager.growthMultiplier(0)==1 && MonsterManager.growthMultiplier(2)==1
                    && Math.abs(MonsterManager.growthMultiplier(3)-1.03)<.0001 && Math.abs(MonsterManager.growthMultiplier(4)-1.06)<.0001,
                    "Monster growth starts at the third respawn and adds three percent each time");
            helper.assertTrue(Math.abs(MonsterManager.initialHealth(MonsterType.FROST_HARE, 0) - 770) < .01,
                    "Ordinary monster must use its declared effective health");
            helper.assertTrue(Math.abs(MonsterManager.initialHealth(MonsterType.AZURE_HORN_GUARDIAN, 0) - 10080) < .01,
                    "Epic monster must use its declared effective health");
            helper.assertTrue(Math.abs(LaneSystem.heroDamageMultiplier(0) - (100F / 115F)) < .001F,
                    "Opening minions must start with 15 armor-equivalent hero damage mitigation");
            helper.assertTrue(Math.abs(LaneSystem.heroDamageMultiplier(24000) - (100F / 150F)) < .001F
                    && Math.abs(LaneSystem.heroDamageMultiplier(1000000) - (100F / 150F)) < .001F,
                    "Minion hero protection must grow smoothly and cap at 50 armor-equivalent mitigation");
        } finally {
            GameManager.get().resetToLobby(level.getServer(),false);
            levelData.setGameTime(savedTime);
            LaneSystem.tick(level);
        }
    }

    private static void verifyTowerAdvance(GameTestHelper helper, BlockPos a) {
        var level = helper.getLevel();
        var levelData = (net.minecraft.world.level.storage.ServerLevelData) level.getLevelData();
        long savedTime = level.getGameTime();
        // The empty structure has no block entries; explicitly remove terrain
        // along the ranged attack ray and provide a walkable test floor.
        for (BlockPos pos : BlockPos.betweenClosed(a.offset(-1,0,-2), a.offset(42,12,12)))
            level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
        for (BlockPos pos : BlockPos.betweenClosed(a.offset(-1,-1,-2), a.offset(42,-1,12)))
            level.setBlock(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);

        var layout = new LaneSystem.Layout();
        layout.fountains.put(Faction.GUARDIAN, a);
        layout.fountains.put(Faction.DESTRUCTION, a.offset(40, 0, 0));
        for (int tier = 1; tier <= 3; tier++) {
            layout.towers.put(new LaneSystem.TowerKey(Faction.DESTRUCTION, LaneSystem.Lane.TOP, tier), a.offset(12 + tier * 8, 0, 0));
        }
        LaneSystem.activateLayout(layout);
        var path = LaneSystem.orderedPath(LaneSystem.Lane.TOP, Faction.GUARDIAN);
        helper.assertTrue(path.get(1).equals(a.offset(20,0,0)) && path.get(2).equals(a.offset(28,0,0))
                && path.get(3).equals(a.offset(36,0,0)),"Tower order must override the malformed manual route");

        long start = savedTime + 200;
        var matchSnapshot = GameManager.snapshot().getAsJsonObject();
        matchSnapshot.addProperty("phase", "PLAYING");
        matchSnapshot.addProperty("matchStartTime", start);
        matchSnapshot.addProperty("tempo", MatchTempo.STANDARD.name());
        GameManager.restore(matchSnapshot, level.getServer());

        try {
            levelData.setGameTime(start + 1400);
            LaneSystem.tick(level);
            var searchBox = new net.minecraft.world.phys.AABB(a).inflate(128);
            var towers = level.getEntitiesOfClass(Mob.class, searchBox,
                    m -> m.isAlive() && m.getType() == com.myriad.registry.ModEntities.DEFENSE_TOWER.get())
                    .stream().sorted(java.util.Comparator.comparingDouble(Mob::getX)).toList();
            Mob outerMob = towers.get(0);
            Mob innerMob = towers.get(1);
            var topMinions = level.getEntitiesOfClass(LaneMinionEntity.class, searchBox,
                    m -> m.isAlive() && Math.abs(m.getZ() - (a.getZ() + 0.5)) < 2.5);
            var guards = topMinions.stream()
                    .filter(m -> LaneSystem.factionOf(m) == Faction.GUARDIAN && m.style() % 3 == 0)
                    .toList();
            LaneMinionEntity minion = topMinions.stream()
                    .filter(m -> LaneSystem.factionOf(m) == Faction.GUARDIAN && m.style() % 3 == 1)
                    .findFirst().orElseThrow();
            LaneMinionEntity blocker = topMinions.stream()
                    .filter(m -> LaneSystem.factionOf(m) == Faction.DESTRUCTION)
                    .findFirst().orElseThrow();
            for (var other : level.getEntitiesOfClass(LaneMinionEntity.class, searchBox, Mob::isAlive)) {
                if (other != minion && !guards.contains(other)) other.setPos(a.getX() - 60, a.getY(), a.getZ());
            }

            // Remain outside waypoint arrival radius: ranged combat must still commit progress.
            for (var g : guards) g.setPos(outerMob.getX() - 3.0, outerMob.getY(), outerMob.getZ());
            minion.setPos(outerMob.getX() - 7.5, outerMob.getY(), outerMob.getZ());
            long clock = start + 1401;
            for (int step = 0; step < 40; step++, clock++) {
                levelData.setGameTime(clock);
                LaneSystem.tick(level);
            }
            helper.assertTrue(LaneSystem.health(outerMob) < LaneSystem.towerHealth(1), "Minion must actually damage its lane outer tower");

            NpcCombat.hit(outerMob, minion, 1_000_000, DamageCalc.Kind.TRUE);
            for (var g : guards) if (g.isAlive()) g.setPos(innerMob.getX() - 3.0, innerMob.getY(), innerMob.getZ());
            double before = minion.getX();
            float innerBefore = LaneSystem.health(innerMob);
            for (int step = 0; step < 80; step++, clock++) {
                levelData.setGameTime(clock);
                LaneSystem.tick(level);
                if (minion.isAlive()) minion.move(net.minecraft.world.entity.MoverType.SELF, minion.getDeltaMovement());
            }
            helper.assertTrue(minion.getX() >= before, "After tower destruction continue forward without retreat");
            helper.assertTrue(LaneSystem.health(innerMob) < innerBefore, "After outer tower dies select and damage inner tower");

            blocker.setPos(minion.getX() + 3, minion.getY(), minion.getZ());
            float blockerHpBefore = LaneSystem.health(blocker);
            for (int step = 0; step < 40; step++, clock++) {
                levelData.setGameTime(clock);
                LaneSystem.tick(level);
                if (minion.isAlive()) minion.move(net.minecraft.world.entity.MoverType.SELF, minion.getDeltaMovement());
            }
            helper.assertTrue(LaneSystem.health(blocker) < blockerHpBefore,
                    "Enemy wave must interrupt an existing tower target");

            NpcCombat.hit(blocker, minion, 20000, DamageCalc.Kind.TRUE);
            for (var g : guards) if (g.isAlive()) g.setPos(innerMob.getX() - 3.0, innerMob.getY(), innerMob.getZ());
            float innerBeforeResume = LaneSystem.health(innerMob);
            for (int step = 0; step < 60; step++, clock++) {
                levelData.setGameTime(clock);
                LaneSystem.tick(level);
                if (minion.isAlive()) minion.move(net.minecraft.world.entity.MoverType.SELF, minion.getDeltaMovement());
            }
            helper.assertTrue(LaneSystem.health(innerMob) < innerBeforeResume,
                    "After the wave is cleared resume attacking the lane tower");

            // Verify shared bend ordering and advancing past a destroyed outer tower behind a bend wall.
            BlockPos corner = a.offset(10, 0, 10);
            var bendLayout = new LaneSystem.Layout();
            bendLayout.fountains.put(Faction.GUARDIAN, a);
            bendLayout.fountains.put(Faction.DESTRUCTION, a.offset(28, 0, 0));
            bendLayout.corners.put(LaneSystem.Lane.TOP, corner);
            bendLayout.towers.put(new LaneSystem.TowerKey(Faction.DESTRUCTION, LaneSystem.Lane.TOP, 1), a.offset(20, 0, 10));
            bendLayout.towers.put(new LaneSystem.TowerKey(Faction.DESTRUCTION, LaneSystem.Lane.TOP, 2), a.offset(28, 0, 0));
            LaneSystem.activateLayout(bendLayout);
            var ownRoute = LaneSystem.orderedPath(LaneSystem.Lane.TOP, Faction.GUARDIAN);
            var enemyRoute = LaneSystem.orderedPath(LaneSystem.Lane.TOP, Faction.DESTRUCTION);
            helper.assertTrue(ownRoute.indexOf(corner) < ownRoute.indexOf(a.offset(20, 0, 10))
                    && enemyRoute.indexOf(corner) > enemyRoute.indexOf(a.offset(20, 0, 10)),
                    "Both factions must use the same bend between outer towers in opposite directions");

            for (BlockPos pos : BlockPos.betweenClosed(a.offset(13, 0, -1), a.offset(13, 3, 8)))
                level.setBlock(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);

            long bendStart = start + 500;
            matchSnapshot.addProperty("matchStartTime", bendStart);
            GameManager.restore(matchSnapshot, level.getServer());
            levelData.setGameTime(bendStart + 1400);
            LaneSystem.tick(level);

            var bendTowers = level.getEntitiesOfClass(Mob.class, searchBox,
                    m -> m.isAlive() && m.getType() == com.myriad.registry.ModEntities.DEFENSE_TOWER.get())
                    .stream().sorted(java.util.Comparator.comparingDouble((Mob m) -> m.getZ()).reversed()).toList();
            Mob bendOuter = bendTowers.get(0);
            Mob bendInner = bendTowers.get(1);
            var bendMinions = level.getEntitiesOfClass(LaneMinionEntity.class, searchBox,
                    m -> m.isAlive() && LaneSystem.factionOf(m) == Faction.GUARDIAN);
            LaneMinionEntity bendMinion = bendMinions.stream().findFirst().orElseThrow();
            NpcCombat.hit(bendOuter, bendMinion, 1_000_000, DamageCalc.Kind.TRUE);
            for (var other : level.getEntitiesOfClass(LaneMinionEntity.class, searchBox, Mob::isAlive)) {
                if (other != bendMinion) other.setPos(a.getX() - 60, a.getY(), a.getZ());
            }
            bendMinion.setPos(a.getX() + 10.5, a.getY(), a.getZ() + 10.5);
            var oldPosition = bendMinion.position();
            float bendInnerHp = LaneSystem.health(bendInner);
            for (int step = 1; step <= 10; step++) {
                levelData.setGameTime(bendStart + 1400 + step);
                LaneSystem.tick(level);
                if (bendMinion.isAlive()) bendMinion.move(net.minecraft.world.entity.MoverType.SELF, bendMinion.getDeltaMovement());
            }
            helper.assertTrue(LaneSystem.health(bendInner) == bendInnerHp,
                    "Do not latch onto a tower behind the bend wall");
            helper.assertTrue(bendMinion.position().distanceToSqr(oldPosition) > .01,
                    "After the outer tower dies the next wave must move beyond the bend");
        } finally {
            GameManager.get().resetToLobby(level.getServer(), false);
            levelData.setGameTime(savedTime);
            LaneSystem.tick(level);
        }
    }
}
