package com.myriad.client.render;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisualLifetime;
import com.myriad.client.ClientDataHolder;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.NightSkillViewPayload;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.registry.ModItems;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/**
 * Shared client locomotion inertia & skill-event tracker for MYRIAD third-person dynamic cosmetics.
 * Works uniformly for both local and remote players without new packets.
 */
public final class HeroGarbMotion {
    public static final int THEME_YINGXIAO = 0;
    public static final int THEME_TIANXING = 1;
    public static final int THEME_XUANCHEN = 3;
    public static final int THEME_LINGYUAN = 5;
    public static final int THEME_HANZE = 6;
    public static final int THEME_QINGLUO = 7;
    public static final int THEME_CHIXIAO = 8;
    public static final int THEME_YUNSHENG = 9;
    public static final int THEME_SHUO = 10;
    public static final int THEME_KEHENG = 11;
    public static final int THEME_YIKE = 12;
    public static final int THEME_RIVET = 13;
    public static final int THEME_LUOXIA = 14;
    public static final int THEME_JIE = 16;

    public record Frame(
            float speed, float runBlend, float lateral, float stop, float land, float vertical,
            float turn, float ribbonLag, float capeLag, float swingPulse, float clock,
            int skillVariant, int skillKind, float skillPulse,
            float guardWeight, float ultWeight, float chargeWeight, float burstWeight, float dashWeight) {

        public static Frame sample(float clock, float speed, float turn, float skillPulse,
                                   float guardWeight, float ultWeight, float chargeWeight,
                                   float burstWeight, float dashWeight) {
            return new Frame(speed, speed, 0f, 0f, 0f, 0f, turn, turn * 0.6f, turn * 0.4f, 0f, clock,
                    -1, -1, skillPulse, guardWeight, ultWeight, chargeWeight, burstWeight, dashWeight);
        }
    }

    /**
     * Frame-idempotent monotonic phase accumulator ({@code phase += rate * dt}).
     * Prevents phase-multiplication twitching ({@code sin(t * variableRate)}) at large tick counts
     * whenever movement speed or skill energy changes.
     */
    public static final class PhaseIntegrator {
        private double phase;
        private double lastClock = Double.NaN;

        public float advance(double now, float ratePerTick) {
            if (!Double.isFinite(now)) return (float) phase;
            if (!Double.isFinite(lastClock) || now < lastClock - 4.0) {
                lastClock = now;
                return (float) phase;
            }
            double dt = now - lastClock;
            if (dt > 1e-6) {
                double clampedDt = Math.min(2.0, dt);
                phase += clampedDt * ratePerTick;
                if (phase > 10000.0 || phase < -10000.0) {
                    phase %= (Math.PI * 2.0);
                }
                lastClock = now;
            }
            return (float) phase;
        }
    }

    private static final WeakHashMap<Player, Track> TRACKS = new WeakHashMap<>();

    private static final class Track {
        int lastTick = -1;
        boolean grounded = true;
        boolean swinging;
        float speed, runBlend, lateral, stop, land, vertical, turn, ribbonLag, capeLag, swingPulse;
        float prevSpeed, prevRunBlend, prevLateral, prevStop, prevLand, prevVertical, prevTurn, prevRibbonLag, prevCapeLag, prevSwingPulse;
        final PhaseIntegrator[] phases = {new PhaseIntegrator(), new PhaseIntegrator()};

        int skillVariant = -1;
        int skillKind = -1;
        int skillStart = Integer.MIN_VALUE;
        int skillDuration = 1;

        int guardStart = Integer.MIN_VALUE, guardUntil = Integer.MIN_VALUE;
        int ultStart = Integer.MIN_VALUE, ultUntil = Integer.MIN_VALUE;
        int chargeStart = Integer.MIN_VALUE, chargeUntil = Integer.MIN_VALUE;
        int burstStart = Integer.MIN_VALUE, burstUntil = Integer.MIN_VALUE;
        int dashStart = Integer.MIN_VALUE, dashUntil = Integer.MIN_VALUE;

