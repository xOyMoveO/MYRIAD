package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.combat.DamageCalc;
import com.myriad.game.GameManager;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.arena.CherryRiftMonsterEntity;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.realm.SkyBattle;
import com.myriad.game.realm.SkyCamps;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyWind;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.network.payload.SkyBattlePayload.SkyAction;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyCamps.Form.*;

final class SkyHuntChecks {
    private SkyHuntChecks() {}

    private static Map<String,CherryRiftMonsterEntity> bodies(ArenaFixtureChecks.Suite s) {
        var found = new HashMap<String,CherryRiftMonsterEntity>();
        for (var mob : s.server.overworld().getEntitiesOfClass(CherryRiftMonsterEntity.class,
                new AABB(-150,60,-90,150,129,90))) {
            var key = MonsterManager.hitPointId(mob);
            if (key != null) s.check(found.putIfAbsent(key,mob) == null, "same source spawned twice " + key);
        }
        found.values().removeIf(mob -> mob.skyForm() == null);
        return found;
    }

    private static void stages(ArenaFixtureChecks.Suite s, boolean cherry, String spriteId, String birdId) {
        var gm = GameManager.get();
        var level = s.server.overworld();
        var rider = s.players.getFirst();
        var tempo = GameManager.combatTempo();
        var old = new SkyCamps(MonsterManager.spawnPointInfos(), tempo, true, 0);
        var stale = old.spawn(spriteId, 0, SkyAccess.FIRST_TICK);
        old.close();
        gm.startSkyCamps(true);
        var camps = GameManager.skyCamps();
        var current = camps.spawn(spriteId, 0, SkyAccess.FIRST_TICK);
        s.check(stale.equals(current) && camps.finish(stale) == null && camps.owns(current), "foreign receipt");
        camps.abort(current);
        // An occupied arrival pad keeps the original ground life. Vacating it must not clone that life.
        rider.setPos(current.feet());
        s.clock(gm.getMatchStartTime()+SkyAccess.FIRST_TICK);
        MonsterManager.tick(level);
        var spawned = bodies(s);
        s.check(spawned.size() == 3 && !spawned.containsKey(spriteId), "occupied arrival " + spawned);
        rider.setPos(0,180,0);
        s.clock(gm.getMatchStartTime()+SkyAccess.TEMPLE_TICK);
        MonsterManager.tick(level);
        s.check(spawned.equals(bodies(s)), "deep stage duplicated a live camp");
        var bird = spawned.get(birdId);
        s.check(!bird.shouldBeSaved(), "persisted isolated sky body");
        MonsterManager.damageModHealth(bird, 1);
        float hp = MonsterManager.modHealth(bird);
        gm.stopSkyCamps();
        s.check(bodies(s).isEmpty() && bird.isAlive() && !bird.isNoGravity() && bird.skyForm() == null
                && bird.position().equals(MonsterManager.campMarker(birdId,Vec3.ZERO))
                && MonsterManager.modHealth(bird) == hp, "survivor did not return to ground");
        MonsterManager.resetArenaRuntime(s.server);
        s.check(camps.spawn(spriteId,1,SkyAccess.TEMPLE_TICK) == null && GameManager.skyCamps() == null, "trial not closed");
    }

    private static long flight(ArenaFixtureChecks.Suite s, CherryRiftMonsterEntity bird, long now) {
        var stand = bird.position();
        var rider = s.players.getFirst();
        rider.setPos(stand.add(-1.6,0,0));
        var observations = MonsterManager.campSnapshotsFor(s.server.overworld(), GameManager.get().factionOf(rider));
        var seen = observations.stream().filter(c -> bird.getUUID().equals(c.entityId())).findFirst().orElseThrow();
        s.check(seen.marker().equals(stand) && rider.position().distanceToSqr(seen.marker()) < 17 * 17,
                "sky camp leash must use its platform, not the original ground marker");
        int landings = 0;
        for (int i=1; i<=120; i++) {
            s.clock(++now);
            MonsterManager.tick(s.server.overworld());
            var motion = SkyCamps.motion(bird.skyForm(),i);
            s.check(Math.abs(bird.getY()-stand.y-motion.lift()) < .001, "lift " + i);
            if (motion.grounded()) {
                landings++;
                s.check(bird.position().equals(stand) && !bird.isNoGravity(), "landing " + i);
                s.check(rider.hasLineOfSight(bird)
                        && rider.getEyePosition().distanceToSqr(bird.getBoundingBox().getCenter()) <= 2.5*2.5,
                        "melee line blocked " + bird.skyForm() + " " + i);
            }
        }
        s.check(landings == 50, "short melee window");
        return now;
    }

