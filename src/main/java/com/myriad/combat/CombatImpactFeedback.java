package com.myriad.combat;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.fenjue.vfx.FlameHitVisuals;
import com.myriad.character.skills.yingxiao.NightAudio;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.EnemyHealthPayload.Kind;
import com.myriad.network.payload.HitFeedbackPayload;
import com.myriad.network.payload.HitFeedbackPayload.Contact;
import com.myriad.network.payload.HitFeedbackPayload.Strength;
import com.myriad.network.payload.HitFeedbackPayload.Target;
import com.myriad.network.payload.UiFeedbackPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;

/** Role visuals and gameplay stay per-contact. Only the attacker's personal UI and shared audio compete. */
public final class CombatImpactFeedback {
    private static final Map<ServerPlayer, Window> WINDOWS = new WeakHashMap<>();
    private static final int SILENT = -1;

    private CombatImpactFeedback() {}

    /** null also withholds coordinate-bearing floats. GENERIC is a visible, unclassified creature. */
    static Target visibleTarget(ServerPlayer viewer, LivingEntity target) {
        if (viewer instanceof AiHeroPlayer || viewer.isSpectator() || !viewer.isAlive()
                || viewer.level() != target.level() || target.isSpectator()
                || (target.isInvisibleTo(viewer) || target.isInvisible() && !target.isCurrentlyGlowing())
                    && !VisionSystem.teamTrueSight(viewer, target)
                || !viewer.level().getServer().isRunning()) return null;
        double distance = viewer.distanceToSqr(target);
        if (!Kind.HERO.visible(distance)) return null;
        if (target instanceof ServerPlayer player) {
            if (!VisionSystem.canSee(viewer, target) || !viewer.hasLineOfSight(target)) return null;
            return FirstGroupSkills.active(PlayerDataProvider.get(player).getCharacterId()) ? Target.HERO : Target.GENERIC;
        }
        if (!VisionSystem.canSeePosition(viewer, target.position())) return null;
        if (LaneSystem.isBuilding(target)) {
            // An eight-block tower may have a visible base even with its crown covered.
            boolean visible = viewer.hasLineOfSight(target) || viewer.hasLineOfSight(target,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target.getY() + 1.5);
            return visible ? Target.STRUCTURE : null;
        }
        if (!viewer.hasLineOfSight(target)) return null;
        if (JiarenManager.isJiaren(target.getUUID())) return JiarenManager.mayEdit(viewer, target) ? Target.HERO : null;
        if (target instanceof LaneMinionEntity) return Kind.MINION.visible(distance) ? Target.UNIT : null;
        var monster = MonsterManager.typeOf(target);
        if (monster == null) return Target.GENERIC;
        if (monster.isLargeBoss()) return Target.BOSS;
        return Kind.MONSTER.visible(distance) ? Target.UNIT : null;
    }

    public static void confirmed(ServerPlayer attacker, LivingEntity target, int damageType, boolean critical,
                                 boolean periodic, float effective, boolean shield) {
        if (!Float.isFinite(effective) || effective <= 0) return;
        confirm(attacker, target, damageType, critical, periodic, effective, shield ? Contact.BLOCK : Contact.HIT,
                "", false, visibleTarget(attacker, target));
    }

    /** An active shatter spends the shield outside ordinary damage and already owns its break cue. */
    public static void shattered(ServerPlayer attacker, LivingEntity target, float amount) {
        confirm(attacker, target, 0, false, false, amount, Contact.BREAK, "", true, visibleTarget(attacker, target));
    }

    static void confirmed(ServerPlayer attacker, DamageContext.Settlement result, int damageType, Target visible) {
        Contact contact = result.shieldBroken() ? Contact.BREAK : result.absorbed() > 0 ? Contact.BLOCK : Contact.HIT;
        confirm(attacker, result.target(), damageType, result.critical(), result.periodic(),
                result.healthLoss() + result.absorbed(), contact, result.abilitySource(), result.shieldBreakSound(), visible);
    }

