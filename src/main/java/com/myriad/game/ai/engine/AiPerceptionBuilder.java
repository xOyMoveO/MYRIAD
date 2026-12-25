package com.myriad.game.ai.engine;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.RecallSystem;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Builds seat-tailored {@link AiObservation} snapshots:
 * - {@link AiDifficulty#EASY}: fair human-equivalent visibility & basic projectiles.
 * - {@link AiDifficulty#NORMAL}: adds full {@link AbilityRuntime#trackedProjectiles} hazard tracking,
 *   full camp/crab awareness (matching human map memory), and tactical cooldown/windup reads on visible enemies.
 * - {@link AiDifficulty#HARD}: adds privileged server-side omniscient tactical intel (enemy positions,
 *   cooldowns, escape/ult readiness, bow draws, cast windups, recalls, and camp/crab steals across the map)
 *   so Hard AI delivers genuine, challenging MOBA decision-making.
 */
public final class AiPerceptionBuilder {
    private static final double HAZARD_SCAN_RADIUS = 22.0;

    private AiPerceptionBuilder() {}

    public static AiObservation observe(ServerLevel level, AiHeroPlayer self, MatchSeat seat, long now) {
        MinecraftServer server = level.getServer();
        GameManager gm = GameManager.get();
        Faction myFaction = seat.faction();
        AiDifficulty difficulty = seat.difficulty() == null ? AiDifficulty.NORMAL : seat.difficulty();
        boolean privilegedFull = difficulty == AiDifficulty.HARD;
        boolean tacticalCombatIntel = difficulty != AiDifficulty.EASY;

        PlayerData selfData = PlayerDataProvider.get(self);
        String myCharId = selfData == null || selfData.getCharacterId() == null
                ? seat.lockedCharacterId() : selfData.getCharacterId();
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

        boolean inOwnFountain = com.myriad.game.BaseRules.canBuySupplies(self);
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

        // 1. Camps FIRST (NORMAL & HARD know all live camps/crab across the map; EASY sees team-visible + crab).
        List<AiObservation.CampView> camps = new ArrayList<>();
        Vec3 liveCrabPos = null;
        Faction campFilter = tacticalCombatIntel ? null : myFaction;
        for (var c : MonsterManager.campSnapshotsFor(level, campFilter)) {
            var cv = new AiObservation.CampView(
                    c.entityId(), c.spawnPointId(), c.typeId(), c.riftCrab(),
                    c.pos(), c.alive(), c.health(), c.maxHealth(), c.respawnAtTick());
            camps.add(cv);
            if (cv.riftCrab() && cv.alive()) liveCrabPos = cv.pos();
        }

        // 2. Objectives (towers/crystals globally known; HARD also sees lane waves globally for tempo planning).
        List<AiObservation.ObjectiveView> objectives = new ArrayList<>();
        List<AiObservation.ObjectiveView> enemyTowers = new ArrayList<>();
        for (var unit : LaneSystem.activeUnitSnapshots()) {
            boolean globalObj = "TOWER".equals(unit.kind()) || "CRYSTAL".equals(unit.kind());
            boolean allyObj = unit.faction() == myFaction;
            if (!globalObj && !allyObj && !privilegedFull && !VisionSystem.canSeePosition(self, unit.pos())) {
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

        // 3. Allies & enemies (plus privileged server-side enemy tactical intel for HARD / visible NORMAL!).
        List<AiObservation.AllyHeroView> allies = new ArrayList<>();
        List<AiObservation.EnemyHeroView> visibleEnemies = new ArrayList<>();
        List<AiObservation.EnemyIntelView> privilegedIntel = new ArrayList<>();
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
                if (otherAlive && other.level() == level) {
                    boolean fairlyVisible = isFairlyVisibleEnemy(self, other, myFaction);
                    boolean isStealthedInvisible = (other.isInvisible() || other.hasEffect(MobEffects.INVISIBILITY))
                            && !fairlyVisible;
                    // HARD gets omniscient awareness of non-stealthed enemies (even behind walls / outside 40b fog!)
                    // while respecting true-stealth counterplay (Yingxiao stealth still requires true sight to target directly!).
                    boolean addVisible = fairlyVisible || (privilegedFull && !isStealthedInvisible);
                    if (addVisible) {
                        boolean los = hasClearLineOfSight(level, self, other.position());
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
                                ControlStatusSystem.controls(other).stun() > 0
                                        || ControlStatusSystem.controls(other).root() > 0,
                                AiHeroPool.isStealthHero(otherType),
                                VisionSystem.brushAt(other.position()),
                                now,
                                los));
                    }
                    if (privilegedFull || (tacticalCombatIntel && fairlyVisible)) {
                        privilegedIntel.add(buildEnemyIntel(
                                self, other, otherSeat, otherType, fairlyVisible, liveCrabPos, camps));
                    }
                }
            }
        }
        if (minEnemyRespawn == Integer.MAX_VALUE) minEnemyRespawn = 0;

        // 4. Visible ice barriers (HARD sees all active enemy barriers for instant routing/wall-play).
        List<AiObservation.BarrierView> barriers = new ArrayList<>();
        for (MatchSeat s : AiMatchRuntime.seats()) {
            ServerPlayer owner = AiMatchRuntime.resolveHero(server, s.playerId());
            if (owner == null) continue;
            boolean friendly = s.faction() == myFaction;
            for (var b : IceBarriers.activeBarriers(owner)) {
                if (friendly || privilegedFull || VisionSystem.canSeePosition(self, b.center)) {
                    double halfW = b.kind == IceBarriers.KindType.BASTION ? 4.2 : 2.6;
                    barriers.add(new AiObservation.BarrierView(
                            b.id, friendly, b.center, b.forward, halfW, 0.65, b.remainingTicks(now)));
                }
            }
        }

        // 5. Real incoming MYRIAD custom projectiles (AbilityRuntime.trackedProjectiles: Luoxia arrows,
        // MagicBullet, IceCones, GlacierLance, ThunderArc/Slash, RendingWave, BriarSeed!) + vanilla projectiles!
        List<AiObservation.HazardView> hazards = collectIncomingHazards(level, self, myFaction, gm, now, privilegedFull);

        // 6. Same-faction active team signals.
        List<AiObservation.SignalView> signals = new ArrayList<>();
        for (var sig : TeamSignals.activeSignalsFor(myFaction, level)) {
            if (!TeamSignalKind.valid(sig.kind())) continue;
            signals.add(new AiObservation.SignalView(
                    sig.serial(), sig.sender(), TeamSignalKind.values()[sig.kind()],
                    sig.position(), sig.remaining(), now));
        }

        // 7. Dynamic real-map lane waypoints & Rift Siege buff status.
        List<Vec3> waypoints = LaneSystem.orderedPath(LaneSystem.Lane.MID, myFaction).stream()
                .map(Vec3::atBottomCenterOf)
                .toList();
        long elapsed = gm == null ? 0L : Math.max(0L, gm.getMatchElapsedTicks(now));
        boolean hasRiftSiege = selfData != null && selfData.getRiftSiegeUntil() > now;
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
                hasRiftSiege,
                aliveEnemyCount,
                minEnemyRespawn);

        return new AiObservation(now, selfState, List.copyOf(allies), List.copyOf(visibleEnemies),
                List.copyOf(objectives), List.copyOf(camps), List.copyOf(barriers),
                List.copyOf(hazards), List.copyOf(signals), arena, List.copyOf(privilegedIntel));
    }

    /**
     * Exact 3D collider raycast from shooter's eye to target chest/head so ranged AIs never waste
     * arrows, magic bullets, or linear dashes firing blindly into hills, pillars, or walls.
     */
    public static boolean hasClearLineOfSight(ServerLevel level, Entity viewer, Vec3 targetFeetPos) {
        if (level == null || viewer == null || targetFeetPos == null) return true;
        Vec3 eye = viewer.getEyePosition();
        Vec3 chest = targetFeetPos.add(0, 1.05, 0);
        if (eye.distanceToSqr(chest) <= 2.25) return true;
        var hitChest = level.clip(new ClipContext(eye, chest, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer));
        if (hitChest.getType() == HitResult.Type.MISS) return true;
        Vec3 head = targetFeetPos.add(0, 1.50, 0);
        var hitHead = level.clip(new ClipContext(eye, head, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer));
        return hitHead.getType() == HitResult.Type.MISS;
    }

    private static AiObservation.EnemyIntelView buildEnemyIntel(
            AiHeroPlayer self,
            ServerPlayer enemy,
            MatchSeat enemySeat,
            CharacterType enemyType,
            boolean visibleToTeam,
            Vec3 liveCrabPos,
            List<AiObservation.CampView> camps) {
        PlayerData ed = PlayerDataProvider.get(enemy);
        int level = ed == null ? 1 : ed.getLevel();
        int totalAttrs = 0;
        if (ed != null) {
            for (String key : FirstGroupGrowth.ATTRIBUTES) {
                totalAttrs += ed.firstGroupAttribute(key);
            }
        }
        int escapeSlot = enemyType == CharacterType.TIANXING ? 0 : 1;
        int escapeCd = skillCooldownOf(ed, enemyType, escapeSlot);
        boolean escapeLearned = skillLevelOf(ed, enemyType, escapeSlot) > 0;
        int ultCd = skillCooldownOf(ed, enemyType, 3);
        boolean ultLearned = skillLevelOf(ed, enemyType, 3) > 0;

        Vec3 enemyPos = enemy.position();
        Vec3 toSelf = self.position().subtract(enemyPos).multiply(1, 0, 1);
        boolean facingSelf = false;
        if (toSelf.lengthSqr() > 1.0E-4 && toSelf.lengthSqr() <= 625.0) {
            Vec3 enemyLook = enemy.getLookAngle().multiply(1, 0, 1);
            if (enemyLook.lengthSqr() > 1.0E-4) {
                double dot = enemyLook.normalize().dot(toSelf.normalize());
                facingSelf = dot >= 0.86; // within ~30 deg
            }
        }

        boolean nearCrab = liveCrabPos != null && enemyPos.distanceToSqr(liveCrabPos) <= 256.0;
        boolean nearCamp = false;
        for (var c : camps) {
            if (c.alive() && !c.riftCrab() && enemyPos.distanceToSqr(c.pos()) <= 144.0) {
                nearCamp = true;
                break;
            }
        }

        float hp = enemy.getHealth();
        float maxHp = Math.max(1f, enemy.getMaxHealth());
        float shield = ModShieldSystem.value(enemy);
        float hpFactor = Math.min(1.25f, (hp + shield) / maxHp);
        boolean ultReady = ultLearned && ultCd <= 0;
        float power = (1.0f + (level - 1) * 0.22f + totalAttrs * 0.14f) * (0.45f + 0.55f * hpFactor)
                * (ultReady ? 1.15f : 1.0f);

        return new AiObservation.EnemyIntelView(
                enemySeat.playerId(),
                enemySeat.lockedCharacterId(),
                AiHeroPool.roleOf(enemyType),
                enemyPos,
                enemy.getDeltaMovement(),
                enemy.getYRot(),
                hp,
                maxHp,
                shield,
                ed == null ? 0f : ed.getMana(),
                (float) Math.max(1.0, enemy.getAttributeValue(ModAttributes.MAX_MANA)),
                level,
                totalAttrs,
                true,
                visibleToTeam,
                ControlStatusSystem.controls(enemy).stun() > 0 || ControlStatusSystem.controls(enemy).root() > 0,
                AbilityRuntime.channeling(enemy),
                enemyType == CharacterType.LUOXIA && LuoxiaBow.drawing(enemy),
                RecallSystem.isChanneling(enemy),
                facingSelf,
                escapeLearned && escapeCd <= 0,
                ultReady,
                escapeCd,
                ultCd,
                nearCrab,
                nearCamp,
                power);
    }

    private static List<AiObservation.HazardView> collectIncomingHazards(
            ServerLevel level, AiHeroPlayer self, Faction myFaction, GameManager gm, long now, boolean privilegedFull) {
        List<AiObservation.HazardView> hazards = new ArrayList<>();
        Vec3 selfPos = self.position();
        double maxR2 = HAZARD_SCAN_RADIUS * HAZARD_SCAN_RADIUS;

        // 1. All custom MYRIAD skillshots, Luoxia arrows, and MagicBullets via AbilityRuntime.trackedProjectiles!
        for (var snap : AbilityRuntime.trackedProjectiles(level)) {
            if (snap.position() == null || snap.position().distanceToSqr(selfPos) > maxR2) continue;
            if (snap.owner() instanceof ServerPlayer sp) {
                if (sp == self) continue;
                if (gm != null && gm.factionOf(sp) == myFaction) continue;
            }
            if (!privilegedFull && !VisionSystem.canSeePosition(self, snap.position())) continue;
            Vec3 dir = snap.direction();
            if (dir == null || dir.horizontalDistanceSqr() < 1.0E-5) {
                Vec3 delta = snap.position().subtract(snap.prevPosition());
                dir = delta.horizontalDistanceSqr() > 1.0E-5 ? delta.normalize() : Vec3.ZERO;
            }
            if (dir.horizontalDistanceSqr() < 1.0E-5) continue;
            hazards.add(new AiObservation.HazardView(snap.position(), dir, 1.5, now));
            if (hazards.size() >= 10) return hazards;
        }

        // 2. Vanilla Projectile entities (fallback / synthetic tests).
        AABB scanBox = self.getBoundingBox().inflate(HAZARD_SCAN_RADIUS);
        for (Projectile proj : level.getEntitiesOfClass(Projectile.class, scanBox)) {
            if (!proj.isAlive()) continue;
            var owner = proj.getOwner();
            if (owner instanceof ServerPlayer sp && gm != null && gm.factionOf(sp) == myFaction) continue;
            if (!privilegedFull && !VisionSystem.canSeePosition(self, proj.position())) continue;
            Vec3 v = proj.getDeltaMovement();
            Vec3 dir = v.horizontalDistanceSqr() > 1.0E-5 ? v.normalize() : Vec3.ZERO;
            hazards.add(new AiObservation.HazardView(proj.position(), dir, 1.4, now));
            if (hazards.size() >= 12) break;
        }
        return hazards;
    }

    private static int skillCooldownOf(PlayerData data, CharacterType type, int slot) {
        if (data == null || type == null) return 0;
        Skill sk = FirstGroupSkills.resolve(type, slot, data.getSkillLevels());
        return sk == null ? 0 : data.getCooldown(sk.getId());
    }

    private static int skillLevelOf(PlayerData data, CharacterType type, int slot) {
        if (data == null || type == null) return 0;
        Skill sk = FirstGroupSkills.resolve(type, slot, data.getSkillLevels());
        return sk == null ? 0 : data.getSkillLevels().getOrDefault(sk.getId(), 0);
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
