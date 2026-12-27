package com.myriad.game.combat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.DamageContext;
import com.myriad.combat.DamageEventSystem;
import com.myriad.combat.HurtDirection;
import com.myriad.combat.HurtDirection.Octant;
import com.myriad.combat.HurtDirection.Source;
import com.myriad.combat.HurtDirection.Weight;
import com.myriad.combat.IncomingDamage;
import com.myriad.combat.NpcCombat;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.game.Faction;
import com.myriad.game.combat.CombatFeedbackChecks.Viewer;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.NetworkSetup.HurtFeedbackPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.registry.ModEntities;
import io.netty.buffer.Unpooled;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** C1/C2: real damage pipeline, exact bytes on the recipient, and personal visibility before reveal. */
final class HurtDirectionChecks {
    private HurtDirectionChecks() {}

    static void verify(GameTestHelper h, Viewer caster, Viewer recipient, Viewer observer) throws ReflectiveOperationException {
        checkWire(h);
        var owner = caster.player();
        var target = recipient.player();
        var start = owner.position();
        var center = target.position();
        float initial = target.getHealth();
        String rollback = System.getProperty("myriad.disableHurtDirection");
        try {
            System.clearProperty("myriad.disableHurtDirection");
            ModShieldSystem.grant(target, "directions", 1000, 200);
            caster.packets().clear();
            observer.packets().clear();
            for (int i = 0; i < 8; i++) {
                double angle = i * Math.PI / 4;
                owner.setPos(center.add(Math.sin(angle) * 1.8, 0, -Math.cos(angle) * 1.8));
                var hit = strike(h, owner, recipient);
                h.assertTrue(hit.direction().equals(new HurtDirection(Octant.values()[i], Source.HERO, Weight.SHIELD))
                        && !hit.playSound() && hit.healthDamage() == 0, "Shield contact in octant " + i + ": " + hit);
            }
            h.assertTrue(target.getHealth() == initial && caster.latest(HurtFeedbackPayload.class) == null
                    && observer.latest(HurtFeedbackPayload.class) == null, "Only the struck player receives bodily feedback");
            owner.setPos(center.add(2, 0, 0));
            var from = target.getEyePosition().add(0, 0, -1.2);
            var to = target.getEyePosition();
            var flight = IncomingDamage.flight(owner, target, from, to, () -> strike(h, owner, recipient));
            h.assertTrue(flight.direction().source() == Source.PROJECTILE && flight.direction().octant() == Octant.NORTH,
                    "Northbound origin stays north after the shooter moved east: " + flight);
            var zero = IncomingDamage.flight(owner, target, to, to, () -> strike(h, owner, recipient));
            unknown(h, zero, "No horizontal velocity");
            owner.setInvisible(true);
            unknown(h, IncomingDamage.flight(owner, target, from, to, () -> strike(h, owner, recipient)),
                    "A visible projectile cannot expose an invisible shooter");
            owner.setInvisible(false);
            brush(h, owner, recipient, from, to);

            var cast = AbilityRuntime.context(owner, FirstGroupSkills.node("tianxing", 3));
            for (boolean direct : new boolean[]{true, false}) {
                recipient.packets().clear();
                target.damageCooldownTime = 0;
                cast.damage(target, 6, DamageCalc.Kind.TRUE, direct);
                unknown(h, only(h, recipient), direct ? "Unattributed area" : "Periodic, delayed or secondary");
            }
            recipient.packets().clear();
            target.damageCooldownTime = 0;
            NpcCombat.environmentHit(target, 3, DamageCalc.Kind.TRUE);
            unknown(h, only(h, recipient), "Environment");
            tower(h, recipient);
            ModShieldSystem.clearFor(target);
            ModShieldSystem.grantMaxSource(target, "break", 5, 50, source -> DamageContext.playedShieldBreak(target));
            recipient.packets().clear();
            target.damageCooldownTime = 0;
            DamageCalc.dealBasicDamage(owner, target, 7, DamageCalc.Kind.TRUE);
            var broken = only(h, recipient);
            h.assertTrue(broken.healthDamage() == 2 && !broken.playSound() && broken.direction().weight() == Weight.NORMAL,
                    "One mixed hit, actual life loss only, role-owned break audio stays exclusive: " + broken);
            System.setProperty("myriad.disableHurtDirection", "true");
            var fallback = strike(h, owner, recipient);
            unknown(h, fallback, "Rollback");
            h.assertTrue(fallback.playSound() && fallback.healthDamage() > 0, "Rollback preserves old flash and audio");

            System.clearProperty("myriad.disableHurtDirection");
            recipient.packets().clear();
            target.setCamera(observer.player());
            var watching = new DamageContext(target, target.damageSources().playerAttack(owner), 1);
            DamageEventSystem.onIncomingDamage(watching);
            DamageEventSystem.onDamageApplied(watching, 1);
            h.assertTrue(recipient.latest(HurtFeedbackPayload.class) == null, "A following camera receives no personal receipt");
            System.out.println("[MYRIAD-HURT-DIRECTION] PASS C1/C2 8 octants, projectile vs shooter, "
                    + "hidden before reveal, full shield, tower, area/DoT, callback audio, follow, rollback and 9-byte wire");
        } finally {
            if (rollback == null) System.clearProperty("myriad.disableHurtDirection");
            else System.setProperty("myriad.disableHurtDirection", rollback);
            target.setCamera(target);
            target.setPos(center);
            owner.setPos(start);
            owner.setInvisible(false);
            target.setHealth(initial);
            target.damageCooldownTime = 0;
            ModShieldSystem.clearFor(target);
            DamageEventSystem.clearFor(owner.getUUID());
            DeathRecaps.forget(target.getUUID());
            VisionSystem.clearPlayer(owner);
            VisionSystem.clearPlayer(target);
            caster.packets().clear();
            recipient.packets().clear();
            observer.packets().clear();
        }
    }

