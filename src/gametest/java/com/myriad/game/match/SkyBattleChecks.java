package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.balance.DamageGrowthChecks;
import com.myriad.game.realm.SkyCombat;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.realm.SkyCity;
import com.myriad.game.realm.SkyCourt;
import com.myriad.game.realm.SkyShuttle;
import com.myriad.game.realm.SkyGarden;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.GameManager;
import com.myriad.game.realm.SkyBattle;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.network.payload.SkyBattlePayload.SkyAction;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import static com.myriad.game.realm.SkyEncounter.*;

final class SkyBattleChecks {
    private final ArenaFixtureChecks.Suite suite;
    private final SkyBattle battle;
    private long time;
    private final Layout map;

    private SkyBattleChecks(ArenaFixtureChecks.Suite suite) {
        this.suite=suite;
        time=GameManager.get().getMatchElapsedTicks(suite.server.overworld().getGameTime());
        battle=GameManager.get().startSkyTrial();
        map=layout(battle.snapshot().cherry());
    }

    private void advance(int ticks) {
        // The resolver clock runs inside one GameTest tick. Advance the same hurt windows that
        // LivingEntity would otherwise keep frozen until the next real world tick.
        for (int i=0;i<ticks;i++) {
            for (var player:suite.players) {
                if (player.hurtTime>0) player.hurtTime--;
                if (player.damageCooldownTime>0) player.damageCooldownTime--;
            }
            battle.tick(suite.server.overworld(),++time);
        }
    }

    private SkyAction command(ServerPlayer p,Action expected) {
        var f=battle.frame(p.getUUID());
        suite.check(f!=null && f.action()==expected,"expected "+expected+" got "+f);
        return new SkyAction(f.session(),f.tick(),expected);
    }

    private void use(ServerPlayer p,Action action) {
        var input=command(p,action);
        SkyBattle.request(p,input);
        SkyBattle.request(p,input);
        advance(1);
    }

    static void run(ArenaFixtureChecks.Suite suite) {
        var test=new SkyBattleChecks(suite);
        var a=suite.players.stream().filter(p->"tianxing".equals(PlayerDataProvider.get(p).getCharacterId()))
                .findFirst().orElseThrow();
        var b=suite.opponent(a);
        float hpA=a.getHealth(),hpB=b.getHealth();
        try {
            test.verify(a,b);
        } finally {
            GameManager.get().stopSkyTrial();
            for (var p:java.util.List.of(a,b)) {
                p.setPos(0,180,0);
                p.setHealth(p==a?hpA:hpB);
                p.hurtTime=0;
                p.damageCooldownTime=0;
                p.setDeltaMovement(Vec3.ZERO);
            }
        }
        suite.check(GameManager.skyBattle()==null && test.battle.snapshot().phase()==Phase.FINISHED,"stop");
        suite.check(suite.server.overworld().getEntitiesOfClass(SkyCombat.class,new AABB(-60,72,-60,60,145,60)).isEmpty(),
                "residual combat bodies");
        Myriad.LOGGER.info("[realmfall-battle] cherry={} player melee, Thunder Arc, ritual, chamber, restart, "
                +"late contest, beam, dual boarding, counter, rollback",test.battle.snapshot().cherry());
    }

    private SkyCombat body(Vec3 at) {
        var bodies=suite.server.overworld().getEntitiesOfClass(SkyCombat.class,new AABB(at,at).inflate(1));
        suite.check(bodies.size()==1,"missing combat body "+at+" got "+bodies);
        return bodies.getFirst();
    }

