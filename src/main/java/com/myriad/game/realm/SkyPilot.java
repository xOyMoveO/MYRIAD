package com.myriad.game.realm;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.network.payload.SkyBattlePayload;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.network.payload.SkyBattlePayload.SkyAction;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyEncounter.*;

/** Local temple policy. Decisions use only the same public frame and private affordance as the HUD.
 * Never search the level for a carrier, challenger or hidden enemy.
 */
public final class SkyPilot {
    public record Choice(Vec3 goal,Action press) {}
    private int contested;
    private long resumeAt;

    public Choice choose(Vec3 feet,SkyBattlePayload frame,long now) {
        if (frame==null || now<resumeAt) return null;
        var relative=feet.subtract(CENTER);
        // Hand back to normal navigation on a different floor and outside the open court.
        if (relative.y<-.3 || relative.y>2 || relative.horizontalDistanceSqr()>42.25) {
            contested=0;
            return null;
        }
        var offered=frame.action();
        if (offered==Action.CANCEL && frame.progress()==0) {
            if (++contested>=20) {
                // Release a stalled channel so normal combat can drive the challenger away.
                contested=0;
                resumeAt=now+60;
                return new Choice(feet,Action.CANCEL);
            }
        } else contested=0;
        return switch (frame.phase()) {
            case RINGS -> {
                Vec3 best=null;
                int[] counts={frame.west(),frame.east(),frame.north()};
                for (int i=0;i<3;i++) {
                    if (counts[i]<=0) continue;
                    var anchor=ANCHORS.get(i);
                    if (best==null || feet.distanceToSqr(anchor)<feet.distanceToSqr(best)) best=anchor;
                }
                boolean canHit=offered==Action.WEST || offered==Action.EAST || offered==Action.NORTH;
                yield best==null?null:new Choice(best,canHit?offered:Action.NONE);
            }
            case WARDEN -> {
                var threat=frame.attack()<0 ? null : Attack.values()[frame.attack()];
                double side=relative.x<0 ? -1 : 1;
                Vec3 retreat=switch(threat) {
                    case PRESSURE -> CENTER.add(side*5.6,0,0);
                    case BEAM -> CENTER.add(side*2,0,0);
                    case SWEEP -> CENTER.add(0,0,-1.8);
                    case SHOCK -> CENTER;
                    case null -> CENTER;
                };
                yield new Choice(retreat,offered==Action.WARDEN ? offered : Action.NONE);
            }
            case CORE -> new Choice(CENTER,offered==Action.CLAIM ? offered : Action.NONE);
            default -> null;
        };
    }

    public boolean tick(AiHeroPlayer hero,SkyBattlePayload frame,long now) {
        var decision=choose(hero.position(),frame,now);
        if (decision==null) return false;
        if (decision.press()!=Action.NONE)
            SkyBattle.request(hero,new SkyAction(frame.session(),frame.tick(),decision.press()));
        var d=decision.goal().subtract(hero.position());
        float speed=(float)Math.min(1,d.horizontalDistance()*.8);
        if (speed<.16) speed=0;
        float yaw=(float)Math.toDegrees(Math.atan2(-d.x,d.z));
        hero.motion().submitNavigation(new MoveInput(speed,0,false,false,false),yaw,now);
        return true;
    }
}
