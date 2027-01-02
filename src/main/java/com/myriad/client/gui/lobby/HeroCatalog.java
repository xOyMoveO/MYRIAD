package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.combat.DamageCalc;
import com.myriad.game.ai.AiHeroPool;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.lobby.HeroArchiveScreen.label;

/** Editorial use cases, edition 1. No scalar power rating. Each spoke cites one candidate slot. */
record HeroCatalog(String aliases, String emphasis, String sources) {
    private static final Map<String,HeroCatalog> ALL = new HashMap<>();
    static final List<String> AXES = List.of("sustain","burst","survival","mobility","control","team");
    static final List<List<String>> GROUPS = List.of(
            List.of("all","VANGUARD","BRUISER","RANGED_DPS","MAGE","SUPPORT","ASSASSIN"),
            List.of("all","easy","normal","expert"),List.of("all","PHYSICAL","MAGIC","TRUE"));
    static {
        put("cendu", "渡卫·岑渡", "Cendu, the Ferryman", "duweicendu", "322231", "025324");
        put("chixiao", "破军·赤霄", "Breaker (Chi Xiao)", "po junchixiao", "233231", "023336");
        put("fenjue", "火部·焚诀", "Fire (Fen Jue)", "huobufenjue", "332221", "025346");
        put("hanze", "霜部·寒泽", "Frost (Han Ze)", "shuangbuhanze", "223132", "254364");
        put("huzuo", "诡戏双生·胡作、胡为", "Opera Twins · Hu Zuo & Hu Wei", "guixishuangshenghuzuohuwei", "222233", "275342");
        put("jie", "听虚·界", "Jie · Rift Reaper", "tingxujie", "232331", "062342");
        put("keheng", "时律·刻衡", "Keheng · Timekeeper", "shilvkeheng shilükeheng", "322332", "072345");
        put("lingyuan", "御剑宗师·凌渊", "Sword Master (Ling Yuan)", "yujianzongshilingyuan", "331221", "473352");
        put("luoxia", "落霞", "Luoxia", "luoxia", "331321", "152326");
        put("qingluo", "丹心·青萝", "Elixirheart (Qing Luo)", "danxinqingluo", "112133", "213336");
        put("qinuo", "天穹武装·奇诺", "Qinuo · Sky Arsenal", "tianqiongwuzhuangqinuo", "332222", "026433");
        put("rivet", "铆钉·战场筑垒师", "Rivet · Battlefield Fortifier", "maodingzhanchangzhuleishi", "213132", "127435");
        put("shuo", "居合·朔", "Shuo · Moon Draw", "ju heshuo", "131331", "046342");
        put("sulan", "风部·素岚", "Wind (Su Lan)", "fengbusulan", "322332", "152244");
        put("tianxing", "雷部·天刑", "Thunder (Tian Xing)", "leibutianxing", "332221", "074226");
        put("xuanchen", "玄阵·墨尘", "Formation (Mo Chen)", "xuanzhenmochen", "222233", "467323");
        put("yike", "虹轨·伊珂", "Prismatic Trail · Yike", "hongguiyike", "331212", "421536");
        put("yingxiao", "影刹·夜影", "Night Shadow (Ying Xiao)", "yingshayeying yeying", "232321", "260473");
        put("yinzhe", "万蛊之主·殷蛰", "Yinzhe · Lord of the Swarm", "wanguzhizhuyinzhe", "322221", "065432");
        put("yunsheng", "灵契·云笙", "Spirit Pact · Yunsheng", "lingqiyunsheng", "222233", "032534");
    }
    private static void put(String id,String zh,String en,String latin,String emphasis,String sources) {
        ALL.put(id,new HeroCatalog(normalize(id+"|"+zh+"|"+en+"|"+latin),emphasis,sources));
    }
    static HeroCatalog of(CharacterType role) { return ALL.get(role.getId()); }
    static Component t(String key,Object... args) { return Component.translatable("myriad.archive."+key,args); }
    static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replace(" ","").replace("·","").replace("、","")
                .replace(",","").replace("&","").replace("(","").replace(")","");
    }
    boolean matches(CharacterType role,String search,int[] filters,boolean stars,boolean recent,HeroJournal journal) {
        return aliases.contains(normalize(search)) && (!stars || journal.favorite(role.getId()))
                && (!recent || journal.recency(role.getId())>=0)
                && (filters[0]==0 || GROUPS.get(0).get(filters[0]).equals(AiHeroPool.roleOf(role).name()))
                && (filters[1]==0 || GROUPS.get(1).get(filters[1]).equals(HeroFilters.difficulty(role)))
                && (filters[2]==0 || HeroFilters.hasDamage(role,DamageCalc.Kind.valueOf(GROUPS.get(2).get(filters[2]))));
    }
    static Component damage(CharacterType role) {
        var types=GROUPS.get(2).stream().skip(1).filter(k->HeroFilters.hasDamage(role,DamageCalc.Kind.valueOf(k)))
                .map(k->label(k).getString()).toList();
        return types.isEmpty()?t("utility"):Component.literal(String.join(" · ",types));
    }
    int band(int i) { return emphasis.charAt(i)-'0'; }
    List<Integer> highlights() {
        return java.util.stream.IntStream.range(0, AXES.size()).boxed()
                .sorted(java.util.Comparator.comparingInt(this::band).reversed()).limit(2).toList();
    }
    int source(int i) { return sources.charAt(i)-'0'; }
    Component evidence(CharacterType hero,int i) {
        var skill=FirstGroupSkills.node(hero.getId(),source(i));
        return t("basis", t(AXES.get(i)), t("band"+band(i)), SkillTooltipDescriptions.abilityName(skill));
    }
    /** Both presentations use the same editorial bands as the sourced overview. */
    record Profile(int width, int height, int radius) {
        static Profile fit(int width, int available) {
            int radius = Math.min(46, Math.min((width - 86) / 2, (available - 48) / 2));
            return radius >= 29 ? new Profile(width, radius * 2 + 48, radius)
                    : new Profile(width, Math.min(available, 98), 0);
        }
    }

    void drawProfile(GuiGraphicsExtractor g, Profile area) {
        int width = area.width(), mid = width / 2, r = area.radius();
        g.fill(0, 0, width, 14, 0x99193349);
        Astral.label(g, t(r > 0 ? "ringGuide" : "focus"), mid, 7, width - 4, 1, Astral.GOLD);
        if (r == 0) {
            int row = (area.height() - 14) / AXES.size();
            for (int i = 0; i < AXES.size(); i++) {
                int y = 14 + i * row;
                if (i % 2 == 0) g.fill(0, y, width, y + row, 0x381f4e60);
                String key = switch (i) {
                    case 0 -> "shortSustain";
                    case 5 -> "shortTeam";
                    default -> AXES.get(i);
                };
                Astral.label(g, t(key), mid / 2, y + row/2, mid - 3, 1, Astral.WHITE);
                Astral.label(g, t("band"+band(i)), mid + mid/2, y + row/2, mid - 3, 1, bandColor(i));
            }
            return;
        }
        int cy = 31 + r;
        radar(g, mid, cy, r);
        int side = mid - (int)Math.ceil(r * Math.sqrt(3) / 2) - 4;
        for (int i = 0; i < AXES.size(); i++) {
            var axis = t(AXES.get(i));
            var meaning = t("band"+band(i));
            if (i == 0 || i == 3) {
                int y = i == 0 ? cy - r - 9 : cy + r + 9;
                Astral.label(g, axis.copy().append(" · ").append(meaning), mid, y, width - 2, 1, bandColor(i));
            } else {
                int x = i < 3 ? width - side/2 : side/2;
                int y = cy + (i == 1 || i == 5 ? -r/2 : r/2);
                Astral.label(g, axis, x, y - 6, side, 1, Astral.WHITE);
                Astral.label(g, meaning, x, y + 6, side, 1, bandColor(i));
            }
        }
    }

    private int bandColor(int i) {
        return switch (band(i)) {
            case 3 -> Astral.GOLD;
            case 2 -> Astral.JADE;
            default -> Astral.MUTED;
        };
    }

    private void radar(GuiGraphicsExtractor g,int cx,int cy,int r) {
        for (int ring=1;ring<=4;ring++) {
            int prevX=0,prevY=0;
            for (int i=0;i<=6;i++) {
                double a=i*Math.PI/3;
                double rad=(ring==4?band(i%6):ring)*r/3d;
                int x=cx+(int)Math.round(Math.sin(a)*rad),y=cy-(int)Math.round(Math.cos(a)*rad);
                if (i>0) line(g,prevX,prevY,x,y,ring==4?0xff73efd9:0x96668bac);
                if (ring==3) line(g,cx,cy,x,y,0x88668bac);
                if (ring==4) g.fill(x-1,y-1,x+2,y+2,0xfffbd899);
                prevX=x;prevY=y;
            }
        }
    }
    private static void line(GuiGraphicsExtractor g,int x1,int y1,int x2,int y2,int color) {
        int dx=x2-x1, dy=y2-y1;
        g.pose().pushMatrix().translate(x1,y1).rotate((float)Math.atan2(dy,dx));
        g.fill(0,0,(int)Math.ceil(Math.hypot(dx,dy)),1,color);
        g.pose().popMatrix();
    }
}
