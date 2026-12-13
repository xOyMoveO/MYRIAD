package com.myriad.client.gui.choice;
import com.myriad.client.gui.lobby.DraftScreen;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.lobby.PickScreen;
import com.myriad.character.CharacterType;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Scrollable role walkthrough, available without consuming a pick. */
public final class CharacterGuideScreen extends Screen {
    private final Screen parent;
    private final CharacterType type;
    private int scroll, maximum;
    private int panelX, panelY, panelW, panelH;
    private final long openedAtMs = MenuMotion.nowMs();
    public CharacterGuideScreen(Screen parent, CharacterType type) {
        super(Component.translatable(type.nameKey())); this.parent = parent; this.type = type;
    }
    @Override protected void init() {
        panelW = Math.max(180, Math.min(456, width - 24));
        panelH = Math.max(160, Math.min(324, height - 24));
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;
        addRenderableWidget(LobbyTheme.button(panelX + (panelW - 104) / 2, panelY + panelH - 27, 104, 19,
                Component.translatable("gui.back"), b -> onClose()));
    }
    @Override public boolean isPauseScreen() { return false; }
    public boolean isQueueDraft() { return parent instanceof DraftScreen; }
    public boolean isChoosePreview() { return parent instanceof CharacterSelectScreen; }
    @Override public void tick() {
        if (!isChoosePreview() && (!com.myriad.client.ClientDataHolder.modEnabled()
                || parent instanceof PickScreen && !com.myriad.client.ClientDataHolder.pickActive())) onClose();
    }
    @Override public void onClose() { net.minecraft.client.Minecraft.getInstance().setScreenAndShow(parent); }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        scroll = Math.clamp(scroll-(int)(dy*24),0,maximum); return true;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor gui,int mx,int my,float partial) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, panelX, panelY, panelW, panelH);
        LobbyTheme.subpanel(gui, panelX + 10, panelY + 8, 36, 36, false);
        com.myriad.client.overlay.CharacterPortrait.draw(gui, type, panelX + 12, panelY + 10, 32, 1);
        gui.fill(panelX + 52, panelY + 18, panelX + 54, panelY + 28, LobbyTheme.GOLD);
        gui.fill(panelX + 52, panelY + 26, panelX + 54, panelY + 28, LobbyTheme.JADE);
        gui.text(font, title, panelX + 58, panelY + 19, LobbyTheme.GOLD);
        LobbyTheme.divider(gui, panelX + 10, panelY + 48, panelW - 20);
        int boxX = panelX + 10, boxY = panelY + 54;
        int boxW = Math.max(20, panelW - 20);
        int boxBottom = Math.max(boxY + 16, panelY + panelH - 35);
        int viewportH = Math.max(1, boxBottom - boxY - 10);
        LobbyTheme.subpanel(gui, boxX, boxY, boxW, boxBottom - boxY, false);
        gui.enableScissor(boxX + 3, boxY + 3, boxX + boxW - 7, boxBottom - 3);
        int y = boxY + 6 - scroll;
        var paragraphs=new java.util.ArrayList<Component>();
        paragraphs.add(Component.translatable("hero.guide."+type.getId()));
        boolean reworked=com.myriad.character.FirstGroupSkills.active(type.getId());
        if(reworked){
            paragraphs.add(Component.translatable("hero.guide.reworked_controls"));
            String[] labels = {"passive_a", "passive_b", "regular_a", "regular_b", "main_a", "main_b", "ultimate_a", "ultimate_b"};
            for (var ability : com.myriad.character.FirstGroupSkills.candidates(type.getId())) {
                int rank = ability.baseAvailable() ? 0 : 1;
                paragraphs.add(Component.translatable("hero.guide.reworked_rank",
                        Component.translatable("screen.myriad.choose." + labels[ability.index()]),
                        com.myriad.client.hud.SkillTooltipDescriptions.abilityName(ability), ability.maxRank()));
                paragraphs.add(Component.literal(String.join("\n", com.myriad.client.hud.SkillTooltipDescriptions.previewLines(ability, rank))));
                if (!ability.isPassive()) paragraphs.add(Component.translatable("hero.guide.resource", ability.manaCost(rank), ability.getCooldownTicks(rank) / 20.0));
            }
        }else{
        paragraphs.add(Component.translatable("hero.guide.controls"));
        for (var passive : type.passives()) {
            paragraphs.add(Component.translatable(passive.nameKey()));
            paragraphs.add(Component.literal(com.myriad.client.hud.SkillTooltipDescriptions.describe(passive,1)));
        }
        for (int slot = 0; slot < CharacterType.SKILL_SLOTS; slot++) {
            var skill=type.skill(slot); if(skill==null)continue;
            paragraphs.add(Component.literal("QWERF".charAt(slot)+" · ").append(Component.translatable(skill.nameKey())));
            paragraphs.add(Component.literal(com.myriad.client.hud.SkillTooltipDescriptions.describe(skill,1)));
            paragraphs.add(Component.translatable("hero.guide.resource",skill.getManaCost(),skill.getCooldownTicks(1)/20.0));
        }
        }
        int wrap = Math.max(16, boxW - 20);
        for(var paragraph:paragraphs){for(var line:font.split(paragraph,wrap)){gui.text(font,line,boxX+8,y,LobbyTheme.TEXT);y+=12;}y+=9;}
        maximum = Math.max(0, (y + scroll - (boxY + 6)) - viewportH);
        scroll = Math.clamp(scroll, 0, maximum);
        gui.disableScissor();
        LobbyTheme.scrollbar(gui, boxX + boxW - 5, boxY + 4, boxBottom - boxY - 8, scroll, maximum, viewportH);
        LobbyTheme.divider(gui, panelX + 10, panelY + panelH - 31, panelW - 20);
        super.extractRenderState(gui,mx,my,partial);
        LobbyTheme.endFloating(gui);
    }
}
