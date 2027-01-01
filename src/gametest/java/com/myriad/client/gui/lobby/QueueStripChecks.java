package com.myriad.client.gui.lobby;

import com.myriad.client.ClientAssertions;
import com.myriad.network.RoomProtocol.Prompt;
import java.util.List;

public final class QueueStripChecks {
    private QueueStripChecks() {}
    public static void verify(ClientAssertions h) {
        var previous=RoomClient.view;
        try {
            RoomClient.view=null;
            h.assertTrue(!RoomClient.member() && RoomClient.prompt()==null,"unacknowledged room");
            RoomClient.view=InvitationChecks.sample(false,List.of());
            h.assertTrue(!RoomClient.member(),"preview is not a seat");
            var outgoing=new Prompt(18,"SENT","Pilot",1,0,27);
            RoomClient.view=InvitationChecks.sample(true,List.of(outgoing));
            h.assertTrue(RoomClient.member() && outgoing.equals(RoomClient.prompt()),"sender can reopen pending request");
            h.assertTrue(RoomClient.prompt().seconds()==27,"reopening cannot reset the deadline");
            h.assertTrue(!RoomClient.seatLabel(0).equals(RoomClient.seatLabel(1)),"opposite seats name different teams");
            RoomClient.view=InvitationChecks.sample(true,List.of());
            h.assertTrue(RoomClient.member() && RoomClient.prompt()==null,"withdrawal preserves membership");
        } finally {
            RoomClient.view=previous;
        }
    }
}
