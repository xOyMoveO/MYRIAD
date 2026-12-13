package com.myriad.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.character.CharacterType;
import com.myriad.character.Skill;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.choice.FirstGroupScreen;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.choice.SkillChoiceTheme;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.network.NetworkSetup;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.Packets;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 个人信息界面（C 键打开）：
 * 玄石青铜鎏金浮窗展示头像 / 角色 / 生命法力经验条 / 6 格雕饰装备槽 / 18 项双列属性 / 技能卡片 / 对局阵营。
 * 已选定新制角色时自动切换至 {@link FirstGroupScreen}；未选角或兼容模式使用本面板。
 */
public class InfoScreen extends Screen {
    private static final int CONTENT_WIDTH = 408;
    private static final int LINE_HEIGHT = 12;
    private static final int WARN_COLOR = 0xFFFF6E6E;
    private static final int GOLD_COLOR = SkillChoiceTheme.GOLD_COIN;
    private static final int MANA_COLOR = 0xFF6AB8FF;

    private long openedAtMs;
    private int lastMouseX;
    private int lastMouseY;
    private float lastScale = 1.0f;
    private int lastViewX;
    private int lastViewY;
    private int lastViewH = 180;
    private int scrollY;
    private int contentBottom;
    private Box closeRect = new Box(0, 0, 0, 0);

    /** 装备槽点击区域（内容坐标 x, y, w, h, slot），右键出售用 */
    private final List<int[]> equipRects = new ArrayList<>();
    /** 技能卡片点击区域（内容坐标 x, y, w, h, slot），左键升级用 */
    private final List<int[]> skillRects = new ArrayList<>();

    public InfoScreen() {
        super(Component.translatable("screen.myriad.info.title"));
        com.myriad.Myriad.LOGGER.info("[info-screen] opened (player={})",
                Minecraft.getInstance().player != null);
        Packets.sendToServer(new NetworkSetup.RequestSyncPayload());
    }

