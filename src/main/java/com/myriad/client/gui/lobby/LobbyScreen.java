package com.myriad.client.gui.lobby;

import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Mark;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PanelRequest;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.audio.InterfaceAudio;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.game.ai.AiHeroPool;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.HashMap;
import java.util.UUID;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.PartyStatePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import static com.myriad.client.gui.lobby.HeroArchiveScreen.label;

/** Panel and world entrances share QueueLobby snapshots and the same action tokens. */
public final class LobbyScreen extends PanelScreen {
    private static final Identifier CLOUD = Identifier.parse("myriad:textures/gui/lobby/mode_cloudforge.png");
    private static final Identifier LANE = Identifier.fromNamespaceAndPath("myriad", "textures/gui/astral/lane.png");
    private static final Identifier RIFT = Identifier.fromNamespaceAndPath("myriad", "textures/gui/lobby/map_5v5.png");
    private static final Identifier TRAINING = Identifier.fromNamespaceAndPath("myriad", "textures/gui/tutorial/page_training.png");
    private final long opened = MenuMotion.nowMs();
    private final int initialSky = rotatingSky();
    private final boolean afterRemake;
    private final HeroJournal journal = HeroJournal.get();
    private final HeroStage stage = new HeroStage();
    private final List<Button> context = new ArrayList<>();
    private final HashMap<UUID,HeroStage> companions=new HashMap<>();
    private int x, y, w, h, mapH, row, nav, seats, left, rail, center, foot;
    private boolean turning, moved, failed;
    private double zoom=1;
    private boolean training, queued, watching, spectate, realm, model, offerKeys;
    private String offer;
    private PartyStatePayload party;
    private long displayedTicket, savedUntil;
    private PolishButton main;
    private Button train, ai, propose, group;
    private final PanelRequest sync = new PanelRequest();
    private boolean retry;
    private Component keyConflict;

    public LobbyScreen() { this(false); }
    public LobbyScreen(boolean afterRemake) {
        super(lobby(afterRemake ? "remake.result" : "title"), PanelAudio.Scene.LOBBY);
        this.afterRemake = afterRemake;
        model = journal.showcase() != CharacterType.TIANXING;
    }
    private static Component lobby(String key, Object... args) {
        return Component.translatable("lobby.myriad." + key, args);
    }
    @Override public boolean isPauseScreen() { return false; }
    private PolishButton action(int x, int y, int w, int h, Component name, boolean main, Runnable click) {
        String id = name.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents key
                ? key.getKey() : name.getString();
        return place(id, ui.button(x, y, w, h, name,
                main ? PolishButton.Kind.PRIMARY : PolishButton.Kind.SECONDARY, click));
    }
    boolean saveHero(CharacterType hero) {
        if (!journal.showcase(hero)) { failed=true; return false; }
        failed=false;
        savedUntil=MenuMotion.nowMs()+2200;
        model=true;
        zoom=1;
        stage.skip();
        LobbyClient.send("showcase",hero.getId());
        return true;
    }
    private void cycle(int by) {
        var heroes=List.of(CharacterType.playableValues());
        var hero=heroes.get(Math.floorMod(heroes.indexOf(journal.showcase())+by,heroes.size()));
        if (saveHero(hero)) InterfaceAudio.showcase(hero.getId());
        rebuildWidgets();
    }
    private void perform() {
        model=true;
        stage.perform();
        InterfaceAudio.showcase(journal.showcase().getId());
    }
    @Override public void removed() {
        turning=false;
        InterfaceAudio.skipHero();
        super.removed();
    }
    private void training() {
        if (training) minecraft.setScreenAndShow(new TrainingConsole(this,false));
        else SkillKeyGuide.before(this, () -> LobbyClient.send("train", ""));
    }

