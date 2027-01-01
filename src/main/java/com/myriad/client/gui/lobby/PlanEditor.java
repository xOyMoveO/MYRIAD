package com.myriad.client.gui.lobby;

import com.myriad.character.BuildOrder;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.lobby.HeroJournal.Plan;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.lobby.HeroPlans.*;
import static com.myriad.client.gui.polish.PolishDraw.*;

final class PlanEditor extends PanelScreen {
    private final HeroArchiveScreen parent;
    private final HeroJournal journal=HeroJournal.get();
    private final String hero;
    private int source,target,branches,first,second,special,item,order,x,y,w,h,row;
    private String name,notes,code="",message="";
    private Plan armed, initial;
    private boolean finished;
    private int rows;
    private BuildOrder undo;
    private int undoTab;
    private record Draft(Plan plan, String name, String code, int target, boolean makeDefault, int tab, int page) {}
    // Only retain unsaved values for this connection. Never keep a screen or a player alive.
    private static final java.util.Map<Object, java.util.Map<String, Draft>> drafts = new java.util.WeakHashMap<>();
    private final java.util.Map<String, Draft> session = drafts.computeIfAbsent(minecraft.getConnection(), k -> new java.util.HashMap<>());
    private String key() { return hero + "/" + source; }
    private boolean dirty() {
        return !draft().equals(initial) || target != source || makeDefault || !code.isEmpty() || !name.equals(initial.name());
    }
    @Override public void removed() {
        if (finished || !dirty()) session.remove(key());
        else session.put(key(), new Draft(draft(), name, code, target, makeDefault, tab, page));
        super.removed();
    }
    private void leave() {
        finished = true;
        session.remove(key());
        minecraft.gui.setScreen(parent);
    }
    private void rememberClear() { undo = advanced; undoTab = tab; }
    private void restore() {
        advanced = undo;
        undo = null;
        special = advanced.choice(first);
        tab = undoTab;
        page = 0;
        change();
    }
    private BuildOrder advanced;
    private int tab = -1, page;
    private void advancedPage(int value) {
        if (advanced == null) {
            Plan current = draft();
            if (current.name().isBlank()) current = new Plan("Draft", branches, first, second, special, item, order, notes, star);
            advanced = expand(hero, current);
            if (advanced.skills().length() != 20) { advanced = null; message = "bad"; return; }
        }
        tab = value;
        page = 0;
        change();
    }
    private boolean star,makeDefault;
    PlanEditor(HeroArchiveScreen parent,String hero,int slot,Plan draft){
        super(t("editor"),PanelAudio.Scene.ARCHIVE);
        this.parent=parent;this.hero=hero;source=target=slot;load(draft);
        initial = draft();
        var saved = session.remove(key());
        if (saved != null) {
            load(saved.plan());
            name = saved.name(); code = saved.code(); target = saved.target(); makeDefault = saved.makeDefault();
            tab = saved.tab(); page = saved.page(); message = "resumed";
        }
    }
    private void load(Plan p){
        name=p.name();notes=p.memo();branches=p.branches();first=p.attribute();second=p.secondary();
        special=p.spec();item=p.supply();order=p.order();star=p.starred();advanced=p.advanced();armed=null;
    }
    private Plan draft(){return new Plan(name.strip(),branches,first,second,special,item,order,notes,star,advanced==null?null:advanced.withChoice(first,special));}
    private void change(){message="";armed=null;rebuildWidgets();}
    @Override public void onClose() {
        if (tab >= 0) { tab = -1; change(); return; }
        if (!dirty()) { leave(); return; }
        minecraft.gui.setScreen(new com.myriad.client.gui.polish.ActionReview(this,
                Component.translatable("myriad.ui.edit", source + 1), Component.translatable("myriad.ui.unsaved"),
                Component.translatable("myriad.ui.discard"), this::leave));
    }
    private void save(){
        Plan p=draft();
        if(!p.valid()){message="bad";return;}
        if(journal.plan(hero,target)!=null&&!p.equals(armed)){armed=p;message="confirm";return;}
        if(!journal.store(hero,target,p,makeDefault)){message="error";return;}
        parent.readPlan(target);leave();
    }
    private EditBox field(String id,int col,int r,int size,String initial,int max,java.util.function.Consumer<String> update){
        var box = place(id, ui.search(col, y+26+row*r, size, row-3, t(id), "", v -> {}).plain());
        box.setMaxLength(max);
        box.setValue(initial);
        box.setResponder(value -> { armed = null; message = ""; update.accept(value); });
        return box;
    }
    private String skillName(int slot) {
        var node = com.myriad.character.FirstGroupSkills.node(hero, draft().index(slot));
        return com.myriad.client.hud.SkillTooltipDescriptions.abilityName(node);
    }

