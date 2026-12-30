package com.myriad.game.combat;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.CombatImpactFeedback;
import com.myriad.combat.CombatImpactProfile;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.DamageContext;
import com.myriad.combat.DamageEventSystem;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.combat.CombatFeedbackChecks.Viewer;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.network.NetworkSetup;
import com.myriad.network.payload.HitFeedbackPayload;
import com.myriad.network.payload.HitFeedbackPayload.Contact;
import com.myriad.network.payload.HitFeedbackPayload.Strength;
import com.myriad.network.payload.HitFeedbackPayload.Target;
import com.myriad.network.payload.UiFeedbackPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModEntities;
import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;

/** B1 / B2, using the normal server receivers and a registered training dummy's independent HP. */
final class HitFeedbackChecks {
    private HitFeedbackChecks() {}

    static void verify(GameTestHelper h, Viewer sender, Viewer other) {
        wireAndCadence(h);
        var player = sender.player();
        var server = h.getLevel().getServer();
        var dummy = JiarenManager.createPracticeTarget(player);
        h.assertTrue(dummy.isSilent(), "Practice targets must never play villager sounds");
        var tower = new DefenseTowerEntity(ModEntities.DEFENSE_TOWER.get(), h.getLevel());
        var minion = new LaneMinionEntity(ModEntities.LANE_MINION.get(), h.getLevel());
        tower.setPos(dummy.position());
        minion.setPos(dummy.position());
        var crit = player.getAttribute(ModAttributes.CRIT_CHANCE);
        var leech = player.getAttribute(ModAttributes.SPELL_LIFESTEAL);
        double originalCrit = crit.getBaseValue(), originalLeech = leech.getBaseValue();
        float hp = player.getHealth();
        String legacy = System.getProperty("myriad.legacyHitFeedback");
        try {
            System.clearProperty("myriad.legacyHitFeedback");
            var cast = AbilityRuntime.context(player, FirstGroupSkills.node("tianxing", 2));
            begin(sender);
            dummy.setPermanentlyInvulnerable(true);
            cast.damage(dummy, 12, DamageCalc.Kind.TRUE);
            CombatImpactFeedback.confirmed(player, dummy, 0, true, false, 0, true);
            CombatImpactFeedback.confirmed(player, player, 0, true, false, 1, false);
            CombatImpactFeedback.confirmed(player, other.player(), 0, true, false, 1, false);
            CombatImpactFeedback.flush(server);
            h.assertTrue(sender.latest(HitFeedbackPayload.class) == null && audio(sender) == 0,
                    "Miss, self, ally and immune contacts produce neither marker nor contact audio");
            dummy.setPermanentlyInvulnerable(false);

            begin(sender);
            ModShieldSystem.grant(dummy, "test-a", 10, 60);
            ModShieldSystem.grant(dummy, "test-b", 30, 80);
            h.assertTrue(cast.damage(dummy, 12, DamageCalc.Kind.TRUE), "Full block still triggers the ability receipt");
            marker(h, sender, Target.HERO, Contact.BLOCK, false);
            h.assertTrue(ModShieldSystem.value(dummy) == 28 && JiarenManager.hp(dummy.getUUID()) == JiarenManager.MAX_HP
                    && sender.latest(NetworkSetup.DamageFloatPayload.class) == null,
                    "Depleting one layer is not breaking the remaining shield");

            begin(sender);
            h.assertTrue(cast.damage(dummy, 45, DamageCalc.Kind.TRUE), "Mixed shield/HP receipt");
            marker(h, sender, Target.HERO, Contact.BREAK, false);
            h.assertTrue(count(sender, NetworkSetup.DamageFloatPayload.class) == 1
                            && sender.latest(NetworkSetup.DamageFloatPayload.class).amount() == 17
                            && JiarenManager.hp(dummy.getUUID()) == JiarenManager.MAX_HP - 17
                            && audio(sender) == 1 && sender.latest(UiFeedbackPayload.class).kind() == UiFeedbackPayload.SHIELD_BREAK,
                    "Only actual HP loss floats; the 28+17 contact has one private break sound");

            begin(sender);
            DamageContext.playedShieldBreak(dummy); // Active shatter may run outside an incoming transaction.
            ModShieldSystem.grantMaxSource(dummy, "owned", 9, 60, source -> DamageContext.playedShieldBreak(dummy));
            cast.damage(dummy, 13, DamageCalc.Kind.TRUE);
            marker(h, sender, Target.HERO, Contact.BREAK, false);
            h.assertTrue(audio(sender) == 0, "An already played shield break owns the cue, without a shared duplicate");

            begin(sender);
            ModShieldSystem.grant(dummy, "test", 20, 60);
            dummy.setInvisible(true);
            cast.damage(dummy, 25, DamageCalc.Kind.TRUE);
            marker(h, sender, Target.GENERIC, Contact.HIT, false);
            h.assertTrue(sender.latest(NetworkSetup.DamageFloatPayload.class) == null
                    && sender.latest(NetworkSetup.TargetHealthPayload.class) == null
                    && sender.latest(NetworkSetup.JiarenHpPayload.class) == null
                    && sender.latest(UiFeedbackPayload.class).kind() != UiFeedbackPayload.SHIELD_BREAK,
                    "Invisible targets disclose no coordinates, ID or shield state");
            dummy.setInvisible(false);

            begin(sender);
            var absorbed = new DamageContext(dummy, dummy.damageSources().mobAttack(tower), 7);
            ModShieldSystem.grant(dummy, "tower", 7, 60);
            DamageEventSystem.onIncomingDamage(absorbed);
            DamageEventSystem.onDamageApplied(absorbed, 0);
            var result = absorbed.result();
            h.assertTrue(result != null && result.source().getEntity() == tower && result.healthLoss() == 0
                    && result.absorbed() == 7 && result.shieldBroken(), "Full shield result retains a non-player source");
            CombatImpactFeedback.confirmed(player, tower, 0, false, false, 10, false);
            marker(h, sender, Target.STRUCTURE, Contact.HIT, false);
            h.assertTrue(sender.latest(UiFeedbackPayload.class).kind() == CombatImpactProfile.STRUCTURE.payload(false),
                    "Tower contact uses structure audio");

            begin(sender);
            crit.setBaseValue(100);
            dummy.damageCooldownTime = 0;
            ModShieldSystem.grant(dummy, "crit", 1000, 80);
            DamageCalc.dealPhysicalBladeHit(player, dummy, 10);
            marker(h, sender, Target.HERO, Contact.BLOCK, true);
            ModShieldSystem.clearFor(dummy.getUUID());
            crit.setBaseValue(0);

            begin(sender);
            leech.setBaseValue(20);
            player.setHealth(hp / 2);
            float before = player.getHealth();
            CombatImpactFeedback.confirmed(player, minion, 0, true, false, 10, false);
            for (int i = 0; i < 2; i++)
                h.assertTrue(cast.damageRapid(dummy, 5, DamageCalc.Kind.MAGIC), "Both magic contacts remain confirmed");
            marker(h, sender, Target.HERO, Contact.HIT, false);
            h.assertTrue(count(sender, NetworkSetup.DamageFloatPayload.class) == 2
                            && Math.abs(player.getHealth() - before - .33f) < .002f
                            && sender.latest(UiFeedbackPayload.class).kind() == CombatImpactProfile.ARCANE.payload(false),
                    "Same-tick minion critical cannot contaminate hero/audio; both 5-damage hits leech individually");

            begin(sender);
            CombatImpactFeedback.confirmed(player, dummy, 1, false, true, 2, false);
            CombatImpactFeedback.confirmed(player, dummy, 1, false, true, 2, false);
            CombatImpactFeedback.confirmed(player, minion, 0, false, false, 10, false);
            CombatImpactFeedback.flush(server);
            h.assertTrue(sender.latest(HitFeedbackPayload.class).strength() == Strength.FIRST_PULSE,
                    "First effective periodic contact is distinct from later weak pulses");

            begin(sender);
            var periodic = AbilityRuntime.context(player, FirstGroupSkills.node("yinzhe", 2));
            periodic.damage(dummy, 3, DamageCalc.Kind.MAGIC, false);
            CombatImpactFeedback.flush(server);
            h.assertTrue(sender.latest(HitFeedbackPayload.class).strength() == Strength.FIRST_PULSE,
                    "A real indirect ability damage event starts the periodic series");
            begin(sender);
            var night = AbilityRuntime.context(player, FirstGroupSkills.node("yingxiao", 2));
            ModShieldSystem.grant(dummy, "night", 8, 60);
            night.damage(dummy, 12, DamageCalc.Kind.TRUE);
            marker(h, sender, Target.HERO, Contact.BREAK, false);
            h.assertTrue(audio(sender) == 0, "Role-owned Night contact gets no second impact sound");

            begin(sender);
            System.setProperty("myriad.legacyHitFeedback", "true");
            CombatImpactFeedback.confirmed(player, dummy, 1, true, false, 5, true);
            CombatImpactFeedback.flush(server);
            h.assertTrue(legacy(sender) == 1 && sender.latest(HitFeedbackPayload.class) == null,
                    "Server rollback sends only one legacy marker");
            h.assertTrue(other.latest(HitFeedbackPayload.class) == null && legacy(other) == 0, "Markers are private");
            begin(sender);
            CombatImpactFeedback.confirmed(player, dummy, 1, true, false, 5, true);
            DamageEventSystem.clearFor(player.getUUID());
            CombatImpactFeedback.flush(server);
            h.assertTrue(legacy(sender) == 0 && sender.latest(HitFeedbackPayload.class) == null,
                    "Disconnect/reset discards pending feedback");
            System.out.println("[MYRIAD-HIT-FEEDBACK] PASS B1/B2 single-byte codec, shield/health, tower, privacy, crit, leech, pulse, role audio and rollback");
        } finally {
            if (legacy == null) System.clearProperty("myriad.legacyHitFeedback");
            else System.setProperty("myriad.legacyHitFeedback", legacy);
            DamageEventSystem.clearFor(player.getUUID());
            crit.setBaseValue(originalCrit);
            leech.setBaseValue(originalLeech);
            player.setHealth(hp);
            ModShieldSystem.clearFor(dummy.getUUID());
            JiarenManager.discardPracticeTarget(player, dummy);
            tower.discard();
            minion.discard();
        }
    }

