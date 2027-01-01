package com.myriad.game.ai.engine;

import com.myriad.game.ai.MatchControl;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.character.skills.jie.JieState;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.qinuo.OrbitDevices;
import com.myriad.character.skills.qinuo.QinuoControls;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.character.skills.rivet.TowCable;
import com.myriad.character.skills.sulan.GaleThrustSkill;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.combat.LastHitEstimate;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation.OwnerHints;
import com.myriad.game.ai.engine.AiObservation.TwinQ;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.Duels;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignals;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Builds the public battlefield view before each seat's reaction delay. Difficulty changes how a
 * seat uses the information, never which opponents, camps or projectiles it can observe.
 */
public final class AiPerceptionBuilder {
    private static final double HAZARD_SCAN_RADIUS = 22.0;

    private AiPerceptionBuilder() {}

    public static AiObservation observe(ServerLevel level, ServerPlayer self, MatchSeat seat, long now) {
        MinecraftServer server = level.getServer();
        GameManager gm = GameManager.get();
        Faction myFaction = seat.faction();
        boolean tactical = VisionSystem.tactical(self);
        PlayerData selfData = PlayerDataProvider.get(self);
        boolean duel = Duels.participant(self.getUUID());
        Vec3 ownFountain = null, enemyFountain = null, ownCrystal = null, enemyCrystal = null;
        if (!duel) {
            BlockPos ownFountainPos = LaneSystem.fountainPoint(myFaction);
            BlockPos enemyFountainPos = LaneSystem.fountainPoint(opposite(myFaction));
            BlockPos ownCrystalPos = LaneSystem.crystalPoint(myFaction);
            BlockPos enemyCrystalPos = LaneSystem.crystalPoint(opposite(myFaction));
            ownFountain = ownFountainPos == null ? self.position() : Vec3.atBottomCenterOf(ownFountainPos);
            enemyFountain = enemyFountainPos == null ? self.position() : Vec3.atBottomCenterOf(enemyFountainPos);
            ownCrystal = ownCrystalPos == null ? ownFountain : Vec3.atBottomCenterOf(ownCrystalPos);
            enemyCrystal = enemyCrystalPos == null ? enemyFountain : Vec3.atBottomCenterOf(enemyCrystalPos);
        }
        var selfState = selfState(self, seat, selfData, duel ? DuelArena.center() : ownFountain, now);

        List<AiObservation.CampView> camps = new ArrayList<>();
        if (!duel) for (var c : MonsterManager.campSnapshotsFor(level, myFaction)) {
            // Only sample the synced animation of a personally visible, team-reported mob.
            // This frame passes through the same reaction buffer as the camp position.
            float progress = -1;
            if (c.alive() && c.entityId() != null && self.distanceToSqr(c.pos()) < 16 * 16
                    && level.getEntity(c.entityId()) instanceof com.myriad.game.arena.CherryRiftMonsterEntity mob
                    && self.hasLineOfSight(mob)) progress = mob.attackAnimationProgress(0);
            camps.add(new AiObservation.CampView(
                    c.entityId(), c.spawnPointId(), c.typeId(), c.riftCrab(),
                    c.pos(), c.alive(), c.health(), c.maxHealth(), c.respawnAtTick(),
                    MonsterManager.campMarker(c.spawnPointId(), c.pos()), progress));
        }

        List<AiObservation.ObjectiveView> objectives = duel ? List.of() : objectives(level, self, myFaction);
        List<AiObservation.AllyHeroView> allies = new ArrayList<>(2);
        List<AiObservation.EnemyHeroView> visibleEnemies = new ArrayList<>(3);
        List<AiObservation.EnemyCue> cues = new ArrayList<>(3);
        List<AiObservation.BarrierView> barriers = new ArrayList<>();
        List<Vec3> actors = List.of(), emplacements = List.of();
        boolean enemyHasStealth = false;
        boolean enemyHasShield = false;
        int aliveEnemyCount = 0;
        int minEnemyRespawn = Integer.MAX_VALUE;

        for (MatchSeat otherSeat : AiMatchRuntime.seats()) {
            boolean friendly = otherSeat.faction() == myFaction;
            ServerPlayer other = AiMatchRuntime.resolveHero(server, otherSeat.playerId());
            if (other != null && other.level() == level) {
                for (var b : IceBarriers.activeBarriers(other)) {
                    if (friendly || VisionSystem.seesObjective(level, myFaction, b.center.add(0, 0.5, 0))) {
                        double halfW = b.kind == IceBarriers.KindType.BASTION ? 4.2 : 2.6;
                        barriers.add(new AiObservation.BarrierView(
                                b.id, friendly, b.center, b.forward, halfW, 0.65, b.remainingTicks(now)));
                    }
                }
            }
            if (otherSeat.playerId().equals(self.getUUID())) continue;
            CharacterType otherType = CharacterType.byId(otherSeat.lockedCharacterId());
            long deadline = HeroRespawnSystem.deadline(otherSeat.playerId());
            int remaining = deadline > now ? (int) (deadline - now) : 0;
            boolean alive = other != null && other.level() == level && other.isAlive()
                    && !other.isSpectator() && remaining == 0;
            if (friendly) {
                Vec3 pos = other == null ? ownFountain : other.position();
                var controls = alive && EnemyHealthPayload.inRange(self.distanceToSqr(other))
                        ? ControlStatusSystem.controls(other) : EnemyHealthPayload.Controls.NONE;
                boolean visibleControls = controls.active() && self.hasLineOfSight(other);
                allies.add(new AiObservation.AllyHeroView(
                        otherSeat.playerId(), otherSeat.lockedCharacterId(), AiHeroPool.roleOf(otherType),
                        pos, other == null ? Vec3.ZERO : other.getDeltaMovement(),
                        other == null ? 0f : other.getHealth(), other == null ? 100f : other.getMaxHealth(),
                        other == null ? 0f : ModShieldSystem.displayValue(other), alive, remaining, visibleControls,
                        alive && underEnemyTower(pos, myFaction, objectives), other == null ? 1 : PlayerDataProvider.get(other).getLevel(),
                        visibleControls && (controls.stun() > 0 || controls.root() > 0)));
                continue;
            }

            // Team composition and respawn information are public on the scoreboard.
            enemyHasStealth |= AiHeroPool.isStealthHero(otherType);
            enemyHasShield |= AiHeroPool.isShieldHeavyHero(otherType);
            if (alive) aliveEnemyCount++;
            else if (remaining > 0) minEnemyRespawn = Math.min(minEnemyRespawn, remaining);
            if (!alive) continue;
            // A deployed cannon or a paper actor has its own publication rules.
            // Seeing its position never identifies a hidden operator.
            if (otherType == CharacterType.HUZUO) actors = TwinState.visibleActors(self, other);
            if (otherType == CharacterType.QINUO) emplacements = OrbitDevices.visibleEmplacements(self, other);
            if (!isFairlyVisibleEnemy(self, other, tactical)) continue;

            // Fog and brush visibility can come from a teammate or ward. Only a personal
            // sightline permits reading the body, health bar and control icons.
            // Tactical canLock below already checks personal line of sight. Never raycast twice.
            boolean nearby = EnemyHealthPayload.Kind.HERO.visible(self.distanceToSqr(other));
            boolean direct = !tactical && nearby && self.hasLineOfSight(other);
            // Tactical canSee already verifies a source ray and the correct brush, including
            // combat reveal and team detection. A position check would erase those exceptions.
            if (!tactical && !direct && !VisionSystem.seesObjective(level, myFaction, other.getEyePosition())) continue;
            boolean identified = tactical ? nearby && VisionSystem.canLock(self, other)
                    : direct && !other.isInvisibleTo(self) && !other.hasEffect(MobEffects.INVISIBILITY);
            // A totem can expose a location in the opposite patch. It does not expose
            // HP, control icons, aim or velocity that the duel HUD suppresses.
            if (duel) identified &= VisionSystem.personallySeesHero(self, other);
            boolean controlled = false;
            if (identified && EnemyHealthPayload.inRange(self.distanceToSqr(other))) {
                var controls = ControlStatusSystem.controls(other);
                controlled = controls.stun() > 0 || controls.root() > 0;
            }
            // A shared callout or glowing silhouette provides a location, not an exact aim
            // track. Estimate full health from the public roster and level until personally seen.
            int shownLevel = PlayerDataProvider.get(other).getLevel();
            float maxHp = identified ? other.getMaxHealth()
                    : (float) FirstGroupGrowth.health(otherSeat.lockedCharacterId(), shownLevel);
            Vec3 pos = identified ? other.position() : Vec3.atBottomCenterOf(other.blockPosition());
            var enemy = new AiObservation.EnemyHeroView(
                    otherSeat.playerId(), otherSeat.lockedCharacterId(), AiHeroPool.roleOf(otherType), pos,
                    identified ? other.getDeltaMovement() : Vec3.ZERO, identified ? other.getYRot() : 0f,
                    identified ? other.getHealth() : maxHp, maxHp,
                    identified ? ModShieldSystem.displayValue(other) : 0f, controlled,
                    AiHeroPool.isStealthHero(otherType), VisionSystem.brushAt(pos), now,
                    identified && hasClearLineOfSight(level, self, pos));
            visibleEnemies.add(enemy);
            // MatchTab shows both numbers. Only annotate already published contacts.
            // This is a capped lead, not a damage multiplier or a reason to target a human.
            boolean assess = !duel && tactical && seat.difficulty() == AiDifficulty.HARD;
            int lead = assess ? Math.clamp(gm.killsOf(other) - gm.deathsOf(other), 0, 6) : -1;
            cues.add(visibleCues(self, other, enemy, camps, identified, shownLevel, lead));
        }
        if (minEnemyRespawn == Integer.MAX_VALUE) minEnemyRespawn = 0;

        List<AiObservation.HazardView> hazards = collectIncomingHazards(level, self, myFaction, gm, now);

        // Same-faction active team signals.
        List<AiObservation.SignalView> signals = new ArrayList<>();
        if (!duel) for (var sig : TeamSignals.activeSignalsFor(myFaction, level)) {
            if (!TeamSignalKind.valid(sig.kind())) continue;
            signals.add(new AiObservation.SignalView(
                    sig.serial(), sig.sender(), TeamSignalKind.values()[sig.kind()],
                    sig.position(), sig.remaining(), now));
        }

        // Dynamic real-map lane waypoints & Rift Siege buff status.
        List<Vec3> waypoints = duel ? List.of() : LaneSystem.orderedPath(LaneSystem.Lane.MID, myFaction).stream()
                .map(Vec3::atBottomCenterOf)
                .toList();
        long elapsed = duel ? Duels.elapsed() : gm == null ? 0L : Math.max(0L, gm.getMatchElapsedTicks(now));
        boolean hasRiftSiege = selfData != null && selfData.getRiftSiegeUntil() > now;
        boolean neutral = !duel && AiMatchRuntime.isRegisteredAiForCurrentMatch(self)
                && !Boolean.getBoolean("myriad.playerViewMacro");
        var banks = duel ? null : GameManager.cloudforgeEvents();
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
                minEnemyRespawn,
                neutral ? MonsterManager.availabilityForPlanning(level) : java.util.Map.of(),
                banks == null ? null : banks.forPlanning(self, elapsed, neutral));

