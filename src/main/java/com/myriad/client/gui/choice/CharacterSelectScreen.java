package com.myriad.client.gui.choice;

import com.myriad.client.hud.TermHints;
import com.myriad.client.gui.choice.CharacterChoiceLayout;
import com.myriad.client.gui.choice.CharacterGuideScreen;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.gui.choice.SkillChoiceLayout;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.client.*;
import com.myriad.network.NetworkSetup;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.world.item.ItemStack;
import com.myriad.network.Packets;
import java.util.*;
import static com.myriad.client.gui.choice.SkillChoiceTheme.*;

/** /myriad choose: portrait cards and scrollable skill preview, without historical role factions. */
public final class CharacterSelectScreen extends Screen {
    private final Screen parent;
    private final boolean browseOnly;
    private String selectedId;
    private int scrollRow,detailScroll,detailMaximum;
    private Map<String,Boolean> taken=Map.of();
    private String current="";
    private CharacterChoiceLayout layout;
    private Button confirm;
    private AbilitySkill hoveredSkill;
    private String hoveredCategory = "";
    private int hoveredRank = 1;
    private String popoverId = "";
    private int popoverOffset, popoverMax;
    private SkillChoiceLayout.Box popover;

    public SkillChoiceLayout.Box skillPopover() { return popover; }
    private SkillChoiceLayout.Box hoveredAnchor;
    public CharacterSelectScreen(){this(null,false);}
    public CharacterSelectScreen(Screen parent, boolean browseOnly){
        super(Component.translatable(browseOnly ? "lobby.myriad.guide" : "screen.myriad.choose.title"));
        this.parent=parent;
        this.browseOnly=browseOnly;
        Packets.sendToServer(new NetworkSetup.RequestSyncPayload());
    }
    @Override public void onClose(){Minecraft.getInstance().setScreenAndShow(parent);}
    @Override public boolean isPauseScreen(){return false;}
    private boolean available(String id){return CharacterType.byId(id)!=null&&CharacterChoiceLayout.available(id,ClientDataHolder.characterId(),ClientDataHolder.takenCharacters());}
    private boolean canConfirm(){
        return !browseOnly && CharacterChoiceLayout.canConfirm(ClientDataHolder.modEnabled(), available(selectedId));
    }
    @Override protected void init(){
        var roles=CharacterType.playableValues();
        current=ClientDataHolder.characterId();taken=Map.copyOf(ClientDataHolder.takenCharacters());
        boolean first=selectedId==null;
        if(CharacterType.byId(selectedId)==null)selectedId=CharacterType.byId(current)!=null?current:
                Arrays.stream(roles).filter(r->available(r.getId())).findFirst().orElse(roles[0]).getId();
        layout=CharacterChoiceLayout.create(width,height,roles.length,scrollRow);
        if(first){
            int index=0;for(int i=0;i<roles.length;i++)if(roles[i].getId().equals(selectedId))index=i;
            layout=CharacterChoiceLayout.create(width,height,roles.length,index/layout.columns());
        }
        scrollRow=layout.scrollRow();
        for(int i=0;i<roles.length;i++)if(layout.visible(i))addRenderableWidget(new RoleCard(roles[i],layout.card(i)));
        addRenderableWidget(new PanelButton(layout.previous(),Component.literal("‹"),b->scrollBy(-1))).active=scrollRow>0;
        addRenderableWidget(new PanelButton(layout.next(),Component.literal("›"),b->scrollBy(1))).active=scrollRow<layout.maxScroll();
        addRenderableWidget(new PanelButton(layout.guide(),Component.translatable("hero.guide.open"),b->{
            var role=CharacterType.byId(selectedId);if(role!=null)Minecraft.getInstance().setScreenAndShow(new CharacterGuideScreen(this,role));
        }));
        if (!browseOnly) {
            confirm=addRenderableWidget(new PanelButton(layout.confirm(),Component.translatable("screen.myriad.choose.confirm"),b->{
                if(!canConfirm())return;
                Packets.sendToServer(new NetworkSetup.ChooseCharacterPayload(selectedId));onClose();
            }));
            confirm.active=canConfirm();
        }
        addRenderableWidget(new PanelButton(layout.close(),Component.literal("×"),b->onClose()));
    }
    @Override public void tick(){
        if(!current.equals(ClientDataHolder.characterId())||!taken.equals(ClientDataHolder.takenCharacters()))rebuild();
        if(confirm!=null)confirm.active=canConfirm();
    }
    private void rebuild(){clearWidgets();init();}
    private void select(String id){selectedId=id;detailScroll=detailMaximum=0;if(confirm!=null)confirm.active=canConfirm();}
    private void scrollBy(int delta){
        int next=Math.clamp(scrollRow+delta,0,layout.maxScroll());
        if(next!=scrollRow){scrollRow=next;rebuild();}
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if (popover != null && popoverMax > 0 && dy != 0 && minecraft.hasAltDown()
                && (popover.contains(x, y) || hoveredAnchor.contains(x, y))) {
            popoverOffset = Math.clamp(popoverOffset - (int) Math.round(dy * 24), 0, popoverMax);
            return true;
        }
        if(layout.grid().contains(x,y)&&dy!=0){scrollBy(dy>0?-1:1);return true;}
        if(layout.details().contains(x,y)&&dy!=0){detailScroll=Math.clamp(detailScroll-(int)Math.round(dy*24),0,detailMaximum);return true;}
        return super.mouseScrolled(x,y,dx,dy);
    }
    private void fit(GuiGraphicsExtractor g,String value,int x,int y,int w,int color){
        String label=font.width(value)>w?font.plainSubstrByWidth(value,Math.max(1,w-font.width("…")))+"…":value;
        g.text(font,label,x,y,color);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float partial){
        if(layout==null)return;
        XianxiaUiSkin.pickBackground(g,width,height);g.fill(0,0,width,height,0xA5051019);
        var p=layout.panel();plate(g,p,0xFF7D9589,0xEF0A1C24);
        fit(g,title.getString(),p.x()+12,p.y()+11,p.w()-48,GOLD);
        var grid=layout.grid();var details=layout.details();
        plate(g,new SkillChoiceLayout.Box(grid.x()-4,grid.y()-4,grid.w()+8,grid.h()+8),0xFF304D55,0x9909151E);
        plate(g,details,0xFF4A6D70,0xC70B202A);
        var role=CharacterType.byId(selectedId);if(role!=null)drawDetails(g,role,details,mx,my);
        int first=scrollRow*layout.columns()+1,last=Math.min(CharacterType.playableValues().length,(scrollRow+layout.rows())*layout.columns());
        var page=Component.translatable("screen.myriad.choose.range",first,last,CharacterType.playableValues().length);
        g.text(font,page,grid.x()+(grid.w()-font.width(page))/2,layout.previous().y()+7,MUTED);
        super.extractRenderState(g,mx,my,partial);
        popover = null;
        if (hoveredSkill != null && hoveredAnchor != null) {
            drawSkillPopover(g, hoveredSkill, hoveredCategory, hoveredRank, hoveredAnchor);
        }
    }
    private void drawDetails(GuiGraphicsExtractor g,CharacterType role,SkillChoiceLayout.Box b,int mx,int my){
        boolean tide=role==CharacterType.CENDU && b.w()>=135;
        boolean wind=role==CharacterType.SULAN && b.w()>=135;
        if (tide) com.myriad.client.gui.CenduEmblem.draw(g,b.right()-27,b.y()+17,25,false);
        if (wind) com.myriad.client.gui.SulanEmblem.draw(g,b.right()-27,b.y()+17,25,false);
        fit(g,Component.translatable(role.nameKey()).getString(),b.x()+9,b.y()+10,b.w()-(tide||wind?54:18),GOLD);
        String state=browseOnly?"lobby.myriad.guide_details":ClientDataHolder.get()==null?"screen.myriad.choose.syncing"
                :!ClientDataHolder.modEnabled()?"screen.myriad.choose.require_mod"
                :role.getId().equals(current)?"screen.myriad.choose.current"
                :available(role.getId())?"screen.myriad.choose.preview":"screen.myriad.choose.occupied";
        var status=Component.translatable(state);
        fit(g,status.getString(),b.x()+9,b.y()+25,b.w()-(tide||wind?54:18),canConfirm()?JADE:MUTED);
        if(mx>=b.x()+9&&mx<b.right()-9&&my>=b.y()+25&&my<b.y()+39)
            g.setComponentTooltipForNextFrame(font,List.of(status),mx,my);
        g.fill(b.x()+8,b.y()+39,b.right()-8,b.y()+40,0xFF385C65);
        var v=layout.skillViewport();if(v.h()<=0)return;
        hoveredSkill = null;
        hoveredAnchor = null;
        detailScroll=Math.clamp(detailScroll,0,detailMaximum);int y=v.y()+3-detailScroll;
        g.enableScissor(v.x(),v.y(),v.right(),v.bottom());
        String[] categories={"passive_a","passive_b","regular_a","regular_b","main_a","main_b","ultimate_a","ultimate_b"};
        int[] accents={GOLD, GOLD, 0xFF72C6DC, 0xFF72C6DC, JADE, JADE, GOLD_BRIGHT, GOLD_BRIGHT};
        for(var skill:FirstGroupSkills.candidates(role.getId())){
            int rank = skill.baseAvailable() ? 0 : 1;
            int idx = skill.index();
            int accent = accents[idx];
            String category = Component.translatable("screen.myriad.choose."+categories[idx]).getString();
            String skillName = SkillTooltipDescriptions.abilityName(skill);
            String summary = SkillTooltipDescriptions.previewSummary(skill);

            int cardX = v.x() + 2;
            int cardW = Math.max(32, v.w() - 7);
            int innerX = cardX + 6;
            int innerW = Math.max(20, cardW - 10);
            var summaryLines = SkillTextFormatter.wrapFormatted(font, summary, innerW, SkillTextFormatter.SUBTLE_TEXT);
            int cardH = 4 + 17 + 3 + summaryLines.size() * 10 + 4;

            boolean hovered = mx >= cardX && mx < cardX + cardW
                    && my >= Math.max(v.y(), y) && my < Math.min(v.bottom(), y + cardH);
            g.fill(cardX, y, cardX + cardW, y + cardH, hovered ? 0xC6132B34 : 0x8E0A1B24);
            g.fill(cardX, y, cardX + 2, y + cardH, accent);
            g.fill(cardX, y + cardH - 1, cardX + cardW, y + cardH, hovered ? 0x7792C4B8 : 0x384A6E72);

            SkillIcon.drawArtwork(g, font, innerX, y + 4, 14, skill);
            int tx = innerX + 18;
            int tw = Math.max(16, cardX + cardW - 4 - tx);
            MutableComponent heading = Component.literal(category + " · ")
                    .withStyle(Style.EMPTY.withColor(accent))
                    .append(Component.literal(skillName)
                            .withStyle(Style.EMPTY.withColor(GOLD_BRIGHT).withBold(true)));
            String fittedHeading = font.width(heading) > tw
                    ? font.plainSubstrByWidth(category + " · " + skillName, Math.max(1, tw - font.width("…"))) + "…"
                    : null;
            if (y + 3 >= v.y() && y + 3 + font.lineHeight <= v.bottom()) {
                if (fittedHeading == null) g.text(font, heading, tx, y + 3, 0xFFFFFFFF);
                else g.text(font, fittedHeading, tx, y + 3, GOLD_BRIGHT);
            }
            String meta = skill.isPassive()
                    ? Component.translatable("screen.myriad.info.skill_passive_resource").getString()
                    : compactSkillMeta(skill, rank);
            if (y + 12 >= v.y() && y + 12 + font.lineHeight <= v.bottom()) g.text(font, SkillTextFormatter.formatCostLine(meta), tx, y + 12, 0xFFFFFFFF);

            int sy = y + 23;
            for (var line : summaryLines) {
                if (sy >= v.y() && sy + font.lineHeight <= v.bottom()) g.text(font, line, innerX, sy, 0xFFFFFFFF);
                sy += 10;
            }
            if (hovered) {
                hoveredSkill = skill;
                hoveredCategory = category;
                hoveredRank = rank;
                hoveredAnchor = new SkillChoiceLayout.Box(cardX, Math.max(v.y(), y), cardW, cardH);
            }
            y += cardH + 5;
        }
        detailMaximum=Math.max(0,y+detailScroll-v.bottom());g.disableScissor();
        if(detailMaximum>0){
            if(detailScroll < detailMaximum) g.centeredText(font, "⌄", b.right()-10, v.bottom()-9, JADE);
            int h=Math.max(8,v.h()*v.h()/(v.h()+detailMaximum));
            scrollbar(g,new SkillChoiceLayout.Box(b.right()-5,v.y(),2,v.h()),new SkillChoiceLayout.Box(b.right()-5,v.y()+(v.h()-h)*detailScroll/detailMaximum,2,h));
        }
    }

