package com.myriad.client.gui.lobby;

import static com.myriad.client.hud.CombatHudOverlay.skillCap;
import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import static com.myriad.client.gui.astral.Astral.*;
import static com.myriad.character.ability.AbilityFormulaText.amount;

/** Read-only hero archive. The same catalog is available before joining a world. */
public final class HeroArchiveScreen extends PanelScreen {
    private static final String[] TABS = {"overview", "skills", "build", "combos", "story", "model", "personal"};
    private static final String[] CATEGORIES = {"passive_a", "passive_b", "regular_a", "regular_b",
            "main_a", "main_b", "ultimate_a", "ultimate_b"};
    private final HeroJournal journal = HeroJournal.get();
    private final HeroFilters filters = new HeroFilters();
    private final HeroStage stage = new HeroStage();
    private final Screen parent;
    private final long openedAtMs = MenuMotion.nowMs();
    private float smoothScroll;
    private long lastFrameMs;
    private QueueStrip queueStrip;
    private final boolean compact;
    private CharacterType hero;
    private int tab, page, pages, skill, rank, preview = -1, slot, branches, attribute, scroll, maximum;
    private int left, right, top, bottom, bodyY, columns, rows, unit, lineHeight, inset;
    private float scale;
    private int u(int pixels) { return Math.round(scale * pixels); }
    private String planName, feedback = "";
    private boolean searchDirty, direct, returning;
    private long feedbackUntil;
    private EditBox search;
    private List<CharacterType> roles;
    private Loadout loadout;
    private SkillDiagram diagram;
    private boolean paused, still;
    private long diagramStart=MenuMotion.nowMs(), pauseAt;
    private int diagramAt, diagramHeight;
    private Component rankLabel;
    private int rankY;
    private boolean wideTabs;
    private PolishButton pauseButton;
    private HeroCatalog.Profile profile;
    private final List<Row> content = new ArrayList<>();
    private record Row(FormattedCharSequence text, int color, int accent, int bg) {
        Row(FormattedCharSequence text, int color) { this(text, color, 0, 0); }
    }

    public HeroArchiveScreen(Screen parent) { this(parent, null); }
    public HeroArchiveScreen(Screen parent, CharacterType selected) {
        super(Component.translatable("lobby.myriad.guide"), PanelAudio.Scene.ARCHIVE);
        this.parent = parent;
        var data = owner();
        compact = data != null || parent instanceof DraftScreen;
        wall = !compact && selected == null;
        direct = !compact && selected != null;
        hero = selected != null ? selected : data != null ? CharacterType.byId(data.characterId()) : null;
        if (hero == null) hero = journal.showcase();
        tab = selected != null || compact ? 1 : 0;
        if (data != null && selected == null) skill = firstCarried(hero, data.skillLevels());
        readPlan(journal.active(hero.getId()));
    }

    static Component label(String key, Object... args) {
        return Component.translatable("archive.myriad." + key, args);
    }
    public boolean inDraft() { return parent instanceof DraftScreen; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() {
        if (!compact && !wall && !direct) returnWall();
        else minecraft.setScreenAndShow(parent);
    }

    private void returnWall() {
        direct = false;
        returning = wall = true;
        refresh();
    }

    void readPlan(int index) {
        slot = index;
        template=-1;
        var plan = journal.plan(hero.getId(), slot);
        planName = plan == null ? label("default", slot + 1).getString() : plan.name();
        branches = plan == null ? 0 : plan.branches();
        attribute = plan == null ? 0 : plan.attribute();
        feedback = "";
    }

    private void refresh() { scroll = 0; smoothScroll = 0f; rebuildWidgets(); }
    private void select(CharacterType role) {
        hero = role;
        restartDemo();
        tier=0;
        storySection=0;
        var data = owner();
        skill = data != null && role.getId().equals(data.characterId()) ? firstCarried(role, data.skillLevels()) : 0;
        preview = -1;
        readPlan(journal.active(role.getId()));
        refresh();
    }
    private void pageBy(int delta) {
        if (!compact && !roles.isEmpty()) select(roles.get(Math.floorMod(page+delta,roles.size())));
    }
    private HallButton action(String id, int x, int y, int w, Component text, boolean primary, Runnable press) {
        return place(id, new HallButton(x, y, w, unit, text, primary, press));
    }
    private boolean wall,stars,used;
    private int tier,storySection,wallPage,wallPages;
    private final int[] filtersByGroup=new int[3];
    private final com.myriad.client.gui.polish.PanelPage<List<com.myriad.client.state.MatchHistory.Game>> history =
            new com.myriad.client.gui.polish.PanelPage<>();
    private List<com.myriad.client.state.MatchHistory.Game> games;
    private boolean unavailable, historyDirty;
    private static Component t(String key,Object... args) { return HeroCatalog.t(key,args); }
    private void loadHistory() {
        if(compact || games!=null || history.loading() || unavailable) return;
        var archive=com.myriad.client.state.MatchResultsStore.archive(minecraft);
        if(archive==null) { games=List.of();return; }
        history.load(archive.read(),minecraft,loaded->{
            games=loaded;
            historyDirty=true;
        },ex->{unavailable=true;historyDirty=true;});
    }
    @Override public void removed() { history.close(); super.removed(); }
    private Component sample(CharacterType role) {
        if(unavailable)return t("fail");
        if(games==null)return t("load");
        long n=games.stream().filter(g->g.self().character().equals(role.getId())).count();
        return n==0?t("none"):t("games",n);
    }
    private List<CharacterType> filtered() {
        return java.util.Arrays.stream(CharacterType.playableValues()).filter(r->HeroCatalog.of(r)
                .matches(r,filters.search,filtersByGroup,stars,used,journal)).toList();
    }
    private void refilter() {wallPage=0;page=0;rebuildWidgets();}
    private void buildWall(){
        int span=Math.min(width-20,Math.round(height*2.1f));
        left=(width-span)/2;right=left+span;
        top=8;
        bottom=height-unit-7;
        int searchW=Math.max(72,span/3), step=(span-searchW-3)/3;
        int controls=top+unit+5;
        search=place("search",ui.search(left,controls,searchW-3,unit,label("search"),filters.search,
                v->{filters.search=v;searchDirty=true;}));
        for(int i=0;i<3;i++){
            int group=i;
            var choices=HeroCatalog.GROUPS.get(i).stream().map(key->key.equals("all")
                    ?t(switch(group){case 0->"role";case 1->"tier";default->"type";}):label(key)).toList();
            place("filter"+i,ui.dropdown(left+searchW+i*step,controls,step-2,unit,choices,filtersByGroup[i],
                    v->{filtersByGroup[group]=v;refilter();}));
        }
        var toggles=controls+unit+3;
        int tw=Math.min(span/3,u(120));
        place("stars",ui.toggle(left,toggles,tw-2,unit,label("favorites"),stars,v->{stars=v;refilter();}));
        place("recency",ui.toggle(left+tw,toggles,tw-2,unit,t("used"),used,v->{used=v;refilter();}));
        place("clear",ui.button(right-tw,toggles,tw,unit,label("reset"),Kind.SECONDARY,()->{
            stars=used=false;java.util.Arrays.fill(filtersByGroup,0);filters.clear();refilter();
        }));
        queueStrip=place("queue",new QueueStrip(right-unit-5,top,Math.min(span/2,u(176)),unit));
        place("close",ui.icon(right-unit,top,unit,Component.translatable("gui.back"),"close",this::onClose));
        bodyY=toggles+unit+6;
        roles=filtered();
        columns=Math.clamp(span/u(96),2,7);
        rows=Math.max(1,(bottom-bodyY-2)/u(76));
        int cell=span/columns, high=(bottom-bodyY-2)/rows;
        int per=columns*rows;
        if (returning) {
            returning = false;
            int position = roles.indexOf(hero);
            if (position >= 0) wallPage = position / per;
        }
        wallPages=Math.max(1,Math.ceilDiv(roles.size(),per));
        wallPage=Math.clamp(wallPage,0,wallPages-1);
        for(int i=0;i<per && wallPage*per+i<roles.size();i++){
            var role=roles.get(wallPage*per+i);
            int x=left+(i%columns)*cell,y=bodyY+(i/columns)*high;
            int w=cell-3,h=high-4;
            var name=Component.translatable(role.nameKey());
            var note=label(AiHeroPool.roleOf(role).name()).copy().append(" · ").append(label(HeroFilters.difficulty(role)));
            boolean favorite=journal.favorite(role.getId());
            var tip = roleTooltip(role, favorite, sample(role));
            var card=place("role."+role.getId(),new HallButton(x,y,w,h,name,role==hero,()->{
                wall=false;tab=0;tier=0;select(role);
            }) {
                @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt){
                    boolean focus=isHoveredOrFocused();
                    if (isHovered() || (isFocused() && minecraft.getLastInputType().isKeyboard())) {
                        int viewport = HeroArchiveScreen.this.width;
                        boolean after = x + w / 2 < viewport / 2;
                        tipWidth = Math.min(212, after ? viewport - x - w - 10 : x - 10);
                        tipLeft = after ? x + w + 4 : x - tipWidth - 4;
                        tipTop = y;
                        wallTip = tip;
                    }
                    backdrop(g,Face.CARD,selected);
                    int side=Math.min(w-6,h-u(28));
                    CharacterPortrait.draw(g,role,x+(w-side)/2,y+3,side,1);
                    if(favorite)g.text(font,"★",x+4,y+5,GOLD);
                    Astral.label(g,name,x+w/2,y+h-u(19),w-6,scale,focus?JADE:WHITE);
                    Astral.label(g,note,x+w/2,y+h-u(7),w-4,scale*.9f,GOLD);
                }
            });
            // HallButton installs its own name tooltip for long titles. Only the anchored card should show.
            card.setTooltip(null);
        }
        place("prev",ui.button(left,bottom,unit*2,unit,Component.literal("‹"),Kind.SECONDARY,()->wallBy(-1))).active=wallPage>0;
        place("next",ui.button(right-unit*2,bottom,unit*2,unit,Component.literal("›"),Kind.SECONDARY,()->wallBy(1))).active=wallPage+1<wallPages;
        int index = roles.indexOf(hero);
        primary(roles.isEmpty() ? "search" : "role." +
                (index >= 0 && index / per == wallPage ? hero : roles.get(wallPage * per)).getId());
    }
    /** Blind pick shares the guide without loading a journal or match history. */
    public static Component pickTooltip(CharacterType role) {
        return roleTooltip(role, false, Component.empty());
    }