    private void arc(ServerPlayer player,Vec3 target) {
        var data=PlayerDataProvider.get(player);
        var skill=FirstGroupSkills.node("tianxing",3);
        int rank=data.skillLevel(skill.getId()),cooldown=data.getCooldown(skill.getId());
        float mana=data.getMana();
        long start=suite.server.overworld().getGameTime();
        try {
            data.setSkillLevel(skill.getId(),1);
            data.setMana(700);
            data.setCooldown(skill.getId(),0);
            player.setPos(target.add(-5,0,0));
            player.setYRot(-90);
            player.setXRot(9);
            SkillSystem.cast(player,skill.slot());
            for (int t=0;t<32;t++) {
                suite.clock(start+t);
                AbilityRuntime.tick(player);
                advance(1);
            }
        } finally {
            AbilityRuntime.clear(player);
            data.setSkillLevel(skill.getId(),rank);
            data.setCooldown(skill.getId(),cooldown);
            data.setMana(mana);
            suite.clock(start);
        }
    }

    private void ritual(ServerPlayer a,ServerPlayer b) {
        for (int i=0;i<4;i++) {
            var visitor=i%2==0 ? a : b;
            visitor.setPos(map.stones().get(i));
            visitor.setOnGround(true);
            advance(16);
            use(visitor,Action.STONE);
            suite.check(battle.snapshot().opened()==(i>=2),"shared stone threshold "+i);
        }
        suite.check(battle.snapshot().lit()==15,"all four stones");
        for (var visitor:java.util.List.of(a,b)) {
            visitor.setPos(map.gate());
            advance(16);
            use(visitor,Action.ENTER);
            suite.check(visitor.position().distanceToSqr(map.court())<5,"court entry");
            var visit=battle.frame(visitor.getUUID());
            suite.check(visit.seals()==0 && visit.visitUntil()==visit.tick()+300,"personal court deadline");
            if (visitor==a) {
                int seen=0;
                visitor.setPos(map.court().add(0,0,3));
                advance(1);
                suite.check(battle.frame(visitor.getUUID()).seals()==0,"sentinel sealed");
                for (var seal:com.myriad.game.realm.SkyCourt.Seal.values()) {
                    visitor.setPos(map.court().add(seal.x,0,seal.z));
                    advance(2);
                    seen|=seal.bit();
                    var f=battle.frame(visitor.getUUID());
                    suite.check(f.seals()==seen && f.visitUntil()==visit.visitUntil()
                            && battle.frame(b.getUUID()).seals()==0,"inspect once without extending stay "+seal);
                }
            }
            visitor.fallDistance=24;
            if (visitor==a) {
                advance(1);
                use(visitor,Action.EXIT);
            } else {
                advance(299);
                suite.check(battle.frame(visitor.getUUID()).visitUntil()==visit.visitUntil(),"court until last tick");
                advance(1);
                suite.check(battle.frame(visitor.getUUID()).visitUntil()==0,"court timeout");
            }
            suite.check(visitor.position().distanceToSqr(map.gate())<5 && visitor.fallDistance==0
                    && battle.fallSource(visitor)==null,"court exit");
        }
        b.setPos(0,180,0);
        advance(16);
    }