    private void buildAdvanced(int left, int top, int span) {
        advanced = advanced.withChoice(first, special);
        int quarter = span / 4;
        for (int i = 0; i < 4; i++) {
            int section = i;
            place("section" + i, ui.button(left + i * quarter, top, quarter - 2, row - 3,
                    t("steps" + i), tab == i ? Kind.PRIMARY : Kind.SECONDARY, () -> advancedPage(section)));
        }
        if (tab == 3) {
            for (int i = 0; i < 5; i++) {
                int attr = i;
                int yy = top + (i + 1) * row;
                place("branchName" + i, ui.button(left, yy, span / 3, row - 3,
                        attr(i), Kind.ROW, () -> {})).active = false;
                place("specialty" + i, ui.dropdown(left + span / 3 + 3, yy, span * 2 / 3 - 3, row - 3,
                        IntStream.range(0, 3).mapToObj(n -> spec(attr, n)).toList(), advanced.choice(i), n -> {
                            advanced = advanced.withChoice(attr, n);
                            if (attr == first) special = n;
                            change();
                        }));
            }
        } else {
            String steps = tab == 0 ? advanced.skills() : tab == 1 ? advanced.purchases() : advanced.cycle();
            int max = tab == 0 ? 20 : tab == 1 ? 64 : 24;
            int cell = span / 4;
            for (int i = 0; i < 20; i++) {
                int index = page * 20 + i;
                if (index >= max || index > steps.length()) break;
                int xx = left + i % 4 * cell, yy = top + (1 + i / 4) * row;
                boolean add = index == steps.length();
                var labels = new java.util.ArrayList<Component>();
                for (int n = 0; n < (tab == 0 ? 4 : 6); n++) {
                    String value = tab == 0 ? skillName(n) : attr(n).getString();
                    labels.add(Component.literal((index + 1) + " · " + value));
                }
                int current = add ? 6 : tab == 0 ? BuildOrder.SLOTS.indexOf(steps.charAt(index)) : steps.charAt(index) - '0';
                if (tab != 0) labels.add(add ? Component.translatable("myriad.ui.add_step", index + 1) : t("remove_step"));
                place("point" + index, ui.dropdown(xx, yy, cell - 2, row - 3, labels, current,
                        n -> editPoint(steps, index, n)));
            }
            if (tab != 0) {
                int yy = top + (rows + 1) * row;
                place("prev", ui.button(left, yy, quarter, row - 3, Component.literal("‹"), Kind.SECONDARY,
                        () -> { page--; change(); })).active = page > 0;
                place("next", ui.button(left + quarter, yy, quarter, row - 3, Component.literal("›"), Kind.SECONDARY,
                        () -> { page++; change(); })).active = (page + 1) * 20 <= Math.min(max - 1, steps.length());
                place("clearSteps", ui.button(left + 2 * quarter, yy, 2 * quarter, row - 3, Component.translatable(tab == 1 ? "myriad.ui.clear_buy" : "myriad.ui.clear_loop"),
                        Kind.SECONDARY, () -> { rememberClear(); setPath(""); page = 0; change(); })).active = !steps.isEmpty();
            }
        }
        int yy = top + (rows + (tab == 1 || tab == 2 ? 2 : 1)) * row;
        place("simple", ui.button(left, yy, span / 2 - 2, row - 3, Component.translatable("myriad.ui.clear_all"), Kind.DANGER,
                () -> { rememberClear(); advanced = null; tab = -1; change(); }));
        place("back", ui.button(left + span / 2, yy, span / 2, row - 3, t("keep_steps"), Kind.PRIMARY,
                () -> { tab = -1; change(); })).active = advanced.valid();
    }

    private void editPoint(String steps, int index, int value) {
        undo = null;
        if (tab == 0) {
            // Swap instead of creating a sixth Q/W or an eighth E.
            char key = BuildOrder.SLOTS.charAt(value);
            int other = steps.indexOf(key, index + 1);
            if (other < 0) other = steps.indexOf(key);
            var next = new StringBuilder(steps);
            next.setCharAt(other, steps.charAt(index));
            next.setCharAt(index, key);
            advanced = new BuildOrder(next.toString(), advanced.purchases(), advanced.cycle(), advanced.choices());
        } else {
            String result = steps.substring(0, index) + (value == 6 ? "" : Integer.toString(value))
                    + steps.substring(Math.min(steps.length(), index + 1));
            setPath(result);
            page = Math.min(page, result.length() / 20);
        }
        change();
    }

    private void setPath(String next) {
        advanced = new BuildOrder(advanced.skills(), tab == 1 ? next : advanced.purchases(),
                tab == 2 ? next : advanced.cycle(), advanced.choices());
    }