    @Override
    protected void init() {
        openedAtMs = MenuMotion.nowMs();
        if (com.myriad.character.FirstGroupSkills.active(ClientDataHolder.characterId())) {
            Minecraft.getInstance().setScreenAndShow(new FirstGroupScreen(false));
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_C) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    private int maxScroll() {
        int viewContentH = Math.max(1, Math.round(lastViewH / Math.max(0.25f, lastScale)));
        return Math.max(0, contentBottom - viewContentH);
    }

    private void scrollBy(int delta) {
        scrollY = Math.clamp(scrollY - delta * 18, 0, maxScroll());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(gui, mouseX, mouseY, partialTick);
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        PlayerDataPayload data = ClientDataHolder.get();

        int panelW = Math.min(448, Math.max(248, this.width - 32));
        int panelH = Math.min(288, Math.max(176, this.height - 26));
        int panelX = (this.width - panelW) / 2;
        int panelY = (this.height - panelH) / 2;

        LobbyTheme.beginFloating(gui, openedAtMs, this.width, this.height);
        LobbyTheme.panel(gui, false, panelX, panelY, panelW, panelH);

        // ---- 顶部雕饰栏 ----
        int closeSize = 15;
        closeRect = new Box(panelX + panelW - 10 - closeSize, panelY + 7, closeSize, closeSize);
        int headerRight = closeRect.x() - 6;
        gui.fill(panelX + 10, panelY + 9, panelX + 12, panelY + 18, LobbyTheme.GOLD);
        gui.fill(panelX + 10, panelY + 16, panelX + 12, panelY + 18, LobbyTheme.JADE);
        gui.fill(panelX + 13, panelY + 12, panelX + 14, panelY + 14, 0xCCFFF2C0);
        gui.text(font, Component.translatable("screen.myriad.info.title").withStyle(ChatFormatting.BOLD),
                panelX + 17, panelY + 10, SkillChoiceTheme.GOLD_BRIGHT);

        if (hasMatch()) {
            String faction = ClientDataHolder.factionName();
            if (!faction.isEmpty()) {
                LobbyTheme.pill(gui, font, headerRight, panelY + 8, Component.literal(faction), LobbyTheme.JADE);
            }
        }
        boolean closeHover = closeRect.contains(mouseX, mouseY);
        SkillChoiceTheme.panelButton(gui, font, closeRect, "×", true, closeHover, false);
        LobbyTheme.divider(gui, panelX + 10, panelY + 24, panelW - 20);

        // ---- 滚动内容视口 ----
        int viewX = panelX + 12;
        int viewY = panelY + 29;
        int footerH = data == null ? 30 : 20;
        int viewW = Math.max(80, panelW - 28);
        int viewH = Math.max(40, panelH - 33 - footerH);
        float s = Math.min(1.0f, viewW / (float) CONTENT_WIDTH);

        this.lastScale = s;
        this.lastMouseX = mouseX;
        this.lastMouseY = mouseY;
        this.lastViewX = viewX;
        this.lastViewY = viewY;
        this.lastViewH = viewH;

        int viewContentH = Math.max(1, Math.round(viewH / s));
        int maxScr = Math.max(0, contentBottom - viewContentH);
        if (scrollY > maxScr) {
            scrollY = maxScr;
        }

        boolean inView = mouseX >= viewX && mouseX < viewX + viewW && mouseY >= viewY && mouseY < viewY + viewH;
        int mouseCX = inView ? Math.round((mouseX - viewX) / s) : -10000;
        int mouseCY = inView ? Math.round((mouseY - viewY) / s) + scrollY : -10000;

        gui.enableScissor(viewX, viewY, viewX + viewW, viewY + viewH);
        gui.pose().pushMatrix();
        gui.pose().translate(viewX, viewY);
        gui.pose().scale(s);
        gui.pose().translate(0, -scrollY);

        int y = 2;
        y = drawProfileCard(gui, font, player, data, y);
        y += 8;
        y = drawEquipment(gui, font, y, mouseCX, mouseCY, mouseX, mouseY);
        y += 8;
        y = drawAttributes(gui, font, player, y, mouseCX, mouseCY);
        y += 8;

        String characterName = characterName();
        if (!characterName.isEmpty()) {
            y = drawSkillSection(gui, font, data, y, mouseCX, mouseCY, mouseX, mouseY);
            y += 6;
        }

        if (hasMatch()) {
            y = drawMatchCard(gui, font, y);
            y += 4;
        }

        contentBottom = y + 4;
        gui.pose().popMatrix();
        gui.disableScissor();

        // ---- 右侧雕饰滚动条 ----
        int postMaxScr = maxScroll();
        if (postMaxScr > 0) {
            LobbyTheme.scrollbar(gui, panelX + panelW - 11, viewY, viewH, scrollY, postMaxScr, viewContentH);
        }

        // ---- 底部固定提示栏 ----
        int footerY = panelY + panelH - footerH;
        gui.fill(panelX + 12, footerY, panelX + panelW - 12, footerY + 1, 0x55C4A068);
        if (data == null) {
            String warn = font.plainSubstrByWidth("未收到服务器同步数据：请确认在装有本模组的服务器/单人世界中游玩", panelW - 24);
            gui.text(font, warn, panelX + 12, footerY + 4, WARN_COLOR);
            gui.text(font, Component.translatable("screen.myriad.info.hint"),
                    panelX + 12, footerY + 16, LobbyTheme.MUTED);
        } else {
            Component hint = Component.translatable("screen.myriad.info.hint");
            int hx = panelX + (panelW - font.width(hint)) / 2;
            gui.text(font, hint, Math.max(panelX + 12, hx), footerY + 6, LobbyTheme.MUTED);
        }

        LobbyTheme.endFloating(gui);
    }

    private int drawProfileCard(GuiGraphicsExtractor gui, Font font, LocalPlayer player, PlayerDataPayload data, int y) {
        int cardH = 60;
        LobbyTheme.subpanel(gui, 0, y, CONTENT_WIDTH, cardH, false);

        // 左侧鎏金玉框头像徽章
        Box portraitBox = new Box(8, y + 8, 44, 44);
        SkillChoiceTheme.iconFrame(gui, portraitBox, true, false);
        CharacterType type = CharacterType.byId(ClientDataHolder.characterId());
        if (!CharacterPortrait.draw(gui, type, portraitBox.x() + 2, portraitBox.y() + 2, 40, 1f)) {
            PlayerFaceExtractor.extractRenderState(gui, player.getSkin(),
                    portraitBox.x() + 2, portraitBox.y() + 2, 40);
        }

        // 右上：角色名 + 等级 / 金币 / 技能点徽章
        int tx = 60;
        String charName = characterName();
        String roleText = charName.isEmpty() ? player.getName().getString() : charName;
        gui.text(font, Component.literal(roleText).withStyle(ChatFormatting.BOLD),
                tx, y + 8, charName.isEmpty() ? LobbyTheme.TEXT : SkillChoiceTheme.GOLD_BRIGHT);
        int pillX = tx + font.width(roleText) + 8;
        if (data == null) {
            SkillChoiceTheme.pill(gui, font, pillX, y + 7, "未同步", LobbyTheme.MUTED, false);
        } else {
            pillX += SkillChoiceTheme.pill(gui, font, pillX, y + 7, "Lv." + data.level(), LobbyTheme.JADE, false) + 4;
            pillX += SkillChoiceTheme.pill(gui, font, pillX, y + 7, data.gold() + " 金币", GOLD_COLOR, false) + 4;
            boolean hasSp = data.skillPoints() > 0;
            if (pillX + 52 <= CONTENT_WIDTH - 6) {
                SkillChoiceTheme.pill(gui, font, pillX, y + 7, "技能点 " + data.skillPoints(),
                        hasSp ? SkillChoiceTheme.GOLD_BRIGHT : LobbyTheme.MUTED, hasSp);
            }
        }

        // 右下：生命 / 法力 / 经验三条斜角微进度条
        double hp = data != null ? data.health() : player.getHealth();
        double maxHp = data != null && data.maxHealth() > 0 ? data.maxHealth() : Math.max(1.0, attrValue(player, Attributes.MAX_HEALTH));
        double mp = data != null ? data.mana() : 0.0;
        double maxMp = Math.max(1.0, attrValue(player, ModAttributes.MAX_MANA));
        int xp = data != null ? data.xp() : 0;
        int xpNext = data != null ? Math.max(1, data.xpToNext()) : 1;

        int barLeft = tx;
        int halfW = (CONTENT_WIDTH - barLeft - 14) / 2;
        drawLabeledBar(gui, font, barLeft, y + 23, halfW, "生命",
                Math.round(hp) + "/" + Math.round(maxHp),
                (float) (hp / Math.max(1.0, maxHp)), SkillChoiceTheme.HP_FILL, SkillChoiceTheme.HP_HI);
        drawLabeledBar(gui, font, barLeft + halfW + 8, y + 23, halfW, "法力",
                data == null ? "-" : Math.round(mp) + "/" + Math.round(maxMp),
                data == null ? 0f : (float) (mp / maxMp), SkillChoiceTheme.MANA_FILL, SkillChoiceTheme.MANA_HI);
        drawLabeledBar(gui, font, barLeft, y + 41, CONTENT_WIDTH - barLeft - 6, "经验",
                data == null ? "-/-" : xp + "/" + data.xpToNext(),
                data == null ? 0f : xp / (float) xpNext, 0xFF3E9C8B, 0xFF9AF0D6);

        return y + cardH;
    }

    private void drawLabeledBar(GuiGraphicsExtractor gui, Font font, int x, int y, int w,
            String label, String value, float ratio, int fill, int hi) {
        gui.text(font, label, x, y, LobbyTheme.MUTED);
        int vw = font.width(value);
        gui.text(font, value, x + w - vw, y, LobbyTheme.TEXT);
        SkillChoiceTheme.progressBar(gui, x, y + 10, w, 5, ratio, fill, hi);
    }

    private int drawSectionTitle(GuiGraphicsExtractor gui, Font font, String title, String suffix, int y) {
        int tw = font.width(title);
        int sw = suffix.isEmpty() ? 0 : font.width(suffix) + 6;
        int totalW = tw + sw + 14;
        int mid = CONTENT_WIDTH / 2;
        int leftEnd = Math.max(4, mid - totalW / 2 - 6);
        int rightStart = Math.min(CONTENT_WIDTH - 4, mid + totalW / 2 + 6);
        if (leftEnd > 8) {
            gui.fill(4, y + 4, leftEnd, y + 5, 0x6EC4A068);
            gui.fill(4, y + 5, leftEnd, y + 6, 0x70060C10);
        }
        if (rightStart < CONTENT_WIDTH - 8) {
            gui.fill(rightStart, y + 4, CONTENT_WIDTH - 4, y + 5, 0x6EC4A068);
            gui.fill(rightStart, y + 5, CONTENT_WIDTH - 4, y + 6, 0x70060C10);
        }
        int sx = mid - totalW / 2;
        SkillChoiceTheme.diamond(gui, sx + 2, y + 4, LobbyTheme.GOLD);
        gui.text(font, Component.literal(title).withStyle(ChatFormatting.BOLD), sx + 8, y, SkillChoiceTheme.GOLD_BRIGHT);
        if (!suffix.isEmpty()) {
            gui.text(font, suffix, sx + 8 + tw + 6, y, LobbyTheme.MUTED);
        }
        SkillChoiceTheme.diamond(gui, sx + totalW - 2, y + 4, LobbyTheme.GOLD);
        return y + 13;
    }

    /** 独立装备栏（6 槽）：玄石青铜雕饰槽位 + 空槽菱纹 + 悬停高光与属性浮卡 + 右键出售 */
    private int drawEquipment(GuiGraphicsExtractor gui, Font font, int y,
            int mouseCX, int mouseCY, int mouseX, int mouseY) {
        y = drawSectionTitle(gui, font, "装备栏", "右键出售", y);
        List<String> slots = ClientDataHolder.equipment();
        if (slots.isEmpty()) {
            LobbyTheme.subpanel(gui, 0, y, CONTENT_WIDTH, 22, false);
            String msg = "（等待服务器同步装备数据）";
            gui.text(font, msg, (CONTENT_WIDTH - font.width(msg)) / 2, y + 7, LobbyTheme.MUTED);
            return y + 24;
        }
        int slotSize = 36;
        int gap = 12;
        int panelH = slotSize + 22;
        LobbyTheme.subpanel(gui, 0, y, CONTENT_WIDTH, panelH, false);
        equipRects.clear();
        int totalW = slots.size() * slotSize + (slots.size() - 1) * gap;
        int startX = (CONTENT_WIDTH - totalW) / 2;
        int sy = y + 6;
        for (int i = 0; i < slots.size(); i++) {
            String equipId = slots.get(i);
            int sx = startX + i * (slotSize + gap);
            boolean empty = equipId.isEmpty();
            boolean hover = mouseCX >= sx && mouseCX <= sx + slotSize && mouseCY >= sy && mouseCY <= sy + slotSize + 13;
            Box slotBox = new Box(sx, sy, slotSize, slotSize);
            SkillChoiceTheme.iconFrame(gui, slotBox, !empty || hover, empty && !hover);
            if (hover && !empty) {
                gui.fill(sx + 2, sy + 2, sx + slotSize - 2, sy + slotSize - 2, 0x22FFF2BC);
            }
            if (empty) {
                SkillChoiceTheme.diamond(gui, sx + slotSize / 2, sy + slotSize / 2, 0x664A6A6E);
            } else {
                drawEquipIcon(gui, font, sx + 2, sy + 2, slotSize - 4, equipId);
            }
            String name = empty ? "空" : Component.translatable("equipment.myriad." + equipId).getString();
            String fitted = font.width(name) > slotSize + 10
                    ? font.plainSubstrByWidth(name, slotSize + 4) + "…" : name;
            gui.text(font, fitted, sx + (slotSize - font.width(fitted)) / 2, sy + slotSize + 3,
                    empty ? LobbyTheme.MUTED : (hover ? SkillChoiceTheme.GOLD_BRIGHT : LobbyTheme.TEXT));
            equipRects.add(new int[] { sx, sy, slotSize, slotSize + 14, i });

            if (!empty && hover) {
                var def = com.myriad.registry.EquipmentRegistry.get(equipId);
                if (def != null) {
                    List<Component> tooltip = new ArrayList<>();
                    tooltip.add(Component.translatable(def.nameKey()).withStyle(ChatFormatting.BOLD));
                    tooltip.add(Component.literal("售价: " + Math.round(def.totalPrice() * 0.7) + " 金币（右键出售）")
                            .withStyle(Style.EMPTY.withColor(GOLD_COLOR)));
                    def.stats().forEach((attr, stat) -> {
                        String attrName = Component.translatable(attr.value().getDescriptionId()).getString();
                        boolean pct = stat.operation()
                                == net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
                        tooltip.add(Component.literal(attrName + (pct
                                ? " +" + Math.round(stat.amount() * 100) + "%"
                                : " +" + Math.round(stat.amount()))));
                    });
                    gui.setComponentTooltipForNextFrame(font, tooltip, mouseX, mouseY);
                }
            }
        }
        return y + panelH;
    }

    private int drawAttributes(GuiGraphicsExtractor gui, Font font, LocalPlayer player, int y,
            int mouseCX, int mouseCY) {
        y = drawSectionTitle(gui, font, "战斗属性", "", y);
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[] { attrName(player, Attributes.MAX_HEALTH),
                fmt(attrValue(player, Attributes.MAX_HEALTH)), 0xFFFF8686, "max_health" });
        rows.add(new Object[] { attrName(player, ModAttributes.PHYSICAL_DEFENSE),
                fmt(attrValue(player, ModAttributes.PHYSICAL_DEFENSE)), 0xFFD0D8DC, "physical_defense" });
        rows.add(new Object[] { attrName(player, ModAttributes.PHYSICAL_ATTACK),
                fmt(attrValue(player, ModAttributes.PHYSICAL_ATTACK)), GOLD_COLOR, "physical_attack" });
        rows.add(new Object[] { attrName(player, ModAttributes.ATTACK_SPEED),
                fmt(attrValue(player, ModAttributes.ATTACK_SPEED)), 0xFFFFB566, "attack_speed" });
        rows.add(new Object[] { "移动速度",
                fmt(attrValue(player, Attributes.MOVEMENT_SPEED) / 0.1 * 100) + "%", 0xFF88E8A8, "movement_speed" });
        rows.add(new Object[] { attrName(player, ModAttributes.SPELL_POWER),
                fmt(attrValue(player, ModAttributes.SPELL_POWER)), 0xFF7FB8FF, "spell_power" });
        rows.add(new Object[] { attrName(player, ModAttributes.MAGIC_RESISTANCE),
                fmt(attrValue(player, ModAttributes.MAGIC_RESISTANCE)), 0xFFB09CFF, "magic_resistance" });
        rows.add(new Object[] { attrName(player, ModAttributes.CRIT_CHANCE),
                fmt(attrValue(player, ModAttributes.CRIT_CHANCE)) + "%", 0xFFFFB566, "crit_chance" });
        rows.add(new Object[] { attrName(player, ModAttributes.CRIT_DAMAGE),
                fmt(attrValue(player, ModAttributes.CRIT_DAMAGE)) + "%", 0xFFFFB566, "crit_damage" });
        rows.add(new Object[] { attrName(player, ModAttributes.PHYSICAL_LIFESTEAL),
                fmt(attrValue(player, ModAttributes.PHYSICAL_LIFESTEAL)) + "%", 0xFFFF7A7A, "physical_lifesteal" });
        rows.add(new Object[] { attrName(player, ModAttributes.SPELL_LIFESTEAL),
                fmt(attrValue(player, ModAttributes.SPELL_LIFESTEAL)) + "%", 0xFFFF7A7A, "spell_lifesteal" });
        rows.add(new Object[] { attrName(player, ModAttributes.TENACITY),
                fmt(attrValue(player, ModAttributes.TENACITY)) + "%", 0xFFB09CFF, "tenacity" });
        rows.add(new Object[] { "物理穿透",
                fmt(attrValue(player, ModAttributes.FLAT_ARMOR_PEN))
                        + " (" + fmt(attrValue(player, ModAttributes.PERCENT_ARMOR_PEN)) + "%)", GOLD_COLOR, "armor_pen" });
        rows.add(new Object[] { "法术穿透",
                fmt(attrValue(player, ModAttributes.FLAT_MAGIC_PEN))
                        + " (" + fmt(attrValue(player, ModAttributes.PERCENT_MAGIC_PEN)) + "%)", 0xFF7FB8FF, "magic_pen" });
        rows.add(new Object[] { attrName(player, ModAttributes.MAX_MANA),
                fmt(attrValue(player, ModAttributes.MAX_MANA)), MANA_COLOR, "max_mana" });
        rows.add(new Object[] { attrName(player, ModAttributes.MANA_REGEN),
                fmt(attrValue(player, ModAttributes.MANA_REGEN)) + "/s", MANA_COLOR, "mana_regen" });
        rows.add(new Object[] { attrName(player, ModAttributes.COOLDOWN_REDUCTION),
                fmt(attrValue(player, ModAttributes.COOLDOWN_REDUCTION)) + "%", 0xFF88E8A8, "cooldown_reduction" });
        rows.add(new Object[] { attrName(player, ModAttributes.HEALTH_REGEN),
                healthRegenText(attrValue(player, ModAttributes.HEALTH_REGEN)), 0xFFFF7A7A, "health_regen" });

        int rowStep = 17;
        int numRows = (rows.size() + 1) / 2;
        int panelH = numRows * rowStep + 10;
        LobbyTheme.subpanel(gui, 0, y, CONTENT_WIDTH, panelH, false);
        int colW = (CONTENT_WIDTH - 22) / 2;
        int col1X = 7;
        int col2X = col1X + colW + 8;
        // 中缝微光纵线
        gui.fill(col1X + colW + 3, y + 6, col1X + colW + 4, y + panelH - 6, 0x3EC4A068);

        for (int i = 0; i < rows.size(); i++) {
            Object[] row = rows.get(i);
            int rx = (i % 2 == 0) ? col1X : col2X;
            int ry = y + 5 + (i / 2) * rowStep;
            boolean hovered = mouseCX >= rx && mouseCX < rx + colW && mouseCY >= ry && mouseCY < ry + rowStep - 1;
            if (hovered) {
                MenuMotion.drawRowHoverGlow(gui, rx, ry, colW, rowStep - 1, (Integer) row[2]);
            } else if (((i / 2) & 1) == 1) {
                gui.fill(rx, ry, rx + colW, ry + rowStep - 1, 0x20071218);
            }
            AttributeIcons.draw(gui, rx + 2, ry, (String) row[3]);
            String label = (String) row[0];
            String value = (String) row[1];
            int valW = font.width(value);
            int maxLabelW = Math.max(20, colW - 24 - valW);
            String fittedLabel = font.plainSubstrByWidth(label, maxLabelW);
            gui.text(font, fittedLabel, rx + 21, ry + 4, hovered ? SkillChoiceTheme.GOLD_BRIGHT : LobbyTheme.TEXT);
            gui.text(font, value, rx + colW - 4 - valW, ry + 4, (Integer) row[2]);
        }
        return y + panelH;
    }

