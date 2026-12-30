package com.myriad.game.match;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.character.skills.yike.PrismaticBeam;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.character.skills.yike.YikeStance;
import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.MagicBullet;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.tactics.AiSkillPlacement;
import com.myriad.player.PlayerDataProvider;

/** Controlled aim only. The policy still selects each input and the real skills resolve the outcome. */
final class AiCasterPolicyChecks {
    private AiCasterPolicyChecks() {}

    static void run(AiPolicyFixture f) {
        artillery(f);
        portals(f);
        chimes(f);
        timeFields(f);
        for (String id : new String[] {"yike", "xuanchen", "yunsheng"}) pressure(f, id);
    }

    private static void pressure(AiPolicyFixture f, String id) {
        double reach = id.equals("yike") ? YikeBasicAttack.RANGE : MagicBullet.MAX_RANGE;
        var actor = f.setup(id, false, reach + 2);
        var data = PlayerDataProvider.get(actor);
        data.getSkillLevels().keySet().forEach(skill -> data.setCooldown(skill, 180));
        f.prime();
        play(f, Stance.POKE, 1);
        f.check(BasicAttackSystem.cooldownRemaining(actor) == 0, id + " holds outside pressure range");

        var victim = f.target();
        victim.setPos(actor.position().add(reach + 1, 0, 0));
        f.prime();
        var command = f.think(Stance.POKE);
        f.face(command.aimPoint());
        victim.setInvisible(true);
        try {
            f.act();
            f.check(BasicAttackSystem.cooldownRemaining(actor) == 0, id + " respects loss of sight before release");
        } finally {
            victim.setInvisible(false);
        }
        f.advance(1);
        f.prime();
        play(f, Stance.POKE, 1);
        f.check(BasicAttackSystem.cooldownRemaining(actor) > 0, id + " fires a real basic just past reach");
        f.drive(40);
        play(f, Stance.POKE, 1);
        f.check(BasicAttackSystem.cooldownRemaining(actor) == 0, id + " holds the second pressure shot");
        victim.setPos(actor.position().add(reach - .1, 0, 0));
        f.prime();
        play(f, Stance.POKE, 1);
        f.check(BasicAttackSystem.cooldownRemaining(actor) > 0, id + " can fire in range before the pressure timer expires");
    }

    private static void play(AiPolicyFixture f, Stance stance, int ticks) {
        for (int i = 0; i < ticks; i++) {
            var command = f.think(stance);
            if (command.aimPoint() != null) f.face(command.aimPoint());
            f.act();
            f.advance(1);
        }
    }

    private static int cooldown(AiHeroPlayer actor, int index) {
        var data = PlayerDataProvider.get(actor);
        return data.getCooldown(FirstGroupSkills.node(data.getCharacterId(), index).getId());
    }

    private static void artillery(AiPolicyFixture f) {
        for (var tier : com.myriad.game.ai.AiDifficulty.values()) {
            for (boolean mobile : new boolean[]{false, true}) {
                var actor = f.setup("yike", mobile, 12);
                var form = mobile ? YikeStance.ShotForm.MOBILE : YikeStance.ShotForm.FIXED;
                f.prime(tier);
                play(f, Stance.POKE, 60);
                f.check(YikeStance.active(actor) && YikeStance.mobile(actor) == mobile
                        && YikeStance.shots(actor) <= form.shells - 2, tier + " fires twice from " + form);
                play(f, Stance.RETREAT, 3);
                f.check(!YikeStance.active(actor), tier + " leaves " + form + " to retreat");
            }
        }
        var gun = f.setup("yike", false, 12);
        PlayerDataProvider.get(gun).setCooldown("yike_rainbow_shell", 50);
        f.prime();
        play(f, Stance.POKE, 18);
        f.check(!YikeStance.active(gun), "wait for first Q before deployment");
        gun = f.setup("yike", false, 12);
        f.check(!f.obs().self().escapeReady(), "a ready prism does not give the artillery a dash");
        f.prime();
        play(f, Stance.POKE, 2);
        f.check(RefractionPrisms.count(gun) == 1, "Yike confirms a prism before deploying");
        var prism = RefractionPrisms.active(gun).getFirst();
        f.check(prism.pos().x > gun.getX() && prism.pos().x < f.target().getX(),
                "prism intersects the firing lane in front of the victim");
        play(f, Stance.POKE, 25);
        f.check(YikeStance.active(gun) && !YikeStance.mobile(gun)
                && YikeStance.shots(gun) < YikeStance.ShotForm.FIXED.shells, "fixed battery spent a shell");
        play(f, Stance.RETREAT, 2);
        f.check(!YikeStance.active(gun) && "manual".equals(YikeStance.exitReason(gun)),
                "Yike releases immobile stance to retreat");

        gun = f.setup("yike", true, 8);
        PlayerDataProvider.get(gun).setMana(0);
        f.prime();
        play(f, Stance.ENGAGE, 1);
        f.check(YikeBasicAttack.remaining(gun) > 0 && !YikeStance.active(gun),
                "empty mana uses the cannon basic, not an unusable artillery deployment");

        gun = f.setup("yike", true, 13);
        f.target().setHealth(f.target().getMaxHealth() * .3f);
        f.prime();
        play(f, Stance.POKE, PrismaticBeam.WINDUP_TICKS + 2);
        f.check(PrismaticBeam.active(gun), "an exposed low-life target opens a beam window");
        play(f, Stance.RETREAT, 1);
        f.check(!PrismaticBeam.active(gun), "the beam is released early to move");
    }

