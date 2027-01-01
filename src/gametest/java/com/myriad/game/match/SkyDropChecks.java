package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.worlds.RealmScene;
import com.myriad.game.realm.worlds.TrialGround;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Known high support, native FALL damage and regular death settlement on the imported arena.
 * The fixture stages altitude and force, not a lethal event or the credited player. */
final class SkyDropChecks {
    private SkyDropChecks() {}

    static void run(ArenaFixtureChecks.Suite s,boolean cherry) throws Exception {
        var gm=GameManager.get();
        var level=s.server.overworld();
        var site=TrialGround.site(level,UUID.randomUUID(),cherry,false,427);
        var ground=new TrialGround(s.world,site,new RealmScene() {
            public void tick(Frame f) {}
            public Hint hint(Member m) { return null; }
        });
        boolean installed=false;
        try {
            CherryMinionRouteChecks.openMatch(s,false);
            for (var c:ground.cells()) level.getChunkAt(c.pos());
            installed=ground.install();
            s.check(installed,"controlled landing court");
            var p=s.players.getFirst();
            var enemy=s.opponent(p);
            var start=SkyEncounter.layout(cherry).center().add(2,0,0);
            long elapsed=4200;
            s.clock(gm.getMatchStartTime()+elapsed);
            var sky=gm.startSkyTrial(false);
            p.setOnGround(true);
            p.setPos(start);
            p.setDeltaMovement(Vec3.ZERO);
            enemy.setPos(start.add(2,0,0));
            sky.tick(level,elapsed);
            var health=p.getMaxHealth();
            s.check(sky.fallDamage(p,health)<=health*.1f && sky.fallSource(p)==null,"bounded misstep");
            MatchAssists.controlled(enemy,p);
            s.check(sky.fallSource(p)==null,"a slow is not a push");
            p.setHealth(8);
            p.setOnGround(false);
            p.damageCooldownTime=0;
            p.hurtServer(level,p.damageSources().fall(),50);
            s.check(p.getHealth()>=1 && p.getHealth()<8 && !HeroRespawnSystem.isWaiting(p),"actual fall bounded: "+p.getHealth());
            float remaining=p.getHealth();
            p.setOnGround(true);
            p.setHealth(health);
            KnockbackBuffer.clear(p.getUUID());
            sky.tick(level,++elapsed);
            s.check(KnockbackBuffer.apply(enemy,p,new Vec3(1,.12,0)) && sky.fallSource(p)==enemy,"accepted push");
            for (int i=0;i<5;i++) sky.tick(level,++elapsed);
            s.check(sky.fallSource(p)==null,"stayed on platform");
            KnockbackBuffer.clear(p.getUUID());
            s.check(KnockbackBuffer.apply(enemy,p,new Vec3(.95,.25,0)),"second push");
            p.setOnGround(false);
            for (int i=0;i<12;i++) sky.tick(level,++elapsed);
            s.check(sky.fallSource(p)==enemy && sky.fallDamage(p,health)==health,"lethal during forced flight");
            p.setOnGround(true);
            sky.tick(level,++elapsed);
            s.check(sky.fallSource(p)==null,"safe landing cleared old shove");
            KnockbackBuffer.clear(p.getUUID());
            int kills=gm.killsOf(enemy), deaths=gm.deathsOf(p);
            s.check(KnockbackBuffer.apply(enemy,p,new Vec3(1,.12,0)),"lethal push");
            p.setOnGround(false);
            sky.tick(level,++elapsed);
            p.setHealth(4);
            p.hurtTime=0;
            p.damageCooldownTime=0;
            p.hurtServer(level,p.damageSources().fall(),50);
            s.check(HeroRespawnSystem.isWaiting(p) && gm.killsOf(enemy)==kills+1 && gm.deathsOf(p)==deaths+1,
                    "credited once hp="+p.getHealth()+" kills="+gm.killsOf(enemy)+" deaths="+gm.deathsOf(p));
            p.hurtServer(level,p.damageSources().fall(),50);
            s.check(gm.killsOf(enemy)==kills+1 && gm.deathsOf(p)==deaths+1,"death duplicate");
            Myriad.LOGGER.info("[realm-drop] cherry={} fall=50 before=8 after={} hostile push one kill, one death",cherry,remaining);
        } finally {
            gm.stopSkyTrial();
            gm.resetToLobby(s.server,false);
            s.removePlayers();
            if (installed) {
                s.check(ground.restore() && s.server.saveEverything(true,true,true),"fall court restore");
                ground.releaseAfterSave();
            }
        }
    }
}