    static void begin(Viewer sender) {
        DamageEventSystem.clearFor(sender.player().getUUID());
        sender.packets().clear();
    }

    static void marker(GameTestHelper h, Viewer sender, Target target, Contact contact, boolean crit) {
        CombatImpactFeedback.flush(h.getLevel().getServer());
        CombatImpactFeedback.flush(h.getLevel().getServer());
        var hit = sender.latest(HitFeedbackPayload.class);
        h.assertTrue(count(sender, HitFeedbackPayload.class) == 1 && legacy(sender) == 0 && hit.target() == target
                        && hit.contact() == contact && hit.critical() == crit,
                "Single " + target + "/" + contact + " crit=" + crit + " marker, got " + hit);
    }

    private static long count(Viewer viewer, Class<?> type) {
        return viewer.packets().stream().filter(type::isInstance).count();
    }

    private static long audio(Viewer viewer) {
        return viewer.packets().stream().filter(p -> p instanceof UiFeedbackPayload ui &&
                (ui.kind() == UiFeedbackPayload.SHIELD_BREAK || CombatImpactProfile.isPayload(ui.kind()))).count();
    }

    private static long legacy(Viewer viewer) {
        return viewer.packets().stream().filter(p -> p instanceof UiFeedbackPayload ui && (ui.kind() == 5 || ui.kind() == 6)).count();
    }