    private static void glide(ArenaFixtureChecks.Suite s, boolean cherry) {
        var camps = GameManager.skyCamps();
        var rider = s.players.getFirst();
        var wind = new SkyWind(s.server.overworld(),rider.getUUID(),SkyEncounter.layout(cherry).stations().getFirst());
        rider.setPos(0,180,0);
        rider.setOnGround(false);
        rider.setYRot(-90);
        s.check(wind.step(rider,0,SkyWind.Action.DEPLOY) && !camps.has(rider,SPRITE), "sprite recharge");
        s.check(camps.has(rider,FALCON), "spent falcon on launch");
        rider.setYRot(0);
        s.check(wind.step(rider,1,SkyWind.Action.NONE) && !camps.has(rider,FALCON)
                && Math.abs(rider.getDeltaMovement().z-.5)<.001, "falcon turn");
        s.check(wind.step(rider,6,SkyWind.Action.NONE) && Math.abs(rider.getDeltaMovement().z-.4)<.001,
                "turn boost did not end");
        s.check(!wind.step(rider,7,SkyWind.Action.CANCEL) && !wind.step(rider,8,SkyWind.Action.DEPLOY),
                "free second glide");
        wind.close();
    }

    private static int kill(ArenaFixtureChecks.Suite s, CherryRiftMonsterEntity mob) {
        var rider = s.players.getFirst();
        rider.setPos(mob.position().add(-1.6,0,0));
        var data = PlayerDataProvider.get(rider);
        int gold = data.getGold();
        if (mob.skyForm() == DRAKE) {
            s.check(!mob.isNoGravity() && rider.hasLineOfSight(mob), "drake not reachable on landing");
            DamageCalc.dealPhysicalBladeHit(rider,mob,MonsterManager.modMaxHealth(mob)*4);
        } else {
            DamageCalc.dealDamage(rider,mob,MonsterManager.modMaxHealth(mob)*4,DamageCalc.Kind.TRUE);
        }
        s.check(!mob.isAlive() && !MonsterManager.isMonster(mob) && data.getGold() > gold,
                "death event reward " + mob.skyForm() + " " + gold + " -> " + data.getGold());
        int paid = data.getGold(), xp = data.getXp();
        MonsterManager.onKill(rider,mob);
        s.check(data.getGold() == paid && data.getXp() == xp, "replay after actual death");
        return paid-gold;
    }

    private static void summon(ArenaFixtureChecks.Suite s, Vec3 home) {
        var rider = s.players.getFirst();
        var gm = GameManager.get();
        var level = s.server.overworld();
        var battle = gm.startSkyTrial();
        try {
            rider.hurtTime = 0;
            rider.setPos(home);
            rider.setOnGround(true);
            rider.setDeltaMovement(Vec3.ZERO);
            long tick = gm.getMatchElapsedTicks(level.getGameTime());
            battle.tick(level,++tick);
            var frame = battle.frame(rider.getUUID());
            s.check(frame != null && frame.action() == Action.RISE, "missing wind action " + frame);
            SkyBattle.request(rider,new SkyAction(frame.session(),frame.tick(),Action.RISE));
            battle.tick(level,++tick);
            s.check(!rider.onGround() && rider.getDeltaMovement().y > 1
                    && !GameManager.skyCamps().has(rider,DRAKE), "personal wind");
        } finally {
            gm.stopSkyTrial();
        }
    }