    @Override protected void buildPanel() {
        var s = LobbyClient.snapshot();
        keyConflict = LobbyClient.conflict();
        queued = s != null && s.position() > 0;
        training = s != null && s.training();
        realm = s != null && s.realmManaged();
        watching = s != null && "watching".equals(s.reason());
        spectate = canSpectate(s);
        offer = s == null ? "" : s.remakeOfferId();
        party = LobbyClient.party();

        int safe=Math.min(width-16,Math.min(970,height*2));
        left=(width-safe)/2;
        nav=Math.clamp(height/16,18,26);
        w=Math.clamp(safe*25/100,100,235);
        x=left+safe-w;
        rail=Math.clamp(safe*18/100,65,146);
        center=(left+rail+x)/2;
        h=Math.min(height-nav-22,Math.max(194,height*78/100));
        y=Math.max(nav+12,(height-h)/2+6);
        foot=height-nav-6;
        int start=left+(safe>=475?75:24);
        int desired = Math.max(87,font.width(lobby("guide")) + 14);
        int each=Math.min(desired,(left+safe-start-3*nav-24)/4);
        place("home",ui.button(start,5,each,nav,label("current"),Kind.TAB,()->setInitialFocus(main)).selected(true));
        place("archive",ui.button(start+each,5,each,nav,lobby("guide"),Kind.TAB,
                ()->minecraft.gui.setScreen(new HeroArchiveScreen(this))));
        place("history",ui.button(start+each*2,5,each,nav,label("history"),Kind.TAB,MatchResultsStore::history));
        place("tutorial",ui.button(start+each*3,5,each,nav,lobby("tutorial"),Kind.TAB,
                ()->minecraft.gui.setScreen(new TutorialScreen(this,false))));
        place("notices",ui.icon(x+w-3*nav-12,5,nav,LobbyNotices.t("notices"),"report",
                ()->minecraft.gui.setScreen(new LobbyNotices(this))));
        place("options",ui.icon(x+w-2*nav-6,5,nav,label("settings"),"settings",
                ()->minecraft.gui.setScreen(new ClientOptionsScreen(this))));
        place("close",ui.icon(x+w-nav,5,nav,label("close"),"close",this::onClose));

        seats = memberRows(s);
        int room = h-57-nav;
        mapH = Math.clamp(room/3,21,Math.max(30,w*9/16));
        row = Math.clamp((room-mapH)/seats,14,38);
        int bw = w-14;
        place("modes",new HallButton(x+7,y+7,bw,mapH,label("modes"),false,
                ()->minecraft.gui.setScreen(new Modes(this))) {
            @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float partial) {
                var state = LobbyClient.snapshot();
                String mode = state == null ? "" : queued ? state.queuedArena() : state.arena();
                if (mode.isEmpty()) { super.extractContents(g,mx,my,partial); return; }
                backdrop(g, Face.CARD, false);
                int edge = 3;
                int x=getX()+edge, y=getY()+edge, w=getWidth()-2*edge, h=getHeight()-2*edge;
                map(g, "3v3".equals(mode) && state.cloudforge() ? "cloudforge" : mode, x, y, w, h);
                var hint = label("modeDetails");
                int tag = Math.min(w, font.width(hint)+14);
                int color = isHoveredOrFocused() ? Astral.JADE : Astral.GOLD;
                if (h >= 29) {
                    g.fill(x+w-tag,y,x+w,y+14,0xee071a2e);
                    g.fill(x+w-tag,y,x+w-tag+2,y+14,color);
                    Astral.label(g,hint,x+w-tag/2,y+7,tag-6,1,color);
                }
                if (isHoveredOrFocused()) g.outline(x,y,w,h,color);
            }
        }).setTooltip(Tooltip.create(label("modes")));
        group=place("group",ui.button(x+7,y+mapH+10,bw,18,
                party.invitation()!=0?label("pendingInvite"):label("teamSize",Math.max(1,party.members().size()),s==null?"–":s.capacity()/2),
                Kind.TAB,()->minecraft.gui.setScreen(new PartyScreen(this))));
        if (s!=null && !queued) for(int slot=Math.max(1,party.members().size());slot<s.capacity()/2;slot++)
            place("slot"+slot,ui.button(x+7,y+mapH+30+slot*row,bw,row-1,label("emptySlot"),Kind.ROW,
                    ()->minecraft.gui.setScreen(new PartyScreen(this)))).active=!s.participant() && !"disabled".equals(s.reason());
        long ticket=s==null ? 0 : s.queueToken();
        displayedTicket=ticket;
        main = action(x + 7, y + h - nav - 10, bw, nav, lobby(queued ? "leave" : afterRemake ? "results.requeue" : "join"),
                !queued, () -> {
                    if (LobbyClient.snapshot() == null) {
                        if (retry) {
                            sync.clear();
                            retry = false;
                            LobbyClient.send("refresh", "");
                            update();
                        }
                        return;
                    }
                    if (LobbyClient.snapshot().queueToken()!=ticket) return;
                    if (queued) {
                        if (QueueStrip.canLeave(LobbyClient.snapshot(),ticket)) LobbyClient.send("leave", "");
                        return;
                    }
                    var members = party.members();
                    if (!members.equals(LobbyClient.party().members())) return;
                    var self = member();
                    if (self != null) {
                        LobbyClient.send("party_ready", self.ready() ? "off" : "on");
                        return;
                    }
                    SkillKeyGuide.before(this, () -> {
                        var current = LobbyClient.snapshot();
                        // A leader or ready-state change needs a new explicit join, never an automatic solo fallback.
                        if (current != null && current.queueToken()==ticket && current.position() == 0 && !current.participant()
                                && members.equals(LobbyClient.party().members())) LobbyClient.send("join", "");
                    });
                });
        primary("lobby.myriad." + (queued ? "leave" : afterRemake ? "results.requeue" : "join"));
        propose = action(x + 7, y + h - nav - 31, bw, 18, lobby("propose"), false, () -> LobbyClient.send("propose", ""));

