package com.myriad.game.combat;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisualLifetime;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.chixiao.MountainCleaveSkill;
import com.myriad.character.skills.chixiao.UnreturningLeapSkill;
import com.myriad.character.skills.chixiao.WarVfxGeometry;
import com.myriad.character.skills.hanze.AbsoluteZeroSkill;
import com.myriad.character.skills.hanze.FrostShatter;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.hanze.IceVfxGeometry;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.character.skills.lingyuan.HeavenSwordSkill;
import com.myriad.character.skills.lingyuan.SwordVfxGeometry;
import com.myriad.character.skills.qingluo.HerbVfxGeometry;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.character.skills.rivet.RivetVfx;
import com.myriad.character.skills.rivet.RivetWeaponMotion;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.client.firstperson.heavy.RivetHammerContact;
import com.myriad.client.firstperson.heavy.RivetHammerPrototype;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #310 Batch 2 Item 2:
 * 1) Real packet-order VFX cancellation & survival (Lingyuan same-tick cancel + fusion,
 *    Rivet periodic StationArmor/TacticalAnchor refresh during active basic swing,
 *    Hanze wall shatter keeping shield).
 * 2) Tick-by-tick server hitbox vs telegraph outline parity (Chixiao Q 6b/100deg sector,
 *    Hanze 4.5b base / 6.0b expanded / 4.5b retracted circle & bastion flanks, both normal and reduced motion,
 *    inside/outside boundary and wall-occlusion counterexamples).
 * 3) Three-view observer consistency (self, visible enemy, occluded observer behind wall):
 *    Chixiao blade inlay segments, R-A recast cue, private values & hidden-target anti-leak.
 */
public final class VfxLifecycleAndVisibilityChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINISH_TICK = 70;

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCd = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final Map<UUID, List<Packet<?>>> packets = new HashMap<>();
    private int arenaIndex;
    private boolean done;

    private VfxLifecycleAndVisibilityChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void run(GameTestHelper h) {
        verifyPlayback(h);
        verifyRenewals(h);
        new VfxLifecycleAndVisibilityChecks(h).start();
    }

    private static void verifyRenewals(GameTestHelper h) {
        var start = new Vec3(0, 65, 0);
        var end = start.add(0, 0, 1);
        int seal = AbilityVfxGeometry.SEAL;
        int life = AbilityVisualLifetime.SELECTION_LIFE;
        int signal = AbilityVisualLifetime.SELECTION;
        int period = AbilityVisualLifetime.SELECTION_PERIOD;
        for (int theme = 0; theme < 20; theme++) {
            for (int variant : new int[]{6, 7}) {
                // Repeated extractions and variable frame lengths must give the same
                // phase at a given instant. Gameplay determines whether a role emits it.
                for (int kind : new int[]{seal, AbilityVfxGeometry.CHARGE, AbilityVfxGeometry.PILLAR,
                        AbilityVfxGeometry.SHIELD, AbilityVfxGeometry.WALL, AbilityVfxGeometry.BEAM}) {
                    var packet = new AbilityVfxPayload(1, -1, theme, variant, kind,
                            start, end, 4, kind == seal ? 359 : 0, 80, 120, false);
                    for (float elapsed : new float[]{0, .18f, .82f, 1.4f, 4.96f, 5.02f, 33.5f, 79.9f}) {
                        int tick = (int) elapsed;
                        float age = AbilityVisualLifetime.visualAge(packet, 120+tick, elapsed-tick, 0);
                        h.assertTrue(age == elapsed && age == AbilityVisualLifetime.visualAge(
                                packet, 120+tick, elapsed-tick, 37), "Stable windup and field clock");
                    }
                    h.assertTrue(AbilityVisualLifetime.expired(packet, 200), "Original expiry");
                    for (boolean low : new boolean[]{false, true}) {
                        var mesh = AbilityVfxGeometry.build(packet, 5.25f, low);
                        h.assertTrue(mesh.equals(AbilityVfxGeometry.build(packet, 5.25f, low)),
                                "Repeated extraction must not advance geometry " + theme + "/" + variant + "/" + kind);
                    }
                }
                var range = new AbilityVfxPayload(1, 1, theme, variant, seal, start, end, 12, signal, life, 120, true);
                var area = new AbilityVfxPayload(1, -1, theme, variant, seal, start, end, 5, signal, life, 120, true);
                var cursor = new AbilityVfxPayload(1, -1, theme, variant, AbilityVfxGeometry.RETICLE,
                        start, end, 5, signal, life, 120, true);
                var invalid = new AbilityVfxPayload(1, -1, theme, variant, AbilityVfxGeometry.INVALID,
                        start, end, .5f, signal, life, 120+period, true);
                h.assertTrue(!AbilityVisualLifetime.replacesSelection(area, range)
                        && !AbilityVisualLifetime.replacesSelection(cursor, area)
                        && AbilityVisualLifetime.replacesSelection(invalid, area)
                        && !AbilityVisualLifetime.replacesSelection(cursor, invalid), "Separate targeting layers");
                h.assertTrue(!AbilityVisualLifetime.expired(area, 120+period+1)
                        && AbilityVisualLifetime.expired(area, 120+life), "Gap-free, bounded preview lease");
                h.assertTrue(!AbilityVfxGeometry.build(range, period+.25f, false).isEmpty(),
                        "Caster range survives a late renewal");
                if (theme == 6 || theme == 9) {
                    var next = new AbilityVfxPayload(1,-1,theme,variant,seal,start,end,5,signal,life,120+period,true);
                    for (boolean reduced : new boolean[]{true, false}) {
                        var previous = AbilityVfxGeometry.build(area, period+.25f, reduced);
                        h.assertTrue(!previous.isEmpty() && previous.equals(AbilityVfxGeometry.build(next, .25f, reduced)),
                                "Reissuing the same frost or chime preview must preserve shape, opacity and UV");
                    }
                }
            }
        }
        var rim = new AbilityVfxPayload(1,-1,9,6,seal,start,end,5,359,5,120,false);
        var renewed = new AbilityVfxPayload(1,-1,9,6,seal,start,end,5,359,5,123,false);
        var progress = new AbilityVfxPayload(1,-1,9,6,seal,start,end,2,359,4,123,false);
        h.assertTrue(AbilityVisualLifetime.sameWarningRim(renewed,rim)
                && !AbilityVisualLifetime.sameWarningRim(progress,rim), "Keep progress, replace duplicate perimeter");
    }

    private static void verifyPlayback(GameTestHelper h) {
        var start = new Vec3(0,65,0);
        for (int theme=0; theme<20; theme++) {
            for (int fps : new int[]{30,60,120}) {
                var packet = new AbilityVfxPayload(1,1,theme,3,AbilityVfxGeometry.SHIELD,
                        start,start.add(0,0,1),1,0,10,120,false);
                for (int frame=0; frame<fps/2; frame++) {
                    double elapsed = frame*20.0/fps;
                    float fraction = (float)(elapsed%1);
                    long tick = 120+(long)elapsed;
                    float age = AbilityVisualLifetime.visualAge(packet,tick,fraction,0);
                    h.assertTrue(Math.abs(age-elapsed)<.0001
                            && age==AbilityVisualLifetime.visualAge(packet,tick,fraction,7),
                            "Receipt order and render count must not advance a renewal");
                }
                h.assertTrue(AbilityVisualLifetime.expired(packet,130), "No lifetime extension");
                for (int kind : new int[]{AbilityVfxGeometry.ARC,
                        AbilityVfxGeometry.TRAIL, AbilityVfxGeometry.BURST}) {
                    var shot = new AbilityVfxPayload(1,-1,theme,2,kind,start,start.add(0,0,1),1,0,7,120,false);
                    for (int frame=0; frame<fps*7/20; frame++) {
                        double t = frame*20.0/fps;
                        var tick = (int)t;
                        float partial = (float)(t-tick);
                        float rendered = AbilityVisualLifetime.visualAge(shot,120+tick,partial,tick);
                        h.assertTrue(Math.abs(rendered-t)<.0001
                                        && rendered==AbilityVisualLifetime.visualAge(shot,120+tick,partial,tick),
                                "Fresh particles interpolate from interval zero and never advance per render");
                    }
                    h.assertTrue(AbilityVisualLifetime.expired(shot,127), "No extra tail tick");
                }
            }
        }
        var dart = new AbilityVfxPayload(1,-1,19,2,AbilityVfxGeometry.FLIGHT,
                start,start.add(0,0,.86),.12f,0,4,120,false);
        for (int receiptAge : new int[]{0,1,2}) {
            float sample = AbilityVisualLifetime.visualAge(dart,121,.62f,receiptAge);
            var pieces = AbilityVfxGeometry.build(dart,sample,false);
            boolean steel = pieces.stream().anyMatch(q -> q.material()==
                    com.myriad.character.ability.AbilityVfxMaterials.OPERA_STEEL);
            h.assertTrue(steel == (receiptAge<=1) && !pieces.isEmpty(),
                    "Dart body visible on admission, followed by only the silk wake");
        }
        var nextBeam = new AbilityVfxPayload(1,-1,9,3,AbilityVfxGeometry.BEAM,
                start,start.add(0,0,1),.09f,.125f,5,24550,false);
        h.assertTrue(AbilityVisualLifetime.visualAge(nextBeam,24549,.66f,1)<0
                        && AbilityVisualLifetime.visualAge(nextBeam,24550,.12f,2)==.12f,
                "Early renewal waits for its own tick without losing the first interpolation");
        // At the old modulo boundaries, two overlapping receipts must draw the same frame.
        for (int theme : new int[]{9,2,4}) {
            int boundary = theme==9 ? 120 : theme==2 ? 400 : 200;
            int kind = theme==9 ? AbilityVfxGeometry.SEAL : AbilityVfxGeometry.SHIELD;
            int variant = theme==9 ? 2 : 7;
            var first = new AbilityVfxPayload(1,1,theme,variant,kind,start,start.add(0,0,1),1,
                    theme==9 ? 28 : 0,10,boundary-2,false);
            var next = new AbilityVfxPayload(1,1,theme,variant,kind,start,start.add(0,0,1),1,
                    first.angle(),10,boundary,false);
            var a = AbilityVfxGeometry.build(first,2.5f,false);
            var b = AbilityVfxGeometry.build(next,.5f,false);
            h.assertTrue(!a.isEmpty() && a.size()==b.size(), "Same geometry at renewal "+theme);
            for (int i=0;i<a.size();i++) {
                var x=a.get(i);
                var y=b.get(i);
                h.assertTrue(x.material()==y.material() && x.startU()==y.startU() && x.startV()==y.startV(),
                        "Same texture phase at renewal "+theme);
            }
        }
    }

    /** Replay actual lifetime rules without loading client rendering classes on a server. */
    static final class ClientVfxReplay {
        record Active(AbilityVfxPayload payload, AbilityVisualLifetime.Generation generation) {}

        private final AbilityVisualLifetime instances = new AbilityVisualLifetime();
        private final List<Active> active = new ArrayList<>();

        void accept(AbilityVfxPayload p, long now) {
            if (!p.valid()) return;
            if (p.kind() == AbilityVfxGeometry.CANCEL) {
                instances.cancel(p, now);
                prune(now);
                return;
            }
            if (SwordVfxGeometry.retires(p)) {
                SwordVfxGeometry.mergeMarker(p, active, Active::payload, a -> {});
                return;
            }
            if (AbilityVisualLifetime.expired(p, now) || instances.finished(p, now)) return;
            if (SwordVfxGeometry.planted(p)) {
                var merged = SwordVfxGeometry.mergeMarker(p, active, Active::payload, a -> {});
                if (merged == null) return;
                p = merged;
            }
            if (WarVfxGeometry.indicator(p)) {
                final var incoming = p;
                if (active.stream().anyMatch(old -> WarVfxGeometry.sameIndicator(incoming, old.payload)
                        && old.payload.started() > incoming.started())) return;
                active.removeIf(old -> WarVfxGeometry.sameIndicator(incoming, old.payload));
                if (WarVfxGeometry.clearsIndicator(p)) return;
            }
            if (p.kind() == AbilityVfxGeometry.FLIGHT && p.instance() > 0) {
                final var incoming = p;
                active.removeIf(old -> old.payload.kind() == AbilityVfxGeometry.FLIGHT
                        && old.payload.owner() == incoming.owner()
                        && old.payload.theme() == incoming.theme()
                        && old.payload.variant() == incoming.variant()
                        && old.payload.instance() == incoming.instance());
            }
            if (HerbVfxGeometry.refreshed(p)) {
                final var incoming = p;
                if (active.stream().anyMatch(old -> HerbVfxGeometry.replaces(incoming, old.payload)
                        && old.payload.started() > incoming.started())) return;
                active.removeIf(old -> HerbVfxGeometry.replaces(incoming, old.payload));
            } else if (!p.personal() && p.anchor() >= 0 && p.kind() == AbilityVfxGeometry.SHIELD) {
                final var incoming = p;
                active.removeIf(old -> old.payload.owner() == incoming.owner()
                        && old.payload.anchor() == incoming.anchor()
                        && old.payload.variant() == incoming.variant()
                        && !HerbVfxGeometry.persistent(old.payload) && old.payload.kind() == AbilityVfxGeometry.SHIELD);
            }
            active.add(new Active(p, instances.begin(p)));
            prune(now);
        }

        void prune(long now) {
            instances.prune(now);
            active.removeIf(a -> !instances.alive(a.generation, a.payload, now));
        }

        List<AbilityVfxPayload> live(long now) {
            prune(now);
            return active.stream().map(Active::payload).toList();
        }
    }

    private static AbilityVfxPayload frame(int owner, int theme, int kind, int angle, int instance) {
        return new AbilityVfxPayload(owner, -1, theme, 7, kind, Vec3.ZERO, Vec3.ZERO, 1, angle, 12, 50, false, instance);
    }

    private void cancellationScope() {
        var replay = new ClientVfxReplay();
        var arc = frame(10, 1, AbilityVfxGeometry.ARC, 0, 0);
        replay.accept(arc, 50);
        replay.accept(frame(10, 1, AbilityVfxGeometry.CANCEL, 1, 0), 50);
        h.assertTrue(replay.live(50).isEmpty(), "Old arc must retire immediately");
        replay.accept(arc, 50);
        replay.accept(frame(20, 0, AbilityVfxGeometry.CANCEL, 0, 0), 50);
        h.assertTrue(replay.live(61).equals(List.of(arc)) && replay.live(62).isEmpty(), "Owner 20 cannot retire owner 10");
        var other = frame(3, 0, AbilityVfxGeometry.ARC, 0, 0);
        replay.accept(other, 50);
        replay.accept(frame(2, 16, AbilityVfxGeometry.CANCEL, 1, 0), 50);
        h.assertTrue(replay.live(50).equals(List.of(other)), "Distinct owners and themes cannot alias");
        replay.instances.clear();
        h.assertTrue(replay.live(50).isEmpty(), "World reset invalidates all generations");
        var first = frame(10, 1, AbilityVfxGeometry.FLIGHT, 0, 3);
        var second = frame(10, 1, AbilityVfxGeometry.FLIGHT, 0, 4);
        replay.accept(first, 50);
        replay.accept(second, 50);
        replay.accept(frame(10, 1, AbilityVfxGeometry.CANCEL, 2, 3), 51);
        replay.accept(first, 52);
        h.assertTrue(replay.live(52).equals(List.of(second)), "Late instance cannot replace a live sibling");
    }

    private void start() {
        cancellationScope();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);

        try {
            // --- Arena 0: Lingyuan same-tick cancelSkill + 3-sword fusion flight packet order ---
            Vec3 o0 = arena();
            ServerPlayer lyCaster = hero(o0, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer lyObserver = hero(o0.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
            learn(lyCaster, "lingyuan", 7);

            // --- Arena 1: Rivet StationArmor + TacticalAnchor periodic refresh while basic swing active ---
            Vec3 o1 = arena();
            ServerPlayer rivet = hero(o1, "rivet", Faction.GUARDIAN, true);
            learn(rivet, "rivet", 0, 3);
            // Solid wall at z=+3 so TacticalAnchor can attach to its -Z face cleanly.
            BlockPos wall1 = BlockPos.containing(o1.add(0, 0, 3));
            for (int x = -1; x <= 1; x++) {
                for (int y = 0; y <= 2; y++) {
                    setBlock(wall1.offset(x, y, 0), Blocks.STONE.defaultBlockState());
                }
            }

            // --- Arena 2: Hanze W wall shatter preserves W shield (and instance-cancel keeps shield alive) ---
            Vec3 o2 = arena();
            ServerPlayer hzWall = hero(o2, "hanze", Faction.GUARDIAN, true);
            ServerPlayer hzWallObs = hero(o2.add(3, 0, 2), "shuo", Faction.DESTRUCTION, true);
            learn(hzWall, "hanze", 2, 3);

            // --- Arena 3: Chixiao Q 6b/100deg sector tick-by-tick warning vs hitbox (normal & reduced, in/out/occluded) ---
            Vec3 o3 = arena();
            ServerPlayer cxQ = hero(o3, "chixiao", Faction.GUARDIAN, true);
            ServerPlayer cxQObs = hero(o3.add(3, 0, -1), "shuo", Faction.GUARDIAN, true);
            learn(cxQ, "chixiao", 2);
            ServerPlayer cxInFront = hero(o3.add(0, 0, 5.6), "shuo", Faction.DESTRUCTION, true);
            // 44 deg off +Z at radius 5.4: inside 50 deg half-angle and 6.0 reach.
            double a44 = Math.toRadians(44);
            ServerPlayer cxInAngle = hero(o3.add(Math.sin(a44) * 5.4, 0, Math.cos(a44) * 5.4), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer cxOutDist = hero(o3.add(0, 0, 6.6), "shuo", Faction.DESTRUCTION, true);
            double a60 = Math.toRadians(60);
            ServerPlayer cxOutAngle = hero(o3.add(Math.sin(a60) * 4.0, 0, Math.cos(a60) * 4.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer cxOccluded = hero(o3.add(-2.0, 0, 3.2), "shuo", Faction.DESTRUCTION, true);
            for (int y = 0; y <= 2; y++) {
                setBlock(BlockPos.containing(o3.add(-1.0, y, 1.6)), Blocks.STONE.defaultBlockState());
                setBlock(BlockPos.containing(o3.add(-1.0, y, 2.2)), Blocks.STONE.defaultBlockState());
            }

            // --- Arena 4: Hanze E-A 4.5b base (in/out/occluded) + 6.0b expansion + 4.5b retraction ---
            Vec3 o4Base = arena();
            ServerPlayer hzBase = hero(o4Base, "hanze", Faction.GUARDIAN, true);
            ServerPlayer hzBaseObs = hero(o4Base.add(4, 0, 0), "shuo", Faction.GUARDIAN, true);
            learn(hzBase, "hanze", 4);
            // Center at z=+6: inside 4.2b -> z=10.2, outside 5.2b -> z=11.2, occluded behind wall at x=-3.0, z=6.0.
            ServerPlayer hzBaseIn = hero(o4Base.add(0, 0, 10.2), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer hzBaseOut = hero(o4Base.add(0, 0, 11.2), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer hzBaseOccluded = hero(o4Base.add(-3.0, 0, 6.0), "shuo", Faction.DESTRUCTION, true);
            for (int z = -1; z <= 1; z++) {
                for (int y = 0; y <= 2; y++) {
                    setBlock(BlockPos.containing(o4Base.add(-1.5, y, 3.0 + z)), Blocks.STONE.defaultBlockState());
                }
            }

            Vec3 o4Exp = arena();
            ServerPlayer hzExp = hero(o4Exp, "hanze", Faction.GUARDIAN, true);
            learn(hzExp, "hanze", 3, 4);
            ServerPlayer hzExpIn = hero(o4Exp.add(0, 0, 11.4), "shuo", Faction.DESTRUCTION, true);   // 5.4b from z=6
            ServerPlayer hzExpOut = hero(o4Exp.add(0, 0, 12.6), "shuo", Faction.DESTRUCTION, true);  // 6.6b from z=6

            Vec3 o4Ret = arena();
            ServerPlayer hzRet = hero(o4Ret, "hanze", Faction.GUARDIAN, true);
            learn(hzRet, "hanze", 3, 4);
            ServerPlayer hzRetIn = hero(o4Ret.add(0, 0, 10.2), "shuo", Faction.DESTRUCTION, true);   // 4.2b from z=6
            ServerPlayer hzRetOut = hero(o4Ret.add(0, 0, 11.4), "shuo", Faction.DESTRUCTION, true);  // 5.4b from z=6 (misses after retract)

            // --- Arena 5: Hanze U-B Bastion flanks (inside flank, outside flank, wall-occluded counterexample) ---
            Vec3 o5 = arena();
            ServerPlayer hzBas = hero(o5, "hanze", Faction.GUARDIAN, true);
            ServerPlayer hzBasObs = hero(o5.add(5, 0, 0), "shuo", Faction.GUARDIAN, true);
            learn(hzBas, "hanze", 7);
            // Bastion centers at z=+4.5, width=8 (x in [-4,+4]), depth forward up to z=11.0.
            ServerPlayer hzBasFlankIn = hero(o5.add(3.5, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer hzBasFlankOut = hero(o5.add(9.2, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer hzBasOccluded = hero(o5.add(-2.5, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            for (int x = -4; x <= -1; x++) {
                for (int y = 0; y <= 2; y++) {
                    setBlock(BlockPos.containing(o5.add(x, y, 6.2)), Blocks.STONE.defaultBlockState());
                }
            }

            // --- Arena 6: Three-view observer consistency (self, visible enemy, occluded observer behind wall) ---
            Vec3 o6 = arena();
            ServerPlayer v6Self = hero(o6, "chixiao", Faction.GUARDIAN, true);
            ServerPlayer v6Visible = hero(o6.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer v6Occluded = hero(o6.add(0, 0, -5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer v6Victim = hero(o6.add(2, 0, 3), "shuo", Faction.DESTRUCTION, true);
            learn(v6Self, "chixiao", 2, 6);
            // Solid 5x4 stone wall between v6Self (z=0) and v6Occluded (z=-5) at z=-2.
            for (int x = -3; x <= 3; x++) {
                for (int y = 0; y <= 3; y++) {
                    setBlock(BlockPos.containing(o6.add(x, y, -2)), Blocks.STONE.defaultBlockState());
                }
            }

            boolean[] wallShattered = {false};
            int[] chixiaoWarningTicks = {0};
            int[] hanzeWarningTicks = {0};

            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                final int t = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer actor : actors) {
                            PlayerDataProvider.get(actor).tickBuffs();
                            AbilityRuntime.tick(actor);
                            actor.damageCooldownTime = 0;
                        }

                        // === Tick 1 setups ===
                        if (t == 1) {
                            clearPackets();

                            // Arena 0: Lingyuan plants 3 swords and starts R-B (24t gather + 6t chop)
                            for (int x = -1; x <= 1; x++) {
                                EmbeddedSwords.embedAt(lyCaster, o0.add(x, 0, 7));
                            }
                            BehaviorAssertions.castAndConfirm(h, lyCaster, CharacterType.SLOT_R, "lingyuan", false, "A0 LY R-B");

                            // Arena 1: Rivet looks at stone wall at +Z and deploys TacticalAnchor
                            rivet.setYRot(0);
                            rivet.setXRot(0);
                            BehaviorAssertions.castAndConfirm(h, rivet, CharacterType.SLOT_W, "rivet", false, "A1 Rivet W anchor");
                            h.assertTrue(TacticalAnchor.anchor(rivet) != null, "A1: Rivet TacticalAnchor deployed on wall");

                            // Arena 2: Hanze casts W Frost Wall at z=5
                            aimGround(hzWall, 5.0);
                            BehaviorAssertions.castAndConfirm(h, hzWall, CharacterType.SLOT_W, "hanze", true, "A2 Hanze W wall");
                            h.assertTrue(IceBarriers.hasWall(hzWall) && ModShieldSystem.value(hzWall) > 90f,
                                    "A2: Hanze W spawns Frost Wall and grants shield: shield=" + ModShieldSystem.value(hzWall));

                            // Arena 3: Chixiao casts Q (4t windup)
                            cxQ.setYRot(0);
                            cxQ.setXRot(0);
                            BehaviorAssertions.castAndConfirm(h, cxQ, CharacterType.SLOT_Q, "chixiao", false, "A3 Chixiao Q");

                            // Arena 4: Hanze E-A base (no wall), expanded (with wall), retracted (wall removed mid-windup)
                            aimGround(hzBase, 6.0);
                            BehaviorAssertions.castAndConfirm(h, hzBase, CharacterType.SLOT_E, "hanze", true, "A4 Hanze E-A base");

                            aimGround(hzExp, 4.5);
                            BehaviorAssertions.castAndConfirm(h, hzExp, CharacterType.SLOT_W, "hanze", true, "A4 Hanze E-A exp wall");
                            aimGround(hzRet, 4.5);
                            BehaviorAssertions.castAndConfirm(h, hzRet, CharacterType.SLOT_W, "hanze", true, "A4 Hanze E-A ret wall");

                            // Arena 5: Hanze U-B Bastion
                            hzBas.setYRot(0);
                            hzBas.setXRot(0);
                            BehaviorAssertions.castAndConfirm(h, hzBas, CharacterType.SLOT_R, "hanze", false, "A5 Hanze U-B bastion");
                            h.assertTrue(IceBarriers.hasBastion(hzBas), "A5: Hanze U-B spawned Winter Bastion");
                        }

                        // Tick-by-tick Chixiao Q warning parity during windup (t=1..4)
                        if (t >= 1 && t <= MountainCleaveSkill.WINDUP_TICKS) {
                            var warnings = vfxOf(cxQObs).stream()
                                    .filter(v -> v.owner() == cxQ.getId() && v.theme() == 8 && v.variant() == 2
                                            && v.kind() == AbilityVfxGeometry.CHARGE)
                                    .toList();
                            if (!warnings.isEmpty()) {
                                chixiaoWarningTicks[0]++;
                                AbilityVfxPayload w = warnings.getLast();
                                h.assertTrue(Math.abs(w.radius() - MountainCleaveSkill.RANGE) < 0.05
                                                && Math.abs(w.angle() - MountainCleaveSkill.DEGREES) < 0.05,
                                        "A3: Q warning matches 6.0b / 100deg at tick " + t);
                                for (boolean reduced : new boolean[]{false, true}) {
                                    var quads = WarVfxGeometry.build(w, 0.5f, reduced);
                                    h.assertTrue(!quads.isEmpty(), "A3: Q warning geometry non-empty reduced=" + reduced);
                                    double maxR = maxHorizontalRadius(quads, w.from());
                                    h.assertTrue(Math.abs(maxR - MountainCleaveSkill.RANGE) < 0.25,
                                            "A3: Q warning outer radius matches hitbox reduced=" + reduced + " maxR=" + maxR);
                                }
                            }
                        }

                        // Tick-by-tick Hanze 4.5b base warning parity during windup (t=1..17)
                        if (t >= 1 && t <= AbsoluteZeroSkill.WINDUP_TICKS) {
                            var warnings = vfxOf(hzBaseObs).stream()
                                    .filter(v -> v.owner() == hzBase.getId() && v.theme() == 6 && v.variant() == 4
                                            && v.kind() == AbilityVfxGeometry.SEAL && (int) v.angle() == 359
                                            && Math.abs(v.radius() - AbsoluteZeroSkill.RADIUS) < 0.05)
                                    .toList();
                            if (!warnings.isEmpty()) {
                                hanzeWarningTicks[0]++;
                                AbilityVfxPayload w = warnings.getLast();
                                for (boolean reduced : new boolean[]{false, true}) {
                                    var quads = IceVfxGeometry.build(w, w.life() - 0.1f, reduced);
                                    h.assertTrue(!quads.isEmpty(), "A4: E-A 4.5b warning non-empty reduced=" + reduced);
                                    double rimR = maxAxisExtent(quads, w.from());
                                    h.assertTrue(Math.abs(rimR - AbsoluteZeroSkill.RADIUS) < 0.15,
                                            "A4: E-A warning rim tracks 4.5b reduced=" + reduced + " rimR=" + rimR);
                                }
                            }
                        }

                        // Arena 2: Tick 5 (after W GCD) Hanze fires Q directly at W Frost Wall to shatter it while keeping W shield
                        if (t == 5) {
                            hzWall.setXRot(0);
                            hzWall.setYRot(0);
                            BehaviorAssertions.castAndConfirm(h, hzWall, CharacterType.SLOT_Q, "hanze", false, "A2 Hanze Q shatter wall");
                        }

                        // Arena 4: Tick 4 start E-A on expanded & retracted lanes (both currently overlap their W wall)
                        if (t == 4) {
                            aimGround(hzExp, 6.0);
                            BehaviorAssertions.castAndConfirm(h, hzExp, CharacterType.SLOT_E, "hanze", true, "A4 Hanze E-A expanded");
                            aimGround(hzRet, 6.0);
                            BehaviorAssertions.castAndConfirm(h, hzRet, CharacterType.SLOT_E, "hanze", true, "A4 Hanze E-A retracted");
                        }

                        // Arena 4 retracted lane: remove W wall mid-windup at tick 10 so settlement retracts back to 4.5b!
                        if (t == 10) {
                            h.assertTrue(IceBarriers.hasWall(hzRet), "A4-ret: wall exists mid-windup before retraction");
                            IceBarriers.clear(hzRet);
                            h.assertTrue(!IceBarriers.hasWall(hzRet), "A4-ret: wall removed mid-windup");
                        }

                        // Arena 3: Chixiao Q strike verification at tick 1 + WINDUP_TICKS (t=5)
                        if (t == 1 + MountainCleaveSkill.WINDUP_TICKS) {
                            h.assertTrue(chixiaoWarningTicks[0] >= MountainCleaveSkill.WINDUP_TICKS,
                                    "A3: Q warning observed across every windup tick: " + chixiaoWarningTicks[0]);
                            BehaviorAssertions.assertHealthLoss(h, cxInFront, BASE_HP, 88.0, 0.2, "A3: Q hits inside front (5.6b)");
                            BehaviorAssertions.assertHealthLoss(h, cxInAngle, BASE_HP, 88.0, 0.2, "A3: Q hits inside angle (44deg, 5.4b)");
                            BehaviorAssertions.assertNoDamage(h, cxOutDist, BASE_HP, 0f, "A3: Q misses outside reach (6.6b)");
                            BehaviorAssertions.assertNoDamage(h, cxOutAngle, BASE_HP, 0f, "A3: Q misses outside sector angle (60deg)");
                            BehaviorAssertions.assertNoDamage(h, cxOccluded, BASE_HP, 0f, "A3: Q misses occluded enemy behind pillar");
                        }

                        // Arena 5: Shatter Hanze Winter Bastion via normal barrier shatter (flank + occlusion check)
                        if (t == 6) {
                            clearPackets(hzBasObs);
                            var barriers = IceBarriers.overlapping(hzBas, o5.add(0, 0, 4.5), 2.0);
                            h.assertTrue(barriers.size() == 1 && barriers.getFirst().kind == IceBarriers.KindType.BASTION,
                                    "A5: Found active Winter Bastion to shatter");
                            var cast = AbilityRuntime.context(hzBas, FirstGroupSkills.node("hanze", 7));
                            IceBarriers.shatter(cast, barriers.getFirst(), new Vec3(0, 0, 1), false, 0f, null);
                            h.assertTrue(!IceBarriers.hasBastion(hzBas), "A5: Bastion shattered cleanly");
                            BehaviorAssertions.assertDamaged(h, hzBasFlankIn, BASE_HP, 25.0,
                                    "A5: Bastion collapse hits inside flank (x=+3.5, z=+8.0)");
                            h.assertTrue(FrostShatter.stacks(hzBas, hzBasFlankIn) == 2,
                                    "A5: Bastion collapse applies +2 Frost on flank target");
                            BehaviorAssertions.assertNoDamage(h, hzBasFlankOut, BASE_HP, 0f,
                                    "A5: Bastion collapse misses outside flank (x=+9.2)");
                            BehaviorAssertions.assertNoDamage(h, hzBasOccluded, BASE_HP, 0f,
                                    "A5: Bastion collapse blocked by solid stone wall");
                            var bursts = vfxOf(hzBasObs).stream()
                                    .filter(v -> v.owner() == hzBas.getId() && v.theme() == 6 && v.kind() == AbilityVfxGeometry.BURST)
                                    .toList();
                            h.assertTrue(!bursts.isEmpty(), "A5: Bastion shatter emits public burst VFX");
                            for (boolean reduced : new boolean[]{false, true}) {
                                h.assertTrue(!IceVfxGeometry.build(bursts.getLast(), 1.0f, reduced).isEmpty(),
                                        "A5: Bastion shatter geometry non-empty reduced=" + reduced);
                            }
                        }

                        // Arena 2: Verify Hanze W wall shattered by Q3 while W shield survived & no skill-wide cancel killed it
                        if (t == 18 && !wallShattered[0]) {
                            wallShattered[0] = true;
                            h.assertTrue(!IceBarriers.hasWall(hzWall), "A2: Q 3rd shard shattered Hanze Frost Wall");
                            h.assertTrue(ModShieldSystem.value(hzWall) > 90f,
                                    "A2: Shattering Frost Wall preserves active W shield: " + ModShieldSystem.value(hzWall));
                            List<AbilityVfxPayload> stream = vfxOf(hzWallObs).stream()
                                    .filter(v -> v.owner() == hzWall.getId() && v.theme() == 6)
                                    .toList();
                            h.assertTrue(stream.stream().noneMatch(v -> v.kind() == AbilityVfxGeometry.CANCEL
                                            && (v.angle() == 0 || (v.angle() == 1 && v.variant() == 3))),
                                    "A2: Shattering wall must not broadcast owner/W-skill CANCEL that wipes shield");
                            // Verify instance-scoped wall cancellation preserves concurrent shield on same owner/variant.
                            long now = h.getLevel().getGameTime();
                            ClientVfxReplay replay = new ClientVfxReplay();
                            var wallInst = new AbilityVfxPayload(hzWall.getId(), -1, 6, 3, AbilityVfxGeometry.FLIGHT,
                                    o2.add(0, 0, 5), o2.add(0, 0, 6), 2.5f, 0, 90, now, false, 77);
                            var shieldInst = new AbilityVfxPayload(hzWall.getId(), hzWall.getId(), 6, 3, AbilityVfxGeometry.SHIELD,
                                    o2, o2.add(0, 1.7, 0), 0.65f, 360, 80, now, false, 0);
                            var cancelWallOnly = new AbilityVfxPayload(hzWall.getId(), -1, 6, 3, AbilityVfxGeometry.CANCEL,
                                    Vec3.ZERO, Vec3.ZERO, 0, 2, 1, now, false, 77);
                            replay.accept(wallInst, now);
                            replay.accept(shieldInst, now);
                            replay.accept(cancelWallOnly, now);
                            var alive = replay.live(now);
                            h.assertTrue(alive.stream().noneMatch(v -> v.instance() == 77)
                                            && alive.stream().anyMatch(v -> v.kind() == AbilityVfxGeometry.SHIELD && v.variant() == 3),
                                    "A2: Instance cancel removes wall (id=77) while keeping concurrent W shield alive");
                        }

                        // Arena 4: Base E-A settles at tick 1 + 20 = 21
                        if (t == 22) {
                            h.assertTrue(hanzeWarningTicks[0] >= 12,
                                    "A4: E-A 4.5b base warning persisted through windup ticks: " + hanzeWarningTicks[0]);
                            BehaviorAssertions.assertDamaged(h, hzBaseIn, BASE_HP, 60.0, "A4-base: 4.2b inside 4.5b hits");
                            h.assertTrue(FrostShatter.isBrittle(hzBase, hzBaseIn), "A4-base: inside target frozen Brittle");
                            BehaviorAssertions.assertNoDamage(h, hzBaseOut, BASE_HP, 0f, "A4-base: 5.2b outside 4.5b misses");
                            BehaviorAssertions.assertNoDamage(h, hzBaseOccluded, BASE_HP, 0f,
                                    "A4-base: wall-occluded target at 3.0b takes zero damage");
                        }

                        // Arena 4: Expanded (6.0b) & Retracted (4.5b) settle at tick 4 + 20 = 24
                        if (t == 25) {
                            h.assertTrue(!IceBarriers.hasWall(hzExp), "A4-exp: E-A shattered overlapping wall to expand");
                            BehaviorAssertions.assertDamaged(h, hzExpIn, BASE_HP, 60.0,
                                    "A4-exp: 5.4b target inside 6.0b expanded radius hits");
                            BehaviorAssertions.assertNoDamage(h, hzExpOut, BASE_HP, 0f,
                                    "A4-exp: 6.6b target outside 6.0b expanded radius misses");
                            // Verify 6.0b expanded warning outline geometry under normal & reduced motion.
                            AbilityVfxPayload expandedWarn = new AbilityVfxPayload(hzExp.getId(), -1, 6, 4,
                                    AbilityVfxGeometry.SEAL, o4Exp.add(0, 0.06, 6), o4Exp.add(0, 0.06, 7),
                                    (float) AbsoluteZeroSkill.EXPANDED_RADIUS, 359, 6, h.getLevel().getGameTime(), false);
                            for (boolean reduced : new boolean[]{false, true}) {
                                double r = maxAxisExtent(IceVfxGeometry.build(expandedWarn, expandedWarn.life() - 0.1f, reduced), expandedWarn.from());
                                h.assertTrue(Math.abs(r - AbsoluteZeroSkill.EXPANDED_RADIUS) < 0.15,
                                        "A4-exp: 6.0b warning geometry matches expanded radius reduced=" + reduced + " r=" + r);
                            }

                            // Retracted lane: wall removed mid-windup -> 4.2b hits, 5.4b misses!
                            BehaviorAssertions.assertDamaged(h, hzRetIn, BASE_HP, 60.0,
                                    "A4-ret: 4.2b target still hits after retracting to 4.5b");
                            BehaviorAssertions.assertNoDamage(h, hzRetOut, BASE_HP, 0f,
                                    "A4-ret: 5.4b target misses after wall removal retracts radius from 6.0b to 4.5b");
                        }

                        // Arena 0: Lingyuan R-B same-tick cancelSkill + 3 fusion flights packet-order verification (t=27)
                        if (t == 27) {
                            List<AbilityVfxPayload> lyStream = vfxOf(lyObserver).stream()
                                    .filter(v -> v.owner() == lyCaster.getId() && v.theme() == 5 && v.variant() == 7)
                                    .toList();
                            int cancelIdx = -1;
                            List<Integer> flightIndices = new ArrayList<>();
                            for (int i = 0; i < lyStream.size(); i++) {
                                AbilityVfxPayload p = lyStream.get(i);
                                if (p.kind() == AbilityVfxGeometry.CANCEL && (int) p.angle() == 1) cancelIdx = i;
                                if (p.kind() == AbilityVfxGeometry.FLIGHT && (int) p.angle() == 180) flightIndices.add(i);
                            }
                            h.assertTrue(cancelIdx >= 0 && flightIndices.size() == 3,
                                    "A0: Expected cancelSkill and 3 fusion flights, cancelIdx=" + cancelIdx + " flights=" + flightIndices.size());
                            final int cIdx = cancelIdx;
                            h.assertTrue(flightIndices.stream().allMatch(idx -> idx > cIdx),
                                    "A0: Real packet order must emit cancelSkill before all 3 fusion flights");
                            long chopTick = lyStream.get(cancelIdx).started();
                            h.assertTrue(flightIndices.stream().allMatch(idx -> lyStream.get(idx).started() == chopTick),
                                    "A0: Fusion flights share exact same tick as cancelSkill");

                            // Replay in real arrival order: gather cues cleared, all 3 fusion flights survive.
                            ClientVfxReplay replayOk = new ClientVfxReplay();
                            for (AbilityVfxPayload p : lyStream) {
                                replayOk.accept(p, chopTick);
                            }
                            long survivingFlights = replayOk.live(chopTick).stream()
                                    .filter(v -> v.kind() == AbilityVfxGeometry.FLIGHT && (int) v.angle() == 180)
                                    .count();
                            long survivingGather = replayOk.live(chopTick).stream()
                                    .filter(v -> v.started() < chopTick)
                                    .count();
                            h.assertTrue(survivingFlights == 3 && survivingGather == 0,
                                    "A0: Real packet order clears gather preview and keeps all 3 fusion flights alive: flights="
                                            + survivingFlights + " gather=" + survivingGather);

                            // Sensitivity negative: move same-tick CANCEL after fusion flights -> flights are wiped!
                            List<AbilityVfxPayload> wrongOrder = new ArrayList<>(lyStream);
                            AbilityVfxPayload movedCancel = wrongOrder.remove(cancelIdx);
                            wrongOrder.add(movedCancel);
                            ClientVfxReplay replayBad = new ClientVfxReplay();
                            for (AbilityVfxPayload p : wrongOrder) {
                                replayBad.accept(p, chopTick);
                            }
                            long badFlights = replayBad.live(chopTick).stream()
                                    .filter(v -> v.kind() == AbilityVfxGeometry.FLIGHT && (int) v.angle() == 180)
                                    .count();
                            h.assertTrue(badFlights == 0,
                                    "A0: Reordered same-tick CANCEL after flights must wipe fusion flights (sensitivity check): " + badFlights);
                        }

                        // Arena 1: Rivet StationArmor + TacticalAnchor periodic refresh while basic swing active (t=50)
                        if (t == 50) {
                            List<AbilityVfxPayload> rivetSelf = vfxOf(rivet).stream()
                                    .filter(v -> v.owner() == rivet.getId() && v.theme() == RivetVfx.THEME)
                                    .toList();
                            List<AbilityVfxPayload> stationRefreshes = rivetSelf.stream()
                                    .filter(v -> v.variant() == 0 && v.kind() == AbilityVfxGeometry.SHIELD)
                                    .toList();
                            List<AbilityVfxPayload> anchorRefreshes = rivetSelf.stream()
                                    .filter(v -> v.variant() == 3 && v.kind() != AbilityVfxGeometry.BURST)
                                    .toList();
                            h.assertTrue(stationRefreshes.size() >= 2 && anchorRefreshes.size() >= 2,
                                    "A1: Expected real periodic StationArmor & TacticalAnchor VFX refreshes: station="
                                            + stationRefreshes.size() + " anchor=" + anchorRefreshes.size());

                            RivetWeaponMotion motion = new RivetWeaponMotion();
                            RivetHammerPrototype hammer = new RivetHammerPrototype();
                            RivetHammerContact contact = new RivetHammerContact();
                            long startTick = stationRefreshes.getFirst().started();
                            hammer.attack(startTick, 20.0);
                            contact.start(startTick, hammer.contactOpen(), hammer.contactClose());
                            contact.receive(startTick, startTick + 0.1, 0);

                            // Feed every periodic StationArmor & TacticalAnchor refresh in real order during active basic swing.
                            for (AbilityVfxPayload p : rivetSelf) {
                                boolean isPeriodic = (p.variant() == 0 && p.kind() == AbilityVfxGeometry.SHIELD)
                                        || (p.variant() == 3 && p.kind() != AbilityVfxGeometry.BURST);
                                if (!isPeriodic) continue;
                                boolean tookGrip = motion.accept(p, p.started() + 0.1);
                                h.assertTrue(!tookGrip,
                                        "A1: Periodic Rivet refresh must NOT hijack active basic swing: variant="
                                                + p.variant() + " kind=" + p.kind());
                            }
                            h.assertTrue(hammer.active(contact.animationTime(startTick + 2.0)),
                                    "A1: Basic hammer stroke remains active across periodic station & anchor refreshes");
                            h.assertTrue(contact.impactAge(hammer.contactOpen() + 0.2) >= 0,
                                    "A1: Confirmed basic contact reaches its impact window uninterrupted");

                            // Positive control: active Q charge MUST still take grip cleanly.
                            long activeTick = h.getLevel().getGameTime();
                            AbilityVfxPayload activeQ = new AbilityVfxPayload(rivet.getId(), -1, RivetVfx.THEME, 2,
                                    AbilityVfxGeometry.CHARGE, o1, o1.add(0, 0, 3), 3f, 0.8f, 3, activeTick, false);
                            h.assertTrue(motion.accept(activeQ, activeTick + 0.1),
                                    "A1: Active skill windup (Q) still takes weapon grip");
                        }

                        if (t == 58) checkQingluoViews();
                        // Arena 6: Three-view observer consistency (self, visible enemy, occluded observer behind wall)
                        if (t == 55) {
                            clearPackets();
                            // 1) Chixiao blade inlay tiers (0, 49, 50, 74, 75, 99, 100) + private valor isolation
                            int[] valorLevels = {0, 49, 50, 74, 75, 99, 100};
                            int[] expectedInlays = {0, 1, 2, 2, 3, 3, 4};
                            for (int i = 0; i < valorLevels.length; i++) {
                                ChixiaoValor.setValor(v6Self, valorLevels[i]);
                                var selfBars = VisionSystem.healthSnapshot(v6Self).entries();
                                var visBars = VisionSystem.healthSnapshot(v6Visible).entries();
                                var occBars = VisionSystem.healthSnapshot(v6Occluded).entries();

                                var selfEntry = selfBars.stream().filter(e -> e.entityId() == v6Self.getId()).findFirst().orElseThrow();
                                var visEntry = visBars.stream().filter(e -> e.entityId() == v6Self.getId()).findFirst().orElseThrow();
                                h.assertTrue(selfEntry.inlays() == expectedInlays[i] && visEntry.inlays() == expectedInlays[i]
                                                && visEntry.resource() == EnemyHealthPayload.Resource.MANA,
                                        "A6: Self and visible enemy see exact public blade tier " + expectedInlays[i]
                                                + " at valor=" + valorLevels[i]);
                                h.assertTrue(occBars.stream().noneMatch(e -> e.entityId() == v6Self.getId()),
                                        "A6: Occluded observer behind stone wall must NOT see Chixiao health/blade entry");
                                h.assertTrue(occBars.stream().noneMatch(e -> e.entityId() == v6Victim.getId()),
                                        "A6: Occluded observer behind stone wall must NOT see hidden target entry");
                            }
                            // Private PlayerDataPayload (carrying exact valor/cooldowns) only ever goes to self!
                            h.assertTrue(countPayload(v6Self, PlayerDataPayload.class) > 0,
                                    "A6: Self receives private PlayerDataPayload");
                            h.assertTrue(countPayload(v6Visible, PlayerDataPayload.class) == 0
                                            && countPayload(v6Occluded, PlayerDataPayload.class) == 0,
                                    "A6: Neither visible enemy nor occluded observer receives Chixiao private PlayerDataPayload");

                            // 2) Chixiao R-A recast cue (RECAST_READY_ANGLE): self & visible enemy receive it; occluded does NOT
                            clearPackets();
                            ChixiaoValor.markUaTarget(v6Self, v6Victim);
                            ChixiaoValor.onHeroKilled(v6Self, v6Victim);
                            h.assertTrue(PlayerDataProvider.get(v6Self).getBuff(ChixiaoValor.BUFF_UA_RECAST) > 0,
                                    "A6: Self owns private U-A recast countdown buff");
                            h.assertTrue(hasVfx(v6Self, v6Self.getId(), 8, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE),
                                    "A6: Self receives R-A recast ready cue");
                            h.assertTrue(hasVfx(v6Visible, v6Self.getId(), 8, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE),
                                    "A6: Visible opponent receives public R-A recast ready cue");
                            h.assertTrue(!hasVfx(v6Occluded, v6Self.getId(), 8, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE),
                                    "A6: Wall-occluded observer must NOT receive R-A recast cue");
                            h.assertTrue(countPayload(v6Visible, PlayerDataPayload.class) == 0
                                            && countPayload(v6Occluded, PlayerDataPayload.class) == 0,
                                    "A6: R-A recast private countdown never leaks via PlayerDataPayload");

                            // 3) Personal reticle stays strictly self-only
                            clearPackets();
                            var qCast = AbilityRuntime.context(v6Self, FirstGroupSkills.node("chixiao", 2));
                            AbilityVisuals.reticle(qCast, o6.add(0, 0, 3), 2.5);
                            h.assertTrue(hasVfxKind(v6Self, v6Self.getId(), AbilityVfxGeometry.RETICLE)
                                            && !hasVfxKind(v6Visible, v6Self.getId(), AbilityVfxGeometry.RETICLE)
                                            && !hasVfxKind(v6Occluded, v6Self.getId(), AbilityVfxGeometry.RETICLE),
                                    "A6: Personal reticle only reaches self, never visible or occluded observers");
                        }

                        if (t == FINISH_TICK) {
                            cleanup();
                            System.out.println("[MYRIAD-VFX-LIFECYCLE-VISIBILITY] PASS: packet-order cancel/survival, "
                                    + "tick-by-tick hitbox/telegraph parity (normal+reduced), and 3-view observer anti-leak verified");
                            h.succeed();
                        }
                    } catch (Throwable failure) {
                        cleanup();
                        throw failure;
                    }
                });
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private void checkQingluoViews() {
        Vec3 base = arena();
        var caster = hero(base, "qingluo", Faction.GUARDIAN, true);
        var ally = hero(base.add(0, 0, 6), "shuo", Faction.GUARDIAN, true);
        var visible = hero(base.add(-5, 0, 2), "shuo", Faction.DESTRUCTION, true);
        var hidden = hero(base.add(5, 0, 2), "shuo", Faction.DESTRUCTION, true);
        for (int y = 0; y < 4; y++) for (int z = 3; z <= 6; z++) {
            setBlock(BlockPos.containing(base.add(2, y, z)), Blocks.STONE.defaultBlockState());
        }
        h.assertTrue(hidden.hasLineOfSight(caster) && !hidden.hasLineOfSight(ally) && visible.hasLineOfSight(ally),
                "Viewer sees Qingluo but wall hides the recipient");
        learn(caster, "qingluo", 2, 3, 5, 7);
        caster.setXRot(0);
        caster.setYRot(0);
        clearPackets();
        var tether = FirstGroupSkills.node("qingluo", 5);
        tether.release(AbilityRuntime.context(caster, tether));
        AbilityRuntime.tick(caster);
        var q = AbilityRuntime.context(caster, FirstGroupSkills.node("qingluo", 2));
        SpiritBuds.forceBloom(q, SpiritBuds.spawn(caster, base.add(0, 0, -5), 100));
        SpiritBuds.spawn(caster, base.add(0, 0, -4), 0);
        ally.setHealth(10);
        AbilityRuntime.tick(caster);
        for (int signal : new int[]{HerbVfxGeometry.ANGLE_THREAD_TETHER, HerbVfxGeometry.ANGLE_THREAD_RELAY,
                HerbVfxGeometry.ANGLE_THREAD_RESCUE}) {
            for (var viewer : List.of(caster, ally, visible, hidden)) {
                boolean received = vfxOf(viewer).stream().anyMatch(v -> v.owner() == caster.getId()
                        && v.kind() == AbilityVfxGeometry.BEAM && v.angle() == signal);
                h.assertTrue(received == (viewer != hidden), "Thread endpoints filtered per viewer, signal " + signal);
            }
        }
        clearPackets();
        var ub = AbilityRuntime.context(caster, FirstGroupSkills.node("qingluo", 7));
        ub.skill.release(ub);
        AbilityVisuals.shield(ub, ally);
        h.assertTrue(BorrowedLife.isWarded(ally), "Single ally ward active");
        long now = caster.level().getGameTime();
        var replay = new ClientVfxReplay();
        for (var packet : vfxOf(visible)) replay.accept(packet, now);
        h.assertTrue(replay.live(now).stream().filter(v -> v.kind() == AbilityVfxGeometry.SHIELD
                && v.variant() == 7 && v.anchor() == ally.getId()).count() == 2, "Ordinary shield retains ward ring");
        h.assertTrue(vfxOf(hidden).stream().noneMatch(v -> v.angle() == HerbVfxGeometry.ANGLE_WARD_RING),
                "Wall hides the ward recipient");
        clearPackets();
        BorrowedLife.interceptLethal(ally, ally.damageSources().playerAttack(visible), visible);
        for (var packet : vfxOf(visible)) replay.accept(packet, now);
        h.assertTrue(replay.live(now).stream().anyMatch(v -> v.angle() == HerbVfxGeometry.ANGLE_OVERDRAFT_RING)
                && replay.live(now).stream().noneMatch(v -> v.angle() == HerbVfxGeometry.ANGLE_WARD_RING)
                && vfxOf(hidden).stream().noneMatch(v -> v.angle() == HerbVfxGeometry.ANGLE_OVERDRAFT_RING),
                "Overdraft replaces only ward and respects the wall");
        clearPackets();
        BorrowedLife.clear(ally);
        for (var packet : vfxOf(visible)) replay.accept(packet, now);
        h.assertTrue(replay.live(now).stream().noneMatch(HerbVfxGeometry::persistent)
                && replay.live(now).stream().anyMatch(v -> v.kind() == AbilityVfxGeometry.SHIELD
                && v.anchor() == ally.getId() && v.variant() == 7), "Ward cancellation leaves ordinary shield alive");
    }

    private static double maxHorizontalRadius(List<AbilityVfxGeometry.Quad> quads, Vec3 origin) {
        double max = 0;
        for (var q : quads) {
            for (Vec3 v : new Vec3[]{q.a(), q.b(), q.c(), q.d()}) {
                double dx = v.x - origin.x;
                double dz = v.z - origin.z;
                max = Math.max(max, Math.hypot(dx, dz));
            }
        }
        return max;
    }

    /** Inscribed circular rim radius for axis-aligned planar ring quads. */
    private static double maxAxisExtent(List<AbilityVfxGeometry.Quad> quads, Vec3 origin) {
        double max = 0;
        for (var q : quads) {
            for (Vec3 v : new Vec3[]{q.a(), q.b(), q.c(), q.d()}) {
                max = Math.max(max, Math.max(Math.abs(v.x - origin.x), Math.abs(v.z - origin.z)));
            }
        }
        return max;
    }

    private List<AbilityVfxPayload> vfxOf(ServerPlayer viewer) {
        List<AbilityVfxPayload> out = new ArrayList<>();
        for (Packet<?> pkt : packets.getOrDefault(viewer.getUUID(), List.of())) {
            if (pkt instanceof ClientboundCustomPayloadPacket cp && cp.payload() instanceof AbilityVfxPayload vfx) {
                out.add(vfx);
            }
        }
        return out;
    }

    private long countPayload(ServerPlayer viewer, Class<?> payloadClass) {
        return packets.getOrDefault(viewer.getUUID(), List.of()).stream()
                .filter(pkt -> pkt instanceof ClientboundCustomPayloadPacket cp && payloadClass.isInstance(cp.payload()))
                .count();
    }

    private boolean hasVfx(ServerPlayer viewer, int ownerId, int theme, int variant, int kind, int angle) {
        return vfxOf(viewer).stream().anyMatch(v -> v.owner() == ownerId && v.theme() == theme
                && v.variant() == variant && v.kind() == kind && (int) v.angle() == angle);
    }

    private boolean hasVfxKind(ServerPlayer viewer, int ownerId, int kind) {
        return vfxOf(viewer).stream().anyMatch(v -> v.owner() == ownerId && v.kind() == kind);
    }

    private void clearPackets() {
        packets.values().forEach(List::clear);
    }

    private void clearPackets(ServerPlayer player) {
        packets.computeIfAbsent(player.getUUID(), ignored -> new ArrayList<>()).clear();
    }

    private Vec3 arena() {
        int i = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(4 + (i % 3) * 32, 70 + (i / 3) * 18, 4));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -11; x <= 12; x++) {
            for (int z = -7; z <= 16; z++) {
                setBlock(base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 4; y++) {
                    BlockPos p = base.offset(x, y, z);
                    if (!h.getLevel().getBlockState(p).isAir()) {
                        setBlock(p, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private void setBlock(BlockPos pos, BlockState state) {
        savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                packets.computeIfAbsent(p.getUUID(), ignored -> new ArrayList<>()).add(packet);
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(1);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(p, data);
        if (FirstGroupSkills.active(role)) {
            FirstGroupGrowth.initialize(p, data);
        }
        data.setModMaxHealth(BASE_HP);
        data.setModHealthInitialized(true);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(BASE_HP);
        p.setHealth(BASE_HP);
        data.setMana(900);
        p.getAttribute(ModAttributes.CRIT_CHANCE).removeModifiers();
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        p.setNoGravity(true);
        p.setOnGround(true);
        p.setPos(at);
        p.setYRot(0);
        p.setXRot(0);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        if (addToLevel) {
            h.getLevel().addNewPlayer(p);
            levelPlayers.add(p);
        }
        actors.add(p);
        return p;
    }

    private static void learn(ServerPlayer p, String role, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node(role, idx).getId(), 1);
        }
    }

    private static void aimGround(ServerPlayer p, double distance) {
        p.setYRot(0);
        p.setXRot((float) Math.toDegrees(Math.atan2(p.getEyeHeight(), distance)));
    }

    private void cleanup() {
        done = true;
        for (ServerPlayer p : actors) {
            packets.remove(p.getUUID());
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            IceBarriers.clear(p);
            TacticalAnchor.clear(p);
            ChixiaoValor.clear(p);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            if (levelPlayers.contains(p) && h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
                h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            } else if (!p.isRemoved()) {
                p.discard();
            }
        }
        actors.clear();
        levelPlayers.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        TrainingMode.setNoCooldown(prevNoCd);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }
}