    private static void confirm(ServerPlayer attacker, LivingEntity target, int damageType, boolean critical,
                                boolean periodic, float effective, Contact contact, String abilitySource,
                                boolean ownedBreak, Target visible) {
        if (!ModState.isActiveFor(attacker) || !Float.isFinite(effective) || effective <= 0
                || !SkillTargets.hostile(attacker, target)) return;
        var role = CharacterType.byId(PlayerDataProvider.get(attacker).getCharacterId());
        if (role == null) return;
        if (visible != null || attacker instanceof AiHeroPlayer)
            FlameHitVisuals.confirmed(attacker, target, critical, periodic, effective);
        if (attacker instanceof AiHeroPlayer || attacker.isSpectator() || !attacker.isAlive()) return;

        Target kind = visible == null ? Target.GENERIC : visible;
        if (kind == Target.GENERIC) contact = Contact.HIT;
        var window = WINDOWS.get(attacker);
        if (window == null || !window.current(attacker)) {
            window = new Window(attacker);
            WINDOWS.put(attacker, window);
        }
        long now = attacker.level().getServer().getTickCount();
        Strength strength = window.cadence.strength(abilitySource, periodic, now);
        var marker = new HitFeedbackPayload(kind, contact, critical, strength);
        if (window.best != null && window.best.priority() >= marker.priority()) return;
        window.best = marker;
        if (NightAudio.ownsImpact(abilitySource) || ownedBreak || strength == Strength.WEAK) {
            window.audio = SILENT;
        } else if (contact == Contact.BREAK) {
            window.audio = UiFeedbackPayload.SHIELD_BREAK;
        } else {
            window.audio = CombatImpactProfile.choose(role, damageType, critical,
                    kind == Target.STRUCTURE, contact == Contact.BLOCK).payload(critical);
        }
    }

    /** Independent visual and audio clocks. A 20-tick poison pulse remains part of the same effect. */
    public static final class Cadence {
        private static final int PULSE_QUIET_TICKS = 40;
        private final Map<String, Long> pulses = new HashMap<>();
        private long markerAt = Long.MIN_VALUE, weakAt = Long.MIN_VALUE, audioAt = Long.MIN_VALUE;
        private int priority;
        private boolean criticalAudio;

        public Strength strength(String skill, boolean periodic, long now) {
            if (!periodic) return Strength.DIRECT;
            Long previous = pulses.put(skill, now);
            return previous == null || now < previous || now - previous > PULSE_QUIET_TICKS
                    ? Strength.FIRST_PULSE : Strength.WEAK;
        }

        public boolean marker(long now, HitFeedbackPayload hit) {
            boolean weak = hit.strength() == Strength.WEAK;
            if (markerAt == now || weak && weakAt != Long.MIN_VALUE && now >= weakAt && now - weakAt < 6) return false;
            if (markerAt != Long.MIN_VALUE && now >= markerAt && now - markerAt < 2
                    && (weak || hit.priority() <= priority)) return false;
            markerAt = now;
            priority = hit.priority();
            if (weak) weakAt = now;
            return true;
        }

        public boolean audio(long now, HitFeedbackPayload hit) {
            boolean strong = hit.critical() || hit.contact() == Contact.BREAK;
            if (hit.strength() == Strength.WEAK || !CombatImpactProfile.allow(now, audioAt, criticalAudio,
                    strong, hit.strength() != Strength.DIRECT)) return false;
            audioAt = now;
            criticalAudio = strong;
            return true;
        }
    }

    private static final class Window {
        final Cadence cadence = new Cadence();
        final ResourceKey<Level> dimension;
        final String session = ModState.session();
        final GameManager.Phase phase = phase();
        final String role;
        HitFeedbackPayload best;
        int audio;

        Window(ServerPlayer player) {
            dimension = player.level().dimension();
            role = PlayerDataProvider.get(player).getCharacterId();
        }

        private static GameManager.Phase phase() {
            return GameManager.get() == null ? null : GameManager.get().getPhase();
        }

        boolean current(ServerPlayer player) {
            return !player.isRemoved() && !player.isSpectator() && player.isAlive() && ModState.isActiveFor(player)
                    && dimension.equals(player.level().dimension()) && session.equals(ModState.session())
                    && phase == phase() && role.equals(PlayerDataProvider.get(player).getCharacterId());
        }

        void send(ServerPlayer player, long now) {
            if (best == null) return;
            if (cadence.marker(now, best)) {
                if (Boolean.getBoolean("myriad.legacyHitFeedback")) {
                    Packets.sendToPlayer(player, new UiFeedbackPayload(best.critical() ? 6 : 5));
                } else {
                    Packets.sendToPlayer(player, best);
                }
            }
            if (audio != SILENT && cadence.audio(now, best)) Packets.sendToPlayer(player, new UiFeedbackPayload(audio));
            best = null;
        }
    }

    /** Run after all gameplay tick callbacks, including residual poison and AI actions. */
    public static void flush(MinecraftServer server) {
        var entries = WINDOWS.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            var player = entry.getKey();
            if (player == null || player.level().getServer() != server || !entry.getValue().current(player)) entries.remove();
            else entry.getValue().send(player, server.getTickCount());
        }
    }

    static void clearFor(UUID playerId) {
        WINDOWS.keySet().removeIf(player -> player.getUUID().equals(playerId));
    }

    static void clearAll() {
        WINDOWS.clear();
    }
}