    private void archives(ServerPlayer a,ServerPlayer b) {
        var level=suite.server.overworld();
        boolean cherry=battle.snapshot().cherry();
        var ship=cherry?SkyGarden.activeFerry(level).ferry():SkyCity.active(level).ferries().getFirst();
        var id=a.getUUID();
        suite.check(battle.frame(id).permits()==7 && battle.frame(b.getUUID()).permits()==0,
                "archive grants per seat only on completion");
        a.setOnGround(true);
        a.setPos(SkyCourt.Lever.ROUTE.at(map));
        advance(20);
        ship.setShiftHold(true);
        use(a,Action.CHART);
        suite.check(battle.frame(id).permits()==7,"failed operation did not consume grant");
        ship.setShiftHold(false);
        var previous=ship.publishedNextStop();
        advance(1);
        if (battle.clockTick()%4==0) advance(1);
        var offered=command(a,Action.CHART);
        advance(1);
        SkyBattle.request(a,offered);
        advance(1);
        suite.check(ship.publishedNextStop()!=previous && battle.frame(id).permits()==6,"redirect once");
        advance(20);
        command(a,Action.NONE);
        a.setPos(SkyCourt.Lever.WIND.at(map));
        advance(2);
        use(a,Action.UPWIND);
        long until=battle.clockTick()+240;
        suite.check(battle.frame(id).permits()==4 && battle.frame(b.getUUID()).windUntil()==until,"shared vent");
        b.setPos(SkyCourt.Lever.WIND.at(map));
        b.setOnGround(true);
        advance(2);
        use(b,Action.RISE);
        suite.check(b.getDeltaMovement().y>1 && !b.onGround(),"opponent can launch");
        b.setDeltaMovement(Vec3.ZERO);
        b.setPos(0,180,0);
        a.setPos(SkyCourt.Lever.RELIC.at(map));
        advance(20);
        use(a,Action.RELIC);
        suite.check(battle.frame(id).permits()==0 && map.stations().stream().anyMatch(v->v.distanceToSqr(a.position())<5),
                "return corridor to island");
        a.setPos(map.gate());
        advance(20);
        use(a,Action.ENTER);
        for (var seal:SkyCourt.Seal.values()) {
            a.setPos(map.court().add(seal.x,0,seal.z));
            advance(2);
        }
        suite.check(battle.frame(id).permits()==0 && battle.frame(id).seals()==15,"no refill on revisiting");
        use(a,Action.EXIT);
        advance((int)(until-battle.clockTick()));
        suite.check(battle.frame(id).windUntil()==0,"public wind expires on time");
        for (var well:SkyAccess.TEMPLE.wells(cherry)) {
            a.setPos(well.foot());
            a.setOnGround(true);
            advance(18);
            use(a,Action.WELL);
            suite.check(a.position().distanceToSqr(well.landing())<5,"well safe landing "+well);
        }
        ship.setMidStopEnabled(true);
        try {
            advance(18);
            for (int i=0;i<1100 && (ship.state()!=SkyShuttle.State.DOCKED
                    || ship.currentStop()!=SkyShuttle.Stop.MID);i++) advance(1);
            a.setPos(ship.world(Vec3.ZERO));
            a.setOnGround(true);
            advance(1);
            use(a,Action.DOCK_LIFT);
            suite.check(a.position().distanceToSqr(map.center())<=20,"midpoint to temple");
        } finally {
            ship.setMidStopEnabled(false);
        }
        advance(18);
        Myriad.LOGGER.info("[sky-archive] cherry={} route, blocked retry, opposing wind, expiry, relic, revisit, wells and midpoint passed",cherry);
    }

