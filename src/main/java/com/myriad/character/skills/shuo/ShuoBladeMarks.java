package com.myriad.character.skills.shuo;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 居合·朔的【居合刀痕】与【归鞘落锁】引擎。
 * 「收鞘·一闪」「出鞘·回风纳刀」「满势·残月三式」留下的刀痕持续 3 秒；
 * 朔完成完整归鞘落锁（右键归鞘、回风纳刀、无声一线/残月收尾或鞘返反击瞬归）时立即引爆全场 24 格内刀痕并附加 +20% 断生增伤；
 * 若未主动归鞘，刀痕在到期时按基础伤害自动结算。
 */
public final class ShuoBladeMarks {
    public static final int MARK_DURATION_TICKS = 60, MAX_DURATION = 100, SWEEP_EXTENSION = 20, TAILWIND_EXTENSION = 15;
    public static final double DETONATE_RANGE = 24.0;
    public static final float SHEATHE_LOCK_BONUS = 0.20f;
    public static final int MAX_MARKS_PER_TARGET = 4;
    public static final String HUD_COUNT_KEY = "g1_shuo_marks";

    private static final class Mark {
        final UUID targetId;
        final WeakReference<LivingEntity> targetRef;
        final int skillIndex;
        final float baseDamage;
        final float slow;
        final int slowTicks;
        final long limit;
        long expiresAt;
        boolean tailwind,enhanced;

        Mark(LivingEntity target, int skillIndex, float baseDamage, float slow, int slowTicks, long expiresAt) {
            this.targetId = target.getUUID();
            this.targetRef = new WeakReference<>(target);
            this.skillIndex = skillIndex;
            this.baseDamage = baseDamage;
            this.slow = slow;
            this.slowTicks = slowTicks;
            this.expiresAt = expiresAt;
            this.limit = expiresAt + MAX_DURATION - MARK_DURATION_TICKS;
        }
    }

    private static final Map<UUID, List<Mark>> BY_OWNER = new HashMap<>();

    private ShuoBladeMarks() {}

