package com.myriad.client.input;

import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.rivet.ImpactHammer;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.rivet.RivetInputState;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.client.ClientDataHolder;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.RivetInputPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Client-side Rivet W tap/preview/rotate/reclaim and Q charge input controller. */
public final class RivetInput {
    private static final RivetInputState STATE = new RivetInputState();
    private static final DustParticleOptions CYAN = new DustParticleOptions(0x70D8E0, 0.9f);
    private static final DustParticleOptions RED = new DustParticleOptions(0xE74732, 0.9f);
    private static final DustParticleOptions AMBER = new DustParticleOptions(0xEBAF4C, 0.75f);
    private static final DustParticleOptions WHITE = new DustParticleOptions(0xFFF4D6, 0.85f);
    private static final DustParticleOptions ORANGE = new DustParticleOptions(0xFF812B, 0.9f);
    private static final DustParticleOptions GRAY = new DustParticleOptions(0x8899A0, 0.7f);

    private static Object connection;
    private static Vec3 ownAnchorPos;
    private static Vec3 ownBarricadePos;
    private static boolean qCharging;
    private static int qPressedTick;
    private static long basicBufferUntil = Long.MIN_VALUE;

    private RivetInput() {}

    public static boolean isQCharging() {
        return qCharging || ClientDataHolder.buffTicks("g1_rivet_q_charge") > 0;
    }

    /** 蓄力→强化普攻 0.15 秒（3 tick）缓冲：Q 蓄压或释放过渡中按下左键时记录最新一次意图。 */
    public static boolean offerChargeBasicFollowup(Minecraft mc) {
        if (!isRivet(mc) || mc.player == null || ClientDataHolder.buffTicks("g1_stun") > 0) return false;
        if (!isQCharging()) return false;
        basicBufferUntil = mc.player.tickCount + com.myriad.character.skills.rivet.RivetInputBuffer.WINDOW_TICKS;
        return true;
    }

    public static boolean consumeChargeBasicFollowup(Minecraft mc) {
        if (basicBufferUntil == Long.MIN_VALUE) return false;
        if (!isRivet(mc) || mc.player == null || ClientDataHolder.buffTicks("g1_stun") > 0
                || mc.player.tickCount > basicBufferUntil) {
            basicBufferUntil = Long.MIN_VALUE;
            return false;
        }
        if (isQCharging() || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0) {
            return false;
        }
        if (mc.player.getAttackStrengthScale(0.5f) < 1.0f) return false;
        basicBufferUntil = Long.MIN_VALUE;
        return true;
    }

    public static void clearBasicBuffer() {
        basicBufferUntil = Long.MIN_VALUE;
    }

    public static boolean isPreviewingW() {
        return STATE.isPreviewing();
    }

    public static float previewYawOffsetDeg() {
        return STATE.yawOffsetDeg();
    }

    public static void trackOwnDeviceVfx(Minecraft mc, AbilityVfxPayload p) {
        if (mc.player == null || p == null || p.theme() != 13 || p.owner() != mc.player.getId()) return;
        if (p.kind() == com.myriad.character.ability.AbilityVfxGeometry.WALL) {
            if (p.radius() > 1.0f) {
                ownBarricadePos = p.from();
            } else {
                ownAnchorPos = p.from();
            }
        } else if (p.kind() == com.myriad.character.ability.AbilityVfxGeometry.CANCEL) {
            if (p.variant() == 3) {
                ownBarricadePos = null;
                ownAnchorPos = null;
            }
        }
    }

    private static boolean isRivet(Minecraft mc) {
        var data = ClientDataHolder.currentPlayerSnapshot(mc);
        return mc.player != null && data != null && "rivet".equals(data.characterId())
                && data.modEnabled() && mc.gui.screen() == null;
    }

    private static boolean aimingOwnDevice(Minecraft mc) {
        if (mc.player == null || ClientDataHolder.syncedCounter("g1_rivet_anchor_active") <= 0) return false;
        Vec3 target = ownBarricadePos != null ? ownBarricadePos.add(0, 1.15, 0) : ownAnchorPos;
        if (target == null) return false;
        Vec3 eye = mc.player.getEyePosition();
        if (eye.distanceToSqr(target) > TacticalAnchor.PLACEMENT_RANGE * TacticalAnchor.PLACEMENT_RANGE + 0.25) {
            return false;
        }
        Vec3 toTarget = target.subtract(eye);
        return toTarget.lengthSqr() > 1e-6 && toTarget.normalize().dot(mc.player.getLookAngle().normalize()) >= 0.85;
    }

