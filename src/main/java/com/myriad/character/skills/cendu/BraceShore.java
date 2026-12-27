package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import java.util.List;

public final class BraceShore extends CenduSkill {
    public static final int SHIELD_TICKS = 30;
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 45, 17, .25f);

    BraceShore(Definition definition) { super(definition); }
    @Override public List<SupportAmount> supportAmounts() { return List.of(SHIELD); }
    public static final float BASIC_SCALE=.60f, SHOCK_SLOW=.20f;
    public static final int SHOCK_INTERVAL=80, SHOCK_DURATION=15;
    public static final double SHOCK_RADIUS=2.5;

    @Override public void release(Cast c) { grant(c,1); }

    void grant(Cast c,float scale) {
        var band=c.memory("bands");
        if (scale>1) band.until=c.now()+SHIELD_TICKS;
        c.shield(c.player,SHIELD.value(c)*scale,SHIELD_TICKS,()->{}, source -> {
            boolean broken=!c.ownShield(c.player);
            if (broken) { band.until=0; c.buff("g1_cendu_shield",0); }
            CenduVfx.shieldHit(c,broken);
            if (broken) com.myriad.combat.DamageContext.playedShieldBreak(c.player);
            if (!broken || source==null || !(source.getEntity() instanceof net.minecraft.server.level.ServerPlayer enemy)
                    || !com.myriad.combat.SkillTargets.hostile(c.player,enemy) || !CenduTideCrests.shockReady(c)) return;
            for (var target:c.enemies(c.player.position(),SHOCK_RADIUS))
                if (target.distanceToSqr(c.player)<=SHOCK_RADIUS*SHOCK_RADIUS) c.slow(target,SHOCK_SLOW,SHOCK_DURATION);
            CenduVfx.perfectLine(c,c.forward(1),SHOCK_RADIUS);
        });
        c.buff("g1_cendu_shield",SHIELD_TICKS);
        int serial=++band.count;
        c.whileActive(SHIELD_TICKS,age -> {
            if (serial!=band.count || !c.ownShield(c.player)) return false;
            if (age%4==0) com.myriad.character.ability.AbilityVisuals.following(c,
                    com.myriad.character.ability.AbilityVfxGeometry.SHIELD,c.player,.65,c.now()<band.until?3:2,5);
            return true;
        });
    }

    void grantEmpowered(Cast c) {
        grant(c,CenduTideCrests.PB_EMPOWERED_SHIELD_SCALE);
    }
}
