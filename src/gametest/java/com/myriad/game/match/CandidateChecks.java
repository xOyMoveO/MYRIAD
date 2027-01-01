package com.myriad.game.match;

import com.myriad.character.*;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.ai.*;
import com.myriad.game.ai.engine.*;
import com.myriad.game.ai.tactics.*;
import com.myriad.game.duel.DuelBuild;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;

/** One isolated, aim-assisted window. Position and stance are controlled; casts use the actual gateway. */
public final class CandidateChecks {
    private CandidateChecks() {}
    record Trial(Experiment.Plan actor, String opponent, String scene, int level, int gold,
                 double distance, int ticks, long seed) {}
    private static Trial trial;

    static AiDifficulty tier(String id) {
        return trial != null && trial.actor.hero().equals(id) ? trial.actor.difficulty() : AiDifficulty.NORMAL;
    }
    static long seed() { return trial == null ? 379L : trial.seed; }

    public static void run(GameTestHelper helper) {
        var t = Experiment.JSON.fromJson(Experiment.input(), Trial.class);
        if (!AiHeroPool.containsId(t.opponent) || t.actor.hero().equals(t.opponent)
                || !List.of("fixed","moving","pressure","ally").contains(t.scene)
                || !List.of(4,12,15,20).contains(t.level) || t.gold < 0 || t.gold > 50000
                || t.level == 15 && t.gold != DuelBuild.BUDGET || !(t.distance >= 1 && t.distance <= 16)
                || t.ticks < 1 || t.ticks > 240) throw new IllegalArgumentException("Invalid controlled scene");
        var lineup = new ArrayList<String>();
        for (var hero : AiHeroPool.POOL) if (!List.of(t.actor.hero(),t.opponent).contains(hero.getId())
                && lineup.size()<4) lineup.add(hero.getId());
        lineup.add(0,t.actor.hero());
        lineup.add(3,t.opponent);
        trial = t;
        try { AiPolicyFixture.run(helper, lineup, f -> test(f,t)); }
        finally { trial = null; }
    }

