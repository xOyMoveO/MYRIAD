package com.myriad.client.gui;

import com.myriad.client.gui.astral.Dropdown;
import static com.myriad.client.gui.astral.Astral.*;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PolishMotion;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.audio.InterfaceAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.HeroStage;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.MatchReportPayload;
import com.myriad.network.payload.PartyStatePayload.Member;
import com.myriad.network.payload.MatchReportPayload.Event;
import com.myriad.network.payload.MatchReportPayload.Kind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.components.Tooltip;
import java.util.Locale;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** A read-only projection of a frozen match. Live intents still go through the lobby and server. */
public final class MatchResultsScreen extends ResultView {
    private enum Page { PHOTO, MVP, TABLE, COMPARE, PERSONAL, EVENTS, SHARE, PLAYER, HONORS }
    private static final String[] TABS = {"table", "compare", "personal", "events", "share"};
    private final MatchResultsPayload sheet;
    private final MatchReportPayload report;
    private final DeathRecapPayload recap;
    private List<DeathRecapPayload> lives=List.of();
    public MatchResultsScreen withLives(List<DeathRecapPayload> items){
        if(report!=null&&self>=0){
            var owner=report.seats().get(self).id();
            lives=items.stream().filter(d->d.belongsTo(owner)).limit(32).toList();
        }
        return this;
    }
    private final Screen parent;
    private final List<MatchResultEntry> entries;
    private final List<Integer> order = new ArrayList<>(), winners = new ArrayList<>();
    private final List<HeroStage> stages = new ArrayList<>();
    private final int self, mvp;
    private final String outcome, arena;
    private Page page, previous = Page.TABLE;
    private int x, w, split, top, bottom, unit, selected, offset, capacity, metric;
    private int expandedEvent = -1;
    private int sortBy,roleFilter,sampleIndex=-1;
    private final List<String> swings;
    private static List<String> leadChanges(List<MatchResultEntry> entries,MatchReportPayload report){
        if(report==null||entries.isEmpty())return List.of();
        int last=0;
        var changes=new ArrayList<String>();
        for(var sample:report.seats().getFirst().samples()){
            long diff=0;
            boolean all=true;
            for(int i=0;i<entries.size();i++){
                var at=report.seats().get(i).samples().stream().filter(v->v.second()==sample.second()).findFirst();
                if(at.isEmpty()){all=false;break;}
                diff+=("guardian".equals(entries.get(i).faction())?1L:-1L)*at.get().gold();
            }
            if(!all){last=0;continue;}
            int side=Long.signum(diff);
            if(side!=0&&last!=0&&side!=last)changes.add(tr("swing",clock(sample.second()),
                    Component.translatable("screen.myriad.train.faction_"+(side>0?"guardian":"destruction")),Math.abs(diff)).getString());
            if(side!=0)last=side;
        }
        return List.copyOf(changes);
    }
    private boolean descending=true;
    private String buildSummary="";
    MatchResultsScreen build(String value){buildSummary=value;return this;}
    private List<ResultMetrics.Highlight> personalHighlights=List.of();
    private long since = MenuMotion.nowMs();
    private Button praise, requeue;
    private String partyHint = "";

    private int photoFrames = -1;
    private final PageArt art=new PageArt();
    private final List<Integer> stars=new ArrayList<>();
    private final List<String> badges=new ArrayList<>();
    private int star;
    private List<ResultMetrics.Highlight> highlights=List.of();

    public MatchResultsScreen(MatchResultsPayload results) {
        this(results, null, null, null, false);
    }

    public MatchResultsScreen(MatchResultsPayload sheet, MatchReportPayload report, DeathRecapPayload recap,
                              Screen parent, boolean celebrate) {
        super("table");
        this.sheet = sheet;
        this.report = report;
        this.recap = recap;
        this.parent = parent;
        this.entries = sheet.entries();
        swings=leadChanges(entries,report);
        int mine = -1, best = -1;
        var player = Minecraft.getInstance().player;
        for (int i = 0; i < entries.size(); i++) {
            stages.add(new HeroStage());
            var row = entries.get(i);
            if (player != null && !row.ai() && row.name().equals(player.getGameProfile().name())) mine = i;
            if (!sheet.winner().isBlank() && row.faction().equals(sheet.winner())) winners.add(i);
            if(report!=null&&sheet.durationSeconds()>=120&&!sheet.winner().isBlank()&&!row.ai()){
                var earned=report.seats().get(i).honors();
                var won=row.faction().equals(sheet.winner());
                if(earned.contains(won?"mvp":"svp")){
                    stars.add(i);
                    if(won)best=i;
                }
            }
        }
        self = report == null ? mine : report.self();
        mvp = best;
        if(report!=null)personalHighlights=ResultMetrics.top(entries,report.seats(),self);
        if(report!=null&&sheet.durationSeconds()>=120&&!sheet.winner().isBlank())for(String key:HonorGlyphs.ORDER)for(int i=0;i<entries.size();i++){
            if(!entries.get(i).ai()&&report.seats().get(i).honors().contains(key)){badges.add(key);break;}
        }
        if (mvp >= 0 && winners.contains(mvp)) Collections.swap(winners, winners.indexOf(mvp), winners.size()/2);
        String side = self < 0 ? "guardian" : entries.get(self).faction();
        stars.sort(java.util.Comparator.comparing(i->!entries.get(i).faction().equals(side)));
        for (boolean ally : new boolean[]{true, false}) for (int i = 0; i < entries.size(); i++)
            if (entries.get(i).faction().equals(side) == ally) order.add(i);
        outcome = "interrupted".equals(sheet.aiSummary())?"interrupted":sheet.winner().isBlank() ? "draw" : self < 0 ? "table" : side.equals(sheet.winner()) ? "win" : "loss";
        arena = report == null ? "—" : map(report.arena());
        selected = self < 0 ? 0 : self;
        page = celebrate && report != null && !winners.isEmpty() && Astral.enabled() ? Page.PHOTO : Page.TABLE;
        if (page == Page.TABLE && parent == null) InterfaceAudio.results();
    }