    private static HurtFeedbackPayload strike(GameTestHelper h, ServerPlayer owner, Viewer recipient) {
        recipient.packets().clear();
        recipient.player().damageCooldownTime = 0;
        DamageCalc.dealBasicDamage(owner, recipient.player(), 2, DamageCalc.Kind.TRUE);
        return only(h, recipient);
    }

    private static HurtFeedbackPayload only(GameTestHelper h, Viewer recipient) {
        var packets = recipient.packets().stream().filter(HurtFeedbackPayload.class::isInstance).toList();
        h.assertTrue(packets.size() == 1, "Expected exactly one personal hurt receipt, got " + packets);
        return (HurtFeedbackPayload) packets.getFirst();
    }

    private static void unknown(GameTestHelper h, HurtFeedbackPayload hit, String reason) {
        h.assertTrue(hit.direction().equals(HurtDirection.UNKNOWN) && hit.direction().flags(hit.playSound()) <= 1,
                reason + " grants no direction, category, position or weight: " + hit);
    }

    @SuppressWarnings("unchecked")
    private static void brush(GameTestHelper h, ServerPlayer hero, Viewer victim, Vec3 from, Vec3 to)
            throws ReflectiveOperationException {
        var field = VisionSystem.class.getDeclaredField("BRUSHES");
        field.setAccessible(true);
        var saved = new LinkedHashMap<>((Map<String, VisionSystem.BrushDraft>) field.get(null));
        try {
            var pos = hero.blockPosition();
            var brush = new JsonObject();
            brush.addProperty("id", "covered");
            for (int i = 1; i <= 2; i++) {
                brush.addProperty("x" + i, pos.getX());
                brush.addProperty("y" + i, pos.getY());
                brush.addProperty("z" + i, pos.getZ());
            }
            var root = new JsonObject();
            var entries = new JsonArray();
            entries.add(brush);
            root.add("brushes", entries);
            VisionSystem.activateBrushes(VisionSystem.decodeBrushes(root));
            VisionSystem.clearPlayer(hero);
            h.assertTrue(!VisionSystem.personallySeesHero(victim.player(), hero), "Shooter is concealed before impact");
            IncomingDamage.flight(hero, victim.player(), from, to, () -> {
                unknown(h, strike(h, hero, victim), "Enclosing brush takes precedence over a visible projectile");
                h.assertTrue(VisionSystem.personallySeesHero(victim.player(), hero),
                        "The same damage now reveals the shooter, too late to disclose the first direction");
                unknown(h, strike(h, hero, victim), "Nested damage cannot inherit the hidden first projectile");
                return null;
            });
        } finally { VisionSystem.activateBrushes(saved); }
    }

