package com.myriad.combat.effect;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.sulan.SulanAudio;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.SkillTargets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;

/** Shared wind-wall state, real-time expiry, swept interception and presentation. */
public final class WindWallSystem {
    private WindWallSystem() {}
    private static final double WALL_LENGTH = 6.0;
    private static final double WALL_HEIGHT = 4.0;
    private static final double WALL_HALF_DEPTH = 0.3;
    private static final double WALL_DIST = 2.0;
    /** 风墙从施法者出发向前滑动的动画时长（刻） */
    private static final int ANIM_TICKS = 10;

    private static final class Wall {
        ServerPlayer owner;
        ServerLevel level;
        Vec3 center;
        Vec3 from;
        Vec3 to;
        Vec3 flat;
        Vec3 right;
        double baseY;
        long until;
        int animTicks;
        boolean slowEnemies;
        boolean spawnedWindEye;
        AbilityRuntime.Cast sulanCast;
    }

    private static final Map<UUID, Wall> WALLS = new HashMap<>();

    public static void createWall(ServerPlayer player, PlayerData data, int duration, boolean slowEnemies) {
        Vec3 look = player.getLookAngle();
        Vec3 flat = new Vec3(look.x, 0, look.z);
        if (flat.lengthSqr() < 1.0E-4) {
            flat = new Vec3(0, 0, 1);
        }
        flat = flat.normalize();
        // 风墙从施法者位置出发，向前方滑动 2 格后停下
        Vec3 from = player.position();
        Wall wall = new Wall();
        wall.owner = player;
        wall.level = player.level();
        wall.from = from;
        wall.to = from.add(flat.scale(WALL_DIST));
        wall.center = from;
        wall.flat = flat;
        wall.right = new Vec3(-flat.z, 0, flat.x); // 切线方向（垂直于视线）
        wall.baseY = player.getY();
        wall.until = DuelClock.now(player) + duration;
        wall.slowEnemies = slowEnemies;
        wall.animTicks = ANIM_TICKS;
        boolean sulanWall = "sulan".equals(data.getCharacterId());
        if (sulanWall) wall.sulanCast = wallPresentation(player);
        WALLS.put(player.getUUID(), wall);
        data.setBuff("fengqiang", duration);
        ServerLevel level = (ServerLevel) player.level();
        if (sulanWall) {
            SulanAudio.play(player, "wall_open", 0.72f, 1.0f, false);
        } else {
            // 释放音效：一阵风的呼啸（其他角色保持旧逻辑）
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.WIND_CHARGE_BURST, SoundSource.PLAYERS, 0.9f, 1.4f);
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.BREEZE_WIND_CHARGE_BURST, SoundSource.PLAYERS, 0.6f, 1.1f);
        }
        if(!FirstGroupSkills.active(data.getCharacterId()))
        level.sendParticles(ParticleTypes.CLOUD, player.getX(), wall.baseY + 1.0, player.getZ(),
                24, 0.5, 0.8, 0.5, 0.04);
    }

    /** 每 tick：渲染风墙（含滑动动画）+ 阻挡投射物 + 穿过减速 + 音效（PlayerDataProvider 调用） */
    public static void tick(ServerPlayer player, PlayerData data) {
        Wall wall = WALLS.get(player.getUUID());
        if (wall == null) {
            return;
        }
        if (!AbilityRuntime.valid(player) || !"sulan".equals(data.getCharacterId())
                || wall.level != player.level()) {
            retireWall(player.getUUID(), wall);
            return;
        }
        ServerLevel level = (ServerLevel) player.level();
        long now = DuelClock.now(player);
        if (now >= wall.until) {
            retireWall(player.getUUID(), wall);
            return;
        }
        // 滑动动画：从施法者出发向前移动 2 格
        boolean sliding = wall.animTicks > 0;
        if (sliding) {
            wall.animTicks--;
            double progress = 1.0 - wall.animTicks / (double) ANIM_TICKS;
            Vec3 c = wall.from.lerp(wall.to, progress);
            wall.center = new Vec3(c.x, wall.center.y, c.z);
            // 移动音效：风声掠过
            if (wall.animTicks % 4 == 0) {
                level.playSound(null, wall.center.x, wall.baseY + 1.0, wall.center.z,
                        SoundEvents.WIND_CHARGE_BURST, SoundSource.PLAYERS, 0.5f, 1.1f + (float) progress * 0.4f);
            }
        } else if (now % 20 == 0) {
            // 常驻音效：风墙持续呜鸣
            level.playSound(null, wall.center.x, wall.baseY + 1.5, wall.center.z,
                    SoundEvents.BREEZE_WIND_CHARGE_BURST, SoundSource.PLAYERS,
                    0.45f, 0.85f + level.getRandom().nextFloat() * 0.3f);
        }
        AABB box = buildBox(wall);
        var presentation = presentationFor(wall);
        if (presentation != null) {
            // 滑动期每刻发送真实墙面位置，到位后隔刻刷新，保证立边/风线/截点紧跟墙面。
            if (sliding || now % 2 == 0) AbilityVisuals.wall(presentation, wall.center, wall.flat, WALL_LENGTH * .5);
        } else renderWall(level, wall);
        // 阻挡飞行投射物（精确判断：仅在风墙 6×4×0.6 内）
        for (Projectile p : level.getEntitiesOfClass(Projectile.class, box.inflate(4.0))) {
            if (p.getOwner() != null && !SkillTargets.hostile(player, p.getOwner())) continue;
            Vec3 hit = segmentHit(wall, p.position().subtract(p.getDeltaMovement()), p.position());
            if (hit == null) hit = segmentHit(wall, p.position(), p.position().add(p.getDeltaMovement()));
            if (hit == null) continue;
            if (isEnemyHeroOwner(player, p.getOwner())) {
                onEnemyHeroIntercept(player, wall, hit);
            }
            level.sendParticles(ParticleTypes.CLOUD, hit.x, hit.y, hit.z,
                    10, 0.2, 0.2, 0.2, 0.03);
            level.sendParticles(ParticleTypes.END_ROD, hit.x, hit.y, hit.z,
                    4, 0.15, 0.15, 0.15, 0.02);
            // 被阻挡音效
            level.playSound(null, hit.x, hit.y, hit.z,
                    SoundEvents.WIND_CHARGE_BURST, SoundSource.PLAYERS, 0.5f, 1.6f);
            p.discard();
        }
        // 阻挡本模组魔法弹：仅敌方英雄施法者消耗首次凝眼奖励并触发截弹反馈
        MagicBullet.blockIn(level, id -> {
            ServerPlayer caster = com.myriad.game.ai.AiMatchRuntime.resolveHero(level.getServer(), id);
            return caster != null && isEnemyHeroOwner(player, caster);
        }, p -> inWall(wall, p), p -> onEnemyHeroIntercept(player, wall, p));
        // 其他被挡下的魔法弹保持原有阻挡规则，但不消耗首次奖励、不亮凝眼信号
        MagicBullet.blockIn(level, id -> {
            if (id.equals(player.getUUID())) return false;
            ServerPlayer caster = com.myriad.game.ai.AiMatchRuntime.resolveHero(level.getServer(), id);
            if (caster != null) {
                if (isEnemyHeroOwner(player, caster)) return false;
                return SkillTargets.hostile(player, caster);
            }
            return true;
        }, p -> inWall(wall, p), p -> {});
        // 穿过减速 50%（2 秒）
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box,
                e -> SkillTargets.enemy(player, e))) {
            if (wall.slowEnemies && inWall(wall, e.position())) {
                e.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 40, 2, false, false, false));
            }
        }
    }

    /** 查询用包围盒（略大于风墙，用于实体搜索，实际判定走 inWall 精确过滤） */
    private static AABB buildBox(Wall wall) {
        double half = WALL_LENGTH / 2;
        Vec3 c = wall.center;
        Vec3 a = c.add(wall.right.scale(-half));
        Vec3 b = c.add(wall.right.scale(half));
        return new AABB(
                Math.min(a.x, b.x) - WALL_HALF_DEPTH, wall.baseY, Math.min(a.z, b.z) - WALL_HALF_DEPTH,
                Math.max(a.x, b.x) + WALL_HALF_DEPTH, wall.baseY + WALL_HEIGHT, Math.max(a.z, b.z) + WALL_HALF_DEPTH);
    }

    /** 精确判定：点是否在风墙内（面向深度 ±0.3、左右 ±3、高度 0~4） */
    private static boolean inWall(Wall wall, Vec3 p) {
        Vec3 rel = p.subtract(wall.center);
        double depth = rel.dot(wall.flat);
        double length = rel.dot(wall.right);
        double height = rel.y;
        return Math.abs(depth) <= WALL_HALF_DEPTH && Math.abs(length) <= WALL_LENGTH / 2.0
                && height >= 0.0 && height <= WALL_HEIGHT;
    }

    /**
     * 判断一个自定义飞行物本 tick 的运动线段是否穿过任意有效风墙。
     * 自定义技能投射物不是原版 Projectile，必须用线段扫掠判定，避免高速穿模。
     */
    /** Read-only clipping for sustained beams: no repeated burst/sound and friendly walls ignored. */
    public static Vec3 firstEnemyHit(ServerPlayer caster, Vec3 from, Vec3 to) {
        return enemyHit(caster,from,to,false);
    }

    public static Vec3 interceptProjectile(ServerPlayer caster, Vec3 from, Vec3 to) {
        return enemyHit(caster,from,to,true);
    }

    private static Vec3 enemyHit(ServerPlayer caster, Vec3 from, Vec3 to, boolean showImpact) {
        Vec3 closest = null;
        ServerPlayer wallOwner = null;
        Wall hitWall = null;
        for (var entry : WALLS.entrySet()) {
            Wall wall = entry.getValue();
            if (wall.level != caster.level() || wall.until <= DuelClock.now(caster) || entry.getKey().equals(caster.getUUID())) continue;
            if (!wallUsable(wall)) continue;
            ServerPlayer owner = wall.owner != null && !wall.owner.isRemoved()
                    ? wall.owner
                    : com.myriad.game.ai.AiMatchRuntime.resolveHero(caster.level().getServer(), entry.getKey());
            if (owner != null && !SkillTargets.hostile(caster, owner)) continue;
            Vec3 at = segmentHit(wall, from, to);
            if (at != null && (closest == null || from.distanceToSqr(at) < from.distanceToSqr(closest))) {
                closest = at;
                wallOwner = owner;
                hitWall = wall;
            }
        }
        Vec3 screen = com.myriad.character.skills.qinuo.OrbitDevices.barrier(caster,from,closest==null?to:closest,1,
                showImpact ? java.util.UUID.randomUUID() : null);
        if (screen != null) return screen;
        if (showImpact && wallOwner != null && hitWall != null && isEnemyHeroOwner(wallOwner, caster)) {
            onEnemyHeroIntercept(wallOwner, hitWall, closest);
        }
        return closest;
    }

    private static boolean wallUsable(Wall wall) {
        if (wall == null) return false;
        if (wall.owner != null) {
            if (wall.owner.isRemoved() || !wall.owner.isAlive() || wall.owner.level() != wall.level) return false;
            if (wall.sulanCast != null && !"sulan".equals(PlayerDataProvider.get(wall.owner).getCharacterId())) return false;
        }
        return true;
    }

    private static boolean isEnemyHeroOwner(ServerPlayer wallOwner, net.minecraft.world.entity.Entity projOwner) {
        if (projOwner == null || !SkillTargets.hostile(wallOwner, projOwner)) return false;
        return projOwner instanceof ServerPlayer || com.myriad.game.arena.JiarenManager.isJiaren(projOwner.getUUID());
    }

    private static void onEnemyHeroIntercept(ServerPlayer owner, Wall wall, Vec3 hitPos) {
        if (owner == null || wall == null || wall.sulanCast == null) return;
        AbilityRuntime.Cast presentation = wall.sulanCast;
        if (!"sulan".equals(PlayerDataProvider.get(owner).getCharacterId())) return;
        if (!wall.spawnedWindEye) {
            var eye = WindEyes.spawn(owner, new Vec3(hitPos.x, wall.baseY, hitPos.z), wall.center);
            if (eye != null) {
                wall.spawnedWindEye = true;
                showIntercept(presentation, hitPos, wall.flat, 271);
                SulanAudio.playWorld(wall.level, owner, hitPos, "wall_intercept_eye", 0.75f, 1.0f);
                return;
            }
        }
        showIntercept(presentation, hitPos, wall.flat, 270);
        SulanAudio.playWorld(wall.level, owner, hitPos, "wall_ripple", 0.50f, 1.0f);
    }

    private static AbilityRuntime.Cast wallPresentation(ServerPlayer owner) {
        String role = PlayerDataProvider.get(owner).getCharacterId();
        if (!"sulan".equals(role)) return null;
        var skill = FirstGroupSkills.node(role, 4);
        return skill == null ? null : AbilityRuntime.context(owner, skill);
    }

    private static AbilityRuntime.Cast presentationFor(Wall wall) {
        if (wall == null) return null;
        if (wall.sulanCast != null) return wall.sulanCast;
        return wall.owner != null ? wallPresentation(wall.owner) : null;
    }

    private static void showIntercept(AbilityRuntime.Cast presentation, Vec3 at, Vec3 normal, double angle) {
        if (presentation != null) AbilityVisuals.emit(presentation, AbilityVfxGeometry.BURST,
                at, at.add(normal), .55, angle, 8, false);
    }
    public static void reconnect(ServerPlayer previous, ServerPlayer player) {
        for (var wall : WALLS.values()) if (wall.owner == previous) wall.owner = player;
    }

    public static boolean blocksProjectile(ServerLevel level, Vec3 from, Vec3 to) {
        for (Wall wall : WALLS.values()) {
            if (wall.level != level || !wallUsable(wall)
                    || (wall.owner == null ? level.getGameTime() : DuelClock.now(wall.owner)) >= wall.until) continue;
            Vec3 hit = segmentHit(wall, from, to);
            if (hit == null) continue;
            level.sendParticles(ParticleTypes.CLOUD, hit.x, hit.y, hit.z,
                    10, .2, .2, .2, .03);
            level.sendParticles(ParticleTypes.END_ROD, hit.x, hit.y, hit.z,
                    5, .15, .15, .15, .02);
            level.playSound(null, hit.x, hit.y, hit.z,
                    SoundEvents.WIND_CHARGE_BURST, SoundSource.PLAYERS, .5F, 1.6F);
            return true;
        }
        return false;
    }

    /** 将线段转换到风墙本地坐标，对深度、长度、高度三个轴做 slab 相交。 */
    private static Vec3 segmentHit(Wall wall, Vec3 from, Vec3 to) {
        Vec3 a = from.subtract(wall.center);
        Vec3 b = to.subtract(wall.center);
        double[] start = { a.dot(wall.flat), a.dot(wall.right), a.y };
        double[] end = { b.dot(wall.flat), b.dot(wall.right), b.y };
        double[] min = { -WALL_HALF_DEPTH, -WALL_LENGTH / 2.0, 0.0 };
        double[] max = { WALL_HALF_DEPTH, WALL_LENGTH / 2.0, WALL_HEIGHT };
        double enter = 0.0, exit = 1.0;
        for (int axis = 0; axis < 3; axis++) {
            double delta = end[axis] - start[axis];
            if (Math.abs(delta) < 1.0E-8) {
                if (start[axis] < min[axis] || start[axis] > max[axis]) return null;
                continue;
            }
            double first = (min[axis] - start[axis]) / delta;
            double second = (max[axis] - start[axis]) / delta;
            if (first > second) { double swap = first; first = second; second = swap; }
            enter = Math.max(enter, first);
            exit = Math.min(exit, second);
            if (enter > exit) return null;
        }
        return from.lerp(to, enter);
    }

    /** 沿风墙面渲染（右手方向 × 高度 × 面向深度），斜向释放时形状仍为 6×4×0.6 */
    private static void renderWall(ServerLevel level, Wall wall) {
        if (level.getGameTime() % 2 != 0) {
            return;
        }
        for (double len = -WALL_LENGTH / 2; len <= WALL_LENGTH / 2 + 0.01; len += 1.0) {
            for (double h = 0.5; h <= WALL_HEIGHT + 0.01; h += 1.0) {
                for (double d = -WALL_HALF_DEPTH; d <= WALL_HALF_DEPTH + 0.01; d += WALL_HALF_DEPTH) {
                    Vec3 p = wall.center.add(wall.right.scale(len)).add(wall.flat.scale(d));
                    level.sendParticles(ParticleTypes.CLOUD, p.x, wall.baseY + h, p.z,
                            1, 0.04, 0.04, 0.04, 0.01);
                    level.sendParticles(ParticleTypes.END_ROD, p.x, wall.baseY + h, p.z,
                            1, 0.03, 0.03, 0.03, 0.005);
                }
            }
        }
    }

    private static void retireWall(UUID playerId, Wall wall) {
        if (WALLS.get(playerId) == wall) WALLS.remove(playerId);
        if (wall == null) return;
        ServerPlayer owner = wall.owner;
        if (owner != null && !owner.isRemoved()) {
            PlayerData data = PlayerDataProvider.get(owner);
            if (data != null) data.setBuff("fengqiang", 0);
        }
        if (wall.sulanCast != null) AbilityVisuals.cancelSkill(wall.sulanCast);
    }

    public static void clearFor(UUID playerId) {
        Wall wall = WALLS.remove(playerId);
        if (wall != null) retireWall(playerId, wall);
    }

}
