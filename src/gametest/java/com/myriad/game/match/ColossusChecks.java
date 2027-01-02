package com.myriad.game.match;

import com.myriad.game.realm.Worldbearer.Detail;
import com.myriad.game.realm.worlds.Colossus;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.List;
import java.util.Set;
import net.minecraft.world.phys.Vec3;

final class ColossusChecks {
    private final Colossus world=new Colossus();
    private final Site site;
    private final Member a,b;

    private ColossusChecks(Site site,List<Member> members) {
        this.site=site;
        a=members.stream().filter(Member::guardian).findFirst().orElseThrow();
        b=members.stream().filter(m->!m.guardian()).findFirst().orElseThrow();
    }

    private record Saved(Member m,Vec3 at,Vec3 delta,boolean shift,boolean ground,boolean sync,double fall) {
        Saved(Member m) {
            this(m,m.feet(),m.player().getDeltaMovement(),m.player().isShiftKeyDown(),
                    m.player().onGround(),m.player().syncVelocity,m.player().fallDistance);
        }

        void reset() {
            m.player().setPos(at);
            m.player().setDeltaMovement(delta);
            m.player().setShiftKeyDown(shift);
            m.player().setOnGround(ground);
            m.player().syncVelocity=sync;
            m.player().fallDistance=fall;
        }
    }

    static void run(Site site,List<Member> members) {
        var test=new ColossusChecks(site,members);
        var saved=members.stream().map(Saved::new).toList();
        try {
            test.verify();
        } finally {
            test.world.close(site);
            saved.forEach(Saved::reset);
        }
        check(test.world.hint(test.a)==null && test.world.impact()==null,"cleanup");
    }

    private Vec3 p(int x,int y,int z) { return site.center().add(x,y,site.cherry() ? -z : z); }
    private void tick(int time,boolean press) {
        world.tick(new Frame(site,time,List.of(a,b),press ? Set.of(a.id()) : Set.of()));
    }
    private void act(int time,String expected) {
        tick(time,false);
        var h=world.hint(a);
        check(h.key().equals("colossus."+expected) && h.actionable(),time+" expected "+expected+" saw "+h);
        tick(time+1,true);
    }
    private void verify() {
        a.player().setShiftKeyDown(false);
        a.player().setPos(p(0,0,0));
        b.player().setPos(p(9,0,0));
        tick(0,false);
        check(world.impact()!=null && world.beast(a.player()).detail()==Detail.LOCAL
                && world.beast(b.player()).detail()==Detail.SEGMENT,"contact LOD");
        int lodTick=0;
        for (double x:new double[]{10.25,9.8,9.5,7.0,6.75,6.95,7.25,9.8,10.25}) {
            b.player().setPos(site.center().add(x,0,0));
            int index=++lodTick;
            tick(index,false);
            var expected=switch(index) {
                case 1,2,9 -> Detail.DISTANT;
                case 5,6 -> Detail.LOCAL;
                default -> Detail.SEGMENT;
            };
            check(world.beast(b.player()).detail()==expected && world.beast(a.player()).detail()==Detail.LOCAL,
                    "independent LOD "+index+" "+world.beast(b.player()));
        }
        a.player().setPos(world.impact());
        a.player().setShiftKeyDown(true);
        act(170,"anchor");
        a.player().setShiftKeyDown(false);
        float health=a.player().getHealth();
        var victim=b.player();
        float hp=victim.getHealth();
        int cooldown=victim.damageCooldownTime,hurt=victim.hurtTime;
        victim.setPos(world.impact().add(1.4,0,0));
        victim.setHealth(victim.getMaxHealth());
        victim.damageCooldownTime=0;
        try {
            tick(240,false);
            float struck=victim.getHealth();
            check(struck>0 && struck<victim.getMaxHealth(),"unanchored foot contact "+struck);
            victim.damageCooldownTime=0;
            tick(240,false);
            check(victim.getHealth()==struck,"duplicate foot contact");
        } finally {
            victim.setHealth(hp);
            victim.damageCooldownTime=cooldown;
            victim.hurtTime=hurt;
            victim.setDeltaMovement(Vec3.ZERO);
            victim.setPos(p(9,0,0));
        }
        check(world.charges(a.id())==1 && world.footprints()==1 && health==a.player().getHealth(),"one safe impact");
        a.player().setPos(p(-8,0,5));
        act(3000,"chain");
        Vec3 scale=a.feet();
        tick(3016,false);
        check(world.charges(a.id())==2 && a.feet().distanceToSqr(scale)>.01,"moving scale and recharge");
        act(3020,"ascend");
        check(a.feet().distanceToSqr(p(-5,6,4))<.001
                && !site.level().noBlockCollision(null,a.player().getBoundingBox().move(0,-.02,0),true),"city support");
        a.player().setPos(p(0,6,-5));
        act(5400,"read");
        a.player().setPos(p(5,6,0));
        act(5420,"falls");
        check(a.feet().equals(p(5,0,0)),"return to ground");
        a.player().setPos(p(0,0,-5));
        tick(9900,false);
        act(10200,"fore");
        a.player().setPos(p(-4,6,-3));
        act(10300,"forest");
        a.player().setPos(p(4,6,-3));
        act(10400,"shrine");
        check(world.cores()==3 && world.owner()==0,"three independent nodes");
        a.player().setPos(p(0,6,0));
        for (int i=0;i<3;i++) act(10462+18*i,"shell");
        act(10520,"altar");
        b.player().setPos(p(1,6,0));
        tick(10535,false);
        check(world.owner()==0 && world.hint(a).key().equals("colossus.contest"),"contested altar");
        b.player().setPos(p(9,0,0));
        act(10540,"altar");
        tick(10581,false);
        check(world.owner()==1,"single command");
        a.player().setPos(p(0,6,-7));
        act(10600,"fire");
        check(world.rekindled(),"campfire");
        a.player().setPos(p(2,6,2));
        act(10620,"breath");
        check(!world.hint(a).key().equals("colossus.breath"),"spent command");
    }

    private static void check(boolean pass,String message) {
        if (!pass) throw new AssertionError("Colossus: "+message);
    }
}