    static void run(ArenaFixtureChecks.Suite s) {
        var level = s.server.overworld();
        var gm = GameManager.get();
        boolean cherry = GameManager.combatTempo() == com.myriad.game.arena.MatchTempo.CHERRY_V3;
        String spriteId = cherry ? "west_garden_hare_1" : "w_hare_front";
        String birdId = cherry ? "west_gate_fox" : "w_scout_in";
        String colossusId = cherry ? "west_garden_jade_beast" : "w_walker";
        String eastSpriteId = cherry ? "east_garden_hare" : "e_hare_front";
        var rider = s.players.getFirst();
        long original = level.getGameTime();
        double fall = rider.getAttributeValue(Attributes.FALL_DAMAGE_MULTIPLIER);
        var killed = new java.util.ArrayList<CherryRiftMonsterEntity>();
        try {
            stages(s, cherry, spriteId, birdId);
            gm.startSkyCamps(true);
            var camps = GameManager.skyCamps();
            long now = gm.getMatchStartTime()+SkyEncounter.AWAKEN;
            s.clock(now);
            MonsterManager.tick(level);
            var first = bodies(s);
            s.check(first.size() == 6, "sky camp count " + first.keySet());
            var bird = first.get(birdId);
            var sprite = first.get(spriteId);
            s.check(bird.skyForm() == FALCON && sprite.skyForm() == SPRITE
                    && first.get(colossusId).skyForm() == COLOSSUS, "first wave");
            now = flight(s,bird,now);
            var data = PlayerDataProvider.get(rider);
            rider.setPos(sprite.position().add(-1.5,0,0));
            int gold = data.getGold();
            MonsterManager.onKill(rider,sprite);
            s.check(data.getGold() == gold && !camps.has(rider,SPRITE), "paid live monster");
            MonsterManager.onAttacked(sprite,rider,1);
            s.clock(++now);
            MonsterManager.tick(level);
            s.check(sprite.getTarget() == rider, "no retaliation");
            float hp = rider.getHealth();
            for (int i=0; i<16; i++) {
                s.clock(++now);
                MonsterManager.tick(level);
            }
            s.check(rider.getHealth() < hp, "no damage on strike");
            rider.setHealth(hp);
            long dead = now;
            int delay = GameManager.combatTempo().respawnSeconds(sprite.variant())*20;
            for (var mob : List.of(sprite,bird)) {
                s.check(MonsterManager.damageModHealth(mob,MonsterManager.modMaxHealth(mob)), "lethal");
                MonsterManager.onKill(rider,mob);
                int total = data.getGold(), xp = data.getXp();
                s.check(total > gold && camps.has(rider,mob.skyForm()), "missing payout");
                MonsterManager.onKill(rider,mob);
                s.check(data.getGold() == total && data.getXp() == xp, "duplicate camp reward");
                gold = total;
                MonsterManager.onDeath(mob,rider);
                mob.discard();
                MonsterManager.onDeath(mob,rider);
            }
            glide(s, cherry);
            s.clock(dead+delay-1);
            MonsterManager.tick(level);
            s.check(!bodies(s).containsKey(spriteId), "early spawn");
            s.clock(dead+delay);
            MonsterManager.tick(level);
            s.check(bodies(s).get(spriteId).skyForm() == SENTINEL, "next sentinel");
            now = dead+Math.max(delay,GameManager.combatTempo().respawnSeconds(bird.variant())*20);
            s.clock(now);
            MonsterManager.tick(level);
            var next = bodies(s);
            var drake = next.get(birdId);
            s.check(next.size() == 6 && drake.skyForm() == DRAKE, "next drake");
            now=flight(s,drake,now);
            var perch=drake.position();
            rider.setPos(perch.add(0,0,cherry?-5:5));
            s.clock(now+70);
            MonsterManager.tick(level);
            MonsterManager.onAttacked(drake,rider,1);
            for (int i=71;i<=120;i++) {
                s.clock(now+i);
                MonsterManager.tick(level);
                if (i==94) {
                    s.check(drake.position().subtract(perch).horizontalDistanceSqr()>2.25,"no drake pursuit "+drake.position()+" "+perch);
                    rider.setPos(0,180,0);
                }
            }
            s.check(drake.position().equals(perch) && !drake.isNoGravity(),"drake failed to land");
            var sentinel = next.get(spriteId);
            var colossus = next.get(colossusId);
            var actual = next.get(eastSpriteId);
            killed.addAll(List.of(actual,sentinel,colossus,drake));
            int paid = kill(s,actual);
            kill(s,sentinel);
            s.check(SkyCamps.resistKnockback(rider) && !SkyCamps.resistKnockback(rider), "one knockback");
            kill(s,colossus);
            s.check(camps.has(rider,COLOSSUS) && rider.getAttributeValue(Attributes.FALL_DAMAGE_MULTIPLIER)
                    == fall*.5, "temporary light fall");
            kill(s,drake);
            summon(s,drake.position());
            Myriad.LOGGER.info("[realmfall-hunt] cherry={} occupied pad, stage handoff, six bodies, two 120-tick circuits, "
                    + "retaliation, five perks, replay protection, four real deaths (sprite +{} gold)",cherry,paid);
        } finally {
            rider.setPos(0,180,0);
            rider.setDeltaMovement(Vec3.ZERO);
            gm.stopSkyCamps();
            boolean released = killed.stream().allMatch(CherryRiftMonsterEntity::isRemoved);
            MonsterManager.resetArenaRuntime(s.server);
            s.clock(original);
            s.check(released, "sky corpse still occupies deck");
            s.check(rider.getAttributeValue(Attributes.FALL_DAMAGE_MULTIPLIER) == fall, "cross-match fall bonus");
        }
    }
}