        void clearSkills() {
            skillVariant = -1;
            skillKind = -1;
            skillStart = Integer.MIN_VALUE;
            skillDuration = 1;
            guardUntil = ultUntil = chargeUntil = burstUntil = dashUntil = Integer.MIN_VALUE;
        }

        void triggerSkill(int now, int variant, int kind, int duration) {
            skillVariant = variant;
            skillKind = kind;
            skillStart = now;
            skillDuration = Math.max(10, duration);
        }

        void extendGuard(int now, int duration) {
            if (now >= guardUntil) guardStart = now;
            guardUntil = Math.max(guardUntil, now + Math.max(8, duration));
        }

        void extendUlt(int now, int duration) {
            if (now >= ultUntil) ultStart = now;
            ultUntil = Math.max(ultUntil, now + Math.max(12, duration));
        }

        void extendCharge(int now, int duration) {
            if (now >= chargeUntil) chargeStart = now;
            chargeUntil = Math.max(chargeUntil, now + Math.max(8, duration));
        }

        void extendBurst(int now, int duration) {
            burstStart = now;
            burstUntil = Math.max(burstUntil, now + Math.max(10, duration));
        }

        void extendDash(int now, int duration) {
            dashStart = now;
            dashUntil = Math.max(dashUntil, now + Math.max(10, duration));
        }

        void advance(Player p) {
            int n = p.tickCount;
            if (lastTick == n) return;
            boolean first = lastTick < 0;
            lastTick = n;

            if (!first) {
                prevSpeed = speed;
                prevRunBlend = runBlend;
                prevLateral = lateral;
                prevStop = stop;
                prevLand = land;
                prevVertical = vertical;
                prevTurn = turn;
                prevRibbonLag = ribbonLag;
                prevCapeLag = capeLag;
                prevSwingPulse = swingPulse;
            }

            var vel = p.position().subtract(p.xo, p.yo, p.zo);
            double yaw = Math.toRadians(p.getYRot());
            float walkSpeed = Math.clamp(p.walkAnimation.speed(1.0f), 0f, 1f);
            float rawRate = Math.max((float) Math.min(1.0, vel.horizontalDistance() * 4.2), walkSpeed);
            if (p.isSprinting() && rawRate > 0.20f) rawRate = Math.max(rawRate, 0.92f);

            stop = Math.max(stop * 0.68f, Math.max(0f, (speed - rawRate) * 0.85f));
            float speedAlpha = rawRate > speed ? 0.36f : 0.24f;
            speed += (rawRate - speed) * speedAlpha;
            if (speed < 1e-3f && rawRate < 1e-3f) speed = 0f;

            float targetRun = rawRate > 0.12f ? Math.clamp((rawRate - 0.12f) / 0.68f, 0f, 1f) : 0f;
            runBlend += (targetRun - runBlend) * (targetRun > runBlend ? 0.34f : 0.22f);
            if (runBlend < 1e-3f && targetRun < 1e-3f) runBlend = 0f;

            float rawLateral = (float) Math.clamp((vel.x * Math.cos(yaw) + vel.z * Math.sin(yaw)) * 4.2, -1.0, 1.0);
            lateral += (rawLateral - lateral) * 0.40f;
            float rawVertical = (float) Math.clamp(vel.y * 2.4, -1.0, 1.0);
            vertical += (rawVertical - vertical) * 0.45f;
            land = !first && !grounded && p.onGround() ? 1.0f : land * 0.64f;
            grounded = p.onGround();

            float deltaYaw = Mth.wrapDegrees(p.getYRot() - p.yRotO) / 20.0f;
            turn = 0.55f * turn + 0.45f * Math.clamp(deltaYaw, -1.0f, 1.0f);

            ribbonLag = ribbonLag * 0.78f + (turn * 0.85f + lateral * 0.50f) * 0.22f;
            capeLag = capeLag * 0.68f + (turn * 0.55f + lateral * 0.35f) * 0.32f;

            boolean sw = p.isSwinging();
            if (sw && !swinging) swingPulse = 1.0f;
            else swingPulse *= 0.76f;
            swinging = sw;

            if (first) {
                prevSpeed = speed;
                prevRunBlend = runBlend;
                prevLateral = lateral;
                prevStop = stop;
                prevLand = land;
                prevVertical = vertical;
                prevTurn = turn;
                prevRibbonLag = ribbonLag;
                prevCapeLag = capeLag;
                prevSwingPulse = swingPulse;
            }
        }
    }

