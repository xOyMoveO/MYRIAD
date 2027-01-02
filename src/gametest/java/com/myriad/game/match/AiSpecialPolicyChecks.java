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
import com.myriad.game.ai.AiDifficulty;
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

        var twin = f.setup("huzuo", false, 6.3);
        var twinData = PlayerDataProvider.get(twin);
        twinData.getSkillLevels().keySet().forEach(skill -> twinData.setCooldown(skill, 100));
        f.advance(1);
        f.prime();
        var mask = TwinControls.read(twin);
        f.check(!mask.wei() && mask.canAttack(), "Hu Zuo holds the ranged weapon");
        play(f, Stance.POKE);
        f.check(!mask.canAttack(), "Hu Zuo can send a dart just past the ordinary six-block reach");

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
        independentTravel(f);
        position(f);
        movingOrder(f);
        hardRelay(f);
        twinTiers(f);
        openingLane(f);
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
        f.check(t.walking() && step.equals(sprint),
                "A moving reserve must not cancel sprint or scale navigation input");
        f.advance(1);
        f.think(Stance.RETREAT);
        f.check(f.router().travel(sprint, f.now()).equals(sprint), "Retreat keeps full speed");

        p = f.setup("huzuo", false, 4);
        f.target().setPos(403.5, 64, 92.5);
        f.advance(1);
        t = TwinControls.read(p);
        var start = p.position();
        int airborne = 0;
        double farthest = 0;
        for (int i = 0; i < 50; i++) {
            p.motion().submitMove(new MoveInput(1, 0, true, true, false), f.now());
            f.drive(1);
            farthest = Math.max(farthest, p.position().subtract(t.partner()).horizontalDistance());
            if (t.partner().y > start.y + .25) airborne++;
        }
        f.check(p.getX() > start.x + 14 && airborne > 8 && farthest < 9,
                "Keep up with held sprint-jump on the authoritative runner: travel=" + (p.getX()-start.x)
                        + " airborne=" + airborne + " max gap=" + farthest);
        var distance = p.getX() - start.x;
        f.drive(42);
        com.myriad.Myriad.LOGGER.info("[twin-runner] travel={} airborne={} maxGap={} settled={}",
                distance, airborne, farthest, t.partner().distanceTo(p.position()));
        f.check(t.partner().distanceTo(p.position()) < 3, "Settle back into the rear slot after the sprint");
    }

    private static void independentTravel(AiPolicyFixture f) {
        var p = f.setup("huzuo", true, 4);
        f.target().setPos(403.5, 64, 92.5);
        f.advance(1);
        var t = TwinControls.read(p);
        var level = p.level();
        var lip = BlockPos.containing(t.partner().add(2, -1, 0));
        var top = level.getBlockState(lip);
        var below = level.getBlockState(lip.below());
        p.setPos(t.partner().add(10, 0, 0));
        level.setBlockAndUpdate(lip, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(lip.below(), Blocks.AIR.defaultBlockState());
        try {
            f.prime(AiDifficulty.HARD);
            var start = p.position();
            double detour = 0, longest = 0;
            for (int i = 0; i < 80; i++) {
                var before = t.partner();
                var step = f.think(Stance.POKE);
                f.check(step.moveOverride() == null, "Do not park the leader while the partner detours");
                f.act();
                f.advance(1);
                detour = Math.max(detour, Math.abs(t.partner().z - start.z));
                longest = Math.max(longest, before.distanceTo(t.partner()));
                f.check(!t.wei() && p.position().equals(start), "Never swap backwards to collect the reserve");
            }
            f.check(t.following() && t.partner().distanceTo(start) < 3 && longest < .8 && detour > .5,
                    "Reserve walks around the gap, offset=" + t.partner().subtract(start)
                            + " detour=" + detour + " longest=" + longest);
        } finally {
            level.setBlockAndUpdate(lip.below(), below);
            level.setBlockAndUpdate(lip, top);
        }
    }

    private static void position(AiPolicyFixture f) {
        var p = f.setup("huzuo", false, 13);
        f.advance(1);
        f.prime(AiDifficulty.HARD);
        var t = TwinControls.read(p);
        play(f, Stance.ENGAGE);
        f.check(t.ordering() && t.following(), "The hard seat holds F before staging");
        for (int i = 1; i <= TwinRules.HOLD_TICKS; ++i) {
            f.advance(1);
            play(f, Stance.ENGAGE);
            f.check(!t.wei() && t.positioning() == (i == TwinRules.HOLD_TICKS),
                    "Only the legal hold edge dispatches the partner: " + i);
        }
        double lateral = 0;
        for (int i = 0; i < 55; i++) {
            var prev = t.partner();
            f.advance(1);
            play(f, Stance.ENGAGE);
            f.check(!t.following() && !t.blocked() && prev.distanceTo(t.partner()) < .8,
                    "A live flank must walk and stay in place, step " + i);
            lateral = Math.max(lateral, Math.abs(t.partner().z - p.getZ()));
        }
        f.check(t.canFollow() && lateral > 2 && t.partner().x > p.getX() + 5,
                "Wait off-axis ahead of Hu Zuo, actual offset " + t.partner().subtract(p.position()));
        var pulled = p.position().add(TwinRules.ROPE_STOP_DISTANCE, 0, 0);
        double lunge = t.partner().distanceTo(pulled);
        double bridge = t.partner().distanceTo(p.position());
        f.check(lunge <= TwinRules.WEI_Q_DASH_RANGE && bridge <= 9,
                "Team flank must allow a post-pull lunge and a bridge, lunge=" + lunge + " bridge=" + bridge);
        com.myriad.Myriad.LOGGER.info("[twin-anchor] postPullLunge={} bridge={}", lunge, bridge);
        f.target().setPos(p.position().add(9.5, 0, 0));
        var data = PlayerDataProvider.get(p);
        data.setCooldown(FirstGroupSkills.node("huzuo", 2).getId(), 80);
        f.prime(AiDifficulty.HARD);
        play(f, Stance.ENGAGE);
        f.drive(10);
        f.check(t.bridgeEnd() != null && p.distanceTo(f.target()) <= TwinRules.DART_RANGE,
                "The staged partner anchors a bridge into dart range while Q is unavailable");
        f.target().setPos(403.5, 64, 92.5);
        f.prime(AiDifficulty.HARD);
        var resume = f.think(Stance.POKE).moveOverride();
        f.check(resume != null && resume.sneak(), "Resume follow after contact ends");
        p.motion().submitMove(resume, f.now());
        f.drive(1);
        play(f, Stance.POKE);
        f.check(t.following() && !t.wei(), "Resume through Shift+F, without a swap");
        f.drive(1);

        p = f.setup("huzuo", true, 12);
        f.advance(1);
        f.prime(AiDifficulty.HARD);
        t = TwinControls.read(p);
        play(f, Stance.POKE);
        f.check(t.ordering(), "Start a second order");
        f.advance(2);
        play(f, Stance.RETREAT);
        f.check(!t.ordering() && t.following() && !t.wei() && t.canSwap(),
                "Retreat cancels the wheel without treating an early release as a tap");

        p = f.setup("huzuo", false, 13);
        f.advance(1);
        f.prime(AiDifficulty.HARD);
        t = TwinControls.read(p);
        play(f, Stance.POKE);
        f.check(t.ordering(), "Open the wheel with visible contact");
        f.target().setPos(403.5, 64, 92.5);
        f.advance(10);
        play(f, Stance.POKE);
        f.check(!t.ordering() && t.following() && !t.wei(), "No stale placement after loss of contact");
    }

    private static void movingOrder(AiPolicyFixture f) {
        var p = f.setup("huzuo", true, 16);
        f.advance(1);
        f.prime(AiDifficulty.HARD);
        var t = TwinControls.read(p);
        var start = p.position();
        var sprint = new MoveInput(1, 0, false, true, false);
        for (int i = 0; i < 14 && !t.positioning(); ++i) {
            var plan = f.think(Stance.ENGAGE);
            var aim = plan.aimPoint();
            if (aim != null) {
                var delta = aim.subtract(p.getEyePosition());
                p.motion().submitAim((float)Math.toDegrees(Math.atan2(-delta.x, delta.z)),
                        (float)-Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())),
                        f.memory().profile().maxTurnDegPerTick(), f.now());
            }
            f.check(plan.moveOverride() == null, "The wheel leaves movement to the navigator");
            p.motion().submitNavigation(f.router().travel(sprint, f.now()), -90, f.now());
            f.act();
            f.drive(1);
        }
        f.check(p.isSprinting() && p.getX() > start.x + 1 && t.positioning() && !t.wei(),
                "Issue a real ground order at sprint speed with capped turns, travel=" + p.position().subtract(start));
    }

    private static void hardRelay(AiPolicyFixture f) {
        var p = f.setup("huzuo", false, 12);
        f.advance(1);
        var data = PlayerDataProvider.get(p);
        var q = FirstGroupSkills.node("huzuo", 2).getId();
        f.prime(AiDifficulty.HARD);
        var t = TwinControls.read(p);
        for (int i = 0; i < 62; ++i) {
            play(f, Stance.ENGAGE);
            f.advance(1);
        }
        var stage = t.partner();
        f.check(stage.x > p.getX() + 5 && !t.positioning(), "Hu Wei reached the agreed side");
        f.target().setPos(p.position().add(8, 0, 0));
        f.prime(AiDifficulty.HARD);
        float before = f.target().getHealth();
        boolean swapped = false, refreshed = false, hit = false, spent = false;
        for (int i = 0; i < 65; ++i) {
            play(f, Stance.ENGAGE);
            f.drive(1);
            if (!t.wei()) continue;
            if (!swapped) f.check(p.position().distanceTo(stage) < .5, "Take over at the staged flank");
            swapped = true;
            if (data.getCooldown(q) > 0) spent = true;
            if (spent && data.getCooldown(q) == 0 && f.target().getHealth() < before && p.distanceTo(f.target()) < 3)
                refreshed = true;
            if (refreshed && !t.canAttack()) hit = true;
            if (hit && data.getCooldown(q) > 0) break;
        }
        f.check(swapped && refreshed && hit && data.getCooldown(q) > 0,
                "Hard relay uses refreshed Q after the landing strike, swap=" + swapped + " refresh=" + refreshed
                + " basic=" + hit + " cd=" + data.getCooldown(q) + " distance=" + p.distanceTo(f.target()));
    }

    private static void twinTiers(AiPolicyFixture f) {
        for (var tier : AiDifficulty.values()) {
            // Same seat, target, level, build, health and resources. Change only the reaction profile.
            var p = f.setup("huzuo", false, 13);
            f.advance(1);
            f.prime(tier);
            var t = TwinControls.read(p);
            for (int i = 0; i < 65; i++) {
                play(f, Stance.ENGAGE);
                f.advance(1);
            }
            var flank = Math.abs(t.partner().z - p.getZ());
            f.check(switch (tier) {
                case EASY -> t.following() && flank < .1;
                case NORMAL -> !t.following() && flank > 1 && flank < 2.4;
                case HARD -> !t.following() && flank > 2.4;
            }, tier + " chooses its own approach, lateral distance=" + flank);
            f.target().setPos(p.position().add(4.5, 0, 0));
            f.prime(tier);
            var data = PlayerDataProvider.get(p);
            var q = FirstGroupSkills.node("huzuo", 2).getId();
            play(f, Stance.ENGAGE);
            boolean dart = !t.canAttack();
            f.check(dart == (tier == AiDifficulty.EASY), tier + " close opener, basic=" + dart);
            int firstBlade = -1, firstLunge = -1, firstUltimate = -1;
            var opening = FirstGroupSkills.node("huzuo", 6).getId();
            for (int i = 1; i <= 60; i++) {
                f.drive(1);
                play(f, Stance.ENGAGE);
                if (data.getCooldown(opening) > 0 && firstUltimate < 0) firstUltimate = i;
                if (t.wei() && !t.canAttack() && firstBlade < 0) firstBlade = i;
                if (t.wei() && data.getCooldown(q) > 0 && firstLunge < 0) firstLunge = i;
                if (firstBlade >= 0 && firstLunge >= 0) break;
            }
            com.myriad.Myriad.LOGGER.info("[twin-tier] {} flank={} dart={} blade={} lunge={} ult={}",
                    tier, flank, dart, firstBlade, firstLunge, firstUltimate);
            f.check(switch (tier) {
                case EASY -> firstUltimate > 0 && (firstBlade < 0 || firstUltimate < firstBlade);
                case NORMAL -> firstBlade >= 0 && (firstLunge < 0 || firstBlade < firstLunge);
                case HARD -> firstLunge >= 0 && firstBlade > firstLunge;
            }, tier + " entry order: blade=" + firstBlade + " lunge=" + firstLunge);

            p = f.setup("huzuo", true, 4.5);
            f.advance(1);
            p.setHealth(p.getMaxHealth() * .60f);
            data = PlayerDataProvider.get(p);
            data.setCooldown(q, 90);
            f.prime(tier);
            // Start from the same legal curtain for each difficulty.
            f.check(AiActionGateway.INSTANCE.twinInput(p, 3), "Open the curtain on " + tier);
            f.drive(19);
            t = TwinControls.read(p);
            var from = p.position();
            f.check(!t.curtainPapers().isEmpty(), "Visible curtain papers are available");
            play(f, Stance.RETREAT);
            boolean decoy = p.position().distanceTo(from) > 2.5;
            f.check(decoy == (tier == AiDifficulty.HARD),
                    tier + " retreat uses an escape-side decoy only on hard, offset=" + p.position().subtract(from));
        }
    }

    private static void openingLane(AiPolicyFixture f) {
        for (boolean inside : new boolean[]{true, false}) {
            var p = f.setup("huzuo", false, inside ? .7 : 4.5);
            var data = PlayerDataProvider.get(p);
            for (int slot : new int[]{2, 3, 4}) data.setCooldown(FirstGroupSkills.node("huzuo", slot).getId(), 120);
            if (!inside) {
                var blocker = f.target() == f.hero("chixiao") ? f.hero("hanze") : f.hero("chixiao");
                blocker.setPos(p.position().add(2, 0, 0));
            }
            f.advance(1);
            f.prime(AiDifficulty.HARD);
            play(f, Stance.PEEL_ALLY);
            f.check(!TwinControls.read(p).canAttack()
                            && data.getCooldown(FirstGroupSkills.node("huzuo", 6).getId()) == 0,
                    "Use an ordinary dart when Opening has no clear entry face, inside=" + inside);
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
