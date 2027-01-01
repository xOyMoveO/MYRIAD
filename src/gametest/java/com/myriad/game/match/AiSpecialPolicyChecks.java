package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.huzuo.Solo;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.character.skills.qinuo.OrbitRules.Gun;
import com.myriad.character.skills.qinuo.QinuoControls;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.engine.AiObservation.TwinQ;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

/** No resource grants or alternate attack path. Only turn completion and the tactical stance are scripted. */
final class AiSpecialPolicyChecks {
    static void run(AiPolicyFixture f) {
        orbit(f);
        venom(f);
        twins(f);
        residualVenom(f);
        rangedPressure(f);
    }

    private static void rangedPressure(AiPolicyFixture f) {
        var actor = f.setup("qinuo", false, Gun.RAPID.range + 1);
        var data = PlayerDataProvider.get(actor);
        data.getSkillLevels().keySet().forEach(skill -> data.setCooldown(skill, 400));
        f.advance(1);
        f.prime();
        var guns = QinuoControls.read(actor);
        play(f, Stance.RETREAT);
        f.check(guns.rounds() == Gun.RAPID.capacity, "Qinuo preserves ammunition while withdrawing");
        f.advance(1);
        play(f, Stance.POKE);
        f.check(guns.rounds() == Gun.RAPID.capacity - 1, "Qinuo uses a real pressure round");
        f.advance(10);
        play(f, Stance.POKE);
        f.check(guns.canFire() && guns.rounds() == Gun.RAPID.capacity - 1,
                "the pressure timer persists after rifle recovery");

        // Drain the magazine with actual inputs, then let the pressure timer expire.
        f.face(actor.getEyePosition().add(0, 1, 0));
        int reserve = Gun.RAPID.capacity / 2;
        for (int i = 0; i < 160 && guns.rounds() > reserve; i++) {
            if (guns.canFire()) AiActionGateway.INSTANCE.qinuoInput(actor, 5);
            f.advance(1);
        }
        f.advance(65);
        f.prime();
        play(f, Stance.POKE);
        f.check(guns.canFire() && guns.rounds() == reserve, "reserve half the magazine for a real engagement");
        f.target().setPos(actor.position().add(10, 0, 0));
        f.advance(1);
        f.prime();
        play(f, Stance.POKE);
        f.check(guns.rounds() == reserve - 1, "the reserve never blocks ordinary fire in range");

        var twin = f.setup("huzuo", false, 5.8);
        var twinData = PlayerDataProvider.get(twin);
        twinData.getSkillLevels().keySet().forEach(skill -> twinData.setCooldown(skill, 100));
        f.advance(1);
        f.prime();
        var mask = TwinControls.read(twin);
        f.check(!mask.wei() && mask.canAttack(), "Hu Zuo holds the ranged weapon");
        play(f, Stance.POKE);
        f.check(!mask.canAttack(), "Hu Zuo can send a dart just past the ordinary five-block reach");

        // Keep the original aim. Only the edge of the shifted target is within the swept width.
        for (double distance : new double[]{6.1, 6.4}) {
            var zuo = f.setup("huzuo", false, distance);
            f.advance(1);
            f.target().setPos(zuo.position().add(distance, 0, .59));
            float hp = f.target().getHealth();
            f.check(AiActionGateway.INSTANCE.twinInput(zuo, 5), "Launch Hu Zuo's basic dart");
            f.advance(5);
            f.check((f.target().getHealth() < hp) == (distance < 6.3),
                    "Wider dart reaches six blocks in five ticks without extending the range, distance=" + distance);
        }

        var zuo = f.setup("huzuo", false, 10.5);
        f.advance(1);
        f.target().setPos(zuo.position().add(10.5, 0, .67));
        AiActionGateway.INSTANCE.twinInput(zuo, 0);
        f.advance(8);
        f.check(TwinControls.read(zuo).secondQ(), "Three-tick windup and five flight ticks reach a grazing Q target");
    }

    private static void play(AiPolicyFixture f, Stance stance) {
        var order = f.think(stance);
        if (order.aimPoint() != null) f.face(order.aimPoint());
        f.act();
    }

