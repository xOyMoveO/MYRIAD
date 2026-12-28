package com.myriad.network.payload;

import com.myriad.Myriad;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Only the recipient's party and own match offer are sent. No private draft choices. */
public record PartyStatePayload(List<Member> members, String inviter, long invitation,
        long offer, int seconds, int accepted, boolean confirmed, boolean waitingForFit,
        UUID inviterId, int inviteSeconds, int inviteSize, int acceptedMask, long endedOffer, String endReason) implements CustomPacketPayload {
    public record Member(UUID id, String name, String showcase, boolean leader, boolean ready) {}
    public static final PartyStatePayload EMPTY = new PartyStatePayload(List.of(), "", 0, 0, -1, 0, false, false, new UUID(0,0),0,0,0,0,"");
    public static final Type<PartyStatePayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "party_state"));
    public static final StreamCodec<FriendlyByteBuf, PartyStatePayload> CODEC =
            StreamCodec.ofMember(PartyStatePayload::write, PartyStatePayload::read);

    public PartyStatePayload withoutInvitation() {
        return new PartyStatePayload(members,"",0,offer,seconds,accepted,confirmed,waitingForFit,EMPTY.inviterId,0,0,acceptedMask,endedOffer,endReason);
    }

    private void write(FriendlyByteBuf b) {
        b.writeVarInt(members.size());
        for (var m : members) {
            b.writeUUID(m.id());
            b.writeUtf(m.name(), 64);
            b.writeUtf(m.showcase(), 32);
            b.writeBoolean(m.leader());
            b.writeBoolean(m.ready());
        }
        b.writeUtf(inviter, 64);
        b.writeLong(invitation);
        b.writeLong(offer);
        b.writeVarInt(seconds);
        b.writeVarInt(accepted);
        b.writeBoolean(confirmed);
        b.writeBoolean(waitingForFit);
        b.writeUUID(inviterId);
        b.writeVarInt(inviteSeconds);
        b.writeVarInt(inviteSize);
        b.writeVarInt(acceptedMask);
        b.writeLong(endedOffer);
        b.writeUtf(endReason,16);
    }

    private static PartyStatePayload read(FriendlyByteBuf b) {
        int count = b.readVarInt();
        if (count < 0 || count > 5) throw new IllegalArgumentException("Invalid party size");
        var members = new ArrayList<Member>(count);
        for (int i = 0; i < count; i++)
            members.add(new Member(b.readUUID(), b.readUtf(64), b.readUtf(32), b.readBoolean(), b.readBoolean()));
        return new PartyStatePayload(List.copyOf(members), b.readUtf(64), b.readLong(), b.readLong(), b.readVarInt(),
                b.readVarInt(), b.readBoolean(), b.readBoolean(),b.readUUID(),b.readVarInt(),b.readVarInt(),
                b.readVarInt(),b.readLong(),b.readUtf(16));
    }
    @Override public Type<PartyStatePayload> type() { return TYPE; }
}
