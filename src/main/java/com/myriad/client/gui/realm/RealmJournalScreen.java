package com.myriad.client.gui.realm;

import com.myriad.character.CharacterType;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.MatchResultsScreen;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MatchHistory;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.game.realm.exploration.JournalFile;
import com.myriad.game.realm.exploration.RealmJournal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import static com.myriad.client.gui.polish.PolishDraw.*;
import static com.myriad.game.realm.exploration.RealmJournal.*;

/** Account-local atlas. Available before joining a world. No packet or camera actions. */
public final class RealmJournalScreen extends PanelScreen {
    private static final String[] FIELDS = {"region","law","route","life","event","boss","history","secret","wonder"};
    private static final int[][] GROUPS = {{0,1,7},{4,2,3},{5,6,3},{0,7,8},{6,1,9},{5,4,2},{7,8,9},{3,5,7}};
    private final Screen parent;
    private final UUID owner;
    private final JournalFile store;
    private final RealmJournal journal;
    private final RealmChart chart = new RealmChart();
    private final List<FormattedCharSequence> lines = new ArrayList<>();
    private final Object connection;
    private int tab, selected, view, hall, logs, compare = 1, slot, audience, offset, round;
    private int left, top, span, high, rail, right, body, row, buttons, capacity;
    private boolean lite = PageArt.lightweight(), wrong, dragging, failed, waiting;
    private float scale;
    private long pulse;
    private List<MatchHistory.Game> reports;

    public static Component t(String key, Object... values) {
        return Component.translatable("myriad.journal." + key, values);
    }

    public static void titleBackdrop(GuiGraphicsExtractor g, int width, int height) {
        RealmChart.backdrop(g, width, height);
    }

    public RealmJournalScreen(Screen parent) {
        super(t("title"), PanelAudio.Scene.ARCHIVE);
        this.parent = parent;
        owner = minecraft.getUser().getProfileId();
        connection = minecraft.getConnection();
        store = RealmJournalClient.file();
        journal = store.journal();
    }

    private boolean current() {
        return owner.equals(minecraft.getUser().getProfileId()) && connection == minecraft.getConnection();
    }
    @Override public void tick() {
        if (!current()) minecraft.gui.setScreen(null);
    }
    @Override public void onClose() { minecraft.gui.setScreen(current() ? parent : null); }

    private World world() { return WORLDS.get(selected); }
    private void reset() { offset = 0; wrong = false; rebuildWidgets(); }
    private void select(int n) {
        selected = n;
        if (compare == n) compare = (n + 1) % 11;
        reset();
    }
    private void save(Runnable update) {
        if (store.readOnly() || !current()) return;
        update.run();
        store.save();
        reset();
    }
    private void line(Component value) {
        lines.addAll(font.split(value, Math.max(1, (int)(body / scale))));
    }
    private void line(String key, Object... args) { line(t(key, args)); }
    private void field(int i) {
        line(t("topic" + i).copy().append("  ·  ").append(t(FIELDS[i] + selected)));
    }
    private void action(String id, int index, int count, Component label, boolean enabled, Runnable effect) {
        int w = body/count;
        place(id, ui.button(right+w*index, buttons, w-2, row, label, Kind.SECONDARY, effect)).active = enabled;
    }
    private void edit(String id, int index, int count, boolean enabled, Runnable effect) {
        action(id, index, count, t(id), enabled && !store.readOnly(), () -> save(effect));
    }
    private void options(String key, int n, int selectedIndex, IntConsumer pick) {
        place(key, ui.dropdown(right, top+row*2+12, body, row,
                IntStream.range(0,n).mapToObj(i -> t(key+i)).toList(), selectedIndex, pick));
    }