    static Component roleTooltip(CharacterType role, boolean favorite, Component history) {
        var name = Component.translatable(role.nameKey()).withStyle(style -> style.withColor(GOLD).withBold(true));
        var roleName = label(AiHeroPool.roleOf(role).name()).copy().withStyle(style -> style.withColor(JADE));
        var difficulty = label(HeroFilters.difficulty(role)).copy().withStyle(style -> style.withColor(SkillTextFormatter.NUMBER));
        var roleLine = label("role", roleName, difficulty).copy().withStyle(style -> style.withColor(SkillTextFormatter.SUBTLE_TEXT));
        var tip = Component.empty().append(name).append(favorite ? Component.literal(" ★").withColor(GOLD) : Component.empty())
                .append("\n").append(roleLine)
                .append("\n").append(label("hoverDamage", SkillTextFormatter.format(HeroCatalog.damage(role).getString(), JADE)).copy()
                        .withColor(SkillTextFormatter.SUBTLE_TEXT));
        tip.append("\n").append(t("focus").copy().withColor(SkillTextFormatter.SUBTLE_TEXT));
        for (int axis : HeroCatalog.of(role).highlights()) {
            tip.append(Component.literal(" · ").withColor(MUTED))
                    .append(t(HeroCatalog.AXES.get(axis)).copy().withColor(JADE));
        }
        if (!history.getString().isBlank()) tip.append("\n").append(history.copy().withColor(MUTED));
        return tip;
    }

    private Component wallTip;
    private int tipLeft, tipTop, tipWidth;
    private void drawWallTip(GuiGraphicsExtractor g) {
        if (wallTip == null) return;
        g.nextStratum();
        var lines = font.split(wallTip, tipWidth - 12);
        int count = Math.min(lines.size(), Math.max(1, (bottom - bodyY - 16) / 11));
        int height = count * 11 + 12;
        int y = Math.clamp(tipTop, bodyY, Math.max(bodyY, bottom - height - 2));
        com.myriad.client.hud.TermHints.occlude(tipLeft, y, tipWidth, height);
        g.fill(tipLeft, y, tipLeft + tipWidth, y + height, 0xFC071624);
        g.outline(tipLeft, y, tipWidth, height, 0xFF9F8556);
        for (int i = 0; i < count; i++) g.text(font, lines.get(i), tipLeft + 6, y + 6 + i * 11, WHITE);
        if (count < lines.size()) g.text(font, "…", tipLeft + tipWidth - 12, y + height - 10, GOLD);
    }
    private void wallBy(int by){
        int next=Math.clamp(wallPage+by,0,wallPages-1);
        if(next!=wallPage){wallPage=next;rebuildWidgets();}
    }
    private void personal(){
        lines(sample(hero),GOLD);
        if(games==null)return;
        for(var g:games) if (g.self().character().equals(hero.getId())) {
            var r=g.self();
            lines(Component.literal(g.date()+" · "+g.report().arena()+" · ")
                    .append(Component.translatable("myriad.profile."+(g.sheet().hasAi()?"ai":"human")))
                    .append(" · "+r.kills()+" / "+r.deaths()+" / "+r.assists()),WHITE);
        }
    }

