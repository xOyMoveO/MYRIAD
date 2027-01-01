package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.balance.DamageGrowthChecks;
import com.myriad.game.realm.SkyCombat;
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
            advance(16);
            visitor.fallDistance=24;
            use(visitor,Action.EXIT);
            suite.check(visitor.position().distanceToSqr(map.gate())<5 && visitor.fallDistance==0
                    && battle.fallSource(visitor)==null,"court exit");
        }
        b.setPos(0,180,0);
        advance(16);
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
        use(a,Action.RESTART);
        suite.check(battle.snapshot().restored(),"restarted city");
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
    }
}
