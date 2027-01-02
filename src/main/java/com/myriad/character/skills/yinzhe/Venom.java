package com.myriad.character.skills.yinzhe;

import com.myriad.game.arena.JiarenManager;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.LaneSystem;
import net.minecraft.world.entity.LivingEntity;

/** One clock per caster and host. Reapplication never postpones a damage pulse. */
final class Venom {
    int layers;
    long pulse, decay, expires, protectedUntil, hiveSpread, received, counter;
    int drops;
    private final long[] spreadReady = new long[3];

    boolean cross(int before, int tier, long now) {
        int threshold = (tier + 1) * 5;
        if (before >= threshold || layers < threshold || now < spreadReady[tier]) return false;
        spreadReady[tier] = now + 100;
        return true;
    }

    boolean cooling(long now) {
        return spreadReady[0] > now || spreadReady[1] > now || spreadReady[2] > now;
    }
    boolean mature() { return layers == 15; }

    void apply(long now, int count, int cap) {
        if (layers == 0) pulse = now + 20;
        if (now < protectedUntil) cap = Math.min(cap, 14);
        if (mature()) return;
        layers = Math.max(layers, Math.min(cap, layers + count));
        refresh(now);
        if (mature()) {
            expires = now + 120;
        }
    }

    void refresh(long now) {
        decay = now + 80;
        drops = 0;
    }

    void cleanse(long now) {
        if (mature()) {
            layers = 3;
            protectedUntil = now + 40;
            refresh(now);
        } else layers = 0;
    }

    void age(long now) {
        if (mature()) {
            if (now >= expires) {
                layers = 8;
                refresh(now);
            }
        } else if (now >= decay) {
            layers = Math.max(0, layers - (drops++ < 3 ? 2 : 3));
            decay += 20;
        }
    }

    static float damage(int n, float attack, float hp) {
        if (n < 5) return .02f * attack * n;
        if (n < 10) return .025f * attack * n;
        if (n < 15) return .03f * attack * n + .005f * hp;
        return .5f * attack + .01f * hp;
    }

    static float hp(LivingEntity t, boolean max) {
        if (JiarenManager.isJiaren(t.getUUID())) return max ? JiarenManager.MAX_HP : JiarenManager.hp(t.getUUID());
        if (MonsterManager.isMonster(t)) return max ? MonsterManager.modMaxHealth(t) : MonsterManager.modHealth(t);
        if (LaneSystem.isManaged(t)) return max ? LaneSystem.maxHealth(t) : LaneSystem.health(t);
        return max ? t.getMaxHealth() : t.getHealth();
    }

    static boolean boss(LivingEntity t) {
        return MonsterManager.isMonster(t) && MonsterManager.LARGE_BOSSES.contains(MonsterManager.typeOf(t));
    }

    float tickDamage(float attack, LivingEntity t, boolean swarm) {
        float hp = hp(t, true);
        if (boss(t)) hp = Math.min(hp, mature() ? 2000 : 4000);
        else if (LaneSystem.isManaged(t) || MonsterManager.isMonster(t)) hp = Math.min(hp * .5f, 1000);
        return damage(layers, attack, hp) * (mature() && swarm ? .8f : 1);
    }
}
