package com.myriad.client.gui.astral;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

/** Sidecar bookmarks contain opaque local keys only. Native servers.dat owns connection details. */
public final class ServerBookmarks {
    private final Path file=Minecraft.getInstance().gameDirectory.toPath().resolve("config/myriad-servers.txt");
    private final Set<String> keys=new LinkedHashSet<>();
    private boolean writable=true;
    public ServerBookmarks() {
        if(!Files.exists(file)) return;
        try { keys.addAll(Files.readAllLines(file)); }
        catch (IOException ex) { writable=false; }
    }
    public boolean has(ServerData d) { return d!=null && keys.contains(ReturnTargets.key(d.ip)); }
    public boolean toggle(ServerData d) {
        if(!writable || d==null) return false;
        var next=new LinkedHashSet<>(keys);
        String key=ReturnTargets.key(d.ip);
        if(!next.remove(key)) next.add(key);
        try {
            Files.createDirectories(file.getParent());
            var temp=Files.createTempFile(file.getParent(),"servers",".tmp");
            try {
                Files.write(temp,next);
                Files.move(temp,file,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp); }
            keys.clear(); keys.addAll(next);
            return true;
        } catch(IOException ex) { return false; }
    }
}
