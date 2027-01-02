package com.myriad.client;

import com.myriad.client.firstperson.ShuoSheathedGripChecks;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;

/** Physical-client objective assertions only; no screenshot or subjective acceptance. */
public final class MyriadClientChecks implements ClientModInitializer {
    @Override public void onInitializeClient() {
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            run();
            if (Boolean.getBoolean("myriad.clientChecksOnly") && !InterfaceCapture.start()
                    && !ResourceAuditChecks.startFull(client)) client.stop();
        });
    }
    private static void run() {
        var checks = new LinkedHashMap<String, java.util.function.Consumer<ClientAssertions>>();
        checks.put("resource_audit", ResourceAuditChecks::verify);
        checks.put("ui_review", com.myriad.client.gui.UiReviewChecks::verify);
        checks.put("kill_feed", KillFeedClientChecks::verify);
        checks.put("flame_pipeline", FlamePipelineClientChecks::verify);
        checks.put("hit_feedback", HitFeedbackClientChecks::verify);
        checks.put("control_editor", ControlEditorChecks::verify);
        checks.put("panel_controls", com.myriad.client.gui.polish.PolishControlChecks::verify);
        checks.put("panel_art", com.myriad.client.gui.polish.PageArtChecks::verify);
        checks.put("panel_audio", com.myriad.client.audio.PanelAudioChecks::verify);
        checks.put("panel_requests", com.myriad.client.gui.polish.PanelRequestChecks::verify);
        checks.put("interface", InterfaceChecks::verify);
        checks.put("ai_invitation", com.myriad.client.gui.lobby.InvitationChecks::verify);
        checks.put("queue_strip", com.myriad.client.gui.lobby.QueueStripChecks::verify);
        checks.put("objective_plates", ObjectivePlateChecks::verify);
        checks.put("xp_arc", com.myriad.client.hud.XpArcChecks::verify);
        checks.put("draft_composition", com.myriad.client.gui.lobby.DraftCompositionChecks::verify);
        checks.put("archive_diagrams", com.myriad.client.gui.lobby.ArchiveDiagramChecks::verify);
        checks.put("battle_build", com.myriad.client.gui.choice.BuildStepsChecks::verify);
        checks.put("duel_build", com.myriad.client.gui.lobby.DuelBuildClientChecks::verify);
        checks.put("mvp_contributions", com.myriad.client.gui.ResultMetricsChecks::verify);
        checks.put("world_library", com.myriad.client.gui.astral.WorldLibraryChecks::verify);
        checks.put("bundled_world", com.myriad.client.gui.astral.BundledWorldChecks::verify);
        if (!Boolean.getBoolean("myriad.fenjueClientTest")) {
            checks.put("cendu_grip", com.myriad.client.firstperson.dagger.CenduGripChecks::verify);
            checks.put("cendu_spear_motion", com.myriad.client.firstperson.dagger.CenduSpearMotionChecks::verify);
            checks.put("opera_motion", com.myriad.client.firstperson.dagger.OperaMotionChecks::verify);
            checks.put("frost_staff_motion", com.myriad.client.firstperson.hand.FrostStaffMotionChecks::verify);
            checks.put("sulan_grip", com.myriad.client.firstperson.hand.SulanGripChecks::verify);
            checks.put("herb_staff_motion", com.myriad.client.firstperson.hand.HerbStaffMotionChecks::verify);
            checks.put("orbit_motion", com.myriad.client.firstperson.OrbitMotionChecks::verify);
            checks.put("spirit_bell_motion", com.myriad.client.firstperson.hand.SpiritBellMotionChecks::verify);
            checks.put("jade_sword_motion", com.myriad.client.firstperson.blade.JadeSwordMotionChecks::verify);
            checks.put("shadow_dagger_motion", com.myriad.client.firstperson.dagger.ShadowDaggerMotionChecks::verify);
            checks.put("thunder_blade_motion", com.myriad.client.firstperson.blade.ThunderBladeMotionChecks::verify);
            checks.put("luoxia_bow_motion", com.myriad.client.firstperson.ranged.LuoxiaBowMotionChecks::verify);
            checks.put("yike_cannon_motion", com.myriad.client.firstperson.ranged.YikeCannonMotionChecks::verify);
            checks.put("war_blade_motion", com.myriad.client.firstperson.blade.WarBladeMotionChecks::verify);
            checks.put("flame_dao_motion", com.myriad.client.firstperson.heavy.FlameDaoMotionChecks::verify);
            checks.put("ink_banner_motion", com.myriad.client.firstperson.hand.InkBannerMotionChecks::verify);
            checks.put("keheng_rapier_motion", com.myriad.client.firstperson.ranged.KehengRapierMotionChecks::verify);
            checks.put("hero_garbs", HeroGarbChecks::verify);
            checks.put("ai_hero_skins", AiHeroSkinChecks::verify);
            checks.put("qianya_motion", com.myriad.client.firstperson.QianyaMotionChecks::verify);
            checks.put("hurt_arcs", HurtArcClientChecks::verify);
            checks.put("new5_inspects", com.myriad.client.firstperson.NewFiveInspectChecks::verify);
            checks.put("shuo_arm_model", ShuoArmClientChecks::verify);
            checks.put("shuo_sheathed_grip", ShuoSheathedGripChecks::verify);
            checks.put("shuo_held_transform", ShuoHeldHookClientChecks::verify);
            checks.put("shuo_blade_motion", com.myriad.client.firstperson.blade.ShuoBladeMotionChecks::verify);
            checks.put("lobby_visuals", LobbyVisualsClientChecks::verify);
            checks.put("tactical_map", TacticalMapChecks::verify);
            checks.put("fog_visibility", FogVisibilityChecks::verify);
            checks.put("match_history", ResultArchiveChecks::verify);
            checks.put("history_interactions", HistoryInteractionChecks::verify);
            checks.put("settings_interactions", com.myriad.client.gui.SettingsInteractionChecks::verify);
            checks.put("tutorial_onboarding", TutorialClientChecks::verify);
            checks.put("skill_key_guide", SkillKeyGuideChecks::verify);
        }
        var results = new LinkedHashMap<String, Object>();
        var assertions = new ClientAssertions();
        Throwable failure = null;
        for (var entry : checks.entrySet()) {
            int before = assertions.count();
            try {
                entry.getValue().accept(assertions);
                results.put(entry.getKey(), java.util.Map.of("passed", true, "assertions", assertions.count() - before));
            } catch (Throwable error) {
                results.put(entry.getKey(), java.util.Map.of("passed", false, "assertions", assertions.count() - before, "error", error.toString()));
                failure = error;
                break;
            }
        }
        var report = new LinkedHashMap<String, Object>();
        report.put("passed", failure == null);
        report.put("assertions", assertions.count());
        report.put("checks", results);
        var path = Path.of(System.getProperty("myriad.clientChecksReport", "../build/reports/fabric-client-checks.json")).toAbsolutePath();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(report));
        } catch (java.io.IOException error) { throw new IllegalStateException(error); }
        if (failure != null) throw new IllegalStateException("Physical client objective checks failed: " + path, failure);
        System.out.println("[MYRIAD-CLIENT-CHECKS] PASS: " + assertions.count() + " assertions; report=" + path);
    }
}
