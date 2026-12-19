package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc.Kind;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Core high-voltage circuit system for Tianxing (Issue #153):
 * - Per-caster, per-target Charged stacks (1-3, 120t/6s refresh).
 * - 3 stacks -> Thunder Paralysis (sky bolt magic damage + 17t stun + Q -50t CD; 100t stun immunity -> 16t 30% slow).
 * - Up to 2 FIFO non-destructible Thunder Wedges (160t/8s) synced via g1_tianxing_wedges.
 * - 9-block LOS BFS circuit hopping across charged enemies & wedges (max 5 nodes, max 1 45% relay per wedge per cast).
 */
public final class ThunderCircuit {
    public static final int MAX_CHARGED = 3;
    public static final int CHARGED_TICKS = 120;
    public static final int PARALYSIS_STUN_TICKS = 17;
    public static final int PARALYSIS_IMMUNE_TICKS = 100;
    public static final float IMMUNE_SLOW_RATE = 0.30f;
    public static final int IMMUNE_SLOW_TICKS = 16;
    public static final float PARALYSIS_BASE = 38f;
    public static final float PARALYSIS_PER_LEVEL = 4f;
    public static final float PARALYSIS_SPELL_SCALE = 0.30f;
    public static final int PARALYSIS_Q_CD_REFUND_TICKS = 50;

    public static final int MAX_WEDGES = 2;
    public static final int WEDGE_LIFETIME_TICKS = 160;
    public static final double CIRCUIT_RANGE = 9.0;
    public static final int MAX_CIRCUIT_NODES = 5;
    public static final float WEDGE_RELAY_RATIO = 0.45f;
    public static final double WEDGE_HIT_RADIUS = 1.1;

    public static final String WEDGE_COUNTER_KEY = "g1_tianxing_wedges";
    public static final String PA_STACKS_KEY = "g1_tianxing_pa_stacks";

    private static final Identifier PA_AS_ID = Identifier.fromNamespaceAndPath("myriad", "tianxing_pa_as");
    private static final DustParticleOptions ARC_BLUE = new DustParticleOptions(0x74D4FF, 1.05f);
    private static final DustParticleOptions ARC_WHITE = new DustParticleOptions(0xF0FCFF, 1.25f);

    public record Wedge(int id, UUID owner, ServerLevel level, Vec3 pos, long createdAt, long expiresAt) {
        public int remainingTicks(long now) {
            return (int) Math.max(0, expiresAt - now);
        }
    }

    private static final class ChargeRecord {
        int stacks;
        long expiresAt;
        long immuneUntil;
    }

    private static final AtomicInteger NEXT_WEDGE_ID = new AtomicInteger();
    private static final Map<UUID, List<Wedge>> WEDGES = new HashMap<>();
    private static final Map<UUID, Map<UUID, ChargeRecord>> CHARGES = new HashMap<>();
    private static final Map<UUID, Long> PA_AS_UNTIL = new HashMap<>();

    private ThunderCircuit() {}

    private static boolean isTianxing(ServerPlayer player) {
        return player != null && "tianxing".equals(PlayerDataProvider.get(player).getCharacterId());
    }

    public static int charged(ServerPlayer caster, LivingEntity target) {
        if (caster == null || target == null) return 0;
        Map<UUID, ChargeRecord> map = CHARGES.get(caster.getUUID());
        if (map == null) return 0;
        ChargeRecord rec = map.get(target.getUUID());
        if (rec == null) return 0;
        long now = caster.level().getGameTime();
        if (now >= rec.expiresAt) {
            rec.stacks = 0;
            rec.expiresAt = 0;
            return 0;
        }
        return rec.stacks;
    }

    public static boolean isStunImmune(ServerPlayer caster, LivingEntity target) {
        if (caster == null || target == null) return false;
        Map<UUID, ChargeRecord> map = CHARGES.get(caster.getUUID());
        if (map == null) return false;
        ChargeRecord rec = map.get(target.getUUID());
        return rec != null && caster.level().getGameTime() < rec.immuneUntil;
    }

    public static int consumeCharged(ServerPlayer caster, LivingEntity target) {
        if (caster == null || target == null) return 0;
        Map<UUID, ChargeRecord> map = CHARGES.get(caster.getUUID());
        if (map == null) return 0;
        ChargeRecord rec = map.get(target.getUUID());
        if (rec == null) return 0;
        long now = caster.level().getGameTime();
        int current = now < rec.expiresAt ? rec.stacks : 0;
        rec.stacks = 0;
        rec.expiresAt = 0;
        return current;
    }

    public static float paralysisDamage(int level, float totalSpellPower) {
        return PARALYSIS_BASE + PARALYSIS_PER_LEVEL * (Math.max(1, level) - 1) + PARALYSIS_SPELL_SCALE * totalSpellPower;
    }

    /** Adds Charged stacks to target; at 3 stacks immediately triggers Thunder Paralysis and returns true. */
    public static boolean addCharged(Cast cast, LivingEntity target, int amount) {
        if (cast == null || target == null || amount <= 0 || !isTianxing(cast.player)
                || !target.isAlive() || !SkillTargets.enemy(cast.player, target)) {
            return false;
        }
        long now = cast.now();
        Map<UUID, ChargeRecord> map = CHARGES.computeIfAbsent(cast.player.getUUID(), ignored -> new HashMap<>());
        ChargeRecord rec = map.computeIfAbsent(target.getUUID(), ignored -> new ChargeRecord());
        if (now >= rec.expiresAt) rec.stacks = 0;
        rec.stacks += amount;
        rec.expiresAt = now + CHARGED_TICKS;

        if (rec.stacks >= MAX_CHARGED) {
            rec.stacks = 0;
            rec.expiresAt = 0;
            triggerParalysis(cast, target, rec);
            return true;
        }
        mark(visualCast(cast.player), target, rec.stacks, 6);
        return false;
    }

    // Same owner, target and variant replace the previous mark. The normal vision filter
    // applies both on send and while rendering. Stop refreshing to let it fade naturally.
    private static void mark(Cast visual, LivingEntity target, int stage, int life) {
        if (visual == null) return;
        Vec3 delta = target.position().subtract(visual.player.position()).multiply(1, 0, 1);
        AbilityVisuals.following(visual, AbilityVfxGeometry.SHIELD, target, delta.normalize(), .5, stage, life);
    }

    private static void triggerParalysis(Cast cast, LivingEntity target, ChargeRecord rec) {
        long now = cast.now();
        float boltDmg = paralysisDamage(cast.data.getLevel(), cast.totalSpellPower);
        ThunderAudio.play(cast, ThunderAudio.Cue.JUDGMENT, target.position());

        cast.damage(target, boltDmg, Kind.MAGIC, false);
        boolean stun = now >= rec.immuneUntil;
        if (stun) {
            rec.immuneUntil = now + PARALYSIS_IMMUNE_TICKS;
            cast.root(target, PARALYSIS_STUN_TICKS, true);
        } else {
            cast.slow(target, IMMUNE_SLOW_RATE, IMMUNE_SLOW_TICKS);
        }

        boolean resisted = !stun && target instanceof ServerPlayer hero
                && com.myriad.character.skills.chixiao.ChixiaoValor.isSlowImmune(hero);
        if (!resisted) mark(visualCast(cast.player), target,
                stun ? ThunderVfxGeometry.STUN : ThunderVfxGeometry.SLOW, 8);

        ThunderBlinkSkill.onParalysisRefund(cast.player);
        ThunderThirdStrikeSkill.onParalysis(cast.player, target);
        ThunderResonanceSkill.onCircuitOrParalysis(cast.player);
        ThunderGuardSkill.onParalysis(cast.player);
    }

    public static void grantPaAttackSpeed(ServerPlayer player, int ticks) {
        if (!isTianxing(player)) return;
        PA_AS_UNTIL.put(player.getUUID(), player.level().getGameTime() + ticks);
        applyPaAttackSpeed(player);
    }

    private static void applyPaAttackSpeed(ServerPlayer player) {
        var attr = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null && attr.getModifier(PA_AS_ID) == null) {
            attr.addTransientModifier(new AttributeModifier(PA_AS_ID, ThunderThirdStrikeSkill.AS_BONUS,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    private static void removePaAttackSpeed(ServerPlayer player) {
        var attr = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null && attr.getModifier(PA_AS_ID) != null) {
            attr.removeModifier(PA_AS_ID);
        }
    }

    public static Wedge plantWedge(ServerPlayer player, Vec3 desired, Vec3 safeOrigin) {
        if (!isTianxing(player) || desired == null || !AbilityRuntime.valid(player)) return null;
        ServerLevel level = (ServerLevel) player.level();
        Vec3 fallback = safeOrigin != null ? safeOrigin : player.position();
        Vec3 pos = resolveSafePosition(player, level, desired, fallback);
        if (pos == null) return null;

        long now = level.getGameTime();
        List<Wedge> list = WEDGES.computeIfAbsent(player.getUUID(), ignored -> new ArrayList<>());
        pruneExpiredWedges(player, list, level, now, false);

        Cast vfxCast = visualCast(player);
        while (list.size() >= MAX_WEDGES) {
            Wedge evicted = list.removeFirst();
            if (vfxCast != null) AbilityVisuals.dissipate(vfxCast, evicted.pos().add(0, 0.5, 0));
        }

        Wedge wedge = new Wedge(NEXT_WEDGE_ID.incrementAndGet(), player.getUUID(), level, pos,
                now, now + WEDGE_LIFETIME_TICKS);
        list.add(wedge);
        syncWedges(player, list.size());
        if (vfxCast != null) {
            AbilityVisuals.pillar(vfxCast, pos, 2.2);
            AbilityVisuals.emit(vfxCast, AbilityVfxGeometry.SEAL, pos.add(0, 0.06, 0),
                    pos.add(vfxCast.forward(1)).add(0, 0.06, 0), 0.75, 360, 8, false);
        }
        level.sendParticles(ARC_WHITE, pos.x, pos.y + 0.8, pos.z, 8, 0.25, 0.4, 0.25, 0.03);
        return wedge;
    }

    public static Wedge plantWedgeAt(ServerPlayer player, Vec3 exactPos) {
        return plantWedge(player, exactPos, exactPos);
    }

    public static List<Wedge> activeWedges(ServerPlayer player) {
        if (player == null) return List.of();
        List<Wedge> list = WEDGES.get(player.getUUID());
        if (list == null || list.isEmpty()) return List.of();
        ServerLevel level = (ServerLevel) player.level();
        long now = level.getGameTime();
        boolean changed = pruneExpiredWedges(player, list, level, now, true);
        if (changed) {
            if (list.isEmpty()) WEDGES.remove(player.getUUID());
            syncWedges(player, list.size());
        }
        return List.copyOf(list);
    }

    public static int wedgeCount(ServerPlayer player) {
        return activeWedges(player).size();
    }

    public static List<Wedge> wedgesInRange(ServerPlayer player, Vec3 center, double range, boolean requireLos) {
        if (player == null || center == null) return List.of();
        double maxSqr = range * range + 1.0E-4;
        List<Wedge> matched = new ArrayList<>();
        for (Wedge w : activeWedges(player)) {
            if (w.pos().distanceToSqr(center) > maxSqr) continue;
            if (requireLos && !clearBlockLine(player, center.add(0, 0.9, 0), w.pos().add(0, 0.9, 0))) continue;
            matched.add(w);
        }
        matched.sort(Comparator.comparingDouble(w -> w.pos().distanceToSqr(center)));
        return matched;
    }

    public static boolean consumeWedge(ServerPlayer player, int wedgeId) {
        if (player == null || wedgeId <= 0) return false;
        List<Wedge> list = WEDGES.get(player.getUUID());
        if (list == null || list.isEmpty()) return false;
        boolean removed = list.removeIf(w -> w.id() == wedgeId);
        if (list.isEmpty()) WEDGES.remove(player.getUUID());
        if (removed) syncWedges(player, list.size());
        return removed;
    }

    public static Wedge findWedgeOnSegment(ServerPlayer player, Vec3 from, Vec3 to, double radius, int excludeId) {
        List<Wedge> wedges = activeWedges(player);
        if (wedges.isEmpty() || from == null || to == null) return null;
        Wedge best = null;
        double bestDistSqr = Double.MAX_VALUE;
        for (Wedge w : wedges) {
            if (excludeId > 0 && w.id() == excludeId) continue;
            AABB box = new AABB(w.pos().x - radius, w.pos().y - 0.3, w.pos().z - radius,
                    w.pos().x + radius, w.pos().y + 2.2, w.pos().z + radius);
            var hit = box.contains(from) ? java.util.Optional.of(from) : box.clip(from, to);
            if (hit.isPresent()) {
                double d = from.distanceToSqr(hit.get());
                if (d < bestDistSqr) {
                    bestDistSqr = d;
                    best = w;
                }
            }
        }
        return best;
    }

    /**
     * 9-block LOS BFS circuit hopping across charged enemies & friendly wedges (max 5 nodes).
     * Each participating wedge executes at most 1 relay bounce-back (relayDamage + 1 Charged) to the nearest
     * visible enemy within 9 blocks (enabling 1v1 Q->W bounce-back and around-wall/Wind-Wall conduction).
     * Returns total distinct circuit nodes visited (>=2 notifies P-B).
     */
    public static int propagateCircuit(Cast cast, LivingEntity startEnemy, Wedge startWedge,
            float circuitDamage, float relayDamage) {
        ServerPlayer player = cast.player;
        ServerLevel level = (ServerLevel) player.level();

        int order = 0;
        Queue<Endpoint> queue = new ArrayDeque<>();
        Set<UUID> visitedEnemies = new HashSet<>();
        Map<Integer, Wedge> visitedWedges = new LinkedHashMap<>();
        int totalNodes = 0;

        if (startEnemy != null) {
            visitedEnemies.add(startEnemy.getUUID());
            queue.add(new Endpoint(startEnemy.getBoundingBox().getCenter(), startEnemy));
            totalNodes++;
        }
        if (startWedge != null) {
            visitedWedges.put(startWedge.id(), startWedge);
            queue.add(new Endpoint(startWedge.pos().add(0, 0.9, 0), null));
            totalNodes++;
        }

        List<Wedge> allWedges = activeWedges(player);

        while (!queue.isEmpty() && totalNodes < MAX_CIRCUIT_NODES) {
            Endpoint current = queue.poll();
            List<LivingEntity> chargedNeighbors = level.getEntitiesOfClass(LivingEntity.class,
                    new AABB(current.center, current.center).inflate(CIRCUIT_RANGE),
                    e -> !visitedEnemies.contains(e.getUUID()) && SkillTargets.enemy(player, e)
                            && charged(player, e) > 0
                            && e.position().distanceToSqr(current.center) <= CIRCUIT_RANGE * CIRCUIT_RANGE + 1.0E-4
                            && clearBlockLine(player, current.center, e.getBoundingBox().getCenter()));
            chargedNeighbors.sort(Comparator.comparingDouble(e -> e.position().distanceToSqr(current.center)));

            for (LivingEntity next : chargedNeighbors) {
                if (totalNodes >= MAX_CIRCUIT_NODES) break;
                visitedEnemies.add(next.getUUID());
                totalNodes++;
                Vec3 nextCenter = next.getBoundingBox().getCenter();
                Endpoint destination = new Endpoint(nextCenter, next);
                if (cast.skill instanceof ThunderArcSkill) edge(player, current, destination, ++order, 0.14f, 7);
                else AbilityVisuals.beam(cast, current.center, nextCenter, 0.14);
                AbilityVisuals.burst(cast, next.position().add(0, 0.5, 0), 0.55);
                cast.damage(next, circuitDamage, Kind.MAGIC, false);
                addCharged(cast, next, 1);
                queue.add(destination);
            }

            List<Wedge> nearbyWedges = new ArrayList<>();
            for (Wedge w : allWedges) {
                if (visitedWedges.containsKey(w.id())) continue;
                Vec3 wCenter = w.pos().add(0, 0.9, 0);
                if (wCenter.distanceToSqr(current.center) <= CIRCUIT_RANGE * CIRCUIT_RANGE + 1.0E-4
                        && clearBlockLine(player, current.center, wCenter)) {
                    nearbyWedges.add(w);
                }
            }
            nearbyWedges.sort(Comparator.comparingDouble(w -> w.pos().distanceToSqr(current.center)));

            for (Wedge w : nearbyWedges) {
                if (totalNodes >= MAX_CIRCUIT_NODES) break;
                visitedWedges.put(w.id(), w);
                totalNodes++;
                Vec3 wCenter = w.pos().add(0, 0.9, 0);
                Endpoint destination = new Endpoint(wCenter, null);
                if (cast.skill instanceof ThunderArcSkill) edge(player, current, destination, ++order, 0.16f, 7);
                else AbilityVisuals.beam(cast, current.center, wCenter, 0.16);
                AbilityVisuals.burst(cast, wCenter, 0.65);
                queue.add(destination);
            }
        }

        // Each participating wedge executes at most 1 relay arc to the nearest visible enemy within 9 blocks.
        boolean echoed = false;
        for (Wedge w : visitedWedges.values()) {
            Vec3 wCenter = w.pos().add(0, 0.9, 0);
            List<LivingEntity> candidates = level.getEntitiesOfClass(LivingEntity.class,
                    new AABB(w.pos(), w.pos()).inflate(CIRCUIT_RANGE),
                    e -> SkillTargets.enemy(player, e)
                            && e.position().distanceToSqr(w.pos()) <= CIRCUIT_RANGE * CIRCUIT_RANGE + 1.0E-4
                            && clearBlockLine(player, wCenter, e.getBoundingBox().getCenter()));
            if (candidates.isEmpty()) continue;
            // Prefer an enemy not yet hit by BFS conduction if available; otherwise bounce to nearest (1v1 Q->W).
            LivingEntity relayTarget = candidates.stream()
                    .filter(e -> !visitedEnemies.contains(e.getUUID()))
                    .min(Comparator.comparingDouble(e -> e.position().distanceToSqr(w.pos())))
                    .orElseGet(() -> candidates.stream()
                            .min(Comparator.comparingDouble(e -> e.position().distanceToSqr(w.pos())))
                            .orElse(null));
            if (relayTarget == null) continue;
            if (visitedEnemies.add(relayTarget.getUUID())) totalNodes++;
            if (cast.skill instanceof ThunderArcSkill) {
                edge(player, new Endpoint(wCenter, null), new Endpoint(relayTarget.getBoundingBox().getCenter(), relayTarget),
                        ThunderVfxGeometry.RELAY + ++order, .15f, 7);
            } else AbilityVisuals.beam(cast, wCenter, relayTarget.getBoundingBox().getCenter(), 0.15);
            AbilityVisuals.burst(cast, relayTarget.position().add(0, 0.5, 0), 0.6);
            if (cast.skill instanceof ThunderArcSkill) {
                if (!echoed) ThunderAudio.returnEcho(cast, wCenter);
                echoed = true;
            } else ThunderAudio.play(cast, ThunderAudio.Cue.HIT, relayTarget.position());
            cast.damage(relayTarget, relayDamage, Kind.MAGIC, false);
            addCharged(cast, relayTarget, 1);
        }

        if (totalNodes >= 2) {
            ThunderResonanceSkill.onCircuitOrParalysis(player);
        }
        return totalNodes;
    }

    public static boolean clearBlockLine(ServerPlayer player, Vec3 from, Vec3 to) {
        return player.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                .getType() == HitResult.Type.MISS;
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        if (!AbilityRuntime.valid(player) || !isTianxing(player)) {
            if (WEDGES.containsKey(player.getUUID()) || CHARGES.containsKey(player.getUUID())
                    || PA_AS_UNTIL.containsKey(player.getUUID())) {
                clear(player);
            }
            return;
        }
        ServerLevel level = (ServerLevel) player.level();
        long now = level.getGameTime();

        ThunderAudio.observeSwing(visualCast(player));
        Long asUntil = PA_AS_UNTIL.get(player.getUUID());
        if (asUntil != null && now >= asUntil) {
            PA_AS_UNTIL.remove(player.getUUID());
            removePaAttackSpeed(player);
        }

        List<Wedge> list = WEDGES.get(player.getUUID());
        if (list != null && !list.isEmpty()) {
            pruneExpiredWedges(player, list, level, now, true);
            if (list.isEmpty()) WEDGES.remove(player.getUUID());
        }
        syncWedges(player, list == null ? 0 : list.size());

        Map<UUID, ChargeRecord> chargeMap = CHARGES.get(player.getUUID());
        if (chargeMap != null) {
            chargeMap.values().removeIf(r -> now >= r.expiresAt && now >= r.immuneUntil);
            if (chargeMap.isEmpty()) CHARGES.remove(player.getUUID());
        }

        if (list != null || chargeMap != null) {
            preview(player, list, chargeMap, now);
        }

        if (now % 4 == 0) {
            Cast vfxCast = visualCast(player);
            if (list != null && !list.isEmpty() && vfxCast != null) {
                for (Wedge w : list) {
                    boolean expiringSoon = w.remainingTicks(now) <= 30;
                    if (!expiringSoon || (now / 4) % 2 == 0) {
                        AbilityVisuals.pillar(vfxCast, w.pos(), 1.9);
                        AbilityVisuals.emit(vfxCast, AbilityVfxGeometry.SEAL, w.pos().add(0, 0.06, 0),
                                w.pos().add(vfxCast.forward(1)).add(0, 0.06, 0), 0.65, 360, 5, false);
                    }
                    level.sendParticles(expiringSoon ? ARC_WHITE : ARC_BLUE,
                            w.pos().x, w.pos().y + 0.9, w.pos().z, 2, 0.14, 0.4, 0.14, 0.01);
                }
            }
            if (chargeMap != null && !chargeMap.isEmpty()) {
                for (var entry : chargeMap.entrySet()) {
                    if (entry.getValue().stacks <= 0 || now >= entry.getValue().expiresAt) continue;
                    var raw = level.getEntity(entry.getKey());
                    if (!(raw instanceof LivingEntity target) || !target.isAlive()) continue;
                    mark(vfxCast, target, entry.getValue().stacks,
                            (int)Math.min(6, entry.getValue().expiresAt - now));
                }
            }
        }
    }

    private record Endpoint(Vec3 center, LivingEntity target) {
        boolean visible(ServerPlayer viewer) {
            if (target == null) return VisionSystem.canSeePosition(viewer, center);
            return viewer == target || (VisionSystem.canSee(viewer, target)
                    && clearBlockLine(viewer, viewer.getEyePosition(), center));
        }
    }

    private static void preview(ServerPlayer player, List<Wedge> wedges, Map<UUID, ChargeRecord> charges, long now) {
        List<Endpoint> nodes = new ArrayList<>();
        if (wedges != null) for (Wedge wedge : wedges) nodes.add(new Endpoint(wedge.pos().add(0, .9, 0), null));
        if (charges != null) charges.forEach((id, record) -> {
            if (record.stacks > 0 && now < record.expiresAt && player.level().getEntity(id) instanceof LivingEntity target
                    && SkillTargets.enemy(player, target)) nodes.add(new Endpoint(target.getBoundingBox().getCenter(), target));
        });
        for (int i = 0; i < nodes.size(); i++) {
            Endpoint a = nodes.get(i);
            for (int j = i + 1; j < nodes.size(); j++) {
                Endpoint b = nodes.get(j);
                // Enemy discovery measures to feet. A wedge is discovered at its center.
                if (a.center.distanceToSqr(b.center) > CIRCUIT_RANGE * CIRCUIT_RANGE + .0001
                        && (b.target == null || a.center.distanceToSqr(b.target.position()) > CIRCUIT_RANGE * CIRCUIT_RANGE + .0001)
                        && (a.target == null || b.center.distanceToSqr(a.target.position()) > CIRCUIT_RANGE * CIRCUIT_RANGE + .0001)) continue;
                if (clearBlockLine(player, a.center, b.center)) edge(player, a, b, 0, .035f, 2);
            }
        }
    }

    private static void edge(ServerPlayer player, Endpoint a, Endpoint b, int signal, float width, int life) {
        var packet = new AbilityVfxPayload(player.getId(), -1, 1, 3, AbilityVfxGeometry.BEAM, a.center, b.center,
                width, signal, life, player.level().getGameTime(), false);
        if (!packet.valid()) return;
        for (var viewer : player.level().players()) {
            if (viewer.distanceToSqr(a.center) > 4096 && viewer.distanceToSqr(b.center) > 4096) continue;
            if (VisionSystem.canSee(viewer, player) && a.visible(viewer) && b.visible(viewer)) Packets.sendToPlayer(viewer, packet);
        }
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        boolean had = WEDGES.remove(player.getUUID()) != null
                | CHARGES.remove(player.getUUID()) != null
                | PA_AS_UNTIL.remove(player.getUUID()) != null;
        removePaAttackSpeed(player);
        ThunderResonanceSkill.clearReach(player);
        PlayerData data = PlayerDataProvider.get(player);
        boolean changed = data.getBuff(WEDGE_COUNTER_KEY) != 0 || data.getBuff(PA_STACKS_KEY) != 0;
        if (changed) {
            data.setBuff(WEDGE_COUNTER_KEY, 0);
            data.setBuff(PA_STACKS_KEY, 0);
        }
        if ((had || changed) && player.connection != null) {
            PlayerDataProvider.syncToClient(player);
        }
    }

    public static void clearAll() {
        WEDGES.clear();
        CHARGES.clear();
        PA_AS_UNTIL.clear();
    }

    private static boolean pruneExpiredWedges(ServerPlayer player, List<Wedge> list, ServerLevel level, long now, boolean emitExpire) {
        boolean changed = false;
        Cast vfxCast = null;
        Iterator<Wedge> it = list.iterator();
        while (it.hasNext()) {
            Wedge w = it.next();
            if (w.level() != level || now >= w.expiresAt()) {
                it.remove();
                changed = true;
                if (emitExpire && w.level() == level) {
                    if (vfxCast == null) vfxCast = visualCast(player);
                    if (vfxCast != null) AbilityVisuals.dissipate(vfxCast, w.pos().add(0, 0.5, 0));
                }
            }
        }
        return changed;
    }

    private static void syncWedges(ServerPlayer player, int count) {
        PlayerData data = PlayerDataProvider.get(player);
        int clamped = Math.clamp(count, 0, MAX_WEDGES);
        if (data.getBuff(WEDGE_COUNTER_KEY) != clamped) {
            data.setBuff(WEDGE_COUNTER_KEY, clamped);
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
        }
    }

    private static Cast visualCast(ServerPlayer player) {
        AbilitySkill node = FirstGroupSkills.node("tianxing", 3);
        return node == null ? null : AbilityRuntime.context(player, node);
    }

    private static Vec3 resolveSafePosition(ServerPlayer player, ServerLevel level, Vec3 desired, Vec3 safeOrigin) {
        if (!Double.isFinite(desired.x) || !Double.isFinite(desired.y) || !Double.isFinite(desired.z)) return null;
        Vec3 clipped = desired;
        Vec3 from = safeOrigin.add(0, 0.9, 0);
        Vec3 to = desired.add(0, 0.9, 0);
        Vec3 delta = to.subtract(from);
        if (delta.lengthSqr() > 1.0E-6) {
            var hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.MISS) {
                Vec3 dir = delta.normalize();
                double dist = Math.max(0.0, from.distanceTo(hit.getLocation()) - 0.40);
                Vec3 pre = from.add(dir.scale(dist));
                clipped = new Vec3(pre.x, desired.y, pre.z);
            }
        }
        BlockPos checkBlock = BlockPos.containing(clipped);
        if (!level.hasChunkAt(checkBlock) || !level.getWorldBorder().isWithinBounds(checkBlock)) {
            clipped = safeOrigin;
            checkBlock = BlockPos.containing(clipped);
            if (!level.hasChunkAt(checkBlock) || !level.getWorldBorder().isWithinBounds(checkBlock)) return null;
        }
        var floor = level.clip(new ClipContext(
                new Vec3(clipped.x, clipped.y + 1.5, clipped.z),
                new Vec3(clipped.x, clipped.y - 3.0, clipped.z),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 settled = clipped;
        if (floor.getType() == HitResult.Type.BLOCK && floor.getDirection() == Direction.UP) {
            Vec3 candidate = new Vec3(clipped.x, floor.getLocation().y + 0.05, clipped.z);
            BlockPos inside = BlockPos.containing(candidate.add(0, 0.25, 0));
            if (level.getBlockState(inside).getCollisionShape(level, inside).isEmpty()) {
                settled = candidate;
            }
        } else {
            BlockPos inside = BlockPos.containing(settled.add(0, 0.25, 0));
            if (!level.getBlockState(inside).getCollisionShape(level, inside).isEmpty()) {
                settled = safeOrigin;
            }
        }
        return settled;
    }
}