    private int drawSkillSection(GuiGraphicsExtractor gui, Font font, PlayerDataPayload data, int y,
            int mouseCX, int mouseCY, int mouseX, int mouseY) {
        String pts = data == null ? "技能点: -" : "技能点 " + data.skillPoints();
        y = drawSectionTitle(gui, font, "技能", pts, y);
        y = drawPassives(gui, font, y, mouseCX, mouseCY, mouseX, mouseY);
        y = drawSkills(gui, font, y, mouseCX, mouseCY, mouseX, mouseY);
        return y;
    }

    /** 被动技能条（玄玉横条，悬停查看介绍与实时数值） */
    private int drawPassives(GuiGraphicsExtractor gui, Font font, int y,
            int mouseCX, int mouseCY, int mouseX, int mouseY) {
        CharacterType type = CharacterType.byId(ClientDataHolder.characterId());
        if (type == null) {
            return y;
        }
        for (Skill passive : type.passives()) {
            String name = Component.translatable(passive.nameKey()).getString();
            String resource = Component.translatable("screen.myriad.info.skill_passive_resource").getString();
            String label = Component.translatable("screen.myriad.info.skill_passive", name, resource).getString();
            int barW = Math.min(CONTENT_WIDTH, font.width(label) + 34);
            int px = (CONTENT_WIDTH - barW) / 2;
            int barH = 18;
            boolean hover = mouseCX >= px && mouseCX <= px + barW && mouseCY >= y && mouseCY <= y + barH;
            LobbyTheme.subpanel(gui, px, y, barW, barH, hover);
            if (hover) {
                MenuMotion.drawRowHoverGlow(gui, px, y, barW, barH, LobbyTheme.JADE);
            }
            SkillIcon.draw(gui, font, px + 5, y + 3, 12, passive, false, true, "P");
            gui.text(font, Component.literal(label).withStyle(ChatFormatting.BOLD)
                    .withStyle(Style.EMPTY.withColor(hover ? SkillChoiceTheme.GOLD_BRIGHT : LobbyTheme.JADE)),
                    px + 22, y + 5, LobbyTheme.JADE);
            if (hover) {
                List<Component> tooltip = new ArrayList<>();
                tooltip.add(Component.translatable(passive.nameKey()).withStyle(ChatFormatting.BOLD));
                addSkillDescriptionAndDamage(tooltip, type, passive, 1);
                tooltip.add(Component.translatable("screen.myriad.info.skill_passive_resource")
                        .withStyle(Style.EMPTY.withColor(MANA_COLOR)));
                gui.setComponentTooltipForNextFrame(font, tooltip, mouseX, mouseY);
            }
            y += barH + 4;
        }
        return y;
    }

