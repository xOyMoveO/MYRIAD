package com.myriad.game.lane;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.combat.LastHitEstimate;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.network.payload.EnemyHealthPayload.*;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Only observer-visible facts leave the server. Never send individual skill counters. */
final class OverheadSamples {
    private OverheadSamples() {}

    static Entry hero(ServerPlayer viewer, ServerPlayer target, boolean ally, Controls controls) {
        var data = PlayerDataProvider.get(target);
        boolean selected = FirstGroupSkills.active(data.getCharacterId());
        boolean heat = "fenjue".equals(data.getCharacterId());
        double max = selected ? target.getAttributeValue(ModAttributes.MAX_MANA) : 0;
        Resource resource = heat ? (FurnaceHeat.isOverheated(target) ? Resource.OVERHEAT : Resource.HEAT)
                : max > 0 ? Resource.MANA : Resource.NONE;
        int percent = heat ? FurnaceHeat.heat(target) : max > 0 ? (int)Math.round(data.getMana() * 100 / max) : 0;
        int flags = target.getAbilities().invulnerable || target.isPermanentlyInvulnerable()
                ? EnemyHealthPayload.IMMUNE : 0;
        if (ChixiaoValor.isChixiao(target)) {
            flags |= EnemyHealthPayload.inlayFlags(ChixiaoValor.inlaySegments(ChixiaoValor.valor(target)));
        }
        if (heat && FurnaceHeat.isLockedRed(target)) flags |= EnemyHealthPayload.LOCKED_RED;
        // Only flag genuine dimension/load protection. A normal hero return grants no extra immunity.
        if (target.isChangingDimension() || target.connection != null && !target.connection.hasClientLoaded())
            flags |= EnemyHealthPayload.PROTECTED;
        if (!target.isPickable() || viewer != target && !TrainingGround.mayInteract(viewer, target))
            flags |= EnemyHealthPayload.UNTARGETABLE;
        return new Entry(target.getId(), target.getUUID(), target.getHealth(), data.getModMaxHealth(),
                ally, ModShieldSystem.displayValue(target), controls, Kind.HERO, selected ? data.getLevel() : 0,
                resource, Math.clamp(percent, 0, 100), flags);
    }

    static void nearby(ServerPlayer viewer, List<Entry> bars) {
        ServerPlayer eye = HeroRespawnSystem.isWaiting(viewer) ? HeroRespawnSystem.followedAlly(viewer) : viewer;
        if (eye == null || eye.isSpectator() || !eye.isAlive() || eye.level() != viewer.level()) return;
        var data = PlayerDataProvider.get(eye);
        for (var unit : eye.level().getEntitiesOfClass(LivingEntity.class, eye.getBoundingBox().inflate(40),
                e -> e.isAlive() && (e instanceof LaneMinionEntity || e instanceof DefenseTowerEntity && LaneSystem.isManaged(e) || MonsterManager.isMonster(e)
                        || JiarenManager.isJiaren(e.getUUID())))) {
            var type = MonsterManager.typeOf(unit);
            Kind kind = unit instanceof DefenseTowerEntity
                    ? (unit.getType() == com.myriad.registry.ModEntities.BASE_CRYSTAL.get() ? Kind.CRYSTAL : Kind.TOWER)
                    : unit instanceof LaneMinionEntity ? Kind.MINION : type == null ? Kind.DUMMY
                    : type.isLargeBoss() ? Kind.BOSS : Kind.MONSTER;
            if (kind == Kind.DUMMY && !JiarenManager.mayEdit(eye, unit)) continue;
            // Towers and crystals sit on raised plinths. Test the exposed structure,
            // not a second ray through the plinth to its foot. Keep personal LOS mandatory.
            var sample = unit instanceof DefenseTowerEntity && VisionSystem.tactical(eye)
                    ? unit.getEyePosition() : unit.position();
            if (!kind.visible(eye.distanceToSqr(unit)) || unit.isInvisibleTo(eye)
                    || !eye.hasLineOfSight(unit) || !VisionSystem.canSeePosition(eye, sample)) continue;
            boolean ally = false;
            float hp, max;
            int flags = 0;
            if (kind == Kind.MINION || kind.building()) {
                ally = data.getFaction() != null && data.getFaction() == LaneSystem.factionOf(unit);
                hp = LaneSystem.health(unit);
                max = LaneSystem.maxHealth(unit);
                if (kind == Kind.MINION && !ally && eye == viewer && data.getFaction() != null && FirstGroupSkills.active(data.getCharacterId())
                        && hp > 0 && hp <= LastHitEstimate.damage(eye, unit)) flags = EnemyHealthPayload.LAST_HIT;
            } else if (kind == Kind.DUMMY) {
                hp = JiarenManager.hp(unit.getUUID());
                max = JiarenManager.MAX_HP;
                ally = JiarenManager.isFriendlyDummy(eye, unit);
            } else {
                hp = MonsterManager.modHealth(unit);
                max = MonsterManager.modMaxHealth(unit);
            }
            if (hp > 0 && max > 0) bars.add(new Entry(unit.getId(), unit.getUUID(), hp, max, ally,
                    0, Controls.NONE, kind, 0, Resource.NONE, 0, flags));
        }
    }
}
