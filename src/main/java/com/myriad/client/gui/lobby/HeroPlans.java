package com.myriad.client.gui.lobby;

import static com.myriad.character.AttributeSpecializations.Option.*;

import com.google.gson.Gson;
import com.myriad.MyriadClient;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.gui.lobby.HeroJournal.Plan;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.game.arena.TacticalSupplySystem;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.network.chat.Component;

/** Planning has no access to player data or gameplay payloads. Codes describe choices, never arbitrary actions. */
final class HeroPlans {
    private HeroPlans() {}
    private static final Gson JSON=new Gson();
    private static final String PREFIX="MYR1.";
    private record Share(String hero,Plan plan,List<String> route) {}
    static final List<String> ORDERS=List.of("012","102","201","210","021","120");
    static Component t(String key,Object... args){return Component.translatable("myriad.plan."+key,args);}
    private record Focus(Option spec, String secondary) {}
    record Guide(String routes, String branches, Focus starter, Focus mainstream, Focus signature) {
        Focus focus(int style) {
            return switch (style) {
                case 0 -> starter;
                case 1 -> mainstream;
                case 2 -> signature;
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
        }
    }

    static Guide guide(String role) {
        return switch (role) {
            case "cendu" -> new Guide("23 342 526", "037",
                    new Focus(STEELBONE, "strength"), new Focus(ARMOR_PIERCE, "defense"), new Focus(BREATH, "defense"));
            case "chixiao" -> new Guide("32 234 536", "126",
                    new Focus(STEELBONE, "strength"), new Focus(ARMOR_PIERCE, "defense"), new Focus(BREATH, "defense"));
            case "fenjue" -> new Guide("32 423 235", "037",
                    new Focus(STEELBONE, "strength"), new Focus(ARMOR_PIERCE, "defense"), new Focus(COMBO, "defense"));
            case "hanze" -> new Guide("32 243 326", "126",
                    new Focus(STEELBONE, "wisdom"), new Focus(MAGIC_PIERCE, "defense"), new Focus(BREATH, "defense"));
            case "huzuo" -> new Guide("23 324 253", "037",
                    new Focus(COMBO, "defense"), new Focus(ARMOR_PIERCE, "cooldown"), new Focus(SPIRIT_ARMOR, "strength"));
            case "jie" -> new Guide("32 234 326", "126",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(COMBO, "strength"), new Focus(SPIRIT_ARMOR, "strength"));
            case "keheng" -> new Guide("42 324 253", "037",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(COMBO, "wisdom"), new Focus(SPIRIT_ARMOR, "wisdom"));
            case "lingyuan" -> new Guide("23 423 253", "126",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(STEELBONE, "wisdom"), new Focus(COMBO, "wisdom"));
            case "luoxia" -> new Guide("32 243 325", "037",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(FLURRY, "strength"), new Focus(SPIRIT_ARMOR, "strength"));
            case "qingluo" -> new Guide("32 423 352", "126",
                    new Focus(STEELBONE, "wisdom"), new Focus(BLESSING, "defense"), new Focus(BREATH, "defense"));
            case "qinuo" -> new Guide("23 324 235", "037",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(FLURRY, "strength"), new Focus(SPIRIT_ARMOR, "strength"));
            case "rivet" -> new Guide("32 532 324", "126",
                    new Focus(STEELBONE, "strength"), new Focus(ARMOR_PIERCE, "defense"), new Focus(BREATH, "defense"));
            case "shuo" -> new Guide("23 243 253", "037",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(STEELBONE, "strength"), new Focus(BREATH, "strength"));
            case "sulan" -> new Guide("32 325 326", "126",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(FLURRY, "strength"), new Focus(BREATH, "strength"));
            case "tianxing" -> new Guide("23 523 236", "037",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(COMBO, "wisdom"), new Focus(SPIRIT_ARMOR, "strength"));
            case "xuanchen" -> new Guide("32 324 325", "126",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(COMBO, "wisdom"), new Focus(SPIRIT_ARMOR, "wisdom"));
            case "yike" -> new Guide("32 342 532", "037",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(COMBO, "wisdom"), new Focus(SPIRIT_ARMOR, "wisdom"));
            case "yingxiao" -> new Guide("32 423 325", "126",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(COMBO, "strength"), new Focus(LIGHTFOOT, "strength"));
            case "yinzhe" -> new Guide("23 234 235", "037",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(STEELBONE, "strength"), new Focus(BREATH, "strength"));
            case "yunsheng" -> new Guide("23 243 253", "126",
                    new Focus(STEELBONE, "wisdom"), new Focus(BLESSING, "defense"), new Focus(BREATH, "defense"));
            default -> throw new IllegalArgumentException("Unknown hero");
        };
    }

