package com.myriad.client.gui.lobby;

import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.MatchResultsScreen;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelPage;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishControls.Page;
import com.myriad.client.state.MatchHistory;
import com.myriad.client.state.MatchHistory.Game;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.client.state.PlayerContacts;
import com.myriad.client.state.PlayerContacts.Player;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.Packets;
import com.myriad.network.payload.LobbyPeople;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Current-account history supplies statistics. Online status only comes from the same server session. */
public final class ProfileScreen extends PanelScreen {
    private static long sequence;
    private final Screen parent;
    private final Object connection;
    private final MatchHistory archive;
    private final PlayerContacts contacts;
    private final PanelPage<List<Game>> read = new PanelPage<>();
    private final Map<UUID,LobbyPeople.Row> online=new LinkedHashMap<>(), incoming=new LinkedHashMap<>();
    private List<Game> games;
    private List<Player> recent=List.of();
    private String query="", message="";
    private boolean ai, failed, dirty, loaded;
    private int tab,page,left,w,top,foot,frames,part;
    private long request;
    private final List<Component> lines=new ArrayList<>();

    public ProfileScreen(Screen parent,int tab) {
        super(t("profile"),PanelAudio.Scene.HISTORY);
        this.parent=parent;
        this.tab=tab;
        connection=minecraft.getConnection();
        archive=MatchResultsStore.archive(minecraft);
        contacts=archive==null?null:new PlayerContacts(archive);
    }
    private static Component t(String key,Object... args){return Component.translatable("myriad.profile."+key,args);}
    private static Component hero(String id){return id.isBlank()?t("unknown"):Component.translatable("character.myriad."+id);}
    @Override public void onClose(){ minecraft.gui.setScreen(parent); }
    @Override public void removed(){read.close();super.removed();}

    private void refresh() {
        if(archive==null || read.loading()) return;
        failed=false;
        read.load(archive.read(),minecraft,items->{
            games=items;
            recent=com.myriad.client.state.ClientPreferences.Option.SHOW_RECENT.on() ? PlayerContacts.recent(items) : List.of();
            dirty=true;
        },ex->{failed=true;dirty=true;});
    }
    private void poll(int index) {
        if(index==0) {incoming.clear();request=++sequence;}
        part=index;
        Packets.sendToServer(new LobbyNetworking.Action("party_people",Integer.toString(index),request));
    }
    public void receive(LobbyPeople result) {
        if (result.request()!=request || result.page()!=part || connection!=minecraft.getConnection()) return;
        for(var row:result.players()) incoming.put(row.id(),row);
        if ((long)(part+1)*LobbyPeople.SIZE<result.total()) {poll(part+1);return;}
        part=-1;
        if(!loaded || !online.equals(incoming)) {
            online.clear(); online.putAll(incoming); loaded=true;
            if(tab!=0) rebuildWidgets();
        }
    }
    @Override public void tick(){
        if(connection!=minecraft.getConnection() || minecraft.player==null || LobbyClient.snapshot()==null
                || LobbyClient.snapshot().participant()) {minecraft.gui.setScreen(null);return;}
        if(tab!=0 && frames++%40==0) poll(0);
        if(dirty){dirty=false;page=0;rebuildWidgets();}
    }
    @Override protected void buildPanel(){
        if(games==null&&!failed) refresh();
        left=Math.max(9,(width-Math.min(660,height*2))/2);
        w=width-2*left;
        top=Math.max(32,(height-316)/2+28);
        foot=Math.min(height-29,top+266);
        int bw=(w-28)/5;
        String[] tabs={"profile","recent","online","stars","blocked"};
        for(int i=0;i<tabs.length;i++){
            int index=i;
            place(tabs[i],ui.button(left+bw*i,top-25,bw,20,t(tabs[i]),Kind.TAB,()->{
                tab=index;page=frames=0;query="";message="";rebuildWidgets();
            }).selected(tab==i));
        }
        place("close",ui.icon(left+w-22,top-25,20,Component.translatable("gui.back"),"close",this::onClose));
        lines.clear();
        if(archive==null){lines.add(t("unknown"));return;}
        if(tab==0) stats(); else contacts();
        if(failed)place("retry",ui.button(left+w-88,foot,88,20,t("retry"),Kind.SECONDARY,this::refresh));
        primary(tabs[tab]);
    }

