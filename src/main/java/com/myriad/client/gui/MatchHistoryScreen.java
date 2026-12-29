package com.myriad.client.gui;

import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.state.MatchHistory;
import com.myriad.client.state.MatchHistory.Game;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.astral.Astral.*;

/** The archive never grants live actions. All disk operations run on the history worker. */
public final class MatchHistoryScreen extends ResultView {
    private final Screen parent;
    private final MatchHistory history;
    private final PageArt art=new PageArt();
    private MatchHistory.Library library;
    private List<Game> visible=List.of();
    private String mode,role;
    private LocalDate start,end;
    private int page,rows,x,w,type,proposed;
    private boolean busy,dirty,stars,confirmClear,removing;
    private String message="",summary="",detail="",build="";
    private Game editing;
    private EditBox note;
    private int[] trend=new int[0];

    public MatchHistoryScreen(Screen parent,MatchHistory history){
        super("history");this.parent=parent;this.history=history;
    }
    private void read(){
        busy=true;
        history.library().whenCompleteAsync((list,ex)->{
            busy=false;library=list;dirty=true;
            if(ex!=null)message=tr("io_error").getString();
        },minecraft);
    }
    private void run(CompletableFuture<?> work){
        if(busy)return;
        busy=true;message="";
        work.whenCompleteAsync((ok,ex)->{
            busy=false;
            if(ex!=null||Boolean.FALSE.equals(ok)){
                message=tr("io_error").getString();
                proposed=0;confirmClear=false;dirty=true;
                if(editing==null)read();
                return;
            }
            editing=null;removing=confirmClear=false;proposed=0;
            read();
        },minecraft);
    }
    @Override public void tick(){if(dirty){dirty=false;rebuildWidgets();}}
    @Override protected void init(){
        x=Math.max(10,(width-620)/2);w=width-x*2;
        rows=Math.max(1,(height-167)/22);
        action(x+w-68,8,68,18,Component.translatable("gui.back"), Face.BACK, this::onClose);
        if(library==null){if(!busy&&message.isBlank())read();return;}
        if(editing!=null){
            var key=editing.report().round();
            note=addRenderableWidget(new EditBox(font,x+8,78,w-16,20,tr("note")));
            note.setHint(tr("note"));note.setMaxLength(96);note.setValue(library.notes().getOrDefault(key,""));
            action(x+8,108,w/2-12,20,tr("keep"), Face.PRIMARY, ()->{if(!busy)run(history.star(editing,true,note.getValue()));}).active=!busy;
            action(x+w/2+4,108,w/2-12,20,tr(removing?"remove_yes":"unstar"), Face.DANGER, ()->{
                if(removing){if(!busy)run(history.star(editing,false,""));}
                else{removing=true;rebuildWidgets();}
            }).active=!busy&&library.stars().contains(key);
            return;
        }
        if(proposed>0||confirmClear){
            action(x+8,114,w/2-12,20,Component.translatable("gui.cancel"), Face.BACK, this::onClose).active=!busy;
            boolean discards = confirmClear || proposed < library.ordinary().size();
            action(x+w/2+4,114,w/2-12,20,tr("confirm_clear"), discards ? Face.DANGER : Face.PRIMARY, ()->{
                if(!busy)run(confirmClear?history.clear():history.retain(library,proposed));
            }).active=!busy;
            return;
        }
        int col=w/3;
        action(x,32,col-2,18,tr("mode",mode==null?tr("all"):map(mode)), Face.FIELD, mode!=null,
                ()->{mode=next(mode,g->g.report().arena());filter();});
        action(x+col,32,col-2,18,tr("hero",role==null?tr("all"):hero(role)), Face.FIELD, role!=null,
                ()->{role=next(role,g->g.self().character());filter();});
        action(x+2*col,32,col,18,tr("type"+type), Face.FIELD, type!=0,()->{type=(type+1)%3;filter();});
        action(x,53,col-2,18,tr("fromDay",start==null?"—":start), Face.FIELD, start!=null,()->{start=next(start,Game::date);filter();});
        action(x+col,53,col-2,18,tr("toDay",end==null?"—":end), Face.FIELD, end!=null,()->{end=next(end,Game::date);filter();});
        action(x+2*col,53,col,18,tr("stars",library.stars().size()), Face.TOGGLE, stars,()->{stars=!stars;filter();});
        visible=library.games().stream().filter(g->(!stars||library.stars().contains(g.report().round()))
                &&(mode==null||g.report().arena().equals(mode)) && (role==null||role.equals(g.self().character()))
                &&(type==0||g.sheet().hasAi()==(type==2))&&(start==null||!g.date().isBefore(start))
                &&(end==null||!g.date().isAfter(end))).toList();
        summarize();
        page=Math.clamp(page,0,Math.max(0,(visible.size()-1)/rows));
        for(int i=0;i<rows&&page*rows+i<visible.size();i++){
            var game=visible.get(page*rows+i);
            var key=game.report().round();
            int y=120+22*i;
            var line=Component.literal(game.date()+"  "+map(game.report().arena())+(game.sheet().hasAi()?" AI":"")+"  ")
                    .append(tr(game.sheet().winner().isEmpty()?"draw":game.victory()?"win":"loss"))
                    .append("  "+hero(game.self().character())+"  "+kda(game.self())+"  "+clock(game.sheet().durationSeconds()));
            textButton(x,y,w-33,20,line, Face.ROW, false,()->minecraft.gui.setScreen(
                    new MatchResultsScreen(game.sheet(),game.report(),game.recap(),this,false).withLives(game.lives()).build(game.loadout())))
                    .setTooltip(Tooltip.create(line.copy().append("\n"+library.notes().getOrDefault(key,""))));
            boolean starred = library.stars().contains(key);
            action(x+w-30,y,30,20,Component.literal(starred?"★":"☆"), Face.ICON, starred, ()->{
                editing=game;removing=false;rebuildWidgets();
            }).setTooltip(Tooltip.create(tr("keep")));
        }
        action(x,height-27,21,19,Component.literal("‹"), Face.COMPACT, ()->turn(-1)).active=page>0;
        action(x+61,height-27,21,19,Component.literal("›"), Face.COMPACT, ()->turn(1)).active=(page+1)*rows<visible.size();
        int bw=(w-85)/3;
        action(x+85,height-27,bw-2,19,tr("cap",library.limit()), Face.SECONDARY, ()->{
            proposed=switch(library.limit()){case 100->500;case 500->1000;default->100;};rebuildWidgets();
        }).active=!busy;
        action(x+85+bw,height-27,bw-2,19,tr("export"), Face.SECONDARY, ()->{
            busy=true;rebuildWidgets();
            history.export(visible).whenCompleteAsync((path,ex)->{
                message=ex==null?tr("exported",path.getFileName().toString()).getString():tr("io_error").getString();
                busy=false;dirty=true;
            },minecraft);
        }).active=!busy&&!visible.isEmpty();
        action(x+85+2*bw,height-27,bw,19,tr("clear"), Face.DANGER, ()->{confirmClear=true;rebuildWidgets();})
                .active=!busy&&!library.ordinary().isEmpty();
    }
    private String average(java.util.function.ToIntFunction<Game> value){
        var avg=visible.stream().mapToInt(value).filter(n->n>=0).average();
        return avg.isPresent()?String.format(Locale.ROOT,"%.1f",avg.getAsDouble()):"—";
    }
    private String common(Function<Game,String> key){
        return visible.stream().map(key).filter(s->!s.isBlank()).collect(Collectors.groupingBy(s->s,Collectors.counting()))
                .entrySet().stream().max(java.util.Map.Entry.comparingByValue()).map(java.util.Map.Entry::getKey).orElse("");
    }
    private void summarize(){
        if(visible.isEmpty()){summary=detail=build="";trend=new int[0];return;}
        long n=visible.stream().filter(g->!g.sheet().winner().isBlank()).count();
        var rate=n==0?"—":String.format(Locale.ROOT,"%.1f%%",100d*visible.stream().filter(Game::victory).count()/n);
        var kda=average(g->g.self().kills())+" / "+average(g->g.self().deaths())+" / "+average(g->g.self().assists());
        summary=tr("sample",visible.size(),rate,n,kda).getString();
        long best=visible.stream().filter(g->g.report().seats().get(g.report().self()).honors().stream()
                .anyMatch(s->s.equals("mvp")||s.equals("svp"))).count();
        detail=tr("means",average(g->g.self().heroDamage()),average(g->g.self().damageTaken()),
                average(g->g.report().seats().get(g.report().self()).healing()),best).getString();
        String pattern=role==null?"":common(Game::loadout);
        build=tr("pattern",hero(common(g->g.self().character())),visible.getFirst().date(),
                role==null?tr("filterFirst"):pattern.isEmpty()?tr("missing"):pattern).getString();
        trend=visible.stream().limit(12).mapToInt(g->g.self().heroDamage()).toArray();
    }
    private <T>T next(T value,Function<Game,T> key){
        var list=library.games().stream().map(key).distinct().toList();
        int i=value==null?0:list.indexOf(value)+1;
        return i==list.size()?null:list.get(i);
    }
    private void filter(){page=0;turn(0);}
    private void turn(int by){page+=by;message="";rebuildWidgets();}
    @Override public void onClose(){
        if(editing!=null||proposed>0||confirmClear){
            editing=null;proposed=0;confirmClear=removing=false;message="";rebuildWidgets();
        }else minecraft.gui.setScreen(parent);
    }
    @Override public void removed(){art.close();super.removed();}
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(dy==0||library==null||editing!=null||confirmClear||proposed>0)return false;
        turn(dy>0?-1:1);return true;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt){
        art.draw(g,width,height,PageArt.Theme.REPORT);
        PolishDraw.panel(g,x-6,4,w+12,height-8);
        heading(g,title.getString(),x+6,17,w-84,GOLD,1.35f);
        if(!message.isEmpty())center(g,message,x,height-37,w,JADE);
        if(library==null){center(g,tr(busy?"loading":"io_error").getString(),x,height/2,w,MUTED);}
        else if(editing!=null){
            label(g,editing.date()+" · "+hero(editing.self().character())+" · "+kda(editing.self()),x+9,42,w-18,GOLD);
            label(g,tr(removing?"removeHint":"noteHint").getString(),x+9,61,w-18,MUTED);
        }else if(proposed>0||confirmClear){
            int size=library.ordinary().size();
            PolishDraw.wrapped(g,tr(confirmClear?"clearNormal":"evict",size,proposed,Math.max(0,size-proposed)),x+12,50,w-24,60,GOLD);
        }else{
            int sw=w>425?w-100:w;
            label(g,summary,x,81,sw,GOLD);label(g,detail,x,95,sw,JADE);label(g,build,x,108,w,WHITE);
            if(sw<w&&trend.length>0){
                int max=Math.max(1,java.util.Arrays.stream(trend).max().orElse(1));
                for(int i=0;i<trend.length;i++){
                    int px=x+w-6-i*7;
                    g.fill(px,100-22*trend[i]/max,px+4,100,i==0?GOLD:JADE);
                }
                if(mx>x+sw&&my>=76&&my<103)g.setTooltipForNextFrame(font.split(tr("trend"),144),mx,my);
            }
            if(visible.isEmpty())center(g,tr("empty").getString(),x,142,w,MUTED);
            center(g,(page+1)+"/"+Math.max(1,Math.ceilDiv(visible.size(),rows)),x+22,height-17,38,MUTED);
        }
        super.extractRenderState(g,mx,my,dt);
    }
}