    @Override protected void buildPanel() {
        span = Math.min(860, width-12);
        high = Math.min(508, height-10);
        left = (width-span)/2;
        top = (height-high)/2;
        row = Math.clamp(high/16,14,24);
        rail = Math.clamp(span/3,88,278);
        right = left+rail+12;
        body = span-rail-20;
        buttons = top+high-2*row-12;
        int lineTop = top+row*3+18;
        scale = Option.TEXT_SCALE.value()/100f;
        capacity = Math.max(1, (int)((buttons-lineTop-2)/(scale*(font.lineHeight+2))));
        lines.clear();
        place("world", ui.dropdown(left+6,top+5,rail-4,row,
                WORLDS.stream().map(w -> t("world"+w.ordinal())).toList(), selected, this::select));
        primary("world");
        place("back", ui.button(left+span-57, top+5, 51, row, Component.translatable("gui.back"), Kind.SECONDARY, this::onClose));
        int w = (span-10)/6;
        for (int n = 0; n < 6; n++) {
            int i = n;
            place("tab"+i, ui.button(left+6+w*i, top+row+8, w-2, row, t("tab"+i), Kind.TAB,
                    () -> { tab = i; reset(); })).selected(i == tab);
        }
        place("mode",ui.button(left+6,buttons+row+4,rail-4,row,t(lite?"map":"list"),Kind.SECONDARY,
                () -> { lite = !lite; rebuildWidgets(); }));
        switch (tab) {
            case 0 -> atlas();
            case 1 -> study();
            case 2 -> journey();
            case 3 -> log();
            case 4 -> home();
            case 5 -> card();
            default -> throw new IllegalStateException();
        }
        int pages = Math.max(1,Math.ceilDiv(lines.size(), capacity));
        offset = Math.clamp(offset, 0, pages-1);
        int y = buttons+row+4, bw = Math.min(88,(body-46)/2);
        place("previous",ui.button(right,y,bw,row,t("back"),Kind.SECONDARY,
                () -> { offset--; rebuildWidgets(); })).active = offset > 0;
        place("next",ui.button(right+body-bw,y,bw,row,t("forward"),Kind.SECONDARY,
                () -> { offset++; rebuildWidgets(); })).active = offset+1 < pages;
    }

    private void atlas() {
        options("view", 3, view, i -> { view = i; reset(); });
        if (view == 2) {
            line("fusion");
            boolean any = false;
            for (int i = 0; i < GROUPS.length; i++) {
                var group = GROUPS[i];
                if (IntStream.of(group).noneMatch(w -> w == selected) || IntStream.of(group).noneMatch(w -> w == compare)) continue;
                any = true;
                line(t("fuse"+i).copy().append("  ·  ").append(t("world"+group[0])).append(" / ")
                        .append(t("world"+group[1])).append(" / ").append(t("world"+group[2])));
            }
            if (!any) line("noFusion");
            place("pair", ui.dropdown(right,buttons,body,row,WORLDS.stream().map(w -> t("world"+w.ordinal())).toList(),
                    compare, i -> { compare = i == selected ? (i+1)%11 : i; reset(); }));
            return;
        }
        if (view == 0) {
            line("guide");
            line("rule"+selected);
            line(world()==World.SKY ? "clock_sky" : "clock");
            for (int i = 0; i < 6; i++) field(i);
        } else {
            field(6);
            line("bond", t("bond"+selected));
            if (journal.studied(world(),Topic.HISTORY)) {
                field(7);
                line("story"+selected);
            } else line("hidden");
            if (journal.completed(world())) field(8);
        }
        action("learn",0,1,t("learn"),true,() -> { tab = 1; reset(); });
    }

    private void study() {
        var topic = journal.next(world());
        if (topic == null) {
            line("paper");
            line("story"+selected);
            field(8);
            line("achievement", t("item"+selected));
            action("home",0,1,t("tab4"),true,() -> { tab = 4; hall = 0; reset(); });
            return;
        }
        if (!journal.available(world())) { line(selected == 10 ? "final" : "threshold"); return; }
        if (selected == 10 && topic == Topic.WONDER && journal.fragments() != 10) { line("need"); return; }
        int n = topic.ordinal();
        line("challenge", t("world"+selected));
        line(t("topic"+n).copy().append("   +"+topic.weight+"%"));
        if (wrong) line("miss");
        else if (n >= 7) line("story"+selected);
        else line("paper");
        int correct = Math.floorMod(java.util.Objects.hash(owner,selected,n),3);
        for (int i = 0; i < 3; i++) {
            int answer = (selected + Math.floorMod(i-correct,3)*3)%11;
            String term = t(FIELDS[n]+answer).getString().split("[、,]",2)[0];
            action("answer"+i,i,3,Component.literal(term),!store.readOnly(),() -> {
                if (answer == selected) save(() -> journal.study(world(),topic));
                else { wrong = true; offset = 0; rebuildWidgets(); }
            });
        }
    }

