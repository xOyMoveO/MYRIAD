package com.myriad.character.ability;

import com.myriad.network.payload.AbilityVfxPayload;
import java.util.*;
import com.myriad.character.skills.lingyuan.SwordVfxGeometry;

/** Client-independent rules for ended flight/field instances and queued-frame expiry. */
public final class AbilityVisualLifetime {
    private record Skill(int owner, int theme, int variant) {
        Skill(AbilityVfxPayload p) { this(p.owner(), p.theme(), p.variant()); }
    }

    /** A generation is shared by particles born between two cancellations. */
    public static final class Generation {
        private boolean cancelled;
        private Generation() {}
    }

    private final Map<Skill, Generation> active = new HashMap<>();

    public Generation begin(AbilityVfxPayload p) {
        return active.computeIfAbsent(new Skill(p), ignored -> new Generation());
    }

    public boolean alive(Generation generation, AbilityVfxPayload p, long now) {
        return !generation.cancelled && !expired(p, now) && !finished(p, now);
    }

    public void cancel(AbilityVfxPayload p, long now) {
        if (p.angle() == 2) {
            end(p, now);
        } else if (p.angle() == 1) {
            Generation old = active.remove(new Skill(p));
            if (old != null) old.cancelled = true;
        } else {
            clearOwner(p.owner());
        }
    }

    private record Key(int owner,int theme,int variant,int instance){}
    private final Map<Key,Long> ended=new HashMap<>();
    private static Key key(AbilityVfxPayload p){return new Key(p.owner(),p.theme(),p.variant(),p.instance());}
    public void end(AbilityVfxPayload p,long now){
        prune(now);
        if(p.instance()>0)ended.put(key(p),now+(SwordVfxGeometry.persistent(p) ? 80 : 32));
    }
    public boolean finished(AbilityVfxPayload p,long now){
        if(p.instance()<=0||(p.kind()!=AbilityVfxGeometry.FLIGHT && !SwordVfxGeometry.persistent(p)
                &&!com.myriad.character.skills.qingluo.HerbVfxGeometry.persistent(p)
                &&!com.myriad.character.skills.hanze.IceBarrierVfxGeometry.persistent(p)
                &&!com.myriad.character.skills.fenjue.vfx.FlameRouteVfx.persistent(p)
                &&!com.myriad.character.skills.fenjue.vfx.FlameMajorVfx.persistent(p)
                &&!com.myriad.character.skills.keheng.KehengVfx.persistent(p)
                &&!com.myriad.character.skills.luoxia.LuoxiaGeometry.persistent(p)
                &&!com.myriad.character.skills.xuanchen.InkVfxGeometry.persistent(p)))return false;
        Long until=ended.get(key(p));return until!=null&&now<until;
    }
    /**
     * Renewable recipes share the clock used for absolute expiry. A received field must not
     * restart its weave or orbit when a later packet replaces it between particle ticks.
     * Leave short flight bodies and one-shot impacts on their receipt interpolation.
     */
    public static float visualAge(AbilityVfxPayload p, long now, float partial, int particleAge) {
        // A beam can arrive one tick before its predecessor expires. Keep it queued
        // until its own start instead of drawing both the last and first frames at once.
        if (p.kind()==AbilityVfxGeometry.BEAM && !p.personal() && now<p.started()) return -1;
        return switch (p.kind()) {
            case AbilityVfxGeometry.SEAL, AbilityVfxGeometry.PILLAR, AbilityVfxGeometry.SHIELD,
                    AbilityVfxGeometry.CHARGE, AbilityVfxGeometry.BEAM, AbilityVfxGeometry.WALL ->
                    Math.clamp(now - p.started() + partial, 0f, Math.nextDown((float)p.life()));
            // ParticleEngine.tick admits queued particles *after* ticking each group.
            // Age zero is already the first rendered interval. Subtracting another tick
            // freezes its entire first interval and leaves the tail cut off at expiry.
            case AbilityVfxGeometry.ARC, AbilityVfxGeometry.TRAIL, AbilityVfxGeometry.BURST ->
                    Math.max(0, particleAge + partial);
            // A moving body owns only the first interval of a server segment. The
            // queue can be drained at age one, so preserve that interval for the model.
            // Preview cursors also retain their original receipt timing.
            default -> Math.max(0, particleAge - 1 + partial);
        };
    }

    public static boolean expired(AbilityVfxPayload p,long now){return now-p.started()>=p.life();}
    public void prune(long now){ended.entrySet().removeIf(e->e.getValue()<=now);}
    public void clearOwner(int owner) {
        active.entrySet().removeIf(entry -> {
            if (entry.getKey().owner != owner) return false;
            entry.getValue().cancelled = true;
            return true;
        });
        ended.keySet().removeIf(k -> k.owner == owner);
    }

    public void clear() {
        active.values().forEach(generation -> generation.cancelled = true);
        active.clear();
        ended.clear();
    }
    public int retained(){return ended.size();}
}
