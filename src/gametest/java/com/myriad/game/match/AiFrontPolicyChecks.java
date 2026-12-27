package com.myriad.game.match;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.cendu.MeasureTide;
import com.myriad.character.skills.cendu.YieldShore;
import com.myriad.character.skills.rivet.ImpactHammer;
import com.myriad.character.skills.rivet.RivetInputBuffer;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;

/** Exercise actual input edges through the controller, including actions spanning several ticks. */
final class AiFrontPolicyChecks {
    static void run(AiPolicyFixture f) {
        spear(f);
        barricade(f);
        sword(f);
    }

    private static void act(AiPolicyFixture f, Stance stance) {
        var order = f.think(stance);
        if (order.aimPoint() != null) f.face(order.aimPoint());
        f.act();
    }

    private static void spear(AiPolicyFixture f) {
        var p = f.setup("cendu", false, 7.8);
        f.prime();
        float hp = f.target().getHealth();
        act(f, Stance.POKE);
        f.check(MeasureTide.ID.equals(AbilityRuntime.preparingSkill(p)), "Cendu raises the spear outside basic reach");
        int ticks = 0;
        while (!AbilityRuntime.preparingSkill(p).isEmpty() && ticks < MeasureTide.HOLD_TICKS) {
            f.advance(1);
            ticks++;
            if (!AbilityRuntime.preparingSkill(p).isEmpty()) act(f, Stance.POKE);
        }
        f.check(ticks > MeasureTide.WINDUP_TICKS && ticks < MeasureTide.HOLD_TICKS && f.target().getHealth() < hp,
                "Cendu releases the charged E at effective reach before the automatic timeout");

        p = f.setup("cendu", false, 7.8);
        f.prime();
        act(f, Stance.POKE);
        f.advance(1);
        f.check(MeasureTide.ID.equals(AbilityRuntime.preparingSkill(p)), "Cendu has a pending gesture to cancel");
        act(f, Stance.RETREAT);
        f.check(AbilityRuntime.preparingSkill(p).isEmpty() && PlayerDataProvider.get(p).getCooldown(MeasureTide.ID) == 0,
                "Cendu cancels an unsafe charge before commitment");

        p = f.setup("cendu", true, 6);
        f.prime();
        var guard = f.think(Stance.PEEL_ALLY);
        f.check(MoveInput.NONE.equals(guard.moveOverride()), "Cendu plants both feet to intercept a dive");
        if (guard.aimPoint() != null) f.face(guard.aimPoint());
        f.act();
        f.advance(6);
        f.check(PlayerDataProvider.get(p).getBuff("g1_cendu_guard") > 0, "Cendu maintains the actual guard strip");

        p = f.setup("cendu", false, 8);
        f.prime();
        var start = p.position();
        act(f, Stance.RETREAT);
        f.check(PlayerDataProvider.get(p).getCooldown(YieldShore.ID) > 0,
                "Cendu steps away from a nearby pursuer");
        for (int tick = 0; tick < YieldShore.DASH_TICKS; tick++) {
            f.drive(1);
            if (AbilityRuntime.moving(p)) act(f, Stance.RETREAT);
        }
        f.drive(1);
        f.check(start.distanceTo(p.position()) >= YieldShore.RETREAT_RANGE - .35,
                "Cendu completes the step without an accidental second W brake, moved " + start.distanceTo(p.position()));
    }