    /** 主动技能卡片（2:1 雕饰卡片，点击升级，悬停查看详情） */
    private int drawSkills(GuiGraphicsExtractor gui, Font font, int y,
            int mouseCX, int mouseCY, int mouseX, int mouseY) {
        CharacterType type = CharacterType.byId(ClientDataHolder.characterId());
        if (type == null) {
            return y;
        }
        PlayerDataPayload data = ClientDataHolder.get();
        skillRects.clear();
        String[] keyLabels = { "①", "②", "③", "④", "⑤" };
        int iconSize = 22;
        int cardH = 38;
        int gap = 8;
        List<Skill> skills = new ArrayList<>();
        int[] slots = new int[CharacterType.SKILL_SLOTS];
        for (int slot = 0; slot < CharacterType.SKILL_SLOTS; slot++) {
            Skill s = type.skill(slot);
            if (s != null) {
                slots[skills.size()] = slot;
                skills.add(s);
            }
        }
        if (skills.isEmpty()) {
            return y;
        }
        int cols = skills.size();
        int cardW = Math.min(130, (CONTENT_WIDTH - (cols - 1) * gap) / cols);
        int totalW = cols * cardW + (cols - 1) * gap;
        int startX = (CONTENT_WIDTH - totalW) / 2;
        int cardY = y + 2;
        boolean hasPoints = data != null && data.skillPoints() > 0;

        for (int i = 0; i < skills.size(); i++) {
            Skill skill = skills.get(i);
            int slot = slots[i];
            int lv = data == null ? 0 : data.skillLevels().getOrDefault(skill.getId(), 0);
            boolean ultimate = skill.isUltimate();
            String name = Component.translatable(skill.nameKey()).getString();
            String lvLabel = lv <= 0 ? "未学习" : "Lv." + lv + (hasPoints ? " [+1]" : "");
            String resourceLabel = skillResourceLabel(type, skill, lv);

            int cardX = startX + i * (cardW + gap);
            boolean hover = mouseCX >= cardX && mouseCX <= cardX + cardW && mouseCY >= cardY && mouseCY <= cardY + cardH;
            Box cardBox = new Box(cardX, cardY, cardW, cardH);
            SkillChoiceTheme.card(gui, cardBox, ultimate && lv > 0, lv > 0, false, hover);

            Box iconBox = new Box(cardX + 5, cardY + (cardH - iconSize) / 2, iconSize, iconSize);
            SkillChoiceTheme.iconFrame(gui, iconBox, ultimate || lv > 0, lv <= 0 && !hover);
            SkillIcon.draw(gui, font, iconBox.x() + 2, iconBox.y() + 2, iconSize - 4, skill, ultimate, true, keyLabels[slot]);

            int textX = iconBox.right() + 5;
            int textW = Math.max(12, cardBox.right() - 5 - textX);
            String fitName = font.plainSubstrByWidth(name, textW);
            String fitLv = font.plainSubstrByWidth(lvLabel, textW);
            String fitRes = font.plainSubstrByWidth(resourceLabel, textW);
            gui.text(font, Component.literal(fitName).withStyle(ChatFormatting.BOLD),
                    textX, cardY + 5, ultimate ? GOLD_COLOR : (hover ? SkillChoiceTheme.GOLD_BRIGHT : LobbyTheme.TEXT));
            gui.text(font, fitLv, textX, cardY + 15,
                    lv <= 0 ? LobbyTheme.MUTED : (ultimate ? GOLD_COLOR : LobbyTheme.JADE));
            gui.text(font, fitRes, textX, cardY + 25, MANA_COLOR);

            if (hasPoints) {
                float pulse = MenuMotion.breath(i * 0.8);
                int a = Math.round(0x88 + pulse * 0x77);
                SkillChoiceTheme.diamond(gui, cardBox.right() - 6, cardY + 6,
                        (a << 24) | (SkillChoiceTheme.GOLD_BRIGHT & 0x00FFFFFF));
            }

            skillRects.add(new int[] { cardX, cardY, cardW, cardH, slot });
            if (hover) {
                List<Component> tooltip = new ArrayList<>();
                tooltip.add(Component.translatable(skill.nameKey()).withStyle(ChatFormatting.BOLD));
                addSkillDescriptionAndDamage(tooltip, type, skill, lv);
                tooltip.add(skillResourceTooltip(type, skill, lv));
                if (lv <= 0) {
                    tooltip.add(Component.literal("未学习：加点后即可释放")
                            .withStyle(Style.EMPTY.withColor(0xFFE0E0E0)));
                }
                tooltip.add(Component.literal("点击该卡片升级，消耗技能点（大招需达到对应等级）")
                        .withStyle(Style.EMPTY.withColor(0xFF9EB3B6)));
                if (ultimate) {
                    int[] gates = com.myriad.game.GameRules.ULTIMATE_GATES;
                    int next = lv + 1;
                    int need = next < gates.length ? gates[next] : Integer.MAX_VALUE;
                    if (need < Integer.MAX_VALUE) {
                        tooltip.add(Component.literal("升到 Lv." + next + " 需角色等级达到 " + need)
                                .withStyle(Style.EMPTY.withColor(0xFFFFB74D)));
                    }
                }
                gui.setComponentTooltipForNextFrame(font, tooltip, mouseX, mouseY);
            }
        }
        return cardY + cardH;
    }

