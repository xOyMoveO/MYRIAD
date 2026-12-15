package com.myriad.character.skills.sulan;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Sulan training-ground drills (#241). Every mode states whether it is a preset fixture or a real cast start.
 * Preset fixtures place Wind Eyes and practice dummies relative to the player's facing; wall/elevation also place
 * reversible temporary blocks whose original states are restored on clear, timeout, AbilityRuntime.clear(p) /
 * clearAll(), or when another drill starts. Real cast starts never spawn preset Wind Eyes.
 */
public final class SulanDrill {
    public static final int MIN_WALL_HEIGHT = 1, MAX_WALL_HEIGHT = 4, DEFAULT_WALL_HEIGHT = 2;
    public static final int MIN_ELEVATION = -2, MAX_ELEVATION = 3, DEFAULT_ELEVATION = 2;
    public static final int ACTIVE_TICKS = 1200;
    public static final int VOLLEY_INTERVAL = 30, MAX_VOLLEYS = 10;
    public static final double VOLLEY_SPEED = 1.2;
    public static final int INTERRUPT_INTERVAL = 60, INTERRUPT_WARNING = 10;
    public static final int STUN_TICKS = 10, ROOT_TICKS = 15;
    public static final String FIXTURE_TAG_KEY = "message.myriad.sulan_drill.tag.fixture";
    public static final String REAL_TAG_KEY = "message.myriad.sulan_drill.tag.real";
    private static final double STRAFE_AMPLITUDE = 1.8, STRAFE_PHASE = 0.1;

    /** Last successfully started mode for a player, kept for diagnostics and tests. */
    public record LastStart(String mode, boolean fixture, String messageKey) {}

    private record Frame(Vec3 forward, Vec3 right, Vec3 left) {}

    private static final class Session {
        final ServerPlayer player;
        final ServerLevel level;
        final String mode;
        final boolean fixture;
        final String messageKey;
        final int parameter;
        final List<UUID> dummies = new ArrayList<>();
        final List<UUID> arrows = new ArrayList<>();
        final LinkedHashMap<BlockPos, BlockState> blocks = new LinkedHashMap<>();
        UUID primaryDummy;
        Vec3 anchor;
        Vec3 strafeRight;
        boolean interruptApplied;
        int volleys;
        int interrupts;
        boolean active = true;

        Session(ServerPlayer player, ServerLevel level, String mode, boolean fixture, String messageKey, int parameter) {
            this.player = player;
            this.level = level;
            this.mode = mode;
            this.fixture = fixture;
            this.messageKey = messageKey;
            this.parameter = parameter;
        }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static final Map<UUID, LastStart> LAST_STARTS = new HashMap<>();

    private SulanDrill() {}

    public static LiteralArgumentBuilder<CommandSourceStack> command() {
        var cmd = Commands.literal("wind")
                .requires(src -> src.getEntity() instanceof ServerPlayer p
                        && TrainingMode.isEnabled(p) && SulanAudio.holdsBlade(p));
        for (String mode : new String[]{"triangle", "pair", "overlap", "strafe", "volley", "interrupt", "real"}) {
            cmd.then(Commands.literal(mode).executes(ctx -> start(ctx.getSource().getPlayerOrException(), mode, 0)));
        }
        cmd.then(Commands.literal("wall")
                .executes(ctx -> start(ctx.getSource().getPlayerOrException(), "wall", DEFAULT_WALL_HEIGHT))
                .then(Commands.argument("height", IntegerArgumentType.integer(MIN_WALL_HEIGHT, MAX_WALL_HEIGHT))
                        .executes(ctx -> start(ctx.getSource().getPlayerOrException(), "wall",
                                IntegerArgumentType.getInteger(ctx, "height")))));
        cmd.then(Commands.literal("elevation")
                .executes(ctx -> start(ctx.getSource().getPlayerOrException(), "elevation", DEFAULT_ELEVATION))
                .then(Commands.argument("deltaY", IntegerArgumentType.integer(MIN_ELEVATION, MAX_ELEVATION))
                        .executes(ctx -> start(ctx.getSource().getPlayerOrException(), "elevation",
                                IntegerArgumentType.getInteger(ctx, "deltaY")))));
        cmd.then(Commands.literal("clear")
                .executes(ctx -> start(ctx.getSource().getPlayerOrException(), "clear", 0)));
        return cmd;
    }

    public static int start(ServerPlayer p, String mode, int parameter) {
        if (p == null || mode == null || !TrainingMode.isEnabled(p) || !SulanAudio.holdsBlade(p)) return 0;
        if ("clear".equals(mode)) {
            clear(p);
            p.sendSystemMessage(Component.translatable("message.myriad.sulan_drill.clear"));
            return 1;
        }
        if (!isSupportedMode(mode)) return 0;
        Session previous = SESSIONS.get(p.getUUID());
        if (previous != null) closeSession(previous, false);
        WindEyes.clear(p);
        ServerLevel level = (ServerLevel) p.level();
        boolean fixture = isFixtureMode(mode);
        int param = clampParameter(mode, parameter);
        String messageKey = "message.myriad.sulan_drill." + mode;
        Session session = new Session(p, level, mode, fixture, messageKey, param);
        boolean built;
        try {
            built = switch (mode) {
                case "triangle" -> buildTriangle(session);
                case "pair" -> buildPair(session);
                case "overlap" -> buildOverlap(session);
                case "wall" -> buildWall(session, param);
                case "elevation" -> buildElevation(session, param);
                case "strafe" -> buildStrafe(session);
                case "volley" -> buildVolley(session);
                case "interrupt" -> buildInterrupt(session);
                case "real" -> buildReal(session);
                default -> false;
            };
        } catch (RuntimeException failure) {
            closeSession(session, true);
            p.sendSystemMessage(Component.translatable("message.myriad.sulan_drill.spawn_failed"));
            return 0;
        }
        if (!built) {
            closeSession(session, true);
            p.sendSystemMessage(Component.translatable("message.myriad.sulan_drill.spawn_failed"));
            return 0;
        }
        SESSIONS.put(p.getUUID(), session);
        LAST_STARTS.put(p.getUUID(), new LastStart(mode, fixture, messageKey));
        p.sendSystemMessage(messageFor(session));
        var cast = AbilityRuntime.context(p, FirstGroupSkills.node("sulan", 0));
        cast.whileActive(ACTIVE_TICKS, age -> tickSession(session, age),
                () -> { if (session.active) closeSession(session, true); });
        return 1;
    }

    /** Explicit clear command target and AbilityRuntime.clear(p) hook. */
    public static void clear(ServerPlayer p) {
        if (p == null) return;
        Session session = SESSIONS.get(p.getUUID());
        if (session != null) closeSession(session, false);
        WindEyes.clear(p);
    }

    public static void clearAll() {
        for (Session session : new ArrayList<>(SESSIONS.values())) closeSession(session, false);
        SESSIONS.clear();
        LAST_STARTS.clear();
        WindEyes.clearAll();
    }

    public static boolean isActive(ServerPlayer p) {
        Session session = p == null ? null : SESSIONS.get(p.getUUID());
        return session != null && session.active;
    }

    public static LastStart lastStart(ServerPlayer p) {
        return p == null ? null : LAST_STARTS.get(p.getUUID());
    }

    public static int temporaryBlockCount(ServerPlayer p) {
        Session session = p == null ? null : SESSIONS.get(p.getUUID());
        return session == null ? 0 : session.blocks.size();
    }

    public static int trackedDummyCount(ServerPlayer p) {
        Session session = p == null ? null : SESSIONS.get(p.getUUID());
        return session == null ? 0 : session.dummies.size();
    }

    private static boolean isSupportedMode(String mode) {
        return switch (mode) {
            case "triangle", "pair", "overlap", "wall", "elevation",
                    "strafe", "volley", "interrupt", "real" -> true;
            default -> false;
        };
    }

    private static boolean isFixtureMode(String mode) {
        return switch (mode) {
            case "triangle", "pair", "overlap", "wall", "elevation" -> true;
            default -> false;
        };
    }

    private static int clampParameter(String mode, int parameter) {
        return switch (mode) {
            case "wall" -> Math.clamp(parameter, MIN_WALL_HEIGHT, MAX_WALL_HEIGHT);
            case "elevation" -> Math.clamp(parameter, MIN_ELEVATION, MAX_ELEVATION);
            default -> parameter;
        };
    }

    private static Frame frame(ServerPlayer p) {
        Vec3 forward = Vec3.directionFromRotation(0, p.getYRot());
        forward = new Vec3(forward.x, 0, forward.z);
        forward = forward.lengthSqr() < 1.0E-8 ? new Vec3(0, 0, 1) : forward.normalize();
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        Vec3 left = new Vec3(forward.z, 0, -forward.x);
        return new Frame(forward, right, left);
    }

    private static Frame cardinalFrame(ServerPlayer p) {
        Vec3 forward = frame(p).forward();
        Vec3 snapped = Math.abs(forward.x) >= Math.abs(forward.z)
                ? new Vec3(forward.x >= 0 ? 1 : -1, 0, 0)
                : new Vec3(0, 0, forward.z >= 0 ? 1 : -1);
        return new Frame(snapped, new Vec3(-snapped.z, 0, snapped.x), new Vec3(snapped.z, 0, -snapped.x));
    }

    private static boolean buildTriangle(Session s) {
        Frame f = frame(s.player);
        Vec3 origin = s.player.position();
        Vec3 forward = f.forward();
        if (!spawnEye(s, origin.add(forward.scale(6)))) return false;
        if (!spawnEye(s, origin.add(forward.scale(9)).add(f.left().scale(6)))) return false;
        if (!spawnEye(s, origin.add(f.left().scale(9)))) return false;
        if (spawnEnemyDummy(s, origin.add(forward.scale(4.5)).add(f.left().scale(1.8))) == null) return false;
        if (spawnEnemyDummy(s, origin.add(forward.scale(7.2)).add(f.left().scale(4.2))) == null) return false;
        return true;
    }

    private static boolean buildPair(Session s) {
        Frame f = frame(s.player);
        Vec3 origin = s.player.position();
        Vec3 forward = f.forward();
        if (!spawnEye(s, origin.add(forward.scale(6)).add(f.right().scale(2.5)))) return false;
        if (!spawnEye(s, origin.add(forward.scale(6)).add(f.left().scale(2.5)))) return false;
        if (spawnEnemyDummy(s, origin.add(forward.scale(8))) == null) return false;
        return true;
    }

    private static boolean buildOverlap(Session s) {
        Frame f = frame(s.player);
        Vec3 origin = s.player.position();
        Vec3 forward = f.forward();
        if (!spawnEye(s, origin.add(forward.scale(6)))) return false;
        if (!spawnEye(s, origin.add(forward.scale(6)).add(f.right().scale(0.6)))) return false;
        if (!spawnEye(s, origin.add(forward.scale(10)))) return false;
        if (spawnEnemyDummy(s, origin.add(forward.scale(7.5)).add(f.right().scale(1.8))) == null) return false;
        return true;
    }

    private static boolean buildWall(Session s, int height) {
        Frame f = cardinalFrame(s.player);
        BlockPos base = BlockPos.containing(s.player.position());
        BlockState stone = Blocks.STONE.defaultBlockState();
        int placed = 0;
        // Cross wall at forward 4 spanning left 3..right 3.
        for (int side = -3; side <= 3; side++) {
            for (int layer = 0; layer < height; layer++) {
                if (placeTemporaryAir(s, lattice(base, f, 4, side, layer), stone)) placed++;
            }
        }
        // Side wall at right 3 spanning forward 5..8, forming an L-shaped corner.
        for (int along = 5; along <= 8; along++) {
            for (int layer = 0; layer < height; layer++) {
                if (placeTemporaryAir(s, lattice(base, f, along, 3, layer), stone)) placed++;
            }
        }
        if (placed == 0) return false;
        Vec3 dummyPos = cellCenter(base, f, 5, 0, base.getY());
        if (spawnEnemyDummy(s, dummyPos) == null) return false;
        Vec3 eyePos = cellCenter(base, f, 6, 4, base.getY());
        if (!spawnEye(s, eyePos)) return false;
        return true;
    }

    private static boolean buildElevation(Session s, int deltaY) {
        Frame f = cardinalFrame(s.player);
        BlockPos base = BlockPos.containing(s.player.position());
        BlockState stone = Blocks.STONE.defaultBlockState();
        int placed = 0;
        if (deltaY > 0) {
            for (int along = 4; along <= 8; along++) {
                for (int side = -2; side <= 2; side++) {
                    for (int layer = 0; layer < deltaY; layer++) {
                        if (placeTemporaryAir(s, lattice(base, f, along, side, layer), stone)) placed++;
                    }
                }
            }
            if (deltaY >= 2) {
                for (int side = -2; side <= 2; side++) {
                    for (int layer = 0; layer < deltaY - 1; layer++) {
                        if (placeTemporaryAir(s, lattice(base, f, 3, side, layer), stone)) placed++;
                    }
                }
            }
        } else if (deltaY < 0) {
            int depth = -deltaY;
            for (int along = 4; along <= 8; along++) {
                for (int side = -2; side <= 2; side++) {
                    for (int layer = -depth; layer <= -1; layer++) {
                        if (clearTemporary(s, lattice(base, f, along, side, layer))) placed++;
                    }
                    if (ensureTemporaryFloor(s, lattice(base, f, along, side, -depth - 1))) placed++;
                }
            }
        }
        if (deltaY != 0 && placed == 0) return false;
        double surfaceY = base.getY() + deltaY;
        Vec3 dummyPos = cellCenter(base, f, 6, 1, surfaceY);
        if (spawnEnemyDummy(s, dummyPos) == null) return false;
        Vec3 eyePos = cellCenter(base, f, 6, -1, surfaceY);
        if (!spawnEye(s, eyePos)) return false;
        return true;
    }

    private static boolean buildStrafe(Session s) {
        Frame f = frame(s.player);
        Vec3 anchor = s.player.position().add(f.forward().scale(6));
        Villager dummy = spawnEnemyDummy(s, anchor);
        if (dummy == null) return false;
        s.primaryDummy = dummy.getUUID();
        s.anchor = anchor;
        s.strafeRight = f.right();
        return true;
    }

    private static boolean buildVolley(Session s) {
        Frame f = frame(s.player);
        Vec3 anchor = s.player.position().add(f.forward().scale(10));
        Villager dummy = spawnEnemyDummy(s, anchor);
        if (dummy == null) return false;
        s.primaryDummy = dummy.getUUID();
        s.anchor = anchor;
        return true;
    }

    private static boolean buildInterrupt(Session s) {
        Frame f = frame(s.player);
        Vec3 anchor = s.player.position().add(f.forward().scale(6));
        Villager dummy = spawnEnemyDummy(s, anchor);
        if (dummy == null) return false;
        s.primaryDummy = dummy.getUUID();
        s.anchor = anchor;
        return true;
    }

    private static boolean buildReal(Session s) {
        Frame f = frame(s.player);
        Vec3 origin = s.player.position();
        Vec3 forward = f.forward();
        if (spawnEnemyDummy(s, origin.add(forward.scale(6)).add(f.right().scale(2.5))) == null) return false;
        if (spawnEnemyDummy(s, origin.add(forward.scale(6)).add(f.left().scale(2.5))) == null) return false;
        if (spawnFriendlyDummy(s, origin.add(forward.scale(8))) == null) return false;
        return true;
    }

    private static BlockPos lattice(BlockPos base, Frame f, int along, int side, int layer) {
        double x = base.getX() + 0.5 + f.forward().x * along + f.right().x * side;
        double z = base.getZ() + 0.5 + f.forward().z * along + f.right().z * side;
        return BlockPos.containing(x, base.getY() + layer, z);
    }

    private static Vec3 cellCenter(BlockPos base, Frame f, double along, double side, double y) {
        double x = base.getX() + 0.5 + f.forward().x * along + f.right().x * side;
        double z = base.getZ() + 0.5 + f.forward().z * along + f.right().z * side;
        return new Vec3(x, y, z);
    }

    private static boolean placeTemporaryAir(Session s, BlockPos pos, BlockState state) {
        if (!s.level.isInWorldBounds(pos)) return false;
        BlockState current = s.level.getBlockState(pos);
        if (!current.isAir()) return false;
        s.blocks.put(pos, current);
        s.level.setBlockAndUpdate(pos, state);
        return true;
    }

    private static boolean clearTemporary(Session s, BlockPos pos) {
        if (!s.level.isInWorldBounds(pos)) return false;
        BlockState current = s.level.getBlockState(pos);
        if (current.isAir() || current.is(Blocks.BEDROCK) || current.is(Blocks.BARRIER)) return false;
        s.blocks.put(pos, current);
        s.level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        return true;
    }

    private static boolean ensureTemporaryFloor(Session s, BlockPos pos) {
        if (!s.level.isInWorldBounds(pos)) return false;
        BlockState current = s.level.getBlockState(pos);
        if (!current.getCollisionShape(s.level, pos).isEmpty()) return false;
        s.blocks.put(pos, current);
        s.level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        return true;
    }

    private static boolean spawnEye(Session s, Vec3 at) {
        return WindEyes.spawnAt(s.player, at) != null;
    }

    private static Villager spawnEnemyDummy(Session s, Vec3 at) {
        Villager dummy = JiarenManager.createPracticeTarget(s.player);
        if (dummy == null) return null;
        placeDummy(s, dummy, at);
        return dummy;
    }

    private static Villager spawnFriendlyDummy(Session s, Vec3 at) {
        Set<UUID> before = new HashSet<>();
        AABB area = new AABB(s.player.position(), s.player.position()).inflate(32.0);
        for (Villager existing : s.level.getEntitiesOfClass(Villager.class, area,
                v -> JiarenManager.ownedBy(s.player, v))) {
            before.add(existing.getUUID());
        }
        JiarenManager.createFriendly(s.player);
        Villager created = null;
        for (Villager candidate : s.level.getEntitiesOfClass(Villager.class, area,
                v -> JiarenManager.ownedBy(s.player, v) && JiarenManager.isFriendlyDummy(s.player, v)
                        && !before.contains(v.getUUID()))) {
            created = candidate;
            break;
        }
        if (created == null) return null;
        placeDummy(s, created, at);
        return created;
    }

    private static void placeDummy(Session s, Villager dummy, Vec3 at) {
        dummy.setPos(at);
        dummy.setDeltaMovement(Vec3.ZERO);
        dummy.setYRot(s.player.getYRot() + 180.0F);
        dummy.setOnGround(true);
        s.dummies.add(dummy.getUUID());
    }

    private static Component tagComponent(boolean fixture) {
        return Component.translatable(fixture ? FIXTURE_TAG_KEY : REAL_TAG_KEY);
    }

    private static Component messageFor(Session s) {
        Component tag = tagComponent(s.fixture);
        return switch (s.mode) {
            case "wall", "elevation" -> Component.translatable(s.messageKey, tag, s.parameter);
            default -> Component.translatable(s.messageKey, tag);
        };
    }

    private static boolean tickSession(Session s, int age) {
        ServerPlayer p = s.player;
        if (!s.active) return false;
        if (age >= ACTIVE_TICKS) {
            boolean fixture = s.fixture;
            closeSession(s, true);
            p.sendSystemMessage(Component.translatable("message.myriad.sulan_drill.timeout", tagComponent(fixture)));
            return false;
        }
        if (s.level != p.level() || !TrainingMode.isEnabled(p) || !dummiesPresent(s)) {
            closeSession(s, true);
            return false;
        }
        switch (s.mode) {
            case "strafe" -> tickStrafe(s, age);
            case "volley" -> tickVolley(s, age);
            case "interrupt" -> tickInterrupt(s, age);
            default -> {}
        }
        return true;
    }

    private static boolean dummiesPresent(Session s) {
        for (UUID id : s.dummies) {
            Entity entity = s.level.getEntity(id);
            if (!(entity instanceof LivingEntity living) || living.isRemoved() || !living.isAlive()
                    || !JiarenManager.ownedBy(s.player, living)) {
                return false;
            }
        }
        return true;
    }

    private static void tickStrafe(Session s, int age) {
        Entity entity = s.primaryDummy == null ? null : s.level.getEntity(s.primaryDummy);
        if (!(entity instanceof Villager dummy) || s.anchor == null || s.strafeRight == null) return;
        double lateral = dummy.position().subtract(s.anchor).dot(s.strafeRight);
        double target = STRAFE_AMPLITUDE * Math.sin(age * STRAFE_PHASE);
        Vec3 delta = s.strafeRight.scale(target - lateral);
        if (delta.lengthSqr() > 1.0E-8) dummy.move(MoverType.SELF, delta);
    }

    private static void tickVolley(Session s, int age) {
        if (age <= 0 || age % VOLLEY_INTERVAL != 0 || s.volleys >= MAX_VOLLEYS) return;
        Entity entity = s.primaryDummy == null ? null : s.level.getEntity(s.primaryDummy);
        if (!(entity instanceof Villager dummy)) return;
        ServerPlayer p = s.player;
        Vec3 from = dummy.getEyePosition();
        Vec3 dir = p.getEyePosition().add(0, -0.35, 0).subtract(from);
        if (dir.lengthSqr() < 1.0E-4) return;
        dir = dir.normalize();
        var arrow = EntityTypes.ARROW.create(s.level, EntitySpawnReason.MOB_SUMMONED);
        if (arrow == null) return;
        arrow.setOwner(dummy);
        arrow.setBaseDamage(1.0);
        arrow.setNoGravity(true);
        arrow.setPos(from.add(dir.scale(0.6)));
        arrow.shoot(dir.x, dir.y, dir.z, (float) VOLLEY_SPEED, 0.0F);
        if (!s.level.addFreshEntity(com.myriad.game.ModEntityTracker.markGenerated(arrow))) return;
        s.arrows.add(arrow.getUUID());
        s.volleys++;
        s.level.sendParticles(p, ParticleTypes.CLOUD, false, false,
                from.x, from.y, from.z, 4, 0.05, 0.05, 0.05, 0.01);
    }

    private static void tickInterrupt(Session s, int age) {
        if (age <= 0) return;
        ServerPlayer p = s.player;
        if (age % INTERRUPT_INTERVAL == 0) {
            int cycle = age / INTERRUPT_INTERVAL;
            boolean stun = cycle % 2 == 1;
            if (p.isAlive()) {
                var data = PlayerDataProvider.get(p);
                data.setBuff(stun ? "g1_stun" : "g1_root", stun ? STUN_TICKS : ROOT_TICKS);
                if (p.connection != null) PlayerDataProvider.syncToClient(p);
                s.interruptApplied = true;
                s.interrupts++;
            }
            interruptParticles(s, p, stun);
        } else if (age % INTERRUPT_INTERVAL == INTERRUPT_INTERVAL - INTERRUPT_WARNING) {
            int cycle = age / INTERRUPT_INTERVAL + 1;
            boolean stun = cycle % 2 == 1;
            String controlKey = stun
                    ? "message.myriad.sulan_drill.control.stun"
                    : "message.myriad.sulan_drill.control.root";
            p.sendSystemMessage(Component.translatable("message.myriad.sulan_drill.interrupt.warn",
                    Component.translatable(controlKey)));
            interruptParticles(s, p, stun);
        }
    }

    private static void interruptParticles(Session s, ServerPlayer p, boolean stun) {
        Entity entity = s.primaryDummy == null ? null : s.level.getEntity(s.primaryDummy);
        Vec3 at = entity != null ? entity.position().add(0, 1.0, 0) : p.position().add(0, 1.0, 0);
        s.level.sendParticles(p, stun ? ParticleTypes.END_ROD : ParticleTypes.CLOUD, false, false,
                at.x, at.y, at.z, 12, 0.35, 0.35, 0.35, 0.02);
    }

    private static void closeSession(Session s, boolean clearEyes) {
        if (s == null) return;
        boolean first = s.active;
        s.active = false;
        SESSIONS.remove(s.player.getUUID(), s);
        if (first) {
            if ("interrupt".equals(s.mode) && s.interruptApplied && s.player != null) {
                var data = PlayerDataProvider.get(s.player);
                if (data.getBuff("g1_stun") != 0) data.setBuff("g1_stun", 0);
                if (data.getBuff("g1_root") != 0) data.setBuff("g1_root", 0);
                if (s.player.connection != null) PlayerDataProvider.syncToClient(s.player);
            }
            discardDummies(s);
            discardArrows(s);
            restoreBlocks(s);
        }
        if (clearEyes) WindEyes.clear(s.player);
    }

    private static void discardDummies(Session s) {
        if (s.dummies.isEmpty()) return;
        for (UUID id : new ArrayList<>(s.dummies)) {
            Entity entity = s.level.getEntity(id);
            if (entity instanceof LivingEntity living && JiarenManager.ownedBy(s.player, living)) {
                JiarenManager.discardPracticeTarget(s.player, living);
            } else if (entity != null && !entity.isRemoved()) {
                entity.discard();
            }
        }
        s.dummies.clear();
    }

    private static void discardArrows(Session s) {
        if (s.arrows.isEmpty()) return;
        for (UUID id : new ArrayList<>(s.arrows)) {
            Entity entity = s.level.getEntity(id);
            if (entity != null && !entity.isRemoved()) entity.discard();
        }
        s.arrows.clear();
    }

    private static void restoreBlocks(Session s) {
        if (s.blocks.isEmpty()) return;
        for (Map.Entry<BlockPos, BlockState> entry : s.blocks.entrySet()) {
            s.level.setBlockAndUpdate(entry.getKey(), entry.getValue());
        }
        s.blocks.clear();
    }
}
