package com.myriad.game;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.qinuo.OrbitRules;
import java.util.*;
import static com.myriad.character.skills.qinuo.OrbitRules.*;

final class QinuoSkillEffects {
    private QinuoSkillEffects() {}
    static Map<String,Object> forms() {
        var result = new TreeMap<String,Object>();
        for (Gun g:Gun.values()) result.put(g.name(),Map.of(
                "capacity",g.capacity,"range",g.range,"physicalScale",g.scale,"perCycle",g.shots,
                "weight",g.weight(),"reload",g.reload,"perfect",g.perfect,"window",g.window));
        return result;
    }
    static void add(JsonArray out,AbilitySkill skill) {
        var values=new ArrayList<Map<String,?>>();
        for (int rank=1;rank<=skill.maxRank();rank++) {
            values.add(switch(skill.index()) {
                case 0 -> Map.of("movement",resonanceSpeed(rank)*.5,"attackSpeed",resonanceSpeed(rank),"expire",40,"stacks",4);
                case 1 -> Map.of("range",matrixRange(rank),"frequency",matrixRate(rank),"armorReduction",.08,"calibration",40);
                case 2 -> Map.of("flat",20+15*(rank-1),"physicalScale",.60,"range",22,"mark",60,"repeatCost",20,"overclock",40);
                case 3 -> Map.of("charges",2,"refill",skill.getCooldownTicks(rank),"range",12,"repair",120,"repairCost",30,
                        "escort",List.of(.05,.28),"placed",List.of(.07,.38),"durability",List.of(3,4),"interval",List.of(7,36));
                case 4 -> Map.of("range",5,"duration",5,"repeatWindow",30,"repeatCost",20);
                case 5 -> Map.of("range",18,"duration",120,"sweep",.07,"pierce",.80,"windup",12);
                case 6 -> Map.of("k",k(rank),"tiers",List.of(0,40,80),"duration",List.of(armorTicks(0),armorTicks(1),armorTicks(2)),
                        "twoGunShield",List.of(shield(0,2),shield(1,2),shield(2,2)),"oneGunMultiplier",.5,
                        "pierce",1.30*k(rank),"slash",.65*k(rank),"finish",1.50*k(rank),"interruptible",12);
                case 7 -> Map.of("k",k(rank),"core",coreHealth(rank),"barrier",wallHealth(rank),"duration",fortTicks(rank),
                        "bonus",fortBonus(rank),"shell",.24*k(rank),"blast",1.1*k(rank),"salvo",.55*k(rank));
                default -> throw new IllegalArgumentException(skill.getId());
            });
        }
        out.add(RosterSnapshot.effect(skill,"orbit","branch_mechanic",
                SnapshotJson.field(values,"rule_set",SnapshotJson.source(OrbitRules.class,"Gun"),
                        skill.description(),"按阶，射击与蓄力随局部行动，已生效状态按真实时间","real_tick")));
    }
}
