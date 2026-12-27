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
        catch (AssertionError error) { throw new AssertionError("Expected "+step+", got "+Trial.view(),error); }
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
        expect(DONE);
        perform(p -> Trial.action(server,"reset"));
        expect(DONE);
    }
}