        return new AiObservation(now, selfState, List.copyOf(allies), List.copyOf(visibleEnemies),
                objectives, List.copyOf(camps), List.copyOf(barriers),
                List.copyOf(hazards), List.copyOf(signals), arena, List.copyOf(cues), ownerHints(self, selfData),
                actors, emplacements, duel ? List.of() : TeamSignals.ordersFor(self), MatchControl.warnings(self).observe(self, visibleEnemies, now),
                MatchControl.benefits(self).observe(self, now), tactical
                        ? new AiObservation.Scouting(duel ? duelBrushes() : VisionSystem.brushInfos(),
                                TacticalSupplySystem.wardPositions(level, myFaction), TacticalSupplySystem.detectedDevices(self),
                                VisionSystem.exposedInBrush(self))
                        : AiObservation.Scouting.NONE);
    }

    private static List<VisionSystem.BrushInfo> duelBrushes() {
        return DuelArena.brushes().stream().map(area -> new VisionSystem.BrushInfo(
                VisionSystem.brushAt(Vec3.atBottomCenterOf(area.min())), area.min(), area.max())).toList();
    }

    private static OwnerHints ownerHints(ServerPlayer p, PlayerData data) {
        if (data == null) return OwnerHints.NONE;
        if ("jie".equals(data.getCharacterId())) {
            var cue = JieState.riftCue(p);
            return cue == null ? OwnerHints.NONE : new OwnerHints(0, 0, false, TwinQ.NONE, false, false, null, cue);
        }
        if ("luoxia".equals(data.getCharacterId()) && data.skillLevel("luoxia_steady_dusk") > 0)
            return OwnerHints.ARCHER;
        if ("yinzhe".equals(data.getCharacterId())) {
            return new OwnerHints(data.getBuff("yz_layers"), data.getBuff("yz_aim"),
                    data.getBuff("yz_jump") > 0, TwinQ.NONE, false);
        }
        if ("rivet".equals(data.getCharacterId()) && data.getBuff("g1_rivet_tow_reachable") > 0) return OwnerHints.TOW;
        if ("huzuo".equals(data.getCharacterId())) {
            var twin = TwinControls.read(p);
            if (twin != null) {
                var prompts = twin.prompts();
                return new OwnerHints(0, 0, false, prompts.pull() ? TwinQ.PULL : TwinQ.NONE, false, false, prompts, null);
            }
        }
        return OwnerHints.NONE;
    }

    private static AiObservation.SelfState selfState(ServerPlayer self, MatchSeat seat, PlayerData selfData, Vec3 home, long now) {
        String myCharId = selfData == null || selfData.getCharacterId() == null
                ? seat.lockedCharacterId() : selfData.getCharacterId();
        CharacterType myType = CharacterType.byId(myCharId);

        int[] cds = new int[5];
        int[] lvls = new int[5];
        Map<String, Integer> levels = selfData != null && myType != null ? selfData.getSkillLevels() : null;
        double reach = levels == null ? 0 : AiDefense.weapon(self, myType, levels);
        var selfCtrl = ControlStatusSystem.controls(self);
        if (levels != null) {
            for (int slot = 0; slot < 5; slot++) {
                Skill skill = FirstGroupSkills.resolve(myType, slot, levels);
                if (skill != null) {
                    lvls[slot] = levels.getOrDefault(skill.getId(), 0);
                    cds[slot] = selfData.getCooldown(skill.getId());
                    if (lvls[slot] > 0 && cds[slot] == 0 && selfCtrl.silence() == 0 && skill instanceof AbilitySkill ability
                            && selfData.getMana() >= ability.manaCost(lvls[slot])) {
                        reach = Math.max(reach, AiDefense.poke(self, skill.getId()));
                    }
                }
            }
        }

        boolean inOwnFountain = !Duels.participant(self.getUUID()) && com.myriad.game.BaseRules.canBuySupplies(self);
        boolean blood = false, mana = false, ward = false, trueSight = false, trap = false;
        var inventory = self.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); ++i) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.is(ModItems.BLOOD_PILL.get())) blood = true;
            else if (stack.is(ModItems.MANA_PILL.get())) mana = true;
            else if (stack.is(ModItems.SCOUT_TOTEM.get())) ward = true;
            else if (stack.is(ModItems.TRUE_SIGHT_CHARM.get())) trueSight = true;
            else if (stack.is(ModItems.SPIRIT_SNARE.get())) trap = true;
        }
        return new AiObservation.SelfState(
                self.getUUID(),
                seat.faction(),
                myCharId == null ? "" : myCharId,
                AiHeroPool.roleOf(myType),
                self.position(),
                self.getEyePosition(),
                self.getDeltaMovement(),
                self.getYRot(),
                self.getXRot(),
                self.getHealth(),
                self.getMaxHealth(),
                ModShieldSystem.displayValue(self),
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
                MatchControl.motion(self).isDashing(),
                AbilityRuntime.channeling(self),
                TacticalSupplySystem.hasActiveTrueSight(self),
                blood, mana, ward, trueSight, trap, cds, lvls,
                selfData != null && myType != null && selfCtrl.stun() == 0 && selfCtrl.silence() == 0
                        && selfCtrl.root() == 0
                        && canDisengage(self, selfData, myType, home, levels),
                selfData == null || PlayerDataProvider.isInCombat(now, selfData.getLastCombatGameTime())
                        ? 0 : selfData.getBuff("blood_pill"), selfCtrl.stun() > 0 ? 0 : reach);
    }

    /**
     * Mobility in reserve for the next exchange. Don't abandon a viable route during a brief
     * windup, dash or input recovery. The executor checks those locks again on the actual press.
     */
    private static boolean canDisengage(ServerPlayer p, PlayerData data, CharacterType hero, Vec3 home,
            Map<String, Integer> levels) {
        int slot = AiObservation.SelfState.escapeSlot(hero.getId());
        switch (hero) {
            case CENDU -> {
                if (inReserve(p, data, hero, 0, levels)) return true; // A remaining Q charge works even with W down.
            }
            case SULAN -> {
                if (GaleThrustSkill.windowTicks(p) > 0) return false; // Follow-up reserved for the existing chain.
            }
            case JIE -> {
                if (JieState.isolated(p)) return data.getBuff("jie_master") > 0
                        && data.getBuff("jie_used") == 0 && !JieState.outside(p);
            }
            case XUANCHEN -> {
                if (InkPortals.hasActivePortal(p)) {
                    for (Vec3 entry : InkPortals.activeEndpoints(p)) {
                        if (entry.distanceToSqr(p.position()) > 2) continue;
                        Vec3 end = InkPortals.fartherPortal(p, entry);
                        if (end != null && end.distanceTo(home) + 4 < p.position().distanceTo(home)) return true;
                    }
                    return false;
                }
            }
            case YINGXIAO -> {
                if (inReserve(p, data, hero, 2, levels)) return true;
            }
            case YUNSHENG -> {
                if (!learnedBranch(data, hero, 5)) return false; // E-B Cloud Escort.
                slot = 2;
            }
            case YINZHE -> {
                if (!learnedBranch(data, hero, 4)) return false;
                slot = 2;
            }
            case RIVET -> {
                if (!learnedBranch(data, hero, 5)) return false;
                var anchor = TacticalAnchor.anchor(p);
                if (anchor == null || anchor.point().distanceToSqr(p.position()) > TowCable.RANGE * TowCable.RANGE
                        || anchor.point().distanceTo(home) + 3 >= p.position().distanceTo(home)) return false;
                slot = 2;
            }
            case QINUO -> {
                var equipment = QinuoControls.read(p);
                if (equipment == null || equipment.busy()) return false;
                if (equipment.mode() == 3) return equipment.armorDash();
                if (equipment.mode() != 0 || !learnedBranch(data, hero, 4)) return false;
                if (equipment.boosting()) return equipment.energy() >= 20;
                slot = 2;
            }
            case HUZUO -> {
                var twin = TwinControls.read(p);
                if (twin == null || !twin.free()) return false;
                if (twin.wei()) return inReserve(p, data, hero, 2, levels)
                        || !twin.veiled() && inReserve(p, data, hero, 1, levels);
                Vec3 ally = twin.partner();
                if (ally == null || ally.distanceToSqr(p.position()) > 81
                        || ally.distanceTo(home) + 2 >= p.position().distanceTo(home)) return false;
                return twin.canSwap() && twin.reserve() > p.getHealth() / p.getMaxHealth() + .16
                        || learnedBranch(data, hero, 4) && inReserve(p, data, hero, 2, levels);
            }
            default -> {}
        }
        return slot >= 0 && inReserve(p, data, hero, slot, levels);
    }

    private static boolean learnedBranch(PlayerData data, CharacterType hero, int index) {
        return data.skillLevel(FirstGroupSkills.node(hero.getId(), index).getId()) > 0;
    }

    private static boolean inReserve(ServerPlayer p, PlayerData data, CharacterType hero, int slot,
            Map<String, Integer> levels) {
        if (!(FirstGroupSkills.resolve(hero, slot, levels) instanceof AbilitySkill skill)
                || !skill.baseAvailable() && data.skillLevel(skill.getId()) <= 0) return false;
        var cast = AbilityRuntime.context(p, skill);
        return skill.cooldownReady(cast) && data.getMana() >= skill.manaCost(cast);
    }

    private static List<AiObservation.ObjectiveView> objectives(ServerLevel level, ServerPlayer self, Faction myFaction) {
        // A tower can reveal map terrain without revealing a wave. Match MapSystem's
        // team marker test at the minion's eye; a marker never grants a last-hit prompt.
        boolean tactical = VisionSystem.tactical(self);
        List<AiObservation.ObjectiveView> objectives = new ArrayList<>();
        for (var unit : LaneSystem.activeUnitSnapshots()) {
            boolean building = "TOWER".equals(unit.kind()) || "CRYSTAL".equals(unit.kind());
            if (tactical && !building && unit.faction() != myFaction) {
                var actor = level.getEntity(unit.id());
                if (actor == null || !VisionSystem.seesObjective(level, myFaction, actor.getEyePosition())) continue;
            }
            double distanceSquared = self.distanceToSqr(unit.pos());
            boolean nearby = building ? distanceSquared <= VisionSystem.PLAYER_VISION_RADIUS * VisionSystem.PLAYER_VISION_RADIUS
                    : EnemyHealthPayload.Kind.MINION.visible(distanceSquared);
            boolean canReadHealth = (building && unit.faction() == myFaction)
                    || (nearby && VisionSystem.canSeePosition(self, unit.pos())
                            && clearRay(level, self, unit.pos().add(0, 0.9, 0)));
            // Sample the same last-hit indicator as the owner's health plate, then
            // delay it with this frame. A minimap marker alone reveals no kill window.
            boolean lastHit = !building && canReadHealth && unit.faction() != myFaction && unit.health() > 0
                    && level.getEntity(unit.id()) instanceof LaneMinionEntity minion
                    && !minion.isInvisibleTo(self) && self.hasLineOfSight(minion)
                    && unit.health() <= LastHitEstimate.damage(self, minion);
            var view = new AiObservation.ObjectiveView(
                    unit.id(), unit.kind(), unit.faction(), unit.tier(), unit.pos(),
                    canReadHealth ? unit.health() : unit.maxHealth(), unit.maxHealth(),
                    self.getUUID().equals(unit.towerLockTarget()) ? unit.towerLockTarget() : null,
                    unit.towerRange(), lastHit);
            objectives.add(view);
        }
        return List.copyOf(objectives);
    }

    /** A teammate seeing a target does not give this shooter a clear shot. */
    public static boolean hasClearLineOfSight(ServerLevel level, Entity viewer, Vec3 targetFeetPos) {
        return level != null && viewer != null && targetFeetPos != null
                && (clearRay(level, viewer, targetFeetPos.add(0, 1.05, 0))
                    || clearRay(level, viewer, targetFeetPos.add(0, 1.50, 0)));
    }

    public static boolean clearRay(ServerLevel level, Entity viewer, Vec3 point) {
        var ray = new ClipContext(viewer.getEyePosition(), point, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, viewer);
        return level.clip(ray).getType() == HitResult.Type.MISS;
    }

    /** No enemy skill, inventory, purchase, resource, or cooldown lookup. */
    private static AiObservation.EnemyCue visibleCues(
            ServerPlayer self, ServerPlayer enemy, AiObservation.EnemyHeroView view,
            List<AiObservation.CampView> camps, boolean readPose, int level, int lead) {
        Vec3 toSelf = self.position().subtract(view.pos()).multiply(1, 0, 1);
        boolean facingSelf = readPose && toSelf.lengthSqr() <= 625.0
                && Vec3.directionFromRotation(0f, view.yaw()).dot(toSelf.normalize()) >= 0.86;

        boolean nearCrab = false;
        boolean nearCamp = false;
        for (var c : camps) {
            if (!c.alive()) continue;
            double distance = view.pos().distanceToSqr(c.pos());
            if (c.riftCrab()) nearCrab |= distance <= 256.0;
            else nearCamp |= distance <= 144.0;
        }

        float hp = Math.min(1.25f, (view.health() + view.shield()) / Math.max(1f, view.maxHealth()));
        float power = (1.0f + (level - 1) * 0.22f) * (0.45f + 0.55f * hp);
        return new AiObservation.EnemyCue(
                view.id(), view.role(), view.pos(),
                view.health(), view.maxHealth(), view.shield(), level, true, true,
                view.crowdControlled(), readPose && enemy.isUsingItem(),
                readPose && "luoxia".equals(view.characterId()) && LuoxiaBow.drawing(enemy),
                readPose && RecallSystem.isChanneling(enemy), facingSelf, nearCrab, nearCamp, power, lead);
    }

    private static List<AiObservation.HazardView> collectIncomingHazards(
            ServerLevel level, ServerPlayer self, Faction myFaction, GameManager gm, long now) {
        List<AiObservation.HazardView> hazards = new ArrayList<>();
        var flights = AbilityRuntime.trackedProjectiles(level);
        for (var snap : flights) {
            if (snap.owner() instanceof ServerPlayer sp && (sp == self || gm != null && gm.factionOf(sp) == myFaction)) continue;
            if (!visibleProjectile(level, self, snap.position())) continue;
            Vec3 dir = snap.direction();
            if (dir == null || dir.horizontalDistanceSqr() < 1.0E-5) continue;
            double speed = snap.prevPosition() != null && visibleProjectile(level, self, snap.prevPosition())
                    ? snap.position().distanceTo(snap.prevPosition()) : 0.0;
            hazards.add(new AiObservation.HazardView(snap.position(), dir, 1.5, now, speed));
            if (hazards.size() >= 10) return hazards;
        }

        // A tracked arrow is also a vanilla entity. Count its trajectory only once.
        AABB scanBox = self.getBoundingBox().inflate(HAZARD_SCAN_RADIUS);
        nextProjectile:
        for (Projectile proj : level.getEntitiesOfClass(Projectile.class, scanBox)) {
            if (!proj.isAlive() || proj.getDeltaMovement().horizontalDistanceSqr() < 1.0E-5) continue;
            if (proj.getOwner() instanceof ServerPlayer sp && (sp == self || gm != null && gm.factionOf(sp) == myFaction)) continue;
            for (var snap : flights) {
                if (proj.getUUID().equals(snap.flightId())) continue nextProjectile;
            }
            if (!visibleProjectile(level, self, proj.position())) continue;
            Vec3 velocity = proj.getDeltaMovement();
            hazards.add(new AiObservation.HazardView(proj.position(), velocity.normalize(), 1.4, now, velocity.length()));
            if (hazards.size() >= 12) break;
        }
        return hazards;
    }

    private static boolean visibleProjectile(ServerLevel level, ServerPlayer self, Vec3 pos) {
        return pos != null && self.distanceToSqr(pos) <= HAZARD_SCAN_RADIUS * HAZARD_SCAN_RADIUS
                && VisionSystem.canSeePosition(self, pos) && clearRay(level, self, pos);
    }

    /** Commit-time veto for a released lock. Never feed live coordinates back to the brain. */
    public static boolean mayCommitTarget(ServerPlayer player, UUID id) {
        if (id == null) return false;
        if (!VisionSystem.tactical(player)) return true;
        var target = AiMatchRuntime.resolveHero(player.level().getServer(), id);
        return target != null && VisionSystem.canLock(player, target)
                && GameManager.get().factionOf(target) != GameManager.get().factionOf(player);
    }

    private static boolean isFairlyVisibleEnemy(ServerPlayer viewer, ServerPlayer enemy, boolean tactical) {
        if (tactical) return VisionSystem.canSee(viewer, enemy) && !VisionSystem.invisibleTo(viewer, enemy);
        // True sight and traps publish a glow on the revealed target. Do not derive the position
        // from a private radius check before the reveal actually takes place.
        if (!VisionSystem.canSee(viewer, enemy)) return false;
        return enemy.isCurrentlyGlowing() || !enemy.isInvisible() && !enemy.hasEffect(MobEffects.INVISIBILITY);
    }

    private static boolean underEnemyTower(Vec3 pos, Faction team, List<AiObservation.ObjectiveView> objectives) {
        for (var t : objectives) {
            if (!t.isTower() || t.faction() == team) continue;
            double r = t.towerRange() > 0 ? t.towerRange() : 10.5;
            if (pos.distanceToSqr(t.pos()) <= r * r) return true;
        }
        return false;
    }

    private static Faction opposite(Faction f) {
        return f == Faction.GUARDIAN ? Faction.DESTRUCTION : Faction.GUARDIAN;
    }
}