    private HeroGarbMotion() {}

    public static boolean supportedWeapon(Player p) {
        if (p == null || !p.isAlive() || p.isSpectator()) return false;
        var item = p.getMainHandItem();
        return item.is(ModItems.CHIXIAO_BLADE.get())
                || item.is(ModItems.LEITINGJIAN.get())
                || item.is(ModItems.LINGYUAN_SWORD.get())
                || item.is(ModItems.SHUANGBING.get())
                || item.is(ModItems.YUNSHENG_BELL.get())
                || item.is(ModItems.SHUO_SWORD.get())
                || item.is(ModItems.RIVET_HAMMER.get())
                || item.is(ModItems.YINGCI.get())
                || item.is(ModItems.QINGLUO_STAFF.get())
                || item.is(ModItems.ZHENQI.get())
                || item.is(ModItems.HONG_LIE.get())
                || item.is(ModItems.GUIXIA_BOW.get())
                || item.is(ModItems.HENGKE.get())
                || item.is(ModItems.QUEYUE.get())
                || item.is(ModItems.RED_THREAD.get())
                || item.is(ModItems.QIANYA.get())
                || item.is(ModItems.ORBIT.get());
    }

    public static void reset() {
        TRACKS.clear();
    }

    public static void clearOwner(int entityId) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (mc.level.getEntity(entityId) instanceof Player p) {
            TRACKS.remove(p);
        }
    }

    public static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        if (mc.isPaused()) return;
        TRACKS.keySet().removeIf(p -> p.level() != mc.level || p.isRemoved() || !supportedWeapon(p)
                || !FogOfWarClient.canTrack(p, mc.player));
        for (var p : mc.level.players()) {
            if (!supportedWeapon(p)) continue;
            if (!FogOfWarClient.canTrack(p, mc.player)) continue;
            TRACKS.computeIfAbsent(p, ignored -> new Track()).advance(p);
        }
    }

    /** Observe all AbilityVfxPayloads for supported heroes (works for both self and remote players). */
    public static void receiveVfx(AbilityVfxPayload p) {
        if (p == null || !p.valid()) return;
        int theme = p.theme();
        if (theme != THEME_YINGXIAO && theme != THEME_CHIXIAO && theme != THEME_TIANXING
                && theme != THEME_LINGYUAN && theme != THEME_HANZE
                && theme != THEME_YUNSHENG && theme != THEME_SHUO && theme != THEME_RIVET
                && theme != THEME_QINGLUO && theme != THEME_XUANCHEN && theme != THEME_YIKE
                && theme != THEME_LUOXIA && theme != THEME_KEHENG && theme != THEME_JIE) {
            return;
        }
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(p.owner()) instanceof Player actor)) return;
        if (p.kind() == AbilityVfxGeometry.CANCEL) {
            var existing = TRACKS.get(actor);
            if (existing != null && p.angle() == 0) existing.clearSkills();
            return;
        }
        if (FogOfWarClient.hiddenActor(actor) || p.kind() == AbilityVfxGeometry.RETICLE || p.kind() == AbilityVfxGeometry.INVALID) return;
        if (AbilityVisualLifetime.expired(p, mc.level.getGameTime())) return;

        var t = TRACKS.computeIfAbsent(actor, ignored -> new Track());
        int now = actor.tickCount;
        int variant = p.variant();
        int kind = p.kind();
        int life = Math.clamp(Math.max(14, p.life()), 14, 120);
        t.triggerSkill(now, variant, kind, Math.min(life, 36));

        switch (theme) {
            case THEME_YINGXIAO -> {
                if (variant == 6) { // R-A 影袭绝杀 / 死印
                    if (kind == AbilityVfxGeometry.CHARGE || kind == AbilityVfxGeometry.SEAL) {
                        t.extendCharge(now, Math.max(16, life));
                    } else {
                        t.extendUlt(now, Math.max(60, life));
                        t.extendBurst(now, 26);
                        t.extendDash(now, 20);
                    }
                } else if (variant == 7) { // R-B 换影绝尘
                    t.extendUlt(now, 50);
                    t.extendGuard(now, 50);
                    t.extendBurst(now, 24);
                    t.extendDash(now, 18);
                } else if (variant == 3) { // W 化影
                    t.extendGuard(now, Math.max(45, life));
                    t.extendDash(now, 18);
                } else if (variant == 4 || variant == 5) { // E-A 影袭 / E-B 回影
                    t.extendDash(now, 22);
                    t.extendBurst(now, 18);
                } else if (variant == 2) { // Q 影匕
                    t.extendBurst(now, 16);
                }
            }
            case THEME_CHIXIAO -> {
                if (variant == 4) { // E-A 赤霄反锋 (brace -> shield counterwave)
                    if (kind == AbilityVfxGeometry.CHARGE) t.extendCharge(now, 16);
                    else t.extendGuard(now, 50);
                } else if (variant == 7) { // R-B 横刀镇岳 (War God form)
                    t.extendUlt(now, 120);
                    t.extendBurst(now, 24);
                } else if (variant == 6) { // R-A 破军无回 (leap / recast)
                    t.extendBurst(now, 28);
                    t.extendDash(now, 18);
                } else if (variant == 3) { // W 追魂踏
                    t.extendDash(now, 18);
                } else if (variant == 2 || variant == 5) { // Q 断岳斩 / E-B 裂阵刀罡
                    t.extendBurst(now, 18);
                }
            }
            case THEME_TIANXING -> {
                if (variant == 4) { // E-A 天雷护体 (4s thunder ring)
                    t.extendGuard(now, 80);
                } else if (variant == 6 || variant == 7) { // R-A 九天神雷 / R-B 雷霆裁决
                    t.extendUlt(now, Math.max(44, life));
                    t.extendBurst(now, 24);
                } else if (variant == 2) { // Q 闪雷
                    t.extendDash(now, 22);
                    t.extendBurst(now, 14);
                } else if (variant == 3 || variant == 5) { // W 雷电劫 / E-B 斩雷
                    if (kind == AbilityVfxGeometry.CHARGE || kind == AbilityVfxGeometry.SEAL) t.extendCharge(now, 14);
                    else t.extendBurst(now, 20);
                }
            }
            case THEME_LINGYUAN -> {
                if (variant == 3) { // W 归剑化甲
                    t.extendGuard(now, 80);
                    t.extendBurst(now, 18);
                } else if (variant == 6) { // R-A 三千归宗
                    t.extendUlt(now, 80);
                    t.extendBurst(now, 20);
                } else if (variant == 7) { // R-B 一剑开天
                    if (kind == AbilityVfxGeometry.CHARGE || kind == AbilityVfxGeometry.TRAIL) t.extendCharge(now, 26);
                    else t.extendBurst(now, 24);
                } else if (variant == 2) { // Q 破云式
                    t.extendDash(now, 18);
                } else if (variant == 4 || variant == 5) { // E-A 万剑诀 / E-B 定岳剑阵
                    t.extendBurst(now, 24);
                }
            }
            case THEME_HANZE -> {
                if (variant == 3 || variant == 7) { // W 玄霜冰墙 / R-B 玄冬壁垒
                    t.extendGuard(now, variant == 7 ? 100 : 80);
                    t.extendBurst(now, 20);
                } else if (variant == 4) { // E-A 绝对零度
                    if (kind == AbilityVfxGeometry.SEAL || kind == AbilityVfxGeometry.CHARGE) t.extendCharge(now, 18);
                    else t.extendBurst(now, 24);
                } else if (variant == 6) { // R-A 千里冰封
                    t.extendUlt(now, 100);
                    t.extendBurst(now, 22);
                } else if (variant == 2 || variant == 5) { // Q 冰锥术 / E-B 裂冰长棱
                    t.extendDash(now, 18);
                }
            }
            case THEME_YUNSHENG -> {
                if (variant == 6 || variant == 7) { // R-A 灵契归宗 / R-B 同舟渡
                    t.extendUlt(now, Math.max(60, life));
                    t.extendBurst(now, 24);
                } else if (variant == 4) { // E-A 回音界标
                    t.extendGuard(now, Math.max(50, life));
                } else if (variant == 5) { // E-B 云梭
                    t.extendDash(now, 22);
                    t.extendBurst(now, 16);
                } else if (variant == 3) { // W 定契索 / 留铃
                    t.extendGuard(now, 40);
                    t.extendCharge(now, 14);
                } else if (variant == 2) { // Q 纸鹤双飞
                    t.extendBurst(now, 18);
                }
            }
            case THEME_SHUO -> {
                if (variant == 6 || variant == 7) { // R-A / R-B 居合终极技
                    t.extendUlt(now, Math.max(54, life));
                    t.extendBurst(now, 26);
                    t.extendDash(now, 20);
                } else if (kind == AbilityVfxGeometry.CHARGE) {
                    t.extendCharge(now, Math.max(16, life));
                } else if (kind == AbilityVfxGeometry.SHIELD || variant == 4) { // 格挡/招架反击
                    t.extendGuard(now, 45);
                } else if (kind == AbilityVfxGeometry.TRAIL || variant == 3 || variant == 5) { // 踏影/瞬步/反切
                    t.extendDash(now, 20);
                    t.extendBurst(now, 16);
                } else {
                    t.extendBurst(now, 18);
                }
            }
            case THEME_RIVET -> {
                if (variant == 6) { // R-A 坚守协议
                    t.extendUlt(now, Math.max(80, life));
                    t.extendGuard(now, Math.max(80, life));
                } else if (variant == 7) { // R-B 破垒冲锋
                    if (kind == AbilityVfxGeometry.CHARGE) t.extendCharge(now, 18);
                    else { t.extendUlt(now, 45); t.extendDash(now, 26); t.extendBurst(now, 22); }
                } else if (variant == 4) { // E-A 应急撑杆/护盾
                    t.extendGuard(now, 50);
                    t.extendBurst(now, 18);
                } else if (variant == 5) { // E-B 磁力牵引
                    t.extendDash(now, Math.max(20, life));
                    t.extendCharge(now, 18);
                } else if (variant == 2) { // Q 蓄力冲击锤
                    if (kind == AbilityVfxGeometry.CHARGE) t.extendCharge(now, 18);
                    else t.extendBurst(now, 22);
                } else if (variant == 3) { // W 战术锚点 / 钢钉路障
                    t.extendBurst(now, 16);
                }
            }
            case THEME_QINGLUO -> {
                if (variant == 6) { // R-A 万木春晖
                    t.extendUlt(now, Math.max(70, life));
                    t.extendBurst(now, 24);
                } else if (variant == 7) { // R-B 悬壶借命
                    t.extendUlt(now, Math.max(80, life));
                    t.extendGuard(now, Math.max(80, life));
                } else if (variant == 4) { // E-A 护心丹阵
                    t.extendGuard(now, Math.max(60, life));
                    t.extendBurst(now, 18);
                } else if (variant == 5) { // E-B 千丝渡厄
                    t.extendDash(now, 22);
                    t.extendGuard(now, 36);
                } else if (variant == 3) { // W 缚生藤
                    t.extendCharge(now, 14);
                    t.extendBurst(now, 18);
                } else if (variant == 2) { // Q 青藤玉露
                    t.extendBurst(now, 18);
                }
            }
            case THEME_XUANCHEN -> {
                if (variant == 6) { // R-A 周天覆阵
                    if (kind == AbilityVfxGeometry.CHARGE || (kind == AbilityVfxGeometry.SEAL && Math.round(p.angle()) == 359)) {
                        t.extendCharge(now, Math.max(16, life));
                    } else {
                        t.extendUlt(now, Math.max(70, life));
                        t.extendBurst(now, 24);
                    }
                } else if (variant == 7) { // R-B 墨境封界
                    t.extendUlt(now, Math.max(70, life));
                    t.extendGuard(now, Math.max(60, life));
                    t.extendBurst(now, 22);
                } else if (variant == 5) { // E-B 墨阳护阵
                    t.extendGuard(now, Math.max(60, life));
                    t.extendBurst(now, 18);
                } else if (variant == 3) { // W 双向墨门
                    t.extendGuard(now, 45);
                    t.extendDash(now, 20);
                } else if (variant == 2 || variant == 4) { // Q 灵符 / E-A 墨矢齐发
                    t.extendBurst(now, 20);
                }
            }
            case THEME_YIKE -> {
                if (variant == 7) { // R-B 折光终炮
                    if (kind == AbilityVfxGeometry.CHARGE) t.extendCharge(now, 18);
                    else { t.extendUlt(now, Math.max(55, life)); t.extendBurst(now, 24); }
                } else if (variant == 6) { // R-A 远轨重炮
                    if (kind == AbilityVfxGeometry.CHARGE || kind == AbilityVfxGeometry.SEAL) t.extendCharge(now, Math.max(18, life));
                    else { t.extendUlt(now, Math.max(55, life)); t.extendBurst(now, 26); }
                } else if (variant == 4) { // E-A 定轨炮架
                    t.extendGuard(now, Math.max(70, life));
                    t.extendCharge(now, 16);
                } else if (variant == 5) { // E-B 机动炮阵
                    t.extendDash(now, Math.max(40, life));
                    t.extendBurst(now, 18);
                } else if (variant == 3) { // W 折光棱镜
                    t.extendBurst(now, 20);
                } else if (variant == 2) { // Q 虹轨光弹
                    if (kind == AbilityVfxGeometry.CHARGE) t.extendCharge(now, 14);
                    else t.extendBurst(now, 18);
                }
            }
            case THEME_LUOXIA -> {
                if (variant == 6) { // R-A 千羽照野
                    if (kind == AbilityVfxGeometry.CHARGE) t.extendCharge(now, 16);
                    else { t.extendUlt(now, Math.max(55, life)); t.extendBurst(now, 24); }
                } else if (variant == 7) { // R-B 霞沉一线
                    if (kind == AbilityVfxGeometry.CHARGE || kind == AbilityVfxGeometry.BEAM) t.extendCharge(now, 22);
                    else { t.extendUlt(now, Math.max(55, life)); t.extendBurst(now, 26); }
                } else if (variant == 3) { // W 斜照撤步
                    t.extendDash(now, 26);
                    t.extendBurst(now, 16);
                } else if (variant == 4) { // E-A 飞羽连弦
                    t.extendBurst(now, 22);
                    t.extendDash(now, 14);
                } else if (variant == 5) { // E-B 一点残阳
                    if (kind == AbilityVfxGeometry.CHARGE) t.extendCharge(now, 16);
                    else t.extendBurst(now, 24);
                } else if (variant == 2) { // Q 雁过霞痕
                    t.extendBurst(now, 18);
                }
            }
            case THEME_KEHENG -> {
                if (variant == 6) { // R-A 越界一秒
                    t.extendUlt(now, Math.max(70, life));
                    t.extendGuard(now, Math.max(60, life));
                    t.extendBurst(now, 22);
                } else if (variant == 7) { // R-B 终刻贯穿
                    if (kind == AbilityVfxGeometry.CHARGE || kind == AbilityVfxGeometry.SEAL) t.extendCharge(now, Math.max(18, life));
                    else { t.extendUlt(now, Math.max(55, life)); t.extendDash(now, 24); t.extendBurst(now, 26); }
                } else if (variant == 4) { // E-A 滞时界
                    t.extendGuard(now, Math.max(70, life));
                    t.extendBurst(now, 18);
                } else if (variant == 5) { // E-B 后刻
                    t.extendDash(now, 22);
                    t.extendBurst(now, 20);
                } else if (variant == 3) { // W 错拍步
                    t.extendDash(now, 24);
                } else if (variant == 2) { // Q 延针
                    t.extendBurst(now, 18);
                }
            }
            case THEME_JIE -> {
                if (variant == 6) { // R-A 孤天决斗
                    t.extendUlt(now, Math.max(70, life));
                    t.extendGuard(now, Math.max(70, life));
                    t.extendBurst(now, 24);
                } else if (variant == 7) { // R-B 天地合缝
                    if (kind == 11) {
                        t.extendCharge(now, Math.max(18, life));
                    } else {
                        t.extendUlt(now, Math.max(52, life));
                        t.extendBurst(now, 26);
                    }
                } else if (variant == 5) { // E-B 横关
                    t.extendGuard(now, 60);
                    t.extendBurst(now, 20);
                } else if (variant == 4) { // E-A 探月
                    t.extendDash(now, 22);
                    t.extendBurst(now, 20);
                } else if (variant == 3) { // W 入隙/归界
                    t.extendDash(now, 24);
                    t.extendBurst(now, 18);
                } else if (variant == 2) { // Q 钩月/背刺
                    t.extendDash(now, 20);
                    t.extendBurst(now, 18);
                }
            }
            default -> {}
        }
    }

    /** Local low-latency cue hook for Tianxing's ThunderSkillViewPayload. */
    public static void receiveTianxingCue(ThunderSkillViewPayload cue) {
        if (cue == null || !cue.valid()) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        var t = TRACKS.computeIfAbsent(mc.player, ignored -> new Track());
        int now = mc.player.tickCount;
        int action = cue.action();
        if (action == ThunderSkillViewPayload.CANCEL) {
            t.chargeUntil = Integer.MIN_VALUE;
            return;
        }
        t.triggerSkill(now, action, AbilityVfxGeometry.CHARGE, Math.max(14, cue.ticks()));
        switch (action) {
            case ThunderSkillViewPayload.GROUND -> { t.extendDash(now, 22); t.extendBurst(now, 16); }
            case ThunderSkillViewPayload.ARC_READY, ThunderSkillViewPayload.SLASH_READY -> t.extendCharge(now, Math.max(10, cue.ticks()));
            case ThunderSkillViewPayload.ARC_FIRE, ThunderSkillViewPayload.SLASH_FIRE -> t.extendBurst(now, 20);
            case ThunderSkillViewPayload.GUARD -> t.extendGuard(now, 80);
            case ThunderSkillViewPayload.NINE_FIRE -> { t.extendUlt(now, 70); t.extendBurst(now, 22); }
            case ThunderSkillViewPayload.JUDGMENT_READY -> t.extendCharge(now, Math.max(12, cue.ticks()));
            case ThunderSkillViewPayload.JUDGMENT_FIRE -> { t.extendUlt(now, 45); t.extendBurst(now, 26); }
            default -> {}
        }
    }

    /** Local low-latency cue hook for Yingxiao's NightSkillViewPayload. */
    public static void receiveYingxiaoCue(NightSkillViewPayload cue) {
        if (cue == null || !cue.valid()) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        var t = TRACKS.computeIfAbsent(mc.player, ignored -> new Track());
        int now = mc.player.tickCount;
        int action = cue.action();
        if (action == NightSkillViewPayload.CANCEL) {
            t.chargeUntil = Integer.MIN_VALUE;
            return;
        }
        t.triggerSkill(now, action, AbilityVfxGeometry.ARC, Math.max(12, cue.ticks()));
        switch (action) {
            case NightSkillViewPayload.THROW -> t.extendBurst(now, 16);
            case NightSkillViewPayload.MERGE -> { t.extendGuard(now, 45); t.extendDash(now, 18); }
            case NightSkillViewPayload.DASH, NightSkillViewPayload.RETURN -> { t.extendDash(now, 22); t.extendBurst(now, 18); }
            case NightSkillViewPayload.SHIELD -> { t.extendUlt(now, 50); t.extendGuard(now, 50); t.extendBurst(now, 24); }
            case NightSkillViewPayload.READY -> t.extendCharge(now, Math.max(14, cue.ticks()));
            case NightSkillViewPayload.STRIKE -> { t.extendUlt(now, 60); t.extendBurst(now, 26); t.extendDash(now, 20); }
            default -> {}
        }
    }

    /** Advance a smooth, frame-idempotent phase accumulator for variable-speed orbits/ribbons. */
    public static float advancePhase(Player p, int slot, float partial, float ratePerTick) {
        var t = TRACKS.computeIfAbsent(p, ignored -> new Track());
        double now = p.tickCount + Math.clamp(partial, 0f, 1f);
        return t.phases[Math.clamp(slot, 0, t.phases.length - 1)].advance(now, ratePerTick);
    }

    public static Frame frame(Player p, float partial) {
        var t = TRACKS.computeIfAbsent(p, ignored -> new Track());
        float pt = Math.clamp(partial, 0f, 1f);
        float clock = p.tickCount + pt;
        float skillPulse = windowEnvelope(clock, t.skillStart, t.skillStart + t.skillDuration, 2.5f, 6.0f);
        float guardW = windowEnvelope(clock, t.guardStart, t.guardUntil, 3.0f, 8.0f);
        float ultW = windowEnvelope(clock, t.ultStart, t.ultUntil, 3.5f, 10.0f);
        float chargeW = windowEnvelope(clock, t.chargeStart, t.chargeUntil, 2.5f, 5.0f);
        float burstW = windowEnvelope(clock, t.burstStart, t.burstUntil, 1.8f, 7.0f);
        float dashW = windowEnvelope(clock, t.dashStart, t.dashUntil, 1.6f, 6.0f);
        return new Frame(
                Mth.lerp(pt, t.prevSpeed, t.speed),
                Mth.lerp(pt, t.prevRunBlend, t.runBlend),
                Mth.lerp(pt, t.prevLateral, t.lateral),
                Mth.lerp(pt, t.prevStop, t.stop),
                Mth.lerp(pt, t.prevLand, t.land),
                Mth.lerp(pt, t.prevVertical, t.vertical),
                Mth.lerp(pt, t.prevTurn, t.turn),
                Mth.lerp(pt, t.prevRibbonLag, t.ribbonLag),
                Mth.lerp(pt, t.prevCapeLag, t.capeLag),
                Mth.lerp(pt, t.prevSwingPulse, t.swingPulse),
                clock,
                t.skillVariant, t.skillKind, skillPulse,
                guardW, ultW, chargeW, burstW, dashW);
    }

    private static float windowEnvelope(float clock, int start, int until, float fadeIn, float fadeOut) {
        if (until <= start || clock < start || clock >= until) return 0f;
        float in = smooth((clock - start) / Math.max(0.5f, fadeIn));
        float out = smooth((until - clock) / Math.max(0.5f, fadeOut));
        return Math.min(in, out);
    }

    public static float smooth(float t) {
        float c = Math.clamp(t, 0f, 1f);
        return c * c * (3f - 2f * c);
    }
}
