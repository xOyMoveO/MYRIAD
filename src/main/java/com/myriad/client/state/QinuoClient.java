package com.myriad.client.state;

import com.myriad.client.ClientDataHolder;
import com.myriad.network.Packets;
import com.myriad.network.payload.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

public final class QinuoClient {
    private QinuoClient() {}
    private record Armor(float progress,long tick) {}
    private static final java.util.Map<Integer,Armor> armor=new java.util.HashMap<>();
    public static void armor(int id,float progress,long tick) { armor.put(id,new Armor(progress,tick)); }
    public static float armor(int id,long tick) {
        var a=armor.get(id);
        return a!=null && tick>=a.tick && tick-a.tick<=5?a.progress:0;
    }
    private static QinuoViewPayload state;
    private static long generation;
    private static long formation;
    private static int age;
    private static Object level;
    public static void reset() { state=null; generation=formation=0; level=null; armor.clear(); }
    public static void receive(QinuoViewPayload packet) {
        if (!packet.valid() || packet.sequence()<generation) return;
        if (generation!=packet.sequence()) formation=0;
        generation=packet.sequence();
        age=0;
        level=Minecraft.getInstance().level;
        state=packet.mode()<0?null:packet;
    }
    public static QinuoViewPayload view() {
        var panel = com.myriad.client.RespawnSpectatorView.panel();
        if (panel != null) return panel.qinuo();
        var mc=Minecraft.getInstance();
        return level==mc.level && mc.player!=null && mc.player.isAlive() && !mc.player.isSpectator()
                && ClientDataHolder.modEnabled() && "qinuo".equals(ClientDataHolder.characterId()) ? state:null;
    }
    public static Vec3 eye() {
        var v=view();
        return v!=null && v.remote()?v.eye():null;
    }
    public static boolean press(int key) {
        if (!"qinuo".equals(ClientDataHolder.characterId())) return false;
        if (key!=6) com.myriad.client.firstperson.ranged.OrbitRifleView.interrupt();
        var v=view();
        if (v==null) return true;
        if (key==1 && v.mode()==0) formation=v.sequence();
        if (key==6) {
            if (formation!=v.sequence()) return true;
            formation=0;
        }
        Packets.sendToServer(new QinuoInputPayload(v.sequence(),key));
        return true;
    }
    public static void tick(Minecraft mc) {
        if (++age>15 || level!=mc.level) state=null;
        // A rebound key can lose its native release when the binding is restored or focus changes.
        if (formation!=0 && !com.myriad.MyriadClient.KEY_SKILL_W.isDown()) press(6);
        if (view()!=null && mc.gui.screen()==null && mc.options.keyAttack.isDown()) press(5);
    }
    public static String icon(String id) {
        var v=view();
        if (v==null || v.mode()==0 || !(id.equals("qinuo_authorize") || id.equals("qinuo_formation"))) return id;
        boolean q=id.equals("qinuo_authorize");
        return "qinuo_"+switch(v.mode()) {
            case 1 -> q?"sweep":"shift";
            case 2 -> q?"piercer":"brace";
            case 3 -> q?"star":"blades";
            default -> q?"blast":"rotate";
        };
    }
}
