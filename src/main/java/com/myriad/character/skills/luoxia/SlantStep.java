package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.InputFailure;
import java.util.Map;
import net.minecraft.sounds.SoundEvents;

final class SlantStep extends LuoxiaSkill {
    static final double SLIDE_RANGE = 4.5;
    static final int HASTE_TICKS = 40;

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("slide_blocks", SLIDE_RANGE, "haste_ratio", hasteBonus(rank),
                "haste_ticks", HASTE_TICKS, "instant_sweet_ticks", LuoxiaBow.INSTANT_SWEET_TICKS);
    }

    SlantStep(Definition definition) { super(definition); }

    static float hasteBonus(int rank) {
        return .12f + .025f * (Math.clamp(rank, 1, 5) - 1);
    }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && c.data.getBuff("g1_root") <= 0; }
    @Override public InputFailure releaseRejection(Cast c) {
        return c.data.getBuff("g1_root") > 0 ? InputFailure.ROOT : super.releaseRejection(c);
    }
    @Override public void dashPose(Cast c, DashPose event, net.minecraft.world.phys.Vec3 direction) {
        boolean ended = event == DashPose.CANCEL || event == DashPose.FINISH;
        LuoxiaBowPose.skill(c, com.myriad.network.payload.LuoxiaBowPosePayload.Phase.STEP, ended ? 1 : 0, direction.normalize());
    }
    @Override public void release(Cast c) {
        var movement = c.player.getLastClientMoveIntent().multiply(1, 0, 1);
        var forward = c.forward(1);
        var direction = movement.lengthSqr() < .01 ? forward.scale(-1) : movement.normalize();
        var last = new net.minecraft.world.phys.Vec3[]{c.player.position()};
        LuoxiaVfx.sound(c.player, SoundEvents.PLAYER_ATTACK_SWEEP, .38f, 1.42f);
        c.actionDash(direction.scale(SLIDE_RANGE), Math.max(4, 8 - c.rank / 2), .05,
                (t, first) -> {}, () -> {
                    LuoxiaVfx.step(c, last[0], c.player.position());
                    if (!AbilityRuntime.controlled(c.player)) {
                        c.haste(hasteBonus(c.rank), HASTE_TICKS);
                        c.data.setBuff("g1_luoxia_step_haste", HASTE_TICKS);
                        LuoxiaBow.grantInstantSweetSpot(c.player, LuoxiaBow.INSTANT_SWEET_TICKS);
                    }
                }, false, false);
        c.whileActive(45, age -> {
            var now = c.player.position();
            LuoxiaVfx.step(c, last[0], now);
            last[0] = now;
            return com.myriad.character.ability.AbilityRuntime.moving(c.player);
        });
    }
}