    @SuppressWarnings("unchecked")
    private static void tower(GameTestHelper h, Viewer recipient) throws ReflectiveOperationException {
        var tower = new DefenseTowerEntity(ModEntities.DEFENSE_TOWER.get(), h.getLevel());
        var victim = recipient.player();
        tower.setPos(victim.position().add(-2, 0, 0));
        var unitsField = LaneSystem.class.getDeclaredField("UNITS");
        unitsField.setAccessible(true);
        var units = (Map<UUID, Object>) unitsField.get(null);
        try {
            var state = Class.forName(LaneSystem.class.getName() + "$UnitState")
                    .getDeclaredConstructor(LaneSystem.Kind.class, Faction.class, LaneSystem.Lane.class,
                            int.class, List.class, float.class);
            state.setAccessible(true);
            units.put(tower.getUUID(), state.newInstance(LaneSystem.Kind.TOWER, Faction.GUARDIAN, LaneSystem.Lane.MID, 1, null, 100f));
            var setTeam = DefenseTowerEntity.class.getDeclaredMethod("setTowerFaction", Faction.class);
            setTeam.setAccessible(true);
            setTeam.invoke(tower, Faction.GUARDIAN);
            recipient.packets().clear();
            victim.damageCooldownTime = 0;
            NpcCombat.towerHit(victim, tower, 7, 0, DamageCalc.Kind.TRUE);
            var hit = only(h, recipient);
            h.assertTrue(hit.direction().equals(new HurtDirection(Octant.WEST, Source.TOWER, Weight.SHIELD))
                    && !hit.playSound(), "A registered visible tower can hit a full shield: " + hit);
            units.remove(tower.getUUID());
            victim.damageCooldownTime = 0;
            recipient.packets().clear();
            NpcCombat.towerHit(victim, tower, 7, 0, DamageCalc.Kind.TRUE);
            unknown(h, only(h, recipient), "Unpublished tower");
        } finally {
            units.remove(tower.getUUID());
            tower.discard();
        }
    }

    private static void checkWire(GameTestHelper h) {
        h.assertTrue(HurtDirection.quantize(0, 0) == Octant.UNKNOWN
                && HurtDirection.quantize(Double.NaN, 1) == Octant.UNKNOWN
                && HurtDirection.weight(15, 100) == Weight.HEAVY
                && HurtDirection.weight(14.99f, 100) == Weight.NORMAL, "Malformed vectors and exact 15% boundary");
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            int accepted = 0;
            for (int bits = 0; bits < 256; bits++) {
                int tier = (bits >> 3) & 3;
                float health = tier == 1 ? 0 : tier == 2 ? 14 : 15;
                buf.clear();
                buf.writeFloat(health).writeFloat(100).writeByte(bits);
                HurtFeedbackPayload decoded;
                try {
                    decoded = HurtFeedbackPayload.STREAM_CODEC.decode(buf);
                } catch (IllegalArgumentException invalid) {
                    continue;
                }
                accepted++;
                h.assertTrue(!buf.isReadable(), "The receipt consumes its exact envelope");
                buf.clear();
                HurtFeedbackPayload.STREAM_CODEC.encode(buf, decoded);
                h.assertTrue(buf.readableBytes() == 9 && buf.getUnsignedByte(8) == bits, "Canonical 9-byte wire");
            }
            h.assertTrue(accepted == 122, "2 unknown and 24 sources/octants x 5 valid sound/impact combinations");
        } finally { buf.release(); }
    }
}