    @Override protected void buildPanel() {
        scale = Math.clamp(Math.min(width / 658f, height / 380f), 1f, 2.5f);
        unit = u(18);
        lineHeight = u(14);
        inset = u(12);
        loadHistory();
        if (wall) {buildWall();return;}
        top = u(32);
        bottom = height - 10;
        left = Math.max(112, Math.min(Math.round(height * .47f), width / 3)) + 12;
        right = width - 12;
        int rail = left - 24;
        search=null;
        roles=compact?List.of(hero):filtered();
        page=Math.max(0,roles.indexOf(hero));pages=Math.max(1,roles.size());
        if(!compact){
            for(int step:new int[]{-1,1}){
                boolean prev=step<0;
                var nav=place(prev?"previous":"next",ui.button(prev?12:left-12-unit,bottom-unit-5,unit,unit,
                        Component.literal(prev?"‹":"›"),Kind.SECONDARY,()->pageBy(step)));
                nav.active=roles.size()>1;
                nav.setTooltip(Tooltip.create(label(prev?"previousHero":"nextHero")));
            }
        }
        action("back", width - u(59), 7, u(49), Component.translatable("gui.back"), false, this::onClose);
        if (compact) {
            action("mine", width - u(130), 7, u(68), label("mine"), false, () -> {
                var current = owner();
                if (current == null) return;
                tab = 1;
                select(CharacterType.byId(current.characterId()));
            }).active = owner() != null;
        } else {
            action("favorite", width - u(84), 7, u(22), Component.literal(journal.favorite(hero.getId()) ? "★" : "☆"),
                    journal.favorite(hero.getId()), () -> {
                        feedback = !journal.toggle(hero.getId()) ? "error"
                                : journal.favorite(hero.getId()) ? "starAdded" : "starRemoved";
                        feedbackUntil = MenuMotion.nowMs() + 2400;
                        rebuildWidgets();
                    }).setTooltip(Tooltip.create(label("favorite")));
        }
        if (!compact && (parent instanceof LobbyScreen || parent instanceof TrainingConsole) && LobbyClient.snapshot() != null && !LobbyClient.snapshot().participant()) {
            var trainLabel = Component.translatable("lobby.myriad.train");
            action("train", width - u(160), 7, u(73), font.width(trainLabel) > 55 ? t("tryHero") : trainLabel, false, () -> {
                var current = LobbyClient.snapshot();
                if (current == null || current.participant()) return;
                SkillKeyGuide.before(this, () -> {
                    if (LobbyClient.snapshot()==null||LobbyClient.snapshot().queueToken()!=current.queueToken())return;
                    LobbyClient.send("train",hero.getId());
                    minecraft.gui.setScreen(parent);
                });
            });
        }
        int available = bottom - top - (compact ? 6 : unit + 12) - unit - 12;
        profile = HeroCatalog.Profile.fit((int)((left - 22) / scale), (int)(available / scale) - 46);
        navigation(rail);
        bodyY = top + unit + inset;
        content.clear();
        pauseButton = null;
        diagram = null;
        diagramHeight = 0;
        loadout = compact ? readLoadout() : null;
        switch (tab) {
            case 0 -> overview();
            case 1 -> skills();
            case 2 -> build();
            case 3 -> combos();
            case 4 -> story();
            case 6 -> personal();
            case 5 -> {
                action("rotateLeft", left + 7, bottom - unit - 6, unit + 10, Component.literal("‹"), false, () -> stage.yaw -= 30);
                action("rotateRight", right - unit - 17, bottom - unit - 6, unit + 10, Component.literal("›"), false, () -> stage.yaw += 30);
                action("pose", left + unit + 21, bottom - unit - 6, right - left - 42 - 2 * unit, label("pose"), false, () -> stage.play(false));
            }
        }
        int queueRight = width - u(compact ? 134 : parent instanceof LobbyScreen || parent instanceof TrainingConsole ? 164 : 88);
        primary("tab"+tab);
        queueStrip = place("queue", new QueueStrip(queueRight, 7, Math.min(u(176), Math.max(72, queueRight / 2)), unit));
        maximum = Math.max(0, content.size() * lineHeight + diagramHeight - (bottom - bodyY - 8));
        scroll = Math.min(scroll, maximum);
    }
    private void navigation(int rail) {
        int count = compact ? 2 : TABS.length;
        int w = (right - left - 6) / count;
        wideTabs = false;
        for (int i = 0; i < count; i++)
            if (font.width(label(TABS[i])) > w - 12) wideTabs = true;
        int x = left + 4;
        if (!compact && !wideTabs)
            place("wall", ui.button(12, top + 6, rail, unit, t("wall"), Kind.TAB, this::returnWall));
        if (wideTabs) x = 10;
        int first = wideTabs && !compact ? -1 : 0;
        int required = 0;
        for (int i = first; i < count; i++) required += font.width(i < 0 ? t("wall") : label(TABS[i])) + 10;
        for (int i = first; i < count; i++) {
            int target = i;
            var caption = i < 0 ? t("wall") : label(TABS[i]);
            int natural = font.width(caption) + 10;
            int slot = wideTabs ? (width - 10 - x) * natural / required : w;
            Runnable press = i < 0 ? this::returnWall : () -> {
                if (target == 1 && tab != target) restartDemo();
                tab = target;
                refresh();
            };
            place(i < 0 ? "wall" : "tab"+i, ui.button(x, top + 5, slot-2, unit, caption, Kind.TAB, press)
                    .selected(i == tab).fitLabel());
            x += slot;
            required -= natural;
        }
    }

