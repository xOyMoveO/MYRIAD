package com.myriad.game;

import com.google.gson.JsonArray;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.combat.HeroProjectileTuning;
import java.util.*;
import static com.myriad.character.skills.huzuo.TwinRules.*;

final class TwinSkillEffects {
    static Map<String,Object> forms() {
        var role=CharacterType.HUZUO;
        var transfers=List.of(tier(10,0,false),tier(25,0,false),tier(40,0,false),tier(41,0,false));
        return Map.of("zuo",dart(),"wei",blades(),
                "weiAd",List.of(role.initialAd()+WEI_ATTACK_BONUS,role.growthAd()),
                "weiDefense",List.of(role.initialPd()+WEI_DEFENSE_BONUS,role.growthPd()),
                "hpGain",PURCHASE_HP,"switchRanges",List.of(10,25,40),"swapTicks",transfers.stream().map(Switch::ticks).toList(),
                "swapCooldown",transfers.stream().map(Switch::cooldown).toList(),"solo",SOLO,"fatigue",FATIGUE);
    }
    static void add(JsonArray out,AbilitySkill skill) {
        var values=new ArrayList<Map<String,Object>>();
        int i=skill.index();
        for (int r=1;r<=skill.maxRank();r++) {
            var row=new TreeMap<String,Object>();
            row.put("weiCost",cost(i,true));
            row.put("weiCooldown",i>=2 && i<6?weiCooldown(i,r):skill.getCooldownTicks(r));
            Map<String,Object> effects=switch(i) {
                case 0 -> Map.of("relayBonus",duet(r),"refund",2*r,"chainTicks",160,"mark",100,"interval",50,"relay",List.of(20,3,.65));
                case 1 -> Map.of("speed",speed(r),"shield",trickShield(r),"shieldDuration",TRICK_SHIELD_TICKS,"fastRange",11+r,"duration",30,"interval",80);
                case 2 -> Map.of("zuo",List.of(q(false,r,0),.65),"wei",List.of(q(true,r,0),.80),"range",List.of(11,(int)WEI_Q_DASH_RANGE),"recast",ROPE_WINDOW_TICKS,"pullStop",ROPE_STOP_DISTANCE,"back",.25,
                        "pierce",true,"links",1,
                        "ropeBlocksPerTick",ROPE_SPEED*HeroProjectileTuning.SPEED,
                        "ropePadding",ROPE_PADDING*HeroProjectileTuning.ENTITY_PADDING);
                case 3 -> Map.of("speed",2.5+.5*r,"ambush",35+5*r,"haste",.175+.025*r,"bonus",first(r),
                        "landing",List.of(paperHit(r,0),PAPER_AD),"radius",PAPER_RADIUS,"slow",PAPER_SLOW,"slowTicks",PAPER_SLOW_TICKS);
                case 4 -> Map.of("range",9,"line",LINE_TICKS,"lineWidth",LINE_WIDTH,"rootTicks",snare(r),"roll",roll(r),"haste",.06+.02*r);
                case 5 -> Map.of("disguise",30+10*r,"hide",6+2*r,"range",25,
                        "pulse",List.of(maskHit(r,0),MASK_AD),"radius",MASK_RADIUS,"silenceTicks",silence(r));
                case 6 -> Map.of("flat",ultimate(r,0),"bonus",1.5,"shares",List.of(.3,.3,.4),"range",7+r,"partner",14+2*r,"beat",OPENING_BEAT,"stunTicks",stun(r));
                case 7 -> Map.of("count",actors(r),"swaps",swaps(r),"range",radius(r),"duration",80+20*r,
                        "stageRadius",STAGE_RADIUS,"slow",STAGE_SLOW,"stageTicks",STAGE_TICKS,"rootTicks",stageRoot(r));
                default -> throw new IllegalArgumentException();
            };
            row.putAll(effects);
            if (i>=6) row.put("solo",Map.of("hunt",hunt(r,0),"bonus",.6,"speed",.15+.05*r));
            values.add(row);
        }
        out.add(RosterSnapshot.effect(skill,"twins","branch_mechanic",
                SnapshotJson.field(values,"rule_set",SnapshotJson.source(TwinRules.class,"tier"),
                        skill.description(),"按阶，起手和飞行随局部时间推进，窗口与冷却按真实时间","real_tick")));
    }
}
