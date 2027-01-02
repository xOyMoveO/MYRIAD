package com.myriad.network.payload;

import com.myriad.game.realm.SkyAccess;
import com.myriad.game.realm.SkyEncounter.Attack;
import com.myriad.game.realm.SkyEncounter.Phase;
import com.myriad.game.realm.SkyEncounter.Site;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Public objective and the recipient's own interaction. Only sent inside an authorized RealmFramePayload. */
public record SkyBattlePayload(UUID session, long tick, Phase phase, int west, int east, int north,
        int health, Action action, int progress, int attack, int impact, int site, int remaining, int power,
        boolean cherry, int stones, int lit, boolean opened, boolean restored, boolean carrier, boolean friendly,
        int antiAir, int carrierId, int awakening, SkyAccess access, long restoredAt,
        int seals, long visitUntil, int permits, long windUntil) {
    public enum Action {
        NONE, WEST, EAST, NORTH, WARDEN, CLAIM, CANCEL, SPRING, FORGE, MID, COUNTER, RISE, GLIDE, FOLD,
        STONE, ENTER, EXIT, RESTART, TRANSFER, ASCEND, DESCEND, REROUTE, JAM, STATUE, CHART, UPWIND, RELIC, WELL, DOCK_LIFT
    }

    public SkyBattlePayload(UUID session, long tick, Phase phase, int west, int east, int north,
            int health, Action action, int progress, int attack, int impact, int site, int remaining, int power) {
        this(session,tick,phase,west,east,north,health,action,progress,attack,impact,site,remaining,power,
                false,0,0,false,false,false,false,0,-1,0,SkyAccess.TEMPLE,0,0,0,0,0);
    }

    public SkyBattlePayload(UUID session, long tick, Phase phase, int west, int east, int north,
            int health, Action action, int progress, int attack, int impact, int site, int remaining, int power,
            boolean cherry, int stones, int lit, boolean opened, boolean restored, boolean carrier, boolean friendly) {
        this(session,tick,phase,west,east,north,health,action,progress,attack,impact,site,remaining,power,
                cherry,stones,lit,opened,restored,carrier,friendly,0,-1,0,SkyAccess.TEMPLE,0,0,0,0,0);
    }

    public SkyBattlePayload(UUID session, long tick, Phase phase, int west, int east, int north,
            int health, Action action, int progress, int attack, int impact, int site, int remaining, int power,
            boolean cherry, int stones, int lit, boolean opened, boolean restored, boolean carrier, boolean friendly,
            int antiAir) {
        this(session,tick,phase,west,east,north,health,action,progress,attack,impact,site,remaining,power,
                cherry,stones,lit,opened,restored,carrier,friendly,antiAir,-1,0,SkyAccess.TEMPLE,0,0,0,0,0);
    }

    public SkyBattlePayload(UUID session, long tick, Phase phase, int west, int east, int north,
            int health, Action action, int progress, int attack, int impact, int site, int remaining, int power,
            boolean cherry, int stones, int lit, boolean opened, boolean restored, boolean carrier, boolean friendly,
            int antiAir, int carrierId) {
        this(session,tick,phase,west,east,north,health,action,progress,attack,impact,site,remaining,power,
                cherry,stones,lit,opened,restored,carrier,friendly,antiAir,carrierId,0,SkyAccess.TEMPLE,0,0,0,0,0);
    }

    public SkyBattlePayload {
        if ((permits&~7)!=0 || windUntil<0 || access==null || restoredAt<0 || restoredAt>tick || !restored && restoredAt!=0
                || (seals&~15)!=0 || visitUntil<0 || visitUntil==0 && seals!=0
                || tick<0 || attack < -1 || attack>=Attack.values().length || site < -1 || site>=Site.values().length
                || site<0 && (phase==Phase.WARNING || phase==Phase.FORTRESS)
                || west<0 || west>3 || east<0 || east>3 || north<0 || north>3
                || health<0 || health>127 || power<0 || power>127 || progress<0 || progress>60
                || remaining<0 || impact < -1 || impact>127 || (stones&~15)!=0 || (lit&~15)!=0
                || antiAir<0 || antiAir>127 || carrierId < -1 || (awakening & ~0x01ffffff) != 0)
            throw new IllegalArgumentException("Invalid sky objective");
    }

    public SkyBattlePayload at(long time, int progress, int impact, int remaining) {
        return new SkyBattlePayload(session,time,phase,west,east,north,health,action,progress,attack,impact,site,
                remaining,power,cherry,stones,lit,opened,restored,carrier,friendly,antiAir,carrierId,awakening,access,restoredAt,seals,visitUntil,permits,windUntil);
    }

    public static final StreamCodec<FriendlyByteBuf,SkyBattlePayload> CODEC = StreamCodec.ofMember((s,b)->{
        b.writeUUID(s.session);
        b.writeVarLong(s.tick);
        b.writeEnum(s.phase);
        b.writeByte(s.west).writeByte(s.east).writeByte(s.north).writeByte(s.health);
        b.writeEnum(s.action);
        b.writeByte(s.progress).writeByte(s.attack).writeByte(s.impact).writeByte(s.site);
        b.writeVarInt(s.remaining);
        b.writeByte(s.power);
        b.writeBoolean(s.cherry);
        b.writeByte(s.stones).writeByte(s.lit);
        b.writeBoolean(s.opened).writeBoolean(s.restored).writeBoolean(s.carrier).writeBoolean(s.friendly);
        b.writeByte(s.antiAir);
        b.writeVarInt(s.carrierId);
        b.writeVarInt(s.awakening);
        b.writeEnum(s.access);
        b.writeVarLong(s.restoredAt);
        b.writeByte(s.seals);
        b.writeVarLong(s.visitUntil);
        b.writeByte(s.permits);
        b.writeVarLong(s.windUntil);
    }, b -> new SkyBattlePayload(b.readUUID(),b.readVarLong(),b.readEnum(Phase.class),
            b.readByte(),b.readByte(),b.readByte(),b.readByte(),b.readEnum(Action.class),
            b.readByte(),b.readByte(),b.readByte(),b.readByte(),b.readVarInt(),b.readByte(),
            b.readBoolean(),b.readByte(),b.readByte(),b.readBoolean(),b.readBoolean(),b.readBoolean(),b.readBoolean(),
            b.readUnsignedByte(),b.readVarInt(),b.readVarInt(),b.readEnum(SkyAccess.class),b.readVarLong(),
            b.readUnsignedByte(),b.readVarLong(),b.readUnsignedByte(),b.readVarLong()));

    /** The server matches the exact offer on this connection. Local AI uses the direct three-argument form. */
    public record SkyAction(UUID session, long tick, Action action, long view, long sequence) implements CustomPacketPayload {
        public SkyAction(UUID session,long tick,Action action) { this(session,tick,action,0,0); }
        public static final Type<SkyAction> TYPE = new Type<>(Identifier.parse("myriad:sky_action_v2"));
        public static final StreamCodec<FriendlyByteBuf,SkyAction> CODEC = StreamCodec.ofMember((r,b)->{
            b.writeUUID(r.session);
            b.writeVarLong(r.tick);
            b.writeEnum(r.action);
            b.writeVarLong(r.view);
            b.writeVarLong(r.sequence);
        }, b -> new SkyAction(b.readUUID(),b.readVarLong(),b.readEnum(Action.class),b.readVarLong(),b.readVarLong()));
        @Override public Type<SkyAction> type() { return TYPE; }
    }
}