    private void lines(Component text, int color) {
        if (color == WHITE && text.getString().length() >= 16) {
            richLines(text.getString(), SkillTextFormatter.BASE_TEXT, 0, 0, true);
            return;
        }
        var styled = color == GOLD ? Astral.heading(text) : Astral.body(text);
        for (var row : font.split(styled, Math.max(32, (int) ((right - left - inset * 3) / scale))))
            content.add(new Row(row, color));
    }
    private void richLines(String text, int baseColor, int accent, int bg, boolean bullet) {
        if (text == null || text.isBlank()) return;
        int maxW = Math.max(32, (int) ((right - left - inset * 3) / scale) - (accent != 0 ? 8 : 0));
        var clauses = bullet ? SkillTextFormatter.splitClauses(text) : List.of(text.trim());
        for (String clause : clauses) {
            var prefix = clauses.size() > 1 ? "▸ " : "";
            for (var row : SkillTextFormatter.wrapFormatted(font, prefix + clause, maxW, baseColor))
                content.add(new Row(row, 0xFFFFFFFF, accent, bg));
        }
    }
    private void story() {
        String id = hero.getId();
        var lang = Language.getInstance();
        int step = (right - left - 16) / 4;
        String[] sectionKeys = {"storyAll", "storyBio", "storyCraft", "storyAnecdote"};
        for (int i = 0; i < 4; i++) {
            int target = i;
            place("storySec" + i, ui.button(left + 8 + i * step, bodyY, step - 2, unit,
                    label(sectionKeys[i]), Kind.SECONDARY, () -> { storySection = target; refresh(); }))
                    .selected(storySection == i).fitLabel();
        }
        bodyY += unit + u(6);
        lines(Component.translatable(hero.nameKey()), GOLD);
        if (lang.has("archive.myriad.story." + id + ".origin"))
            lines(label("storyOrigin", label("story." + id + ".origin")), JADE);
        if (lang.has("archive.myriad.story." + id + ".weapon"))
            lines(label("storyWeapon", label("story." + id + ".weapon")), JADE);
        if (storySection == 0 && lang.has("archive.myriad.story." + id + ".quote")) {
            storyGap();
            storyBlock(label("story." + id + ".quote").getString(), GOLD, GOLD, 0x990C1D2A);
        }
        if (storySection == 0 || storySection == 1) {
            storyGap();
            lines(label("storyBio"), GOLD);
            storyParagraphs(label("story." + id).getString());
        }
        if ((storySection == 0 || storySection == 2) && lang.has("archive.myriad.story." + id + ".craft")) {
            storyGap();
            lines(label("storyCraft"), GOLD);
            storyParagraphs(label("story." + id + ".craft").getString());
        }
        if ((storySection == 0 || storySection == 3) && lang.has("archive.myriad.story." + id + ".anecdote")) {
            storyGap();
            lines(label("storyAnecdote"), GOLD);
            storyParagraphs(label("story." + id + ".anecdote").getString());
        }
    }

    private void storyGap() {
        content.add(new Row(FormattedCharSequence.EMPTY, WHITE));
    }

    private int storyWidth() {
        return Math.min(310, Math.max(32, (int) ((right - left - inset * 3) / scale) - 10));
    }

    private void storyBlock(String text, int color, int accent, int bg) {
        if (text == null || text.isBlank()) return;
        for (String line : SkillTextFormatter.wrapPlain(font, text.trim(), storyWidth()))
            content.add(new Row(Astral.body(Component.literal(line)).getVisualOrderText(), color, accent, bg));
    }

    private void storyParagraphs(String text) {
        if (text == null || text.isBlank()) return;
        int maxW = storyWidth();
        String[] paragraphs = text.split("\\n+");
        for (int i = 0; i < paragraphs.length; i++) {
            String p = paragraphs[i].trim();
            if (p.isEmpty()) continue;
            for (String line : SkillTextFormatter.wrapPlain(font, p, maxW))
                content.add(new Row(formatStoryParagraph(line).getVisualOrderText(), 0xFFFFFFFF, 0x774F7A94, 0x520B1A28));
            if (i + 1 < paragraphs.length) storyGap();
        }
    }

    private static Component formatStoryParagraph(String paragraph) {
        int baseColor = 0xFFE4ECF4;
        int highlightColor = 0xFFF4D58D;
        var out = Component.empty();
        int i = 0, n = paragraph.length();
        while (i < n) {
            int open = paragraph.indexOf('「', i);
            if (open < 0) {
                out.append(Component.literal(paragraph.substring(i)).withColor(baseColor));
                break;
            }
            if (open > i) out.append(Component.literal(paragraph.substring(i, open)).withColor(baseColor));
            int close = paragraph.indexOf('」', open + 1);
            if (close < 0) {
                out.append(Component.literal(paragraph.substring(open)).withColor(baseColor));
                break;
            }
            out.append(Component.literal(paragraph.substring(open, close + 1)).withColor(highlightColor));
            i = close + 1;
        }
        return Astral.body(out);
    }

    private void overview() {
        lines(Component.translatable(hero.nameKey()), GOLD);
        var position = label(AiHeroPool.roleOf(hero).name());
        var difficulty = label(HeroFilters.difficulty(hero));
        var roleLine = label("role", position, difficulty);
        if (font.width(roleLine) * scale <= right - left - inset * 3) lines(roleLine, JADE);
        else {
            lines(Component.translatable("myriad.ui.hero_role", position), JADE);
            lines(Component.translatable("myriad.ui.hero_difficulty", difficulty), JADE);
        }
        int step=(right-left-16)/3;
        for(int i=0;i<3;i++) {
            int target=i;
            place("level"+i,ui.button(left+8+i*step,bodyY,step-2,unit,
                    t(i==0?"welcome":i==1?"mechanics":"advanced"),Kind.SECONDARY,()->{tier=target;refresh();})).selected(tier==i).fitLabel();
        }
        bodyY+=unit+u(6);
        String id = hero.getId();
        if (tier == 0) {
            richLines(t("entry." + id).getString(), SkillTextFormatter.BASE_TEXT, GOLD, 0x990C1D2A, true);
        } else {
            lines(tier == 1 ? Component.translatable("hero.guide." + id) : t("timing." + id), WHITE);
        }
        var catalog = HeroCatalog.of(hero);
        for (int axis : catalog.highlights()) richLines(catalog.evidence(hero, axis).getString(), JADE, 0, 0, false);
        for (int level : new int[]{1, 20}) {
            var stats = FirstGroupGrowth.innateStats(hero, level);
            lines(label("stats", level, amount(FirstGroupGrowth.health(hero.getId(), level)),
                    amount(FirstGroupGrowth.maxMana(hero, level))), GOLD);
            lines(Component.translatable("screen.myriad.g1.hero_stat_ad_ap", amount(stats.physicalAttack()),
                    amount(stats.spellPower())), WHITE);
            lines(Component.translatable("screen.myriad.g1.hero_stat_def_mr", amount(stats.physicalDefense()),
                    amount(stats.magicResistance())), WHITE);
            lines(Component.translatable("screen.myriad.g1.hero_stat_as", amount(stats.attackSpeed())), WHITE);
        }
    }

    private static PlayerDataPayload owner() {
        var data = ClientDataHolder.currentPlayerSnapshot(Minecraft.getInstance());
        return data != null && (LobbyClient.snapshot()==null || !LobbyClient.snapshot().training()) && data.modEnabled() && (data.combatActive() || data.combatPreparing())
                && FirstGroupSkills.active(data.characterId()) ? data : null;
    }

    // Only the inputs to static descriptions matter. Ignore health, cooldowns and other per-tick changes.
    private record Loadout(String id, Map<String, Integer> levels, int level, double attack, double power,
                           int wisdom, boolean drawn, boolean recast) {}