    private static void orbit(AiPolicyFixture f) {
        var p = f.setup("qinuo", false, 9);
        // Isolate the 20-energy follow-up from the reserve normally kept for armor.
        PlayerDataProvider.get(p).setCooldown(FirstGroupSkills.node("qinuo", 6).getId(), 90);
        f.advance(1);
        f.prime();
        var guns = QinuoControls.read(p);
        float hp = f.target().getHealth();
        play(f, Stance.POKE);
        f.check(guns.busy() && AbilityRuntime.castToken(p) > 0, "Qinuo begins authorization through orbit controls");
        f.check(!AiActionGateway.INSTANCE.qinuoInput(p, 5), "Qinuo cannot fire during authorization windup");
        f.advance(3);
        play(f, Stance.POKE);
        f.check(guns.rounds() == Gun.RAPID.capacity - 1, "Qinuo follows the marker with rifle fire");
        f.check(!AiActionGateway.INSTANCE.qinuoInput(p, 5), "Qinuo duplicate fire does not count as a shot");
        f.advance(5);
        f.check(f.target().getHealth() < hp, "Qinuo projectiles reach a visible opponent");
        int energy = guns.energy();
        play(f, Stance.POKE);
        f.check(guns.energy() == energy, "Qinuo does not react to a hit before its observation arrives");
        f.advance(7);
        energy = guns.energy();
        play(f, Stance.POKE);
        f.check(guns.energy() == energy - 20, "A delayed authorization follow-up consumes energy on a hit");

        p = f.setup("qinuo", false, 9);
        PlayerDataProvider.get(p).setCooldown(FirstGroupSkills.node("qinuo", 6).getId(), 90);
        f.advance(1);
        f.prime();
        guns = QinuoControls.read(p);
        var marker = f.think(Stance.POKE);
        f.face(marker.aimPoint().add(0, 0, 1.5));
        f.act();
        f.check(!guns.busy(), "normal Qinuo holds a marker aimed visibly off the target");
        f.advance(1);
        play(f, Stance.POKE);
        f.check(guns.busy(), "the corrected marker starts its real windup");
        // Authorization locks its direction on press. Sidestep after the press
        // to test a genuine miss without relying on a deliberately poor aim.
        for (int i = 0; i < 7; i++) {
            f.target().setPos(f.target().position().add(0, 0, .32));
            f.advance(1);
        }
        f.advance(8);
        // Escort drones may still deal damage. Inspect the authoritative marker only
        // in the harness, before checking the AI's independent delayed volley attempt.
        var authorization = FirstGroupSkills.node("qinuo", 2);
        f.check(!authorization.recastAvailable(AbilityRuntime.context(p, authorization)),
                "the sidestep avoids the locked marker");
        energy = guns.energy();
        f.check(f.think(Stance.POKE).aimPoint() == null, "An unconfirmed shot makes the same delayed volley attempt");
        f.act();
        f.check(guns.energy() == energy, "Server rejects the unmarked volley without spending energy");
        f.advance(5);
        f.check(f.think(Stance.POKE).aimPoint() != null, "A missed marker is never probed repeatedly");

        p = f.setup("qinuo", false, 8);
        f.advance(1);
        f.prime();
        guns = QinuoControls.read(p);
        f.check(AiActionGateway.INSTANCE.qinuoInput(p, 3), "armor accepted through the same input gate");
        f.advance(20);
        f.check(guns.mode() == 3 && f.obs().self().shield() > 0 && guns.armorDash(), "live suit and shield");
        ModShieldSystem.clearFor(p);
        f.advance(1);
        f.check(f.obs().self().shield() == 0, "no stale shield after loss");
        if (guns.mode() == 0) {
            play(f, Stance.RETREAT);
            f.check(!guns.armorDash() && guns.mode() == 0, "a broken suit cannot queue an armored dash");
        }

        p = f.setup("qinuo", true, 11);
        f.advance(1);
        f.prime();
        guns = QinuoControls.read(p);
        f.check(!guns.canFortify(), "No fortress without deployed anchors");
        for (int i = 0; i < 85 && guns.core() == null; i++) {
            play(f, Stance.ENGAGE);
            f.advance(1);
        }
        f.check(guns.rifle() == Gun.RAIL && guns.placed(0) != null && guns.placed(1) != null,
                "Qinuo deploys both anchors with short W presses");
        f.check(guns.core() != null, "A legal triangle enables the actual fortress");

        // Keep the distant gun target unchanged. An approaching second enemy
        // can force an exit even though the sightline to the original target is clear.
        p = f.setup("qinuo", true, 11);
        PlayerDataProvider.get(p).setCooldown(FirstGroupSkills.node("qinuo", 7).getId(), 180);
        f.advance(1);
        f.prime();
        guns = QinuoControls.read(p);
        for (int i = 0; i < 95 && guns.mode() == 0; i++) {
            play(f, Stance.ENGAGE);
            f.advance(1);
        }
        f.check(guns.mode() == 1 || guns.mode() == 2, "Qinuo pilots a deployed gun with R unavailable");
        var flanker = f.hero("luoxia");
        flanker.setPos(p.position().add(0, 0, 3.5));
        f.prime();
        for (int i = 0; i < 12 && guns.mode() != 0; i++) {
            play(f, Stance.ENGAGE);
            f.advance(1);
        }
        f.check(guns.mode() == 0, "a second attacker forces the operator back into her body");
    }

