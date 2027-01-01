package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.hud.SkillTooltipDescriptions;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.character.ability.AbilityFormulaText.amount;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Read-only comparison. Numbers are per segment before mitigation, at the same innate stats on both sides. */
final class SkillComparison extends PanelScreen {
    record Value(String kind,double value) {}
    private record Line(Component words, int tint, String field) {
        Line(Component words, int tint) { this(words, tint, ""); }
    }
    private final Screen parent;
    private final CharacterType role;
    private final int pair;
    private int level,rank,x,y,w,h,scroll,maximum;
    private List<List<Line>> columns;
    SkillComparison(Screen parent,CharacterType role,int skill,int rank){
        super(t("compare"),PanelAudio.Scene.ARCHIVE);
        this.parent=parent;
        this.role=role;
        pair=skill&~1;
        this.rank=Math.max(1,rank);
        level=pair==0?1+(this.rank-1)*3:pair==6?4*this.rank:this.rank;
    }

    static int ceiling(AbilitySkill a,int level) {
        if(a.isPassive())return FirstGroupSkills.passiveRank(level);
        return Math.min(a.maxRank(),a.isUltimate()?level/4:level);
    }
    static List<Value> values(AbilitySkill a,int rank,int level){
        if(rank<1 || rank>ceiling(a,level))return List.of();
        var role=CharacterType.byId(a.role());
        var stats=FirstGroupGrowth.innateStats(role,level);
        double attack=stats.physicalAttack(),power=stats.spellPower();
        double extra=FirstGroupGrowth.bonusPhysicalAttack(role,attack);
        List<Value> rows=new ArrayList<>();
        for(var cost:HeroArchiveScreen.costs(a,rank)){
            rows.add(new Value("cost"+cost.bodyKey(),cost.mana()));
            rows.add(new Value("cooldown"+cost.bodyKey(),cost.cooldownTicks()/20d));
        }
        for(var f:a.damageFormulas())rows.add(new Value(f.kind().name(),f.value(rank,attack,power,extra,0)));
        for(var s:a.supportAmounts())rows.add(new Value(s.effect().name(),s.value(rank,power,extra)));
        return List.copyOf(rows);
    }
    static Component t(String k,Object... args){return Component.translatable("myriad.skill."+k,args);}
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
    @Override protected void buildPanel(){
        w=Math.min(710,width-18);h=Math.min(height-12,400);
        x=(width-w)/2;y=(height-h)/2;
        var a=FirstGroupSkills.node(role.getId(),pair);
        int limit=ceiling(a,level);
        rank=a.isPassive()?limit:Math.clamp(rank,Math.min(limit,1),limit);
        int bw=(w-26)/2;
        place("level",ui.dropdown(x+10,y+28,bw,18,java.util.stream.IntStream.rangeClosed(1,20)
                .mapToObj(v->t("level",v)).toList(),level-1,i->{level=i+1;scroll=0;rebuildWidgets();}));
        var choices=java.util.stream.IntStream.rangeClosed(1,Math.max(limit,1))
                .mapToObj(i->limit==0?t("locked"):HeroArchiveScreen.label("rank",i)).toList();
        place("rank",ui.dropdown(x+16+bw,y+28,bw,18,choices,Math.max(0,rank-1),
                i->{rank=i+1;scroll=0;rebuildWidgets();})).active=limit>1 && !a.isPassive();
        columns = align(describe(a,bw), describe(FirstGroupSkills.node(role.getId(),pair+1),bw));
        maximum=Math.max(0,Math.max(columns.getFirst().size(),columns.getLast().size())*12-(h-114));
        scroll=Math.clamp(scroll,0,maximum);
        place("up",ui.button(x+10,y+h-26,32,18,Component.literal("▲"),Kind.SECONDARY,()->move(-60)));
        place("down",ui.button(x+46,y+h-26,32,18,Component.literal("▼"),Kind.SECONDARY,()->move(60)));
        place("back",ui.button(x+w-106,y+h-26,96,18,Component.translatable("gui.back"),Kind.SECONDARY,this::onClose));
    }
    private List<List<Line>> align(List<Line> left, List<Line> right) {
        var fields = new java.util.LinkedHashSet<String>();
        for (var side : List.of(left, right)) for (var line : side) if (!line.field.isEmpty()) fields.add(line.field);
        var result = List.of(new ArrayList<Line>(), new ArrayList<Line>());
        for (String field : fields) {
            var a = left.stream().filter(l -> l.field.equals(field)).toList();
            var b = right.stream().filter(l -> l.field.equals(field)).toList();
            for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
                var first = i < a.size() ? a.get(i) : new Line(Component.literal("—"), MUTED);
                var second = i < b.size() ? b.get(i) : new Line(Component.literal("—"), MUTED);
                boolean same = first.words.getString().equals(second.words.getString());
                result.getFirst().add(same ? new Line(first.words, MUTED) : first);
                result.getLast().add(same ? new Line(second.words, MUTED) : second);
            }
        }
        for (int i = 0; i < 2; i++) {
            var side = i == 0 ? left : right;
            result.get(i).add(0, side.getFirst());
            side.stream().skip(1).filter(l -> l.field.isEmpty()).forEach(result.get(i)::add);
        }
        return List.of(result.getFirst(), result.getLast());
    }

    private void move(int by){scroll=Math.clamp(scroll+by,0,maximum);}
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy){
        move(-(int)Math.round(dy*24));return true;
    }
    private List<Line> describe(AbilitySkill a,int bw){
        List<Line> lines=new ArrayList<>();
        lines.add(new Line(Component.literal(SkillTooltipDescriptions.abilityName(a)),GOLD));
        if(rank==0){lines.add(new Line(t("locked"),MUTED));return lines;}
        var now=values(a,rank,level);
        var later=values(a,rank+1,level);
        for(int i=0;i<now.size();i++){
            var v=now.get(i);
            String change=i<later.size() && later.get(i).value()!=v.value()?"  →  "+amount(later.get(i).value()):"";
            int color=switch(v.kind()){
                case "PHYSICAL"->0xffffa374;
                case "MAGIC"->0xffb4acff;
                case "TRUE"->TEXT;
                case "HEAL"->JADE;
                case "SHIELD"->GOLD;
                default->v.kind().startsWith("cost")?0xff88bdff:0xff6ee6ec;
            };
            lines.add(new Line(t(v.kind(),amount(v.value())+change),color,v.kind()));
        }
        if(rank==a.maxRank())lines.add(new Line(t("max"),GOLD));
        else if(later.isEmpty())lines.add(new Line(t("nextGate",a.isPassive()?1+rank*3:a.isUltimate()?4*(rank+1):rank+1),MUTED));
        wrap(lines,SkillTooltipDescriptions.previewSummary(a),bw,TEXT);
        wrap(lines,SkillTooltipDescriptions.previewLimit(a,rank),bw,DANGER);
        return lines;
    }
    private void wrap(List<Line> output,String words,int width,int color){
        if(words.isBlank())return;
        for (String row : com.myriad.client.hud.SkillTextFormatter.wrapPlain(font, words, width - 12))
            output.add(new Line(com.myriad.client.hud.SkillTextFormatter.format(row, color), color));
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt){
        art.draw(g,width,height,PageArt.Theme.ARCHIVE);
        panel(g,x,y,w,h);
        text(g,title.copy().append(" · ").append(HeroArchiveScreen.label(pair==2?"both":"exclusive")),x+10,y+10,w-20,GOLD);
        wrapped(g,t("conditions"),x+10,y+50,w-20,24,MUTED);
        g.enableScissor(x+6,y+76,x+w-6,y+h-33);
        g.fill(width/2,y+76,width/2+1,y+h-33,RULE);
        for(int side=0;side<2;side++){
            int cy=y+91-scroll;
            var column = columns.get(side);
            int left = x+11+side*(w/2);
            text(g, column.getFirst().words(), left, y + 79, w/2-20, GOLD);
            for(var row:column.subList(1, column.size())){
                if (cy >= y+90 && cy+font.lineHeight <= y+h-33) text(g,row.words(),left,cy,w/2-20,row.tint());
                cy+=12;
            }
        }
        g.disableScissor();
        super.extractRenderState(g,mx,my,dt);
    }
}