    private static void barricade(AiPolicyFixture f) {
        var p = f.setup("rivet", true, 2.6);
        f.prime();
        act(f, Stance.ENGAGE);
        f.check(TacticalAnchor.anchor(p) == null && PlayerDataProvider.get(p).getCooldown("rivet_tactical_anchor") == 0,
                "Rivet waits for a downward reticle before committing W");
        f.advance(1);
        act(f, Stance.ENGAGE);
        var anchor = TacticalAnchor.anchor(p);
        f.check(anchor != null && anchor.barricade() && anchor.point().x > f.target().getX(),
                "Rivet deploys a real hammer backstop behind a reachable target");
        f.advance(7);
        act(f, Stance.ENGAGE);
        f.check(ImpactHammer.isCharging(p), "Rivet begins a held Q instead of a tap");
        int token = AbilityRuntime.castToken(p);
        float hp = f.target().getHealth();
        f.advance(ImpactHammer.WINDUP_TICKS);
        act(f, Stance.ENGAGE);
        var follow = RivetInputBuffer.peek(p);
        f.check(follow != null && follow.kind() == RivetInputBuffer.Kind.BASIC_FOLLOWUP,
                "Rivet buffers a follow-up before swinging");
        f.advance(1);
        act(f, Stance.ENGAGE);
        f.check(!ImpactHammer.isCharging(p) && AbilityRuntime.castToken(p) > token && f.target().getHealth() < hp,
                "Rivet releases the charged hammer through the gateway before timeout");

        p = f.setup("rivet", false, 5.5);
        f.ally().setPos(p.getX(), p.getY(), p.getZ() + 2);
        f.ally().setHealth(f.ally().getMaxHealth() * .3f);
        f.prime();
        act(f, Stance.PEEL_ALLY);
        f.check(ModShieldSystem.value(f.ally()) > 0 && !ImpactHammer.isCharging(p),
                "Rivet shields a wounded ally before setting up an attack");

        p = f.setup("rivet", true, 5.5);
        f.prime();
        act(f, Stance.RETREAT);
        f.advance(1);
        act(f, Stance.RETREAT);
        anchor = TacticalAnchor.anchor(p);
        f.check(anchor != null && anchor.point().x > p.getX() && anchor.point().x < f.target().getX(),
                "Rivet screens the retreat instead of walling behind the pursuer");
    }

    private static void sword(AiPolicyFixture f) {
        var p = f.setup("shuo", false, 3.0);
        var data = PlayerDataProvider.get(p);
        f.prime();
        act(f, Stance.ENGAGE);
        f.advance(1);
        act(f, Stance.ENGAGE);
        f.advance(5);
        f.check(data.getBuff("shuo_canyue_recast") > 0 && ShuoCombat.drawn(p),
                "Shuo opens Crescent from the sheath");
        double start = p.getX();
        f.target().setPos(start + 6.5, p.getY(), p.getZ());
        f.prime();
        act(f, Stance.ENGAGE);
        f.check(data.getBuff("shuo_canyue_recast") == 0, "Shuo commits the second press before pursuit");
        f.advance(3);
        act(f, Stance.ENGAGE);
        f.drive(7);
        f.check(p.getX() > start + 1 && data.getBuff("shuo_canyue_recast") > 0,
                "Shuo holds a second cut to close a safe gap, distance moved " + (p.getX() - start));
        f.target().setPos(p.getX() + 2.8, p.getY(), p.getZ());
        f.prime();
        double close = p.getX();
        act(f, Stance.ENGAGE);
        f.advance(1);
        act(f, Stance.ENGAGE);
        f.advance(4);
        f.check(Math.abs(p.getX() - close) < .2 && data.getBuff("g1_shuo_moon_3") > 0,
                "Shuo taps the final cut in reach without overshooting");

        p = f.setup("shuo", true, 5.5);
        float hp = f.target().getHealth();
        f.prime();
        act(f, Stance.ENGAGE);
        f.advance(17);
        f.check(ShuoCombat.drawn(p) && f.target().getHealth() < hp,
                "Shuo's counter build uses the sheathed interruption line");
        f.target().setPos(403.5, 64, 92.5);
        f.prime();
        act(f, Stance.POKE);
        f.advance(ShuoCombat.SHEATHE_TICKS + 2);
        f.check(!ShuoCombat.drawn(p), "Shuo sheathes through main-hand use when contact breaks");
    }
}