    private void stats(){
        place("duels", ui.button(left, foot, 96, 20, Component.translatable("myriad.duel.report.history"),
                Kind.SECONDARY, () -> com.myriad.client.duel.DuelResults.openHistory(this)));
        int bx=left+10;
        place("type",ui.button(left+w-109,top+7,99,20,t(ai?"ai":"human"),Kind.SECONDARY,()->{
            ai=!ai;rebuildWidgets();
        }));
        if(games==null)return;
        var recentGames=games.stream().filter(game->game.sheet().hasAi()==ai).toList();
        if(recentGames.isEmpty()){lines.add(t("empty"));return;}
        int n=recentGames.size();
        long decided=recentGames.stream().filter(game->!game.sheet().winner().isBlank()).count();
        long wins=recentGames.stream().filter(Game::victory).count();
        String rate=decided==0?"—":String.format(Locale.ROOT,"%.1f%%",100.0*wins/decided);
        var roles=recentGames.stream().collect(Collectors.groupingBy(g->g.self().character(),Collectors.counting()));
        var most=roles.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed()
                .thenComparing(Map.Entry::getKey)).limit(3).map(e->hero(e.getKey()).getString()).collect(Collectors.joining(" · "));
        var honors=recentGames.stream().flatMap(g->g.report().seats().get(g.report().self()).honors().stream())
                .distinct().map(k->Component.translatable("screen.myriad.report.honor."+k).getString()).collect(Collectors.joining(" · "));
        lines.add(t("range",recentGames.getLast().date().toString(),recentGames.getFirst().date().toString(),n));
        lines.add(t("score",rate,decided,String.format(Locale.ROOT,"%.1f / %.1f / %.1f",
                recentGames.stream().mapToInt(g->g.self().kills()).average().orElseThrow(),
                recentGames.stream().mapToInt(g->g.self().deaths()).average().orElseThrow(),
                recentGames.stream().mapToInt(g->g.self().assists()).average().orElseThrow())));
        lines.add(t("main",most));
        lines.add(t("awards",honors.isBlank()?"—":honors));
        int y=top+91;
        int row=Math.min(28,(foot-y-3)/5);
        for(int i=0;i<Math.min(5,n);i++) {
            var game=recentGames.get(i);
            var r=game.self();
            var result=t(game.sheet().winner().isBlank()?"draw":game.victory()?"win":"loss");
            var title=Component.literal(game.date()+"    ").append(hero(r.character())).append("    ").append(result)
                    .append("     "+r.kills()+" / "+r.deaths()+" / "+r.assists());
            place("match"+i,ui.button(bx,y+row*i,w-20,row,title,Kind.ROW,()->minecraft.gui.setScreen(
                    new MatchResultsScreen(game.sheet(),game.report(),game.recap(),this,false).withLives(game.lives()))));
        }
    }

    private void contacts(){
        int x=left+9;
        place("search",ui.search(x,top+7,w-18,19,t("find"),query,value->{query=value;dirty=true;}));
        var source=switch(tab) {
            case 1->recent;
            case 4->contacts.blocked();
            case 2->online.values().stream().map(row->new Player(row.id(),row.name(),"",false)).toList();
            default->contacts.favorites();
        };
        var term=query.toLowerCase(Locale.ROOT).strip();
        var players=source.stream().filter(p->p.name().toLowerCase(Locale.ROOT).contains(term)
                || name(p).toLowerCase(Locale.ROOT).contains(term)
                || p.id().toString().startsWith(term)).toList();
        if(players.isEmpty() && loaded) lines.add(t("nobody"));
        int rows=Math.max(1,(foot-top-37)/29);
        var sheet=Page.of(players.size(),rows,page);
        page=sheet.index();
        for(int i=sheet.first();i<sheet.end();i++) {
            var p=players.get(i);
            var live=online.get(p.id());
            int y=top+31+(i-sheet.first())*29;
            String status=live==null?loaded?"offline":"sync":live.grouped()?"grouped":live.available()?"online":"busy";
            var who=Component.literal(name(p)+"  ·  ").append(live != null && live.available()
                    ? Component.translatable("myriad.ui.invite_ready").withColor(0x75E5C7) : t(status).copy().withColor(0xA6B5C4));
            if(!p.role().isEmpty()) who.append("  ").append(hero(p.role())).append("  ").append(t(p.ally()?"ally":"enemy"));
            var row=place("player"+p.id(),ui.button(x,y,w-150,26,who,Kind.ROW,()->{
                query=p.id().toString();dirty=true;
            }));
            row.setTooltip(net.minecraft.client.gui.components.Tooltip.create(who.copy().append("\n"+p.id()).append("  ").append(t(status))));
            place("block"+p.id(),ui.button(left+w-138,y,29,26,t(contacts.blocked(p.id())?"unblock":"block"),Kind.DANGER,()->{
                if(contacts.block(p.id(),name(p))) {
                    var current=LobbyClient.party();
                    if(current.inviterId().equals(p.id())) LobbyNotices.ignore(current.invitation());
                    LobbyNotices.record(LobbyNotices.Level.INFO,"privacy",LobbyNotices.t("saved"));
                } else message="error";
                rebuildWidgets();
            })).active=!contacts.readOnly();
            place("star"+p.id(),ui.button(left+w-106,y,30,26,Component.literal(contacts.favorite(p.id())?"★":"☆"),
                    Kind.SECONDARY,()->{
                message=contacts.toggle(p.id(),name(p))?"":"error";
                rebuildWidgets();
            }).selected(contacts.favorite(p.id()))).active=!contacts.readOnly();
            place("invite"+p.id(),ui.button(left+w-72,y,62,26,t(live!=null&&live.available()?"invite":status),Kind.PRIMARY,()->{
                var fresh=online.get(p.id());
                if(fresh!=null && fresh.available() && connection==minecraft.getConnection()){
                    online.put(p.id(),new LobbyPeople.Row(p.id(),fresh.name(),fresh.grouped(),false));
                    LobbyClient.invite(p.id());message="requested";poll(0);rebuildWidgets();
                }
            })).active=loaded && live!=null && live.available();
        }
        place("prev",ui.button(left,foot,29,20,Component.literal("‹"),Kind.SECONDARY,()->{page--;rebuildWidgets();})).active=sheet.hasPrevious();
        place("next",ui.button(left+34,foot,29,20,Component.literal("›"),Kind.SECONDARY,()->{page++;rebuildWidgets();})).active=sheet.hasNext();
        if(contacts.readOnly())message="error";
    }
    private String name(Player p) {return online.containsKey(p.id())?online.get(p.id()).name():p.name();}

    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt){
        art.draw(g,width,height,PageArt.Theme.REPORT);
        panel(g,left,top,w,foot-top-3);
        if(tab==0 && minecraft.player!=null) {
            int x=left+10;
            var hero=HeroJournal.get().showcase();
            com.myriad.client.overlay.CharacterPortrait.draw(g,hero,x,top+5,24,1);
            text(g,Component.literal(minecraft.player.getGameProfile().name()+"  ·  ").append(Component.translatable(hero.nameKey())),
                    x+30,top+12,w-156,GOLD);
        }
        for(int i=0;i<lines.size();i++) text(g,lines.get(i),left+12,top+35+13*i,w-24,i==1?JADE:TEXT);
        String tip=failed?"error":read.loading() || tab!=0&&!loaded?"sync":message;
        if(!tip.isEmpty()) text(g,t(tip),left+102,foot+6,w-196,failed?DANGER:MUTED);
        super.extractRenderState(g,mx,my,dt);
    }
}