    private void journey() {
        line("level",journal.level(),t("rank"+journal.rank()));
        if (journal.level()==60) line("done");
        line("progress",journal.fragments());
        for (int i = 0; i < 10; i++)
            line(Component.literal((journal.chapter(i) ? "◆ " : "◇ ")+i+"  ").append(t("chapter"+i)));
        for (var topic : Topic.values())
            line(Component.literal(journal.studied(world(),topic) ? "◆ " : "◇ ").append(t("topic"+topic.ordinal()))
                    .append("  "+topic.weight+"%"));
        action("learn",0,1,t("learn"),true,() -> { tab = 1; reset(); });
    }

    private void log() {
        options("logs", 2, logs, i -> { logs = i; reset(); });
        if (logs == 0) {
            var events = journal.snapshot().entries().reversed();
            line("obsCap", LIMIT);
            if (events.isEmpty()) line("empty");
            for (var entry : events) {
                line(Component.literal("#"+entry.session().toString().substring(0,8)+"  "+entry.tick()/20+"s  ")
                        .append(t("world"+entry.world().ordinal())).append(" · ").append(t("obs"+entry.event().ordinal())));
            }
            place("record",ui.toggle(right,buttons,body*2/3-2,row,t("record"),journal.recording(),
                    b -> save(() -> journal.record(b)))).active = !store.readOnly();
            edit("remove",2,3,!events.isEmpty(),() -> journal.remove(events.getFirst()));
            return;
        }
        var archive = MatchResultsStore.archive(minecraft);
        if (archive == null) { line("offline"); return; }
        if (failed) { line("unavailable"); return; }
        if (reports == null) {
            line("loading");
            if (!waiting) {
                waiting = true;
                archive.library().whenCompleteAsync((library, error) -> {
                    waiting = false;
                    if (!current()) return;
                    failed = error != null;
                    if (!failed) reports = library.games();
                    if (minecraft.gui.screen() == this) rebuildWidgets();
                }, minecraft);
            }
            return;
        }
        if (reports.isEmpty()) { line("empty"); return; }
        var game = reports.get(round);
        var report = game.report();
        var self = game.self();
        var hero = CharacterType.byId(self.character());
        line(Component.literal((round+1)+"/"+reports.size()+"  "+game.date()+"  "+report.arena()+"  #"
                +report.round().toString().substring(0,8)));
        if (hero != null) line(Component.translatable(hero.nameKey()).append("  ·  ")
                .append(Component.translatable("screen.myriad.train.faction_"+self.faction())));
        for (int i = 0; i < report.events().size(); i++) {
            var e = report.events().get(i);
            if (e.actor() == report.self() || e.victim() == report.self() || e.helpers().contains(report.self()))
                line(Component.literal("#"+(i+1)+"  "+e.second()+"s  ").append(t("kind"+e.kind().ordinal())));
        }
        line("report");
        action("prev",0,3,t("prev"),round > 0,() -> { round--; reset(); });
        action("openReport",1,3,t("openReport"),true,() -> {
            if (current()) minecraft.gui.setScreen(new MatchResultsScreen(game.sheet(),report,game.recap(),this,false)
                    .withLives(game.lives()));
        });
        action("nextRound",2,3,t("next"),round+1 < reports.size(),() -> { round++; reset(); });
    }

