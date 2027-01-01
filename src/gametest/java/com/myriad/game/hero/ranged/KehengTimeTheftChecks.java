package com.myriad.game.hero.ranged;

import com.myriad.character.*;
import com.myriad.character.skills.keheng.*;
import net.minecraft.gametest.framework.GameTestHelper;

/** Retain the CI registration while replacing the removed mark mechanic with eight legal builds. */
public final class KehengTimeTheftChecks {
    public static void run(GameTestHelper h){
        var stats=FirstGroupGrowth.innateStats(CharacterType.KEHENG,20);
        h.assertTrue(stats.physicalAttack()==74&&stats.spellPower()==425&&stats.physicalDefense()==111
                &&stats.magicResistance()==135,"Level 20 without purchases");
        for(int p=0;p<2;p++)for(int e=4;e<6;e++)for(int r=6;r<8;r++){
            var levels=new java.util.HashMap<String,Integer>();
            for(int i:new int[]{p,2,3,e,r}){
                var node=FirstGroupSkills.node("keheng",i);
                levels.put(node.getId(),node.maxRank());
                h.assertTrue((i<2?FirstGroupSkills.selected("keheng",0,levels):FirstGroupSkills.resolve(CharacterType.KEHENG,node.slot(),levels))==node,"Selected candidate "+i);
            }
            h.assertTrue(levels.values().stream().mapToInt(n->n).sum()==25,"Five free passive ranks, twenty paid");
        }
        for(int r=1;r<=5;r++){
            var q=FirstGroupSkills.node("keheng",2).damageFormulas().getFirst();
            h.assertTrue(Math.abs(q.value(r,0,400,0,0)-(300+80*(r-1)))<.001,"Q rank and total SP "+r);
            h.assertTrue(Math.abs(EngravedEchoSkill.ratio(r)-(.25+.05*r))<.001,"Echo rank "+r);
        }
        h.assertTrue(BeyondOneSecondSkill.restore(1800,400,3)==980&&BeyondOneSecondSkill.restore(400,1800,3)==0,"Rewind net loss");
        h.succeed();
    }
}