    private static void test(AiPolicyFixture f, Trial t) {
        var plan = t.actor;
        var foe = CharacterType.byId(t.opponent);
        var tactics = new AiDuelTactics(plan.difficulty(), null);
        boolean duel = t.level == DuelBuild.LEVEL;
        var bot = f.hero(plan.hero());
        var original = (AiHeroCombatRouter)((AiTacticalBrain) AiMatchRuntime.controller(bot.getUUID())).heroPlugin();
        var draft = duel ? plan.duel(foe,tactics) : null;
        var route = plan.automatic() ? new AiProgressionManager(plan.type(),
                duel ? tactics.alternate() : AiProgressionManager.buildFor(plan.type(),true).buildName()
                        .equals(original.buildName().replaceFirst("_[AB]{3}$", "")),
                duel ? AiBranches.fromMask(draft.branches()) : AiBranches.of(original.build())) : plan.route();
        f.setup(plan.hero(), route, t.distance);
        var target = f.hero(t.opponent);
        f.opponent(target, t.distance);
        var ally = f.ally();
        var data = PlayerDataProvider.get(bot);
        var out = new LinkedHashMap<String,Object>();
        if (duel) {
            f.check(draft.pointsLeft()==0 && DuelBuild.decode(draft.encode()) != null, "legal duel loadout");
            draft.apply(bot);
            out.put("draft",draft.encode());
            f.check(data.getGold()==draft.remaining(), "actual belt and purchase prices");
        } else {
            for (var key : FirstGroupGrowth.ATTRIBUTES) {
                data.setFirstGroupAttribute(key,0);
                data.setSpecialization(key,0);
            }
            data.setLevel(1);
            data.refundAllSkillPointsForTraining();
            data.setGold(t.gold);
            data.resetMatchGoldEarned(t.gold);
            for (int level=1;level<=t.level;level++) {
                data.setLevel(level);
                FirstGroupGrowth.initialize(bot,data);
                f.advanceClock(10 + (int)Math.floorMod(f.seat().seatIndex() - f.now(),10));
                route.tickProgression(bot,f.seat(),f.obs(),AiActionGateway.INSTANCE,f.now());
                f.check(data.getSkillPoints()==0, "unspent level "+level);
            }
            int before = data.getGold();
            f.check(!AiActionGateway.INSTANCE.buyAttributeWithQuote(bot,"defense",data.firstGroupAttribute("defense"),-1).accepted()
                    && data.getGold()==before, "stale quote must preserve purchases");
            f.check(!AiActionGateway.INSTANCE.learnOrUpgradeSkill(bot,"not_a_skill").accepted(), "reject invalid skill");
        }
        f.check(route.build().legalSkillIds().containsAll(data.getSkillLevels().keySet()), "wrong branch");
        out.put("actual",Experiment.actual(bot));
        out.put("branches",AiBranches.of(route.build()).mask());
        out.put("build",route.build().buildName());
        for (var body : List.of(target,ally)) {
            var d = PlayerDataProvider.get(body);
            d.setLevel(t.level);
            FirstGroupGrowth.initialize(body,d);
        }
        for (var body : List.of(bot,target,ally)) {
            body.setHealth(body.getMaxHealth());
            body.getRandom().setSeed(t.seed);
        }
        data.setMana((float)bot.getAttributeValue(ModAttributes.MAX_MANA));
        boolean support = t.scene.equals("ally");
        if (support) {
            ally.setPos(bot.position().add(1,0,1));
            ally.setHealth(ally.getMaxHealth()*.45f);
        }
        var receiver = support ? ally : bot;
        var origin = target.position();
        var start = AiMatchTelemetry.actions(bot.getUUID());
        float damage=0, absorbed=0, restored=0, loss=0;
        int visible=0, impacts=0, control=0, elapsed=0;
        f.prime(plan.difficulty());
        for (int i=0;i<t.ticks;i++) {
            if (!target.isAlive() || !receiver.isAlive() || !bot.isAlive()
                    || target.isSpectator() || receiver.isSpectator() || bot.isSpectator()) break;
            elapsed++;
            target.setPos(origin.add(0,0,t.scene.equals("moving") ? Math.sin(i*.11)*2.4 : 0));
            target.setDeltaMovement(Vec3.ZERO);
            if ((support || t.scene.equals("pressure")) && i%20 == 0) {
                float shield=ModShieldSystem.value(receiver), hp=receiver.getHealth();
                DamageCalc.dealSkillDamage(target,receiver,receiver.getMaxHealth()*.075f,DamageCalc.Kind.TRUE,0);
                absorbed+=Math.max(0,shield-ModShieldSystem.value(receiver));
                loss+=Math.max(0,hp-receiver.getHealth());
            }
            float hp=target.getHealth(), prior=receiver.getHealth();
            if (f.obs().visibleEnemies().stream().anyMatch(e->e.id().equals(target.getUUID()))) visible++;
            var move=f.think(plan.strategy().equals("poke") ? AiMicroEngine.Stance.POKE : AiMicroEngine.Stance.ENGAGE);
            if (move.aimPoint()!=null) f.face(move.aimPoint());
            f.act();
            f.drive(1);
            target.tickAuthoritative(f.now());
            if (support) ally.tickAuthoritative(f.now());
            if (ControlStatusSystem.controls(target).active()) control++;
            if (hp>target.getHealth()) impacts++;
            damage+=Math.max(0,hp-target.getHealth());
            restored+=Math.max(0,receiver.getHealth()-prior);
        }
        var end = AiMatchTelemetry.actions(bot.getUUID());
        out.put("ticks",elapsed);
        out.put("visibleTicks",visible);
        out.put("basicAccepted",end.basics()-start.basics());
        out.put("skillAccepted",end.skills()-start.skills());
        out.put("damageTicks",impacts);
        out.put("damage",damage);
        out.put("controlledTicks",control);
        out.put("pressureLoss",loss);
        out.put("absorbed",absorbed);
        out.put("hpRestored",restored);
        out.put("manaLeft",data.getMana());
        out.put("alive",bot.isAlive()&&!bot.isSpectator());
        out.put("receiverHealth",receiver.getHealth());
        out.put("ally",PlayerDataProvider.get(ally).getCharacterId());
        Experiment.result(out);
    }
}