    @Override protected void buildPanel(){
        w=Math.min(570,width-14);h=Math.min(322,height-10);x=(width-w)/2;y=(height-h)/2;
        row=(h-56)/9;
        if (tab >= 0) {
            boolean steps = tab == 1 || tab == 2;
            int count = steps ? Math.min(20, Math.min((tab == 1 ? advanced.purchases() : advanced.cycle()).length() + 1,
                    tab == 1 ? 64 : 24) - page * 20) : 20;
            rows = Math.max(1, Math.ceilDiv(count, 4));
            h = (rows + (steps ? 3 : 2)) * row + 56;
            y = (height - h) / 2;
        }
        if (undo != null) place("undo", ui.button(x + w - (tab >= 0 ? 108 : 208), y + 3, 98, 19,
                Component.translatable("myriad.ui.undo_clear"), Kind.SECONDARY, this::restore));
        int a=x+10,b=(w-24)/2,c=a+b+4,top=y+26;
        if (advanced != null) advanced = advanced.withChoice(first, special);
        if(tab>=0){ buildAdvanced(a,top,w-20); return; }
        field("name",a,0,b,name,24,v->name=v);
        place("target",ui.dropdown(c,top,b,row-3,IntStream.range(0,HeroJournal.SLOTS).mapToObj(i->{
            var saved=journal.plan(hero,i);
            return t("target",i+1,saved==null?"—":saved.name());
        }).toList(),target,i->{target=i;change();}));
        int third=(w-20)/3;
        for(int i=0;i<3;i++){
            int bit=i,idx=new int[]{0,4,6}[i]+((branches>>i)&1);
            place("branch"+i,ui.button(a+third*i,top+row,third-2,row-3,Component.literal(skill(hero,idx)),Kind.SECONDARY,()->{
                branches^=1<<bit;change();
            }));
        }
        var attrs=IntStream.range(0,6).mapToObj(i->Component.translatable("myriad.ui.primary", attr(i))).toList();
        var secondary=IntStream.range(0,6).mapToObj(i->Component.translatable("myriad.ui.secondary", attr(i))).toList();
        place("first",ui.dropdown(a,top+2*row,b,row-3,attrs,first,i->{
            if(second==i)second=first;first=i;special=advanced==null?0:advanced.choice(first);change();
        }));
        place("second",ui.dropdown(c,top+2*row,b,row-3,secondary,second,i->{
            if(first==i){first=second;special=advanced==null?0:advanced.choice(first);}second=i;change();
        }));
        place("spec",ui.dropdown(a,top+3*row,b,row-3,IntStream.range(0,first==5?1:3)
                .mapToObj(i->spec(first,i)).toList(),special,i->{special=i;if(advanced!=null)advanced=advanced.withChoice(first,special);change();})).active=first!=5;
        place("item",ui.dropdown(c,top+3*row,b,row-3,IntStream.range(0,5).mapToObj(HeroPlans::supply).toList(),
                item,i->{item=i;change();}));
        var orderButton=place("order",ui.dropdown(a,top+4*row,b,row-3,ORDERS.stream().map(s -> t("order",
                s.chars().mapToObj(ch -> skillName(ch - '0')).collect(java.util.stream.Collectors.joining(" → ")))).toList(),order,i->{order=i;change();}));
        orderButton.active = advanced == null;
        place("advanced",ui.button(x+w-108,y+3,98,19,t(advanced == null ? "advanced" : "advanced_on"),
                Kind.SECONDARY,()->advancedPage(0)));
        place("star",ui.toggle(c,top+4*row,b/2,row-3,t("star"),star,v->{star=v;armed=null;}));
        place("active",ui.toggle(c+b/2,top+4*row,b/2,row-3,t("default"),makeDefault,v->{makeDefault=v;armed=null;}));
        field("notes",a,5,w-20,notes,96,v->notes=v);
        var box=field("code",a,6,w-20,code,4097,v->code=v);
        place("export",ui.button(a,top+7*row,b,row-3,t("export"),Kind.SECONDARY,()->{
            box.setValue(encode(hero,draft()));setFocused(box);
            box.setHighlightPos(0);message=code.isEmpty()?"bad":"copy";
        }));
        place("preview",ui.button(c,top+7*row,b,row-3,t("import"),Kind.SECONDARY,()->{
            var parsed=decode(hero,code);
            if(parsed==null){message="bad";return;}
            undo=null;load(parsed);message="preview";rebuildWidgets();
        }));
        place("cancel",ui.button(a,top+8*row,b,row-3,Component.translatable("gui.cancel"),Kind.SECONDARY,this::onClose));
        place("save",ui.button(c,top+8*row,b,row-3,t("save"),Kind.PRIMARY,this::save));
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt){
        art.draw(g,width,height,PageArt.Theme.ARCHIVE);panel(g,x,y,w,h);
        var heading = source == target ? Component.translatable("myriad.ui.edit", target + 1)
                : Component.translatable("myriad.ui.copy", source + 1, target + 1);
        text(g,heading,x+10,y+9,w-(tab < 0 && undo != null ? 222 : 122),GOLD);
        if(tab>=0){
            wrapped(g,tab == 1 ? Component.translatable("myriad.ui.step_hint") : t(tab == 0 && !advanced.valid() ? "invalid_steps" : "steps_hint"+tab),x+10,y+h-29,
                    w-20,26,advanced.valid()?JADE:DANGER);
            super.extractRenderState(g,mx,my,dt);
            return;
        }
        var saved = journal.plan(hero, target);
        var hint = message.equals("resumed") ? Component.translatable("myriad.ui.resumed")
                : message.equals("confirm") && saved != null ? Component.translatable("myriad.ui.overwrite", target+1, saved.name())
                : t(message.isBlank()?"hint":message);
        wrapped(g,hint,x+10,y+h-27,w-20,25,message.equals("bad") || message.equals("confirm") ? DANGER : JADE);
        super.extractRenderState(g,mx,my,dt);
    }
}