    private boolean live() { return parent == null && sheet == MatchResultsStore.latest(); }
    private boolean show() { return page == Page.PHOTO || page == Page.MVP || page == Page.HONORS; }
    public int captionBottom() { return show() ? height * 60 / 100 : bottom - 6; }
    private int starSeat(){return stars.get(star);}
    private void nextShow(){
        if(page==Page.PHOTO&&!stars.isEmpty()){star=0;open(Page.MVP);}
        else if(page==Page.MVP&&star+1<stars.size()){star++;open(Page.MVP);}
        else open(page!=Page.HONORS&&!badges.isEmpty()?Page.HONORS:Page.TABLE);
    }
    private void open(Page next) {
        if(next==Page.MVP){
            highlights=ResultMetrics.top(entries,report.seats(),starSeat());
            if(parent==null)InterfaceAudio.mvp(entries.get(starSeat()).character());
        }
        if (parent == null && page != next) {
            if (show() && next == Page.TABLE) InterfaceAudio.results();
        }
        photoFrames = -1;
        page = next;
        since = MenuMotion.nowMs();
        expandedEvent = -1;
        offset = 0;
        rebuildWidgets();
    }

    @Override protected void init() {
        requeue = praise = null;
        unit = Math.clamp(height / 15, 16, 32);
        bottom = height - unit - Math.max(7, height/22);
        if (show()) {
            int bw = Math.min(132, (width - 24)/3);
            action(width-8-bw, bottom, bw, unit, tr("skip"), Face.PRIMARY, () -> open(Page.TABLE));
            action(8,bottom,bw,unit,tr(page==Page.PHOTO?"photo_save":"save_view"), Face.SECONDARY, ()->photoFrames=0);
            if(page==Page.PHOTO&&!stars.isEmpty()||page==Page.MVP&&star+1<stars.size()){
                int i=stars.get(page==Page.PHOTO?0:star+1);
                action((width-bw)/2,bottom,bw,unit,tr(i==mvp?"show_mvp":"show_svp"), Face.SECONDARY, this::nextShow);
            }else if(!badges.isEmpty()&&page!=Page.HONORS)
                action((width-bw)/2,bottom,bw,unit,tr("honors"), Face.SECONDARY, this::nextShow);
            return;
        }
        split = width >= 490 && height >= 205 && Astral.enabled() ? Math.min((int)(width*.42), width-305) : 0;
        int pad = Math.max(8, (width-split)/24);
        x = split + pad;
        w = width - x - pad;
        int navY = Math.max(27, height/8);
        top = navY + unit + 6 + (sheet.hasAi() ? 13 : 0);
        for (int i = 0; i < TABS.length; i++) {
            Page target = Page.values()[i+2];
            textButton(x + w*i/TABS.length, navY, w/TABS.length-2, unit, tr(TABS[i]), Face.TAB, page == target, () -> open(target));
        }
        int gap = Math.max(4, w/26), bw = (w-2*gap)/3;
        action(x, bottom, bw, unit, tr("save"), Face.SECONDARY, () -> open(Page.SHARE));
        if (parent == null) {
            action(x+bw+gap, bottom, bw, unit, Component.translatable("lobby.myriad.results.lobby"), Face.BACK, LobbyClient::openLobby);
            requeue = action(x+2*(bw+gap),bottom,bw,unit,com.myriad.client.gui.lobby.RoomClient.t("lobby"),Face.PRIMARY,this::requeue);
            partyHint = "";
            syncRequeue();
        } else {
            action(x+bw+gap, bottom, bw, unit, tr("history"), Face.BACK, this::onClose);
            action(x+2*(bw+gap), bottom, bw, unit, tr("photo"), Face.SECONDARY, () -> open(Page.PHOTO)).active = !winners.isEmpty();
        }
        if (entries.isEmpty()) return;
        switch (page) {
            case TABLE, COMPARE -> table();
            case PLAYER -> playerActions();
            case SHARE -> shareActions();
            case EVENTS -> events();
            case PERSONAL -> {
                if(report!=null&&self>=0&&!report.seats().get(self).samples().isEmpty()){
                    var samples=report.seats().get(self).samples();
                    if(sampleIndex<0)sampleIndex=samples.size()-1;
                    addRenderableWidget(Dropdown.panelButton(x,bottom-22,w-94,18,sampleLabel(samples.get(sampleIndex)),
                            samples.size(),sampleIndex,i->sampleLabel(samples.get(i)),i->{sampleIndex=i;rebuildWidgets();}));
                }
                if (recap != null||!lives.isEmpty()) action(x+w-88, bottom-22, 88, 18, tr("recap"), Face.SECONDARY,
                        () -> minecraft.setScreenAndShow(new DeathRecapScreen(lives.isEmpty()?List.of(recap):lives,this)));
            }
            default -> {}
        }
    }

    private Component sampleLabel(MatchReportPayload.Sample point){
        return Component.literal(clock(point.second())+"  G "+fmt(point.gold())+"   XP "+fmt(point.xp()));
    }

    private boolean canRequeue() {
        var state = LobbyClient.snapshot();
        if (!live() || state == null || state.participant() || state.position() > 0
                || "disabled".equals(state.reason()) || minecraft.player == null) return false;
        return true;
    }

    static boolean acceptsParty(boolean ai, int capacity, List<Member> party, java.util.UUID player) {
        if (party.isEmpty()) return true;
        if (ai || party.size() > capacity / 2) return false;
        boolean leads = false;
        for (var member : party) {
            if (member.leader()) {
                if (!member.id().equals(player) || leads) return false;
                leads = true;
            } else if (!member.ready()) return false;
        }
        return leads;
    }

    private void syncRequeue() {
        requeue.active = canRequeue();
        var room=com.myriad.client.gui.lobby.RoomClient.snapshot();
        requeue.setMessage(com.myriad.client.gui.lobby.RoomClient.t(room!=null && room.room()!=0?"view":
                room!=null && room.rematch() && room.create()?"replay":"lobby"));
        String key = requeue.active || LobbyClient.party().members().isEmpty() ? ""
                : sheet.hasAi() || sheet.soloRematchAvailable() ? "aiSolo" : "notReady";
        if (!key.equals(partyHint)) {
            partyHint = key;
            requeue.setTooltip(key.isEmpty() ? null : Tooltip.create(Component.translatable("archive.myriad." + key)));
        }
    }