    private static void wireAndCadence(GameTestHelper h) {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        int accepted = 0;
        try {
            for (int bits = 0; bits < 256; bits++) {
                buf.clear();
                buf.writeByte(bits);
                HitFeedbackPayload hit;
                try {
                    hit = HitFeedbackPayload.CODEC.decode(buf);
                } catch (IllegalArgumentException malformed) {
                    continue;
                }
                accepted++;
                buf.clear();
                HitFeedbackPayload.CODEC.encode(buf, hit);
                h.assertTrue(buf.readableBytes() == 1 && buf.readUnsignedByte() == bits, "Exact marker round trip");
            }
        } finally { buf.release(); }
        h.assertTrue(accepted == 78, "Reject unknown enum fields and generic targets with shield flags");
        var cadence = new CombatImpactFeedback.Cadence();
        var unit = new HitFeedbackPayload(Target.UNIT, Contact.HIT, false, Strength.DIRECT);
        var hero = new HitFeedbackPayload(Target.HERO, Contact.HIT, false, Strength.DIRECT);
        var weak = new HitFeedbackPayload(Target.HERO, Contact.HIT, false, Strength.WEAK);
        var structure = new HitFeedbackPayload(Target.STRUCTURE, Contact.HIT, false, Strength.DIRECT);
        h.assertTrue(weak.priority() < unit.priority() && weak.priority() < structure.priority()
                        && structure.priority() < hero.priority(), "Weak hero poison never steals a direct hit");
        h.assertTrue(cadence.marker(0, unit) && cadence.audio(0, unit) && !cadence.marker(0, hero)
                && cadence.marker(1, hero) && !cadence.audio(1, hero) && !cadence.marker(2, unit)
                && cadence.marker(3, unit), "Two-tick marker gate upgrades separately from audio");
        h.assertTrue(cadence.strength("venom", true, 0) == Strength.FIRST_PULSE
                && cadence.strength("venom", true, 20) == Strength.WEAK
                && cadence.strength("venom", true, 40) == Strength.WEAK
                && cadence.strength("venom", true, 81) == Strength.FIRST_PULSE, "Venom sequence and reset");
        h.assertTrue(cadence.marker(5, weak) && !cadence.marker(10, weak) && cadence.marker(11, weak)
                && !cadence.audio(11, weak) && cadence.marker(12, unit), "Six-tick weak cue, no heavy sound");
    }
}