    public static boolean press(Minecraft mc, int slot) {
        if (!isRivet(mc)) return false;
        if (slot == CharacterType.SLOT_W) {
            connection = mc.getConnection();
            boolean sneaking = mc.player.isCrouching();
            boolean own = aimingOwnDevice(mc);
            var out = STATE.pressW(mc.player.tickCount, sneaking, own, true);
            if (out.kind() == RivetInputState.OutputKind.RECLAIM_W) {
                Packets.sendToServer(new RivetInputPayload(RivetInputPayload.Action.RECLAIM_W, 0f));
            }
            return true;
        }
        if (slot == CharacterType.SLOT_Q) {
            connection = mc.getConnection();
            qCharging = true;
            qPressedTick = mc.player.tickCount;
            Packets.sendToServer(new RivetInputPayload(RivetInputPayload.Action.Q_CHARGE_START, 0f));
            return true;
        }
        return false;
    }

    public static void releaseQ(Minecraft mc) {
        if (!qCharging) return;
        qCharging = false;
        if (mc != null && mc.player != null && connection == mc.getConnection()) {
            Packets.sendToServer(new RivetInputPayload(RivetInputPayload.Action.Q_CHARGE_RELEASE, 0f));
        }
    }

    public static void releaseW(Minecraft mc) {
        if (STATE.mode() == RivetInputState.Mode.IDLE) return;
        var out = STATE.releaseW();
        if (mc != null && mc.player != null && connection == mc.getConnection()
                && out.kind() == RivetInputState.OutputKind.DEPLOY_W) {
            Packets.sendToServer(new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, out.yawOffsetDeg()));
        }
    }

    public static boolean onScroll(Minecraft mc, double deltaY) {
        if (!STATE.isPreviewing() || mc == null || mc.player == null || mc.gui.screen() != null) return false;
        return STATE.scroll(deltaY, mc.player.isCrouching());
    }

    public static boolean onRightClick(Minecraft mc) {
        if (STATE.mode() != RivetInputState.Mode.PREVIEW_W && STATE.mode() != RivetInputState.Mode.PENDING_W) {
            return false;
        }
        boolean cancelled = STATE.rightClick();
        if (cancelled) com.myriad.client.firstperson.heavy.RivetClientAudio.playCancel();
        return cancelled;
    }

    public static void tick(Minecraft mc) {
        if (mc.player == null || mc.getConnection() != connection || !isRivet(mc)) {
            if (STATE.mode() != RivetInputState.Mode.IDLE) STATE.reset();
            qCharging = false;
            basicBufferUntil = Long.MIN_VALUE;
            if (mc.player == null || mc.getConnection() != connection) {
                ownAnchorPos = null;
                ownBarricadePos = null;
            }
            return;
        }
        if (basicBufferUntil != Long.MIN_VALUE && (ClientDataHolder.buffTicks("g1_stun") > 0
                || mc.player.tickCount > basicBufferUntil)) {
            basicBufferUntil = Long.MIN_VALUE;
        }
        if (qCharging && !MyriadClient.KEY_SKILL_Q.isDown()) {
            releaseQ(mc);
        } else if (qCharging && mc.level != null && mc.level.getGameTime() % 2 == 0) {
            renderPushLinePreview(mc);
        }
        if (STATE.mode() != RivetInputState.Mode.IDLE && !MyriadClient.KEY_SKILL_W.isDown()) {
            releaseW(mc);
            return;
        }
        STATE.tickW(mc.player.tickCount);
        if (STATE.isPreviewing() && mc.level != null) {
            renderPreviewMesh(mc);
        }
    }

    private static void renderPreviewMesh(Minecraft mc) {
        var player = mc.player;
        var level = mc.level;
        if (player == null || level == null) return;
        Vec3 eye = player.getEyePosition();
        var hit = level.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(TacticalAnchor.PLACEMENT_RANGE)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        boolean valid = false;
        boolean barricade = false;
        Vec3 from;
        Vec3 normal;
        if (hit.getType() == HitResult.Type.BLOCK
                && eye.distanceToSqr(hit.getLocation()) <= TacticalAnchor.PLACEMENT_RANGE * TacticalAnchor.PLACEMENT_RANGE + 0.01
                && level.getWorldBorder().isWithinBounds(hit.getBlockPos())
                && hit.getDirection() != Direction.DOWN) {
            if (hit.getDirection() == Direction.UP) {
                barricade = true;
                Vec3 ground = hit.getLocation();
                Vec3 toCaster = player.position().subtract(ground).multiply(1, 0, 1);
                Vec3 base = toCaster.lengthSqr() < 1e-4
                        ? Vec3.directionFromRotation(0, player.getYRot()).scale(-1)
                        : toCaster.normalize();
                double rad = Math.toRadians(STATE.yawOffsetDeg());
                normal = new Vec3(base.x * Math.cos(rad) - base.z * Math.sin(rad), 0,
                        base.x * Math.sin(rad) + base.z * Math.cos(rad)).normalize();
                valid = isClientFootprintClear(level, ground, normal);
                from = ground;
            } else {
                valid = !level.getBlockState(hit.getBlockPos()).getCollisionShape(level, hit.getBlockPos()).isEmpty();
                normal = Vec3.atLowerCornerOf(hit.getDirection().getUnitVec3i());
                from = hit.getLocation().add(normal.scale(0.035));
            }
        } else {
            // Aiming at air/out-of-range: show red invalid barricade ghost at max range on ground-level horizontal plane
            barricade = true;
            Vec3 flatLook = new Vec3(player.getLookAngle().x, 0, player.getLookAngle().z);
            Vec3 base = flatLook.lengthSqr() < 1e-4
                    ? Vec3.directionFromRotation(0, player.getYRot()).scale(-1)
                    : flatLook.normalize().scale(-1);
            double rad = Math.toRadians(STATE.yawOffsetDeg());
            normal = new Vec3(base.x * Math.cos(rad) - base.z * Math.sin(rad), 0,
                    base.x * Math.sin(rad) + base.z * Math.cos(rad)).normalize();
            from = eye.add(player.getLookAngle().scale(TacticalAnchor.PLACEMENT_RANGE));
            from = new Vec3(from.x, player.getY(), from.z);
        }
        var snap = ClientDataHolder.currentPlayerSnapshot(mc);
        var stationSkill = FirstGroupSkills.node("rivet", 0);
        boolean hasStation = snap != null && stationSkill != null
                && snap.skillLevels().getOrDefault(stationSkill.getId(), 0) > 0;
        int kind = valid
                ? com.myriad.character.ability.AbilityVfxGeometry.RETICLE
                : com.myriad.character.ability.AbilityVfxGeometry.INVALID;
        float radius = barricade ? (float) RivetBarricades.HALF_WIDTH : 0.38f;
        var payload = new AbilityVfxPayload(
                player.getId(), -1, com.myriad.character.skills.rivet.RivetVfx.THEME,
                com.myriad.character.skills.rivet.RivetVfx.BARRICADE_VARIANT,
                kind, from, from.add(normal), radius, hasStation ? 1f : 0f,
                3, level.getGameTime(), true);
        com.myriad.client.particle.AbilityMeshParticle.receive(payload);
    }

    private static boolean isClientFootprintClear(net.minecraft.client.multiplayer.ClientLevel level, Vec3 center, Vec3 normal) {
        Vec3 right = new Vec3(-normal.z, 0, normal.x);
        double ex = Math.abs(right.x) * RivetBarricades.HALF_WIDTH + Math.abs(normal.x) * RivetBarricades.HALF_DEPTH;
        double ez = Math.abs(right.z) * RivetBarricades.HALF_WIDTH + Math.abs(normal.z) * RivetBarricades.HALF_DEPTH;
        int minX = (int) Math.floor(center.x - ex), maxX = (int) Math.floor(center.x + ex);
        int minZ = (int) Math.floor(center.z - ez), maxZ = (int) Math.floor(center.z + ez);
        int minY = (int) Math.floor(center.y + 0.05), maxY = (int) Math.floor(center.y + RivetBarricades.HEIGHT - 0.05);
        for (int bx = minX; bx <= maxX; bx++) {
            for (int bz = minZ; bz <= maxZ; bz++) {
                if (!level.hasChunk(bx >> 4, bz >> 4)) return false;
                for (int by = minY; by <= maxY; by++) {
                    BlockPos pos = new BlockPos(bx, by, bz);
                    var shape = level.getBlockState(pos).getCollisionShape(level, pos);
                    if (shape.isEmpty()) continue;
                    for (AABB aabb : shape.toAabbs()) {
                        AABB wb = aabb.move(bx, by, bz);
                        if (wb.maxY <= center.y + 0.05 || wb.minY >= center.y + RivetBarricades.HEIGHT - 0.05) continue;
                        double cx = (wb.minX + wb.maxX) * 0.5, cz = (wb.minZ + wb.maxZ) * 0.5;
                        double rx = (wb.maxX - wb.minX) * 0.5 - 0.01, rz = (wb.maxZ - wb.minZ) * 0.5 - 0.01;
                        if (rx <= 0 || rz <= 0) continue;
                        double dx = cx - center.x, dz = cz - center.z;
                        if (Math.abs(dx * normal.x + dz * normal.z) < rx * Math.abs(normal.x) + rz * Math.abs(normal.z) + RivetBarricades.HALF_DEPTH
                                && Math.abs(dx * right.x + dz * right.z) < rx * Math.abs(right.x) + rz * Math.abs(right.z) + RivetBarricades.HALF_WIDTH) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static void drawRing(Minecraft mc, DustParticleOptions color, Vec3 center, double radius, int pts) {
        for (int i = 0; i < pts; i++) {
            double a = Math.TAU * i / pts;
            spawnDot(mc, color, center.add(Math.cos(a) * radius, 0, Math.sin(a) * radius));
        }
    }

    private static void renderPushLinePreview(Minecraft mc) {
        var player = mc.player;
        var level = mc.level;
        if (player == null || level == null) return;
        int held = Math.clamp(player.tickCount - qPressedTick, 0, ImpactHammer.MAX_CHARGE_TICKS);
        float ratio = held <= ImpactHammer.WINDUP_TICKS ? 0f
                : Math.clamp((held - ImpactHammer.WINDUP_TICKS)
                        / (float) (ImpactHammer.MAX_CHARGE_TICKS - ImpactHammer.WINDUP_TICKS), 0f, 1f);
        double hitRange = ImpactHammer.HIT_RANGE + (ImpactHammer.MAX_CHARGE_HIT_RANGE - ImpactHammer.HIT_RANGE) * ratio;
        double pushDist = ImpactHammer.PUSH_DISTANCE + (ImpactHammer.MAX_CHARGE_PUSH_DISTANCE - ImpactHammer.PUSH_DISTANCE) * ratio;
        Vec3 flatDir = new Vec3(player.getLookAngle().x, 0, player.getLookAngle().z);
        if (flatDir.lengthSqr() < 1e-6) return;
        flatDir = flatDir.normalize();
        Vec3 eye = player.getEyePosition();
        Vec3 rayEnd = eye.add(player.getLookAngle().scale(hitRange + 0.5));
        net.minecraft.world.entity.LivingEntity primary = null;
        double bestDist = Double.MAX_VALUE;
        for (var e : level.entitiesForRendering()) {
            if (!(e instanceof net.minecraft.world.entity.LivingEntity le) || le == player || !le.isAlive() || le.isSpectator()) {
                continue;
            }
            if (le.position().distanceToSqr(player.position()) > (hitRange + 1.0) * (hitRange + 1.0)) continue;
            var hit = le.getBoundingBox().inflate(0.35).clip(eye, rayEnd);
            if (hit.isPresent()) {
                double d2 = hit.get().distanceToSqr(eye);
                if (d2 < bestDist) {
                    bestDist = d2;
                    primary = le;
                }
            }
        }
        Vec3 enemyPos = primary != null ? primary.position().add(0, 0.9, 0) : null;
        Vec3 wallHit = null;
        boolean hitsOwnBarricade = false;
        if (enemyPos != null) {
            Vec3 end = enemyPos.add(flatDir.scale(pushDist));
            var clip = level.clip(new ClipContext(enemyPos, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (clip.getType() == HitResult.Type.BLOCK) {
                wallHit = clip.getLocation();
            }
            if (ownBarricadePos != null && wallHit == null) {
                if (enemyPos.distanceTo(ownBarricadePos.add(0, 0.9, 0)) <= pushDist + 0.5) {
                    Vec3 toB = ownBarricadePos.add(0, 0.9, 0).subtract(enemyPos);
                    if (toB.dot(flatDir) > 0 && toB.subtract(flatDir.scale(toB.dot(flatDir))).horizontalDistance() <= 1.6) {
                        wallHit = enemyPos.add(flatDir.scale(Math.min(pushDist, toB.dot(flatDir))));
                        hitsOwnBarricade = true;
                    }
                }
            }
        }
        boolean anchorReady = ClientDataHolder.syncedCounter("g1_rivet_anchor_active") > 0
                && ClientDataHolder.buffTicks("g1_rivet_anchor_recovery") == 0;
        var est = ImpactHammer.estimatePushLine(enemyPos, flatDir, pushDist, wallHit,
                anchorReady, ownAnchorPos, hitsOwnBarricade, false);
        DustParticleOptions dust = switch (est.color()) {
            case WHITE -> WHITE;
            case ORANGE -> ORANGE;
            case CYAN -> CYAN;
            case GRAY -> GRAY;
        };
        Vec3 from = est.color() == ImpactHammer.PushLineColor.GRAY ? player.position().add(0, 0.15, 0) : est.start();
        Vec3 to = est.color() == ImpactHammer.PushLineColor.GRAY ? from.add(flatDir.scale(hitRange)) : est.end();
        for (int i = 1; i <= 8; i++) {
            spawnDot(mc, dust, from.lerp(to, i / 8.0));
        }
    }

    private static void spawnDot(Minecraft mc, DustParticleOptions color, Vec3 pos) {
        var dot = mc.particleEngine.createParticle(color, pos.x, pos.y, pos.z, 0, 0, 0);
        if (dot != null) {
            dot.setParticleSpeed(0, 0, 0);
            dot.setLifetime(3);
        }
    }
}