    public static void apply(AbilityRuntime.Cast c, LivingEntity target, float baseDamage, float slow, int slowTicks) {
        if (target == null || !target.isAlive() || baseDamage <= 0) return;
        var list = BY_OWNER.computeIfAbsent(c.player.getUUID(), k -> new ArrayList<>());
        int sameTarget = 0;
        int oldestIndex = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).targetId.equals(target.getUUID())) {
                if (oldestIndex < 0) oldestIndex = i;
                sameTarget++;
            }
        }
        if (sameTarget >= MAX_MARKS_PER_TARGET && oldestIndex >= 0) {
            resolve(c.player,list.remove(oldestIndex),1,false);
            if (!target.isAlive()) { syncHud(c.player,list.size()); return; }
        }
        var mark=new Mark(target,c.skill.index(),baseDamage,slow,slowTicks,c.now()+MARK_DURATION_TICKS);
        mark.enhanced=c.skill.index()==0||c.skill.index()==7||c.skill.index()==4&&ShuoCombat.lastDrawEmpowered(c.player);
        list.add(mark);
        if(list.stream().filter(m->m.expiresAt==c.now()+MARK_DURATION_TICKS).count()==1)ShuoAudio.play(c.player,"mark");
        syncHud(c.player, list.size());
    }

    static void extend(ServerPlayer owner, UUID target, boolean tailwind) {
        var marks = BY_OWNER.get(owner.getUUID());
        if (marks == null) return;
        long now = DuelClock.now(owner);
        for (var mark : marks) {
            if (!mark.targetId.equals(target) || mark.expiresAt <= now || tailwind && mark.tailwind) continue;
            mark.expiresAt = Math.min(mark.limit,mark.expiresAt + (tailwind ? TAILWIND_EXTENSION : SWEEP_EXTENSION));
            mark.tailwind |= tailwind;
        }
    }

    public static int detonateAll(ServerPlayer owner, boolean sheatheLock) {
        var list = BY_OWNER.remove(owner.getUUID());
        if (list == null || list.isEmpty()) {
            syncHud(owner, 0);
            return 0;
        }
        int detonated = 0;
        var heroes = new java.util.HashSet<UUID>();
        float multiplier = sheatheLock ? (1.0f + SHEATHE_LOCK_BONUS) : 1.0f;
        for (Mark mark : list) {
            boolean active = mark.expiresAt > DuelClock.now(owner);
            var target = resolveTarget(owner,mark);
            if (resolve(owner, mark, active ? multiplier : 1, active && sheatheLock)) {
                if(active && target != null && AbilityRuntime.context(owner,FirstGroupSkills.node("shuo",mark.skillIndex)).hero(target))
                    heroes.add(mark.targetId);
                detonated++;
            }
        }
        syncHud(owner, 0);
        if (detonated > 0 && sheatheLock) {
            ShuoVisuals.body(owner, 0, ShuoSkillVfx.EMPOWER, 8);
            ShuoAudio.play(owner, "burst");
        }
        if(sheatheLock) ShuoCombat.rewardLock(owner,heroes.size());
        return detonated;
    }

    public static void tick(ServerPlayer owner) {
        var list = BY_OWNER.get(owner.getUUID());
        if (list == null || list.isEmpty()) {
            syncHud(owner, 0);
            return;
        }
        long now = DuelClock.now(owner);
        Iterator<Mark> it = list.iterator();
        while (it.hasNext()) {
            Mark mark = it.next();
            LivingEntity target = resolveTarget(owner, mark);
            if (target == null || !target.isAlive() || target.isRemoved()) {
                it.remove();
                continue;
            }
            if (now >= mark.expiresAt) {
                it.remove();
                resolve(owner, mark, 1.0f, false);
            }
        }
        if(now%3==0){
            var shown=new java.util.HashSet<UUID>();
            for(var m:list){
                if(!shown.add(m.targetId))continue;
                var target=resolveTarget(owner,m);
                if(target==null||!owner.hasLineOfSight(target)||!com.myriad.game.lane.VisionSystem.canSee(owner,target))continue;
                int count=countOnTarget(owner,m.targetId);
                boolean gold=list.stream().anyMatch(other->other.enhanced&&other.targetId.equals(m.targetId));
                ShuoVisuals.wounds(owner,target,count,gold,(int)(m.expiresAt-now));
            }
        }
        if (list.isEmpty()) {
            BY_OWNER.remove(owner.getUUID());
            syncHud(owner, 0);
        } else {
            syncHud(owner, list.size());
        }
    }

    public static int count(ServerPlayer owner) {
        var list = BY_OWNER.get(owner.getUUID());
        return list == null ? 0 : list.size();
    }

    public static int countOnTarget(ServerPlayer owner, UUID targetId) {
        var list = BY_OWNER.get(owner.getUUID());
        if (list == null || list.isEmpty()) return 0;
        int n = 0;
        for (Mark m : list) {
            if (m.targetId.equals(targetId)) n++;
        }
        return n;
    }

    public static void clear(ServerPlayer owner) {
        BY_OWNER.remove(owner.getUUID());
        syncHud(owner, 0);
    }

    public static void clearAll() {
        BY_OWNER.clear();
    }

    private static boolean resolve(ServerPlayer owner, Mark mark, float multiplier, boolean sheatheLock) {
        LivingEntity target = resolveTarget(owner, mark);
        if (target == null || !target.isAlive() || target.isRemoved()) return false;
        var skill = FirstGroupSkills.node("shuo", mark.skillIndex);
        var ctx = AbilityRuntime.context(owner, skill);
        if (!ctx.enemy(target)) return false;
        if (target.distanceToSqr(owner) > DETONATE_RANGE * DETONATE_RANGE) return false;

        if (!ShuoCombat.physicalHit(ctx, target, mark.baseDamage * multiplier)) return false;
        if (mark.slow > 0 && mark.slowTicks > 0) {
            ctx.slow(target, mark.slow, mark.slowTicks);
        }
        ShuoVisuals.contact(owner, mark.skillIndex, target, sheatheLock ? 1.05f : 0.85f);
        return true;
    }

    private static LivingEntity resolveTarget(ServerPlayer owner, Mark mark) {
        LivingEntity cached = mark.targetRef.get();
        if (cached != null && !cached.isRemoved() && cached.level() == owner.level()) {
            return cached;
        }
        var entity = owner.level().getEntity(mark.targetId);
        return entity instanceof LivingEntity living ? living : null;
    }

    private static void syncHud(ServerPlayer owner, int count) {
        PlayerDataProvider.get(owner).setBuff(HUD_COUNT_KEY, count);
    }
}
