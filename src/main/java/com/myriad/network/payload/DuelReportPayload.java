package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record DuelReportPayload(String report) implements CustomPacketPayload {
    public static final Type<DuelReportPayload> TYPE = new Type<>(Identifier.parse("myriad:duel_report"));
    public static final StreamCodec<FriendlyByteBuf,DuelReportPayload> CODEC = StreamCodec.ofMember(
            (p,b) -> b.writeUtf(p.report, 16384), b -> new DuelReportPayload(b.readUtf(16384)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