    private void requeue() {
        if (!canRequeue()) return;
        com.myriad.client.gui.lobby.RoomClient.replay();
    }

    private void paginate(int count, int area, int minRow) {
        boolean pages = count*minRow > area;
        capacity = pages ? Math.max(1, (area-17)/minRow) : Math.max(1, count);
        offset = Math.max(0, Math.min((count-1)/capacity*capacity, offset/capacity*capacity));
        if (pages) {
            textButton(x, bottom-17, w/2-2, 15, tr("prev"), Face.COMPACT, false, () -> turn(-1)).active = offset > 0;
            textButton(x+w/2, bottom-17, w/2, 15, tr("next"), Face.COMPACT, false, () -> turn(1)).active = offset+capacity < count;
        }
    }

    private void turn(int step) {
        offset += step*capacity;
        rebuildWidgets();
    }

    private void table() {
        if (page == Page.COMPARE) {
            var metrics = ResultMetrics.COMPARISONS;
            var choose = addRenderableWidget(Dropdown.panelButton(x, top, w, 16, tr("metric", tr("stat." + metric)),
                    metrics.size(), metrics.indexOf(metric), i -> tr("stat." + metrics.get(i)),
                    i -> { metric = metrics.get(i); rebuildWidgets(); }));
            if (minecraft.getLastInputType().isKeyboard()) setInitialFocus(choose);
            top += 18;
        }
        var roles=com.myriad.game.ai.AiHeroPool.Role.values();
        int col=w/3;
        addRenderableWidget(Dropdown.panelButton(x,top,col-2,17,roleFilter==0?tr("roles"):
                Component.translatable("archive.myriad."+roles[roleFilter-1].name()),roles.length+1,roleFilter,
                n->n==0?tr("roles"):Component.translatable("archive.myriad."+roles[n-1].name()),
                n->{roleFilter=n;offset=0;rebuildWidgets();}));
        var columns=List.of("order","kills","deaths","assists","gold","damage");
        addRenderableWidget(Dropdown.panelButton(x+col,top,col-2,17,tr("sort."+columns.get(sortBy)),columns.size(),sortBy,
                n->tr("sort."+columns.get(n)),n->{sortBy=n;offset=0;rebuildWidgets();}));
        textButton(x+col*2,top,col,17,tr(descending?"descending":"ascending"), Face.TOGGLE, descending, ()->{descending=!descending;rebuildWidgets();});
        top+=20;
        order.clear();
        for(int i=0;i<entries.size();i++)if(roleFilter==0||com.myriad.game.ai.AiHeroPool.roleOfId(entries.get(i).character())==roles[roleFilter-1])order.add(i);
        var ownFaction=self<0?"guardian":entries.get(self).faction();
        java.util.Comparator<Integer> sort=java.util.Comparator.comparingInt(i->{
            var e=entries.get(i);
            return page==Page.COMPARE?value(i,metric):switch(sortBy){
                case 1->e.kills();case 2->e.deaths();case 3->e.assists();case 4->e.gold();case 5->e.heroDamage();default->0;
            };
        });
        order.sort(java.util.Comparator.<Integer,Boolean>comparing(i->!ownFaction.equals(entries.get(i).faction()))
                .thenComparing(i->page==Page.COMPARE&&value(i,metric)<0).thenComparing(descending?sort.reversed():sort));
        if(order.isEmpty()){
            int cy=top+16;
            addRenderableOnly((g,mx,my,tick)->center(g,tr("empty").getString(),x,cy,w,MUTED));
            return;
        }
        int header = Math.clamp(height/22, 12, 25);
        int area = bottom-top-2*header-5;
        paginate(order.size(), area, 17);
        int rowH = Math.clamp((area - (capacity < order.size() ? 17 : 0))/capacity, 16, 46);
        int y = top;
        String team = "";
        for (int n = offset; n < Math.min(order.size(), offset+capacity); n++) {
            int index = order.get(n);
            var row = entries.get(index);
            if (!row.faction().equals(team)) {
                team = row.faction();
                String side = team;
                var group = entries.stream().filter(r -> r.faction().equals(side)).toList();
                int kills = group.stream().mapToInt(MatchResultEntry::kills).sum();
                int gold = group.stream().mapToInt(MatchResultEntry::gold).sum();
                boolean ours = self >= 0 && entries.get(self).faction().equals(team);
                int color = ours ? 0xff70c5ff : 0xffff9494;
                String title = tr(ours ? "ours" : "enemy").getString() + "  " + kills;
                int cy = y + header/2;
                addRenderableOnly((g, mx, my, tick) -> {
                    label(g, title, x+4, cy, w*36/100, color);
                    if (page == Page.TABLE) {
                        center(g, "K / D / A", x+w*36/100, cy, w*25/100, MUTED);
                        center(g, tr("gold").getString(), x+w*61/100, cy, w*17/100, MUTED);
                        center(g, tr("honors").getString(), x+w*78/100, cy, w*22/100, MUTED);
                    } else center(g, tr("total_gold", fmt(gold)).getString(), x+w/2, cy, w/2, GOLD);
                    g.fill(x, cy+header/2-1, x+w, cy+header/2, 0x807e7059);
                });
                y += header;
            }
            addRenderableWidget(new EntryButton(index, y, rowH));
            y += rowH;
        }
    }

