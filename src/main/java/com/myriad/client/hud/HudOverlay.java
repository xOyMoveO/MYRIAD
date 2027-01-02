package com.myriad.client.hud;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.CombatImpactAudio;
import com.myriad.client.DpsTracker;
import com.myriad.client.HitFeedback;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.LobbyClient;
import com.myriad.client.MatchBgm;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.TeamSignalClient;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.overlay.CombatStatsPanel;
import com.myriad.client.overlay.ControlStatusOverlay;
import com.myriad.client.overlay.DamageFloater;
import com.myriad.client.overlay.HealFloater;
import com.myriad.client.overlay.KillAnnouncementOverlay;
import com.myriad.client.overlay.LowHealthVignette;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.overlay.RewardFloater;
import com.myriad.client.overlay.TowerAlertOverlay;
import com.myriad.client.render.EnemyHealthBars;
import com.myriad.client.render.HealthBarFx;
import com.myriad.client.render.HealthBarMotion;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.client.state.LobbyHudPolicy;
import com.myriad.client.state.MinimapClientState;
import com.myriad.client.state.MinimapConfig;
import com.myriad.client.state.SkillChargeClient;
import com.myriad.client.state.YikeHud;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;

import com.myriad.character.CharacterType;
import com.myriad.character.Skill;
import com.myriad.network.NetworkSetup;
import com.myriad.network.NetworkSetup.PlayerDataPayload;

/** 对局信息、个人战斗面板和世界提示。 */
public class HudOverlay implements HudElement {
    public static final HudOverlay INSTANCE = new HudOverlay();

    /** 攻击目标生命显示：entityId + 显示截止时间（毫秒） */
    private static int targetEntityId = -1;
    private static long targetExpireTime = 0;
    private static final long TARGET_DISPLAY_MS = 5000;
    private static long hurtFeedbackUntil;
    private static float hurtFeedbackStrength;
    /** 假人（训练目标）mod 血量（原版血量上限 1024，假人走 mod 跟踪） */
    private static int targetModHpEntity = -1;
    private static float targetModHp = -1;
    private static float targetModMaxHp = -1;
    private static float targetPhysicalDefense = 0;
    private static float targetMagicDefense = 0;
    private static final HealthBarMotion TARGET_MOTION = new HealthBarMotion();
    private static int targetMotionEntity = -1;

    public static void resetTargetMotion() {
        TARGET_MOTION.clear();
        targetMotionEntity = -1;
    }
    private static NetworkSetup.VeinStatusPayload veinStatus =
            new NetworkSetup.VeinStatusPayload(false, 0, false, 0, 0, 0, 1);

    public static void setVeinStatus(NetworkSetup.VeinStatusPayload payload) {
        veinStatus = payload;
    }

    /** 攻击后设置显示目标（服务端包回调，主线程） */
    public static void setTarget(int entityId, float physicalDefense, float magicDefense) {
        targetEntityId = entityId;
        targetExpireTime = System.currentTimeMillis() + TARGET_DISPLAY_MS;
        targetPhysicalDefense = Math.max(0, physicalDefense);
        targetMagicDefense = Math.max(0, magicDefense);
        if (entityId != targetMotionEntity) {
            TARGET_MOTION.clear();
            targetMotionEntity = entityId;
        }
        if (entityId != targetModHpEntity) {
            targetModHpEntity = -1;
            targetModHp = -1;
            targetModMaxHp = -1;
        }
    }

    /** 假人 mod 血量同步（服务端包回调，主线程） */
    public static void setJiarenHp(int entityId, float hp, float maxHp) {
        targetModHpEntity = entityId;
        targetModHp = hp;
        targetModMaxHp = maxHp;
    }

    public static void resetHurtFeedback() {
        hurtFeedbackUntil = 0;
        hurtFeedbackStrength = 0;
        HurtArcs.reset();
    }

    public static void showHurtFeedback(NetworkSetup.HurtFeedbackPayload payload) {
        HurtArcs.receive(payload.direction());
        float damage = payload.healthDamage(), maxHealth = payload.maxHealth();
        boolean playSound = payload.playSound();
        if(!ClientDataHolder.modEnabled()||!Float.isFinite(damage)||damage<=0)return;
        float ratio = damage / Math.max(1.0F, maxHealth);
        hurtFeedbackStrength = Math.max(hurtFeedbackStrength,
                net.minecraft.util.Mth.clamp(.18F + ratio * 2.2F, .18F, .62F));
        hurtFeedbackUntil = System.currentTimeMillis() + 320L;
        if (playSound) CombatImpactAudio.hurt(ratio);
    }

