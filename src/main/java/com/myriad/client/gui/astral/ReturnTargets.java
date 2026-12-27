package com.myriad.client.gui.astral;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.world.level.storage.LevelResource;

/** Only remember successful joins. A previously saved server must still exist in the native list. */
public final class ReturnTargets {
    private ReturnTargets() {}
    private static Path file(Minecraft mc,boolean server) {
        return mc.gameDirectory.toPath().resolve("config/myriad-last-"+(server?"server":"world")+".txt");
    }
    static String key(String address) {
        return UUID.nameUUIDFromBytes(address.getBytes(StandardCharsets.UTF_8)).toString();
    }
    public static void remember(Minecraft mc) {
        if(!Astral.title()) return;
        var local=mc.getSingleplayerServer();
        var data=mc.getCurrentServer();
        String value;
        if (local!=null) value=local.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString();
        else if (data!=null && !data.isRealm() && !data.isLan()) value=key(data.ip);
        else return;
        try {
            Path path=file(mc,local==null);
            Files.createDirectories(path.getParent());
            Files.writeString(path,value);
        } catch (java.io.IOException e) {
            com.mojang.logging.LogUtils.getLogger().warn("Failed to save quick return target",e);
        }
    }
    private static String read(Minecraft mc,boolean server) {
        try {
            Path path=file(mc,server);
            if (Files.isRegularFile(path) && Files.size(path)<1024) return Files.readString(path);
        } catch (java.io.IOException ignored) {}
        return "";
    }
    public static String world(Minecraft mc) {
        String id=read(mc,false);
        if (id.isBlank() || id.equals(".") || id.equals("..") || id.contains("/") || id.contains("\\") || id.indexOf(0)>=0) return null;
        try { return mc.getLevelSource().levelExists(id)?id:null; }
        catch (RuntimeException invalid) { return null; }
    }
    public static ServerData server(Minecraft mc) {
        String id=read(mc,true);
        if(id.isBlank() || !mc.allowsMultiplayer() || !mc.options.skipMultiplayerWarning) return null;
        var list=new ServerList(mc);
        list.load();
        for(int i=0;i<list.size();i++) if(key(list.get(i).ip).equals(id)) return list.get(i);
        return null;
    }
    public static void reconnect(Screen parent,Runnable fallback) {
        Minecraft mc=Minecraft.getInstance();
        var target=server(mc);
        if(target==null || !ServerAddress.isValidAddress(target.ip)) { fallback.run(); return; }
        ConnectScreen.startConnecting(parent,mc,ServerAddress.parseString(target.ip),target,false,null);
    }
}
