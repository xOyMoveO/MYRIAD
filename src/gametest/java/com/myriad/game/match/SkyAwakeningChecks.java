package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.realm.*;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class SkyAwakeningChecks {
    private SkyAwakeningChecks() {}
    static void run(ArenaFixtureChecks.Suite s, boolean cherry) throws Exception {
        var level=s.server.overworld();
        var actor=s.players.getFirst();
        var old=actor.position();
        var velocity=actor.getDeltaMovement();
        var standing=actor.onGround();
        var layout=SkyEncounter.layout(cherry);
        for (boolean north : new boolean[]{true,false}) {
            var extra=new SkyAwakening(level,s.world,UUID.randomUUID(),cherry,north);
            var start=extra.pads().get(north ? 0 : 2);
            var next=extra.pads().get(north ? 2 : 0);
            var before=BlockPos.containing(start).below();
            var after=BlockPos.containing(next).below();
            s.check(extra.install(0),"strong terrace install");
            var gm=GameManager.get();
            try {
                var battle=gm.startSkyTrial();
                battle.awaken(extra);
                actor.setPos(start);
                actor.setOnGround(true);
                actor.setDeltaMovement(Vec3.ZERO);
                long base=gm.getMatchElapsedTicks(level.getGameTime());
                battle.tick(level,base);
                s.check(battle.frame(actor.getUUID()).action()==com.myriad.network.payload.SkyBattlePayload.Action.RISE,
                        "wind at active terrace");
                extra.tick(740,s.players);
                extra.tick(900,s.players);
                s.check(extra.northOpen()==north && RealmTerrain.supports(level,before) && level.isEmptyBlock(after),
                        "occupied deck held and alternative retracted");
                actor.setPos(old);
                extra.tick(920,s.players);
                extra.tick(1079,s.players);
                s.check(extra.northOpen()==north,"full notice before transfer");
                extra.tick(1080,s.players);
                s.check(extra.northOpen()!=north && !RealmTerrain.supports(level,before)
                        && RealmTerrain.supports(level,after),"move both platforms");
                extra.tick(3300,s.players);
                s.check(extra.northOpen()!=north,"missed warning cannot remove deck");
                extra.tick(3460,s.players);
                s.check(extra.northOpen()==north && RealmTerrain.supports(level,before)
                        && RealmTerrain.supports(level,BlockPos.containing(layout.center()).below())
                        && battle.snapshot().health()==8 && battle.snapshot().owner()==null,"only one unchanged warden");
            } finally {
                gm.stopSkyTrial();
                actor.setPos(old);
                actor.setOnGround(standing);
                actor.setDeltaMovement(velocity);
                s.check(extra.restore() && level.isEmptyBlock(before) && level.isEmptyBlock(after),"retract both terraces");
                s.check(s.server.saveEverything(true,true,true),"save extra terrace");
                extra.releaseAfterSave();
            }
        }
        Myriad.LOGGER.info("[realmfall-strong] cherry={} both banks, occupied delay, wind pads, warning, reversal and restore",cherry);
    }
}