    private static void portals(AiPolicyFixture f) {
        var mage = f.setup("xuanchen", false, 10);
        f.check(f.obs().self().escapeReady(), "an unused portal can place an escape route");
        f.check(AiSkillPlacement.placementRange(mage, 103) == 16, "rank-three portal has sixteen blocks of reach");
        f.prime();
        play(f, Stance.POKE, 2);
        var ends = InkPortals.activeEndpoints(mage);
        f.check(ends.size() == 2 && ends.get(1).x > mage.getX() && ends.get(1).x < f.target().getX(),
                "Xuanchen leaves a forward firing cone beyond the exit");
        f.check(!f.obs().self().escapeReady(), "the offensive portal goes away from home");
        float initial = f.target().getHealth();
        play(f, Stance.ENGAGE, 10);
        f.check(cooldown(mage, 2) > 0 && f.target().getHealth() < initial,
                "Spirit Bind follows the portal and connects");
        f.check(cooldown(mage, 4) > 0, "the damage build follows the bind with a volley");

        mage = f.setup("xuanchen", false, 10);
        f.prime();
        play(f, Stance.POKE, 2);
        f.target().setPos(mage.position().add(3, 0, 0));
        f.prime();
        play(f, Stance.POKE, 7);
        f.check(InkPortals.hasActivePortal(mage) && cooldown(mage, 2) == 0 && cooldown(mage, 4) == 0,
                "an enemy who passed the exit no longer draws shots through the portal");

        mage = f.setup("xuanchen", true, 6);
        f.ally().setPos(mage.position().add(0, 0, 4));
        f.ally().setHealth(f.ally().getMaxHealth() * .28f);
        f.prime();
        play(f, Stance.PEEL_ALLY, 2);
        f.check(cooldown(mage, 5) > 0 && !InkPortals.hasActivePortal(mage),
                "an endangered teammate gets a protective array before an offensive portal");
    }