    private class EntryButton extends ReportButton {
        private final int index;
        private final MatchResultEntry row;
        private final String title, stats, badge, identity;
        private final CharacterType role;
        private final int value, max;
        private final Component tooltip;
        private boolean wasHot;
        private long hoverTime;
        EntryButton(int i, int y, int h) {
            super(MatchResultsScreen.this.x, y, MatchResultsScreen.this.w, h, Component.literal(entries.get(i).name()
                    + " " + kda(entries.get(i))), b -> select(i));
            index = i;
            row = entries.get(i);
            role = CharacterType.byId(row.character());
            title=row.ai()?com.myriad.client.gui.lobby.SeatMarks.display(row.name()):row.name();
            stats = kda(row);
            badge = firstHonor(i);
            identity = "Lv." + row.level() + "  " + hero(row.character());
            value = value(i, metric);
            max = order.stream().mapToInt(j -> value(j, metric)).max().orElse(1);
            var tip=Component.literal(title).withColor(WHITE).append("  ").append(Component.literal(identity).withColor(GOLD));
            if (!row.aiTag().isBlank()) tip.append("\n").append(Component.literal(row.aiTag()).withColor(JADE));
            tip.append("\n").append(Component.literal(stats+"   "+fmt(row.gold())+"   "+honors(i)).withColor(MUTED))
                    .append("\n").append(Component.translatable("screen.myriad.match_results.combat",
                            row.heroDamage(),row.damageTaken(),row.healingReceived()).withColor(JADE));
            if (report!=null && report.seats().get(i).takeover()!=null) {
                var seat=report.seats().get(i);
                var bot=seat.takeover();
                tip.append("\n").append(Component.translatable("room.myriad.byHuman",
                        row.kills()-bot.kills(),row.deaths()-bot.deaths(),row.assists()-bot.assists(),
                        fmt(row.gold()-bot.gold())).withColor(GOLD));
                tip.append("\n").append(Component.translatable("room.myriad.byOrigin",
                        fmt(row.heroDamage()-bot.damage()),fmt(row.damageTaken()-bot.taken()),
                        fmt(seat.healing()-bot.healing())).withColor(MUTED));
                tip.append("\n").append(Component.translatable("room.myriad.byBot",
                        bot.kills(),bot.deaths(),bot.assists(),fmt(bot.gold())).withColor(JADE));
                tip.append("\n").append(Component.translatable("room.myriad.byOrigin",
                        fmt(bot.damage()),fmt(bot.taken()),fmt(bot.healing())).withColor(MUTED));
            }
            tooltip=tip;
        }
        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean hot = isHoveredOrFocused();
            if (hot != wasHot) {
                wasHot = hot;
                hoverTime = MenuMotion.nowMs();
            }
            float transition = PolishMotion.HOVER.progress(hoverTime);
            float strength = hot ? transition : 1-transition;
            ButtonSkin.draw(g, Face.ROW, x, y, w, h, active, strength, index == self, showingPress(), isFocused());
            int size = h-5, cy = y+h/2, tx = x+size+7;
            CharacterPortrait.draw(g, role, x+3, y+2, size, 1);
            int nameW = w*36/100 - size - 9;
            float scale = Math.clamp(h / 28f, .9f, 1.6f);
            int dy = Math.round(5f * scale);
            boolean mark=row.ai() || !row.aiTag().isBlank();
            int nameY=h>=21?cy-dy:cy;
            fit(g,Astral.body(Component.literal(title)),tx,nameY,nameW-(mark?12:0),WHITE,scale,false);
            if (mark) (row.ai() ? com.myriad.client.gui.lobby.SeatMarks.BOT : com.myriad.client.gui.lobby.SeatMarks.TAKEOVER).draw(g,tx+Math.min(nameW-11,Math.round(font.width(title)*scale)+3),nameY-4);
            if (h >= 21) fit(g, Astral.body(Component.literal(identity)), tx, cy+dy, nameW, MUTED, scale*.87f, false);
            if (page == Page.TABLE) {
                fit(g, Astral.digits(Component.literal(stats)), x+w*36/100, cy, w*25/100, WHITE, scale*1.1f, true);
                fit(g, Astral.digits(Component.literal(fmt(row.gold()))), x+w*61/100, cy, w*17/100, WHITE, scale*1.1f, true);
                fit(g, Astral.heading(Component.literal(badge)), x+w*78/100, cy, w*22/100, GOLD, scale, true);
            } else {
                int bx = x+w*39/100, bw = w*38/100;
                g.fill(bx, cy-2, bx+bw, cy+2, 0xff223451);
                if (value > 0) g.fill(bx, cy-2, bx+(int)((long)bw*value/max), cy+2,
                        self >= 0 && row.faction().equals(entries.get(self).faction()) ? 0xff70c5ff : 0xffff9494);
                center(g, fmt(value), x+w*78/100, cy, w*22/100, GOLD);
            }
            if (hot && (isFocused() || mx <= tx + nameW)) {
                int available = split > 0 ? split-24 : Math.min(width/2-24, 260);
                g.setTooltipForNextFrame(font.split(tooltip, available), split > 0 ? 0 : mx, my);
            }
        }
    }

    private void select(int i) {
        selected = i;
        previous = page;
        open(Page.PLAYER);
    }

    private int value(int i, int key) {
        return ResultMetrics.value(entries.get(i), report == null ? null : report.seats().get(i), key);
    }

    private String firstHonor(int i) {
        if (report == null || report.seats().get(i).honors().isEmpty()) return "—";
        return honor(report.seats().get(i).honors().getFirst());
    }
    private String honors(int i) {
        if (report == null) return "—";
        return report.seats().get(i).honors().stream().map(ResultView::honor).collect(Collectors.joining(" · "));
    }

    private void playerActions() {
        int bw = (w-8)/3;
        action(x, bottom-23, bw, 19, Component.translatable("gui.back"), Face.BACK, () -> open(previous));
        if (!live() || report == null || selected == self || entries.get(selected).ai()) return;
        var id = report.seats().get(selected).id();
        praise = action(x+bw+4, bottom-23, bw, 19, tr("praise"), Face.PRIMARY, () -> {
            if (!live() || MatchResultsStore.praised(id) || MatchResultsStore.voting(id)) return;
            Dropdown.open(praise, MatchReportPayload.Praise.KINDS, -1, kind -> tr("vote"+kind), kind -> {
                if (live()) MatchResultsStore.praise(report, id, kind);
            });
        });
        updateVote(id);
        var party = LobbyClient.party().members();
        var state = LobbyClient.snapshot();
        if (entries.get(selected).faction().equals(entries.get(self).faction()) && state != null
                && state.position() <= 0 && party.size() < state.capacity()/2
                && party.stream().noneMatch(m -> m.id().equals(id))
                && (party.isEmpty() || party.stream().anyMatch(m -> m.leader() && m.id().equals(minecraft.player.getUUID()))))
            action(x+2*bw+8, bottom-23, bw, 19, tr("invite"), Face.SECONDARY, () -> {
                LobbyClient.invite(id); LobbyClient.openLobby();
            });
    }

    private void events() {
        if (report == null || report.events().isEmpty()) return;
        var events = report.events().stream().sorted(java.util.Comparator.comparingInt(Event::second)).toList();
        int y = top + (report.truncated() ? 12 : 0);
        if (expandedEvent >= 0) {
            expanded(events.get(expandedEvent), y);
            return;
        }
        if(!swings.isEmpty()){
            textButton(x,y,w,17,tr("swings",swings.size()), Face.ROW, false, ()->{}).setTooltip(
                    Tooltip.create(Component.literal(String.join("\n",swings))));
            y+=20;
        }
        int focus = offset;
        paginate(events.size(), bottom-y-5, 26);
        for (int i = offset; i < Math.min(offset+capacity, events.size()); i++) {
            var event = events.get(i);
            int cy = y + 7;
            String title = eventTitle(event)+eventContext(events,i);
            if (event.kind() == Kind.START || event.kind() == Kind.END) {
                String subtitle = event.kind() == Kind.START ? arena : tr(outcome).getString();
                addRenderableOnly((g, mx, my, tick) -> eventRow(g, cy, title, subtitle, false, false));
            } else {
                int index = i;
                String heading = title + "   " + name(event.actor())
                        + (event.victim() < 0 ? "" : (event.actor() < 0 ? "" : "  ›  ") + name(event.victim()));
                String subtitle = detail(event);
                class EventButton extends ReportButton {
                    EventButton(int y) {
                        super(MatchResultsScreen.this.x, y, MatchResultsScreen.this.w, 26, eventKind(event),
                                b -> showEvent(index));
                    }
                    @Override protected MutableComponent createNarrationMessage() {
                        return Component.literal(title + "\n").append(eventDetails(entries, event));
                    }
                    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
                        boolean hot = isHoveredOrFocused();
                        ButtonSkin.draw(g, Face.ROW, getX(), getY(), getWidth(), getHeight(),
                                active, hoverStrength(hot), false, showingPress(), isFocused());
                        eventRow(g, cy, heading, subtitle, true, hot);
                    }
                }
                var row = addRenderableWidget(new EventButton(y));
                if (focus == index && minecraft.getLastInputType().isKeyboard()) setInitialFocus(row);
            }
            y += 26;
        }
    }

    private String eventContext(List<Event> events,int index){
        var e=events.get(index);
        if(e.kind()!=Kind.KILL&&e.kind()!=Kind.FIRST&&e.kind()!=Kind.DEATH)return "";
        int streak=0,ended=0;
        var nearby=new java.util.HashSet<Integer>();
        for(int n=index-1;n>=0;n--){
            var past=events.get(n);
            if(past.kind()!=Kind.KILL&&past.kind()!=Kind.FIRST&&past.kind()!=Kind.DEATH)continue;
            if(e.second()-past.second()<=10){
                if(past.actor()>=0)nearby.add(past.actor());
                if(past.victim()>=0)nearby.add(past.victim());
                nearby.addAll(past.helpers());
            }
        }
        if(e.actor()>=0)nearby.add(e.actor());
        if(e.victim()>=0)nearby.add(e.victim());
        nearby.addAll(e.helpers());
        for(int n=0;n<index;n++){
            var past=events.get(n);
            if(past.kind()!=Kind.KILL&&past.kind()!=Kind.FIRST&&past.kind()!=Kind.DEATH)continue;
            if(past.victim()==e.actor())streak=0;
            else if(e.actor()>=0&&past.actor()==e.actor())streak++;
            if(past.victim()==e.victim())ended=0;
            else if(e.victim()>=0&&past.actor()==e.victim())ended++;
        }
        return (self>=0&&e.victim()==self?"  "+tr("ownDeath").getString():"")+
                (streak>0?"  "+tr("chain",streak+1).getString():"")+
                (ended>1&&e.actor()>=0?"  "+tr("shutdown",ended).getString():"")+
                (nearby.size()>=4?"  "+tr("cluster",nearby.size()).getString():"");
    }

    private void eventRow(GuiGraphicsExtractor g, int cy, String heading, String detail, boolean expandable, boolean hot) {
        g.fill(x+4, cy-6, x+5, cy+19, 0xff4f6478);
        g.fill(x+3, cy-1, x+6, cy+2, JADE);
        label(g, heading, x+12, cy, w-26, GOLD);
        label(g, detail, x+12, cy+11, w-26, hot ? WHITE : MUTED);
        if (expandable) center(g, "›", x+w-14, cy+5, 12, JADE);
    }

    private void showEvent(int index) {
        offset = index < 0 ? expandedEvent : 0;
        expandedEvent = index;
        rebuildWidgets();
    }

    private void expanded(Event event, int y) {
        var back = textButton(x, y, w/3, 17, Component.translatable("gui.back"), Face.BACK, false, () -> showEvent(-1));
        if (minecraft.getLastInputType().isKeyboard()) setInitialFocus(back);
        String title = eventTitle(event);
        var lines = font.split(eventDetails(entries, event), w-20);
        paginate(lines.size(), bottom-y-27, 12);
        addRenderableOnly((g, mx, my, tick) -> {
            label(g, title, x+w/3+8, y+8, w*2/3-8, GOLD);
            int count = Math.min(capacity, lines.size()-offset);
            g.fill(x, y+20, x+w, y+25+12*count, 0x8013314a);
            g.fill(x, y+20, x+2, y+25+12*count, JADE);
            for (int j = 0; j < count; j++)
                g.text(font, lines.get(offset+j), x+10, y+24+12*j, offset+j == 0 ? JADE : WHITE);
        });
    }

    private static Component eventKind(Event e) { return tr("event." + e.kind().name().toLowerCase(Locale.ROOT)); }
    private static String eventTitle(Event e) { return clock(e.second()) + "    " + eventKind(e).getString(); }

    private static String participant(List<MatchResultEntry> rows, int i) {
        if (i < 0 || i >= rows.size()) return "—";
        var row = rows.get(i);
        return (row.ai() ? "[AI] " : "") + row.name() + " · " + hero(row.character());
    }

    private static Component source(Event e) {
        if (e.source().isBlank()) return Component.literal("—");
        boolean camp = e.kind() == Kind.RESOURCE;
        if (camp && !e.source().startsWith("monster.myriad.")) return Component.literal("—");
        return Component.translatableWithFallback(camp ? e.source() : "skill.myriad." + e.source(), "—");
    }

    // Only objectives carry the killer's paid gold. A missing skill does not imply a basic attack.
    static Component eventDetails(List<MatchResultEntry> rows, Event e) {
        if (e.kind() == Kind.START || e.kind() == Kind.END) return Component.empty();
        var text = Component.literal("X " + e.x() + "   Z " + e.z());
        text.append("\n").append(tr("event.actor", participant(rows, e.actor())));
        if (e.victim() >= 0) text.append("\n").append(tr("event.victim", participant(rows, e.victim())));
        if (e.kind() == Kind.RESOURCE) {
            text.append("\n").append(tr("event.camp", source(e)));
            text.append("\n").append(tr("event.gold", fmt(e.gold())));
        } else if (e.kind() == Kind.FIRST || e.kind() == Kind.KILL || e.kind() == Kind.DEATH) {
            text.append("\n").append(tr("event.skill", source(e)));
        }
        if (!e.helpers().isEmpty()) text.append("\n").append(tr("assist", e.helpers().stream()
                .map(i -> participant(rows, i)).collect(Collectors.joining(", "))));
        return text;
    }

    private String name(int i) { return i < 0 || i >= entries.size() ? "" : entries.get(i).name(); }
    private String detail(Event e) {
        String source = e.source().isEmpty() ? "" : source(e).getString() + "  ";
        String helpers = e.helpers().isEmpty() ? "" : "   " + tr("assist", e.helpers().stream()
                .map(this::name).collect(Collectors.joining(", "))).getString();
        return source + "X " + e.x() + "  Z " + e.z() + (e.gold() >= 0 ? "   +" + e.gold() + " G" : "") + helpers;
    }

    private void updateVote(java.util.UUID id) {
        boolean done = MatchResultsStore.praised(id), pending = MatchResultsStore.voting(id);
        praise.active = live() && !done && !pending;
        var message = tr(done ? "sent" : pending ? "sending" : "praise");
        if (!praise.getMessage().equals(message)) praise.setMessage(message);
    }

    private void shareActions() {
        int h = Math.clamp((bottom-top-46)/3,18,32);
        int y = top+36;
        for (var format : ResultCard.Format.values()) {
            action(x, y, w, h-2, tr(format.label), format == ResultCard.Format.PLAYER ? Face.PRIMARY : Face.SECONDARY,
                    () -> minecraft.setScreenAndShow(new ShareStudio(this, format))).active = self >= 0;
            y += h;
        }
    }

    ResultCard card(ResultCard.Format format, boolean names, boolean scores, boolean numbers, boolean badges, int edge) {
        var rows = new ArrayList<ResultCard.Row>();
        var me = entries.get(self);
        for (int i=0; i<entries.size(); i++) {
            if (format != ResultCard.Format.TEAM && i != self) continue;
            var r = entries.get(i);
            String stats = numbers ? tr("contribution",fmt(r.heroDamage()),fmt(r.damageTaken()),fmt(r.gold())).getString() : "";
            rows.add(new ResultCard.Row(r.character(), hero(r.character()),
                    r.ai() ? "AI  " + r.aiTag() : names ? r.name() : "",
                    scores ? kda(r) : "", badges ? honors(i) : "", stats, r.faction().equals(me.faction())));
        }
        return new ResultCard(format, edge, tr(outcome).getString(),
                arena + (sheet.hasAi() ? "  AI" : "") + "  " + clock(sheet.durationSeconds()),
                tr("ours").getString(),tr("enemy").getString(), rows);
    }

    @Override public void tick() {
        if (photoFrames >= 0) {
            if (photoFrames >= 2) {
                photoFrames = -1;
                Screenshot.grab(minecraft, false);
            }
            return;
        }
        if (show() && parent == null && MenuMotion.nowMs() - since >= 5000) {
            nextShow();
        }
        if (requeue != null) syncRequeue();
        if (praise != null) updateVote(report.seats().get(selected).id());
    }
    @Override public void removed() {
        art.close();
        if (parent == null) InterfaceAudio.dismissResults();
        super.removed();
    }
    @Override public void onClose() {
        if (expandedEvent >= 0) showEvent(-1);
        else if (show() || page == Page.SHARE) open(Page.TABLE);
        else if (page == Page.PLAYER) open(previous);
        else minecraft.setScreenAndShow(parent);
    }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0 || page != Page.TABLE && page != Page.COMPARE && page != Page.EVENTS) return false;
        turn(dy > 0 ? -1 : 1); return true;
    }
    @Override public boolean keyPressed(KeyEvent key) {
        if (key.key() == InputConstants.KEY_PAGEUP || key.key() == InputConstants.KEY_PAGEDOWN)
            return mouseScrolled(0, 0, 0, key.key() == InputConstants.KEY_PAGEUP ? 1 : -1);
        return super.keyPressed(key);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float tick) {
        if (show()) celebration(g);
        else {
            art.draw(g,width,height,PageArt.Theme.REPORT);
            int focus = page == Page.PLAYER ? selected : page == Page.PERSONAL || page == Page.SHARE
                    ? self : mvp >= 0 ? mvp : self;
            if (split > 0 && focus >= 0) portrait(g, focus);
            String heading = split > 0 ? arena : tr(outcome).getString() + " · " + arena;
            int cy = Math.max(13, height/15);
            heading(g, heading, x, cy, w*65/100, GOLD, Math.clamp(height/220f, 1f, 2.1f));
            long allies = entries.stream().filter(e -> e.faction().equals("guardian")).count();
            String time = allies + "v" + (entries.size()-allies) + "     " + clock(sheet.durationSeconds());
            center(g, time, x+w*67/100, cy, w*33/100, GOLD);
            if (sheet.hasAi()) {
                String ai = "AI  " + sheet.aiSummary();
                center(g, ai, x, top - (page == Page.COMPARE ? 27 : 9), w, JADE);
                if (font.width(ai) > w && my < top && my >= top - 30)
                    g.setTooltipForNextFrame(font.split(Component.literal(ai), width-24), mx, my);
            }
            if (entries.isEmpty()) center(g, tr("missing").getString(), x, top+16, w, MUTED);
            else switch (page) {
                case PLAYER -> personal(g, selected);
                case PERSONAL -> personal(g, self);
                case SHARE -> {
                    PolishDraw.wrapped(g,tr("private"),x+2,top+2,w-4,33,JADE);
                }
                case EVENTS -> {
                    if (report == null || report.events().isEmpty()) center(g, tr("missing").getString(), x, top+16, w, MUTED);
                    else if (report.truncated()) center(g, tr("truncated").getString(), x, top+5, w, MUTED);
                }
                default -> {}
            }
        }
        if (photoFrames >= 0) photoFrames++;
        else super.extractRenderState(g, mx, my, tick);
    }

    private void portrait(GuiGraphicsExtractor g, int i) {
        var row = entries.get(i);
        g.enableScissor(0, 0, split, height);
        if ("tianxing".equals(row.character())) {
            int art = Math.round(height*16f/9);
            Astral.image(g, "thunder", split/2 - Math.round(.459f*art), 0, art, height);
        } else {
            int size = Math.max(split, height);
            CharacterPortrait.draw(g, CharacterType.byId(row.character()), (split-size)/2, (height-size)/3, size, 1);
        }
        g.fillGradient(0, 0, split, height/3, 0xd5040f24, 0x00040f24);
        g.fillGradient(0, height/2, split, height, 0x00040f24, 0xfa040e20);
        g.disableScissor();
        int pad = Math.max(8, split/12), span = split-2*pad;
        heading(g, tr(outcome).getString(), pad, height/11, span, outcome.equals("loss") ? MUTED : GOLD,
                Math.clamp(height*.008f, 1.7f, 5f));
        String title = firstHonor(i);
        if (!title.equals("—")) {
            int size = Math.max(17, height/10);
            Astral.icon(g, "gem", pad, height*3/4-size/2, size);
            heading(g, title, pad+size+4, height*3/4, span-size, GOLD, Math.clamp(height*.007f, 1.4f, 4f));
        }
        heading(g, hero(row.character()), pad, height*84/100, span, WHITE, Math.clamp(height*.005f, 1.3f, 3f));
        label(g, row.name(), pad, height*90/100, span, WHITE);
        label(g, "K / D / A     " + kda(row), pad, height*96/100, span, GOLD);
        if (i == self && outcome.equals("win")) {
            if ("cendu".equals(row.character())) CenduEmblem.draw(g, split-17, 17, 18, true);
            if ("sulan".equals(row.character())) SulanEmblem.draw(g, split-17, 17, 18, true);
        }
    }

    private void celebration(GuiGraphicsExtractor g) {
        boolean loss=outcome.equals("loss");
        art.draw(g,width,height,loss?PageArt.Theme.DEFEAT:PageArt.Theme.VICTORY);
        if(page==Page.HONORS){honorScene(g);return;}
        int best=page==Page.PHOTO?mvp:starSeat();
        if(page==Page.MVP&&!PageArt.lightweight()){
            var scene=net.minecraft.resources.Identifier.parse("myriad:textures/gui/sprites/skill_choice/tooltip/scene/"
                    +entries.get(best).character()+".png");
            if(minecraft.getResourceManager().getResource(scene).isPresent()){
                int edge=Math.max(width,height);
                g.blit(scene,(width-edge)/2,(height-edge)/2,edge,edge,0f,1f,0f,1f);
            }
        }
        g.fillGradient(0, 0, width, height, 0x22051225, 0x74051225);
        g.fillGradient(0, height*3/5, width, height, 0x00051225, 0xe3051225);
        int tint=loss?0xffa9d8ff:GOLD;
        if(!PolishMotion.reduced())for(int n=0;n<24;n++){
            double angle=(MenuMotion.nowMs()-since)*.00025+n*Math.PI/12;
            int px=width/2+(int)(Math.cos(angle)*width*.39),py=height*39/100+(int)(Math.sin(angle)*height*.22);
            g.fill(px,py,px+2,py+2,(tint&0xffffff)|0x94000000);
        }
        String title=page==Page.PHOTO?tr("photo").getString():(best==mvp?"M V P":"S V P")+
                "  ·  "+tr(self>=0&&entries.get(self).faction().equals(entries.get(best).faction())?"ourBest":"theirBest").getString();
        fit(g, Astral.heading(Component.literal(title)), 8, height/10, width-16, tint, Math.clamp(height/110f, 1.5f, 4f), true);
        int count = page == Page.PHOTO ? winners.size() : 1;
        int slot = Math.min(width / Math.max(1, count), height*2/3);
        for (int j = 0; j < count; j++) {
            int i = page == Page.PHOTO ? winners.get(j) : best;
            var row = entries.get(i);
            int left = (width-count*slot)/2+j*slot;
            int y = height/6 + (i == best ? 0 : height/18);
            int h = height*63/100 - y;
            if(PageArt.lightweight()||report==null){
                int size=Math.min(slot-4,h-4);
                CharacterPortrait.draw(g,CharacterType.byId(row.character()),left+(slot-size)/2,y+(h-size)/2,size,1);
            }else stages.get(i).drawWinner(g, CharacterType.byId(row.character()),
                    report.seats().get(i).id(), left, y, slot, h, page == Page.MVP);
            center(g, (i == mvp ? "MVP  " : i==best?"SVP  ":"") + hero(row.character()), left, height*65/100, slot-3, i == mvp ? GOLD : JADE);
            if (page == Page.MVP) {
                int nameY = height * 65 / 100 + 12;
                boolean compact = bottom - nameY < 36;
                if (compact) center(g, row.name() + "   K / D / A   " + kda(row), 8, nameY, width-16, WHITE);
                else {
                    center(g, row.name(), left, nameY, slot-3, WHITE);
                    center(g, "K / D / A    " + kda(row), 8, nameY+12, width-16, GOLD);
                }
                highlights(g, nameY + (compact ? 9 : 21));
            } else if (photoFrames < 0) center(g, row.name(), left, height*65/100+12, slot-3, WHITE);
            else Astral.icon(g, "gem", left+slot/2-6, height*65/100+6, 12);
        }
    }

    private void honorScene(GuiGraphicsExtractor g){
        heading(g,tr("honors").getString(),16,20,width-30,GOLD,1.5f);
        int cols=width>=470?2:1;
        int rows=Math.ceilDiv(badges.size(),cols);
        int high=Math.min(66,(bottom-38)/Math.max(1,rows));
        int span=(width-24)/cols;
        for(int i=0;i<badges.size();i++){
            String key=badges.get(i);
            int user=-1;
            for(int n=0;n<entries.size();n++)if(!entries.get(n).ai()&&report.seats().get(n).honors().contains(key)){user=n;break;}
            if(user<0)continue;
            int left=12+i%cols*span,cy=33+Math.max(0,(bottom-38-rows*high)/3)+i/cols*high;
            int radius=Math.min(20,(high-5)/2);
            PolishDraw.panel(g,left,cy,span-4,high-2);
            HonorGlyphs.draw(g,HonorGlyphs.ORDER.indexOf(key),left+radius+5,cy+high/2,radius,since+55L*i);
            int tx=left+radius*2+13,space=span-radius*2-24;
            label(g,honor(key)+" · "+name(user),tx,cy+(high<30?high/2:high/3),high<30?space/2:space,GOLD);
            if(high>=30)label(g,tr("basis."+key).getString(),tx,cy+high*2/3,space,JADE);
            else if(high>=18)label(g,tr("basis."+key).getString(),tx+space/2,cy+high/2,space/2,JADE);
        }
    }

    private void highlights(GuiGraphicsExtractor g, int y) {
        if (highlights.isEmpty()) return;
        int remaining = bottom - y - 3;
        int cell = Math.min(width / 3 - 6, Math.max(95, height / 2));
        int left = (width - highlights.size() * cell) / 2;
        for (int i = 0; i < highlights.size(); i++) {
            int x = left + i * cell;
            var stat = highlights.get(i);
            var title = tr("stat." + stat.metric());
            var number = Component.literal(fmt(stat.value()));
            if (remaining < 22) {
                int cy = y + Math.max(4, remaining / 2);
                fit(g, title.copy().append(" ").append(number), x + 1, cy, cell - 2, JADE, 1, true);
            } else {
                int h = Math.min(remaining, 58);
                g.fillGradient(x + 1, y, x + cell - 1, y + h, 0xd013314a, 0x900a1e32);
                g.fill(x + 1, y, x + cell - 1, y + 1, 0x907bded9);
                float size = Math.max(1, h / 28f);
                fit(g, body(title), x + 3, y + h / 4, cell - 6, MUTED, size, true);
                fit(g, digits(number), x + 3, y + h * 3 / 4, cell - 6, JADE, size * 1.12f, true);
            }
        }
    }

    private void personal(GuiGraphicsExtractor g, int i) {
        if (i < 0) { center(g, tr("missing").getString(), x, top+14, w, MUTED); return; }
        var row = entries.get(i);
        var seat = report == null ? null : report.seats().get(i);
        String grade = i == self && report != null && !report.privateGrade().isBlank()
                ? "   " + tr("grade", report.privateGrade()).getString() : "";
        label(g, com.myriad.client.gui.lobby.SeatMarks.display(row.name()) + "   " + hero(row.character()) + "   Lv." + row.level() + "   "
                + kda(row) + grade, x, top + 6, w, GOLD);
        label(g, (row.ai() ? "AI   " + row.aiTag() : (row.aiTag()+" "+honors(i)).strip()), x, top + 17, w, JADE);
        if (seat != null && seat.takeover() != null) {
            var bot = seat.takeover();
            var human = Component.translatable("room.myriad.byHuman", row.kills()-bot.kills(), row.deaths()-bot.deaths(),
                    row.assists()-bot.assists(), fmt(row.gold()-bot.gold()));
            var ai = Component.translatable("room.myriad.byBot", bot.kills(), bot.deaths(), bot.assists(), fmt(bot.gold()));
            label(g, human.getString(), x, top+28, w, GOLD);
            label(g, ai.getString(), x, top+39, w, JADE);
            top += 22;
        }
        int area = bottom - top - 50;
        int step = Math.clamp(area/4, 10, 18);
        String sources = seat == null ? "—" : fmt(seat.basicDamage()) + " / " + fmt(seat.skillDamage());
        for (int j = 0; j < 12; j++) {
            int cx = x+w*(j%3)/3, cy = top+30+(j/3)*step;
            label(g, j == 11 ? tr("sources", sources).getString() : tr("stat." + j).getString() + "   " + fmt(value(i,j)),
                    cx, cy, w/3-4, j%3 == 0 ? GOLD : WHITE);
        }
        int graphY = top+30+4*step;
        if(i==self&&bottom-graphY>55){
            var own=personalHighlights.stream().map(h->tr("stat."+h.metric()).getString()+" "+fmt(h.value()))
                    .collect(Collectors.joining(" · "));
            if(!own.isEmpty()){label(g,tr("peaks",own).getString(),x,graphY+4,w,GOLD);graphY+=14;}
            label(g,tr("watch",fmt(row.deaths()),fmt(row.damageTaken())).getString(),x,graphY+4,w,JADE);graphY+=14;
            if(!buildSummary.isBlank()&&bottom-graphY>48){label(g,tr("lastBuild",buildSummary).getString(),x,graphY+4,w,MUTED);graphY+=14;}
        }
        int graphH=bottom-graphY-24;
        if (graphH >= 43 && seat != null && !seat.samples().isEmpty()) {
            new ResultCharts(g, font, sheet, report, i).draw(x, graphY, w, graphH);
        }
    }
}