        context.clear();
        var name=minecraft.player==null?label("solo"):Component.literal(minecraft.player.getGameProfile().name());
        place("profile",ui.card(left,y,rail,32,name,label("profile"),rail<85 ? null : Identifier.parse("myriad:textures/gui/sprites/portraits/"
                +journal.showcase().getId()+".png"),()->minecraft.gui.setScreen(new ProfileScreen(this,0))));
        ai=addContext("ai_fill",()->minecraft.gui.setScreen(new AiLobbyScreen(this))).emblem(Mark.MACHINE);
        train=addContext(training?"training_controls":"train",this::training).emblem(Mark.PRACTICE);
        addContext(watching?"stop_spectating":"spectate",()->{
            if(watching) { LobbyClient.send("stop_spectating","");onClose(); }
            else minecraft.gui.setScreen(new WatchScreen(this));
        }).emblem(Mark.WATCH);
        context.add(action(left,contextY(),rail,18,label("recentPlayers"),false,()->minecraft.gui.setScreen(new ProfileScreen(this,1))).material(Face.RAIL).emblem(Mark.PEOPLE));
        context.add(action(left,contextY(),rail,18,StudyScreen.t("course"),false,()->minecraft.gui.setScreen(new StudyScreen(this,false))).material(Face.RAIL).emblem(Mark.LESSON));
        if(realm) addContext("exit_realm",()->LobbyClient.send("exit_realm",""));
        if(!offer.isEmpty()) addContext("remake.action",()->LobbyClient.send("remake",offer));
        offerKeys=SkillKeyGuide.offer();
        if(offerKeys) context.add(action(left,contextY(),rail,17,SkillKeyGuide.entry(),false,
                ()->SkillKeyGuide.open(this,null)).material(Face.RAIL));