    private static void residualVenom(AiPolicyFixture f) {
        var caster = f.setup("yinzhe", false, 3.55);
        var victim = f.target();
        f.prime();
        play(f, Stance.POKE);
        f.advance(9);
        f.check(PlayerDataProvider.get(caster).getBuff("yz_layers") == 3, "Residual host has venom");
        victim.damageCooldownTime = 0;
        caster.damageCooldownTime = 0;
        com.myriad.combat.DamageCalc.dealBasicDamage(victim, caster, 100000, com.myriad.combat.DamageCalc.Kind.TRUE);
        f.check(com.myriad.game.HeroRespawnSystem.isWaiting(caster), "AI caster officially died");
        float deadHp = caster.getHealth();
        for (int pulse = 0; pulse < 2; pulse++) {
            f.advanceClock(20);
            victim.damageCooldownTime = 0;
            float before = victim.getHealth();
            com.myriad.character.skills.yinzhe.GuState.residualTick(caster.level().getServer());
            if (pulse == 0) {
                f.check(victim.getHealth() < before && caster.getHealth() == deadHp,
                        "Registered dead AI retains poison without leech");
                com.myriad.character.ability.AbilityRuntime.clear(caster);
            } else {
                f.check(victim.getHealth() == before, "Full cleanup also removes residual poison");
            }
        }
    }

    private static void venom(AiPolicyFixture f) {
        var p = f.setup("yinzhe", false, 3.55);
        var data = PlayerDataProvider.get(p);
        f.prime();
        play(f, Stance.POKE);
        f.advance(9);
        f.check(data.getBuff("yz_chain") > 0 && data.getBuff("yz_layers") == 3,
                "Yinzhe lands the outer sweep and reads the reticle");
        p.setHealth(p.getMaxHealth() * .30f);
        data.setCooldown(FirstGroupSkills.node("yinzhe", 4).getId(), 90);
        f.check(f.obs().ownerHints().venomLayers() == 3
                        && f.memory().latestAvailable().withSelf(f.obs().self()).ownerHints().venomLayers() == 0,
                "A fresh self frame cannot refresh a delayed venom prompt");
        play(f, Stance.RETREAT);
        f.check(data.getBuff("yz_hook") == 0, "W waits for the visible host prompt to reach the seat");
        f.advance(7);
        play(f, Stance.RETREAT);
        f.check(data.getBuff("yz_hook") > 0, "W is held only on a valid host");
        float hp = p.getHealth();
        f.advance(1);
        play(f, Stance.RETREAT);
        f.advance(1);
        f.check(data.getBuff("yz_hook") == 0 && p.getHealth() > hp,
                "Short W heals instead of waiting for an invalid long pull");

        p = f.setup("yinzhe", true, 3.4);
        f.prime();
        play(f, Stance.PEEL_ALLY);
        f.check(ModShieldSystem.value(p) > 0, "Molt absorbs pressure when peeling");
        f.advance(6);
        play(f, Stance.RETREAT);
        f.check(ModShieldSystem.value(p) > 0, "Without a slow, retreat preserves the shield");
    }

