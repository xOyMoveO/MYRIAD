package com.myriad.game.ai.engine;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignals;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Builds seat-filtered {@link AiObservation} instances using the exact same visibility, fog-of-war,
 * bush, stealth, true-sight, tower-lock, and camp-timer rules that human players receive.
 */
public final class AiPerceptionBuilder {
    private static final double HAZARD_SCAN_RADIUS = 18.0;

    private AiPerceptionBuilder() {}

    public static AiObservation observe(ServerLevel level, AiHeroPlayer self, MatchSeat seat, long now) {
        MinecraftServer server = level.getServer();
        GameManager gm = GameManager.get();
        Faction myFaction = seat.faction();
        PlayerData selfData = PlayerDataProvider.get(self);
        String myCharId = selfData == null || selfData.getCharacterId() == null ? seat.lockedCharacterId() : selfData.getCharacterId();
        CharacterType myType = CharacterType.byId(myCharId);

        int[] cds = new int[5];
        int[] lvls = new int[5];
        if (selfData != null && myType != null) {
            for (int slot = 0; slot < 5; slot++) {
                Skill skill = FirstGroupSkills.resolve(myType, slot, selfData.getSkillLevels());
                if (skill != null) {
                    lvls[slot] = selfData.getSkillLevels().getOrDefault(skill.getId(), 0);
                    cds[slot] = selfData.getCooldown(skill.getId());
                }
            }
        }

        BlockPos ownFountainPos = LaneSystem.fountainPoint(myFaction);
        BlockPos enemyFountainPos = LaneSystem.fountainPoint(opposite(myFaction));
        BlockPos ownCrystalPos = LaneSystem.crystalPoint(myFaction);
        BlockPos enemyCrystalPos = LaneSystem.crystalPoint(opposite(myFaction));
        Vec3 ownFountain = ownFountainPos == null ? self.position() : Vec3.atBottomCenterOf(ownFountainPos);
        Vec3 enemyFountain = enemyFountainPos == null ? self.position() : Vec3.atBottomCenterOf(enemyFountainPos);
        Vec3 ownCrystal = ownCrystalPos == null ? ownFountain : Vec3.atBottomCenterOf(ownCrystalPos);
        Vec3 enemyCrystal = enemyCrystalPos == null ? enemyFountain : Vec3.atBottomCenterOf(enemyCrystalPos);

        boolean inOwnFountain = self.position().distanceToSqr(ownFountain) <= 81.0;
        var selfCtrl = ControlStatusSystem.controls(self);
        var selfState = new AiObservation.SelfState(
                self.getUUID(),
                myFaction,
                myCharId == null ? "" : myCharId,
                AiHeroPool.roleOf(myType),
                self.position(),
                self.getEyePosition(),
                self.getDeltaMovement(),
                self.getYRot(),
                self.getXRot(),
                self.getHealth(),
                self.getMaxHealth(),
                ModShieldSystem.value(self),
                selfData == null ? 0f : selfData.getMana(),
                (float) Math.max(1.0, self.getAttributeValue(ModAttributes.MAX_MANA)),
                selfData == null ? 1 : selfData.getLevel(),
                selfData == null ? 0 : selfData.getGold(),
                selfData == null ? 0 : selfData.getSkillPoints(),
                self.isAlive() && !HeroRespawnSystem.isWaiting(self),
                inOwnFountain,
                VisionSystem.brushAt(self.position()),
                selfCtrl.stun() > 0,
                selfCtrl.silence() > 0,
                selfCtrl.root() > 0,
                self.motion().isDashing(),
                AbilityRuntime.channeling(self),
                TacticalSupplySystem.hasActiveTrueSight(self),
                hasItem(self, ModItems.BLOOD_PILL.get()),
                hasItem(self, ModItems.MANA_PILL.get()),
                hasItem(self, ModItems.SCOUT_TOTEM.get()),
                hasItem(self, ModItems.TRUE_SIGHT_CHARM.get()),
                hasItem(self, ModItems.SPIRIT_SNARE.get()),
                cds,
                lvls);

        // 1. Objectives (towers/crystals globally known; enemy minions filtered by VisionSystem.canSeePosition).
        List<AiObservation.ObjectiveView> objectives = new ArrayList<>();
        List<AiObservation.ObjectiveView> enemyTowers = new ArrayList<>();
        for (var unit : LaneSystem.activeUnitSnapshots()) {
            boolean globalObj = "TOWER".equals(unit.kind()) || "CRYSTAL".equals(unit.kind());
            boolean allyObj = unit.faction() == myFaction;
            if (!globalObj && !allyObj && !VisionSystem.canSeePosition(self, unit.pos())) {
                continue;
            }
            var view = new AiObservation.ObjectiveView(
                    unit.id(), unit.kind(), unit.faction(), unit.tier(), unit.pos(),
                    unit.health(), unit.maxHealth(), unit.towerLockTarget(), unit.towerRange());
            objectives.add(view);
            if (view.isTower() && view.faction() != myFaction) {
                enemyTowers.add(view);
            }
        }

        // 2. Allies (team-shared info) & visible enemies (strictly VisionSystem.canSee + stealth check!).
        List<AiObservation.AllyHeroView> allies = new ArrayList<>();
        List<AiObservation.EnemyHeroView> visibleEnemies = new ArrayList<>();
        boolean enemyHasStealth = false;
        boolean enemyHasShield = false;
        int aliveEnemyCount = 0;
        int minEnemyRespawn = Integer.MAX_VALUE;

        for (MatchSeat otherSeat : AiMatchRuntime.seats()) {
            if (otherSeat.playerId().equals(self.getUUID())) continue;
            CharacterType otherType = CharacterType.byId(otherSeat.lockedCharacterId());
            if (otherSeat.faction() != myFaction) {
                if (AiHeroPool.isStealthHero(otherType)) enemyHasStealth = true;
                if (AiHeroPool.isShieldHeavyHero(otherType)) enemyHasShield = true;
            }
            ServerPlayer other = AiMatchRuntime.resolveHero(server, otherSeat.playerId());
            long respawnDeadline = HeroRespawnSystem.deadline(otherSeat.playerId());
            int respawnRem = respawnDeadline > now ? (int) (respawnDeadline - now) : 0;
            boolean otherAlive = other != null && other.isAlive() && !other.isSpectator() && respawnRem <= 0;

            if (otherSeat.faction() == myFaction) {
                Vec3 pos = other == null ? ownFountain : other.position();
                Vec3 vel = other == null ? Vec3.ZERO : other.getDeltaMovement();
                boolean underEnemyTower = otherAlive && isUnderAnyTower(pos, enemyTowers);
                allies.add(new AiObservation.AllyHeroView(
                        otherSeat.playerId(),
                        otherSeat.lockedCharacterId(),
                        AiHeroPool.roleOf(otherType),
                        pos,
                        vel,
                        other == null ? 0f : other.getHealth(),
                        other == null ? 100f : other.getMaxHealth(),
                        other == null ? 0f : ModShieldSystem.value(other),
                        otherAlive,
                        respawnRem,
                        other != null && ControlStatusSystem.controls(other).active(),
                        underEnemyTower));
            } else {
                if (otherAlive) {
                    aliveEnemyCount++;
                } else if (respawnRem > 0) {
                    minEnemyRespawn = Math.min(minEnemyRespawn, respawnRem);
                }
                if (otherAlive && other.level() == level && isFairlyVisibleEnemy(self, other, myFaction)) {
                    visibleEnemies.add(new AiObservation.EnemyHeroView(
                            otherSeat.playerId(),
                            otherSeat.lockedCharacterId(),
                            AiHeroPool.roleOf(otherType),
                            other.position(),
                            other.getDeltaMovement(),
                            other.getYRot(),
                            other.getHealth(),
                            other.getMaxHealth(),
                            ModShieldSystem.value(other),
                            ControlStatusSystem.controls(other).stun() > 0 || ControlStatusSystem.controls(other).root() > 0,
                            AiHeroPool.isStealthHero(otherType),
                            VisionSystem.brushAt(other.position()),
                            now));
                }
            }
        }
        if (minEnemyRespawn == Integer.MAX_VALUE) minEnemyRespawn = 0;

        // 3. Camps (human-equivalent team vision + known fixed crab respawn timers).
        List<AiObservation.CampView> camps = new ArrayList<>();
        for (var c : MonsterManager.campSnapshotsFor(level, myFaction)) {
            camps.add(new AiObservation.CampView(
                    c.entityId(), c.spawnPointId(), c.typeId(), c.riftCrab(),
                    c.pos(), c.alive(), c.health(), c.maxHealth(), c.respawnAtTick()));
        }

        // 4. Visible ice barriers (only within fair vision — never pre-knows out-of-sight barriers).
        List<AiObservation.BarrierView> barriers = new ArrayList<>();
        for (MatchSeat s : AiMatchRuntime.seats()) {
            ServerPlayer owner = AiMatchRuntime.resolveHero(server, s.playerId());
            if (owner == null) continue;
            boolean friendly = s.faction() == myFaction;
            for (var b : IceBarriers.activeBarriers(owner)) {
                if (friendly || VisionSystem.canSeePosition(self, b.center)) {
                    barriers.add(new AiObservation.BarrierView(
                            b.id, friendly, b.center, b.forward, 2.5, 0.75, b.remainingTicks(now)));
                }
            }
        }

        // 5. Nearby visible enemy projectiles (coarse hazard direction only; never exposes hidden caster coords).
        List<AiObservation.HazardView> hazards = new ArrayList<>();
        AABB scanBox = self.getBoundingBox().inflate(HAZARD_SCAN_RADIUS);
        for (Projectile proj : level.getEntitiesOfClass(Projectile.class, scanBox)) {
            if (!proj.isAlive()) continue;
            var owner = proj.getOwner();
            if (owner instanceof ServerPlayer sp && gm != null && gm.factionOf(sp) == myFaction) continue;
            if (!VisionSystem.canSeePosition(self, proj.position())) continue;
            Vec3 v = proj.getDeltaMovement();
            Vec3 dir = v.horizontalDistanceSqr() > 1.0E-5 ? v.normalize() : Vec3.ZERO;
            hazards.add(new AiObservation.HazardView(proj.position(), dir, 1.4, now));
            if (hazards.size() >= 6) break;
        }

        // 6. Same-faction active team signals.
        List<AiObservation.SignalView> signals = new ArrayList<>();
        for (var sig : TeamSignals.activeSignalsFor(myFaction, level)) {
            if (!TeamSignalKind.valid(sig.kind())) continue;
            signals.add(new AiObservation.SignalView(
                    sig.serial(), sig.sender(), TeamSignalKind.values()[sig.kind()],
                    sig.position(), sig.remaining(), now));
        }

        // 7. Dynamic real-map lane waypoints (reads actual Cherry Flat or Cherry Compact layout).
        List<Vec3> waypoints = LaneSystem.orderedPath(LaneSystem.Lane.MID, myFaction).stream()
                .map(Vec3::atBottomCenterOf)
                .toList();
        long elapsed = gm == null ? 0L : Math.max(0L, gm.getMatchElapsedTicks(now));
        var arena = new AiObservation.ArenaContext(
                elapsed,
                GameManager.combatTempo(),
                ownFountain,
                enemyFountain,
                ownCrystal,
                enemyCrystal,
                waypoints,
                enemyHasStealth,
                enemyHasShield,
                false,
                aliveEnemyCount,
                minEnemyRespawn);

        return new AiObservation(now, selfState, List.copyOf(allies), List.copyOf(visibleEnemies),
                List.copyOf(objectives), List.copyOf(camps), List.copyOf(barriers),
                List.copyOf(hazards), List.copyOf(signals), arena);
    }

