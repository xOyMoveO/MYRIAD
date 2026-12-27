package com.myriad.game.balance;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.character.skills.huzuo.TwinChecks;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.qinuo.QinuoWindows;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.character.skills.yike.YikeStance;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.balance.RosterPressureChecks.Setup;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Reference rotations from rest. Input acceptance is not a damage event or a promise of a hit. */
final class PressureRotation {
    record Input(int tick, String action, String result) {}
    private final Setup setup;
    private final AiHeroPlayer caster;
    private final AiHeroPlayer enemy;
    private final AiHeroPlayer ally;
    private final PlayerData data;
    private final List<Input> inputs = new ArrayList<>();
    private final String order;
    private int nextInput;
    private int cursor;
    private int press;
    private int renock;
    private int sweetSince = -1;
    private final Vec3[] delayed = new Vec3[6];
    private Vec3 sample;
    private int sweetReleases;

    PressureRotation(Setup setup, AiHeroPlayer caster, AiHeroPlayer enemy, AiHeroPlayer ally) {
        this.setup = setup;
        this.caster = caster;
        this.enemy = enemy;
        this.ally = ally;
        data = PlayerDataProvider.get(caster);
        order = setup.profile().equals("basic") ? "" : switch (setup.role()) {
            case YINGXIAO -> "RWQE";
            case SHUO -> setup.ultimate() == 7 ? "RRRQEW" : "REQW";
            case RIVET -> "WREQ";
            case JIE -> "QERW";
            case SULAN -> "WRQE";
            case FENJUE -> "QWER";
            case CHIXIAO -> "QERW";
            case KEHENG -> "EQRW";
            case CENDU -> "ERQW";
            case TIANXING -> setup.major() == 5 ? "EWRQ" : "WQER";
            case LUOXIA -> "QERW";
            case QINUO -> "WQER";
            case YINZHE -> "QERW";
            case HUZUO -> "QWER";
            case YIKE -> "WREQ";
            case LINGYUAN -> "ERWQ";
            case QINGLUO -> "ERWQ";
            case HANZE -> "WQER";
            case XUANCHEN -> "QERW";
            case YUNSHENG -> "EQWR";
        };
    }

    List<Input> inputs() { return inputs; }
    String order() { return order; }
    int sweetReleases() { return sweetReleases; }

    void input(int tick) {
        delayed[tick % delayed.length] = enemy.position();
        sample = setup.strafe() ? delayed[Math.max(1, tick - 5) % delayed.length] : enemy.position();
        if (tick < nextInput || AbilityRuntime.channeling(caster) || AbilityRuntime.moving(caster)
                || SkillChargeSystem.active(caster) || ShuoCombat.blocked(caster) || LuoxiaBow.sequence(caster)
                || !AbilityRuntime.preparingSkill(caster).isEmpty()) return;
        if (cursor < order.length()) {
            int slot = "QWER".indexOf(order.charAt(cursor++));
            cast(slot, tick);
            return;
        }
        if (setup.role() == CharacterType.YIKE && YikeStance.active(caster)) {
            if (YikeStance.nextShotTicks(caster) <= 0) cast(0, tick);
            return;
        }
        // Formation uses charges and no ordinary cooldown. Repeating W every input
        // would keep moving the cannon and prevent the held-fire sequence entirely.
        if (setup.role() == CharacterType.QINUO) {
            basic(tick);
            return;
        }
        // After the opener repeat available basic skills. No fabricated recast tokens or free charge.
        if (!LuoxiaBow.drawing(caster)) {
            for (int slot = 0; slot < 3; slot++) {
                var skill = active(slot);
                if (data.getCooldown(skill.getId()) <= 0 && canRepeat(skill)) {
                    cast(slot, tick);
                    return;
                }
            }
        }
        basic(tick);
    }

    private boolean canRepeat(AbilitySkill skill) {
        // A failed opener is recorded once. A follow-up requires evidence of a prior accepted input.
        if (inputs.stream().noneMatch(i -> i.action.equals(skill.getId()) && i.result.equals("started"))) return false;
        if (setup.role() == CharacterType.FENJUE && !com.myriad.character.skills.fenjue.FurnaceHeat.canCastMinor(caster)) {
            return false;
        }
        return data.getMana() >= skill.manaCost(data.skillLevel(skill.getId()))
                && skill.cooldownReady(AbilityRuntime.context(caster, skill));
    }

    private AbilitySkill active(int slot) {
        return (AbilitySkill) FirstGroupSkills.resolve(setup.role(), slot, data.getSkillLevels());
    }

    private void cast(int slot, int tick) {
        var skill = active(slot);
        String id = skill.getId();
        Vec3 aim = castAim(skill);
        face(aim);
        caster.pollInputFailure();
        int token = AbilityRuntime.castToken(caster);
        int cooldown = data.getCooldown(id);
        float mana = data.getMana();
        var context = AbilityRuntime.context(caster, skill);
        boolean recast = skill.recastAvailable(context);
        boolean orbitAction = false;
        switch (setup.role()) {
            case QINUO -> orbitAction = QinuoWindows.pressureInput(caster, slot);
            case HUZUO -> TwinChecks.pressureInput(caster, slot);
            default -> SkillSystem.cast(caster, slot);
        }
        if (data.getPlacementType() != 0) {
            AbilityRuntime.confirm(caster);
            if (data.getPlacementType() != 0) AbilityRuntime.cancel(caster);
        }
        boolean started = orbitAction || token != AbilityRuntime.castToken(caster) || data.getCooldown(id) > cooldown
                || data.getMana() < mana || recast && !skill.recastAvailable(context);
        record(tick, id, started);
        nextInput = tick + (setup.role() == CharacterType.HANZE && slot == 0 ? 10 : 5);
    }

