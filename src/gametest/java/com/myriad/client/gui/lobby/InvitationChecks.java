package com.myriad.client.gui.lobby;

import com.myriad.client.ClientAssertions;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.AiLobbyActionPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

public final class InvitationChecks {
    private InvitationChecks() {}
    private static void presets(ClientAssertions h) {
        try {
            var dir = java.nio.file.Files.createTempDirectory("myriad-ai-plans");
            var path = dir.resolve("presets.json");
            try {
                var plans = new AiPlans(path);
                var defaults = com.myriad.game.lobby.AiLobbyConfig.defaults();
                var plan = new AiPlans.Plan("custom","manual",defaults.toJsonString());
                for(int i=0;i<10;i++) h.assertTrue(plans.change(i,plan),"preset slot " + i);
                h.assertTrue(!plans.change(10,plan) && new AiPlans(path).items().size()==10,"ten local slots");
                var pinned = new AiPlans.Plan("pinned","random",defaults.setSlotPinnedRole(1,"hanze").toJsonString());
                h.assertTrue(pinned.validated(true)!=null && pinned.validated(false)==null,"no multiplayer pinning");
                h.assertTrue(!plans.change(0,new AiPlans.Plan("bad","manual","{")),"reject malformed preset");
                h.assertTrue(plans.change(2,pinned) && plans.change(1,null)
                        && new AiPlans(path).items().get(1).equals(pinned),"replace and delete");
                java.nio.file.Files.writeString(path,"{\"version\":99}");
                var unknown = new AiPlans(path);
                h.assertTrue(unknown.damaged() && !unknown.change(0,plan)
                        && java.nio.file.Files.readString(path).equals("{\"version\":99}"),"preserve unknown versions");
            } finally {
                java.nio.file.Files.deleteIfExists(path);
                java.nio.file.Files.deleteIfExists(dir);
            }
        } catch(java.io.IOException ex) { throw new AssertionError(ex); }
    }
    public static void verify(ClientAssertions h) {
        presets(h);
        var state = new InvitationState();
        Object server = new Object(), other = new Object();
        state.observe(server, 1, 15, 0);
        h.assertTrue(state.actionable(10) == 0 && state.paint(20), "wait until painted");
        h.assertTrue(!state.paint(20) && state.actionable(20) == 1, "only one delivery");
        state.suspend();
        h.assertTrue(state.actionable(21) == 0 && !state.paint(22), "pause for a match");
        state.ignore(1);
        state.observe(server, 1, 14, 1000);
        h.assertTrue(!state.visible(1001) && state.actionable(1001) == 0, "ignore survives clock update");
        state.observe(server, 2, 15, 2000);
        h.assertTrue(state.actionable(2050) == 0 && state.join(server, 1, 2050) == 0, "old card or delayed guide");
        h.assertTrue(state.paint(2050) && state.left(3000) == 14, "real elapsed time");
        long id = state.join(server, 2, 3000);
        h.assertTrue(id > 0 && state.join(server, 2, 3001) == 0 && state.actionable(3001) == 0, "one pending join");
        h.assertTrue(state.refresh(5500) && !state.refresh(5600), "only one status refresh");
        h.assertTrue(!state.reply(server, 1, id) && !state.reply(other, 2, id), "reject unrelated receipts");
        state.observe(server, 2, 10, 16000);
        h.assertTrue(state.left(17000) == 9, "accept server extension");
        state.observe(server, 2, 10, 17500);
        h.assertTrue(state.left(26000) == 0 && state.actionable(26000) == 0, "duplicates cannot extend clock");
        state.observe(other, 2, 15, 30000);
        h.assertTrue(!state.reply(server, 2, id) && !state.pending() && state.paint(30000), "reconnect resets ownership");
        state.clear();
        h.assertTrue(!state.visible(30000) && state.join(other, 2, 30000) == 0, "disconnect revokes key");
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var action = new AiLobbyActionPayload("invite_join",2,"","",id);
            var reply = new LobbyNetworking.JoinResult(2,id,false,"stale_invite");
            AiLobbyActionPayload.CODEC.encode(buf,action);
            LobbyNetworking.JoinResult.CODEC.encode(buf,reply);
            h.assertTrue(AiLobbyActionPayload.CODEC.decode(buf).equals(action), "request identity");
            h.assertTrue(LobbyNetworking.JoinResult.CODEC.decode(buf).equals(reply) && !buf.isReadable(), "receipt identity");
        } finally { buf.release(); }
    }
}