    private static void twins(AiPolicyFixture f) {
        var p = f.setup("huzuo", false, 6.2);
        f.advance(1);
        f.prime();
        var t = TwinControls.read(p);
        play(f, Stance.PEEL_ALLY);
        f.advance(10);
        f.check(t.secondQ(), "Hu Zuo creates a live pull window");
        f.check(f.memory().latestAvailable().ownerHints().twinQ() == TwinQ.NONE
                        && f.think(Stance.PEEL_ALLY).aimPoint() != null,
                "Hu Zuo cannot read the live pull window through the delayed frame");
        // Confirm the 3.5 s (70-tick) window stays alive past the old 1.5 s (30-tick) window.
        f.advance(35);
        f.check(t.secondQ(), "Hu Zuo pull window persists past 1.5 s under the 3.5 s duration");
        play(f, Stance.PEEL_ALLY);
        f.check(!t.secondQ(), "Hu Zuo spends the pull before relaying");
        // Wait for the four-tick pull and this seat's delayed observation of its endpoint.
        f.advance(14);
        double pulled = f.target().position().subtract(p.position()).horizontalDistance();
        f.check(Math.abs(pulled - TwinRules.ROPE_STOP_DISTANCE) < .35 && t.canSwap(),
                "The pull drags the enemy to 4 blocks in front of Hu Zuo, distance=" + pulled);
        play(f, Stance.ENGAGE);
        f.advance(4);
        f.check(t.wei() && t.arriving(), "Short F swaps control to nearby Hu Wei. Partner " + t.partner()
                + ", focus " + f.memory().trackedEnemy(f.target().getUUID()).lastKnownPos
                + ", casting " + AbilityRuntime.preparingSkill(p) + ", free " + t.free());
        // Hu Wei at ~6 blocks uses the 6-block Q lunge, relays the laugh mark, and refreshes Q cooldown.
        var qId = FirstGroupSkills.node("huzuo", 2).getId();
        PlayerDataProvider.get(p).setCooldown(FirstGroupSkills.node("huzuo", 6).getId(), 200);
        float hpBeforeQ = f.target().getHealth();
        play(f, Stance.ENGAGE);
        f.drive(12);
        f.check(f.target().getHealth() < hpBeforeQ
                        && PlayerDataProvider.get(p).getCooldown(qId) == 0
                        && !t.secondQ() && f.target().distanceTo(p) < 3,
                "Hu Wei 6-block Q relays and immediately refreshes Q cooldown without a follow-up recast, cd="
                        + PlayerDataProvider.get(p).getCooldown(qId) + " dist=" + f.target().distanceTo(p)
                        + " dmg=" + (hpBeforeQ - f.target().getHealth()));
        f.prime();
        play(f, Stance.ENGAGE);
        f.check(!t.canAttack() && !AiActionGateway.INSTANCE.twinInput(p, 5),
                "Arrival strike consumes the correct body's attack clock exactly once");
        f.drive(5);
        f.target().setPos(403.5, 64, 92.5);
        f.prime();
        var crouch = f.think(Stance.RETREAT).moveOverride();
        f.check(t.canFollow() && crouch != null && crouch.sneak(), "A safe return starts Shift+F after swapping");
        p.motion().submitMove(crouch, f.now());
        f.drive(1);
        play(f, Stance.RETREAT);
        f.check(t.following() && t.wei(), "Shift+F resumes following without another body exchange");
        f.drive(1);

        // Enemy already within 4 blocks is not moved by Hu Zuo Q2 recast.
        p = f.setup("huzuo", false, 3.0);
        f.advance(1);
        f.prime();
        t = TwinControls.read(p);
        var beforeClosePull = f.target().position();
        play(f, Stance.PEEL_ALLY);
        f.advance(8);
        f.check(t.secondQ(), "Close Hu Zuo Q still opens the rope window");
        AiActionGateway.INSTANCE.twinInput(p, 0);
        f.advance(6);
        f.check(!t.secondQ() && f.target().position().distanceTo(beforeClosePull) < .01,
                "Pulling a target already within 4 blocks does not push or move them");

        p = f.setup("huzuo", true, 4.5);
        f.advance(1);
        f.prime();
        t = TwinControls.read(p);
        play(f, Stance.POKE);
        f.advance(9);
        play(f, Stance.POKE);
        f.check(!t.wei() && PlayerDataProvider.get(p).getCooldown(FirstGroupSkills.node("huzuo", 5).getId()) > 0,
                "A staged poke disguises the partners without committing Hu Wei");
        travel(f);
        relay(f);
        rescue(f);
        for (boolean alternate : new boolean[]{false, true}) {
            p = f.setup("huzuo", alternate, 4.5);
            f.advance(1);
            p.setHealth(p.getMaxHealth() * .60f);
            var data = PlayerDataProvider.get(p);
            data.setCooldown(FirstGroupSkills.node("huzuo", 2).getId(), 90);
            f.prime();
            play(f, Stance.PEEL_ALLY);
            f.check(data.getCooldown(FirstGroupSkills.node("huzuo", alternate ? 7 : 6).getId()) > 0,
                    "A nearby partner enables the selected ultimate when peeling, alternate=" + alternate);
        }
    }

    private static void travel(AiPolicyFixture f) {
        var p = f.setup("huzuo", true, 4);
        f.target().setPos(403.5, 64, 92.5);
        f.advance(1);
        p.setPos(344.5, 64, 92.5);
        f.advance(1);
        f.prime();
        var t = TwinControls.read(p);
        var sprint = new MoveInput(1, .2f, false, true, false);
        var march = new AiMicroEngine.Decision(Stance.POKE, null, null, p.position().add(10, 0, 0),
                null, net.minecraft.world.phys.Vec3.ZERO, false, false);
        f.router().prepareAimAndMove(p, f.seat(), f.memory().latestAvailable().withSelf(f.obs().self()),
                f.memory(), march, f.now());
        var step = f.router().travel(sprint, f.now());
        f.check(t.walking() && !step.sprint() && step.forward() > 0 && step.strafe() > 0,
                "Match a trailing partner without stopping or replacing the route");
        f.advance(1);
        f.think(Stance.RETREAT);
        f.check(f.router().travel(sprint, f.now()).equals(sprint), "Retreat immediately restores full speed");
    }