    private void home() {
        options("hall",3,hall,i -> { hall = i; reset(); });
        var data = journal.snapshot();
        boolean earned = journal.completed(world());
        if (hall == 2) {
            if (!journal.completed(World.END)) line("gate");
            else if (!data.visited()) edit("enter",0,1,true,journal::visit);
            else {
                line("hello");
                for (int i = 0; i < 10; i++) line(t("world"+i).copy().append(" · ").append(t("gift"+i)));
            }
            return;
        }
        if (!earned) line("locked");
        if (hall == 1) {
            World pet = data.companion();
            if (earned) line("pet"+selected);
            if (pet != null) {
                line("treat",data.treats().get(pet.ordinal()));
                line("pet"+pet.ordinal());
            }
            edit("follow",0,3,earned && pet != world(),() -> journal.follow(world()));
            edit("feed",1,3,pet != null && data.treats().get(pet.ordinal()) < 3,journal::feed);
            edit("rest",2,3,pet != null,() -> journal.follow(null));
        } else {
            if (data.room() != null) line("room"+data.room().ordinal());
            if (earned) line(t("item"+selected).copy().append(" · ").append(t("room"+selected)));
            line("roomOpen");
            int cell = (rail-6)/3;
            for (int n = 0; n < 9; n++) {
                int i = n;
                var item = data.exhibits().stream().filter(e -> e.slot() == i).findFirst();
                place("cell"+i,ui.button(left+7+(i%3)*cell,top+row*2+14+(i/3)*(row+2),cell-2,row,
                        item.map(e -> t("item"+e.world().ordinal())).orElse(Component.literal("· "+(i+1))),
                        Kind.ROW,() -> { slot = i; reset(); })).selected(i == slot);
            }
            if (data.exhibits().stream().anyMatch(e -> e.slot() == slot))
                place("interact",ui.button(left+7,top+row*2+16+3*(row+2),rail-8,row,t("interact"),
                        Kind.SECONDARY,() -> pulse = System.nanoTime()));
            edit("theme",0,3,earned,() -> journal.theme(world()));
            edit("place",1,3,earned,() -> journal.place(world(),slot));
            edit("remove",2,3,data.exhibits().stream().anyMatch(e -> e.slot()==slot),() -> journal.takeDown(slot));
        }
    }

    private void card() {
        var data = journal.snapshot();
        int index = data.pins().indexOf(world());
        options("bg",journal.completed(world()) ? 5 : 4,Math.min(data.background().ordinal(),
                journal.completed(world()) ? 4 : 3),i -> save(() -> journal.backdrop(Background.values()[i],world())));
        line("card");
        line(t("background").copy().append("  ·  ").append(t("bg"+data.background().ordinal())));
        if (data.pins().size()==3 && index<0) line("full");
        var visible = journal.preview(Visibility.values()[audience]);
        line(t("preview").copy().append("  ·  ").append(t("access"+audience)));
        if (visible.isEmpty()) line("empty");
        for (World w : visible) line(t("item"+w.ordinal()).copy().append(" · ").append(t("world"+w.ordinal())));
        edit(index>=0?"unpin":"pin",0,3,journal.completed(world()) && (index>=0 || data.pins().size()<3),
                () -> journal.pin(world()));
        int w = body / 3;
        place("permissions",ui.dropdown(right+w,buttons,w-2,row,
                IntStream.range(0,3).mapToObj(i -> t("access"+i)).toList(),
                index<0 ? 0 : data.visibility().get(index).ordinal(),
                i -> save(() -> journal.visibility(index,Visibility.values()[i])))).active = index>=0 && !store.readOnly();
        action("preview",2,3,t("preview"),true,() -> { audience=(audience+1)%3; reset(); });
    }

