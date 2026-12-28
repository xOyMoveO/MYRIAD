package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import com.myriad.registry.ModAttributes;

final class Matrix extends QinuoRework.Art {
    Matrix(Definition def) { super(def); }
    @Override public void release(Cast c) {}

    private static final String PREFIX = "myriad:qinuo_matrix_";
    static void hit(QinuoState s, Drone gun, LivingEntity enemy, boolean reward) {
        long now = s.now();
        gun.lastHit = now;
        gun.lastTarget = enemy;
        Drone other = s.guns[1-gun.id];
        if (other.lastTarget != enemy || now - other.lastHit > 20) return;
        boolean ping = false;
        if (reward && now >= s.pairReady) {
            s.gain(6);
            s.pairReady = now + 40;
            s.lesson(2);
            ping = true;
        }
        if (!(gun.calibrated(s) || other.calibrated(s))) {
            if (ping) OrbitView.sound(s, enemy.position(), "resonance", .42f, 1.18f);
            return;
        }
        var armor = enemy.getAttribute(ModAttributes.PHYSICAL_DEFENSE);
        if (armor == null) {
            if (ping) OrbitView.sound(s, enemy.position(), "resonance", .42f, 1.18f);
            return;
        }
        var id = Identifier.parse(PREFIX + s.p.getUUID());
        if (!armor.hasModifier(id)) {
            armor.addTransientModifier(new AttributeModifier(id, -.08,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            ping = true;
        }
        if (ping) OrbitView.sound(s, enemy.position(), "resonance", .44f, 1.18f);
        s.shredded.put(enemy, now + 40);
    }

    static void expire(QinuoState s, long now) {
        s.shredded.entrySet().removeIf(e -> {
            if (e.getKey().isAlive() && now < e.getValue()) return false;
            var attr = e.getKey().getAttribute(ModAttributes.PHYSICAL_DEFENSE);
            if (attr != null) attr.removeModifier(Identifier.parse(PREFIX + s.p.getUUID()));
            return true;
        });
    }
}
