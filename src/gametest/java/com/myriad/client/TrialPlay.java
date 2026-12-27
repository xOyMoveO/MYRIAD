package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.SkillSystem;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.intro.Course.Step;
import com.myriad.game.intro.Trial;
import com.myriad.player.PlayerDataProvider;
import java.util.Set;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import static com.myriad.game.intro.Course.Step.*;

@SuppressWarnings("UnstableApiUsage")
final class TrialPlay {
    private final MinecraftServer server;
    private final ClientGameTestContext client;
    private TrialPlay(ClientGameTestContext client, MinecraftServer server) { this.server=server; this.client=client; }

    static void run(ClientGameTestContext client, MinecraftServer server) { new TrialPlay(client,server).thunder(); }

    private void perform(Consumer<ServerPlayer> action) {
        var result = server.submit(() -> action.accept(server.getPlayerList().getPlayers().getFirst()));
        client.waitFor(mc -> result.isDone(),100);
        result.join();
    }
    private void expect(Step step) {
        try { client.waitFor(mc -> Trial.view()!=null && Trial.view().step()==step,65); }
        catch (AssertionError error) {
            perform(p -> {
                for(var entity:p.level().getAllEntities()) if (entity instanceof net.minecraft.world.entity.LivingEntity living)
                    com.myriad.Myriad.LOGGER.info("[trial] {} {} health {}", living.getName().getString(),living.position(),
                            com.myriad.game.lane.LaneSystem.health(living));
                var d=PlayerDataProvider.get(p);
                com.myriad.Myriad.LOGGER.info("[trial] skills {} mana {} placement {}",d.getSkillLevels(),d.getMana(),d.getPlacementType());
            });
            throw new AssertionError("Expected "+step+", got "+Trial.view(),error); }
        com.myriad.Myriad.LOGGER.info("[trial] verified {}",step);
    }
    private void move(double z) {
        perform(p -> p.teleportTo(p.level(),.5,128,z,Set.of(),0,9,true));
        client.waitTicks(6);
    }
    private void thunder() {
        perform(p -> Trial.action(server,"restart"));
        expect(MOVE);
        move(10);
        expect(BASIC);
        client.waitTicks(25);
        perform(p -> {
            var data = PlayerDataProvider.get(p);
            if (data.skillLevel("g1_tianxing_n1")!=1 || data.skillLevel("g1_tianxing_n2")!=0)
                throw new AssertionError("Missing initial skills");
            if (!VanillaMeleeAttack.tryAuthoritativeMelee(p)) throw new AssertionError("Melee rejected "+p.position()+" "+p.getMainHandItem());
        });
        expect(LEARN);
        perform(p -> CharacterActions.upgradeSkill(p,"g1_tianxing_n2"));
        expect(CAST);
        perform(p -> SkillSystem.cast(p,1));
        expect(HIT);
        expect(POWER);
        perform(p -> Trial.action(server,"reset"));
        expect(POWER);
        perform(p -> {
            var data=PlayerDataProvider.get(p);
            if (!com.myriad.character.FirstGroupGrowth.buy(p,data,"strength")) throw new AssertionError("strength");
        });
        expect(BUY);
        perform(p -> {
            if (!com.myriad.game.arena.TacticalSupplySystem.buy(p,"mana_pill")) throw new AssertionError("buy failed");
        });
        expect(DRINK);
        perform(p -> SkillSystem.cast(p,1));
        client.waitTicks(10);
        perform(p -> {
            if (!com.myriad.game.arena.TacticalSupplySystem.consumeBeltSlot(p,0)) throw new AssertionError("drink failed");
        });
        expect(GATHER);
        move(17);
        perform(p -> {
            if (!com.myriad.game.signal.TeamSignals.request(p, new com.myriad.network.payload.TeamSignalRequest(2,
                    new net.minecraft.world.phys.Vec3(2.5,130,24.5)))) throw new AssertionError("signal");
        });
        expect(ARRIVE);
        client.waitTicks(46);
        expect(ULT);
        move(28);
        perform(p -> {
            p.setXRot(15);
            SkillSystem.cast(p,3);
            if (PlayerDataProvider.get(p).getPlacementType()!=0) com.myriad.character.ability.AbilityRuntime.confirm(p);
        });
        expect(TOWER);
        siege(51,TOWER);
        expect(CORE);
        siege(68,CORE);
        expect(DONE);
        client.waitForScreen(com.myriad.client.intro.TrialScreen.class);
        if ("1".equals(System.getenv("MYRIAD_TRIAL_CAPTURE")))
            System.out.println("[trial] "+client.takeScreenshot("trial-done"));
        client.runOnClient(mc -> mc.gui.screen().onClose());
    }

    private void siege(double z, Step step) {
        // Give the escort wave time to reach each ring. Rushing straight into focus fire can kill the pupil.
        client.waitTicks(step==TOWER ? 75 : 55);
        move(z);
        for (int i=0;i<9 && Trial.view().step()==step;i++) {
            client.waitTicks(24);
            perform(p -> VanillaMeleeAttack.tryAuthoritativeMelee(p));
        }
    }
}