        int usable=x-left-rail-10;
        int unit=Math.min(91,(usable-8)/3);
        place("sky",ui.dropdown(left,foot,rail,nav,java.util.stream.IntStream.rangeClosed(0,4)
                .mapToObj(i->label("sky"+i)).toList(),journal.sky,i->{
            int old=journal.sky; journal.sky=i;
            if(!journal.save()) {journal.sky=old;failed=true;rebuildWidgets();}
        }));
        int first=center-(unit*3+8)/2;
        place("drawer",ui.button(first,foot,unit,nav,label("showcase"),Kind.SECONDARY,
                ()->minecraft.gui.setScreen(new ShowcaseDrawer(this))).emblem(Mark.ROSTER));
        place("pose",ui.button(first+unit+4,foot,unit,nav,label("poseShort"),Kind.SECONDARY,this::perform).emblem(Mark.POSE));
        place("detail",ui.button(first+unit*2+8,foot,unit,nav,label("viewHero"),Kind.SECONDARY,
                ()->minecraft.gui.setScreen(new HeroArchiveScreen(this,journal.showcase()))).emblem(Mark.ARCHIVE));
        var heroTitle=Component.translatable(journal.showcase().nameKey());
        float titleScale=Math.clamp(height/190f,1.1f,1.85f);
        int nameW=Math.min(usable,Math.max(72,Math.round(font.width(heroTitle)*titleScale)+26));
        place("heroName",new HallButton(center-nameW/2,foot-23,nameW,22,heroTitle,false,
                ()->minecraft.gui.setScreen(new ShowcaseDrawer(this))) {
            @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt) {
                boolean hot=isHoveredOrFocused();
                if (hot) backdrop(g,Face.TAB,false);
                int color=hot?Astral.JADE:Astral.GOLD;
                Astral.label(g,heroTitle,center,foot-12,nameW-22,titleScale,hot?color:Astral.WHITE);
                for(int i=0;i<3;i++) {
                    int half=3-i;
                    g.fill(getX()+nameW-7-half,foot-13+i,getX()+nameW-7+half,foot-12+i,color);
                }
            }
        }).setTooltip(Tooltip.create(label("showcase")));
        int mid=height/2;
        place("prev",ui.button(left+rail+2,mid,19,22,Component.literal("‹"),Kind.SECONDARY,()->cycle(-1))).setTooltip(Tooltip.create(label("cyclePrev")));
        place("next",ui.button(x-21,mid,19,22,Component.literal("›"),Kind.SECONDARY,()->cycle(1))).setTooltip(Tooltip.create(label("cycleNext")));
        if (journal.showcase()==CharacterType.TIANXING)
            place("model",ui.button(x-36,nav+11,32,17,Component.literal(model?"2D":"3D"),Kind.SECONDARY,
                    ()->{model=!model;stage.skip();InterfaceAudio.skipHero();rebuildWidgets();})).setTooltip(Tooltip.create(label("toggleModel")));
        update();
    }
    private int contextY() {return y+38+context.size()*Math.clamp((foot-y-40)/7,17,27);}
    private PolishButton addContext(String key, Runnable click) {
        var b=action(left,contextY(),rail,Math.clamp((foot-y-40)/7-2,15,23),lobby(key),false,click).material(Face.RAIL);
        context.add(b);
        return b;
    }
    private static int memberRows(LobbyNetworking.Snapshot s) {
        // The host can switch mode while a larger party still exists.
        return Math.max(LobbyClient.party().members().size(), s == null ? 3 : Math.max(3, s.capacity() / 2));
    }

    private static boolean canSpectate(LobbyNetworking.Snapshot s) {
        var match = LobbyClient.aiSnapshot();
        return s != null && !s.participant() && !s.training() && !"disabled".equals(s.reason())
                && ("watching".equals(s.reason()) || match != null && "PLAYING".equals(match.activeMatchPhase()));
    }

    private PartyStatePayload.Member member() {
        if (minecraft.player == null) return null;
        return party.members().stream().filter(m -> !m.leader() && m.id().equals(minecraft.player.getUUID()))
                .findFirst().orElse(null);
    }

    public void update() {
        if (main == null) return;
        var s = LobbyClient.snapshot();
        if (displayedTicket != (s==null ? 0 : s.queueToken()) || seats != memberRows(s) || offerKeys != SkillKeyGuide.offer() || ((s != null && s.position() > 0) != queued) || ((s != null && s.training()) != training)
                || ((s != null && s.realmManaged()) != realm)
                || spectate != canSpectate(s) || watching != (s != null && "watching".equals(s.reason()))
                || !offer.equals(s == null ? "" : s.remakeOfferId())
                || !party.members().equals(LobbyClient.party().members()) || party.invitation() != LobbyClient.party().invitation()) {
            rebuildWidgets();
            return;
        }
        var aiSnap = LobbyClient.aiSnapshot();
        boolean enabled = s != null && !s.participant() && !"disabled".equals(s.reason());
        ai.setMessage(lobby(aiSnap != null && aiSnap.inviteActive() ? "ai_invite_open"
                : aiSnap != null && aiSnap.soloMode() ? "ai_solo" : "ai_fill"));
        ai.active = enabled && party.members().isEmpty();
        if (!party.members().isEmpty()) ai.setTooltip(Tooltip.create(label("aiSolo")));
        train.active = enabled && !watching;
        group.active = enabled;
        boolean allReady = party.members().stream().allMatch(m -> m.leader() ? minecraft.player != null
                && minecraft.player.getUUID().equals(m.id()) : m.ready());
        if (s == null) {
            long now = MenuMotion.nowMs();
            sync.begin(minecraft.getConnection(), "lobby", now, 5000);
            retry |= sync.needsRefresh(now);
            main.setMessage(lobby(retry ? "retry" : "sync"));
            main.state(retry ? PolishButton.State.FAILED : PolishButton.State.LOADING,
                    lobby(retry ? "retry" : "sync"));
        } else {
            if (sync.pending() || retry || main.state() != PolishButton.State.READY) {
                sync.clear();
                retry = false;
                main.setMessage(lobby(queued ? "leave" : afterRemake ? "results.requeue" : "join"));
                main.state(PolishButton.State.READY, null);
            }
            var self = member();
            if (!queued && self != null) main.setMessage(label(self.ready() ? "unready" : "ready"));
            main.active = queued || enabled && (self != null || allReady) && party.members().size() <= s.capacity() / 2;
        }
        if (!main.active && !party.members().isEmpty()) main.setTooltip(Tooltip.create(label("notReady")));
        propose.visible = propose.active = queued && s.canPropose();
        if (propose.visible) {
            boolean duel = s.count()==2 && "3v3".equals(s.queuedArena());
            propose.setMessage(duel ? com.myriad.client.duel.DuelClient.text("lane") : lobby("propose"));
            propose.setTooltip(duel ? Tooltip.create(lobby("propose")) : null);
        }
    }
    @Override public void tick() {
        update();
        if (!queued && minecraft.gui.screen() == this && !SkillKeyGuide.locked())
            com.myriad.client.input.TacticalMapKeys.offerOnce(this);
    }
    private boolean stageHit(double mx,double my) {
        return mx>left+rail+20 && mx<x-20 && my>nav+25 && my<foot-31;
    }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean twice) {
        if (super.mouseClicked(e,twice)) return true;
        if(e.button()!=InputConstants.MOUSE_BUTTON_LEFT || !stageHit(e.x(),e.y())) return false;
        turning=true;
        moved=false;
        return true;
    }
    @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {
        if (!turning) return super.mouseDragged(e,dx,dy);
        if (Math.abs(dx)+Math.abs(dy)>0) {moved=true; model=true; stage.setYaw(stage.yaw()+(float)dx*2);}
        return true;
    }
    @Override public boolean mouseReleased(MouseButtonEvent e) {
        if (!turning) return super.mouseReleased(e);
        turning=false;
        if(!moved && stageHit(e.x(),e.y())) perform();
        return true;
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        if(!stageHit(mx,my)) return super.mouseScrolled(mx,my,dx,dy);
        model=true;
        zoom=Math.clamp(zoom+dy*.08,.72,1.08);
        return true;
    }

    private void showcase(GuiGraphicsExtractor g) {
        var hero=journal.showcase();
        var team=party.members();
        boolean painted=art.drawHero(g,width,height,PageArt.Theme.LOBBY,model||team.size()>1?null:hero.getId());
        atmosphere(g);
        int area=x-left-rail-8, high=foot-nav-34;
        if(!painted) {
            UUID me=minecraft.player==null?null:minecraft.player.getUUID();
            var others=team.stream().filter(m->!m.id().equals(me)).toList();
            companions.keySet().removeIf(id->others.stream().noneMatch(m->m.id().equals(id)));
            int count=others.size()+1;
            int spacing=area/Math.max(2,count+(count==4?1:0));
            for(int i=others.size()-1;i>=0;i--) {
                var member=others.get(i);
                int offset=count==2?spacing/2:(i%2==0?-1:1)*(i/2+1)*spacing;
                var companion=CharacterType.byId(member.showcase());
                int midX=center+offset;
                Astral.label(g,Component.literal(member.name()),midX,nav+12,spacing-4,1,Astral.GOLD);
                int cw=Math.min(area*2/3,spacing*3/2);
                if(companion!=null && !PageArt.lightweight() && spacing>=40) {
                    var friend=companions.computeIfAbsent(member.id(),id->new HeroStage());
                    friend.drawMember(g,companion,member.id(),center+offset-cw/2,nav+14,cw,high-12);
                } else {
                    int size=Math.min(56,spacing-2);
                    int yy=nav+high/2-size/2;
                    if(!CharacterPortrait.draw(g,companion,center+offset-size/2,yy,size,1))
                        Astral.icon(g,"friends",center+offset-size/2,yy,size);

                }
            }
            int mid=center-(count==2?spacing/2:0);
            int sw=(int)Math.round((count==1?area:Math.min(area,spacing*2))*zoom);
            int sh=(int)Math.round(high*zoom);
            int sy=nav+12+(high-sh)/2;
            if(PageArt.lightweight()) stage.drawStill(g,hero,mid-sw/2,sy,sw,sh);
            else stage.showcase(g,hero,mid-sw/2,sy,sw,sh);
        }
        g.fillGradient(0,foot-64,width,height,0x00051427,0xf8051427);
        var role=label(AiHeroPool.roleOf(hero).name()).copy().append("  ·  ").append(label(HeroFilters.difficulty(hero)));
        Astral.label(g,role,center,foot-27,area,1f,Astral.JADE);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float partial) {
        showcase(g);
        g.fillGradient(0,0,width,nav+18,0xf8071327,0x00071327);
        g.fill(left,nav+8,x+w,nav+9,PolishDraw.RULE);
        Astral.icon(g,"gem",left,5,nav);
        if(x+w-left>=475) Astral.label(g,title,left+nav+25,nav/2+5,46,1.12f,Astral.GOLD);
        PolishDraw.panel(g,x,y,w,h);
        var state = LobbyClient.snapshot();
        int ty = y + mapH + 31;
        var members = LobbyClient.party().members();
        if (members.isEmpty() && minecraft.player != null) members = List.of(new PartyStatePayload.Member(
                minecraft.player.getUUID(), minecraft.player.getGameProfile().name(), journal.showcase().getId(), false, false));
        for (var player : members) {
            int size = row - 3;
            CharacterPortrait.draw(g, CharacterType.byId(player.showcase()), x + 8, ty, size, 1);
            var status = label(player.leader() ? "leader" : members.size() == 1 ? "solo" : player.ready() ? "prepared" : "pending");
            int textX = x + size + (w - size) / 2;
            if (size >= 20) {
                Astral.label(g, Component.literal(player.name()), textX, ty + size / 4, w - size - 17, 1f, Astral.WHITE);
                Astral.label(g, Astral.body(status), textX, ty + size * 3 / 4, w - size - 17, 1f,
                        player.leader() ? Astral.GOLD : player.ready() ? Astral.JADE : Astral.MUTED);
            } else Astral.label(g, label("member", player.name(), status), textX,
                    ty + size / 2, w - size - 20, 1f, Astral.WHITE);
            ty += row;
        }
        var lines = new ArrayList<Component>();
        if (state == null) lines.add(lobby(retry ? "sync_timeout" : "sync"));
        else {
            if (queued) lines.add(lobby("position", state.position(), state.waitedSeconds() / 60,
                    String.format(java.util.Locale.ROOT, "%02d", state.waitedSeconds() % 60)));
            if (!state.reason().isBlank()) lines.add(lobby("reason." + state.reason()));
            if (LobbyClient.party().waitingForFit()) lines.add(label("fit"));
            if (!queued && !party.members().isEmpty() && !main.active) lines.add(label("notReady"));
            if (LobbyClient.party().confirmed()) lines.add(label("accepted", LobbyClient.party().accepted(), state.capacity()));
            var notice = LobbyClient.remakeNotice(state);
            if (notice != null) lines.add(notice);
        }
        if (keyConflict != null) lines.add(keyConflict);
        if(failed) lines.add(label("showcaseSaveFailed"));
        else if (MenuMotion.nowMs() < savedUntil)
            lines.add(label("showcaseUpdated",Component.translatable(journal.showcase().nameKey())));
        else if (lines.isEmpty() && stageHit(mx,my) && !turning && x-left-rail-50 >= font.width(label("heroGesture")))
            lines.add(label("heroGesture"));
        int py=nav+12;
        for(var line:lines) {
            int from=left+rail+5,to=x-40;
            g.fill(from,py,to,py+13,0xe4081528);
            Astral.label(g,line,(from+to)/2,py+6,to-from-6,1,Astral.WHITE);
            py+=13;
        }
        super.extractRenderState(g, mx, my, partial);
        if (state != null && !propose.visible)
            Astral.label(g, lobby("count", state.count(), state.capacity()), x + w / 2, y + h - nav - 21, w - 20, 1f, Astral.MUTED);
    }

    private static int rotatingSky() {
        return 1 + (int) (System.currentTimeMillis() / 180_000L % 4);
    }

    /** Panel-only lighting. Locked skies do not change the world clock or weather. */
    private void atmosphere(GuiGraphicsExtractor g) {
        boolean animate = Astral.enabled() && Astral.motion() && Option.UI_BACKGROUND.on();
        int sky = journal.sky != 0 ? journal.sky : animate ? rotatingSky() : initialSky;
        switch (sky) {
            case 1 -> {
                g.fillGradient(0, 0, width, height, 0x344E96C2, 0x51C8ECED);
                g.fillGradient(0, height / 3, width, height * 2 / 3, 0x00E0F1ED, 0x2EE0F1ED);
                g.fillGradient(0, height * 2 / 3, width, height, 0x2EE0F1ED, 0x00E0F1ED);
            }
            case 2 -> g.fillGradient(0, 0, width, height / 2, 0x1532A5CF, 0x00FFF6D0);
            case 3 -> g.fillGradient(0, 0, width, height, 0x5975327F, 0x42FF8D46);
            case 4 -> g.fillGradient(0, 0, width, height, 0xBB071139, 0x5C223B6C);
        }
        if (!animate || !Option.UI_PARTICLES.on()) return;
        long time = (MenuMotion.nowMs() - opened) * Option.UI_SPEED.value() / 100;
        int particles = Math.max(1, Option.UI_PARTICLES.value() * (8 + 4 * Option.UI_QUALITY.value()) / 100);
        int size = Math.clamp(height / 240, 1, 5);
        g.enableScissor(0, nav + 4, x - 2, height - nav);
        if (sky <= 2) {
            // Thin terraced banks drift along the horizon, leaving faces and controls clear.
            for (int i = 0; i < Math.min(6, particles); i++) {
                int span = x / (4 + i % 3);
                int px = (int) ((time / (62 + i * 7) + i * 199L) % (x + span)) - span;
                int py = height * (sky == 1 ? 60 + i * 4 : 32 + i * 5) / 100;
                int tint = sky == 1 ? 0x23E2FBFF : 0x18F5FAFF;
                g.fillGradient(px, py, px + span, py + size * 6, tint, 0x00DDF5FF);
                g.fillGradient(px + span / 5, py - size * 2, px + span * 3 / 4, py, 0x00DDF5FF, tint);
            }
        } else if (sky == 3) {
            for (int i = 0; i < particles; i++) {
                double phase = time * .0016 + i * 2.4;
                int px = (int) ((i * 131L + time / 32) % x + 12 * Math.sin(phase));
                int py = (int) ((i * 73L + time / (23 + i % 13)) % height);
                g.pose().pushMatrix().translate(px, py).rotate((float) phase);
                g.fill(-size, -size, size, size, 0xCDF3A2B2);
                g.fill(0, 0, size * 2, size, 0xE8FFDBD6);
                g.pose().popMatrix();
            }
        } else {
            // Tangents on concentric orbits, with a short trailing arc behind each head.
            for (int i = 0; i < particles; i++) {
                double angle = i * 2.4 + time * .00008;
                int r = height * (25 + i * 13 % 55) / 100;
                for (int k = 0; k < 4; k++) {
                    double a = angle - k * .023;
                    float px = x * .53f + (float) Math.cos(a) * r;
                    float py = height * .15f + (float) Math.sin(a) * r * .55f;
                    g.pose().pushMatrix().translate(px, py).scale(1f, .55f).rotate((float) a);
                    g.fill(0, -Math.max(1, r / 40), size, 1, ((170 - k * 41) << 24) | 0x9CCFFF);
                    g.pose().popMatrix();
                }
            }
        }
        if (!Option.FLASH_LIMIT.on()) skyEvent(g, time % 37_000, size);
        g.disableScissor();
    }

    /** One brief meteor and a separate distant rift per cycle. No callbacks or gameplay side effects. */
    private void skyEvent(GuiGraphicsExtractor g, long time, int size) {
        if (time >= 8_000 && time < 9_300) {
            float t = (time - 8_000) / 1300f;
            int alpha = Math.round(201 * (float) Math.sin(t * Math.PI));
            g.pose().pushMatrix().translate(x * (.93f - .32f * t), height * (.12f + .15f * t)).rotate(1.24f);
            g.fillGradient(-size, -height / 6, size, 0, 0x008CE3FF, (alpha << 24) | 0x8CE3FF);
            g.fill(-size, -size, size, size, (alpha << 24) | 0xFFFBDC);
            g.pose().popMatrix();
        } else if (time >= 22_000 && time < 24_400) {
            float light = (float) Math.sin((time - 22_000) * Math.PI / 2400);
            int length = Math.max(1, Math.round(height * .053f * light));
            int alpha = Math.round(155 * light);
            g.pose().pushMatrix().translate(x * .83f, height * .56f).rotate(.42f);
            for (int i = -3; i <= 3; i++) {
                int py = i * length / 3;
                int dx = i % 2 * size, spread = size * (4 - Math.abs(i));
                g.fill(dx - spread, py, dx + spread, py + length / 3 + 1, (alpha / 3 << 24) | 0x63BBFF);
                g.fill(dx - size, py, dx + size, py + length / 3 + 1, (alpha << 24) | 0xADF4F2);
            }
            g.pose().popMatrix();
        }
    }

    private static Component modeName(String mode) {
        if ("cloudforge".equals(mode)) return label("cloudforge");
        return mode.equals("training") ? Component.translatable("training.myriad.map.ground")
                : Component.literal(mode + "  ·  ").append(label(mode));
    }

    private static void landscape(GuiGraphicsExtractor g, String mode, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (mode.equals("cloudforge")) {
            cloudPicture(g, CLOUD, x, y, w, h);
            return;
        }
        var image = switch (mode) { case "3v3" -> LANE; case "5v5" -> RIFT; default -> TRAINING; };
        float aspect = image == RIFT ? 3 : 16f / 9;
        float u = Math.min(1, w / (h * aspect)), v = Math.min(1, h * aspect / w);
        g.blit(image, x, y, x + w, y + h, (1 - u) / 2, (1 + u) / 2, (1 - v) / 2, (1 + v) / 2);
    }

    // The upper left panel of the CF-1 landmarks board is the lane view.
    private static void cloudPicture(GuiGraphicsExtractor g, Identifier image, int x, int y, int w, int h) {
        float aspect = w / (1.5f * Math.max(1,h));
        float u = .245f * Math.min(1,aspect), v = .245f * Math.min(1,1/aspect);
        g.blit(image,x,y,x+w,y+h,.25f-u,.25f+u,.25f-v,.25f+v);
    }

    private static void map(GuiGraphicsExtractor g, String mode, int x, int y, int w, int h) {
        if (mode.isEmpty()) return;
        landscape(g, mode, x, y, w, h);
        g.fillGradient(x, y, x + w, y + h, 0x10061125, 0xFA061125);
        Astral.label(g, modeName(mode), x + w / 2, y + h - Math.min(10, h / 2), w - 6, 1.05f, Astral.WHITE);
    }

    /** The preview never mutates the host's arena or the retained queue ticket. */
    private static final class Modes extends PanelScreen {
        private static final List<String> MODES = List.of("1v1", "3v3", "cloudforge", "5v5", "ai");
        private final LobbyScreen parent;
        private String selected;
        private int left, span, top, cardW, cardH, bar;
        private PolishButton enter;

        Modes(LobbyScreen parent) {
            super(label("modes"), PanelAudio.Scene.LOBBY);
            this.parent = parent;
            var s=LobbyClient.snapshot();
            selected=s!=null && MODES.contains(s.arena())?currentMap(s):"3v3";
        }
        private static String currentMap(LobbyNetworking.Snapshot state) {
            return state.cloudforge() ? "cloudforge" : state.arena();
        }
        private boolean switching(LobbyNetworking.Snapshot s) {
            return s.switchable() && !selected.equals(currentMap(s))
                    && (selected.equals("3v3") || selected.equals("cloudforge"));
        }
        private static Component name(String mode) {
            if ("1v1".equals(mode)) return com.myriad.client.duel.DuelClient.text("entry");
            return "ai".equals(mode)?lobby("ai.title"):modeName(mode);
        }
        @Override public void onClose() { minecraft.gui.setScreen(parent); }
        private boolean allowed() {
            var s=LobbyClient.snapshot();
            if(s==null || s.participant() || "disabled".equals(s.reason())) return false;
            if(selected.equals("1v1")) return true; // DuelLobby validates each action independently.
            if(selected.equals("ai")) return LobbyClient.party().members().isEmpty();
            if (switching(s)) return true;
            return selected.equals(currentMap(s)) && (s.position()==0 || s.arena().equals(s.queuedArena()));
        }
        private void open() {
            if(!allowed()) return;
            if(selected.equals("1v1")) com.myriad.client.duel.DuelClient.open(this);
            else if(selected.equals("ai")) minecraft.gui.setScreen(new AiLobbyScreen(this));
            else {
                if (switching(LobbyClient.snapshot())) LobbyClient.send("lane_map", selected);
                onClose();
            }
        }
        @Override protected void buildPanel() {
            span=Math.min(width-24, Math.min(780,height*2));
            left=(width-span)/2;
            top=Math.max(34,(height-288)/2+32);
            cardW=(span-6*(MODES.size()-1))/MODES.size();
            cardH=Math.min(cardW+32,Math.min(190,height-top-98));
            bar=top+cardH+6;
            for(int i=0;i<MODES.size();i++) {
                String mode=MODES.get(i);
                int bx=left+i*(cardW+6);
                var image=Identifier.fromNamespaceAndPath("myriad", "textures/gui/lobby/mode_" + mode + ".png");
                boolean present=minecraft.getResourceManager().getResource(image).isPresent();
                place(mode,new HallButton(bx,top,cardW,cardH,mode.equals("1v1")?name(mode):label("previewMode",name(mode)),false,()->{
                    Modes.this.selected=mode;
                    updateActions();
                }) {
                    @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt) {
                        int x=bx;
                        boolean current=mode.equals(Modes.this.selected);
                        int h=cardH-38;
                        backdrop(g,Face.CARD,current);
                        if (present && "cloudforge".equals(mode)) cloudPicture(g,image,x+3,top+3,cardW-6,h);
                        else if(present) {
                            float aspect=(cardW-6)/(float)Math.max(1,h);
                            float u=Math.min(1,aspect), v=Math.min(1,1/aspect);
                            g.blit(image,x+3,top+3,x+cardW-3,top+h+3,(1-u)/2,(1+u)/2,(1-v)/2,(1+v)/2);
                        } else Astral.label(g,lobby("missing_map"),x+cardW/2,top+h/2,cardW-12,1,Astral.MUTED);
                        int color=current?Astral.JADE:Astral.GOLD;
                        Astral.label(g,name(mode),x+cardW/2,top+h+13,cardW-8,1,color);
                        var state=LobbyClient.snapshot();
                        boolean host=state!=null && mode.equals(currentMap(state));
                        boolean alternate = state!=null && state.switchable() && ("cloudforge".equals(mode) || "3v3".equals(mode));
                        Astral.label(g,mode.equals("1v1") ? com.myriad.client.duel.DuelClient.text("title") : lobby(mode.equals("ai")?"configure":host?"available":alternate?"choose_map":"preview_only"),
                                x+cardW/2,top+h+26,cardW-8,1,Astral.WHITE);
                    }
                });
            }
            var train=modeName("training");
            place("training",ui.button(left,bar,span/2-3,20,label("previewMode",train),PolishButton.Kind.SECONDARY,()->{
                selected="training"; updateActions();
            }));
            place("watch",ui.button(left+span/2+3,bar,span/2-3,20,lobby("spectate"),PolishButton.Kind.SECONDARY,
                    ()->minecraft.gui.setScreen(new WatchScreen(this))));
            place("back",ui.button(left,bar+68,span/3,20,label("back"),PolishButton.Kind.SECONDARY,this::onClose));
            enter=place("enter",ui.button(left+span/2,bar+68,span/2,20,label("queuePanel"),PolishButton.Kind.PRIMARY,()->{
                if(selected.equals("training")) {onClose();parent.training();} else open();
            }));
            primary(selected);
            updateActions();
        }
        private void updateActions() {
            var s=LobbyClient.snapshot();
            boolean train=selected.equals("training");
            enter.active=train?s!=null&&!s.participant()&&!"disabled".equals(s.reason())&&!"watching".equals(s.reason()):allowed();
            enter.setMessage(!enter.active?label("inactive"):train?lobby(s.training()?"training_controls":"train"):
                    selected.equals("1v1")?lobby("open_duel"):selected.equals("ai")?lobby("ai_fill"):switching(s)?lobby("choose_map"):label("queuePanel"));
        }
        @Override public void tick() { updateActions(); }
        @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
            art.draw(g,width,height,PageArt.Theme.LOBBY);
            Astral.icon(g,"gem",left,top-25,16);
            PolishDraw.text(g,title,left+22,top-21,span-24,Astral.GOLD);
            var s=LobbyClient.snapshot();
            Component info=selected.equals("training")?label("detail.training"):lobby("rules."+selected);
            PolishDraw.wrapped(g,info,left+2,bar+26,span-4,22,Astral.WHITE);
            Component status=s==null?lobby("sync"):selected.equals("1v1")?com.myriad.client.duel.DuelClient.text("rules"):selected.equals("training")?label("separate"):
                    selected.equals("ai")?LobbyClient.party().members().isEmpty()?lobby("ai.multi_rule_hint"):label("aiSolo"):
                    switching(s)?lobby("map_switch_hint"):!currentMap(s).equals(selected)?label("hostOnly",name(currentMap(s))):!s.reason().isBlank()?lobby("reason."+s.reason()):
                    lobby("count",s.count(),s.capacity());
            Astral.label(g,status,width/2,bar+56,span-4,1,enter.active?Astral.JADE:Astral.GOLD);
            super.extractRenderState(g,mx,my,dt);
        }
    }
}
