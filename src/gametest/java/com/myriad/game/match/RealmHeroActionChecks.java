package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.realm.SkyWind;
import com.myriad.game.realm.worlds.Inversion;
import com.myriad.game.realm.worlds.RealmScene.Site;
import com.myriad.game.realm.worlds.RealmTrial;
import com.myriad.game.realm.worlds.Starfall;
import com.myriad.game.realm.worlds.TrialGround;
import com.myriad.network.payload.RealmFramePayload;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/** The role's ability and its environmental interaction have independent assertions. Each
 * interaction starts from a fresh world controller on the actual installed court. */
final class RealmHeroActionChecks {
    private RealmHeroActionChecks() {}

    private static void rise(ArenaFixtureChecks.Suite s,ServerPlayer p) {
        var at=p.position();
        var wind=new SkyWind(p.level(),p.getUUID(),at);
        try {
            s.check(wind.step(p,0,SkyWind.Action.NONE) && wind.charged(),"launch");
            for (int i=1;i<=12;i++) {
                p.move(MoverType.SELF,p.getDeltaMovement());
                p.setDeltaMovement(p.getDeltaMovement().add(0,-.08,0).scale(.98));
                wind.step(p,i,SkyWind.Action.NONE);
            }
            s.check(p.getY()>at.y+5 && !p.onGround() && wind.step(p,13,SkyWind.Action.DEPLOY)
                    && !wind.charged(),"controlled glide");
        } finally {
            wind.close();
        }
    }

    static void run(ArenaFixtureChecks.Suite s,String key,Site layout,ServerPlayer p,ServerPlayer other) {
        if (key.equals("SKY_CITY")) {
            rise(s,p);
            return;
        }
        var gm=GameManager.get();
        var site=key.equals("convergence") ? TrialGround.site(p.level(),layout.session(),layout.cherry(),false,451) : layout;
        var scene=RealmMatchTrial.scene(key);
        var id=p.getUUID();
        var trial=new RealmTrial(key,scene,site,0,gm.trialSeats());
        var previous=s.onSend;
        var gravity=p.isNoGravity();
        var main=p.getMainArm();
        var data=PlayerDataProvider.get(p);
        var latest=new RealmFramePayload[1];
        s.onSend=(player,packet)->{
            if (player==p && packet instanceof ClientboundCustomPayloadPacket payload
                    && payload.payload() instanceof RealmFramePayload frame) latest[0]=frame;
            previous.accept(player,packet);
        };
        try {
            other.setPos(0,180,0);
            var at=RealmMatchTrial.probeStart(key,site,gm.factionOf(p)==Faction.GUARDIAN);
            p.setPos(at);
            p.setOnGround(true);
            p.setYRot(0);
            p.setXRot(key.equals("inversion")?-90:0);
            gm.attachRealmTrial(trial);
            int tick=RealmMatchTrial.probeTick(key);
            trial.tick(p.level(),tick);
            var initial=trial.hint(id);
            s.check(initial!=null && initial.actionable() && latest[0]!=null && latest[0].hint().equals(initial),
                    "missing initial interaction "+initial);
            int count=key.equals("whalesea")?6:1;
            for(int press=0;press<count;press++) {
                var sent=latest[0];
                var action=new RealmFramePayload.Press(sent.scope().session(),sent.scope().view(),sent.sequence(),sent.tick());
                s.receive(p,action);
                s.receive(p,action);
                int steps=switch (key) {
                    case "gatestation" -> 36;
                    case "starfall", "inversion" -> 18;
                    case "convergence" -> 6;
                    default -> 10;
                };
                for (int i=0;i<steps;i++) trial.tick(p.level(),++tick);
                s.check(trial.intents()==press+1,"missing or repeated world input "+trial.hint(id));
            }
            var next=trial.hint(id);
            boolean ok=switch (key) {
                case "convergence" -> next.key().equals("arrival.return") && p.getY()==site.center().y+4;
                case "whalesea" -> next.remaining()>0 && next.remaining()<=60 && next.key().equals("whale.brace");
                case "gatestation" -> next.key().equals("gate.cooldown") && p.getZ()>site.center().z+7;
                case "machinecity" -> trial.seated(id) && next.key().equals("machine.switch");
                case "ghostmarket" -> next.key().equals("market.rest");
                case "timeruins" -> next.key().equals("time.tree");
                case "mothertree" -> next.key().equals("tree.direct");
                case "starfall" -> ((Starfall)scene).status().changes()==1;
                case "inversion" -> ((Inversion)scene).up(id)==Direction.DOWN && p.isNoGravity();
                case "colossus" -> next.key().equals("colossus.ascend");
                default -> false;
            };
            s.check(ok, "wrong postcondition "+initial+" -> "+next+" at "+p.position());
        } finally {
            try {
                gm.attachRealmTrial(null);
            } finally {
                s.onSend=previous;
            }
        }
        s.check(GameManager.realmTrial()==null && !trial.seated(id) && p.isNoGravity()==gravity
                && p.getMainArm()==main && PlayerDataProvider.get(p)==data
                && latest[0]!=null && latest[0].kind()==RealmFramePayload.Kind.CLEAR,"scene detached");
    }
}