    private static String compactSkillMeta(AbilitySkill skill, int rank) {
        float mana = skill.manaCost(rank);
        String manaPart = mana <= 0.001f
                ? Component.translatable("screen.myriad.hover.free").getString()
                : Component.translatable("screen.myriad.hover.mana", AbilityFormulaText.amount(mana)).getString();
        String cdPart = Component.translatable("screen.myriad.hover.cd",
                AbilityFormulaText.amount(skill.getCooldownTicks(rank) / 20.0)).getString();
        return manaPart + " · " + cdPart;
    }

    /** Custom opaque Xianxia-styled skill popover positioned beside the details panel without ghosting. */
    private void drawSkillPopover(GuiGraphicsExtractor g, AbilitySkill skill, String category,
            int rank, SkillChoiceLayout.Box anchor) {
        int pad = 8;
        int popW = Math.min(256, Math.max(176, width - 20));
        int innerW = popW - pad * 2;
        String skillName = SkillTooltipDescriptions.abilityName(skill);
        String rankTag = Component.translatable("hero.guide.max_rank_tag", skill.maxRank()).getString();
        String cost = skill.isPassive()
                ? Component.translatable("screen.myriad.info.skill_passive_resource").getString()
                : compactSkillMeta(skill, rank);
        var summaryClauses = SkillTextFormatter.splitClauses(SkillTooltipDescriptions.previewSummary(skill));

        var metrics = new ArrayList<SkillTooltipDescriptions.MetricLine>();
        String fieldsKey = "skill.myriad." + skill.getId() + ".hover.fields";
        if (Language.getInstance().has(fieldsKey)) {
            String resolved = AbilityFormulaText.evaluate(
                    SkillTooltipDescriptions.fieldText(skill, fieldsKey, Math.max(1, rank)),
                    Math.max(1, rank), 1, FirstGroupGrowth.baselineSpellPower(), 0);
            for (String row : SkillTextFormatter.splitFieldRows(resolved)) {
                metrics.add(new SkillTooltipDescriptions.MetricLine(SkillTooltipDescriptions.MetricKind.STAT, row, ""));
            }
        }
        metrics.addAll(SkillTooltipDescriptions.previewMetricLines(skill, rank));
        boolean hasDamage = !skill.damageFormulas().isEmpty();
        var limitClauses = SkillTextFormatter.splitClauses(SkillTooltipDescriptions.previewLimit(skill, Math.max(1, rank)));
        String guideTip = Component.translatable("screen.myriad.choose.guide_tip").getString();

        // Pre-measure height
        int h = pad + 18 + 4 + 14 + 5;
        if (summaryClauses.size() <= 1) {
            h += SkillTextFormatter.wrapPlain(font, summaryClauses.isEmpty() ? "" : summaryClauses.getFirst(), innerW).size() * 10;
        } else {
            for (int i = 0; i < summaryClauses.size(); i++) {
                if (i > 0) h += 2;
                h += SkillTextFormatter.wrapPlain(font, summaryClauses.get(i), Math.max(20, innerW - 8)).size() * 10;
            }
        }
        int metricsH = 0;
        if (!metrics.isEmpty()) {
            metricsH = 6;
            for (int i = 0; i < metrics.size(); i++) {
                if (i > 0) metricsH += 2;
                var m = metrics.get(i);
                int mw = Math.max(20, innerW - 8);
                if (m.secondary().isEmpty() || font.width(m.plainText()) <= mw) {
                    metricsH += SkillTextFormatter.wrapPlain(font, m.plainText(), mw).size() * 10;
                } else {
                    metricsH += SkillTextFormatter.wrapPlain(font, m.primary(), mw).size() * 10;
                    metricsH += SkillTextFormatter.wrapPlain(font, m.secondary().replaceFirst("^\\s*·\\s*", ""), Math.max(16, mw - 4)).size() * 10;
                }
            }
            if (hasDamage) metricsH += 11;
            metricsH += 3;
            h += 5 + metricsH;
        }
        int limitH = 0;
        if (!limitClauses.isEmpty()) {
            limitH = 4 + 10;
            for (int i = 0; i < limitClauses.size(); i++) {
                if (i > 0) limitH += 1;
                limitH += SkillTextFormatter.wrapPlain(font, limitClauses.get(i), Math.max(20, innerW - 14)).size() * 10;
            }
            limitH += 3;
            h += 5 + limitH;
        }
        h += 6 + 10 + pad;
        if (!popoverId.equals(skill.getId())) {
            popoverId = skill.getId();
            popoverOffset = 0;
        }
        int footer = 18;
        int visible = Math.min(height - 12, h + footer);
        popoverMax = h + footer - visible;
        if (!minecraft.hasAltDown()) popoverOffset = 0;
        popoverOffset = Math.min(popoverOffset, popoverMax);

        // Place cleanly to the left of the details panel so it never covers the hovered skill list
        var detailsBox = layout.details();
        int px = detailsBox.x() - popW - 6;
        if (px < 6) px = anchor.right() + 6 + popW <= width - 6 ? anchor.right() + 6 : 6;
        px = Math.clamp(px, 6, Math.max(6, width - popW - 6));
        int py = Math.clamp(anchor.y() - 8, 6, Math.max(6, height - visible - 6));
        var box = new SkillChoiceLayout.Box(px, py, popW, visible);
        popover = box;

        g.nextStratum();
        TermHints.occlude(px, py, popW, visible);
        g.fill(px + 2, py + 3, px + popW + 2, py + visible + 3, 0xA802070B);
        SkillChoiceTheme.tooltipPanel(g, box);
        g.fill(px + 2, py + 2, px + popW - 2, py + visible - 2, 0xF609161D);
        g.enableScissor(px + 2, py + 2, px + popW - 2, py + visible - footer);
        int ix = px + pad;
        int cy = py + pad - popoverOffset;
        SkillIcon.drawArtwork(g, font, ix, cy, 16, skill);
        MutableComponent title = Component.literal(skillName)
                .withStyle(Style.EMPTY.withColor(GOLD_BRIGHT).withBold(true))
                .append(Component.literal("  ·  " + category + "（" + rankTag + "）")
                        .withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)));
        if (font.width(title) <= innerW - 21) g.text(font, title, ix + 21, cy + 4, 0xFFFFFFFF);
        else fit(g, skillName + " · " + category, ix + 21, cy + 4, innerW - 21, GOLD_BRIGHT);
        cy += 18;
        g.fill(ix, cy, px + popW - pad, cy + 1, 0x66C6A268);
        cy += 4;

        // Resource bar
        g.fill(ix, cy, ix + innerW, cy + 13, 0x990D222B);
        g.fill(ix, cy, ix + 2, cy + 13, SkillTextFormatter.MANA);
        g.text(font, SkillTextFormatter.formatCostLine(cost), ix + 5, cy + 2, 0xFFFFFFFF);
        cy += 18;

        // Summary
        if (summaryClauses.size() <= 1) {
            for (var line : SkillTextFormatter.wrapFormatted(font,
                    summaryClauses.isEmpty() ? "" : summaryClauses.getFirst(), innerW, SkillTextFormatter.BASE_TEXT)) {
                g.text(font, line, ix, cy, 0xFFFFFFFF);
                cy += 10;
            }
        } else {
            for (int i = 0; i < summaryClauses.size(); i++) {
                if (i > 0) cy += 2;
                g.text(font, Component.literal("▸").withStyle(Style.EMPTY.withColor(GOLD)), ix, cy, GOLD);
                for (var line : SkillTextFormatter.wrapFormatted(font, summaryClauses.get(i),
                        Math.max(20, innerW - 8), SkillTextFormatter.BASE_TEXT)) {
                    g.text(font, line, ix + 8, cy, 0xFFFFFFFF);
                    cy += 10;
                }
            }
        }

        // Metrics panel
        if (!metrics.isEmpty()) {
            cy += 5;
            int mTop = cy;
            g.fill(ix, mTop, ix + innerW, mTop + metricsH, 0xA40D2028);
            g.fill(ix, mTop, ix + innerW, mTop + 1, 0x48588A82);
            g.fill(ix, mTop + metricsH - 1, ix + innerW, mTop + metricsH, 0x48588A82);
            int my = mTop + 4;
            int mw = Math.max(20, innerW - 8);
            for (int i = 0; i < metrics.size(); i++) {
                if (i > 0) my += 2;
                var m = metrics.get(i);
                int accent = switch (m.kind()) {
                    case PHYSICAL -> SkillTextFormatter.PHYSICAL;
                    case MAGIC -> SkillTextFormatter.MAGIC;
                    case TRUE -> SkillTextFormatter.TRUE_DMG;
                    case HEAL -> SkillTextFormatter.HEAL;
                    case SHIELD -> SkillTextFormatter.SHIELD;
                    case TOTAL -> GOLD_BRIGHT;
                    case STAT -> SkillTextFormatter.STAT_ACCENT;
                };
                int rowStart = my;
                if (m.secondary().isEmpty() || font.width(m.plainText()) <= mw) {
                    if (m.secondary().isEmpty()) {
                        for (var line : SkillTextFormatter.wrapFormatted(font, m.primary(), mw, SkillTextFormatter.BASE_TEXT)) {
                            g.text(font, line, ix + 6, my, 0xFFFFFFFF);
                            my += 10;
                        }
                    } else {
                        g.text(font, SkillTextFormatter.formatWithMutedTail(m.primary(), m.secondary(), SkillTextFormatter.BASE_TEXT),
                                ix + 6, my, 0xFFFFFFFF);
                        my += 10;
                    }
                } else {
                    for (var line : SkillTextFormatter.wrapFormatted(font, m.primary(), mw, SkillTextFormatter.BASE_TEXT)) {
                        g.text(font, line, ix + 6, my, 0xFFFFFFFF);
                        my += 10;
                    }
                    String tail = m.secondary().replaceFirst("^\\s*·\\s*", "");
                    for (String line : SkillTextFormatter.wrapPlain(font, tail, Math.max(16, mw - 4))) {
                        g.text(font, Component.literal(line).withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)),
                                ix + 10, my, SkillTextFormatter.MUTED);
                        my += 10;
                    }
                }
                g.fill(ix + 2, rowStart + 1, ix + 4, Math.max(rowStart + 7, my - 2), accent);
            }
            if (hasDamage) {
                my += 1;
                g.text(font, Component.translatable("screen.myriad.hover.pre_mitigation_note")
                                .withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)),
                        ix + 6, my, SkillTextFormatter.MUTED);
            }
            cy = mTop + metricsH;
        }

        // Limits box
        if (!limitClauses.isEmpty()) {
            cy += 5;
            int lTop = cy;
            g.fill(ix, lTop, ix + innerW, lTop + limitH, 0x522B1D0E);
            g.fill(ix, lTop, ix + 2, lTop + limitH, SkillTextFormatter.CAUTION);
            int ly = lTop + 3;
            g.text(font, Component.translatable("screen.myriad.hover.limit_header")
                            .withStyle(Style.EMPTY.withColor(SkillTextFormatter.CAUTION).withBold(true)),
                    ix + 5, ly, SkillTextFormatter.CAUTION);
            ly += 10;
            for (int i = 0; i < limitClauses.size(); i++) {
                if (i > 0) ly += 1;
                g.text(font, Component.literal("·").withStyle(Style.EMPTY.withColor(SkillTextFormatter.CAUTION)),
                        ix + 5, ly, SkillTextFormatter.CAUTION);
                for (var line : SkillTextFormatter.wrapFormatted(font, limitClauses.get(i),
                        Math.max(20, innerW - 14), SkillTextFormatter.CAUTION_TEXT)) {
                    g.text(font, line, ix + 12, ly, 0xFFFFFFFF);
                    ly += 10;
                }
            }
            cy = lTop + limitH;
        }

        cy += 6;
        fit(g, guideTip, ix, cy, innerW, 0xFFAEC8C4);
        g.disableScissor();
        int bottom = py + visible - footer;
        if (popoverMax > 0) {
            int track = visible - footer - 8;
            int thumb = Math.max(6, track * track / (track + popoverMax));
            int top = py + 4 + (track - thumb) * popoverOffset / popoverMax;
            g.fill(px + popW - 5, top, px + popW - 3, top + thumb, GOLD);
        }
        g.fill(ix, bottom, ix + innerW, bottom + 1, 0x667EB7B5);
        fit(g, Component.translatable(popoverMax > 0 ? "myriad.term.scroll" : "myriad.term.hint").getString(),
                ix, bottom + 4, innerW, 0xFFC1DDDE);
    }
    private class PanelButton extends Button {
        private final Face face;
        PanelButton(SkillChoiceLayout.Box b, Component label, OnPress press) {
            super(b.x(), b.y(), b.w(), b.h(), label, press, DEFAULT_NARRATION);
            face = b.equals(layout.confirm()) ? Face.PRIMARY : b.equals(layout.close()) ? Face.ICON
                    : b.equals(layout.previous()) || b.equals(layout.next()) ? Face.COMPACT : Face.SECONDARY;
        }
        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float partial){
            var b = new SkillChoiceLayout.Box(getX(), getY(), getWidth(), getHeight());
            SkillChoiceTheme.panelButton(g, font, b, getMessage().getString(), active, isHovered(), false,
                    0L, face, isFocused());
        }
    }
    private final class RoleCard extends Button {
        private final CharacterType role;
        RoleCard(CharacterType role,SkillChoiceLayout.Box b){
            super(b.x(),b.y(),b.w(),b.h(),Component.translatable(role.nameKey()),button->select(role.getId()),DEFAULT_NARRATION);this.role=role;
            if (font.width(getMessage()) > b.w() - 8) setTooltip(Tooltip.create(getMessage()));
        }
        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float partial){
            var b=new SkillChoiceLayout.Box(getX(),getY(),getWidth(),getHeight());
            boolean selected=role.getId().equals(selectedId),free=browseOnly||available(role.getId());
            tile(g, Face.CARD, b, selected, false, !free, isHovered(), isFocused());
            int size=Math.min(46,b.h()-23),x=b.x()+(b.w()-size)/2,y=b.y()+4;
            if(!CharacterPortrait.draw(g,role,x,y,size,free?1:.38f)){
                plate(g,new SkillChoiceLayout.Box(x,y,size,size),0xFF476773,0xD0152935);
                g.item(new ItemStack(ModItems.initialWeaponItem(role.getId())),x+(size-16)/2,y+(size-16)/2);
            }
            fit(g,Component.translatable(role.nameKey()).getString(),b.x()+4,b.bottom()-14,b.w()-8,free?GOLD:MUTED);
            if(selected||!free)g.text(font,selected?"◆":"×",b.right()-10,b.y()+3,free?JADE:MUTED);
        }
    }
}