    static Plan official(String role, int style) {
        return official(role, style, false);
    }

    // Only adapt built-in recommendations. Imported codes and personal slots keep their choices.
    static Plan official(String role, int style, boolean duel) {
        var g = guide(role);
        var focus = g.focus(style);
        var option = duel && focus.spec == BLESSING ? MAGIC_PIERCE : focus.spec;
        var sequence=g.routes.split(" ")[style];
        int mask=g.branches.charAt(style)-'0';
        for(char c:sequence.toCharArray()){
            if(c=='4'||c=='5') mask=(mask&5)|((c-'4')<<1);
            if(c=='6'||c=='7') mask=(mask&3)|((c-'6')<<2);
        }
        int first=Math.min(2,sequence.charAt(0)-'2');
        return new Plan(t("style"+style).getString(),mask,
                HeroJournal.ATTRIBUTES.indexOf(option.attribute), HeroJournal.ATTRIBUTES.indexOf(focus.secondary),
                option.choice,style==0?0:style==1?3:2,first,"",false);
    }
    static List<String> route(String hero,Plan plan){
        if(!plan.valid() || !FirstGroupSkills.active(hero))return List.of();
        var levels=new LinkedHashMap<String,Integer>();
        var result=new ArrayList<String>();
        var passive=FirstGroupSkills.node(hero,plan.index(-1));
        if(FirstGroupSkills.learnError(hero,levels,1,1,passive.getId())!=null)return List.of();
        result.add(passive.getId());
        for(int level=1;level<=20;level++){
            levels.put(passive.getId(),FirstGroupSkills.passiveRank(level));
            String priority=ORDERS.get(plan.order());
            // Open the three basic slots before specialising. Ultimates take priority at the actual gates.
            String order="3"+(level<=3?priority.substring(level-1,level):"")+priority;
            for(char c:order.toCharArray()){
                var node=FirstGroupSkills.node(hero,plan.index(c-'0'));
                if(FirstGroupSkills.learnError(hero,levels,1,level,node.getId())!=null)continue;
                levels.merge(node.getId(),1,Integer::sum);
                result.add(node.getId());
                break;
            }
            if(result.size()!=level+1)return List.of();
        }
        return List.copyOf(result);
    }
    static String encode(String hero,Plan plan){
        var route=route(hero,plan);
        if(route.size()!=21)return "";
        return PREFIX+Base64.getUrlEncoder().withoutPadding().encodeToString(
                JSON.toJson(new Share(hero,plan,route)).getBytes(StandardCharsets.UTF_8));
    }
    static Plan decode(String hero,String raw){
        if(raw==null||raw.length()>4096||!raw.startsWith(PREFIX))return null;
        try{
            var s=JSON.fromJson(new String(Base64.getUrlDecoder().decode(raw.substring(PREFIX.length())),StandardCharsets.UTF_8),Share.class);
            if(s==null||!hero.equals(s.hero)||s.plan==null||!s.plan.valid()||s.route==null||s.route.size()!=21
                    ||!route(hero,s.plan).equals(s.route)||!encode(hero,s.plan).equals(raw))return null;
            return s.plan;
        }catch(RuntimeException ex){return null;}
    }
    static String skill(String hero,int i){
        var a=FirstGroupSkills.node(hero,i);
        String key=switch(i){
            case 2->MyriadClient.KEY_SKILL_Q.getTranslatedKeyMessage().getString();
            case 3->MyriadClient.KEY_SKILL_W.getTranslatedKeyMessage().getString();
            case 4,5->MyriadClient.KEY_SKILL_E.getTranslatedKeyMessage().getString();
            case 6,7->MyriadClient.KEY_SKILL_R.getTranslatedKeyMessage().getString();
            default->"P";
        };
        return "["+key+"] "+SkillTooltipDescriptions.abilityName(a);
    }
    static Component attr(int n){return Component.translatable("screen.myriad.g1.attribute."+HeroJournal.ATTRIBUTES.get(n));}
    static Component spec(int n,int id){
        var choices=AttributeSpecializations.choices(HeroJournal.ATTRIBUTES.get(n));
        return id==0||choices.isEmpty()?t("none"):Component.translatable(choices.get(id-1).nameKey());
    }
    static Component supply(int n){return Component.translatable("item.myriad."+TacticalSupplySystem.supplyIds().get(n));}
}