    private static final int LINE_HEIGHT = 12;
    private static final int TEXT_COLOR = 0xFFFFFFFF;
    private static final int HIGHLIGHT_COLOR = 0xFF55FFFF;

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, DeltaTracker delta) {
        if (Minecraft.getInstance().gui.screen() instanceof com.myriad.client.gui.HudEditorScreen
                || com.myriad.client.state.MatchScene.cinematic()) return;
        boolean duel = com.myriad.client.duel.DuelClient.active();
        if (duel && com.myriad.client.duel.DuelClient.view().spectating()) return;
        if (!duel) RealmLocationHud.draw(gui);
        boolean inLobby = LobbyHudPolicy.isInLobby();
        if (inLobby) {
            renderLobbyHud(gui);
            return;
        }
        if (!ClientDataHolder.modEnabled() || !ClientDataHolder.inGame()) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        if (Option.HURT.on() && nowMs < hurtFeedbackUntil && (Option.VIGNETTE.value()==0 || com.myriad.client.overlay.LowHealthVignette.currentRatio() < 0)) {
            float remaining = (hurtFeedbackUntil - nowMs) / 320.0F;
            int alpha = Math.clamp(Math.round(255.0F * hurtFeedbackStrength * remaining), 0, 180);
            int width = Minecraft.getInstance().getWindow().getGuiScaledWidth();
            int height = Minecraft.getInstance().getWindow().getGuiScaledHeight();
            gui.fill(0, 0, width, height, alpha << 24 | 0x00A80000);
        } else {
            hurtFeedbackStrength = 0.0F;
        }
        PlayerDataPayload data = ClientDataHolder.get();
        HudLayoutConfig.render(gui, HudLayoutConfig.Element.FEEDBACK,
                () -> HitFeedback.draw(gui));
        if (data == null) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        if (!duel) TeamSignalClient.render(gui,font);
        var combatLayout = CombatHudOverlay.draw(gui, font);
        com.myriad.client.input.InputFeedback.drawReminder(gui, font, combatLayout);
        HudLayoutConfig.render(gui, HudLayoutConfig.Element.BELT, () -> TacticalBeltOverlay.render(gui, font));
        boolean zoom = MinimapOverlay.isHeld();
        boolean map = TacticalMapInput.isOpen() || zoom;
        if (!map) ControlStatusOverlay.render(gui, font, combatLayout != null);
        YikeHud.drawMuzzle(gui, font);
        com.myriad.client.state.JieHearing.draw(gui, font);
        var preparation=ClientDataHolder.pickState();
        int seconds = LobbyClient.preparationSeconds();
        if (seconds < 0 && preparation != null && preparation.state() == 1 && preparation.countdownTick() >= 0
                && Minecraft.getInstance().level != null) {
            seconds = (int)Math.max(0,(preparation.countdownTick()-Minecraft.getInstance().level.getGameTime()+19)/20);
        }
        Component notice = duel ? null : LobbyHudPolicy.resolveNotice(false, LobbyClient.snapshot(), seconds, data.characterId());
        int reserved = 0;
        if (notice != null && (data.combatActive() || data.combatPreparing())) {
            var info = HudLayoutConfig.state(HudLayoutConfig.Element.INFO);
            var plate = info.visible() ? HudGeometry.at(HudLayoutConfig.Element.INFO, info, gui.guiWidth(), gui.guiHeight()) : null;
            int width = font.width(notice) + 10;
            int y = HudGeometry.noticeTop(plate, (gui.guiWidth() - width) / 2, width);
            reserved = y + 17;
        } else if (notice != null) reserved = 35;
        // The match phase belongs to this viewer. A respawning participant still receives the scoreboard.
        boolean playing = ClientDataHolder.phase() == com.myriad.game.GameManager.Phase.PLAYING
                && !data.training() && !data.combatPreparing();
        if (!duel && (playing || data.combatActive() || data.combatPreparing())) HudLayoutConfig.render(gui, HudLayoutConfig.Element.INFO, () -> {
            int x = 6;
            int y = 6;
            BattleScore score = !playing ? null : data.remainTicks() >= 0
                    ? BattleScore.timed(data.remainTicks(), data.guardianScore(), data.destructionScore())
                    : MatchTabOverlay.crystalScore();
            Component faction = score != null ? score.title(ClientDataHolder.factionName())
                    : Component.translatable("hud.myriad.faction_label", ClientDataHolder.factionName())
                            .withStyle(net.minecraft.ChatFormatting.BOLD);
            Component objective = score != null ? score.line()
                    : playing ? Component.translatable("hud.myriad.destroy_crystal") : null;
            boolean occluded = combatLayout != null && Minecraft.getInstance().gui.screen() instanceof ChatScreen
                    && (overlapsInfoRow(gui, combatLayout.bounds(), x, y, font.width(faction), font.lineHeight)
                    || objective != null && overlapsInfoRow(gui, combatLayout.bounds(), x, y + LINE_HEIGHT, font.width(objective), font.lineHeight));
            if (!occluded) {
                infoText(gui, font, faction, x, y, HIGHLIGHT_COLOR);
                if (objective != null) infoText(gui, font, objective, x, y + LINE_HEIGHT, TEXT_COLOR);
            }
        });
        if (!duel && !map) HudLayoutConfig.render(gui, HudLayoutConfig.Element.TEAM, () -> TeamHudOverlay.render(gui, font));
        HudLayoutConfig.render(gui, HudLayoutConfig.Element.BUFFS, () -> renderBuffs(gui, font, !map));
        com.myriad.client.input.TideInput.drawAtmosphere(gui);
        HudLayoutConfig.render(gui, HudLayoutConfig.Element.FEEDBACK,
                () -> com.myriad.client.input.TideInput.draw(gui, font));
        HudLayoutConfig.render(gui, HudLayoutConfig.Element.PROMPTS, () -> {
            boolean interrupted = ControlStatusOverlay.current().stun() > 0 || RespawnSpectatorView.isActive();
            if (interrupted) {
                RespawnSpectatorView.render(gui, font);
                return;
            }
            renderBasicCrosshairCue(gui);
            renderIndependentTime(gui);
            renderPlacementHint(gui, font);
            renderSulanCrosshairCue(gui, font);
            renderQingluoCrosshairCue(gui, font);
            if (ClientDataHolder.buffTicks("recall") > 0) renderRecall(gui, font, combatLayout);
            else SkillChargeClient.render(gui, font, delta.getGameTimeDeltaPartialTick(false),
                    combatLayout == null ? null : combatLayout.bounds());
        });
        HudLayoutConfig.render(gui, HudLayoutConfig.Element.TARGET, () -> renderTargetHealth(gui, font));
        if (!duel) HudLayoutConfig.render(gui, HudLayoutConfig.Element.OBJECTIVE, () -> renderVeinStatus(gui, font));
        if (KillAnnouncementOverlay.isActive()) HudLayoutConfig.render(gui, HudLayoutConfig.Element.KILL_FEED,
                () -> KillAnnouncementOverlay.render(gui, font));
        DpsTracker.render(gui, font, combatLayout);
        HudLayoutConfig.render(gui, HudLayoutConfig.Element.COMBAT_STATS,
                () -> CombatStatsPanel.render(gui, font));
        HudLayoutConfig.render(gui, HudLayoutConfig.Element.FLOATERS, () -> {
            if (Option.HEAL.on()) HealFloater.render(gui, font);
            if (Option.DAMAGE.on()) DamageFloater.render(gui, font, delta.getGameTimeDeltaPartialTick(false));
            if (Option.FLOAT_REWARDS.on()) RewardFloater.render(gui, font);
        });
        // The cursor may borrow an idle target slot, never displace an attack, objective or interaction.
        boolean previewBoss = targetEntityId < 0 && !map && notice == null && (veinStatus == null || !veinStatus.visible())
                && Minecraft.getInstance().gui.screen() == null && !Minecraft.getInstance().options.keyPlayerList.isDown()
                && !com.myriad.client.gui.lobby.TwinWheel.isOpen()
                && !com.myriad.client.gui.lobby.TacticalSupplyWheel.isOpen()
                && !com.myriad.client.gui.lobby.TeamSignalWheel.isOpen();
        EnemyHealthBars.render(gui, font, delta.getGameTimeDeltaPartialTick(false), previewBoss);
        // World-space health bars must not cover the map when the camera turns.
        if (!duel && !map) HudLayoutConfig.render(gui, HudLayoutConfig.Element.MINIMAP, () -> MinimapOverlay.render(gui, font));
        renderYinzheLethalEdge(gui);
        if (zoom) MinimapOverlay.enlarged(gui, font);
        com.myriad.client.gui.lobby.TwinWheel.render(gui);
        com.myriad.client.gui.lobby.TacticalSupplyWheel.renderOverlay(gui);
        com.myriad.client.gui.lobby.TeamSignalWheel.renderOverlay(gui);
        if (map) {
            if (!zoom) TacticalMapInput.draw(gui);
            ControlStatusOverlay.render(gui, font, combatLayout != null);
        }
        int follow = RespawnSpectatorView.renderCompact(gui, font, reserved);
        int top = Math.max(reserved, follow);
        if (!duel) {
            HudLayoutConfig.render(gui, HudLayoutConfig.Element.TAB, () -> MatchTabOverlay.render(gui, font, top));
            HudLayoutConfig.render(gui, HudLayoutConfig.Element.ANNOUNCEMENTS, () -> TowerAlertOverlay.render(gui, font, top));
            if (KillAnnouncementOverlay.hasGrand()) KillAnnouncementOverlay.renderGrand(gui, font, top);
        }
        if (notice != null) {
            gui.pose().pushMatrix().translate(0, reserved - 35);
            drawNoticeBanner(gui, font, notice);
            gui.pose().popMatrix();
        }
        // Keep the safety cue above tactical maps, wheels and the scoreboard.
        HurtArcs.draw(gui, combatLayout);
    }

    private static void renderYinzheLethalEdge(GuiGraphicsExtractor gui) {
        int danger = ClientDataHolder.buffTicks("yz_danger");
        if (danger <= 0 || Option.VIGNETTE.value() <= 0) return;
        float strength = (Option.VIGNETTE.value() / 100f) * (Option.FLASH_LIMIT.on() || LobbyClient.reducedMotion() ? 0.45f : 1.0f);
        double pulse = LobbyClient.reducedMotion() ? 0.75 : (0.55 + 0.45 * Math.sin(net.minecraft.util.Util.getMillis() * 0.012));
        int alpha = Math.clamp(Math.round(64 * strength * pulse), 0, 72);
        if (alpha <= 2) return;
        int w = gui.guiWidth(), h = gui.guiHeight();
        int edge = (alpha << 24) | 0xB832E8;
        int inner = ((alpha / 2) << 24) | 0x6A1296;
        int t = 4;
        gui.fill(0, 0, w, t, edge);
        gui.fill(0, h - t, w, h, edge);
        gui.fill(0, t, t, h - t, edge);
        gui.fill(w - t, t, w, h - t, edge);
        gui.fill(t, t, w - t, t * 2, inner);
        gui.fill(t, h - t * 2, w - t, h - t, inner);
    }

    /** Simplified lobby HUD: hides combat panels while keeping queue/proposal/remake notices visible. */
    private static void renderLobbyHud(GuiGraphicsExtractor gui) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.gui.hud.isHidden()) {
            return;
        }
        Font font = mc.font;
        var preparation = ClientDataHolder.pickState();
        int seconds = LobbyClient.preparationSeconds();
        if (seconds < 0 && preparation != null && preparation.state() == 1 && preparation.countdownTick() >= 0
                && mc.level != null) {
            seconds = (int) Math.max(0, (preparation.countdownTick() - mc.level.getGameTime() + 19) / 20);
        }
        Component notice = LobbyHudPolicy.resolveNotice(
                true, LobbyClient.snapshot(), seconds, ClientDataHolder.characterId());
        drawNoticeBanner(gui, font, notice);
        drawLobbyBgmPlaque(gui, font, MatchBgm.activeLobbyTrack(), MatchBgm.activeTrackStartedAtMs(), notice);
        if (ClientDataHolder.modEnabled() && ClientDataHolder.inGame()) {
            HudLayoutConfig.render(gui, HudLayoutConfig.Element.TAB, () -> MatchTabOverlay.render(gui, font));
        }
    }

    private static void drawLobbyBgmPlaque(
            GuiGraphicsExtractor gui,
            Font font,
            MatchBgm.Track track,
            long startedAtMs,
            Component notice) {
        Component banner = LobbyHudPolicy.resolveLobbyBgmBanner(track);
        if (banner == null) {
            return;
        }
        boolean reduced = MenuMotion.reducedMotion();
        long elapsedMs = startedAtMs > 0L ? Math.max(0L, MenuMotion.nowMs() - startedAtMs) : 6000L;
        float enter = reduced ? 1.0f : MenuMotion.easeOutCubic(elapsedMs / 320.0f);
        if (enter <= 0.05f) {
            return;
        }
        float emphasis = reduced ? 0.0f : 1.0f - Math.clamp((elapsedMs - 5000.0f) / 1200.0f, 0.0f, 1.0f);
        float alpha = enter * (0.86f + 0.14f * emphasis);

        int guiWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int textW = font.width(banner);
        int plaqueW = textW + 30;
        int plaqueH = 18;
        int baseLeft = Math.max(10, guiWidth - 10 - plaqueW);
        int top = 10;
        if (notice != null) {
            int noticeRight = (guiWidth + font.width(notice)) / 2 + 5;
            if (baseLeft < noticeRight + 8) {
                top = 36;
            }
        }
        int slideX = reduced ? 0 : Math.round((1.0f - enter) * 14.0f);
        int left = baseLeft + slideX;
        int right = left + plaqueW;
        int bottom = top + plaqueH;

        gui.fill(left, top, right, bottom, scaleArgb(0xCC, 0x0C161C, alpha));
        int borderCol = scaleArgb(0xB8, 0xC4A068, alpha);
        gui.fill(left, top, right, top + 1, borderCol);
        gui.fill(left, bottom - 1, right, bottom, borderCol);
        gui.fill(left, top + 1, left + 1, bottom - 1, borderCol);
        gui.fill(right - 1, top + 1, right, bottom - 1, borderCol);

        int topSheenA = Math.round((0x2C + 0x38 * emphasis) * alpha);
        gui.fill(left + 1, top + 1, right - 1, top + 2, (Math.clamp(topSheenA, 0, 255) << 24) | 0x00FFF2C0);

        // 左侧金玉双色竖标（呼应 LobbyTheme 标题栏风格）
        gui.fill(left + 4, top + 4, left + 6, bottom - 6, scaleArgb(0xFF, LobbyTheme.GOLD, alpha));
        gui.fill(left + 4, bottom - 6, left + 6, bottom - 4, scaleArgb(0xFF, LobbyTheme.JADE, alpha));

        // 3 条律动音柱（减动效开启时保持静止均衡高度）
        int barX = left + 9;
        int barBottom = bottom - 4;
        int h0, h1, h2;
        if (reduced) {
            h0 = 5;
            h1 = 8;
            h2 = 6;
        } else {
            double sec = MenuMotion.nowMs() / 1000.0;
            h0 = 3 + (int) Math.round(5.0 * (0.5 + 0.5 * Math.sin(sec * 3.8)));
            h1 = 4 + (int) Math.round(5.0 * (0.5 + 0.5 * Math.sin(sec * 4.6 + 1.4)));
            h2 = 3 + (int) Math.round(5.0 * (0.5 + 0.5 * Math.sin(sec * 3.4 + 2.8)));
        }
        int jadeBar = scaleArgb(0xEB, LobbyTheme.JADE, alpha);
        int goldBar = scaleArgb(0xF5, LobbyTheme.GOLD, alpha);
        gui.fill(barX, barBottom - h0, barX + 2, barBottom, jadeBar);
        gui.fill(barX + 3, barBottom - h1, barX + 5, barBottom, goldBar);
        gui.fill(barX + 6, barBottom - h2, barX + 8, barBottom, jadeBar);

        gui.text(font, banner, left + 22, top + 5, scaleArgb(0xFF, LobbyTheme.MUTED, alpha));
    }

    private static int scaleArgb(int baseAlpha, int rgb, float scale) {
        int a = Math.clamp(Math.round(baseAlpha * scale), 8, 255);
        return (a << 24) | (rgb & 0x00FFFFFF);
    }

    private static void drawNoticeBanner(GuiGraphicsExtractor gui, Font font, Component notice) {
        if (notice == null) {
            return;
        }
        int width = font.width(notice) + 10;
        int left = (gui.guiWidth() - width) / 2;
        if (left < RealmLocationHud.RIGHT && RealmLocationHud.visible()) {
            // Leave the right edge used by the lobby music plaque unchanged.
            int available = Math.min(gui.guiWidth() - 8, left + width) - RealmLocationHud.RIGHT;
            if (available > 0) {
                float scale = Math.min(1F, (float) available / width);
                gui.pose().pushMatrix();
                gui.pose().translate(RealmLocationHud.RIGHT, 25 - 7 * scale);
                gui.pose().scale(scale);
                gui.fill(0, 0, width, 14, 0xDD111C24);
                gui.text(font, notice, 5, 2, 0xFFFFD79A);
                gui.pose().popMatrix();
                return;
            }
        }
        gui.fill(left, 18, left + width, 32, 0xDD111C24);
        gui.text(font, notice, left + 5, 20, 0xFFFFD79A);
    }

    /** Long localized objectives must stay inside the same bounds as the editor and chat exclusion. */
    public static void infoText(GuiGraphicsExtractor gui, Font font, Component line, int x, int y, int color) {
        float scale = Math.min(1F, HudGeometry.INFO_WIDTH / (float) Math.max(1, font.width(line)));
        gui.pose().pushMatrix().translate(x, y).scale(scale);
        gui.fill(-2, -1, font.width(line) + 2, font.lineHeight + 1, 0xC008131B);
        gui.text(font, line, 0, 0, color);
        gui.pose().popMatrix();
    }

    private static boolean overlapsInfoRow(GuiGraphicsExtractor gui, CombatHudLayout.Bounds panel,
                                           int x, int y, int width, int height) {
        var pose = gui.pose(); // The same scale and position already applied to both INFO text rows.
        float left = pose.m20() + x * pose.m00();
        float top = pose.m21() + y * pose.m11();
        float right = left + (width + 1) * pose.m00();
        float bottom = top + (height + 1) * pose.m11();
        return left < panel.right() && right > panel.x() && top < panel.bottom() && bottom > panel.y();
    }

    private void renderRecall(GuiGraphicsExtractor gui, Font font, CombatHudLayout.Layout layout) {
        int ticks = ClientDataHolder.buffTicks("recall");
        if (ticks <= 0) return;
        String text=Component.translatable("hud.myriad.recall",String.format(java.util.Locale.ROOT,"%.1f",ticks/20.0)).getString();
        int duration = ClientDataHolder.syncedCounter(com.myriad.game.lobby.RecallSystem.DURATION_KEY);
        float progress = 1.0F - ticks / (float)Math.max(ticks, duration);
        CastProgressBar.draw(gui,font,text,progress,layout == null ? null : layout.bounds());
    }

    /** 位于灵脉范围内时显示双方人数与双向占领进度。 */
    private void renderVeinStatus(GuiGraphicsExtractor gui, Font font) {
        NetworkSetup.VeinStatusPayload status = veinStatus;
        if (status == null || !status.visible()) return;
        int sw = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int cx = sw / 2;
        // 攻击目标血条存在时自动下移，避免与目标物防/法防文字重叠。
        int y = targetEntityId >= 0 ? 43 : 10;
        Component title = status.large() ? Component.translatable("hud.myriad.vein_large")
                : Component.translatable("hud.myriad.vein_" + switch (status.index()) {
                    case 1 -> "moon";
                    case 2 -> "fire";
                    case 3 -> "wood";
                    default -> "unknown";
                });
        gui.text(font, title, cx - font.width(title) / 2, y, 0xFFFFE27A);
        String counts = Component.translatable("faction.myriad.guardian").getString() + " "
                + status.guardianPlayers() + "  VS  " + status.destructionPlayers() + " "
                + Component.translatable("faction.myriad.destruction").getString();
        gui.text(font, counts, cx - font.width(counts) / 2, y + 11, 0xFFFFFFFF);
        int w = 180;
        int h = 7;
        int x = cx - w / 2;
        int barY = y + 23;
        int middle = x + w / 2;
        gui.fill(x - 1, barY - 1, x + w + 1, barY + h + 1, 0xDD080B12);
        gui.fill(x, barY, x + w, barY + h, 0xAA30343D);
        float ratio = Math.min(1.0F, Math.abs(status.progress()) / (float) Math.max(1, status.captureTicks()));
        int length = Math.round((w / 2.0F) * ratio);
        if (status.progress() > 0) gui.fill(middle, barY, middle + length, barY + h, 0xFFFF5555);
        else if (status.progress() < 0) gui.fill(middle - length, barY, middle, barY + h, 0xFF55AAFF);
        gui.fill(middle, barY - 1, middle + 1, barY + h + 1, 0xFFFFFFFF);
        String progressText = Math.round(ratio * 100.0F) + "%";
        gui.text(font, progressText, cx - font.width(progressText) / 2, barY + h + 3, 0xFFFFFFFF);
    }

    /** 按住 Tab 时在玩家列表上方显示对局剩余时间 + 进度条 */

    /** 屏幕正上方：攻击目标的名称 + 生命值 + 血条（实时读取客户端实体，目标死亡/超时消失） */
    private void renderTargetHealth(GuiGraphicsExtractor gui, Font font) {
        if (targetEntityId < 0) {
            return;
        }
        if (System.currentTimeMillis() > targetExpireTime) {
            targetEntityId = -1;
            targetModHpEntity = -1;
            targetModHp = -1;
            targetModMaxHp = -1;
            targetPhysicalDefense = 0;
            targetMagicDefense = 0;
            resetTargetMotion();
            return;
        }
        net.minecraft.client.multiplayer.ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            targetEntityId = -1;
            targetModHpEntity = -1;
            targetModHp = -1;
            targetModMaxHp = -1;
            targetPhysicalDefense = 0;
            targetMagicDefense = 0;
            return;
        }
        net.minecraft.world.entity.Entity entity = level.getEntity(targetEntityId);
        if (!(entity instanceof net.minecraft.world.entity.LivingEntity living) || living.isDeadOrDying()) {
            targetEntityId = -1;
            targetModHpEntity = -1;
            targetModHp = -1;
            targetModMaxHp = -1;
            targetPhysicalDefense = 0;
            targetMagicDefense = 0;
            return;
        }
        var sample = EnemyHealthBars.visible(living);
        // Do not fall back to raw player health when the observer's sample is withdrawn.
        if (com.myriad.client.render.FogOfWarClient.hiddenActor(living)
                || living instanceof net.minecraft.world.entity.player.Player && sample == null) {
            targetEntityId = -1;
            resetTargetMotion();
            return;
        }
        boolean managed = EnemyHealthBars.managed(living);
        if (managed && (sample == null || sample.kind() != com.myriad.network.payload.EnemyHealthPayload.Kind.BOSS
                && sample.kind() != com.myriad.network.payload.EnemyHealthPayload.Kind.DUMMY)) return;
        float health = living.getHealth();
        float max = living.getMaxHealth();
        // 假人：使用 mod 同步的血量显示
        if (targetModHpEntity == entity.getId() && targetModHp >= 0) {
            health = targetModHp;
            max = targetModMaxHp > 0 ? targetModMaxHp : max;
        }
        if (sample != null) {
            health = sample.health();
            max = sample.maximum();
        }
        double targetDistance = living.position().distanceTo(Minecraft.getInstance().gameRenderer.mainCamera().position());
        if (Minecraft.getInstance().player == null || !com.myriad.network.payload.EnemyHealthPayload.inRange(
                Minecraft.getInstance().player.distanceToSqr(living))) return;
        String entityName = com.myriad.MyriadClient.entityDisplayName(living);
        if (sample != null && sample.kind() == com.myriad.network.payload.EnemyHealthPayload.Kind.BOSS) {
            EnemyHealthBars.drawBoss(gui, font, sample, entityName);
            return;
        }
        boolean compactTarget = targetDistance > 12;
        int cx = Minecraft.getInstance().getWindow().getGuiScaledWidth() / 2;
        int y = 10;
        String text = compactTarget ? entityName : entityName
                + " 生命: " + String.format("%.0f", health) + "/" + String.format("%.0f", max);
        gui.text(font, text, cx - font.width(text) / 2, y, 0xFFFFFFFF);
        long nowMs = net.minecraft.util.Util.getMillis();
        if (targetMotionEntity != entity.getId()) {
            TARGET_MOTION.clear();
            targetMotionEntity = entity.getId();
        }
        TARGET_MOTION.sample(health, max, sample == null ? 0.0F : sample.shield(), nowMs);
        boolean trailOn = Option.TRAIL.on();
        int shakeX = trailOn && Option.ANIMATIONS.on() && !compactTarget
                ? TARGET_MOTION.shakeOffsetPx(nowMs, 1.8F) : 0;
        boolean barSkin = com.myriad.client.render.HealthBarSkin.available();
        int w = (int) Math.round(140 * Math.clamp(12.0 / Math.max(12.0, targetDistance), .45, 1.0));
        int h = compactTarget ? (barSkin ? 2 : 3) : 6;
        int bx = cx - w / 2 + shakeX;
        int by = y + 10;
        if (barSkin) {
            if (compactTarget) {
                com.myriad.client.render.HealthBarSkin.drawFrame(gui,
                        com.myriad.client.render.HealthBarSkin.Frame.SLIM_RES, bx - 1, by - 1, w + 2, h + 2, false);
            } else {
                com.myriad.client.render.HealthBarSkin.drawFrame(gui,
                        com.myriad.client.render.HealthBarSkin.Frame.TARGET, bx - 2, by - 2, w + 4, h + 4, false);
                com.myriad.client.render.HealthBarSkin.drawTargetCapLeft(gui, bx - 9, by - 2, 8, h + 4);
                com.myriad.client.render.HealthBarSkin.drawTargetCapRight(gui, bx + w + 1, by - 2, 8, h + 4);
            }
        } else {
            gui.fill(bx - 1, by - 1, bx + w + 1, by + h + 1, 0xFF000000);
            gui.fill(bx, by, bx + w, by + h, 0x88000000);
        }
        float ratio = max <= 0 ? 0 : health / max;
        int fillW = (int) (w * Math.min(1.0f, Math.max(0.0f, ratio)));
        float flash = trailOn ? TARGET_MOTION.flashAlpha(nowMs) : 0.0F;
        if (trailOn && max > 0) {
            float trailHp = TARGET_MOTION.trailValue(health, nowMs);
            int trailW = Math.min(w, Math.round(w * Math.clamp(trailHp / max, 0.0F, 1.0F)));
            if (trailW > fillW) {
                HealthBarFx.drawDamageTrail(gui, bx, by, h, bx + fillW, bx + trailW, flash, false);
            }
        }
        if (fillW > 0) {
            if (barSkin) {
                var fillKind = ratio < 0.25f ? com.myriad.client.render.HealthBarSkin.Fill.LOW_HP
                        : ratio < 0.5f ? com.myriad.client.render.HealthBarSkin.Fill.TARGET_MID
                        : com.myriad.client.render.HealthBarSkin.Fill.ALLY;
                com.myriad.client.render.HealthBarSkin.drawFill(gui, fillKind, bx, by, fillW, h, false);
                if (!compactTarget && fillW > 2 && fillW < w) {
                    gui.fill(bx + fillW - 1, by, bx + fillW, by + h, 0x48FFFDF0);
                }
            } else {
                int color = 0xFF55FF55;
                if (ratio < 0.5f) {
                    color = 0xFFFFFF55;
                }
                if (ratio < 0.25f) {
                    color = 0xFFFF5555;
                }
                gui.fill(bx, by, bx + fillW, by + h, color);
                if (h >= 4) {
                    gui.fill(bx, by, bx + fillW, by + 1, 0x44FFFFFF);
                    gui.fill(bx, by + h - 1, bx + fillW, by + h, 0x44000000);
                }
            }
        }
        if (trailOn && max > 0) {
            float healAlpha = TARGET_MOTION.healAlpha(nowMs);
            if (healAlpha > 0.0F && TARGET_MOTION.healedFrom() < health) {
                int healX = bx + Math.round(w * Math.clamp(TARGET_MOTION.healedFrom() / max, 0.0F, 1.0F));
                HealthBarFx.drawHealPulse(gui, bx, by, h, healX, bx + fillW, healAlpha, false);
            }
        }
        if (compactTarget) return;
        String physical = "物防: " + Math.round(targetPhysicalDefense);
        String magic = "法防: " + Math.round(targetMagicDefense);
        int gap = 14;
        int defenseWidth = font.width(physical) + gap + font.width(magic);
        int defenseX = cx - defenseWidth / 2;
        gui.text(font, physical, defenseX, by + h + 4, 0xFFE6BF7A);
        gui.text(font, magic, defenseX + font.width(physical) + gap, by + h + 4, 0xFF78C9FF);
    }

    /** 准星命中态提示：目标处于普攻有效射程与容错锥内时，在准星四角显示细微就绪/冷却提示。 */
    private static void renderIndependentTime(GuiGraphicsExtractor gui) {
        if (!"keheng".equals(ClientDataHolder.characterId())) return;
        int ticks = ClientDataHolder.buffTicks("g1_keheng_field");
        if (ticks <= 0) return;
        var window = Minecraft.getInstance().getWindow();
        for (int i = 0; i < 40; i++) {
            double angle = i * Math.PI / 20;
            int x = window.getGuiScaledWidth() / 2 + (int) Math.round(18 * Math.sin(angle));
            int y = window.getGuiScaledHeight() / 2 - (int) Math.round(18 * Math.cos(angle));
            int color = i >= ticks ? 0x66435D63 : ticks <= 10 ? 0xFFEAC577 : 0xDF72CFC4;
            gui.fill(x - 1, y - 1, x + 1, y + 1, color);
        }
    }

    private void renderBasicCrosshairCue(GuiGraphicsExtractor gui) {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || mc.gui.screen() != null
                || !mc.options.getCameraType().isFirstPerson()
                || mc.getCameraEntity() != player
                || !ClientDataHolder.canFight()
                || ClientDataHolder.placementType() != 0
                || !player.isAlive() || player.isSpectator()
                || !com.myriad.player.PlayerDataProvider.isInitialWeapon(player.getMainHandItem())) {
            return;
        }
        CharacterType role = CharacterType.byId(ClientDataHolder.characterId());
        if (role == null) return;
        boolean inTarget = role == CharacterType.JIE
                ? hasJieBasicTarget(mc)
                : com.myriad.combat.VanillaMeleeAttack.usesVanilla(role)
                        ? com.myriad.client.input.MeleeAssistInput.hasAttackTarget(mc)
                        : hasRangedBasicTarget(mc, role);
        if (!inTarget) return;

        boolean ready = role == CharacterType.LUOXIA
                || com.myriad.client.input.BasicAttackReadiness.canAttack(player);
        int color = ready ? 0xEEFF5555 : 0x99FFD088;
        int cx = mc.getWindow().getGuiScaledWidth() / 2;
        int cy = mc.getWindow().getGuiScaledHeight() / 2;
        // 4 compact 2px corner ticks around the reticle without covering the center pixel.
        gui.fill(cx - 7, cy - 6, cx - 5, cy - 5, color);
        gui.fill(cx - 6, cy - 7, cx - 5, cy - 5, color);
        gui.fill(cx + 5, cy - 6, cx + 7, cy - 5, color);
        gui.fill(cx + 5, cy - 7, cx + 6, cy - 5, color);
        gui.fill(cx - 7, cy + 5, cx - 5, cy + 6, color);
        gui.fill(cx - 6, cy + 5, cx - 5, cy + 7, color);
        gui.fill(cx + 5, cy + 5, cx + 7, cy + 6, color);
        gui.fill(cx + 5, cy + 5, cx + 6, cy + 7, color);
    }

    private boolean hasJieBasicTarget(Minecraft mc) {
        var player = mc.player;
        if (player == null || mc.level == null) return false;
        boolean barrier = ClientDataHolder.buffTicks("jie_barrier_wave") > 0;
        boolean empowered = ClientDataHolder.buffTicks("jie_crescent") > 0;
        boolean third = ClientDataHolder.buffTicks("jie_third") > 0;
        var look = player.getLookAngle();
        var flat = new net.minecraft.world.phys.Vec3(look.x, 0, look.z);
        if (flat.lengthSqr() < 1e-6) {
            flat = net.minecraft.world.phys.Vec3.directionFromRotation(0, player.getYRot());
        } else {
            flat = flat.normalize();
        }
        var origin = player.position();
        if (barrier) {
            var guide = com.myriad.client.particle.AbilityMeshParticle.jieGuide(mc.level.getGameTime());
            if (guide == null || guide.variant() != 5) return false;
            var start = guide.from();
            var end = guide.to();
            double range = start.distanceTo(end);
            double halfWidth = guide.radius();
            var dir3 = end.subtract(start).normalize();
            var right3 = dir3.cross(new net.minecraft.world.phys.Vec3(0, 1, 0));
            right3 = right3.lengthSqr() > 1e-4 ? right3.normalize() : new net.minecraft.world.phys.Vec3(flat.z, 0, -flat.x);
            var up3 = right3.cross(dir3).normalize();
            var search = new net.minecraft.world.phys.AABB(start, end).inflate(halfWidth + 1.5);
            for (var e : mc.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, search,
                    t -> t != player && t.isAlive() && !t.isSpectator() && isJieBasicCandidate(player, t)
                            && player.hasLineOfSight(t))) {
                var box = e.getBoundingBox();
                var targetCenter = e.position().add(0, e.getBbHeight() * 0.5, 0);
                var delta = targetCenter.subtract(start);
                double proj = delta.dot(dir3);
                double pad = Math.max(box.getXsize(), box.getZsize()) * 0.5;
                if (proj < -.7 || proj > range + .7) continue;
                double lateral = Math.abs(delta.dot(right3));
                double vertical = Math.abs(delta.dot(up3));
                if (lateral <= halfWidth + pad && vertical <= 1.25 + e.getBbHeight() * .5
                        && mc.level.clip(new net.minecraft.world.level.ClipContext(start, targetCenter,
                        net.minecraft.world.level.ClipContext.Block.COLLIDER,
                        net.minecraft.world.level.ClipContext.Fluid.NONE, player)).getType()
                        == net.minecraft.world.phys.HitResult.Type.MISS) return true;
            }
            return false;
        }
        double reach = empowered ? 4.5 : 3.5;
        double angle = empowered ? 150.0 : third ? 130.0 : 100.0;
        double limit = Math.cos(Math.toRadians(angle / 2.0));
        var search = player.getBoundingBox().inflate(reach, 1.0, reach);
        for (var e : mc.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, search,
                t -> t != player && t.isAlive() && !t.isSpectator() && isJieBasicCandidate(player, t)
                        && player.hasLineOfSight(t))) {
            var delta = e.position().subtract(origin).multiply(1, 0, 1);
            if (delta.lengthSqr() <= reach * reach
                    && (delta.lengthSqr() <= 0.001 || delta.normalize().dot(flat) >= limit)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isJieBasicCandidate(
            net.minecraft.client.player.LocalPlayer player,
            net.minecraft.world.entity.LivingEntity target) {
        if (target instanceof com.myriad.game.lane.DefenseTowerEntity) {
            var name = target.getCustomName();
            var team = ClientDataHolder.faction();
            return team != null && name != null
                    && name.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                    && text.getArgs().length > 0
                    && text.getArgs()[0] instanceof net.minecraft.network.chat.Component faction
                    && !faction.equals(team.displayName());
        }
        return com.myriad.client.input.MeleeAssistInput.visibleOpponent(player, target);
    }

    private boolean hasRangedBasicTarget(Minecraft mc, CharacterType role) {
        var player = mc.player;
        if (player == null || mc.level == null) return false;
        double range = switch (role) {
            case KEHENG -> com.myriad.character.skills.keheng.KehengBasic.RANGE;
            case YIKE -> com.myriad.character.skills.yike.YikeBasicAttack.RANGE;
            case LUOXIA -> com.myriad.character.skills.luoxia.LuoxiaBow.NORMAL_RANGE;
            case XUANCHEN, HANZE, QINGLUO, YUNSHENG -> com.myriad.combat.MagicBullet.MAX_RANGE;
            default -> 0;
        };
        if (range <= 0) return false;
        var eye = player.getEyePosition();
        var look = player.getLookAngle().normalize();
        if (look.lengthSqr() < 1e-6) return false;
        var desired = eye.add(look.scale(range));
        var block = mc.level.clip(new net.minecraft.world.level.ClipContext(
                eye, desired, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        var end = block.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? desired : block.getLocation();
        double maxDistSqr = eye.distanceToSqr(end);
        if (maxDistSqr < 0.25) return false;
        double minCos = Math.cos(Math.toRadians(5.0));
        double directPad = role == CharacterType.YIKE ? 0.38 : role == CharacterType.LUOXIA ? 0.35 : 0.90;
        var search = new net.minecraft.world.phys.AABB(eye, end).inflate(2.5);
        for (var candidate : mc.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, search,
                e -> e != player && e.isAlive() && !e.isSpectator()
                        && (com.myriad.client.input.MeleeAssistInput.visibleOpponent(player, e)
                                || e instanceof com.myriad.game.lane.DefenseTowerEntity))) {
            var box = candidate.getBoundingBox();
            var expanded = box.inflate(directPad);
            var aimPoint = new net.minecraft.world.phys.Vec3(
                    box.getCenter().x, box.minY + box.getYsize() * 0.58, box.getCenter().z);
            var delta = aimPoint.subtract(eye);
            double distSqr = delta.lengthSqr();
            if (distSqr > maxDistSqr) continue;
            boolean direct = expanded.contains(eye) || expanded.clip(eye, end).isPresent();
            boolean inCone = distSqr >= 0.16 && look.dot(delta.normalize()) >= minCos;
            if (!direct && !inCone) continue;
            var los = mc.level.clip(new net.minecraft.world.level.ClipContext(
                    eye, aimPoint, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, player));
            if (los.getType() == net.minecraft.world.phys.HitResult.Type.MISS) return true;
        }
        return false;
    }

    /** 屏幕中央：墨尘布阵提示（左键释放 / 右键取消） */
    private void renderPlacementHint(GuiGraphicsExtractor gui, Font font) {
        if (ClientDataHolder.placementType() == 0) {
            return;
        }
        int sw = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int sh = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        String text = Component.translatable("hud.myriad.placement_hint").getString();
        gui.text(font, Component.literal(text).withStyle(net.minecraft.ChatFormatting.BOLD)
                        .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF66FFEE)),
                sw / 2 - font.width(text) / 2, sh / 2 + 26, 0xFF66FFEE);
    }

    /** Subtle Sulan crosshair status cue for Q recast window and R-A planned route; clears immediately when inactive. */
    private void renderSulanCrosshairCue(GuiGraphicsExtractor gui, Font font) {
        var cue = com.myriad.client.render.SulanWorldPreview.currentCue();
        if (cue == null || (!cue.qWindowOpen() && cue.ultLegCount() <= 0)) return;
        Component label;
        int color;
        if (cue.qWindowOpen()) {
            var data = ClientDataHolder.get();
            if (data != null && !data.noMana() && data.mana() < com.myriad.character.skills.sulan.GaleThrustSkill.RECAST_MANA) {
                label = Component.translatable("hud.myriad.sulan_q_no_mana");
                color = 0xFF7FB8FF;
            } else if (cue.qTargetReachable()) {
                int stage = Math.clamp(cue.qStage() <= 0 ? 2 : cue.qStage(), 1, 3);
                label = Component.translatable("hud.myriad.sulan_q_ready", stage);
                color = 0xFFE5CB8A;
            } else if (cue.qWallBlocked()) {
                label = Component.translatable("hud.myriad.sulan_q_blocked");
                color = 0xFFF0B36B;
            } else {
                label = Component.translatable("hud.myriad.sulan_q_no_eye");
                color = 0xFFB9C8CC;
            }
        } else {
            label = Component.translatable("hud.myriad.sulan_ult_route", cue.ultLegCount());
            color = 0xCC8BDAC5;
        }
        int sw = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int sh = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        int width = font.width(label);
        int x = sw / 2 - width / 2;
        int y = sh / 2 + 16;
        gui.fill(x - 4, y - 2, x + width + 4, y + font.lineHeight + 1, 0x88101A1F);
        gui.text(font, label, x, y, color);
    }

    /** Subtle Qingluo Q crosshair target cue (1 = bloom bud, 2 = direct ally heal, 0 = hidden). */
    private void renderQingluoCrosshairCue(GuiGraphicsExtractor gui, Font font) {
        if (!"qingluo".equals(ClientDataHolder.characterId())) return;
        int aim = ClientDataHolder.syncedCounter("g2_qingluo_q_aim");
        Component label;
        int color;
        if (aim == 1) {
            label = Component.translatable("hud.myriad.qingluo_q_bud");
            color = 0xFF9DF2A8;
        } else if (aim == 2) {
            label = Component.translatable("hud.myriad.qingluo_q_ally");
            color = 0xFF7FE8DF;
        } else {
            return;
        }
        int sw = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int sh = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        int width = font.width(label);
        int x = sw / 2 - width / 2;
        int y = sh / 2 + 16;
        gui.fill(x - 4, y - 2, x + width + 4, y + font.lineHeight + 1, 0x88101A1F);
        gui.text(font, label, x, y, color);
    }

    /** 屏幕右上角：技能附加效果以对应技能图标 + 剩余时间显示；非技能增益保留文字显示。 */
    private void renderBuffs(GuiGraphicsExtractor gui, Font font, boolean stripDrawn) {
        java.util.Map<String, Integer> buffs = ClientDataHolder.buffs();
        int sw = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int sh = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        int x = sw - 6;
        int y = HudGeometry.buffsY(sw,sh);
        int state = com.myriad.client.render.FogOfWarClient.view().brushState();
        String key = switch (state) {
            case 1 -> "hud.myriad.brush.concealed";
            case 2 -> "hud.myriad.brush.revealed";
            case 3 -> "hud.myriad.brush.stealth";
            default -> null;
        };
        if (key != null && ClientDataHolder.canFight() && !Minecraft.getInstance().player.isSpectator()) {
            var label = Component.translatable(key);
            int color = state == 2 ? 0xFFFFB978 : state == 3 ? 0xFFC2BAFF : 0xFFA8EFC0;
            int left = x - font.width(label) - 6;
            gui.fill(left - 4, y, x, y + 14, 0xC0122026);
            gui.fill(left - 4, y, left - 2, y + 14, color);
            gui.text(font, label, left + 2, y + 3, color);
            y += 17;
        }
        if (buffs.isEmpty()) return;
        CharacterType type = CharacterType.byId(ClientDataHolder.get().characterId());
        for (java.util.Map.Entry<String, Integer> entry : buffs.entrySet()) {
            // The tactical map defers its warnings until after this pass. Never reuse last frame's badge list.
            if (stripDrawn && ControlStatusOverlay.replacesBuff(entry.getKey())) continue;
            // Thunder Guard stamps both the damage-reduction lease and the named ability for the same lifetime.
            if ("g1_guard15".equals(entry.getKey()) && ClientDataHolder.buffTicks("g1_tianxing_ma") > 0) continue;
            if ("chixiao_passive".equals(entry.getKey()) || "sulan_passive_ready".equals(entry.getKey())
                    || "g1_sulan_wind_eyes".equals(entry.getKey()) || "g1_sulan_pa_progress".equals(entry.getKey())
                    || "g1_sulan_pa_icd".equals(entry.getKey()) || "g1_sulan_pb_ready".equals(entry.getKey())
                    || "g1_sulan_mb_boost".equals(entry.getKey()) || "g1_sulan_n1_recast".equals(entry.getKey())
                    || "g2_lingyuan_ua_cap".equals(entry.getKey())
                    || "g1_fenjue_heat".equals(entry.getKey()) || "g1_fenjue_heat_state".equals(entry.getKey())
                    || com.myriad.character.skills.fenjue.FurnaceHeat.WINDOW_TIMER.equals(entry.getKey())
                    || com.myriad.character.skills.fenjue.EmberBurnSkill.HEAL_TIMER.equals(entry.getKey())
                    || "g1_tianxing_wedges".equals(entry.getKey()) || "g1_tianxing_pa_stacks".equals(entry.getKey())
                    || "g2_chixiao_valor".equals(entry.getKey()) || "g2_chixiao_valor_state".equals(entry.getKey())
                    || "g2_chixiao_ub_cleaves".equals(entry.getKey())
                    || "g2_chixiao_ub_form".equals(entry.getKey()) || "g2_chixiao_pb_cd".equals(entry.getKey())
                    || "g2_chixiao_last_vent".equals(entry.getKey()) || "g2_chixiao_last_retained".equals(entry.getKey())
                    || "g2_chixiao_pa_burst".equals(entry.getKey()) || "g2_chixiao_pb_shield".equals(entry.getKey())
                    || "g2_chixiao_ma_shield".equals(entry.getKey()) || "g2_chixiao_ub_shield".equals(entry.getKey())
                    || "g2_hanze_wall".equals(entry.getKey()) || "g2_hanze_bastion".equals(entry.getKey())
                    || "g2_hanze_pb_cd".equals(entry.getKey())
                    || "g2_qingluo_buds".equals(entry.getKey()) || "g2_qingluo_buds_ripe".equals(entry.getKey())
                    || "g2_qingluo_buds_cap".equals(entry.getKey()) || "g2_qingluo_pb_stacks".equals(entry.getKey())
                    || "g2_qingluo_q_aim".equals(entry.getKey()) || "g2_qingluo_ub_progress".equals(entry.getKey())
                    || "g2_qingluo_ub_ward".equals(entry.getKey()) || "g2_qingluo_ub_overdraft".equals(entry.getKey())
                    || entry.getKey().startsWith("skill_charge_") || entry.getKey().startsWith("g1_attribute_")
                    || entry.getKey().startsWith("g1_keheng_")
                    || entry.getKey().startsWith("g1_root/")
                    || (entry.getKey().startsWith("g1_rivet_") && !"g1_rivet_rhythm".equals(entry.getKey()))
                    || entry.getKey().equals("g1_cendu_shield") || entry.getKey().equals("g1_cendu_shock")
                    || entry.getKey().equals("g1_cendu_foot") || entry.getKey().equals("g1_cendu_pursuit") || entry.getKey().equals("g1_cendu_flurry")
                    || entry.getKey().equals("g1_cendu_queue") || entry.getKey().equals("g1_cendu_evade")
                    || entry.getKey().equals("g1_cendu_guard") || entry.getKey().equals("g1_cendu_crest") || entry.getKey().equals("g1_cendu_crest_time")
                    || entry.getKey().equals("g1_cendu_tip_window") || entry.getKey().equals("g1_cendu_pb_cd")
                    || entry.getKey().startsWith("yz_")
                    || entry.getKey().startsWith("g1_shuo_") || entry.getKey().startsWith("g1_luoxia_") || entry.getKey().startsWith("g1_yike_")
                    || entry.getKey().startsWith("rune_") || entry.getKey().equals("g1_channel")
                    || entry.getKey().startsWith("jie_mark_") || entry.getKey().startsWith("jie_chain_")
                    || entry.getKey().equals("hero_respawn") || entry.getKey().equals("recall") || entry.getKey().endsWith("_recast")
                    || entry.getKey().equals(com.myriad.character.skills.yunsheng.CovenantLink.BUFF_TEMP)
                    || entry.getKey().equals("g2_yunsheng_covenant_state") || entry.getKey().equals("g2_yunsheng_beacon")
                    || entry.getKey().startsWith("g1_xuanchen_")
                    || entry.getKey().startsWith("g1_yingxiao_clone") || entry.getKey().startsWith("g1_yingxiao_mark")
                    || entry.getKey().startsWith("g2_")&&entry.getKey().endsWith("_ready")) continue;
            String displayId = BUFF_ICON_SKILLS.getOrDefault(entry.getKey(), entry.getKey());
            String buffLangKey = "buff.myriad." + entry.getKey();
            String labelKey = net.minecraft.locale.Language.getInstance().has(buffLangKey)
                    ? buffLangKey : "skill.myriad." + displayId;
            String text = Component.translatable(labelKey).getString()
                    + " " + String.format("%.1fs", entry.getValue() / 20.0);
            Skill skill = buffSkill(type, entry.getKey());
            if (SkillIcon.hasMonsterBuffIcon(entry.getKey())) {
                int iconSize = 18;
                int iconX = x - font.width(text) - iconSize - 4;
                SkillIcon.drawMonsterBuff(gui, iconX, y, iconSize, entry.getKey());
                gui.text(font, text, iconX + iconSize + 4, y + 5, 0xFFBFEFFF);
                y += 22;
            } else if (skill != null) {
                int iconSize = 18;
                int iconX = x - font.width(text) - iconSize - 4;
                SkillIcon.drawBuff(gui, font, iconX, y, iconSize, skill);
                gui.text(font, text, iconX + iconSize + 4, y + 5, 0xFFBFEFFF);
                y += 22;
            } else {
                gui.text(font, text, x - font.width(text), y + 5, 0xFF7FB8FF);
                y += 16;
            }
        }
    }

    private static final java.util.Map<String, String> BUFF_ICON_SKILLS = java.util.Map.of(
            "yufengqianli_buff", "yufengqianli",
            "fentianhuohai_ad", "fentianhuohai",
            "g1_rivet_rhythm", "rivet_breach_rhythm",
            "g1_cendu_shred", "cendu_break_tide",
            "g1_guard15", "g1_tianxing_ma",
            "g1_guard18", "g1_xuanchen_mb",
            "g1_guard_ink_sub", "g1_xuanchen_mb",
            "g1_guard25", "g1_xuanchen_ua");

    private Skill buffSkill(CharacterType type, String buffId) {
        var ability = com.myriad.character.FirstGroupSkills.byId(buffId);
        if (ability != null) return ability;
        String skillId = BUFF_ICON_SKILLS.getOrDefault(buffId, buffId);
        var mappedAbility = com.myriad.character.FirstGroupSkills.byId(skillId);
        if (mappedAbility != null) return mappedAbility;
        if (type != null) {
            for (Skill passive : type.passives()) if (passive != null && passive.getId().equals(skillId)) return passive;
            for (int slot = 0; slot < CharacterType.SKILL_SLOTS; slot++) {
                Skill skill = type.skill(slot);
                if (skill != null && skill.getId().equals(skillId)) return skill;
            }
        }
        // 外部角色施加的增益/减益（如云笙共鸣与沉默）仍复用来源技能图标。
        for (CharacterType candidate : CharacterType.values()) {
            for (Skill passive : candidate.passives()) if (passive != null && passive.getId().equals(skillId)) return passive;
            for (int slot = 0; slot < CharacterType.SKILL_SLOTS; slot++) {
                Skill skill = candidate.skill(slot);
                if (skill != null && skill.getId().equals(skillId)) return skill;
            }
        }
        return null;
    }
}
