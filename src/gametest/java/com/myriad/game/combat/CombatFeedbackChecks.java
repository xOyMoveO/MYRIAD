package com.myriad.game.combat;

import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.network.payload.ControlStatusPayload;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.TeamSignalRequest;
import com.myriad.network.payload.TeamSignalsPayload;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.signal.SignalWheelGeometry;
import com.myriad.game.signal.SignalChoice;
import com.myriad.network.payload.KillAnnouncementPayload;
import com.myriad.game.signal.TeamSignalTargeting;
import com.myriad.game.signal.TeamSignals;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.balance.DamageGrowthChecks;
import com.myriad.character.ability.*;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.*;
import com.myriad.network.*;
import com.myriad.player.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import com.myriad.game.arena.JiarenManager;
import com.myriad.client.render.DamageTrail;
import com.myriad.client.render.HealthBarViewport;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.registry.ModAttributes;

public final class CombatFeedbackChecks {
    record Viewer(ServerPlayer player, List<CustomPacketPayload> packets, List<ParticleOptions> particles) {
        <T> T latest(Class<T> type) {
            return packets.reversed().stream().filter(type::isInstance).map(type::cast).findFirst().orElse(null);
        }
    }
    private static java.lang.reflect.Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
    @SuppressWarnings("unchecked")
    private static Viewer viewer(GameTestHelper helper, Faction faction, String role) throws ReflectiveOperationException {
        var level = helper.getLevel();
        var player = (ServerPlayer)helper.makeMockServerPlayer(GameType.SURVIVAL);
        var packets = new ArrayList<CustomPacketPayload>();
        var particles = new ArrayList<ParticleOptions>();
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom) packets.add(custom.payload());
                if (packet instanceof ClientboundLevelParticlesPacket batch) particles.add(batch.particle());
            }
        };
        player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        var addon = net.fabricmc.fabric.impl.networking.server.ServerNetworkingImpl.getAddon(player.connection);
        var channels = (Set<net.minecraft.resources.Identifier>)field(addon.getClass().getSuperclass(), "sendableChannels").get(addon);
        channels.addAll(List.of(TeamSignalsPayload.TYPE.id(), DeathRecapPayload.TYPE.id(), ControlStatusPayload.TYPE.id(),
                NetworkSetup.DamageFloatPayload.TYPE.id(), NetworkSetup.HurtFeedbackPayload.TYPE.id()));
        var data = PlayerDataProvider.get(player);
        data.setFaction(faction);
        data.setCharacterId(role);
        ((Map<UUID, Faction>)field(GameManager.class, "factions").get(GameManager.get())).put(player.getUUID(), faction);
        player.setPos(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 2, 3))));
        PlayerHealthSystem.fill(player);
        level.addNewPlayer(player);
        return new Viewer(player, packets, particles);
    }
    @SuppressWarnings("unchecked")
    public static void run(GameTestHelper helper) {
        RecapAnalysisChecks.run(helper);
        var bowPose = new LuoxiaBowPosePayload(new UUID(0, 1), 128, -1, LuoxiaBowPosePayload.Phase.DRAW,
                11, 11, 11, 25, -10, 42, LuoxiaBowPosePayload.FLAG_SWEET_SPOT | LuoxiaBowPosePayload.FLAG_INSTANT);
        helper.assertTrue(bowPose.type().id().toString().equals("myriad:luoxia_bow_pose_v2"),
                "The mandatory flags field is sent under the v2 bow pose channel");
        wire(helper, bowPose, LuoxiaBowPosePayload.CODEC);
        var server = helper.getLevel().getServer();
        var online = server.getPlayerList();
        var savedById = new HashMap<>(online.getPlayersByUUID());
        var saved = GameManager.snapshot();
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        List<ServerPlayer> players = null, previous = null;
        var fixtures = new ArrayList<Viewer>();
        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(true);
            GameManager.create();
            GameManager.get().setServer(server);
            var phase = field(GameManager.class, "phase");
            phase.set(GameManager.get(), GameManager.Phase.WAITING);
            players = (List<ServerPlayer>)field(net.minecraft.server.players.PlayerList.class, "players").get(online);
            previous = List.copyOf(players);
            for (var entry : List.of(Map.entry(Faction.GUARDIAN, "tianxing"), Map.entry(Faction.GUARDIAN, "shuo"),
                    Map.entry(Faction.DESTRUCTION, "fenjue"))) {
                var item = viewer(helper, entry.getKey(), entry.getValue());
                fixtures.add(item);
                players.add(item.player);
                online.getPlayersByUUID().put(item.player.getUUID(), item.player);
            }
            var sender = fixtures.get(0); var ally = fixtures.get(1); var rival = fixtures.get(2);
            HitFeedbackChecks.verify(helper, sender, ally);
            HurtDirectionChecks.verify(helper, sender, rival, ally);
            checkPlateMath(helper);
            checkOverhead(helper, sender.player, rival.player);
            var origin = sender.player.getEyePosition();
            var point = TeamSignalTargeting.end(origin, new Vec3(0, 0, 1));
            helper.assertTrue(SignalWheelGeometry.sector(0,0) == -1, "Center cancels the signal wheel");
            for (int sector = 0; sector < SignalChoice.COUNT; sector++) {
                double angle = sector * Math.PI * 2 / SignalChoice.COUNT - Math.PI / 2;
                helper.assertTrue(SignalWheelGeometry.sector(60 * Math.cos(angle),60 * Math.sin(angle)) == sector, "All signal wheel sectors are selectable");
            }
            var projection = new com.myriad.network.MinimapProjection(90, -50, 0, 50, -75, 0, 3750);
            var targetPoint = projection.unproject(.75, .2, origin.y);
            double[] uv = projection.project(targetPoint.x, targetPoint.z);
            helper.assertTrue(Math.abs(uv[0] - .75) < .0001 && Math.abs(uv[1] - .2) < .0001
                    && projection.unproject(-.01, .3, origin.y) == null
                    && projection.unproject(.4, Double.NaN, origin.y) == null,
                    "Rotated map pointer projection round-trips and rejects out-of-bounds or non-finite points");
            for (int i = 7; i < SignalChoice.COUNT; i++) {
                var call = new TeamSignalRequest(i, point);
                helper.assertTrue(call.valid(), "Extended map signal is accepted");
                wire(helper, call, TeamSignalRequest.CODEC);
            }
            helper.assertTrue(!new TeamSignalRequest(SignalChoice.COUNT, point).valid(), "Unknown signal rejected");
            int flags = KillAnnouncementPayload.flags(false, 2, true);
            helper.assertTrue(flags == (KillAnnouncementPayload.SHUTDOWN | KillAnnouncementPayload.WIPE)
                    && KillAnnouncementPayload.flags(true, 0, false) == KillAnnouncementPayload.FIRST,
                    "Server awards independent shutdown, wipe and first blood notices");
            wire(helper, new KillAnnouncementPayload(java.util.UUID.randomUUID(), 2, flags,
                    sender.player.getUUID(), "a", 1, rival.player.getUUID(), "b", 2), KillAnnouncementPayload.CODEC);
            helper.getLevel().getChunk(BlockPos.containing(point));
            helper.assertTrue(!TeamSignals.request(sender.player, new TeamSignalRequest(0, point.add(0, 0, .01))), "Reject beyond 18 blocks");
            var wall = BlockPos.containing(origin.add(0, 0, 3));
            var savedBlock = helper.getLevel().getBlockState(wall);
            try {
                helper.getLevel().setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                helper.assertTrue(!TeamSignals.request(sender.player, new TeamSignalRequest(0, point)), "Reject a signal through a wall");
            } finally { helper.getLevel().setBlockAndUpdate(wall, savedBlock); }
            helper.assertTrue(TeamSignals.request(sender.player, new TeamSignalRequest(0, point)), "Waiting-room training accepts a loaded point at 18 blocks");
            var signals = ally.latest(TeamSignalsPayload.class);
            helper.assertTrue(signals != null && signals.entries().size() == 1 && signals.entries().getFirst().position().equals(point)
                    && rival.latest(TeamSignalsPayload.class) == null, "Only the same faction receives the fixed position");
            wire(helper, signals, TeamSignalsPayload.CODEC);
            helper.assertTrue(!TeamSignals.request(sender.player, new TeamSignalRequest(1, point)), "Same-tick signal spam is rejected");
            TrainingMode.setEnabled(false);
            TeamSignals.tick(server);
            helper.assertTrue(ally.latest(TeamSignalsPayload.class).entries().isEmpty(), "Leaving training clears the snapshot");

            phase.set(GameManager.get(), GameManager.Phase.PLAYING);
            attackParticles(helper, sender, ally);
            checkLastHit(helper, sender.player);
            var victim = rival.player;
            var data = PlayerDataProvider.get(victim);
            var cast = AbilityRuntime.context(sender.player, FirstGroupSkills.node("tianxing", 2));
            cast.root(victim, 20, true);
            SilenceSystem.apply(victim, 15);
            ActionTime.apply(victim.getUUID(), sender.player.getUUID(), "test", .5, victim.level().getGameTime()+10);
            SkillChargeSystem.start(victim, "g1_fenjue_q", 20);
            var status = ControlStatusSystem.snapshot(victim);
            helper.assertTrue(status.stun() > 0 && status.silence() == 15 && status.charge() == 20 && status.actionRate() == .5F,
                    "Status reads authoritative state for stun, silence, windup and action rate");
            var publicControls = ControlStatusSystem.controls(victim);
            helper.assertTrue(publicControls.stun() == status.stun() && publicControls.silence() == status.silence()
                    && publicControls.root() == 0, "The owner and the observers use the same settled control readings");
            ControlStatusSystem.tick(server);
            helper.assertTrue(status.equals(rival.latest(ControlStatusPayload.class)), "Status reaches its owner");
            helper.assertTrue(!status.elapsed(13).active(), "Stale status expires");
            SkillChargeSystem.clear(victim);
            AbilityRuntime.cleanseControls(victim);
            ActionTime.clearTarget(victim.getUUID());
            data.setBuff("g1_stun",0);
            ControlStatusSystem.tick(server);
            helper.assertTrue(!rival.latest(ControlStatusPayload.class).active(), "Cleanse and resolved casting clear the owner HUD");

            ModShieldSystem.grant(victim, "feedback-test", 50, 200);
            ModShieldSystem.grantMaxSource(victim, "feedback-test", 25, 200);
            helper.assertTrue(ModShieldSystem.displayValue(victim) == 50 && EnemyHealthPayload.shieldPixels(.1F, 2000, 60) == 1
                    && EnemyHealthPayload.shieldPixels(5000, 2000, 60) == 60, "Remaining shield is readable and sized safely");
            var overflow = new EnemyHealthPayload.Entry(victim.getId(), victim.getUUID(), 900, 1000, false, 400,
                    new EnemyHealthPayload.Controls(3,17,42), EnemyHealthPayload.Kind.HERO, 12,
                    EnemyHealthPayload.Resource.OVERHEAT, 100, EnemyHealthPayload.IMMUNE);
            helper.assertTrue(overflow.capacity() == 1300 && EnemyHealthPayload.shieldPixels(400, overflow.capacity(), 130) == 40,
                    "Health and overflow shield must use the same denominator");
            var entries = new java.util.ArrayList<EnemyHealthPayload.Entry>();
            entries.add(overflow);
            for (var kind : EnemyHealthPayload.Kind.values()) {
                int limit = kind == EnemyHealthPayload.Kind.MINION || kind == EnemyHealthPayload.Kind.MONSTER ? 24 : 40;
                helper.assertTrue(kind.visible(limit*limit) && !kind.visible(limit*limit+.01), "Exact range for " + kind);
                entries.add(new EnemyHealthPayload.Entry(victim.getId(), victim.getUUID(), 40, 665, false, 0,
                        EnemyHealthPayload.Controls.NONE, kind, 0, EnemyHealthPayload.Resource.NONE, 0,
                        kind == EnemyHealthPayload.Kind.MINION ? EnemyHealthPayload.LAST_HIT : 0));
            }
            wire(helper, new EnemyHealthPayload(victim.level().dimension().identifier(), 7, entries), EnemyHealthPayload.CODEC);
            wire(helper, new com.myriad.network.payload.HealthPreviewPayload(), com.myriad.network.payload.HealthPreviewPayload.CODEC);
            HitFeedbackChecks.begin(sender);
            rival.packets.clear();
            float start = victim.getHealth();
            sender.player.setInvisible(true);
            try { cast.damage(victim, 20, DamageCalc.Kind.TRUE); }
            finally { sender.player.setInvisible(false); }
            helper.assertTrue(victim.getHealth() == start && ModShieldSystem.displayValue(victim) == 30
                    && sender.latest(NetworkSetup.DamageFloatPayload.class) == null,
                    "Fully absorbed hit consumes only shield and emits no HP damage float");
            victim.damageCooldownTime = 0;
            cast.damage(victim, 45, DamageCalc.Kind.TRUE);
            var playerFloat = sender.latest(NetworkSetup.DamageFloatPayload.class);
            var hurtFeedback = rival.latest(NetworkSetup.HurtFeedbackPayload.class);
            helper.assertTrue(Math.abs(victim.getHealth() - (start - 15)) < .01F && ModShieldSystem.displayValue(victim) == 0
                    && playerFloat != null && playerFloat.dmgType() == com.myriad.client.overlay.DamageFloater.TYPE_TRUE
                    && playerFloat.amount() == 15 && hurtFeedback != null && Math.abs(hurtFeedback.healthDamage() - 15) < .01F,
                    "Partial shield absorption reports actual HP loss (15) to both attacker float and victim hurt feedback");
            HitFeedbackChecks.marker(helper, sender, com.myriad.network.payload.HitFeedbackPayload.Target.HERO,
                    com.myriad.network.payload.HitFeedbackPayload.Contact.BREAK, false);
            nestedNonPlayerDamageFeedback(helper, sender);
            victim.heal(5);
            helper.assertTrue(Math.abs(victim.getHealth() - (start - 10)) < .01F, "Settled heal before final blow");
            HitFeedbackChecks.begin(sender);
            victim.damageCooldownTime = 0;
            cast.damage(victim, 100000, DamageCalc.Kind.TRUE);
            HitFeedbackChecks.marker(helper, sender, com.myriad.network.payload.HitFeedbackPayload.Target.HERO,
                    com.myriad.network.payload.HitFeedbackPayload.Contact.HIT, false);
            // A timeout or crystal can end the match before DeathRecaps.tick runs this very tick.
            var recap = rival.latest(DeathRecapPayload.class);
            helper.assertTrue(recap != null && recap.present() && HeroRespawnSystem.isWaiting(victim), "Real lethal Fabric hit emits a formal recap");
            helper.assertTrue(Math.abs(recap.hits().stream().mapToDouble(DeathRecapPayload.Hit::health).sum()-start-5) < .01
                    && Math.abs(recap.hits().stream().mapToDouble(DeathRecapPayload.Hit::shield).sum()-50) < .01,
                    "Final HP loss is capped at pre-hit HP and all shield absorption is counted once: " + recap);
            helper.assertTrue(recap.hits().stream().filter(DeathRecapPayload.Hit::fatal).count() == 1
                    && sender.latest(DeathRecapPayload.class) == null && ally.latest(DeathRecapPayload.class) == null,
                    "Final blow is unique and the recap is private");
            var summary = com.myriad.client.state.RecapAnalysis.of(recap, DeathRecapPayload.WINDOW);
            var hidden = recap.hits().getFirst().source();
            helper.assertTrue(recap.belongsTo(victim.getUUID()) && !recap.belongsTo(sender.player.getUUID())
                    && summary.measured() && summary.healing() == 5 && summary.granted() == 50
                    && recap.hits().getLast().fatal() && recap.hits().getLast().healthAfter() == 0
                    && summary.events().getLast().equals(recap.hits().getLast()),
                    "The same-tick heal, effective-only shield increase and fatal hit are ordered and privately owned");
            helper.assertTrue(hidden.id().equals(DeathRecapPayload.ENVIRONMENT) && hidden.role().isBlank()
                    && hidden.skill().isBlank() && hidden.name().equals("recap.myriad.unknown"),
                    "A hidden attacker stays anonymous after combat reveal");
            wire(helper, recap, DeathRecapPayload.CODEC);
            DeathRecaps.publish(victim);
            helper.assertTrue(rival.packets.stream().filter(DeathRecapPayload.class::isInstance).count() == 1,
                    "The already delivered death cannot be published twice");
            phase.set(GameManager.get(), GameManager.Phase.ENDED);
            DeathRecaps.tick(server);
            var recaps = rival.packets.stream().filter(DeathRecapPayload.class::isInstance)
                    .map(DeathRecapPayload.class::cast).toList();
            helper.assertTrue(recaps.equals(List.of(recap, DeathRecapPayload.empty())),
                    "Phase cleanup follows the final private snapshot, even on the lethal tick");
            System.out.println("[MYRIAD-COMBAT-FEEDBACK] PASS: vanilla/match particle visibility, training signals, shield/health receipts, final blow, and control packets");
            helper.succeed();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        } finally {
            HeroRespawnSystem.clear(); TeamSignals.clear(); DeathRecaps.clearAll(); ControlStatusSystem.clearAll();
            for (var item : fixtures) { AbilityRuntime.clear(item.player); ModShieldSystem.clearFor(item.player); item.player.discard(); }
            if (players != null && previous != null) { players.clear(); players.addAll(previous); }
            online.getPlayersByUUID().clear(); online.getPlayersByUUID().putAll(savedById);
            GameManager.restore(saved, server);
            TrainingMode.setEnabled(training); ModState.setEnabled(enabled);
        }
    }
    private static void attackParticles(GameTestHelper helper, Viewer attacker, Viewer observer) {
        var vanillaTarget = particleTarget(helper, new BlockPos(3, 2, 4));
        var matchTarget = particleTarget(helper, new BlockPos(4, 2, 3));
        var attackDamage = net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE;
        attacker.player.getAttribute(attackDamage).setBaseValue(30);
        observer.player.getAttribute(attackDamage).setBaseValue(30);
        ModState.setEnabled(false);
        try {
            observer.player.attack(vanillaTarget);
            helper.assertTrue(vanillaTarget.getHealth() < 98
                    && attacker.particles.contains(ParticleTypes.DAMAGE_INDICATOR)
                    && observer.particles.contains(ParticleTypes.DAMAGE_INDICATOR),
                    "Vanilla attack hearts still reach the attacker and an observer");
        } finally {
            ModState.setEnabled(true);
            vanillaTarget.discard();
        }
        attacker.particles.clear();
        observer.particles.clear();
        PlayerDataProvider.resetInitialInventory(attacker.player);
        DamageGrowthChecks.swing(attacker.player, matchTarget);
        helper.assertTrue(matchTarget.getHealth() < 100 && !attacker.particles.contains(ParticleTypes.DAMAGE_INDICATOR)
                && !observer.particles.contains(ParticleTypes.DAMAGE_INDICATOR),
                "Match melee still deals damage and broadcasts no vanilla attack hearts: hp=" + matchTarget.getHealth()
                        + " attacker=" + attacker.particles + " observer=" + observer.particles);
        helper.getLevel().sendParticles(ParticleTypes.HEART,
                matchTarget.getX(), matchTarget.getY(), matchTarget.getZ(), 1, 0, 0, 0, 0);
        helper.assertTrue(attacker.particles.contains(ParticleTypes.HEART) && observer.particles.contains(ParticleTypes.HEART),
                "An explicit healing heart still reaches both recipients while combat is active");
        matchTarget.discard();
    }

    private static void nestedNonPlayerDamageFeedback(GameTestHelper helper, Viewer attacker) {
        attacker.packets.clear();
        var level = helper.getLevel();
        var pos = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(4, 2, 4)));
        var pig = new net.minecraft.world.entity.animal.pig.Pig(net.minecraft.world.entity.EntityTypes.PIG, level) {
            private boolean nestedTriggered;
            @Override public void setHealth(float health) {
                if (!nestedTriggered && health < getHealth()) {
                    nestedTriggered = true;
                    this.damageCooldownTime = 0;
                    DamageCalc.dealDamage(attacker.player, this, 7, DamageCalc.Kind.MAGIC);
                }
                super.setHealth(health);
            }
        };
        pig.setNoAi(true);
        pig.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(100);
        pig.setHealth(100);
        pig.setPos(pos.x, pos.y, pos.z);
        level.addFreshEntity(pig);
        try {
            DamageCalc.dealDamage(attacker.player, pig, 20, DamageCalc.Kind.TRUE);
            var floats = attacker.packets.stream()
                    .filter(NetworkSetup.DamageFloatPayload.class::isInstance)
                    .map(NetworkSetup.DamageFloatPayload.class::cast)
                    .toList();
            helper.assertTrue(floats.size() == 2
                    && floats.get(0).dmgType() == com.myriad.client.overlay.DamageFloater.TYPE_MAGIC && floats.get(0).amount() == 7
                    && floats.get(1).dmgType() == com.myriad.client.overlay.DamageFloater.TYPE_TRUE && floats.get(1).amount() == 20,
                    "Nested non-player damage keeps inner MAGIC(7) and outer TRUE(20) feedback attribution: " + floats);
        } finally {
            pig.discard();
        }
    }

    private static net.minecraft.world.entity.animal.pig.Pig particleTarget(GameTestHelper helper, BlockPos pos) {
        var pig = helper.spawn(net.minecraft.world.entity.EntityTypes.PIG, pos);
        pig.setNoAi(true);
        pig.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(100);
        pig.setHealth(100);
        return pig;
    }

    private static void checkPlateMath(GameTestHelper helper) {
        var screen = HealthBarViewport.of(320, 180, 1, 1, 0, 0);
        helper.assertTrue(screen.center(20,56,40,1.5f,false) == null,
                "An overflowing 150% level frame must request a simpler layout");
        for (float scale : new float[]{.7f, 1, 1.5f}) {
            for (int anchor : new int[]{0,20,160,300,320}) {
                var x = screen.center(anchor,40,40,scale,true);
                helper.assertTrue(x != null && x-40*scale >= 0 && x+40*scale <= 320,
                        "Compact plates fit both edges at scale " + scale);
            }
        }
        var moved = HealthBarViewport.of(320,180,1.25f,1.25f,-40,-20);
        helper.assertTrue(moved.center(100,56,40,1.5f,false) == 116
                && moved.center(240,56,40,1.5f,false) == 228
                && moved.center(160,100,100,1.5f,true) == null,
                "HUD transforms constrain both sides, including oversized labels");

        var duelEnemy = HealthBarViewport.style(EnemyHealthPayload.Kind.HERO, false, false, false, false,
                6.0F, 100, 960, 540, 0, 0, 0, false, false);
        var waveEnemy = HealthBarViewport.style(EnemyHealthPayload.Kind.HERO, false, false, false, false,
                9.0F, 100, 960, 540, 8, 4, 5, true, true);
        var focusedWaveEnemy = HealthBarViewport.style(EnemyHealthPayload.Kind.HERO, false, true, false, false,
                9.0F, 100, 960, 540, 8, 4, 5, true, false);
        var largeGuiEnemy = HealthBarViewport.style(EnemyHealthPayload.Kind.HERO, false, false, false, false,
                6.0F, 100, 480, 270, 0, 0, 0, false, false);
        var lastHitMinion = HealthBarViewport.style(EnemyHealthPayload.Kind.MINION, false, false, true, false,
                8.0F, 100, 960, 540, 8, 4, 5, false, false);
        var fullAllyMinion = HealthBarViewport.style(EnemyHealthPayload.Kind.MINION, true, false, false, true,
                8.0F, 100, 960, 540, 8, 4, 5, false, false);
        helper.assertTrue(duelEnemy.scale() == 1.0F && !duelEnemy.compact() && !duelEnemy.hideName() && duelEnemy.alpha() == 255,
                "Close 1v1 enemy hero plate keeps full size, details, and opacity");
        helper.assertTrue(waveEnemy.scale() < 0.65F && waveEnemy.compact() && waveEnemy.hideName() && waveEnemy.alpha() < 180,
                "Unfocused enemy hero plate in a dense minion wave shrinks, compacts, hides name, and turns translucent");
        helper.assertTrue(focusedWaveEnemy.scale() == 1.0F && !focusedWaveEnemy.compact()
                        && !focusedWaveEnemy.hideName() && focusedWaveEnemy.alpha() == 255,
                "Focusing an enemy hero in a wave restores full detail and opacity immediately");
        helper.assertTrue(largeGuiEnemy.scale() < duelEnemy.scale(),
                "Large GUI scale viewport shrinks overhead hero plates automatically");
        helper.assertTrue(lastHitMinion.alpha() == 255 && fullAllyMinion.alpha() < 160,
                "Last-hit enemy minions stay fully opaque while full-HP ally minions fade in heavy waves");

        var trail = new DamageTrail();
        trail.hit(1000,0);
        helper.assertTrue(trail.value(900,150) == 1000 && trail.value(900,300) == 950
                && trail.value(900,450) == 900, "A single hit holds 150 ms and chases 300 ms");
        trail.clear();
        float hp = 1000, last = hp;
        for (long now=0; now<=900; now+=100) {
            float edge = trail.value(hp,now);
            trail.hit(hp,now);
            hp -= 50;
            helper.assertTrue(Math.abs(trail.value(hp,now)-edge)<.001f && (now<200 || edge<last),
                    "Repeated hits keep the moving trail continuous at " + now);
            last = edge;
        }
        helper.assertTrue(trail.value(hp,1200)==hp, "After the last hit there is no second hold");
        trail.hit(hp,1300);
        helper.assertTrue(trail.value(hp-50,1450)==hp, "A new burst gets its own hold");
        trail.clear();
        helper.assertTrue(trail.value(hp-25,1450)==hp-25, "Healing clears the old trail");
    }

    private static void checkLastHit(GameTestHelper helper, ServerPlayer hero) throws ReflectiveOperationException {
        var level = helper.getLevel();
        var pos = hero.blockPosition().east(2);
        var spawn = LaneSystem.class.getDeclaredMethod("spawnMinion", net.minecraft.server.level.ServerLevel.class,
                Faction.class, LaneSystem.Lane.class, List.class, LaneSystem.Kind.class, double.class);
        spawn.setAccessible(true);
        spawn.invoke(null,level,Faction.DESTRUCTION,LaneSystem.Lane.MID,List.of(pos,pos.south()),LaneSystem.Kind.MELEE,0d);
        var minion = level.getEntitiesOfClass(LaneMinionEntity.class,hero.getBoundingBox().inflate(4)).getFirst();
        var attack = hero.getAttribute(ModAttributes.PHYSICAL_ATTACK);
        var crit = hero.getAttribute(ModAttributes.CRIT_CHANCE);
        double oldAttack = attack.getBaseValue(), oldCrit = crit.getBaseValue();
        try {
            attack.setBaseValue(100);
            crit.setBaseValue(0);
            minion.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
            var units = (Map<?,?>)field(LaneSystem.class,"UNITS").get(null);
            var state = units.get(minion.getUUID());
            field(state.getClass(),"health").setFloat(state,90);
            var before = minionBar(hero,minion);
            DamageGrowthChecks.swing(hero,minion);
            float left = LaneSystem.health(minion);
            helper.assertTrue(left > 0 && left < 90 && !before.has(EnemyHealthPayload.LAST_HIT),
                    "Nonlethal full basic must not light up: HP 90 -> " + left + ", flags=" + before.flags());
            minion.damageCooldownTime = 0;
            helper.assertTrue(minionBar(hero,minion).has(EnemyHealthPayload.LAST_HIT), "Second swing must light up");
            DamageGrowthChecks.swing(hero,minion);
            helper.assertTrue(!minion.isAlive() || LaneSystem.health(minion) <= 0, "Highlighted full basic must kill");
        } finally {
            attack.setBaseValue(oldAttack);
            crit.setBaseValue(oldCrit);
            LaneSystem.onDeath(minion,null,true);
            minion.discard();
        }
    }

    private static EnemyHealthPayload.Entry minionBar(ServerPlayer hero,LaneMinionEntity minion) {
        return VisionSystem.healthSnapshot(hero).entries().stream()
                .filter(e -> e.entityId() == minion.getId()).findFirst().orElseThrow();
    }

    private static void checkOverhead(GameTestHelper helper, ServerPlayer viewer, ServerPlayer rival) {
        var initial = VisionSystem.healthSnapshot(viewer);
        helper.assertTrue(initial.entries().stream().anyMatch(e -> e.playerId().equals(viewer.getUUID())
                && e.ally() && e.kind() == EnemyHealthPayload.Kind.HERO), "Third person uses the owner's sample");
        helper.assertTrue(initial.entries().stream().anyMatch(e -> e.playerId().equals(rival.getUUID())
                && !e.ally() && e.resource() == EnemyHealthPayload.Resource.HEAT), "Fenjue uses heat instead of mana");
        JiarenManager.create(viewer);
        try {
            var dummy = VisionSystem.healthSnapshot(viewer).entries().stream()
                    .filter(e -> e.kind() == EnemyHealthPayload.Kind.DUMMY).findFirst().orElseThrow();
            var entity = (net.minecraft.world.entity.LivingEntity)helper.getLevel().getEntity(dummy.entityId());
            helper.assertTrue(dummy.maximum() == JiarenManager.MAX_HP && entity.getHealth() == 20, "Independent practice health");
            JiarenManager.damage(entity, 231);
            helper.assertTrue(VisionSystem.healthSnapshot(viewer).entries().stream().anyMatch(e ->
                    e.entityId() == dummy.entityId() && e.health() == JiarenManager.MAX_HP - 231), "Live practice health");
            var hp = JiarenManager.hp(entity.getUUID());
            float estimate = com.myriad.combat.LastHitEstimate.damage(viewer, entity);
            helper.assertTrue(estimate > 0 && estimate == com.myriad.combat.LastHitEstimate.damage(viewer,entity)
                    && hp == JiarenManager.hp(entity.getUUID()), "Estimates do not roll or attack");
        } finally {
            JiarenManager.removeNearby(viewer);
        }
    }

    private static <T> void wire(GameTestHelper helper, T value, net.minecraft.network.codec.StreamCodec<FriendlyByteBuf,T> codec) {
        var buffer = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            codec.encode(buffer, value);
            helper.assertTrue(value.equals(codec.decode(buffer)) && !buffer.isReadable(), "Packet round-trip must preserve all fields");
        } finally { buffer.release(); }
    }
}
