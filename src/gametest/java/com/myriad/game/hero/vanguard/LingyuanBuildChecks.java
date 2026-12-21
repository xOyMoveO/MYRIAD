package com.myriad.game.hero.vanguard;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.character.skills.lingyuan.HeavenSwordSkill;
import com.myriad.character.skills.lingyuan.SwordResonanceSkill;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.combat.BehaviorAssertions;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #279: 2x2x2 (8-build) Lingyuan integration matrix (P-A/B x E-A/B x R-A/B, Q/W fixed).
 * Records authoritative per-build damage, control, shield, sword counts and VFX events under a fixed combo.
 */
public final class LingyuanBuildChecks {
    private static final float BASE_HP = 10000f;
    private static final int COMBO_END = 128, FINISH_TICK = 175;

    private record Build(String label, int passive, int major, int ultimate,
                         ServerPlayer caster, ServerPlayer enemy, ServerPlayer flank, Vec3 origin,
                         List<AbilityVfxPayload> vfx) {
        String key() {
            return label;
        }
    }

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private boolean done;

    private LingyuanBuildChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void run(GameTestHelper h) {
        new LingyuanBuildChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        try {
            List<Build> builds = new ArrayList<>();
            int idx = 0;
            for (int p : new int[]{0, 1}) {
                for (int e : new int[]{4, 5}) {
                    for (int r : new int[]{6, 7}) {
                        String label = (p == 0 ? "PA" : "PB") + "-" + (e == 4 ? "EA" : "EB") + "-" + (r == 6 ? "RA" : "RB");
                        Vec3 origin = arena(idx++);
                        List<AbilityVfxPayload> vfx = new ArrayList<>();
                        ServerPlayer caster = hero(origin, "lingyuan", Faction.GUARDIAN, vfx);
                        ServerPlayer enemy = hero(origin.add(0, 0, 4.0), "shuo", Faction.DESTRUCTION, null);
                        // Lateral target at x=+1.85, z=+10: outside 0-sword 3.0b strip (half=1.5+0.3=1.80),
                        // inside 3-sword enhanced 4.5b strip (half=2.25+0.3=2.55), and clear of Q/E/W/R-A.
                        ServerPlayer flank = hero(origin.add(1.85, 0, 10.0), "shuo", Faction.DESTRUCTION, null);
                        learn(caster, p, 2, 3, e, r);
                        builds.add(new Build(label, p, e, r, caster, enemy, flank, origin, vfx));
                    }
                }
            }

            var walls = new ArrayList<ServerPlayer>();
            float[] hpAfterQ = new float[8];
            float[] hpBeforeW = new float[8];
            float[] hpAfterBasic = new float[8];
            float[] hpFinal = new float[8];
            double[] zeroSwordRDmg = new double[8];
            float[] wShield = new float[8];
            float[] pbShield = new float[8];
            int[] recalled = new int[8];
            int[] wArrived = new int[8];
            int[] peakSwords = new int[8];
            int[] rootMax = new int[8];
            int[] stunMax = new int[8];
            boolean[] pbPrimed = new boolean[8];
            boolean[] pbConsumed = new boolean[8];
            int[] qCdBeforeW = new int[8];
            int[] qCdAfterW = new int[8];
            int[] wCdBeforeBasic = new int[8];
            int[] wCdAfterBasic = new int[8];

            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                int age = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer actor : actors) {
                            if (AbilityRuntime.moving(actor)) {
                                actor.move(MoverType.SELF, actor.getDeltaMovement());
                                actor.setOnGround(true);
                            }
                            AbilityRuntime.tick(actor);
                        }

                        for (int i = 0; i < builds.size(); i++) {
                            Build b = builds.get(i);
                            peakSwords[i] = Math.max(peakSwords[i], EmbeddedSwords.count(b.caster));
                            rootMax[i] = Math.max(rootMax[i], PlayerDataProvider.get(b.enemy).getBuff("g1_root"));
                            stunMax[i] = Math.max(stunMax[i], PlayerDataProvider.get(b.enemy).getBuff("g1_stun"));

                            if (age == 1) {
                                // Step 1: Q dash through enemy at z+4
                                BehaviorAssertions.castAndConfirm(h, b.caster, CharacterType.SLOT_Q, "lingyuan", false, b.key() + " Q");
                            }
                            if (age == 8) {
                                hpAfterQ[i] = b.enemy.getHealth();
                                // Return caster close to origin so E/W/R lines remain clean and comparable
                                b.caster.setPos(b.origin.add(0, 0, 0));
                                b.caster.setYRot(0);
                                if (b.major == 5) aimGround(b.caster, 4.0);
                                else b.caster.setXRot(0);
                                BehaviorAssertions.castAndConfirm(h, b.caster, CharacterType.SLOT_E, "lingyuan", b.major == 5, b.key() + " E");
                                b.caster.setXRot(0);
                            }
                            if (age == 30) {
                                // Capture state right before W recall (after E-A 3 shots or E-B pulse 1)
                                hpBeforeW[i] = b.enemy.getHealth();
                                recalled[i] = EmbeddedSwords.withinRange(b.caster, b.caster.position(), EmbeddedSwords.RECALL_RANGE).size();
                                h.assertTrue(recalled[i] > 0, b.key() + " [precondition] expected embedded swords before W recall");
                                qCdBeforeW[i] = PlayerDataProvider.get(b.caster).getCooldown("g2_lingyuan_n1");
                                BehaviorAssertions.castAndConfirm(h, b.caster, CharacterType.SLOT_W, "lingyuan", false, b.key() + " W");
                                wShield[i] = ModShieldSystem.sourceValue(b.caster, "g2_lingyuan_n2/" + b.caster.getUUID());
                                pbPrimed[i] = PlayerDataProvider.get(b.caster).getBuff(SwordResonanceSkill.READY_BUFF) > 0;
                            }
                            if (age == 36) {
                                qCdAfterW[i] = PlayerDataProvider.get(b.caster).getCooldown("g2_lingyuan_n1");
                                wArrived[i] = (int) b.vfx.stream()
                                        .filter(v -> v.variant() == 3 && v.kind() == AbilityVfxGeometry.FLIGHT
                                                && v.to().distanceTo(b.caster.position().add(0, 0.85, 0)) < .001)
                                        .map(AbilityVfxPayload::instance).distinct().count();
                                // Move to melee range of enemy for basic attack (checks P-A qi stack / P-B primed heavy slash)
                                b.caster.setPos(b.origin.add(0, 0, 2.2));
                                wCdBeforeBasic[i] = PlayerDataProvider.get(b.caster).getCooldown("g2_lingyuan_n2");
                                basic(b.caster, b.enemy);
                                wCdAfterBasic[i] = PlayerDataProvider.get(b.caster).getCooldown("g2_lingyuan_n2");
                                pbShield[i] = ModShieldSystem.sourceValue(b.caster, "g2_lingyuan_pb/" + b.caster.getUUID());
                                pbConsumed[i] = pbPrimed[i] && PlayerDataProvider.get(b.caster).getBuff(SwordResonanceSkill.READY_BUFF) == 0;
                                hpAfterBasic[i] = b.enemy.getHealth();
                            }
                            if (age == 40) {
                                b.caster.setPos(b.origin);
                                b.caster.setYRot(0);
                                if (b.ultimate == 6) aimGround(b.caster, 4.0);
                                else b.caster.setXRot(0);
                                BehaviorAssertions.castAndConfirm(h, b.caster, CharacterType.SLOT_R, "lingyuan", b.ultimate == 6, b.key() + " R");
                                b.caster.setXRot(0);
                            }
                        }

                        if (age == COMBO_END) {
                            for (int i = 0; i < builds.size(); i++) {
                                Build b = builds.get(i);
                                hpFinal[i] = b.enemy.getHealth();
                                double qDmg = BASE_HP - hpAfterQ[i];
                                double eDmg = hpAfterQ[i] - hpBeforeW[i];
                                double wBasicDmg = hpBeforeW[i] - hpAfterBasic[i];
                                double rDmg = hpAfterBasic[i] - hpFinal[i];
                                double totalDmg = BASE_HP - hpFinal[i];
                                int swordLockCount = (int) b.vfx.stream()
                                        .filter(v -> (v.variant() == 3 || v.variant() == 6)
                                                && v.kind() == AbilityVfxGeometry.BURST
                                                && v.anchor() == b.enemy.getId() && v.angle() == 3)
                                        .count();
                                int heavenStunCount = (int) b.vfx.stream()
                                        .filter(v -> v.variant() == 7 && v.kind() == AbilityVfxGeometry.BURST
                                                && v.anchor() == b.enemy.getId()
                                                && v.angle() == HeavenSwordSkill.STUN_TICKS)
                                        .count();

                                h.assertTrue(wArrived[i]==recalled[i], b.key()+" arrivals "+wArrived[i]+" drawn "+recalled[i]);
                                long contacts = b.vfx.stream().filter(v->v.variant()==3 && v.kind()==AbilityVfxGeometry.BURST
                                        && v.instance()>0 && v.from().distanceTo(b.enemy.position().add(0,.66,0))<.001)
                                        .map(AbilityVfxPayload::instance).distinct().count();
                                h.assertTrue(contacts==(b.major==4?4:2),b.key()+" distinct hits "+contacts);
                                int expectedLocks=(b.major==4?1:0)+(b.ultimate==6?1:0);
                                h.assertTrue(swordLockCount==expectedLocks,b.key()+" locks "+swordLockCount);
                                h.assertTrue(Math.abs(wShield[i]-93.5*(1+.2*recalled[i]))<.15,b.key()+" W shield");
                                // Branch isolation assertions
                                h.assertTrue(totalDmg > 350.0, b.key() + " deals meaningful combo damage: " + totalDmg);
                                h.assertTrue(qDmg > 50.0 && eDmg > 30.0 && rDmg > 50.0,
                                        b.key() + " Q/E/R all connect: Q=" + qDmg + " E=" + eDmg + " R=" + rDmg);
                                if (b.passive == 0) {
                                    h.assertTrue(!pbPrimed[i] && pbShield[i] == 0,
                                            b.key() + " P-A build must never prime P-B");
                                } else {
                                    h.assertTrue(recalled[i] >= 3 && pbPrimed[i] && pbConsumed[i] && pbShield[i] > 50.0,
                                            b.key() + " P-B build primes & consumes heavy slash on >=3 W recall");
                                    h.assertTrue(wCdBeforeBasic[i] - wCdAfterBasic[i] == 40,
                                            b.key() + " P-B refunds 40t W CD on primed hit");
                                }
                                if (b.ultimate == 6) {
                                    h.assertTrue(heavenStunCount == 0, b.key() + " R-A never emits R-B stun cue");
                                    h.assertTrue(EmbeddedSwords.cap(b.caster) == 6,
                                            b.key() + " R-A auto-converges and restores cap 6 by tick 128");
                                } else {
                                    h.assertTrue(heavenStunCount == 0 && stunMax[i] == 0,
                                            b.key() + " R-B with 0 swords post-W emits no enhanced stun cue or stun");
                                    h.assertTrue(Math.abs(rDmg - 336.0) < 0.2,
                                            b.key() + " R-B 0-sword chop hits baseline 336: " + rDmg);
                                    BehaviorAssertions.assertNoDamage(h, b.flank, BASE_HP, 0f,
                                            b.key() + " R-B 0-sword 3.0b strip must not reach x=1.85 flank target");
                                    zeroSwordRDmg[i] = rDmg;
                                }
                                h.assertTrue(EmbeddedSwords.count(b.caster) <= 6, b.key() + " no stale overflow swords");

                                System.out.printf(Locale.ROOT,
                                        "[LY-BUILD] %s origin=%.1f,%.1f,%.1f peak=%d recalled=%d arrived=%d contacts=%d lock=%d stunCue=%d "
                                                + "q=%.1f e=%.1f wBasic=%.1f r=%.1f total=%.1f wShield=%.1f pbShield=%.1f "
                                                + "rootMax=%d stunMax=%d qCd=%d->%d wCd=%d->%d%n",
                                        b.key(), b.origin.x, b.origin.y, b.origin.z,
                                        peakSwords[i], recalled[i], wArrived[i], contacts, swordLockCount, heavenStunCount,
                                        qDmg, eDmg, wBasicDmg, rDmg, totalDmg, wShield[i], pbShield[i],
                                        rootMax[i], stunMax[i], qCdBeforeW[i], qCdAfterW[i],
                                        wCdBeforeBasic[i], wCdAfterBasic[i]);
                            }
                            for (var b : builds) {
                                walls.add(hero(b.origin.add(2,0,6),"sulan",Faction.DESTRUCTION,null));
                            }
                        }
                        if (age>COMBO_END) {
                            for (int i=0;i<builds.size();i++) {
                                checkCounters(builds.get(i),walls.get(i),age,hpFinal[i],zeroSwordRDmg[i]);
                            }
                        }
                        if (age==FINISH_TICK) {
                            cleanup();
                            System.out.println("[MYRIAD-LINGYUAN-BUILDS] PASS: 8/8 P-A/B x E-A/B x R-A/B builds verified");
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

    // Use the same eight learned builds after the clean combo. Reset only resources between probes.
    private void checkCounters(Build b,ServerPlayer sulan,int age,float hp,double zeroSwordDmg) {
        var caster=b.caster;
        var data=PlayerDataProvider.get(caster);
        var block=BlockPos.containing(b.origin.add(0,0,6));
        if (age==129 || age==137 || age==145) {
            data.clearSkillCooldowns();
            data.setMana(700);
            b.vfx.clear();
            h.assertTrue(EmbeddedSwords.count(caster)==0,b.key()+" no previous swords");
            if (age==145) {
                if (b.ultimate==7) {
                    for (int x=-1;x<=1;x++) EmbeddedSwords.embedAt(caster,b.origin.add(x,0,8));
                    h.assertTrue(EmbeddedSwords.count(caster)==3,b.key()+" [precondition] 3 embedded swords for enhanced R-B");
                    BehaviorAssertions.castAndConfirm(h,caster,CharacterType.SLOT_R,"lingyuan",false,b.key()+" enhanced R-B");
                }
                return;
            }
            if (age==129) h.getLevel().setBlockAndUpdate(block,Blocks.STONE.defaultBlockState());
            else WindWallSystem.createWall(sulan,PlayerDataProvider.get(sulan),8,false);
            EmbeddedSwords.embedAt(caster,b.origin.add(0,0,9));
            BehaviorAssertions.castAndConfirm(h,caster,CharacterType.SLOT_W,"lingyuan",false,b.key()+" counter W");
        }
        if (age>=137 && age<=143) WindWallSystem.tick(sulan,PlayerDataProvider.get(sulan));
        if (age==135 || age==143) {
            var segments=b.vfx.stream().filter(v->v.variant()==3 && v.kind()==AbilityVfxGeometry.FLIGHT).toList();
            String barrier=age==135?"stone":"wind";
            h.assertTrue(!segments.isEmpty() && segments.size()<5 && Math.abs(segments.getLast().to().z-b.origin.z-(age==135?6.5:6.7))<.01
                    && EmbeddedSwords.count(caster)==0 && b.enemy.getHealth()==hp
                    && b.vfx.stream().noneMatch(v->v.variant()==3 && v.anchor()==b.enemy.getId()),
                    b.key()+" one intercepted, zero arrived or locked: "+barrier);
            System.out.printf(Locale.ROOT,"[LY-COUNTER] %s %s blocked=1 arrived=0 endZ=%.3f%n",
                    b.key(),barrier,segments.getLast().to().z-b.origin.z);
            if (age==135) h.getLevel().setBlockAndUpdate(block,Blocks.AIR.defaultBlockState());
            else WindWallSystem.clearFor(sulan.getUUID());
        }
        if (age==FINISH_TICK && b.ultimate==7) {
            long flights=b.vfx.stream().filter(v->v.variant()==7 && v.kind()==AbilityVfxGeometry.FLIGHT)
                    .map(AbilityVfxPayload::instance).distinct().count();
            long stun=b.vfx.stream().filter(v->v.variant()==7 && v.kind()==AbilityVfxGeometry.BURST
                    && v.anchor()==b.enemy.getId() && v.angle()==HeavenSwordSkill.STUN_TICKS).count();
            float damage=hp-b.enemy.getHealth();
            float flankDamage=BASE_HP-b.flank.getHealth();
            BehaviorAssertions.assertHealthLoss(h, b.enemy, hp, 436.8, 0.2, b.key() + " enhanced R-B main");
            BehaviorAssertions.assertHealthLoss(h, b.flank, BASE_HP, 436.8, 0.2, b.key() + " enhanced R-B widened 4.5b flank");
            h.assertTrue(damage > zeroSwordDmg + 90.0 && Math.abs(damage / zeroSwordDmg - 1.3) < 0.01,
                    b.key() + " enhanced 3-sword R-B must exceed 0-sword baseline by +30%: zero=" + zeroSwordDmg + " enhanced=" + damage);
            h.assertTrue(flights==3 && EmbeddedSwords.count(caster)==0
                    && stun==1 && PlayerDataProvider.get(b.enemy).getBuff("g1_stun")==16
                    && PlayerDataProvider.get(b.flank).getBuff("g1_stun")==16
                    && (data.getBuff(SwordResonanceSkill.READY_BUFF)>0)==(b.passive==1),
                    b.key()+" enhanced R-B flights="+flights+" stun="+stun+" damage="+damage+" flankDamage="+flankDamage);
            System.out.printf(Locale.ROOT,"[LY-ENHANCED] %s absorbed=%d damage=%.1f flank=%.1f stun=16%n",b.key(),flights,damage,flankDamage);
        }
    }

    private Vec3 arena(int idx) {
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 4) * 34, 76 + (idx / 4) * 18, 6));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -8; x <= 10; x++) {
            for (int z = -4; z <= 18; z++) {
                for (int y = -1; y <= 4; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, List<AbilityVfxPayload> vfxOut) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (vfxOut != null && packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload payload
                        && payload.owner() == p.getId() && payload.theme() == 5 && !payload.personal()) {
                    vfxOut.add(payload);
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(1);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(p, data);
        data.setModMaxHealth(BASE_HP);
        data.setModHealthInitialized(true);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(BASE_HP);
        p.setHealth(BASE_HP);
        data.setMana(700);
        p.getAttribute(ModAttributes.CRIT_CHANCE).removeModifiers();
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        p.setNoGravity(true);
        p.setPos(at);
        p.setOnGround(true);
        p.setYRot(0);
        p.setXRot(0);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        h.getLevel().addNewPlayer(p);
        actors.add(p);
        levelPlayers.add(p);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node("lingyuan", idx).getId(), 1);
        }
    }

    private static void aimGround(ServerPlayer p, double distance) {
        p.setYRot(0);
        p.setXRot((float) Math.toDegrees(Math.atan2(p.getEyeHeight(), distance)));
    }

    private static void basic(ServerPlayer actor, ServerPlayer target) {
        try {
            Field ticker = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("attackStrengthTicker");
            ticker.setAccessible(true);
            ticker.setInt(actor, 200);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        actor.setOnGround(true);
        actor.fallDistance = 0;
        actor.getRandom().setSeed(689L);
        target.damageCooldownTime = 0;
        actor.attack(target);
    }

    private void cleanup() {
        done = true;
        for (ServerPlayer p : actors) {
            WindWallSystem.clearFor(p.getUUID());
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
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
        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }
}