    private boolean gallery() { return tab == 4 && hall == 0; }
    private boolean over(double x, double y) {
        return !(tab==4 && hall==1 && journal.snapshot().companion()!=null) && x >= left+6 && x < right-6 && y >= top+row*2+12 && y < buttons && !gallery() && !lite;
    }
    @Override public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        if (super.mouseClicked(e,twice)) return true;
        if (e.button()!=0 || !over(e.x(),e.y())) return false;
        var hit = chart.hit(e.x(),e.y());
        if (hit != null) select(hit.ordinal());
        else dragging = true;
        return true;
    }
    @Override public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (!dragging) return super.mouseDragged(e,dx,dy);
        chart.turn(dx,dy);
        return true;
    }
    @Override public boolean mouseReleased(MouseButtonEvent e) {
        dragging = false;
        return super.mouseReleased(e);
    }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (super.mouseScrolled(x,y,dx,dy)) return true;
        if (over(x,y)) chart.zoom(dy);
        else if (dy != 0) { offset += dy>0 ? -1 : 1; rebuildWidgets(); }
        return true;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        if (!current()) return;
        art.draw(g,width,height,PageArt.Theme.ARCHIVE,lite);
        panel(g,left,top,span,high);
        text(g,t(store.readOnly()?"error":"private"),right,top+5+(row-8)/2,body-55,store.readOnly()?DANGER:GOLD);
        int y = top+row*2+12;
        int center = left+6+rail/2;
        int room = buttons-y;
        if (gallery()) {
            var layout = journal.snapshot();
            int floor = y+4*(row+2)+6;
            if (layout.room() != null) g.fillGradient(left+6,y,right-6,buttons,
                    RealmChart.color(layout.room()) & 0x40ffffff, INK);
            int size = Math.min(rail/2, buttons-floor-4);
            if (size >= 7) {
                for (var exhibit : layout.exhibits()) if (exhibit.slot()==slot) {
                    var item = exhibit.world();
                    double time = (System.nanoTime()-pulse)/1e9;
                    boolean active = time<2 && !lite && Astral.motion();
                    double wave = active ? Math.sin(time*(item.ordinal()+5)) : 0;
                    int cy = floor+size/2;
                    int unit = (int)(size*(.56+wave*.17));
                    RealmChart.seal(g,item,center,cy+(int)(wave*size*.08),unit,true);
                    if (active) for (int i = 0; i <= item.ordinal(); i++) {
                        double a = time*2+i*2*Math.PI/(item.ordinal()+1);
                        int u = center+(int)(size*.5*Math.cos(a)), v = cy+(int)(size*.42*Math.sin(a));
                        g.fill(u,v,u+2,v+2,RealmChart.color(item));
                    }
                }
            }
        } else if (tab==4 && hall==1 && journal.snapshot().companion()!=null) {
            var data = journal.snapshot();
            var pet = data.companion();
            int d = Math.min(rail,room);
            int bob = lite || !Astral.motion() ? 0 : (int)(Math.sin(System.nanoTime()/4e8)*3);
            RealmChart.seal(g,pet,center,y+room/2+bob,d/2,true);
            for (int i=0;i<data.treats().get(pet.ordinal());i++)
                g.fill(center-8+6*i,y+room-7,center-5+6*i,y+room-4,GOLD);
        } else {
            if (!lite) {
                chart.draw(g,center,y+room/2,Math.max(12,Math.min(room,rail)/2-14),journal,world(),
                        tab == 0 && view == 2 ? WORLDS.get(compare) : null);
            } else {
                int n = Math.min(11, Math.max(1,room/11));
                int start = Math.clamp(selected-n/2,0,11-n);
                for (int i = start; i < start+n; i++) text(g,t("world"+i),left+9,y+(i-start)*11,rail-8,
                        selected==i ? GOLD : MUTED);
            }
        }
        int pct = journal.progress(world());
        Astral.label(g,t("world"+selected).copy().append(" "+pct+"%"),center,buttons+row/2-2,rail-4,1,RealmChart.color(world()));
        progress(g,left+7,buttons+row-3,rail-6,3,pct/100d,RealmChart.color(world()));
        if (tab == 1 || tab == 2) {
            text(g,t(tab == 1 ? "tab1" : "journal"),right,y+(row-8)/2,body,JADE);
        }
        g.pose().pushMatrix().translate(right,y+row+6).scale(scale,scale);
        int start = offset*capacity;
        for (int i = 0; i < capacity && start+i < lines.size(); i++)
            g.text(font,lines.get(start+i),0,i*(font.lineHeight+2),i==0?(wrong?DANGER:JADE):TEXT,false);
        g.pose().popMatrix();
        g.centeredText(font,(offset+1)+"/"+Math.max(1,Math.ceilDiv(lines.size(),capacity)),right+body/2,
                buttons+row+4+(row-8)/2,MUTED);
        super.extractRenderState(g,mx,my,dt);
    }
}
