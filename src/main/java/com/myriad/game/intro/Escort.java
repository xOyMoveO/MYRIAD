package com.myriad.game.intro;

import static com.myriad.game.intro.Exercise.intro;
import com.mojang.authlib.GameProfile;
import com.myriad.character.CharacterActions;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.Faction;
import com.myriad.game.ai.*;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignals;
import com.myriad.player.*;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.intro.Island.*;

/** Clientless actors with a short authored route. No match seats or autonomous queue. */
final class Escort {
    private final ServerPlayer student;
    final AiHeroPlayer ally;
    AiHeroPlayer enemy, second;
    void patients() {
        ally.snapTo(.5,Y,16.5,180,0);
        ally.setHealth(ally.getMaxHealth()*.48f);
        second=spawn(true,at(4,15));
        second.setAiDisplayName(intro("scout"));
    }
    void attend() {
        move(ally,at(0,16),.4);
        if (second!=null) move(second,at(4,15),.4);
    }

    void depart() {
        if (second!=null) { discard(second); second=null; }
    }
    private long lastSignal, accepted;
    private int warnings;

    Escort(ServerPlayer student) {
        this.student=student;
        ally=spawn(true,at(-6,17));
        for (var signal : TeamSignals.activeSignalsFor(Faction.GUARDIAN,student.level()))
            lastSignal=Math.max(lastSignal,signal.serial());
    }

    AiHeroPlayer spawn(boolean friendly,Vec3 pos) {
        var level=student.level();
        var ai=new AiHeroPlayer(level.getServer(),level,new GameProfile(UUID.randomUUID(),friendly?"StarGuard":"StarRival"),
                UUID.randomUUID(),friendly?1:2,friendly?intro("warden"):intro("trial_rival"));
        ai.setPos(pos);
        student.connection.send(AiMatchRuntime.createUnlistedPlayerInfoPacket(List.of(ai)));
        level.addNewPlayer(ai);
        ai.aiConnection().resetPosition();
        ai.setGameMode(GameType.ADVENTURE);
        PlayerLifecycleSystem.resetForHostSession(ai);
        var data=PlayerDataProvider.get(ai);
        data.setFaction(friendly?Faction.GUARDIAN:Faction.DESTRUCTION);
        data.setCharacterId(friendly?"chixiao":"yingxiao");
        CharacterActions.applyChosenCharacter(ai,data);
        return ai;
    }

    void move(AiHeroPlayer ai,Vec3 dest,double stop) {
        move(ai,dest,stop,false);
    }

    void move(AiHeroPlayer ai,Vec3 dest,double stop,boolean sprint) {
        var diff=dest.subtract(ai.position());
        float yaw=(float)Math.toDegrees(Math.atan2(-diff.x,diff.z));
        long now=student.level().getGameTime();
        ai.motion().submitAim(yaw,8,28,now);
        var input=diff.horizontalDistance()>stop ? new AiMotionController.MoveInput(1,0,false,sprint && diff.horizontalDistance()>3,false)
                : AiMotionController.MoveInput.NONE;
        ai.motion().submitNavigation(input,yaw,now);
        ai.tickAuthoritative(now);
    }

    boolean ordered() {
        for (var s : TeamSignals.activeSignalsFor(Faction.GUARDIAN,student.level())) {
            if (s.serial()<=lastSignal || s.kind()!=TeamSignalKind.GATHER.ordinal()
                    || !s.sender().equals(student.getUUID()) || s.position().distanceToSqr(at(2,FLAG))>25) continue;
            lastSignal=s.serial();
            accepted=student.level().getGameTime();
            return true;
        }
        return false;
    }

    boolean arrive() {
        Vec3 dest=at(-1,FLAG);
        move(ally,dest,.6);
        return ally.position().distanceToSqr(dest)<3;
    }
    boolean stuck() { return student.level().getGameTime()-accepted>140; }

    void fight(boolean advancing) {
        if (!advancing && enemy==null) enemy=spawn(false,at(0,FRONT));
        move(ally,advancing ? at(-2,Math.clamp(student.getZ()+1,FRONT,CORE-3)) : at(-2,FRONT-2),.8);
        if (enemy==null) return;
        move(enemy,student.position(),100);
        if (enemy.distanceToSqr(student)<64) {
            warnings++;
            if (warnings%100==1) student.sendSystemMessage(net.minecraft.network.chat.Component.literal(intro("incoming_dash_sidestep")),true);
            if (warnings%100>=23 && warnings%100<=37) {
                var d=student.position().subtract(enemy.position()).multiply(1,0,1);
                if (d.length()>2) enemy.motion().submitMove(new AiMotionController.MoveInput(1,0,false,false,false),
                        student.level().getGameTime()+1);
                else VanillaMeleeAttack.tryAuthoritativeMelee(enemy);
            }
            if (warnings%45==0 && enemy.getHealth()>enemy.getMaxHealth()*.6) VanillaMeleeAttack.tryAuthoritativeMelee(ally);
        }
    }

    void removeEnemy() { discard(enemy); enemy=null; }
    void close() { removeEnemy(); depart(); discard(ally); }

    private void discard(AiHeroPlayer ai) {
        if (ai==null) return;
        PlayerLifecycleSystem.clearMatchPlayerState(ai);
        ai.discardEphemeralResources();
        if (!ai.isRemoved()) ai.level().removePlayerImmediately(ai,Entity.RemovalReason.DISCARDED);
        if (student.connection!=null) student.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(ai.getUUID())));
    }
}
