package com.myriad.client.gui.lobby;

import com.myriad.character.BuildOrder;
import com.google.gson.Gson;
import com.myriad.MyriadClient;
import com.myriad.character.AttributeSpecializations;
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
    static com.myriad.character.HeroProgression.Guide guide(String role) {
        return com.myriad.character.HeroProgression.guide(role);
    }

    static Plan official(String role, int style) {
        return official(role, style, false);
    }

    // Only adapt built-in recommendations. Imported codes and personal slots keep their choices.
    static Plan official(String role, int style, boolean duel) {
        var p = com.myriad.character.HeroProgression.plan(role, style, duel);
        return new Plan(t("style"+style).getString(),p.branches(),p.primary(),p.secondary(),
                p.order().choice(p.primary()),style==0?0:style==1?3:2,
                ORDERS.indexOf(p.order().skills().substring(0,3).replace('Q','0').replace('W','1').replace('E','2')),"",false,p.order());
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
            if (plan.advanced() != null)
                order = Integer.toString(BuildOrder.SLOTS.indexOf(plan.advanced().skills().charAt(level - 1)));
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
    static BuildOrder expand(String hero, Plan plan) {
        if (plan.advanced() != null) return plan.advanced();
        var keys = new StringBuilder();
        for (String id : route(hero, plan)) {
            int slot = FirstGroupSkills.byId(id).slot();
            if (slot >= 0) keys.append(BuildOrder.SLOTS.charAt(slot));
        }
        return new BuildOrder(keys.toString(), "", "", "00000").withChoice(plan.attribute(), plan.spec());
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