    private void verify(ServerPlayer a,ServerPlayer b) {
        Vec3 center=map.center();
        var anchors=map.anchors();
        var station=map.stations().getFirst();
        a.setPos(station);
        a.setOnGround(true);
        a.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        advance(2);
        suite.check(a.onGround() && a.getDeltaMovement().lengthSqr()==0,"no forced jump");
        use(a,Action.RISE);
        suite.check(!a.onGround() && a.getDeltaMovement().y>1,"wind takeoff");
        a.setPos(station.add(0,5,0));
        a.setYRot(-90);
        use(a,Action.GLIDE);
        suite.check(Math.abs(a.getDeltaMovement().x-.4)<.001,"glide east");
        a.setYRot(0);
        advance(1);
        suite.check(Math.abs(a.getDeltaMovement().z-.4)<.001,"turn south");
        use(a,Action.FOLD);
        a.setPos(station);
        a.setOnGround(true);
        advance(2);
        command(a,Action.NONE);
        advance(100);
        use(a,Action.RISE);
        use(a,Action.GLIDE);
        var impact=new net.minecraft.world.phys.Vec3(-.31,.13,.11);
        com.myriad.combat.effect.KnockbackBuffer.clear(a.getUUID());
        suite.check(com.myriad.combat.effect.KnockbackBuffer.apply(b,a,impact),"opposing shove");
        advance(2);
        suite.check(a.getDeltaMovement().equals(impact) && battle.fallSource(a)==b,
                "glide overrode accepted motion");
        a.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        a.setOnGround(true);
        ritual(a,b);
        archives(a,b);
        a.setPos(anchors.getFirst());
        advance(1);
        var pilot=new com.myriad.game.realm.SkyPilot();
        var west=battle.frame(a.getUUID());
        suite.check(pilot.choose(a.position().add(0,-22,0),west,time)==null,"no cross-layer lock");
        suite.check(pilot.choose(a.position(),west,time).press()==Action.WEST,"near west ring");
        var first=command(a,Action.WEST);
        SkyBattle.request(a,new SkyAction(UUID.randomUUID(),first.tick(),Action.WEST));
        advance(1);
        SkyBattle.request(a,first);
        a.setPos(center);
        advance(14);
        a.setPos(anchors.getFirst());
        advance(1);
        SkyBattle.request(a,first);
        advance(1);
        suite.check(battle.snapshot().rings().getFirst()==1,"old match, moved or delayed input");
        var westBody=body(anchors.getFirst());
        b.setPos(anchors.getFirst().add(0,-22,0));
        DamageCalc.dealSkillDamage(b,westBody,100,DamageCalc.Kind.MAGIC,0);
        advance(1);
        suite.check(battle.snapshot().rings().getFirst()==1,"below-floor spell bypassed temple");
        a.setPos(anchors.getFirst().add(0,0,-2));
        a.setYRot(0);
        a.setXRot(22);
        suite.check(westBody.accepts(a) && a.hasLineOfSight(westBody)
                && com.myriad.combat.SkillTargets.hostile(a,westBody),
                "west ring target available=" + westBody.accepts(a) + " sight=" + a.hasLineOfSight(westBody)
                        + " hostile=" + com.myriad.combat.SkillTargets.hostile(a,westBody));
        DamageGrowthChecks.swing(a,westBody);
        advance(1);
        suite.check(battle.snapshot().rings().getFirst()==0 && westBody.isRemoved(),"native Player.attack, rings="+battle.snapshot().rings()+" body="+westBody.isRemoved()+" frame="+battle.frame(a.getUUID()));
        advance(16);
        arc(a,anchors.get(1));
        suite.check(battle.snapshot().rings().get(1)==0,"Thunder Arc launch and impact");
        a.setPos(anchors.get(2));
        advance(16);
        use(a,Action.NORTH);
        suite.check(battle.snapshot().phase()==Phase.WARDEN,"third anchor");
        for (var attack:Attack.values()) {
            var f=new com.myriad.network.payload.SkyBattlePayload(first.session(),time,Phase.WARDEN,
                    0,0,0,8,Action.NONE,0,attack.ordinal(),60,-1,0,0,
                    battle.snapshot().cherry(),0,15,true,false,false,false);
            var choice=pilot.choose(center,f,time);
            var strike=new Strike(attack,time+60,true,center);
            suite.check(!strike.covers(choice.goal()),"unsafe dodge "+attack);
            // Both maps must agree at the actual rendered boundaries, including the hollow centre.
            boolean exact=switch (attack) {
                case SWEEP -> strike.covers(center.add(0,0,5)) && !strike.covers(center.add(0,0,5.01))
                        && !strike.covers(center.add(0,0,-1)) && !strike.covers(center.add(0,0,0));
                case PRESSURE -> strike.covers(center.add(4.5,0,0)) && !strike.covers(center.add(4.51,0,0));
                case BEAM -> strike.covers(center.add(-1.24,0,8.99)) && !strike.covers(center.add(1.25,0,0))
                        && !strike.covers(center.add(0,0,-9));
                case SHOCK -> !strike.covers(center.add(3.99,0,0)) && strike.covers(center.add(4,0,0))
                        && strike.covers(center.add(0,0,-6)) && !strike.covers(center.add(0,0,-6.01));
            };
            suite.check(exact && !strike.covers(center.add(0,-3,4.25)),"warning boundary "+attack);
        }
        a.setPos(center.add(0,0,2));
        b.setPos(center.add(0,-22,2));
        float original=a.getHealth(), ground=b.getHealth();
        advance(59);
        suite.check(a.getHealth()==original,"early impact");
        advance(1);
        float after=a.getHealth();
        suite.check(after<original && b.getHealth()==ground,"strike at temple "+original+" -> "+after);
        battle.tick(suite.server.overworld(),time);
        suite.check(a.getHealth()==after,"duplicate tick");
        a.setPos(center);
        for (int i=0;i<8;i++) {
            advance(16);
            use(a,Action.WARDEN);
            suite.check(battle.snapshot().health()==7-i,"shell cooldown");
        }
        b.setPos(center);
        b.setOnGround(true);
        advance(16);
        use(a,Action.CLAIM);
        advance(49);
        suite.check(battle.snapshot().progress()==50,"channel");
        use(b,Action.CLAIM);
        advance(20);
        suite.check(battle.snapshot().progress()==0 && battle.snapshot().phase()==Phase.CORE,"late contest");
        use(b,Action.CANCEL);
        advance(15);
        NpcCombat.environmentHit(a,a.getMaxHealth()*.20f,DamageCalc.Kind.MAGIC);
        advance(1);
        suite.check(battle.snapshot().progress()==0,"actual hit interrupts");
        advance(12);
        use(a,Action.CLAIM);
        advance(59);
        suite.check(a.getUUID().equals(battle.snapshot().owner()),"unique award");
        suite.check(battle.frame(a.getUUID())!=null && battle.frame(a.getUUID()).carrierId()==a.getId()
                && battle.frame(b.getUUID())!=null && battle.frame(b.getUUID()).carrierId()==a.getId(),
                "carrier entity id visible at close range during HELD");
        a.setInvisible(true);
        try {
            advance(1);
            suite.check(!com.myriad.game.lane.VisionSystem.canSee(b,a)
                    && battle.frame(b.getUUID()).carrierId()==-1 && battle.frame(a.getUUID()).carrierId()==a.getId(),
                    "revoke hidden carrier immediately for opponent only");
        } finally {
            a.setInvisible(false);
        }
        advance(1);
        suite.check(battle.frame(b.getUUID()).carrierId()==a.getId(), "reveal carrier on regaining sight");
        use(a,Action.RESTART);
        suite.check(battle.snapshot().restored()
                && battle.frame(a.getUUID()).restoredAt()==battle.clockTick()
                && battle.frame(b.getUUID()).restoredAt()==battle.clockTick(),"shared revival clock");
        advance(16);
        var data=com.myriad.player.PlayerDataProvider.get(a);
        a.setPos(map.site(Site.MID));
        data.setBuff("g1_stun",20);
        try {
            advance(2);
            command(a,Action.NONE);
            suite.check(a.getUUID().equals(battle.snapshot().owner()),"stun stole core");
        } finally {
            data.setBuff("g1_stun",0);
        }
        b.setPos(map.site(Site.MID));
        advance(1);
        use(a,Action.MID);
        float friendly=a.getHealth();
        advance(119);
        suite.check(b.getHealth()==ground,"early beam");
        advance(1);
        suite.check(b.getHealth()<ground && a.getHealth()==friendly,"beam target");
        var floor=BlockPos.containing(map.deck(Site.MID)).below();
        suite.check(!a.level().isEmptyBlock(floor),"fortress floor missing");
        var groundCore=body(map.site(Site.MID));
        DamageCalc.dealSkillDamage(a,groundCore,100,DamageCalc.Kind.TRUE,0);
        advance(1);
        suite.check(battle.snapshot().power()==4,"friendly strike");
        b.setPos(map.site(Site.MID).add(0,0,2));
        DamageCalc.dealBasicDamage(b,groundCore,100,DamageCalc.Kind.PHYSICAL);
        DamageCalc.dealSkillDamage(b,groundCore,100,DamageCalc.Kind.TRUE,0);
        advance(1);
        suite.check(battle.snapshot().power()==3,"one hostile strike per window");
        a.setPos(map.site(Site.MID).add(2.5,0,0));
        b.setPos(map.site(Site.MID).add(-2.5,0,0));
        advance(158);
        use(a,Action.ASCEND);
        use(b,Action.ASCEND);
        suite.check(a.getY()==map.deck(Site.MID).y && b.getY()==a.getY(),"both teams boarded");
        a.setPos(map.deck(Site.MID).add(2.5,0,0));
        advance(16);
        use(a,Action.DESCEND);
        suite.check(a.getY()==map.site(Site.MID).y,"manual descent");
        b.setPos(map.deck(Site.MID).add(0,0,-1.5));
        for (int i=0;i<3;i++) {
            advance(16);
            use(b,Action.COUNTER);
        }
        suite.check(battle.snapshot().phase()==Phase.SPENT && b.getY()==map.site(Site.MID).y,"counter and rescue");
        suite.check(a.level().isEmptyBlock(floor),"deployed footprint not restored");
        verifyTowerDefense(a,b);
        verifySkyWingedMinions(a,b);
        if (!battle.snapshot().cherry()) verifyCrabHandoff(a);
    }

