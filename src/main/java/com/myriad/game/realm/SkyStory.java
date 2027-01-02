package com.myriad.game.realm;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Per-seat story beats. No location, opponent data, combat grants or saved character flags. */
public final class SkyStory {
    public enum Cue { FIRST, WARDEN, FALL, COURT, ARCHIVE, REVISIT }
    private record Line(Cue cue,long expires) {}
    private static final class Reader {
        final EnumSet<Cue> heard=EnumSet.noneOf(Cue.class);
        final ArrayDeque<Line> pending=new ArrayDeque<>();
        long next;
        double takeoff=Double.NaN;
        void cue(Cue cue,long now) {
            if (heard.add(cue)) pending.addLast(new Line(cue,now+300));
        }
    }
    private final Map<UUID,Reader> readers=new HashMap<>();

    public static String key(String hero,Cue cue,long now) {
        String event=cue.name().toLowerCase(Locale.ROOT);
        boolean featured=switch (hero) {
            case "qinuo" -> cue==Cue.ARCHIVE;
            case "keheng" -> cue==Cue.WARDEN;
            case "jie" -> cue==Cue.COURT;
            case "yunsheng" -> cue==Cue.FIRST;
            case "rivet" -> cue==Cue.FALL;
            default -> false;
        };
        if (featured) return event+"_"+hero;
        if (cue==Cue.FIRST && now>=SkyAccess.TEMPLE_TICK) return "late";
        if (cue==Cue.ARCHIVE && now>=30*1200) return "night";
        return event;
    }

    void enter(ServerPlayer player,long now) {
        if (player instanceof AiHeroPlayer) return;
        var reader=readers.computeIfAbsent(player.getUUID(),id->new Reader());
        reader.takeoff=Double.NaN;
        reader.cue(reader.heard.contains(Cue.COURT)?Cue.REVISIT:Cue.COURT,now);
    }

    void inspect(ServerPlayer player,long now) {
        if (!(player instanceof AiHeroPlayer)) readers.computeIfAbsent(player.getUUID(),id->new Reader()).cue(Cue.ARCHIVE,now);
    }

    void tick(ServerPlayer p,SkyEncounter.Layout map,SkyEncounter.Snapshot state,boolean danger) {
        if (p instanceof AiHeroPlayer || p.getCamera()!=p) return;
        var reader=readers.computeIfAbsent(p.getUUID(),id->new Reader());
        long now=state.tick();
        if (!reader.heard.contains(Cue.FIRST)) {
            reader.cue(Cue.FIRST,now);
            reader.next=now+24; // Give the arrival announcement its own beat.
        }
        if ((state.phase()==SkyEncounter.Phase.RINGS || state.phase()==SkyEncounter.Phase.WARDEN)
                && Math.abs(p.getY()-map.center().y)<5 && p.position().distanceToSqr(map.center())<=144)
            reader.cue(Cue.WARDEN,now);
        if (p.onGround()) {
            var floor=BlockPos.containing(p.position().add(0,-.05,0));
            reader.takeoff=RealmTerrain.supports(p.level(),floor) ? p.getY() : Double.NaN;
        } else if (p.fallDistance>2 && p.getY()<reader.takeoff-2) reader.cue(Cue.FALL,now);
        while (!reader.pending.isEmpty() && reader.pending.getFirst().expires<now) reader.pending.removeFirst();
        if (reader.pending.isEmpty() || now<reader.next || danger || p.hurtTime>0 || !CloudforgeEvents.canAct(p)) return;
        String hero=PlayerDataProvider.get(p).getCharacterId();
        if (hero==null || hero.isBlank()) return;
        var cue=reader.pending.removeFirst().cue;
        var topic=key(hero,cue,now);
        var name=Component.translatable("character.myriad."+hero);
        // Ordinary private chat, never a title, action bar or team broadcast.
        p.sendSystemMessage(Component.translatable("realmfall.sky.dialogue",name,
                Component.translatable("realmfall.sky.line."+topic),
                Component.translatable("realmfall.sky.law."+topic)));
        reader.next=now+60;
    }

    void leave(UUID seat) {
        var reader=readers.get(seat);
        if (reader!=null) {
            reader.pending.clear();
            reader.takeoff=Double.NaN;
        }
    }
    void clear() { readers.clear(); }
}
