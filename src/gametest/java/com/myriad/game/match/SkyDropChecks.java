package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.GameManager;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyGravity;
import com.myriad.game.realm.worlds.RealmScene;
import com.myriad.game.realm.worlds.TrialGround;
import java.util.UUID;
import net.minecraft.world.entity.ai.attributes.Attributes;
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
            double baseGravity=p.getAttributeValue(Attributes.GRAVITY);
            long elapsed=SkyAccess.FIRST_TICK;
            s.clock(gm.getMatchStartTime()+elapsed);
            var sky=gm.startSkyTrial(false);
            // Q70: Standing on ground directly beneath the elevated court must remain 100% gravity.
            p.setOnGround(true);
            p.setPos(start.x,81,start.z);
            p.setDeltaMovement(Vec3.ZERO);
            sky.tick(level,elapsed);
            s.check(sky.gravityTier(p)==SkyGravity.Tier.GROUND
                    && Math.abs(p.getAttributeValue(Attributes.GRAVITY)-baseGravity)<1e-6,
                    "under-bridge ground gravity leaked");
            // Standing on the authorized temple deck (Y=103) grants 70% gravity.
            p.setPos(start);
            p.setDeltaMovement(Vec3.ZERO);
            enemy.setPos(start.add(2,0,0));
            sky.tick(level,++elapsed);
            s.check(sky.gravityTier(p)==SkyGravity.Tier.TEMPLE
                    && Math.abs(p.getAttributeValue(Attributes.GRAVITY)-baseGravity*0.7)<1e-6,
                    "temple 70% gravity");
            var arrow=new net.minecraft.world.entity.projectile.arrow.Arrow(level,start.x,start.y+1,start.z,
                    new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ARROW),null);
            arrow.setOwner(p);
            double regular=arrow.getGravity();
            s.check(level.addFreshEntity(arrow) && regular>0 && Math.abs(arrow.getGravity()-.7*regular)<1e-7,
                    "temple launch gravity");
            var ball=net.minecraft.world.entity.EntityTypes.SNOWBALL.create(level,net.minecraft.world.entity.EntitySpawnReason.MOB_SUMMONED);
            ball.setOwner(p);
            ball.setPos(start.add(0,1,0));
            double thrown=ball.getGravity();
            s.check(level.addFreshEntity(ball) && thrown>0 && Math.abs(ball.getGravity()-.7*thrown)<1e-7,
                    "thrown projectile shares launch gravity");
            // Q71: Verify full-stage gravity tide phases (charge -> weightless -> settle protection).
            long tideStart=SkyEncounter.AWAKEN;
            sky.tick(level,tideStart);
            s.check(sky.gravityTide()==SkyGravity.Tide.CHARGING
                    && Math.abs(p.getAttributeValue(Attributes.GRAVITY)-baseGravity*0.7)<1e-6,
                    "tide charging preserves tier gravity");
            // Weightless phase (160..279) drops gravity to 35% and cushions free-fall velocity.
            // A clock jump discards prior flight ownership. Sample the last grounded tick first.
            sky.tick(level,tideStart+SkyGravity.CHARGE_TICKS-1);
            p.setOnGround(false);
            p.setDeltaMovement(0,-0.3,0);
            sky.tick(level,tideStart+SkyGravity.CHARGE_TICKS);
            s.check(sky.gravityTide()==SkyGravity.Tide.WEIGHTLESS
                    && Math.abs(p.getAttributeValue(Attributes.GRAVITY)-baseGravity*SkyGravity.WEIGHTLESS_FACTOR)<1e-6
                    && p.getDeltaMovement().y>-0.3,
                    "tide weightless gravity and updraft");
            s.check(Math.abs(arrow.getGravity()-.35*regular)<1e-7 && Math.abs(ball.getGravity()-.35*thrown)<1e-7,
                    "airborne shot follows tide");
            arrow.setNoGravity(true);
            s.check(arrow.getGravity()==0,"no-gravity retained");
            arrow.discard();
            ball.discard();
            s.check(SkyGravity.freeTravel(p) && SkyGravity.updraft(.42)==.42,
                    "free flight must not cap a stronger launch");
            KnockbackBuffer.clear(p.getUUID());
            s.check(KnockbackBuffer.apply(enemy,p,new Vec3(1,.12,0)) && sky.fallSource(p)==enemy, "hostile tide push");
            p.setDeltaMovement(.4,-.3,0);
            sky.tick(level,tideStart+SkyGravity.CHARGE_TICKS+1);
            s.check(!SkyGravity.freeTravel(p) && p.getDeltaMovement().equals(new Vec3(.4,-.3,0)),
                    "no travel compensation during hostile knockback");
            KnockbackBuffer.clear(p.getUUID());
            // Settling phase (280..339) protects ordinary missteps while keeping hostile shoves lethal.
            p.setOnGround(true);
            p.setPos(start);
            p.setDeltaMovement(Vec3.ZERO);
            sky.tick(level,tideStart+SkyGravity.CHARGE_TICKS+SkyGravity.WEIGHTLESS_TICKS);
            s.check(sky.gravityTide()==SkyGravity.Tide.SETTLING
                    && sky.fallDamage(p,p.getMaxHealth())==0f,
                    "tide settling protects ordinary fall");
            KnockbackBuffer.clear(p.getUUID());
            s.check(KnockbackBuffer.apply(enemy,p,new Vec3(1,.12,0))
                    && sky.fallDamage(p,p.getMaxHealth())==p.getMaxHealth(),
                    "tide settling must not excuse hostile knockback");
            KnockbackBuffer.clear(p.getUUID());
            // Advance past the 340-tick tide window into calm full-stage time for fall attribution tests.
            elapsed=tideStart+SkyGravity.WINDOW+5;
            p.setOnGround(true);
            p.setPos(start);
            p.setDeltaMovement(Vec3.ZERO);
            sky.tick(level,elapsed);
            s.check(sky.gravityTide()==SkyGravity.Tide.CALM
                    && Math.abs(p.getAttributeValue(Attributes.GRAVITY)-baseGravity*0.7)<1e-6,
                    "post-tide gravity restored to temple tier");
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
            Myriad.LOGGER.info("[realm-drop] cherry={} gravity tiers+tide, fall=50 before=8 after={} hostile push one kill, one death",cherry,remaining);
        } finally {
            gm.stopSkyTrial();
            s.check(s.players.getFirst().getAttribute(Attributes.GRAVITY).getModifiers().stream()
                    .noneMatch(m->m.id().getPath().startsWith("sky_gravity")),"gravity modifier leaked after stop");
            gm.resetToLobby(s.server,false);
            s.removePlayers();
            if (installed) {
                s.check(ground.restore() && s.server.saveEverything(true,true,true),"fall court restore");
                ground.releaseAfterSave();
            }
        }
    }
}
