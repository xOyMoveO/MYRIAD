package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.tactics.AiCasterTargeting.*;
import com.myriad.character.CharacterType;
import com.myriad.character.skills.keheng.*;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.player.PlayerDataProvider;

/** Act only on released observations and the caster's own resources. */
final class AiKehengPolicy extends AiHeroPolicy {
    @Override AiProgressionManager.HeroBuild build(boolean alternate) {
        return alternate
                ? profile(CharacterType.KEHENG,true,"BBA","wisdom","cooldown","defense","movement_speed")
                : profile(CharacterType.KEHENG,false,"AAB","wisdom","cooldown","movement_speed","speed","defense");
    }
    static com.myriad.game.ai.engine.AiReactionBuffer.TrackedEnemy choose(
            com.myriad.game.ai.engine.AiReactionBuffer memory,
            com.myriad.game.ai.engine.AiReactionBuffer.TrackedEnemy current,AiHeroPolicy.Context c){
        if(current==null||!current.isCurrentlyVisible()||!current.hasLineOfSight||c.retreat())return current;
        var best=current;
        double high=Double.NEGATIVE_INFINITY;
        for(var e:memory.trackedEnemies()){
            if(!e.isCurrentlyVisible()||!e.hasLineOfSight||e.lastKnownHp<=0)continue;
            double distance=c.obs().self().pos().distanceTo(e.lastKnownPos);
            if(distance>7.0&&e!=current)continue;
            double hp=(e.lastKnownHp+e.lastKnownShield-KehengTimeFields.pending(c.player(),e.id))/Math.max(1,e.lastKnownMaxHp);
            double value=switch(e.role){
                case RANGED_DPS -> 3.5;
                case MAGE -> 3;
                case SUPPORT -> 2;
                case ASSASSIN -> 1;
                default -> -1;
            };
            if(hp<=0)value-=20;
            else if(hp*e.lastKnownMaxHp<=EngravedEchoSkill.forecast(c.player(),e.id,e.lastKnownPos))value-=3;
            else if(hp<.3)value+=4;
            value+= (nearby(c,e.lastKnownPos,5)==1?1:0) - hp*3 - distance*.16 + (e==current?.6:0);
            if(value>high){high=value;best=e;}
        }
        return best;
    }
    @Override boolean aligned(Context c,Plan plan){
        if(plan.slot()!=1)return true;
        var landing=OffbeatStepSkill.freeLanding(c.player(),c.player().getLookAngle());
        return landing!=null && (!c.retreat() || !c.enemy() ||
                landing.distanceToSqr(c.focus().lastKnownPos)>c.distance()*c.distance());
    }
    @Override double basicRange(Context c){return 5.3;}
    @Override double clearRange(Context c){return c.ready(0)?6.8:0;}

    @Override Plan decide(Context c) {
        var self=c.obs().self();
        var p=c.player();
        var d=PlayerDataProvider.get(p);
        if(self.dashing()||KehengState.hidden(p))return idle();
        boolean danger=c.incoming()||self.hpRatio()<.38;
        if(!c.ultimateB() && (danger || c.retreat()) && c.ready(3) && d.getBuff("g1_keheng_heal")>0){
            var landing=BeyondOneSecondSkill.landing(p);
            if(landing!=null && nearby(c,landing,6)<=nearby(c,self.pos(),6)
                    && AiSkillPlacement.safeEngage(c.obs(),landing,false))return cast(3);
        }
        if(c.retreat()){
            if(c.ready(1)&&!self.rooted()&&(c.incoming()||c.enemy()&&c.distance()<8)){
                var away=c.escape();
                for(float angle:new float[]{0,.64f,-.64f}){
                    var bearing=away.yRot(angle);
                    var landing=OffbeatStepSkill.freeLanding(p,bearing);
                    if(landing==null || landing.distanceToSqr(self.pos())<9 || !c.safe(landing))continue;
                    if(c.enemy()&&landing.distanceToSqr(c.focus().lastKnownPos)<=c.distance()*c.distance())continue;
                    return aim(1,self.eyePos().add(bearing.scale(6))).move(MoveInput.NONE);
                }
            }
            return c.enemy()&&c.ready(0)&&c.distance()<7?shot(0,0):idle();
        }
        if(!c.enemy()){
            if(c.farm()==null)return idle();
            return c.distance()>basicRange(c)&&c.distance()<=clearRange(c)&&c.farm().kind()!=AiFarmTarget.Kind.STRUCTURE
                    ?shot(0,0):basic(0);
        }
        var foe=c.focus();
        double range=c.distance();
        double remaining=foe.lastKnownHp+foe.lastKnownShield-KehengTimeFields.pending(p,foe.id);
        if(remaining<=0)return track(0);
        if(remaining<=EngravedEchoSkill.forecast(p,foe.id,foe.lastKnownPos))
            return KehengState.busy(p,-1)?track(0):basic(0);
        boolean burst=c.ready(2)&&c.ready(0);
        boolean group=nearby(c,foe.lastKnownPos,3)>1;
        if(c.ultimateB()&&c.ready(3)&&range<=6.3&&burst&&d.getMana()>=320
                &&KehengState.charges(p)>0&&(group||remaining>.28*foe.lastKnownMaxHp))
            return cast(3).move(MoveInput.NONE);
        if(c.ready(0)&&range<=6.95)return shot(0,0);
        if(c.ready(2)&&c.majorB()&&range<FollowingSecondSkill.RANGE-.2)
            return aim(2,within(c,impact(c,8),FollowingSecondSkill.RANGE-.25));
        if(c.ready(2)&&!c.majorB()&&range<=5.35)return shot(2,0);
        if(c.ready(1)&&!self.rooted()&&range>5.3&&range<=6.0&&KehengState.charges(p)==2
                &&c.commit()&&c.safe(foe.lastKnownPos))return shot(1,0).move(MoveInput.NONE);
        if(KehengState.busy(p,-1))return track(0);
        return basic(0);
    }
}
