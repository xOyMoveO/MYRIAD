package com.myriad.game.match;

import com.myriad.Myriad;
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

    private SkyBattleChecks(ArenaFixtureChecks.Suite suite) {
        this.suite=suite;
        time=GameManager.get().getMatchElapsedTicks(suite.server.overworld().getGameTime());
        battle=GameManager.get().startSkyTrial();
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
        var a=suite.players.getFirst();
        var b=suite.players.getLast();
        float hpA=a.getHealth(),hpB=b.getHealth();
        try {
            test.verify(a,b);
        } finally {
            GameManager.get().stopSkyTrial();
            for (var p:java.util.List.of(a,b)) {
                p.setPos(0,180,0);
                p.setHealth(p==a?hpA:hpB);
                p.hurtTime=0;
            }
        }
        suite.check(GameManager.skyBattle()==null && test.battle.snapshot().phase()==Phase.FINISHED,"stop");
        Myriad.LOGGER.info("[realmfall-battle] two seats, rise, glide, turn, fold, interruption, replay, range, strike, late contest, hurt, claim, beam, counter, stop");
    }

    private void verify(ServerPlayer a,ServerPlayer b) {
        var station=com.myriad.game.realm.SkyWind.STATIONS.getFirst();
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
        a.setDeltaMovement(impact);
        com.myriad.game.arena.CloudforgeEvents.interrupt(a);
        advance(2);
        suite.check(a.getDeltaMovement().equals(impact),"glide overrode combat");
        a.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        a.setOnGround(true);
        a.setPos(ANCHORS.getFirst());
        advance(1);
        var pilot=new com.myriad.game.realm.SkyPilot();
        var west=battle.frame(a.getUUID());
        suite.check(pilot.choose(a.position().add(0,-22,0),west,time)==null,"no cross-layer lock");
        suite.check(pilot.choose(a.position(),west,time).press()==Action.WEST,"near west ring");
        var first=command(a,Action.WEST);
        SkyBattle.request(a,new SkyAction(UUID.randomUUID(),first.tick(),Action.WEST));
        advance(1);
        SkyBattle.request(a,first);
        a.setPos(CENTER);
        advance(14);
        a.setPos(ANCHORS.getFirst());
        advance(1);
        SkyBattle.request(a,first);
        advance(1);
        suite.check(battle.snapshot().rings().getFirst()==1,"old match, moved or delayed input");
        for (int i=0;i<3;i++) {
            a.setPos(ANCHORS.get(i));
            advance(16);
            use(a,new Action[]{Action.WEST,Action.EAST,Action.NORTH}[i]);
            suite.check(battle.snapshot().rings().get(i)==0,"anchor "+i);
        }
        for (var attack:Attack.values()) {
            var f=new com.myriad.network.payload.SkyBattlePayload(first.session(),time,Phase.WARDEN,
                    0,0,0,8,Action.NONE,0,attack.ordinal(),60,-1,0,0);
            var choice=pilot.choose(CENTER,f,time);
            suite.check(!new Strike(attack,time+60,true).covers(choice.goal()),"unsafe dodge "+attack);
        }
        a.setPos(CENTER.add(0,0,2));
        b.setPos(CENTER.add(0,-22,2));
        float original=a.getHealth(), ground=b.getHealth();
        advance(59);
        suite.check(a.getHealth()==original,"early impact");
        advance(1);
        float after=a.getHealth();
        suite.check(after<original && b.getHealth()==ground,"strike at temple "+original+" -> "+after);
        battle.tick(suite.server.overworld(),time);
        suite.check(a.getHealth()==after,"duplicate tick");
        a.setPos(CENTER);
        for (int i=0;i<8;i++) {
            advance(16);
            use(a,Action.WARDEN);
            suite.check(battle.snapshot().health()==7-i,"shell cooldown");
        }
        b.setPos(CENTER);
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
        var data=com.myriad.player.PlayerDataProvider.get(a);
        a.setPos(Site.MID.center);
        data.setBuff("g1_stun",20);
        try {
            advance(2);
            command(a,Action.NONE);
            suite.check(a.getUUID().equals(battle.snapshot().owner()),"stun stole core");
        } finally {
            data.setBuff("g1_stun",0);
        }
        b.setPos(Site.MID.center);
        advance(1);
        use(a,Action.MID);
        float friendly=a.getHealth();
        advance(119);
        suite.check(b.getHealth()==ground,"early beam");
        advance(1);
        suite.check(b.getHealth()<ground && a.getHealth()==friendly,"beam target");
        for (int i=0;i<4;i++) {
            advance(16);
            use(b,Action.COUNTER);
        }
        suite.check(battle.snapshot().phase()==Phase.SPENT,"counter");
    }
}
