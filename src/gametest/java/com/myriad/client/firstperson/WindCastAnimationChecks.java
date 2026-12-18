package com.myriad.client.firstperson;

import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.sulan.SulanAudio;
import com.myriad.character.skills.sulan.WindCastAnimation;
import com.myriad.character.skills.sulan.WindComboBladeSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.character.skills.sulan.WindWalkingBladeSkill;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.skills.sulan.WindCastAnimation.*;

public final class WindCastAnimationChecks {
    private record Actor(ServerPlayer player, List<AbilityVfxPayload> packets) {
        List<AbilityVfxPayload> cues(int index, int signal) {
            return packets.stream().filter(p -> p.owner() == player.getId()
                    && cue(p) && p.variant() == index && p.angle() == signal).toList();
        }
        List<AbilityVfxPayload> cuesFrom(ServerPlayer source, int index, int signal) {
            return packets.stream().filter(p -> p.owner() == source.getId()
                    && cue(p) && p.variant() == index && p.angle() == signal).toList();
        }
        void cast(int index) {
            var skill = FirstGroupSkills.node("sulan", index);
            skill.release(AbilityRuntime.context(player, skill));
        }
        void tick() {
            if (AbilityRuntime.moving(player)) player.setPos(player.position().add(player.getDeltaMovement()));
            AbilityRuntime.tick(player);
        }
        void clear() {
            AbilityRuntime.clear(player);
            player.level().players().remove(player);
            player.discard();
        }
    }

    private WindCastAnimationChecks() {}

    public static void run(GameTestHelper h) {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        WindHandChecks.verify(h);
        start(h);
        h.runAfterDelay(36, h::succeed);
    }

    public static void start(GameTestHelper h) {
        var throwsAndSpells = actor(h, 148, 0, 0);
        var visibleObserver = actor(h, 148, 4, 0);
        var wallObserver = actor(h, 148, -5, 0);
        var thrust = actor(h, 163, 0, 0);
        var run = actor(h, 178, 0, 0);
        var cancelled = actor(h, 193, 0, 0);
        var blocked = actor(h, 208, 0, 0);
        var slowed = actor(h, 218, 0, 0);
        // first_group runs FenjueLeapChecks concurrently. Its downhill landing target
        // sits at (8.5, 246.025, 8.2), directly in the old outbound blade's path.
        var boomerangBoosted = actor(h, 232, -6, 0);
        var boomerangBlocked = actor(h, 246, -6, 0);
        var actors = List.of(throwsAndSpells, visibleObserver, wallObserver, thrust, run, cancelled,
                blocked, slowed, boomerangBoosted, boomerangBlocked);

        var pig = h.spawn(EntityTypes.PIG, new BlockPos(8, 148, 8));
        pig.setPos(throwsAndSpells.player.position().add(0, .7, 4));
        pig.setNoGravity(true);
        pig.setNoAi(true);

        List<BlockPos> placed = new ArrayList<>();
        List<BlockState> saved = new ArrayList<>();
        Runnable restoreBlocks = () -> {
            for (int i = 0; i < placed.size(); i++) {
                h.getLevel().setBlockAndUpdate(placed.get(i), saved.get(i));
            }
        };
        java.util.function.Consumer<BlockPos> setStone = pos -> {
            placed.add(pos);
            saved.add(h.getLevel().getBlockState(pos));
            h.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        };

        // Block obstacle for blocked Q dash
        setStone.accept(BlockPos.containing(blocked.player.position().add(0, .5, 1)));
        // Solid 3x3 occlusion wall between throwsAndSpells (dx=0) and wallObserver (dx=-5)
        BlockPos wallBase = BlockPos.containing(throwsAndSpells.player.position().add(-2, 0, 0));
        for (int dy = 0; dy <= 2; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                setStone.accept(wallBase.offset(0, dy, dz));
            }
        }
        // Solid wall placed behind boomerangBlocked's turnaround so return is blocked after bounce?
        // Place solid wall at z=+4 on outbound bounce, then place wall at z=+2 after turn to intercept return.
        BlockPos bounceWall = BlockPos.containing(boomerangBlocked.player.position().add(0, 1, 5));
        BlockPos returnWall = BlockPos.containing(boomerangBlocked.player.position().add(0, 1, 2));
        setStone.accept(bounceWall);

