package com.myriad.client.gui.lobby;

import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.input.SkillKeyGuide;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.Myriad;
import com.myriad.MyriadClient;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.TutorialClient;
import com.myriad.client.gui.CultivationIcons;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.choice.SkillChoiceTheme;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * Illustrated 5-chapter interactive onboarding tutorial for MYRIAD.
 * Pairs bespoke chapter artwork with live rendered MYRIAD icons, keycap badges,
 * tactical belt diagrams, and scrollable structured guides.
 */
public final class TutorialScreen extends Screen {
    private static final int CHAPTER_COUNT = 5;
    private static final String[] CHAPTER_IDS = {"lobby", "training", "supplies", "combat", "match"};
    private static final Identifier[] CHAPTER_IMAGES = {
            tex("page_lobby.png"),
            tex("page_training.png"),
            tex("page_supplies.png"),
            tex("page_combat.png"),
            tex("page_match.png"),
    };

    private final Screen parent;
    private final boolean isNewPlayer;
    private final long openedAtMs = MenuMotion.nowMs();
    private int chapter;
    private int scroll;
    private int textTop, textBottom;
    private int maxScroll;

    private int left, top, panelW, panelH;
    private int bodyY, bodyH;
    private int leftColX, leftColW, rightColX, rightColW;

    private Button prevBtn;
    private Button nextBtn;
    private Button enterTrainingBtn;

    public TutorialScreen(Screen parent, boolean isNewPlayer) {
        super(Component.translatable("tutorial.myriad.title"));
        this.parent = parent;
        this.isNewPlayer = isNewPlayer;
    }

    private static Identifier tex(String file) {
        return Identifier.fromNamespaceAndPath(Myriad.MODID, "textures/gui/tutorial/" + file);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(parent);
    }

    public int currentChapter() {
        return chapter;
    }

    public void selectChapter(int index) {
        int clamped = Math.clamp(index, 0, CHAPTER_COUNT - 1);
        if (clamped != chapter) {
            chapter = clamped;
            scroll = 0;
            rebuildWidgets();
        }
    }