    /** Q77: Deep-stage tower anti-air lock + glide interruption + nearby jammer preserving live tower. */
    private void verifyTowerDefense(ServerPlayer a,ServerPlayer b) {
        var level=suite.server.overworld();
        var teamA=GameManager.get().factionOf(a);
        var enemyTower=com.myriad.game.lane.LaneSystem.activeTowers(level).stream()
                .filter(t->t.faction()!=teamA && t.tier()==1).findFirst().orElse(null);
        if (enemyTower==null) return;
        var towerPos=enemyTower.position();
        // Position attacker airborne 9 blocks from hostile T1, 6 blocks above tower base (clear LOS).
        var hover=towerPos.add(towerPos.x>0 ? -9 : 9, 6, 0);
        a.setPos(hover);
        a.setOnGround(false);
        a.setDeltaMovement(Vec3.ZERO);
        float beforeHp=a.getHealth();
        advance(1);
        suite.check(battle.towerDefense().lockTicks(a.getUUID())==1
                && battle.frame(a.getUUID()).antiAir()==1,"anti-air lock started and synced");
        advance(com.myriad.game.realm.SkyTowerDefense.LOCK_TICKS-1);
        suite.check(a.getHealth()<beforeHp && battle.towerDefense().lockTicks(a.getUUID())==0,
                "anti-air strike dealt damage and reset lock");
        a.setHealth(beforeHp);
        // Move past the post-hit buffer, stand near the hostile tower and jam only its anti-air ring.
        advance(com.myriad.game.realm.SkyTowerDefense.POST_HIT_COOLDOWN+1);
        var jamSpot=towerPos.add(towerPos.x>0 ? -4 : 4, 0, 0);
        a.setPos(jamSpot);
        a.setOnGround(true);
        a.setDeltaMovement(Vec3.ZERO);
        advance(16);
        use(a,Action.JAM);
        suite.check(battle.towerDefense().isJammed(enemyTower.entity().getUUID(),battle.clockTick())
                && enemyTower.entity().isAlive(),"tower anti-air jammed while regular tower remains alive");
        a.setPos(hover);
        a.setOnGround(false);
        advance(10);
        suite.check(battle.towerDefense().lockTicks(a.getUUID())==0,"jammed tower must not acquire anti-air lock");
        a.setPos(0,180,0);
        a.setOnGround(true);
        advance(1);
    }