        Runnable clear = () -> {
            actors.forEach(Actor::clear);
            pig.discard();
            restoreBlocks.run();
        };

        try {
            throwsAndSpells.cast(3);
            throwsAndSpells.cast(4);
            throwsAndSpells.cast(5);
            throwsAndSpells.cast(7);
            WindEyes.spawnAt(run.player, run.player.position().add(0, 0, 8));
            WindEyes.spawnAt(cancelled.player, cancelled.player.position().add(0, 0, 8));
            WindEyes.spawnAt(slowed.player, slowed.player.position().add(0, 0, 8));
            // Borrowed-wind eye on return path of boomerangBoosted
            WindEyes.spawnAt(boomerangBoosted.player, boomerangBoosted.player.position().add(0, 0, 6));
            ActionTime.apply(slowed.player.getUUID(), slowed.player.getUUID(), "wind_cast_animation", .5, h.getLevel().getGameTime() + 50);
            thrust.cast(2);
            run.cast(6);
            cancelled.cast(6);
            blocked.cast(2);
            slowed.cast(6);
            boomerangBoosted.cast(5);
            boomerangBlocked.cast(5);
        } catch (Throwable error) {
            clear.run();
            throw error;
        }
        boolean[] done = {false};

        for (int i = 1; i <= 35; i++) {
            int elapsed = i;
            h.runAfterDelay(i, () -> {
                if (done[0]) return;
                try {
                    actors.forEach(Actor::tick);
                    if (elapsed == 5) {
                        AbilityRuntime.tick(run.player);
                        AbilityRuntime.tick(slowed.player);
                    }
                    if (elapsed == 4) {
                        AbilityRuntime.cancel(cancelled.player);
                    }
                    if (elapsed == 4) {
                        // Drop solid wall between turnaround (z~4.5) and caster (z=0) to intercept the returning blade
                        setStone.accept(returnWall);
                    }
                    if (elapsed == 35) {
                        for (int index : new int[]{3, 4, 5, 7}) {
                            h.assertTrue(throwsAndSpells.cues(index, CAST).size() == 1,
                                    "One release cue for branch " + index);
                        }
                        var returnFrames = throwsAndSpells.packets.stream().filter(p -> p.owner() == throwsAndSpells.player.getId()
                                && p.variant() == 5 && p.kind() == AbilityVfxGeometry.FLIGHT && p.angle() == 180).count();
                        h.assertTrue(returnFrames > 0, "Return flight exists and does not cast again");

                        // Owner cues stay personal=true and emit zero world mesh geometry.
                        h.assertTrue(actors.stream().flatMap(a -> a.packets.stream())
                                        .filter(p -> p.owner() == throwsAndSpells.player.getId() && WindCastAnimation.cue(p))
                                        .allMatch(p -> p.valid() && AbilityVfxGeometry.build(p, 1, false).isEmpty()),
                                "WindCastAnimation cues stay wire-valid and emit zero stray world geometry");
                        h.assertTrue(throwsAndSpells.packets.stream()
                                        .filter(p -> p.owner() == throwsAndSpells.player.getId() && WindCastAnimation.cue(p))
                                        .allMatch(AbilityVfxPayload::personal),
                                "Owner continues to receive personal=true pose cues");

                        // Observer visibility & solid-wall occlusion checks!
                        for (int index : new int[]{3, 4, 5, 7}) {
                            var seen = visibleObserver.cuesFrom(throwsAndSpells.player, index, CAST);
                            h.assertTrue(seen.size() == 1 && !seen.getFirst().personal(),
                                    "Unobstructed observer receives non-personal pose cue for branch " + index);
                            var occluded = wallObserver.cuesFrom(throwsAndSpells.player, index, CAST);
                            h.assertTrue(occluded.isEmpty(),
                                    "Observer behind solid wall must NOT receive pose cue (no through-wall leak) for branch " + index);
                        }

                        // Boomerang lifecycle split: boosted catch vs solid-wall dissipate!
                        var boostHolds = boomerangBoosted.cues(5, BOOMERANG_HOLD);
                        h.assertTrue(boostHolds.stream().anyMatch(p -> p.radius() >= 1.5f),
                                "Boomerang sweeping a friendly Wind Eye emits borrowed-wind BOOMERANG_HOLD (radius=2)");
                        h.assertTrue(boomerangBoosted.cues(5, BOOMERANG_CATCH).size() == 1
                                        && boomerangBoosted.cues(5, BOOMERANG_DISSIPATE).isEmpty(),
                                "Clean boomerang return emits one BOOMERANG_CATCH and zero dissipate cues");

                        h.assertTrue(boomerangBlocked.cues(5, BOOMERANG_DISSIPATE).size() == 1
                                        && boomerangBlocked.cues(5, BOOMERANG_CATCH).isEmpty(),
                                "Wall-intercepted returning boomerang emits BOOMERANG_DISSIPATE and never fakes BOOMERANG_CATCH");

                        verifyMotion(h, thrust, 2);
                        verifyMotion(h, run, 6);
                        h.assertTrue(run.cues(6, DASH_STOP).getFirst().radius() >= 0.5f,
                                "Planned final-eye R-A finish tags DASH_STOP with final-eye flag (stage=1)");

                        long windupTick = run.cues(6, WINDUP).getFirst().started();
                        long dashTick = run.cues(6, DASH_START).getFirst().started();
                        h.assertTrue(dashTick - windupTick == 8,
                                "Eight actual channel ticks precede the long dash: windup=" + windupTick + " dash=" + dashTick);
                        long slowedElapsed = slowed.cues(6, DASH_START).getFirst().started() - slowed.cues(6, WINDUP).getFirst().started();
                        h.assertTrue(slowedElapsed == 16, "Eight action ticks take sixteen real ticks at half rate: " + slowedElapsed);
                        System.out.printf("MYRIAD_ROSTER_112 {\"scenario\":\"sulan.windup_timeline\",\"windupRealTick\":%d,\"dashRealTick\":%d,\"actionTicks\":8,\"halfRateElapsed\":%d}%n",
                                windupTick, dashTick, slowedElapsed);
                        h.assertTrue(cancelled.cues(6, CANCEL).size() == 1 && cancelled.cues(6, DASH_START).isEmpty(),
                                "Interrupted windup releases the pose without a launch");
                        h.assertTrue(blocked.cues(2, CANCEL).size() == 1 && blocked.cues(2, DASH_START).isEmpty()
                                        && blocked.cues(2, DASH_STOP).isEmpty(),
                                "Blocked first step has no fake launch or finish pose");

                        // Basic contact + empowered PA / PB basic swing & contact receipt checks!
                        throwsAndSpells.player.setItemInHand(InteractionHand.MAIN_HAND, ModItems.FENGREN.get().getDefaultInstance());
                        var d = PlayerDataProvider.get(throwsAndSpells.player);
                        d.setBuff(WindWalkingBladeSkill.READY_BUFF, 0);
                        d.setBuff(WindComboBladeSkill.READY_BUFF, 0);
                        int beforeContacts = (int) throwsAndSpells.packets.stream().filter(WindCastAnimation::basicContact).count();
                        SulanAudio.swing(throwsAndSpells.player);
                        SulanAudio.onBasicHit(throwsAndSpells.player, pig);
                        int afterNormal = (int) throwsAndSpells.packets.stream().filter(WindCastAnimation::basicContact).count();
                        h.assertTrue(afterNormal == beforeContacts + 1,
                                "Confirmed normal Sulan basic hit emits one owner-only BASIC_CONTACT receipt");
                        h.assertTrue(!visibleObserver.cuesFrom(throwsAndSpells.player, 0, BASIC_SWING).isEmpty()
                                        && wallObserver.cuesFrom(throwsAndSpells.player, 0, BASIC_SWING).isEmpty(),
                                "Normal BASIC_SWING syncs to visible observers and never leaks behind solid walls");

                        d.setBuff(WindWalkingBladeSkill.READY_BUFF, 1);
                        SulanAudio.swing(throwsAndSpells.player);
                        SulanAudio.onBasicHit(throwsAndSpells.player, pig);
                        h.assertTrue(!throwsAndSpells.cues(1, BASIC_SWING).isEmpty()
                                        && !visibleObserver.cuesFrom(throwsAndSpells.player, 1, BASIC_SWING).isEmpty(),
                                "PA empowered basic swing syncs variant=1 to owner and visible observer");
                        var lastContact = throwsAndSpells.packets.stream().filter(WindCastAnimation::basicContact).reduce((a, b) -> b).orElseThrow();
                        h.assertTrue(lastContact.radius() > 1.25f && lastContact.radius() < 1.45f,
                                "PA empowered basic contact carries distinct radius (~1.35)");

                        d.setBuff(WindComboBladeSkill.READY_BUFF, 30);
                        SulanAudio.swing(throwsAndSpells.player);
                        SulanAudio.onBasicHit(throwsAndSpells.player, pig);
                        h.assertTrue(!throwsAndSpells.cues(2, BASIC_SWING).isEmpty()
                                        && !visibleObserver.cuesFrom(throwsAndSpells.player, 2, BASIC_SWING).isEmpty(),
                                "PB empowered basic swing syncs variant=2 to owner and visible observer");
                        var pbContact = throwsAndSpells.packets.stream().filter(WindCastAnimation::basicContact).reduce((a, b) -> b).orElseThrow();
                        h.assertTrue(pbContact.radius() > 1.45f,
                                "PB empowered basic contact carries distinct radius (~1.55)");

                        done[0] = true;
                        clear.run();
                        System.out.println("[MYRIAD-WIND-CAST] PASS: personal+observer cues with solid-wall occlusion, boomerang boost/catch/dissipate, PA/PB basic swing & contact, R-A final-eye flag, slowed windup & cancel");
                    }
                } catch (Throwable error) {
                    done[0] = true;
                    clear.run();
                    throw error;
                }
            });
        }
    }

    private static void verifyMotion(GameTestHelper h, Actor actor, int index) {
        var starts = actor.cues(index, DASH_START);
        var stops = actor.cues(index, DASH_STOP);
        h.assertTrue(starts.size() == 1 && stops.size() == 1 && !actor.cues(index, DASH_HOLD).isEmpty(),
                "One start and one stop accompany the actual dash");
        h.assertTrue(stops.getFirst().started() > starts.getFirst().started()
                        && stops.getFirst().from().distanceTo(starts.getFirst().from()) > 3,
                "Finish is sent after real movement, from its end position");
        h.assertTrue(actor.packets.stream().anyMatch(p -> p.owner() == actor.player.getId()
                        && p.variant() == index && p.kind() == AbilityVfxGeometry.BURST
                        && p.started() == stops.getFirst().started()),
                "Finish pose and impact share the same tick");
    }

    private static Actor actor(GameTestHelper h, int y, int dx, int dz) {
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        var packets = new ArrayList<AbilityVfxPayload>();
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload v) {
                    packets.add(v);
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setNoGravity(true);
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(8 + dx, y, 8 + dz))));
        p.setYRot(0);
        p.setXRot(0);
        PlayerDataProvider.get(p).setCharacterId("sulan");
        p.level().players().add(p);
        return new Actor(p, packets);
    }
}
