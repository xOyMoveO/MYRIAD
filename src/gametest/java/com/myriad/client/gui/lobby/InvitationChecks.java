package com.myriad.client.gui.lobby;

import com.myriad.client.ClientAssertions;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.network.RoomProtocol.*;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;

/** Local plans never persist the inviter, badges, human readiness or live request tokens. */
public final class InvitationChecks {
    private InvitationChecks() {}

    static View sample(boolean member, List<Prompt> prompts) {
        var host=new UUID(0,21);
        var bot=new Bot(AiDifficulty.HARD,"chixiao",new AiStatAssist(150,95,100,75));
        return new View(42,8,false,false,true,host,"Pilot",member,member,true,false,
                false,false,true,false,"","",List.of(
                    new Seat(host,"Pilot",null,true,0,false,25,false),
                    new Seat(null,"AI",bot,true,0,false,26,false)),prompts,List.of(),Bot.NORMAL,
                0,0,false,false,false,Control.NONE,List.of(),false,"",null);
    }

    public static void verify(ClientAssertions h) {
        var prompt=new Prompt(15,"MOVE","Pilot",0,1,25);
        var view=sample(true,List.of(prompt));
        var host=new com.mojang.authlib.GameProfile(view.owner(),"Pilot");
        var one=new com.mojang.authlib.GameProfile(new UUID(0,22),"Alpha");
        var two=new com.mojang.authlib.GameProfile(new UUID(0,23),"CallAlpha");
        var online=List.of(host,two,one);
        h.assertTrue(RoomPlayerPicker.matches(online,view,false," AlP ").equals(List.of(one,two)),
                "case-independent search ranks prefixes above substrings");
        h.assertTrue(RoomPlayerPicker.matches(online,view,false,"").equals(List.of(one,two))
                && RoomPlayerPicker.matches(online,view,true,"pil").equals(List.of(host)),
                "admin can target owner, invites exclude room members");
        h.assertTrue(RoomPlayerPicker.matches(online,view,true,"none").isEmpty(),"no unrelated completions");
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (var op:List.of(Op.ACCEPT,Op.DECLINE,Op.WITHDRAW,Op.INVITE_ALL,Op.REALMFALL,Op.DUEL_REMATCH)) {
                var action=new RoomRequest(17,view.room(),view.revision(),op,0,1,"15");
                RoomRequest.CODEC.encode(buf,action);
                h.assertTrue(RoomRequest.CODEC.decode(buf).equals(action) && !buf.isReadable(),"preserve request token "+op);
            }
            var state=new RoomState(81,17,"",view);
            RoomState.CODEC.encode(buf,state);
            h.assertTrue(state.equals(RoomState.CODEC.decode(buf)) && !buf.isReadable() && !view.realmfall()
                    && view.realmfallWorld().isEmpty(),
                    "complete room projection with default realmfall off and random world");
            var series=new UUID(7,8);
            var hostInvite=new Prompt(19,"DUEL_HOST","Alpha",0,0,30,one.id());
            var waiting=new View(0,0,false,false,true,null,"",false,false,true,false,
                    false,false,true,false,"","",List.of(),List.of(hostInvite),List.of(),null,
                    0,0,false,false,false,Control.NONE,List.of(),false,"",series);
            var appeal=new RoomState(83,0,"",waiting);
            RoomState.CODEC.encode(buf,appeal);
            var decoded=RoomState.CODEC.decode(buf);
            h.assertTrue(appeal.equals(decoded) && !buf.isReadable() && !decoded.view().member()
                    && series.equals(decoded.view().duelRematch()) && decoded.view().prompts().getFirst().duelInvitation()
                    && one.id().equals(decoded.view().prompts().getFirst().inviter()),
                    "private rematch invite carries the sender and result even with no room or owner");
            for (var world : List.of("sky_normal", "sky_strong")) {
                var specified=new View(42,9,false,false,true,view.owner(),"Pilot",true,true,true,false,
                        false,false,true,false,"","",view.seats(),view.prompts(),List.of(),Bot.NORMAL,
                        0,0,false,false,false,Control.NONE,List.of(),true,world,null);
                var specState=new RoomState(82,18,"",specified);
                RoomState.CODEC.encode(buf,specState);
                h.assertTrue(specState.equals(RoomState.CODEC.decode(buf)) && !buf.isReadable()
                        && specified.realmfall() && world.equals(specified.realmfallWorld()),
                        "room projection preserves realmfall enabled and specified variant "+world);
            }
        } finally { buf.release(); }

        try {
            var dir=Files.createTempDirectory("myriad-room-plans");
            var path=dir.resolve("slots.json");
            try {
                var slots=new RoomPresets(path);
                for (int i=0;i<3;i++) h.assertTrue(slots.save(i,view),"save room preset "+i);
                var reload=new RoomPresets(path);
                h.assertTrue(!reload.damaged() && reload.get(2).equals(Bot.NORMAL.encode()+";-;hard,chixiao,150,95,100,75"),
                        "separate income and XP, no human identity");
                Files.writeString(path,"{\"version\":99}");
                var damaged=new RoomPresets(path);
                h.assertTrue(damaged.damaged() && !damaged.save(0,view)
                        && Files.readString(path).equals("{\"version\":99}"),"preserve unreadable plans");
            } finally {
                Files.deleteIfExists(path);
                Files.deleteIfExists(dir);
            }
        } catch (java.io.IOException ex) { throw new AssertionError(ex); }
    }
}