    /** Q76: Wave-3 ranged minion transforms to Skywing without wave inflation, drops altitude near enemies,
     * and deep-stage escort route rejoins strictly ahead of the enemy outer tower. */
    private void verifySkyWingedMinions(ServerPlayer a,ServerPlayer b) {
        var level=suite.server.overworld();
        boolean cherry=battle.snapshot().cherry();
        int regularCount=com.myriad.game.lane.LaneSystem.spawnSkyTestWave(level,2);
        var regularWinged=level.getEntitiesOfClass(com.myriad.game.lane.LaneMinionEntity.class,
                new AABB(-160,60,-100,160,130,100),com.myriad.game.lane.LaneMinionEntity::skyWinged);
        suite.check(regularWinged.isEmpty(),"wave 2 must not spawn skywing minions");
        int skyCount=com.myriad.game.lane.LaneSystem.spawnSkyTestWave(level,3);
        suite.check(skyCount==regularCount,"wave 3 inflated minion count "+skyCount+" vs "+regularCount);
        var winged=level.getEntitiesOfClass(com.myriad.game.lane.LaneMinionEntity.class,
                new AABB(-160,60,-100,160,130,100),com.myriad.game.lane.LaneMinionEntity::skyWinged);
        suite.check(winged.size()==2,"expected 1 skywing per faction, got "+winged.size());
        // Verify escort rejoin points sit strictly before the opposing T1 tower on both maps.
        for (var f : com.myriad.game.Faction.values()) {
            var route=com.myriad.game.lane.LaneSystem.skyEscortRoute(f,cherry);
            suite.check(route!=null && !route.isEmpty(),"missing escort route "+f);
            var end=route.getLast();
            if (cherry) suite.check(Math.abs(end.x)<40,"Cherry escort overshot outer tower "+end);
            else suite.check(Math.abs(end.x)<45,"CF-1 escort overshot outer tower "+end);
        }
        // Bring an opposing hero close to a Skywing minion and verify it drops to melee-reachable grounded state.
        var sample=winged.getFirst();
        var foe=GameManager.get().factionOf(a).ordinal()==(sample.style()>=3?1:0) ? b : a;
        foe.setPos(sample.position().add(2.5,0,0));
        foe.setOnGround(true);
        com.myriad.game.lane.LaneSystem.tick(level);
        suite.check(!sample.airborne(),"skywing minion stayed airborne near enemy");
        foe.setPos(0,180,0);
        // Clean up the test-spawned lane minions.
        for (var m : level.getEntitiesOfClass(com.myriad.game.lane.LaneMinionEntity.class,
                new AABB(-160,60,-100,160,130,100))) m.discard();
        com.myriad.game.lane.LaneSystem.tick(level);
    }

