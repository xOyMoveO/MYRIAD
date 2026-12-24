package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.PlayerDataProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.phys.Vec3;

/** Opt-in W, break stealth with Q, then dash. One real cast per camera. */
final class NightVfxCapture {
    private static final Vec3 START = new Vec3(.5,65,10.5);
    private static final Path OUT = Path.of("../build/night-frames");

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        try {
            Files.createDirectories(OUT);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        var server=world.getServer();
        server.runOnServer(s -> {
            var p=s.getPlayerList().getPlayers().getFirst();
            ModState.setEnabled(true,s);
            if(!TrainingGround.enter(p))throw new AssertionError("Training unavailable");
            CharacterActions.chooseCharacter(p,CharacterType.YINGXIAO);
            p.getInventory().setSelectedSlot(0);
            var data=PlayerDataProvider.get(p);
            data.setLevel(20);
            data.refundAllSkillPointsForTraining();
            for(int node:new int[]{0,2,3,4})data.setSkillLevel(FirstGroupSkills.node("yingxiao",node).getId(),1);
            PlayerDataProvider.syncToClient(p);
        });
        client.waitFor(mc -> mc.player!=null && "yingxiao".equals(ClientDataHolder.characterId()));
        var camera=client.computeOnClient(mc -> mc.options.getCameraType());
        boolean hidden=client.computeOnClient(mc -> mc.gui.hud.isHidden());
        var done=new AtomicInteger();
        int expected=0;
        try {
            client.runOnClient(mc -> {
                mc.setScreenAndShow(null);
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if(!hidden)mc.gui.hud.toggle();
            });
            for(Vec3 eye:new Vec3[]{START.add(1,1.55,5.4),START.add(4.2,1.45,2),START.add(2,4.8,3)}){
                server.runOnServer(s -> {
                    var p=s.getPlayerList().getPlayers().getFirst();
                    AbilityRuntime.clear(p);
                    var data=PlayerDataProvider.get(p);
                    data.setMana(700);
                    for(int node:new int[]{2,3,4})data.setCooldown(FirstGroupSkills.node("yingxiao",node).getId(),0);
                    p.connection.teleport(START.x,START.y,START.z,0,5);
                });
                client.waitTicks(8);
                var look=START.add(0,.94,1.55).subtract(eye);
                var shot=new TrainingCamera.View(eye,(float)Math.toDegrees(Math.atan2(-look.x,look.z)),
                        (float)-Math.toDegrees(Math.asin(look.y/look.length())));
                client.runOnClient(mc -> TrainingCamera.view=shot);
                for(int tick=0;tick<38;tick++){
                    int slot=switch(tick){case 0->1;case 10->0;case 24->2;default->-1;};
                    if(slot>=0)server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(),slot));
                    client.waitTicks(1);
                    var path=OUT.resolve("night-%03d.png".formatted(expected++));
                    client.runOnClient(mc -> TrainingCamera.capture(mc,.5f,path,done));
                }
            }
            int frames=expected;
            client.waitFor(mc -> done.get()==frames);
            System.out.println("[MYRIAD-NIGHT-FRAMES] "+frames);
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view=null;
                mc.options.setCameraType(camera);
                if(mc.gui.hud.isHidden()!=hidden)mc.gui.hud.toggle();
            });
            server.runOnServer(s -> AbilityRuntime.clear(s.getPlayerList().getPlayers().getFirst()));
        }
    }
}