    private Loadout readLoadout() {
        var data = owner();
        if (data == null) return null;
        var buffs = data.buffs();
        return new Loadout(data.characterId(), data.skillLevels(), data.level(),
                data.attrs().getOrDefault(ModAttributes.PHYSICAL_ATTACK.value().getDescriptionId(), Double.NaN),
                data.attrs().getOrDefault(ModAttributes.SPELL_POWER.value().getDescriptionId(), Double.NaN),
                buffs.getOrDefault("g1_attribute_wisdom", 0), buffs.getOrDefault("g1_shuo_drawn", 0) > 0,
                buffs.getOrDefault(FirstGroupSkills.node(hero.getId(), skill).getId() + "_recast", 0) > 0);
    }

    enum Status {
        CANDIDATE, CARRIED, FREE, LOCKED;

        boolean carried() { return this == CARRIED || this == FREE; }
    }

    static Status status(AbilitySkill a, Map<String, Integer> levels) {
        if (levels == null) return Status.CANDIDATE;
        if (levels.getOrDefault(a.getId(), 0) > 0) return Status.CARRIED;
        if (a.baseAvailable()) return Status.FREE;
        int other = FirstGroupSkills.opposite(a.index());
        return other >= 0 && levels.getOrDefault(FirstGroupSkills.node(a.role(), other).getId(), 0) > 0
                ? Status.LOCKED : Status.CANDIDATE;
    }

    static int firstCarried(CharacterType role, Map<String, Integer> levels) {
        var skills = FirstGroupSkills.candidates(role.getId());
        for (var a : skills) if (!a.isPassive() && status(a, levels) == Status.CARRIED) return a.index();
        for (var a : skills) if (status(a, levels).carried()) return a.index();
        return 2;
    }

    private void restartDemo() {
        paused = false;
        diagramStart = MenuMotion.nowMs();
    }

    private void showSkill(int index) {
        skill = index;
        restartDemo();
        preview = -1;
        refresh();
    }

    private Component statusLabel(AbilitySkill a, Status status, int paid) {
        return switch (status) {
            case CARRIED -> label("equipped", paid);
            case FREE -> Component.translatable("screen.myriad.rivet.anchor_rank", paid, a.maxRank());
            case LOCKED -> label("otherBranch", SkillTooltipDescriptions.abilityName(
                    FirstGroupSkills.node(a.role(), FirstGroupSkills.opposite(a.index()))));
            case CANDIDATE -> label("candidate");
        };
    }

    private void skills() {
        var candidates = FirstGroupSkills.candidates(hero.getId());
        int gap = u(4);
        int w = Math.min(u(compact ? 36 : 48), (right - left - 12 - gap * 3) / 8);
        int start = (right + left - 8 * w - gap * 3) / 2;
        var levels = loadout != null && loadout.id().equals(hero.getId()) ? loadout.levels() : null;
        for (var ability : candidates) {
            int idx = ability.index(), x = start + idx * w + (idx / 2) * gap, y = bodyY;
            String cap = skillCap(ability.slot()) + (FirstGroupSkills.opposite(idx) < 0 ? "" : (idx % 2 == 0 ? "·A" : "·B"));
            var state = status(ability, levels);
            boolean carried = state.carried();
            var desc = Component.translatable("screen.myriad.choose." + CATEGORIES[idx]).append(" · ")
                    .append(SkillTooltipDescriptions.abilityName(ability));
            if (levels != null) desc.append("\n").append(statusLabel(ability, state, levels.getOrDefault(ability.getId(), 0)));
            desc.append("\n").append(label("browseKey", idx + 1));
            var button = place("skill"+idx, new HallButton(x, y, w - 1, w + u(11), desc, idx == skill, () -> showSkill(idx)) {
                @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
                    backdrop(g,Face.SLOT,selected);
                    SkillIcon.drawArtwork(g, font, x + 2, y + 2, w - 5, ability);
                    if (state == Status.LOCKED) g.fill(x + 1, y + 1, x + w - 2, y + w - 1, 0xA50A1221);
                    if (carried || state == Status.LOCKED) {
                        g.fill(x + 1, y + 1, x + u(11), y + u(11), INK);
                        Astral.label(g, Component.literal(carried ? "✓" : "×"), x + u(6), y + u(6),
                                u(9), scale, carried ? JADE : MUTED);
                    }
                    Astral.label(g, Component.literal(cap), x + w / 2, y + w + u(5), w - 3, scale,
                            selected ? GOLD : carried ? JADE : WHITE);
                }
            });
            button.setTooltip(Tooltip.create(desc));
            button.setTooltipDelay(java.time.Duration.ofMillis(480));
        }
        boolean shortPanel = height < 280;
        bodyY += w + u(shortPanel ? 12 : 14);
        var a = candidates.get(skill);
        var state = status(a, levels);
        boolean carried = state.carried();
        int min = a.baseAvailable() ? 0 : 1;
        int paid = levels == null ? 0 : levels.getOrDefault(a.getId(), 0);
        rank = Math.clamp(preview < 0 ? paid : preview, min, a.maxRank());
        boolean current = carried && preview < 0 && Double.isFinite(loadout.attack()) && Double.isFinite(loadout.power());
        int mid = (left + right) / 2;
        action("rankMinus", mid - u(74), bodyY, unit, Component.literal("−"), false,
                () -> { preview = rank - 1; refresh(); }).active = rank > min;
        action("rankPlus", mid + u(56), bodyY, unit, Component.literal("+"), false,
                () -> { preview = rank + 1; refresh(); }).active = rank < a.maxRank();
        rankY = bodyY + unit / 2;
        rankLabel = label(current ? "currentRank" : "rank", rank);
        if (carried && preview >= 0) {
            rankLabel = null;
            action("rankReset", mid - u(54), bodyY, u(108), label("resetRank", rank, paid), false, () -> showSkill(skill));
        }
        bodyY += unit + u(shortPanel ? 3 : 6);
        diagram = SkillDiagram.layout(font, (int) ((right - left - inset * 2) / scale), a.getId());
        if(!compact){
            int gapX=(right-left-12)/4;
            boolean motion=diagram != null && !MenuMotion.reducedMotion() && !PageArt.lightweight();
            place("compare",ui.button(left+6,bodyY,gapX-2,unit,SkillComparison.t("compare"),Kind.PRIMARY,
                    ()->minecraft.gui.setScreen(new SkillComparison(this,hero,skill,rank))).fitLabel());
            pauseButton=place("pause",ui.button(left+6+gapX,bodyY,gapX-2,unit,SkillComparison.t(paused?"resume":"pause"),Kind.SECONDARY,()->{
                long now=MenuMotion.nowMs();
                if(paused)diagramStart+=now-pauseAt;else pauseAt=now;
                paused=!paused;rebuildWidgets();
            }).fitLabel());
            pauseButton.active=motion && !still && !demoFinished();
            place("replay",ui.button(left+6+gapX*2,bodyY,gapX-2,unit,SkillComparison.t("replay"),Kind.SECONDARY,()->{
                restartDemo();still=false;refresh();
            }).fitLabel()).active=motion;
            place("static",ui.button(left+6+gapX*3,bodyY,gapX-2,unit,SkillComparison.t("still"),Kind.SECONDARY,()->{
                still=!still;restartDemo();refresh();
            }).selected(still || !motion).fitLabel()).active=motion;
            bodyY+=unit+u(shortPanel ? 3 : 4);
        }
        var category = Component.translatable("screen.myriad.choose." + CATEGORIES[skill]);
        lines(label("skill", category, SkillTooltipDescriptions.abilityName(a), rank, a.maxRank()), GOLD);
        if (levels != null) lines(statusLabel(a, state, paid), state == Status.LOCKED ? MUTED : JADE);
        else if (compact && loadout == null) lines(Component.translatable("screen.myriad.choose.syncing"), MUTED);