    private static void chimes(AiPolicyFixture f) {
        var bard = f.setup("yunsheng", false, 10);
        bard.setHealth(bard.getMaxHealth() * .62f);
        f.prime();
        play(f, Stance.POKE, 24);
        var center = CovenantLink.activeBeacon(bard);
        System.out.println("[beacon] solo center=" + center + " caster=" + bard.position()
                + " shield=" + com.myriad.player.ModShieldSystem.value(bard));
        f.check(center != null && center.distanceTo(bard.position()) < 4
                && com.myriad.player.ModShieldSystem.value(bard) > 0, "Solo beacon shields its caster");

        bard = f.setup("yunsheng", false, 10);
        PlayerDataProvider.get(bard).setCooldown(FirstGroupSkills.node("yunsheng", 2).getId(), 100);
        PlayerDataProvider.get(bard).setCooldown(FirstGroupSkills.node("yunsheng", 3).getId(), 100);
        f.prime();
        play(f, Stance.POKE, 4);
        f.check(CovenantLink.activeBeacon(bard) == null, "Healthy solo caster saves beacon at range");

        bard = f.setup("yunsheng", false, 5);
        var patient = PlayerDataProvider.get(bard);
        patient.setCooldown(FirstGroupSkills.node("yunsheng", 3).getId(), 100);
        patient.setCooldown(FirstGroupSkills.node("yunsheng", 2).getId(), 100);
        float before = f.target().getHealth();
        f.prime();
        play(f, Stance.POKE, 24);
        center = CovenantLink.activeBeacon(bard);
        f.check(center != null && center.distanceTo(bard.position()) < 4 && center.distanceTo(f.target().position()) < 4
                && f.target().getHealth() < before && com.myriad.player.ModShieldSystem.value(bard) > 0,
                "A close attacker takes entry damage while the caster gains a shield");

        bard = f.setup("yunsheng", false, 7);
        f.ally().setPos(bard.position().add(0, 0, 4));
        f.ally().setHealth(f.ally().getMaxHealth() * .85f);
        PlayerDataProvider.get(f.ally()).setBuff("g1_stun", 35);
        f.prime();
        play(f, Stance.RETREAT, 1);
        f.check(CovenantLink.activeAlly(bard) == f.ally(),
                "a pinned ally in firing range receives a crane while the caster disengages");

        bard = f.setup("yunsheng", false, 7);
        f.check(!f.obs().self().escapeReady(), "a static beacon cannot escort the caster out");
        f.ally().setPos(bard.position().add(0, 0, 4));
        f.ally().setDeltaMovement(.15, 0, 0);
        float wounded = f.ally().getMaxHealth() * .30f;
        f.ally().setHealth(wounded);
        f.prime();
        play(f, Stance.PEEL_ALLY, 1);
        f.check(CovenantLink.activeAlly(bard) == f.ally(), "Paper Crane binds the actual injured teammate");
        play(f, Stance.PEEL_ALLY, 15);
        f.ally().setPos(f.ally().position().add(4.2, 0, 0));
        f.advance(com.myriad.character.skills.yunsheng.EchoBeaconSkill.SHIELD_INTERVAL);
        f.check(f.ally().getHealth() > wounded && CovenantLink.activeBeacon(bard) != null
                        && com.myriad.player.ModShieldSystem.value(f.ally()) > 0,
                "the crane heals on arrival and the beacon covers the ally");

        bard = f.setup("yunsheng", true, 8);
        f.check(f.obs().self().escapeReady(), "Cloud Escort is a ready escape on the mobile build");
        f.check(AiSkillPlacement.placementRange(bard, 105) == 8, "solo escort cannot use linked range");
        f.prime();
        play(f, Stance.POKE, 1);
        f.check(cooldown(bard, 3) > 0 && cooldown(bard, 7) == 0 && cooldown(bard, 5) == 0,
                "solo tether saves shelter and escort for a real rescue");

        bard = f.setup("yunsheng", true, 6);
        f.ally().setPos(bard.position().add(0, 0, 4));
        f.ally().setHealth(f.ally().getMaxHealth() * .24f);
        f.prime();
        play(f, Stance.PEEL_ALLY, 3);
        f.check(CovenantLink.canRecastRescue(bard) && CovenantLink.activeAlly(bard) == f.ally(),
                "shelter shields a nearby ally without immediately forcing a pull");
        f.check(AiSkillPlacement.placementRange(bard, 105) == 12, "a nearby linked ally extends escort reach");
    }

    private static void timeFields(AiPolicyFixture f) {
        var sword = f.setup("keheng", false, 8);
        f.check(f.obs().self().escapeReady(), "Keheng has Offbeat Step in reserve");
        f.prime();
        play(f, Stance.POKE, 2);
        f.check(cooldown(sword, 4) > 0 && cooldown(sword, 3) == 0,
                "Keheng opens a field from poke range and keeps the dash");
        play(f, Stance.POKE, 8);
        f.check(cooldown(sword, 2) > 0, "needle follows the boundary");

        sword = f.setup("keheng", true, 3);
        f.prime();
        play(f, Stance.ENGAGE, 10);
        f.check(KehengTimeFields.following(sword), "a legal second press does not cancel the moving field");
        play(f, Stance.RETREAT, 2);
        f.check(cooldown(sword, 3) > 0, "Offbeat Step is reserved for the disengage");
        f.drive(7);
        f.check(sword.distanceToSqr(f.target()) > 16,
                "Offbeat Step creates separation when the enemy blocks the path home, actor=" + sword.position());
        f.check(!f.obs().self().escapeReady(), "a spent step cannot justify immediately re-engaging");
    }
}
