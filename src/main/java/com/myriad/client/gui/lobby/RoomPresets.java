package com.myriad.client.gui.lobby;

import com.google.gson.Gson;
import com.myriad.network.RoomProtocol.View;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;

/** Local-only v2 slots. Legacy AI invitation plans are never parsed as room plans. */
final class RoomPresets {
    private static final Gson JSON=new Gson();
    private record FileData(int version,List<String> slots) {}
    private final Path file;
    private final List<String> slots=new ArrayList<>(Collections.nCopies(3,""));
    private boolean damaged;
    RoomPresets(Minecraft mc,View view) {
        this(mc.gameDirectory.toPath().resolve("config").resolve("myriad-room-v2-"+mc.player.getUUID()
                +"-"+(view.duel()?"duel":"lane")+"-"+view.seats().size()+".json"));
    }
    RoomPresets(Path path) {
        file=path;
        if (!Files.exists(file)) return;
        try {
            if (Files.size(file)>16384) throw new IllegalArgumentException();
            var data=JSON.fromJson(Files.readString(file),FileData.class);
            if (data.version!=2 || data.slots.size()!=3 || data.slots.stream().anyMatch(s->s==null || s.length()>1024))
                throw new IllegalArgumentException();
            slots.clear(); slots.addAll(data.slots);
        } catch (Exception ex) { damaged=true; }
    }
    boolean damaged() { return damaged; }
    String get(int i) { return slots.get(i); }
    boolean save(int i,View v) {
        if (damaged) return false;
        var entries=new StringJoiner(";");
        entries.add(v.takeover()==null?"off":v.takeover().encode());
        for (var s:v.seats()) entries.add(s.bot()==null?"-":s.bot().encode());
        var copy=new ArrayList<>(slots);
        copy.set(i,entries.toString());
        try {
            Files.createDirectories(file.getParent());
            var tmp=Files.createTempFile(file.getParent(),"room-",".tmp");
            try {
                Files.writeString(tmp,JSON.toJson(new FileData(2,copy)));
                Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(tmp); }
            slots.set(i,copy.get(i));
            return true;
        } catch (Exception ex) { return false; }
    }
}