    /** Exact human-parity visibility check including fog-of-war, brush, stealth, and true sight. */
    private static boolean isFairlyVisibleEnemy(AiHeroPlayer viewer, ServerPlayer enemy, Faction myFaction) {
        if (!VisionSystem.canSee(viewer, enemy)) return false;
        if (enemy.isInvisible() || enemy.hasEffect(MobEffects.INVISIBILITY)) {
            if (enemy.isCurrentlyGlowing()) return true;
            if (TacticalSupplySystem.hasActiveTrueSight(viewer)
                    && viewer.distanceToSqr(enemy) <= TacticalSupplySystem.trueSightRadiusSqr()) {
                return true;
            }
            // Check surviving teammates' true sight aura (shared team visibility).
            GameManager gm = GameManager.get();
            for (ServerPlayer ally : viewer.level().players()) {
                if (ally == viewer || gm == null || gm.factionOf(ally) != myFaction) continue;
                if (ally.isAlive() && !ally.isSpectator()
                        && TacticalSupplySystem.hasActiveTrueSight(ally)
                        && ally.distanceToSqr(enemy) <= TacticalSupplySystem.trueSightRadiusSqr()) {
                    return true;
                }
            }
            return false;
        }
        return true;
    }

    private static boolean isUnderAnyTower(Vec3 pos, List<AiObservation.ObjectiveView> towers) {
        for (var t : towers) {
            double r = t.towerRange() > 0 ? t.towerRange() : 10.5;
            if (pos.distanceToSqr(t.pos()) <= r * r) return true;
        }
        return false;
    }

    private static boolean hasItem(ServerPlayer player, Item item) {
        if (player == null || item == null) return false;
        return player.getInventory().countItem(item) > 0;
    }

    private static Faction opposite(Faction f) {
        return f == Faction.GUARDIAN ? Faction.DESTRUCTION : Faction.GUARDIAN;
    }
}