    @Override
    protected void init() {
        panelW = Math.min(532, width - 12);
        panelH = Math.min(312, height - 12);
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;

        // Chapter tab strip
        int tabY = top + 29;
        int tabGap = 4;
        int tabAreaW = panelW - 24;
        int tabW = (tabAreaW - tabGap * (CHAPTER_COUNT - 1)) / CHAPTER_COUNT;
        for (int i = 0; i < CHAPTER_COUNT; i++) {
            int idx = i;
            int tx = left + 12 + i * (tabW + tabGap);
            Component label = Component.translatable("tutorial.myriad.tab." + CHAPTER_IDS[i]);
            addRenderableWidget(LobbyTheme.tabButton(tx, tabY, tabW, 17, label, i == chapter,
                    b -> selectChapter(idx)));
        }

        bodyY = top + 51;
        bodyH = Math.max(90, panelH - 86);
        leftColX = left + 12;
        leftColW = Math.min(226, Math.max(146, (panelW - 32) * 45 / 100));
        rightColX = leftColX + leftColW + 8;
        rightColW = left + panelW - 12 - rightColX;

        if (panelW < 348) {
            leftColW = rightColW = panelW - 24;
            rightColX = leftColX;
        }
        // Optional quick action button on the Training Ground chapter
        enterTrainingBtn = null;
        if (chapter == 1 && canQuickEnterTraining()) {
            int btnY = bodyY + (panelW < 348 ? Math.min(72, bodyH / 2) : bodyH) - 21;
            enterTrainingBtn = addRenderableWidget(LobbyTheme.primaryButton(
                    leftColX + 6, btnY, leftColW - 12, 18,
                    Component.translatable("tutorial.myriad.action.enter_training"),
                    b -> SkillKeyGuide.before(this, () -> {
                        if (isNewPlayer) {
                            TutorialClient.sendComplete();
                        }
                        LobbyClient.send("train", "");
                        Minecraft.getInstance().setScreenAndShow(null);
                    })));
        } else if (chapter == 3 && SkillKeyGuide.offer()) {
            enterTrainingBtn = addRenderableWidget(LobbyTheme.button(leftColX + 6, bodyY + (panelW < 348 ? Math.min(72, bodyH / 2) : bodyH) - 21, leftColW - 12,
                    18, SkillKeyGuide.entry(), b -> SkillKeyGuide.open(this, null)));
        }

        // Bottom footer bar
        int footerY = top + panelH - 25;
        int sideBtnW = Math.min(104, (panelW - 44) / 3);
        if (isNewPlayer) {
            addRenderableWidget(LobbyTheme.button(
                    left + 12, footerY, sideBtnW, 18,
                    Component.translatable("tutorial.myriad.skip"),
                    b -> {
                        TutorialClient.sendSkip();
                        onClose();
                    }));
        } else {
            addRenderableWidget(LobbyTheme.button(
                    left + 12, footerY, Math.min(80, sideBtnW), 18,
                    Component.translatable(parent != null ? "gui.back" : "gui.done"),
                    b -> onClose()));
        }

        int navW = Math.min(82, (panelW - 44) / 4);
        int nextX = left + panelW - 12 - navW;
        int prevX = nextX - navW - 6;
        prevBtn = addRenderableWidget(LobbyTheme.button(
                prevX, footerY, navW, 18,
                Component.translatable("tutorial.myriad.prev"),
                b -> selectChapter(chapter - 1)));
        prevBtn.active = chapter > 0;

        boolean last = chapter == CHAPTER_COUNT - 1;
        Component nextLabel = last
                ? Component.translatable(isNewPlayer ? "tutorial.myriad.finish" : "gui.done")
                : Component.translatable("tutorial.myriad.next");
        nextBtn = addRenderableWidget(LobbyTheme.primaryButton(
                nextX, footerY, navW, 18, nextLabel,
                b -> {
                    if (last) {
                        if (isNewPlayer) {
                            TutorialClient.sendComplete();
                        }
                        onClose();
                    } else {
                        selectChapter(chapter + 1);
                    }
                }));
    }