    private static void relay(AiPolicyFixture f) {
        var p = f.setup("huzuo", true, 4);
        f.target().setPos(403.5, 64, 92.5);
        f.advance(1);
        var t = TwinControls.read(p);
        var level = p.level();
        // The leader has jumped a one-block gap. Ordinary follow cannot walk across it.
        var lip = BlockPos.containing(t.partner().add(2, -1, 0));
        var top = level.getBlockState(lip);
        var below = level.getBlockState(lip.below());
        p.setPos(t.partner().add(10, 0, 0));
        level.setBlockAndUpdate(lip, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(lip.below(), Blocks.AIR.defaultBlockState());
        try {
            f.prime();
            for (int i = 0; i < 29 && !t.wei(); i++) {
                play(f, Stance.POKE);
                f.advance(1);
            }
            f.check(t.wei() && p.getX() < lip.getX() && t.partner().x > lip.getX(),
                    "Take over a stranded partner before the delayed blocked icon");
            f.check(t.canFollow() && f.think(Stance.POKE).moveOverride() == null,
                    "The other body holds beyond the gap while the rescued one catches up");
            f.advance(1);
            p.setPos(t.partner().add(-2, 0, 0));
            var resume = f.think(Stance.POKE).moveOverride();
            f.check(resume != null && resume.sneak(), "Rejoin via Shift+F after both bodies have crossed");
            p.motion().submitMove(resume, f.now());
            f.drive(1);
            play(f, Stance.POKE);
            f.check(t.following() && t.wei(), "The relay resumes follow without a second exchange");
            f.drive(1);
        } finally {
            level.setBlockAndUpdate(lip.below(), below);
            level.setBlockAndUpdate(lip, top);
        }
    }

    private static void rescue(AiPolicyFixture f) {
        var p = f.setup("huzuo", true, 4.5);
        f.advance(1);
        var home = f.obs().arena().ownFountain();
        f.check(Solo.intercept(p, null), "First down enters the shared rescue rules");
        TwinState.finishTick(p.level().getServer());
        var t = TwinControls.read(p);
        f.check(t.solo() && t.wei(), "Forced takeover leaves Hu Wei in solo");
        p.setPos(home.add(34, 0, 0));
        f.prime();
        var planner = new AiMacroPlanner(null);
        var combat = new AiHeroCombatRouter(CharacterType.HUZUO,
                new AiProgressionManager(CharacterType.HUZUO, true), planner, null);
        var obs = f.obs();
        combat.prepareAimAndMove(p, f.seat(), obs, f.memory(), null, f.now());
        var plan = planner.evaluate(obs, f.memory(), f.seat(), f.now());
        f.check(obs.self().hpRatio() > .85 && planner.isRecoveringToFountain()
                        && plan.directive() == AiMacroPlanner.Directive.RECALL_SAFETY && plan.goal().equals(home),
                "A healthy survivor returns to the nearby fountain instead of chasing a distant mask");
        p.setOnGround(true);
        p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        combat.prepareAimAndMove(p, f.seat(), obs, f.memory(), null, f.now());
        combat.onTickCombat(p, f.seat(), obs, f.memory(), null, p.motion(), AiActionGateway.INSTANCE, f.now());
        f.check(RecallSystem.isChanneling(p), "The survivor starts a legal recall on the safe route");
        for (int i = 0; i < RecallSystem.durationTicks(); i++) {
            f.advance(1);
            RecallSystem.tick(p);
            TwinState.finishTick(p.level().getServer());
        }
        obs = f.obs();
        f.check(obs.self().inOwnFountain() && !t.solo() && t.mask() == null && t.partner() != null
                        && Math.abs(t.reserve() - TwinRules.Rescue.HOME.health) < .001,
                "Recall beats the solo deadline and restores the other body at fountain health");
        combat.prepareAimAndMove(p, f.seat(), obs, f.memory(), null, f.now());
        planner.evaluate(obs, f.memory(), f.seat(), f.now());
        f.check(!planner.isRecoveringToFountain(), "A recovered pair can leave the fountain");
    }
}