    private int drawMatchCard(GuiGraphicsExtractor gui, Font font, int y) {
        int h = 26;
        LobbyTheme.subpanel(gui, 0, y, CONTENT_WIDTH, h, false);
        String fac = "阵营: " + ClientDataHolder.factionName();
        gui.text(font, Component.literal(fac).withStyle(ChatFormatting.BOLD), 10, y + 9, LobbyTheme.JADE);
        Component goal = Component.translatable("hud.myriad.destroy_crystal");
        gui.text(font, goal, CONTENT_WIDTH - 10 - font.width(goal), y + 9, SkillChoiceTheme.GOLD);
        return y + h;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (maxScroll() > 0) {
            scrollBy((int) Math.signum(deltaY));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, deltaX, deltaY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.buttonInfo().button() == InputConstants.MOUSE_BUTTON_LEFT
                && closeRect.contains(event.x(), event.y())) {
            onClose();
            return true;
        }
        float s = Math.max(0.25f, lastScale);
        int mx = Math.round((float) (event.x() - lastViewX) / s);
        int my = Math.round((float) (event.y() - lastViewY) / s) + scrollY;
        if (event.buttonInfo().button() == InputConstants.MOUSE_BUTTON_RIGHT && !equipRects.isEmpty()) {
            for (int[] rect : equipRects) {
                if (mx >= rect[0] && mx <= rect[0] + rect[2] && my >= rect[1] && my <= rect[1] + rect[3]) {
                    Packets.sendToServer(new NetworkSetup.SellEquipPayload(rect[4]));
                    return true;
                }
            }
        }
        if (event.buttonInfo().button() == InputConstants.MOUSE_BUTTON_LEFT && !skillRects.isEmpty()) {
            CharacterType type = CharacterType.byId(ClientDataHolder.characterId());
            if (type != null) {
                for (int[] rect : skillRects) {
                    if (mx >= rect[0] && mx <= rect[0] + rect[2] && my >= rect[1] && my <= rect[1] + rect[3]) {
                        Skill skill = type.skill(rect[4]);
                        if (skill != null) {
                            Packets.sendToServer(new NetworkSetup.UpgradeSkillPayload(skill.getId()));
                            return true;
                        }
                    }
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private boolean hasMatch() {
        return ClientDataHolder.phase() == com.myriad.game.GameManager.Phase.PLAYING
                || ClientDataHolder.phase() == com.myriad.game.GameManager.Phase.ENDED;
    }

    private String characterName() {
        CharacterType type = CharacterType.byId(ClientDataHolder.characterId());
        return type == null ? "" : Component.translatable(type.nameKey()).getString();
    }

    private void drawEquipIcon(GuiGraphicsExtractor gui, Font font, int x, int y, int size, String equipId) {
        if (equipId.isEmpty()) {
            return;
        }
        boolean hasTex = SkillIcon.hasResource("textures/gui/sprites/eq_" + equipId + ".png");
        if (hasTex) {
            gui.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED,
                    net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad", "eq_" + equipId),
                    x, y, size, size);
        } else {
            String ch = Component.translatable("equipment.myriad." + equipId).getString();
            if (!ch.isEmpty()) {
                ch = ch.substring(0, 1);
            }
            gui.text(font, ch, x + (size - font.width(ch)) / 2, y + (size - font.lineHeight) / 2, 0xFFFFFFFF);
        }
    }

    private static String healthRegenText(double healthPerSecond) {
        int amount = com.myriad.player.PlayerDataProvider.healthRegenPulseAmount(healthPerSecond);
        int ticks = com.myriad.player.PlayerDataProvider.healthRegenPulseTicks(healthPerSecond);
        if (amount <= 0 || ticks == Integer.MAX_VALUE) return "0/5s";
        return amount + "/" + Math.max(1, ticks / 20) + "s";
    }

    private static String attrName(LocalPlayer player,
            net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> holder) {
        return Component.translatable(holder.value().getDescriptionId()).getString();
    }

    private static double attrValue(LocalPlayer player,
            net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> holder) {
        double snap = ClientDataHolder.attrValue(holder.value().getDescriptionId());
        return Double.isNaN(snap) ? player.getAttributeValue(holder) : snap;
    }

    private static String fmt(double value) {
        return String.format("%.1f", value);
    }

    private void addSkillDescriptionAndDamage(List<Component> tooltip, CharacterType type, Skill skill, int level) {
        int valueLevel = Math.max(1, level);
        tooltip.add(Component.translatable("screen.myriad.info.skill_section_description")
                .withStyle(Style.EMPTY.withColor(0xFFFFD782)));
        for (String line : com.myriad.client.hud.SkillTooltipDescriptions.describeLines(skill, valueLevel)) {
            tooltip.add(Component.literal(line).withStyle(Style.EMPTY.withColor(0xFFD5EED5)));
        }

        LocalPlayer player = Minecraft.getInstance().player;
        PlayerDataPayload data = ClientDataHolder.get();
        if (player == null || data == null) return;
        double ad = attrValue(player, ModAttributes.PHYSICAL_ATTACK);
        double sp = attrValue(player, ModAttributes.SPELL_POWER);
        double bonusAd = Math.max(0.0, ad - type.initialAd());
        List<String> damageLines = com.myriad.client.hud.SkillTooltipDescriptions.currentDamageLines(
                skill, valueLevel, data.level(), ad, sp, bonusAd, data.maxHealth());
        if (!damageLines.isEmpty()) {
            tooltip.add(Component.translatable("screen.myriad.info.skill_section_values")
                    .withStyle(Style.EMPTY.withColor(0xFFFFD782)));
        }
        for (String line : damageLines) {
            tooltip.add(Component.literal(line).withStyle(Style.EMPTY.withColor(0xFFFFC766)));
        }
    }

    private String skillResourceLabel(CharacterType type, Skill skill, int level) {
        int valueLevel = Math.max(1, level);
        float mana = type == CharacterType.LINGYUAN ? 0.0F : skill.getManaCost();
        double effectiveSeconds = effectiveCooldownTicks(skill, valueLevel) / 20.0;
        String key = level <= 0 ? "screen.myriad.info.skill_resource_preview"
                : "screen.myriad.info.skill_resource";
        return Component.translatable(key, formatMana(mana), formatSeconds(effectiveSeconds)).getString();
    }

    private Component skillResourceTooltip(CharacterType type, Skill skill, int level) {
        int valueLevel = Math.max(1, level);
        float mana = type == CharacterType.LINGYUAN ? 0.0F : skill.getManaCost();
        double baseSeconds = skill.getCooldownTicks(valueLevel) / 20.0;
        double effectiveSeconds = effectiveCooldownTicks(skill, valueLevel) / 20.0;
        return Component.translatable("screen.myriad.info.skill_resource_detail",
                        valueLevel, formatMana(mana), formatSeconds(baseSeconds), formatSeconds(effectiveSeconds))
                .withStyle(Style.EMPTY.withColor(MANA_COLOR));
    }

    private int effectiveCooldownTicks(Skill skill, int level) {
        if (ClientDataHolder.isTraining() && ClientDataHolder.noCooldown()) return 0;
        double cdr = Math.clamp(ClientDataHolder.attrValue(
                ModAttributes.COOLDOWN_REDUCTION.value().getDescriptionId()), 0.0, 60.0);
        if (Double.isNaN(cdr)) cdr = 0.0;
        return Math.max(1, (int) (skill.getCooldownTicks(level) * (1.0 - cdr / 100.0)));
    }

    private static String formatMana(float mana) {
        return mana == Math.rint(mana) ? Integer.toString(Math.round(mana))
                : String.format(java.util.Locale.ROOT, "%.1f", mana);
    }

    private static String formatSeconds(double seconds) {
        return String.format(java.util.Locale.ROOT, "%.1f", seconds);
    }
}