        if (diagram != null) {
            diagramAt = content.size();
            diagramHeight = u(diagram.height());
        }
        var ruleLine = label(FirstGroupSkills.opposite(skill) < 0 ? "both" : "exclusive").copy();
        if (a.isPassive()) ruleLine.append("  ·  ").append(SkillComparison.t("passive", 1 + 3 * (rank - 1)));
        lines(ruleLine, JADE);
        richLines(SkillComparison.t("use", SkillTooltipDescriptions.previewSummary(a)).getString(),
                SkillTextFormatter.BASE_TEXT, GOLD, 0x990C1D2A, true);
        for (var resource : costs(a, rank)) {
            var formatted = SkillTextFormatter.formatCostLine(resource.text().getString());
            for (var row : font.split(formatted, Math.max(32, (int) ((right - left - inset * 3) / scale) - 8)))
                content.add(new Row(row, 0xFFFFFFFF, SkillTextFormatter.MANA, 0xAD0D222E));
        }
        fieldRich(a, "fields", current, SkillTextFormatter.STAT_ACCENT, SkillTextFormatter.STAT_ACCENT, 0x990C1D2A);
        if (current) {
            for (var line : SkillTooltipDescriptions.describeLines(a, rank))
                richLines(line, SkillTextFormatter.BASE_TEXT, 0, 0, true);
        } else {
            richLines(SkillTooltipDescriptions.previewMechanicsText(a, rank), SkillTextFormatter.BASE_TEXT, 0, 0, true);
            for (var metric : SkillTooltipDescriptions.previewMetricLines(a, rank)) {
                int accent = com.myriad.client.gui.choice.StructuredDetailView.metricAccent(metric.kind());
                int base = com.myriad.client.gui.choice.StructuredDetailView.metricBaseColor(metric.kind());
                var comp = SkillTextFormatter.formatWithMutedTail(metric.primary(), metric.secondary(), base);
                for (var row : font.split(comp, Math.max(32, (int) ((right - left - inset * 3) / scale) - 8)))
                    content.add(new Row(row, 0xFFFFFFFF, accent, 0xAA0D1E2B));
            }
        }
        if(!compact){
            lines(SkillComparison.t("timing",t("timing."+hero.getId())),JADE);
            if(!SkillTooltipDescriptions.previewLimit(a,rank).isBlank())lines(SkillComparison.t("limits"),0xffffa595);
        }
        fieldRich(a, "limit", current, SkillTextFormatter.CAUTION_TEXT, SkillTextFormatter.CAUTION, 0x522E1E0F);
        lines(current ? label("matchBasis", loadout.level()) : label("basis"), MUTED);
    }

    record Cost(String bodyKey, float mana, int cooldownTicks) {
        Component text() {
            Component amounts = label("resource", amount(mana), amount(cooldownTicks / 20.0));
            return bodyKey.isEmpty() ? amounts : label(bodyKey, amounts);
        }
    }

    static List<Cost> costs(AbilitySkill skill, int rank) {
        if (skill.isPassive()) return List.of();
        if (CharacterType.HUZUO.getId().equals(skill.role()) && skill.index() >= 2 && skill.index() < 6) {
            // Both bodies share a skill id, but an archive preview cannot assume which body will cast.
            int slot = skill.index();
            return List.of(new Cost("zuoCost", TwinRules.cost(slot, false), skill.getCooldownTicks(rank)),
                    new Cost("weiCost", TwinRules.cost(slot, true), TwinRules.weiCooldown(slot, rank)));
        }
        return List.of(new Cost("", skill.manaCost(rank), skill.getCooldownTicks(rank)));
    }

    private void fieldRich(AbilitySkill a, String suffix, boolean current, int baseColor, int accent, int bg) {
        String key = "skill.myriad." + a.getId() + ".hover." + suffix;
        if (!Language.getInstance().has(key)) return;
        String value = AbilityFormulaText.evaluate(SkillTooltipDescriptions.fieldText(a, key, rank), rank,
                current ? loadout.level() : 1, current ? loadout.power() : FirstGroupGrowth.baselineSpellPower(),
                current ? FirstGroupGrowth.bonusPhysicalAttack(hero, loadout.attack()) : 0);
        if (!value.isBlank()) richLines(value, baseColor, accent, bg, suffix.equals("limit"));
    }

    private int template=-1;
    private void combos(){
        String id=hero.getId();
        lines(t("entry."+id),GOLD);
        int n=0;
        for(String sequence:HeroPlans.guide(id).routes().split(" ")){
            var steps=new ArrayList<String>();
            int gate=1;
            for(char c:sequence.toCharArray()){
                int i=c-'0';
                steps.add(HeroPlans.skill(id,i));
                if(i>=6)gate=4;
            }
            lines(HeroPlans.t("combo",++n,Math.max(gate,steps.size()),String.join(" → ",steps)),JADE);
            for(char c:sequence.toCharArray()){
                var a=FirstGroupSkills.node(id,c-'0');
                var flow=Component.translatable(SkillDiagram.key(a.getId())).getString().replace("|"," → ");
                lines(Component.literal(SkillTooltipDescriptions.abilityName(a)+" · "+flow),MUTED);
            }
        }
        lines(t("timing."+id),GOLD);
        lines(HeroPlans.t("counter",HeroPlans.t("counter."+id)),WHITE);
        lines(HeroPlans.t("team",HeroPlans.t("team."+id)),JADE);
        lines(HeroPlans.t("retry"),MUTED);
    }
    private void build() {
        String id=hero.getId();
        int x=left+7,w=right-left-14,third=w/3;
        for(int i=0;i<3;i++){
            int style=i;
            place("style"+i,ui.button(x+third*i,bodyY,third-2,unit,HeroPlans.t("style"+i),Kind.TAB,()->{
                template=style;refresh();
            }).selected(template==i));
        }
        bodyY+=unit+3;
        var saved=journal.plan(id,slot);
        var plan=template>=0?HeroPlans.official(id,template):saved==null?new HeroJournal.Plan(planName,branches,attribute):saved;
        place("slots",ui.dropdown(x,bodyY,w/2-2,unit,java.util.stream.IntStream.range(0,HeroJournal.SLOTS).mapToObj(i->{
            var p=journal.plan(id,i);
            return Component.literal((journal.active(id)==i?"◆ ":"")+(p!=null&&p.starred()?"★ ":"")+(i+1)+"  "+(p==null?"—":p.name()));
        }).toList(),slot,i->{template=-1;readPlan(i);refresh();}));
        place("editor",ui.button(x+w/2+2,bodyY,w/2-2,unit,HeroPlans.t("editor"),Kind.PRIMARY,
                ()->minecraft.gui.setScreen(new PlanEditor(this,id,slot,plan))));
        bodyY+=unit+5;
        lines(Component.literal(plan.name()),GOLD);
        if(template>=0)lines(HeroPlans.t("why"+template,t("entry."+id)),WHITE);
        for(int category:new int[]{-1,2,3})lines(Component.literal(HeroPlans.skill(id,plan.index(category))),JADE);
        lines(HeroPlans.t("priority",HeroPlans.attr(plan.attribute()),HeroPlans.attr(plan.secondary()),
                HeroPlans.spec(plan.attribute(),plan.spec()),HeroPlans.supply(plan.supply())),WHITE);
        var route=HeroPlans.route(id,plan);
        for(int start=1;start<route.size();start+=5){
            var names=new ArrayList<String>();
            for(int k=start;k<start+5;k++)names.add(SkillTooltipDescriptions.abilityName(FirstGroupSkills.byId(route.get(k))));
            lines(Component.literal("Lv." +start+"–"+(start+4)+"   "+String.join(" → ",names)),JADE);
        }
        if (plan.advanced() != null) {
            var sequence = plan.advanced();
            for (int group = 1; group <= 2; group++) {
                var section = group == 1 ? sequence.purchases() : sequence.cycle();
                if (section.isEmpty()) continue;
                lines(HeroPlans.t("steps" + group), GOLD);
                var row = new ArrayList<String>();
                for (int i = 0; i < section.length(); i++) {
                    row.add(HeroPlans.attr(section.charAt(i) - '0').getString());
                    if (row.size() == 4 || i + 1 == section.length()) {
                        lines(Component.literal(String.join(" → ", row)), JADE);
                        row.clear();
                    }
                }
            }
            for (int i = 0; i < 5; i++) if (sequence.choice(i) > 0)
                lines(HeroPlans.attr(i).copy().append(" · ").append(HeroPlans.spec(i, sequence.choice(i))), GOLD);
        }
        if(!plan.memo().isBlank())lines(Component.literal(plan.memo()),WHITE);
        lines(label("plan"),MUTED);
    }
    private boolean demoFinished() {
        return !paused && MenuMotion.nowMs() - diagramStart >= SkillDiagram.DURATION_MS;
    }

    @Override public void tick() {
        if (pauseButton != null && demoFinished()) pauseButton.active = false;
        queueStrip.refresh();
        // The history future may already be complete inside init. Never rebuild recursively.
        if(historyDirty){
            historyDirty=false;
            if(wall || tab==6)rebuildWidgets();
        }
        if (searchDirty) {
            searchDirty = false;
            refilter();
        } else if (compact && !Objects.equals(loadout, readLoadout())) {
            // Discard stale marks on a dimension change, reconnect or missing heartbeat.
            rebuildWidgets();
        }
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (wall) {
            if (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN) {
                wallBy(event.key() == InputConstants.KEY_PAGEUP ? -1 : 1);
                return true;
            }
            if (search.isFocused() && (event.key() == InputConstants.KEY_RETURN
                    || event.key() == InputConstants.KEY_NUMPADENTER)) {
                if (searchDirty) { searchDirty = false; refilter(); }
                if (roles.size() == 1) {
                    wall = false;
                    tab = 0;
                    select(roles.getFirst());
                } else if (!roles.isEmpty()) focusAction("role." + roles.get(wallPage * columns * rows).getId());
                return true;
            }
            return super.keyPressed(event);
        }
        if (event.key() == InputConstants.KEY_LEFT || event.key() == InputConstants.KEY_RIGHT) {
            String focused = focusedAction();
            int step = event.key() == InputConstants.KEY_LEFT ? -1 : 1;
            if (focused != null && focused.startsWith("tab"))
                return focusAction("tab" + Math.floorMod(Integer.parseInt(focused.substring(3)) + step, compact ? 2 : TABS.length));
            if (focused != null && focused.startsWith("skill"))
                return focusAction("skill" + Math.floorMod(Integer.parseInt(focused.substring(5)) + step, CATEGORIES.length));
        }
        if (tab != 2 || !compact) {
            if (!compact && (event.key()==InputConstants.KEY_LEFT || event.key()==InputConstants.KEY_RIGHT)) {
                pageBy(event.key()==InputConstants.KEY_LEFT?-1:1);
                return true;
            }
            int digit = event.key() - InputConstants.KEY_1;
            if (tab == 1 && digit >= 0 && digit < CATEGORIES.length) {
                showSkill(digit);
                return true;
            }
            if (maximum > 0 && (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN)) {
                int step = Math.max(lineHeight, bottom - bodyY - 8 - lineHeight);
                scroll = Math.clamp(scroll + (event.key() == InputConstants.KEY_PAGEUP ? -step : step), 0, maximum);
                return true;
            }
        }
        return super.keyPressed(event);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!wall && tab == 5 && event.x() >= left && event.y() > bodyY && event.y() < bottom - unit - 6) {
            stage.yaw += dx * 2;
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0) return super.mouseScrolled(x, y, dx, dy);
        if(wall)wallBy(dy>0?-1:1);
        else if (x < left) pageBy(dy > 0 ? -1 : 1);
        else scroll = Math.clamp(scroll - (int) Math.round(dy * lineHeight * 2), 0, maximum);
        return true;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        long nowMs = MenuMotion.nowMs();
        float dt = lastFrameMs == 0L ? 0.016f : Math.clamp((nowMs - lastFrameMs) / 1000f, 0.001f, 0.1f);
        lastFrameMs = nowMs;
        if (MenuMotion.reducedMotion()) smoothScroll = scroll;
        else {
            smoothScroll += (scroll - smoothScroll) * Math.min(1f, dt * 16f);
            if (Math.abs(smoothScroll - scroll) < 0.35f) smoothScroll = scroll;
        }
        art.draw(g,width,height,PageArt.Theme.ARCHIVE);
        if(wall){
            PolishDraw.text(g,title.copy().append("  /  ").append(t("count",roles.size())),left,top+4,
                    (queueStrip.visible?queueStrip.getX():right-unit)-left-6,GOLD);
            if(roles.isEmpty()) Astral.label(g,label("empty"),width/2,(bodyY+bottom)/2,width-32,scale,MUTED);
            Astral.label(g,t("wallPosition",wallPage+1,wallPages),width/2,bottom+unit/2,100,scale,GOLD);
            wallTip = null;
            super.extractRenderState(g,mx,my,partial);
            drawWallTip(g);
            return;
        }
        Astral.vignette(g, width, height, 0.72f);
        g.pose().pushMatrix();
        float openDy = MenuMotion.openOffsetY(openedAtMs);
        if (openDy > 0.05f) g.pose().translate(0f, openDy);
        icon(g, "gem", 8, 6, unit);
        var heading = Astral.heading(title.copy().append("   /   ").append(Component.translatable(hero.nameKey())));
        int room = width - u(compact ? 166 : parent instanceof LobbyScreen || parent instanceof TrainingConsole ? 198 : 124);
        if (queueStrip.visible) {
            room = Math.max(0, queueStrip.getX() - u(36));
            if (room < font.width(heading) * scale) heading = Astral.heading(Component.translatable(hero.nameKey()));
        }
        int headingW = Math.min(room, Math.round(font.width(heading) * scale * 1.15f));
        if (headingW >= u(40)) Astral.label(g, heading, u(32) + headingW / 2, 6 + unit / 2, headingW, 1.15f * scale, GOLD);
        int panelTop = wideTabs ? top + unit + 8 : top;
        if (wideTabs) panel(g, 6, top, width - 12, unit + 7);
        panel(g, 6, panelTop, left - 12, bottom - panelTop);
        panel(g, left, panelTop, right - left, bottom - panelTop);
        int cxRole=(left+6)/2;
        int yRole=top+(compact?6:unit+12);
        int usableRole=bottom-yRole-unit-12;
        int profileY = yRole + usableRole - u(profile.height());
        int portrait = Math.min(left - 32, profileY - yRole - u(5));
        CharacterPortrait.draw(g,hero,cxRole-portrait/2,yRole+(profileY-yRole-portrait-u(5))/2,portrait,1);
        g.pose().pushMatrix().translate(cxRole-u(profile.width())/2,profileY).scale(scale,scale);
        HeroCatalog.of(hero).drawProfile(g,profile);
        g.pose().popMatrix();
        if(!compact) Astral.label(g,t("heroPosition",page+1,pages),cxRole,bottom-unit/2-5,
                left-unit*2-24,scale,MUTED);
        if(tab==5){
            int usable = bottom - bodyY - unit - 12;
            int side = (right - left - inset * 2) / 2;
            int art = Math.min(side - 6, usable - lineHeight * 2);
            int py = bodyY + (usable - art) / 2;
            int px = left + inset + (side - art) / 2;
            g.outline(px - 1, py - 1, art + 2, art + 2, GOLD);
            CharacterPortrait.draw(g, hero, px, py, art, 1);
            Astral.label(g, Astral.heading(Component.translatable(hero.nameKey())), px + art / 2,
                    py + art + lineHeight / 2, side, scale, GOLD);
            int rightX = left + inset + side;
            if (PageArt.lightweight()) CharacterPortrait.draw(g,hero,rightX+(side-art)/2,py,art,1);
            else stage.draw(g, hero, rightX, bodyY, side, usable - lineHeight);
            Astral.label(g, label("playerWeapon"), rightX + side / 2, py + art + lineHeight / 2, side, scale, JADE);
        }
        if (tab == 1 && rankLabel != null)
            Astral.label(g, rankLabel, (left + right) / 2, rankY, u(108), scale, JADE);
        g.enableScissor(left + 5, bodyY, right - 5, Math.max(bodyY + 1, bottom - 5));
        int y = bodyY - Math.round(smoothScroll);
        for (int i = 0; i < content.size(); i++) {
            if (diagram != null && i == diagramAt) {
                if (y + diagramHeight > bodyY && y < bottom) {
                    g.pose().pushMatrix().translate(left + inset, y).scale(scale, scale);
                    boolean motion=!compact && !still && !MenuMotion.reducedMotion() && !PageArt.lightweight();
                    long elapsed = motion ? (paused ? pauseAt : nowMs) - diagramStart : -1;
                    diagram.draw(g, font, elapsed, paused);
                    g.pose().popMatrix();
                }
                y += diagramHeight;
            }
            var row = content.get(i);
            if (y > bottom) break;
            if (y >= bodyY && y + 1 + Math.ceil(font.lineHeight * scale) <= bottom - 5) {
                if (row.bg() != 0) {
                    g.fill(left + inset / 2, y, right - inset, y + lineHeight, row.bg());
                }
                if (row.accent() != 0) {
                    g.fill(left + inset / 2, y, left + inset / 2 + 2, y + lineHeight, row.accent());
                } else if (row.color() == GOLD) {
                    g.fill(left + inset / 2, y, left + inset / 2 + 2, y + lineHeight - 3, GOLD);
                    g.fill(left + inset / 2 + 2, y, right - inset, y + lineHeight - 3, 0x189BC4DF);
                }
                int textOffset = row.accent() != 0 ? inset + u(4) : inset;
                g.pose().pushMatrix().translate(left + textOffset, y + 1).scale(scale, scale);
                g.text(font, row.text(), 0, 0, row.color(), false);
                g.pose().popMatrix();
            }
            y += lineHeight;
        }
        g.disableScissor();
        LobbyTheme.scrollCue(g, font, left + 5, right - 6, bottom - 5, Math.round(smoothScroll), maximum);
        LobbyTheme.scrollbar(g, right - 5, bodyY, bottom - bodyY - 6, Math.round(smoothScroll), maximum, bottom - bodyY - 6);
        g.pose().popMatrix();
        super.extractRenderState(g, mx, my, partial);
        if (!feedback.isEmpty() && MenuMotion.nowMs() < feedbackUntil) {
            var message = label(feedback);
            int half = Math.min((left-14)/2, font.width(message) / 2 + 5);
            g.fill(cxRole - half, yRole, cxRole + half, yRole + 15, 0xFA112439);
            Astral.label(g, message, cxRole, yRole + 7, half * 2 - 4, 1,
                    "error".equals(feedback) ? PolishDraw.DANGER : JADE);
        }
    }
}