    /** Q84: After Warden awakening on CF-1, unengaged adult Rift Crabs retire and do not respawn. */
    private void verifyCrabHandoff(ServerPlayer a) {
        var level=suite.server.overworld();
        var gm=GameManager.get();
        long original=level.getGameTime();
        try {
            long fullClock=gm.getMatchStartTime()+AWAKEN+40;
            suite.clock(fullClock);
            com.myriad.game.arena.MonsterManager.spawn(level,new BlockPos(0,79,-58),
                    com.myriad.game.arena.MonsterType.CHERRY_RIFT_CRAB);
            var before=level.getEntitiesOfClass(com.myriad.game.arena.CherryRiftMonsterEntity.class,
                    new AABB(-10,70,-70,10,95,-45),
                    m->m.variant()==com.myriad.game.arena.MonsterType.CHERRY_RIFT_CRAB);
            suite.check(!before.isEmpty(),"test crab failed to spawn");
            com.myriad.game.arena.MonsterManager.tick(level);
            var after=level.getEntitiesOfClass(com.myriad.game.arena.CherryRiftMonsterEntity.class,
                    new AABB(-10,70,-70,10,95,-45),
                    m->m.variant()==com.myriad.game.arena.MonsterType.CHERRY_RIFT_CRAB);
            suite.check(after.isEmpty(),"unengaged adult crab did not retire after Warden awakening");
        } finally {
            com.myriad.game.arena.MonsterManager.resetArenaRuntime(suite.server);
            suite.clock(original);
        }
    }
}