    private Vec3 castAim(AbilitySkill skill) {
        String id = skill.getId();
        Vec3 target = sample;
        if (setup.role() == CharacterType.QINUO && skill == active(1)) return target.add(1, -.04, 0);
        switch (id) {
            case "g2_qingluo_n1", "g2_qingluo_mb", "g2_qingluo_ub", "g2_yunsheng_n1" -> {
                return ally.position().add(0, 1, 0);
            }
            case "g2_qingluo_ma", "g2_qingluo_ua", "g2_yunsheng_ma", "g2_yunsheng_ua" -> {
                return ally.position().lerp(target, .42).add(0, -.03, 0);
            }
            case "rivet_tactical_anchor" -> { return caster.position().add(2.5, -.04, 1); }
            case "g1_xuanchen_n2" -> { return caster.position().add(3, -.04, 3); }
            case "g2_yunsheng_mb" -> { return ally.position().add(1, -.04, 0); }
            case "g1_tianxing_n1" -> { return target.add(1, -.04, 0); }
            default -> {
                if (skill.needsPoint()) return target.add(skill.requiresStandingPoint() ? 1 : 0, -.04, 0);
                return target.add(0, 1.1, 0);
            }
        }
    }

    private void basic(int tick) {
        face(sample.add(0, 1.1, 0));
        caster.pollInputFailure();
        if (setup.role() == CharacterType.QINUO) {
            if (QinuoWindows.pressureInput(caster, 5)) record(tick, "basic", true);
            return;
        }
        if (setup.role() == CharacterType.HUZUO) {
            if (TwinChecks.pressureInput(caster, 5)) record(tick, "basic", true);
            return;
        }
        if (setup.role() == CharacterType.LUOXIA) {
            if (LuoxiaBow.drawing(caster)) {
                if (sweetSince < 0 && LuoxiaBow.inSweetSpot(caster)) sweetSince = tick;
                if (sweetSince < 0 && tick - press < 30) return;
                if (setup.profile().equals("late") && sweetSince >= 0 && tick - sweetSince < 8) return;
                boolean sweet = LuoxiaBow.inSweetSpot(caster);
                LuoxiaBow.input(caster, LuoxiaBow.RELEASE);
                record(tick, "bow_release", !LuoxiaBow.drawing(caster));
                if (sweet && !LuoxiaBow.drawing(caster)) sweetReleases++;
                renock = tick + 4;
            } else if (tick >= renock) {
                LuoxiaBow.input(caster, LuoxiaBow.PRESS);
                record(tick, "bow_press", LuoxiaBow.drawing(caster));
                press = tick;
                sweetSince = -1;
            }
        } else if (setup.role() == CharacterType.YIKE) {
            if (YikeBasicAttack.remaining(caster) > 0) return;
            BasicAttackSystem.tryAttack(caster, -1);
            record(tick, "basic", YikeBasicAttack.remaining(caster) > 0);
        } else if (MagicBullet.isMage(caster)) {
            if (MagicBullet.remaining(caster) > 0) return;
            MagicBullet.tryFire(caster, caster.getMainHandItem());
            record(tick, "basic", MagicBullet.remaining(caster) > 0);
        } else {
            // A dash may carry the actor through the target. Close that gap on foot after
            // the opener, at the actual purchased speed, without moving the opponent.
            double reach = switch (setup.role()) {
                case CENDU -> 6.8;
                case JIE -> data.getBuff("jie_crescent") > 0 ? 4.5 : 3.5;
                default -> 3.0;
            };
            double distance = setup.strafe() ? sample.distanceTo(caster.position()) : caster.distanceTo(enemy);
            if (distance > reach - .6) {
                caster.motion().submitMove(new AiMotionController.MoveInput(1, 0, false, false, false),
                        caster.level().getGameTime());
            }
            if (distance > reach) return;
            if (setup.role() == CharacterType.JIE) {
                if (BasicAttackSystem.cooldownRemaining(caster) > 0) return;
                BasicAttackSystem.tryAttack(caster, -1);
                record(tick, "basic", BasicAttackSystem.cooldownRemaining(caster) > 0);
            } else if (caster.getAttackStrengthScale(.5f) >= 1) {
                record(tick, "basic", VanillaMeleeAttack.tryAuthoritativeMelee(caster));
            }
        }
        nextInput = tick + 3;
    }

    private void record(int tick, String action, boolean started) {
        var failure = caster.pollInputFailure();
        inputs.add(new Input(tick, action, failure != null ? failure.name() : started ? "started" : "unconfirmed"));
    }

    private void face(Vec3 at) {
        Vec3 delta = at.subtract(caster.getEyePosition());
        caster.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        caster.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }
}