    private boolean canQuickEnterTraining() {
        if (!ClientDataHolder.modEnabled()) {
            return false;
        }
        var snap = LobbyClient.snapshot();
        return snap != null && !snap.training() && !snap.participant() && !"disabled".equals(snap.reason());
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy != 0 && maxScroll > 0) {
            scroll = Math.clamp(scroll - (int) Math.round(dy * 18), 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (key == InputConstants.KEY_LEFT) {
            selectChapter(chapter - 1);
            return true;
        }
        if (key == InputConstants.KEY_RIGHT) {
            selectChapter(chapter + 1);
            return true;
        }
        if (key >= InputConstants.KEY_1 && key < InputConstants.KEY_1 + CHAPTER_COUNT) {
            selectChapter(key - InputConstants.KEY_1);
            return true;
        }
        if (key == InputConstants.KEY_PAGEUP && maxScroll > 0) {
            scroll = Math.max(0, scroll - 48);
            return true;
        }
        if (key == InputConstants.KEY_PAGEDOWN && maxScroll > 0) {
            scroll = Math.min(maxScroll, scroll + 48);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        LobbyTheme.beginFloating(g, openedAtMs, width, height);
        LobbyTheme.panel(g, false, left, top, panelW, panelH);

        Component pageBadge = Component.translatable("tutorial.myriad.page_badge", chapter + 1, CHAPTER_COUNT);
        LobbyTheme.header(g, font, left, top, panelW, title, pageBadge, LobbyTheme.JADE);

        // ---- Left column: 16:9 chapter artwork + live visual legend ----
        int minLegendSpace = enterTrainingBtn != null ? 58 : 56;
        int band = panelW < 348 ? Math.min(72, bodyH / 2) : 0;
        int maxImgH = band > 0 ? band - (enterTrainingBtn == null ? 4 : 24) : Math.max(58, bodyH - minLegendSpace);
        int imgH = Math.min(maxImgH, leftColW * 9 / 16);
        int imgW = Math.min(leftColW, imgH * 16 / 9);
        int imgX = leftColX + (leftColW - imgW) / 2;
        int imgY = bodyY;

        g.fill(imgX - 1, imgY - 1, imgX + imgW + 1, imgY + imgH + 1, 0xCC9A7B4F);
        g.blit(CHAPTER_IMAGES[chapter], imgX, imgY, imgX + imgW, imgY + imgH, 0f, 1f, 0f, 1f);

        // Caption strip along bottom edge of illustration
        g.fill(imgX, imgY + imgH - 13, imgX + imgW, imgY + imgH, 0xCC09141A);
        g.fill(imgX, imgY + imgH - 13, imgX + imgW, imgY + imgH - 12, 0x70C4A068);
        Component caption = Component.translatable("tutorial.myriad.chapter." + CHAPTER_IDS[chapter] + ".title");
        g.text(font, font.plainSubstrByWidth(caption.getString(), Math.max(20, imgW - 8)),
                imgX + 4, imgY + imgH - 10, LobbyTheme.GOLD);

        // Live visual legend card below artwork
        int legendY = imgY + imgH + 5;
        int legendBottom = enterTrainingBtn != null ? bodyY + bodyH - 24 : bodyY + bodyH;
        int legendH = Math.max(0, legendBottom - legendY);
        if (band == 0 && legendH >= 28) {
            LobbyTheme.subpanel(g, leftColX, legendY, leftColW, legendH, false);
            g.enableScissor(leftColX + 2, legendY + 2, leftColX + leftColW - 2, legendY + legendH - 2);
            drawChapterVisualLegend(g, leftColX + 6, legendY + 4, leftColW - 12, legendH - 8);
            g.disableScissor();
        }

        // ---- Right column: scrollable structured guide cards ----
        LobbyTheme.subpanel(g, rightColX, bodyY + band, rightColW, bodyH - band, false);
        int contentX = rightColX + 8;
        int contentW = Math.max(60, rightColW - 18);
        int viewTop = bodyY + band + 4;
        int viewBottom = bodyY + bodyH - 4;
        int viewH = Math.max(24, viewBottom - viewTop);

        List<Section> sections = buildSections(chapter);
        int totalH = measureSections(sections, contentW);
        maxScroll = Math.max(0, totalH - viewH);
        scroll = Math.clamp(scroll, 0, maxScroll);

        g.enableScissor(rightColX + 3, viewTop, rightColX + rightColW - 6, viewBottom);
        textTop = viewTop;
        textBottom = viewBottom;
        int y = viewTop + 2 - scroll;
        for (Section sec : sections) {
            y = drawSection(g, contentX, y, contentW, sec);
        }
        g.disableScissor();

        if (maxScroll > 0) {
            LobbyTheme.scrollCue(g, font, rightColX + 3, rightColX + rightColW - 6, viewBottom, scroll, maxScroll);
            LobbyTheme.scrollbar(g, rightColX + rightColW - 6, viewTop + 1, viewH - 2, scroll, maxScroll, viewH);
        }

        // Bottom page indicator dots only when open center space exists between left & nav buttons
        int leftEnd = left + 12 + Math.min(isNewPlayer ? 104 : 80, (panelW - 44) / 3);
        int navW = Math.min(82, (panelW - 44) / 4);
        int prevLeft = left + panelW - 12 - navW * 2 - 6;
        int freeGap = prevLeft - leftEnd;
        if (freeGap >= 58) {
            int dotsW = CHAPTER_COUNT * 10 - 4;
            int dotsX = leftEnd + (freeGap - dotsW) / 2;
            int dotsY = top + panelH - 17;
            for (int i = 0; i < CHAPTER_COUNT; i++) {
                int dx = dotsX + i * 10;
                boolean active = i == chapter;
                g.fill(dx, dotsY, dx + (active ? 6 : 4), dotsY + 4,
                        active ? LobbyTheme.GOLD : 0x884F6B6F);
            }
        }

        LobbyTheme.divider(g, left + 10, top + panelH - 30, panelW - 20);
        super.extractRenderState(g, mx, my, partial);
        LobbyTheme.endFloating(g);
    }

    private void drawChapterVisualLegend(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        switch (chapter) {
            case 0 -> drawLobbyLegend(g, x, y, w, h);
            case 1 -> drawTrainingLegend(g, x, y, w, h);
            case 2 -> drawSuppliesLegend(g, x, y, w, h);
            case 3 -> drawCombatLegend(g, x, y, w, h);
            default -> drawMatchLegend(g, x, y, w, h);
        }
    }

    private void drawLobbyLegend(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.text(font, Component.translatable("tutorial.myriad.legend.lobby_header"), x, y, LobbyTheme.GOLD);
        int cy = y + 12;
        if (cy + 11 <= y + h) {
            drawKeyRow(g, x, cy, w, keyLabel(MyriadClient.KEY_LOBBY, "H"),
                    Component.translatable("tutorial.myriad.legend.lobby_panel"), LobbyTheme.GOLD);
        }
        cy += 13;
        if (cy + 11 <= y + h) {
            drawKeyRow(g, x, cy, w, "SW",
                    Component.translatable("tutorial.myriad.legend.lobby_training"), LobbyTheme.JADE);
        }
        cy += 13;
        if (cy + 11 <= y + h) {
            drawKeyRow(g, x, cy, w, "SE",
                    Component.translatable("tutorial.myriad.legend.lobby_compendium"), 0xFFB88CFF);
        }
    }

    private void drawTrainingLegend(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.text(font, Component.translatable("tutorial.myriad.legend.training_header"), x, y, LobbyTheme.JADE);
        int cy = y + 12;
        if (cy + 11 <= y + h) {
            drawKeyRow(g, x, cy, w, keyLabel(MyriadClient.KEY_LOBBY, "H"),
                    Component.translatable("tutorial.myriad.legend.training_step1"), LobbyTheme.GOLD);
        }
        cy += 13;
        if (cy + 11 <= y + h) {
            drawKeyRow(g, x, cy, w, "CMD",
                    Component.translatable("tutorial.myriad.legend.training_step2"), LobbyTheme.JADE);
        }
        cy += 13;
        if (cy + 11 <= y + h) {
            drawKeyRow(g, x, cy, w, "PvP",
                    Component.translatable("tutorial.myriad.legend.training_step3"), 0xFFE87A84);
        }
    }

    private void drawSuppliesLegend(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        // Live mini 3-slot Tactical Belt mockup matching TacticalBeltOverlay!
        g.text(font, Component.translatable("tutorial.myriad.legend.belt_header"), x, y, LobbyTheme.GOLD);
        int beltY = y + 12;
        int slotSize = 24;
        int step = Math.min(64, (w - 4) / 3);
        String[] ids = {"blood_pill", "scout_totem", "spirit_snare"};
        String[] keys = {
                keyLabel(MyriadClient.KEY_SUPPLY_POTION, "Z"),
                keyLabel(MyriadClient.KEY_SUPPLY_VISION, "X"),
                keyLabel(MyriadClient.KEY_SUPPLY_TRAP, "G"),
        };
        String[] tags = {
                Component.translatable("tutorial.myriad.legend.slot_potion").getString(),
                Component.translatable("tutorial.myriad.legend.slot_vision").getString(),
                Component.translatable("tutorial.myriad.legend.slot_trap").getString(),
        };
        int[] accents = {SkillChoiceTheme.HP_HI, LobbyTheme.JADE, LobbyTheme.GOLD};
        for (int i = 0; i < 3; i++) {
            int sx = x + i * step;
            SkillChoiceTheme.iconFrame(g, new Box(sx, beltY, slotSize, slotSize), true, false);
            CultivationIcons.supply(g, ids[i], new Box(sx + 3, beltY + 3, 18, 18));
            if (i == 0) {
                g.fill(sx + 2, beltY + 1, sx + 16, beltY + 3, SkillChoiceTheme.HP_HI);
            }
            drawKeyCap(g, sx + slotSize + 3, beltY + 2, keys[i], accents[i], step-slotSize-4);
            g.text(font, font.plainSubstrByWidth(tags[i], Math.max(16, step - slotSize - 4)),
                    sx + slotSize + 3, beltY + 14, LobbyTheme.TEXT);
        }
        // Supply price mini-row below belt if space allows
        int priceY = beltY + slotSize + 7;
        if (priceY + 18 <= y + h) {
            String[] priceIds = {"blood_pill", "mana_pill", "scout_totem", "true_sight_charm", "spirit_snare"};
            String[] prices = {"60", "60", "150", "300", "100"};
            int colW = Math.max(28, w / 5);
            for (int i = 0; i < 5; i++) {
                int px = x + i * colW;
                CultivationIcons.supply(g, priceIds[i], new Box(px, priceY, 14, 14));
                g.text(font, prices[i], px + 15, priceY + 3, SkillChoiceTheme.GOLD_COIN);
            }
        }
    }

    private void drawCombatLegend(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.text(font, Component.translatable("tutorial.myriad.legend.combat_header"), x, y, LobbyTheme.GOLD);
        int row1 = y + 12;
        if (row1 + 11 <= y + h) {
            drawKeyRow(g, x, row1, w, keyLabel(MyriadClient.KEY_INFO, "C"),
                    Component.translatable("tutorial.myriad.legend.combat_info"), LobbyTheme.JADE);
        }
        if (row1 + 24 <= y + h) {
            drawKeyRow(g, x, row1 + 13, w, keyLabel(MyriadClient.KEY_SHOP, "P"),
                    Component.translatable("tutorial.myriad.legend.combat_shop"), LobbyTheme.GOLD);
        }
        int attrY = row1 + 27;
        if (attrY + 14 <= y + h) {
            String mastery = Component.translatable("tutorial.myriad.legend.mastery_short").getString();
            int masteryW = font.width(mastery);
            int iconsLimit = Math.max(0, w - masteryW - 6);
            String[] attrs = {"strength", "wisdom", "speed", "movement_speed", "defense", "haste"};
            int drawn = 0;
            for (int i = 0; i < attrs.length; i++) {
                int ax = x + i * 16;
                if (ax + 14 > x + iconsLimit) {
                    break;
                }
                CultivationIcons.attribute(g, attrs[i], new Box(ax, attrY, 14, 14));
                drawn++;
            }
            int badgeX = x + drawn * 16 + (drawn > 0 ? 4 : 0);
            g.text(font, font.plainSubstrByWidth(mastery, Math.max(12, x + w - badgeX)),
                    badgeX, attrY + 3, LobbyTheme.JADE);
        }
    }

    private void drawMatchLegend(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.text(font, Component.translatable("tutorial.myriad.legend.match_header"), x, y, LobbyTheme.GOLD);
        int cy = y + 12;
        if (cy + 11 <= y + h) {
            drawKeyRow(g, x, cy, w, keyLabel(MyriadClient.KEY_RECALL, "B"),
                    Component.translatable("tutorial.myriad.legend.match_recall"), LobbyTheme.JADE);
        }
        cy += 13;
        if (cy + 11 <= y + h) {
            drawKeyRow(g, x, cy, w, keyLabel(MyriadClient.KEY_SIGNAL, "M3"),
                    Component.translatable("tutorial.myriad.legend.match_signal"), LobbyTheme.GOLD);
        }
        cy += 13;
        if (cy + 11 <= y + h) {
            drawKeyRow(g, x, cy, w, keyLabel(MyriadClient.KEY_DEATH_RECAP, "J"),
                    Component.translatable("tutorial.myriad.legend.match_recap"), 0xFFE87A84);
        }
    }

    private void drawKeyRow(GuiGraphicsExtractor g, int x, int y, int w, String key, Component desc, int accent) {
        int capW = drawKeyCap(g, x, y, key, accent, w / 2);
        String text = font.plainSubstrByWidth(desc.getString(), Math.max(20, w - capW - 6));
        g.text(font, text, x + capW + 6, y + 2, LobbyTheme.TEXT);
    }

    private int drawKeyCap(GuiGraphicsExtractor g, int x, int y, String key, int accent, int room) {
        int kw = Math.clamp(font.width(key) + 8, 18, Math.max(18,room));
        var shortKey = PolishDraw.fit(font, Component.literal(key), kw - 6);
        ButtonSkin.draw(g, ButtonSkin.Face.COMPACT, x, y, kw, 11, true, false, false, false, false);
        g.centeredText(font, shortKey, x + kw / 2, y + 2, accent);
        return kw;
    }

    private record Section(Component heading, Component body, boolean tip) {
        Section {
            body = SkillTextFormatter.format(body.getString(), LobbyTheme.TEXT);
        }
    }

    private List<Section> buildSections(int index) {
        String kLobby = keyTag(keyLabel(MyriadClient.KEY_LOBBY, "H"));
        String kInfo = keyTag(keyLabel(MyriadClient.KEY_INFO, "C"));
        String kShop = keyTag(keyLabel(MyriadClient.KEY_SHOP, "P"));
        String kPotion = keyTag(keyLabel(MyriadClient.KEY_SUPPLY_POTION, "Z"));
        String kVision = keyTag(keyLabel(MyriadClient.KEY_SUPPLY_VISION, "X"));
        String kTrap = keyTag(keyLabel(MyriadClient.KEY_SUPPLY_TRAP, "G"));
        String kRecall = keyTag(keyLabel(MyriadClient.KEY_RECALL, "B"));
        String kSignal = keyTag(keyLabel(MyriadClient.KEY_SIGNAL, "鼠标中键"));
        String kRecap = keyTag(keyLabel(MyriadClient.KEY_DEATH_RECAP, "J"));
        String kInspect = keyTag(keyLabel(MyriadClient.KEY_INSPECT, "V"));

        List<Section> list = new ArrayList<>();
        switch (index) {
            case 0 -> {
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c1.s1.head"),
                        Component.translatable("tutorial.myriad.c1.s1.body", kLobby), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c1.s2.head"),
                        Component.translatable("tutorial.myriad.c1.s2.body"), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c1.tip.head"),
                        Component.translatable("tutorial.myriad.c1.tip.body", kLobby), true));
            }
            case 1 -> {
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c2.s1.head"),
                        Component.translatable("tutorial.myriad.c2.s1.body", kLobby), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c2.s2.head"),
                        Component.translatable("tutorial.myriad.c2.s2.body", kLobby), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c2.s3.head"),
                        Component.translatable("tutorial.myriad.c2.s3.body"), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c2.tip.head"),
                        Component.translatable("tutorial.myriad.c2.tip.body"), true));
            }
            case 2 -> {
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c3.s1.head"),
                        Component.translatable("tutorial.myriad.c3.s1.body", kShop, kInfo), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c3.s2.head"),
                        Component.translatable("tutorial.myriad.c3.s2.body", kPotion, kPotion), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c3.s3.head"),
                        Component.translatable("tutorial.myriad.c3.s3.body", kVision, kTrap), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c3.tip.head"),
                        Component.translatable("tutorial.myriad.c3.tip.body", kPotion), true));
            }
            case 3 -> {
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c4.s1.head"),
                        Component.translatable("tutorial.myriad.c4.s1.body", kInfo), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c4.s2.head"),
                        Component.translatable("tutorial.myriad.c4.s2.body", kInspect,
                                com.myriad.client.overlay.KeyHintOverlay.keyName(MyriadClient.KEY_SKILL_Q),
                                com.myriad.client.overlay.KeyHintOverlay.keyName(MyriadClient.KEY_SKILL_W),
                                com.myriad.client.overlay.KeyHintOverlay.keyName(MyriadClient.KEY_SKILL_E),
                                com.myriad.client.overlay.KeyHintOverlay.keyName(MyriadClient.KEY_SKILL_R)), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c4.s3.head"),
                        Component.translatable("tutorial.myriad.c4.s3.body", kInfo, kShop), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c4.tip.head"),
                        Component.translatable("tutorial.myriad.c4.tip.body"), true));
            }
            default -> {
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c5.s1.head"),
                        Component.translatable("tutorial.myriad.c5.s1.body"), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c5.s2.head"),
                        Component.translatable("tutorial.myriad.c5.s2.body", kRecall, kSignal, kRecap), false));
                list.add(new Section(
                        Component.translatable("tutorial.myriad.c5.tip.head"),
                        Component.translatable("tutorial.myriad.c5.tip.body"), true));
            }
        }
        return list;
    }

    private static String keyTag(String key) {
        return key == null || key.isBlank() ? "" : "「" + key + "」";
    }

    private int lineStep() { return font.lineHeight + 3; }

    private List<FormattedCharSequence> lines(Component body, int width) {
        var result = new java.util.ArrayList<FormattedCharSequence>();
        for (var para : body.getString().split("\\n+")) {
            String trimmed = para.trim();
            if (!trimmed.isEmpty()) result.addAll(SkillTextFormatter.wrapFormatted(font, trimmed, width, LobbyTheme.TEXT));
        }
        return result;
    }

    private int measureSections(List<Section> sections, int contentW) {
        int h = 4;
        int step = lineStep();
        for (Section s : sections) {
            int innerW = s.tip ? Math.max(40, contentW - 14) : Math.max(40, contentW - 6);
            List<FormattedCharSequence> lines = lines(s.body, innerW);
            h += (s.tip ? 18 : 15) + lines.size() * step + (s.tip ? 10 : 8);
        }
        return h;
    }

    private boolean visible(int y) { return y >= textTop && y + font.lineHeight <= textBottom; }

    private int drawSection(GuiGraphicsExtractor g, int x, int y, int w, Section s) {
        int step = lineStep();
        if (s.tip) {
            int innerW = Math.max(40, w - 14);
            List<FormattedCharSequence> lines = lines(s.body, innerW);
            int boxH = 18 + lines.size() * step + 5;
            g.fill(x, y, x + w, y + boxH, 0xCC0D2329);
            g.fill(x, y, x + 2, y + boxH, LobbyTheme.JADE);
            g.outline(x, y, w, boxH, 0x6688D9BE);
            if (visible(y+5)) g.text(font, s.heading, x + 7, y + 5, LobbyTheme.JADE);
            int ty = y + 18;
            for (var line : lines) {
                if (visible(ty)) g.text(font, line, x + 7, ty, LobbyTheme.TEXT);
                ty += step;
            }
            return y + boxH + 5;
        }
        // Section heading with gold diamond accent
        g.fill(x, y + 3, x + 3, y + 9, LobbyTheme.GOLD);
        if (visible(y+2)) g.text(font, s.heading, x + 7, y + 2, LobbyTheme.GOLD);
        int ty = y + 15;
        List<FormattedCharSequence> lines = lines(s.body, Math.max(40, w - 6));
        for (var line : lines) {
            if (visible(ty)) g.text(font, line, x + 3, ty, LobbyTheme.TEXT);
            ty += step;
        }
        g.fill(x, ty + 3, x + w, ty + 4, 0x35C4A068);
        return ty + 8;
    }

    public static String keyLabel(KeyMapping binding, String fallback) {
        if (binding == null || binding.isUnbound()) return Component.translatable("myriad.ui.unbound").getString();
        String raw = binding.getTranslatedKeyMessage().getString();
        return raw == null || raw.isBlank() ? fallback : raw;
    }
}
