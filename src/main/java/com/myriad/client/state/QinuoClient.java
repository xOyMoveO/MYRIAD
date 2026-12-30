package com.myriad.client.state;

import com.myriad.client.ClientDataHolder;
import com.myriad.network.Packets;
import com.myriad.network.payload.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import com.myriad.registry.ModItems;
import net.minecraft.world.phys.Vec3;

public final class QinuoClient {
    private QinuoClient() {}
    private record Armor(float progress,long tick) {}
    private static final java.util.Map<Integer,Armor> armor=new java.util.HashMap<>();
    public static void armor(int id,float progress,long tick) { armor.put(id,new Armor(progress,tick)); }
    // The owner receives the remaining windup every two ticks. Observers see
    // the shield pulse every three. Interpolate only between those updates.
    public static float armor(AbstractClientPlayer actor, float partial) {
        if (!actor.isAlive() || actor.isSpectator() || !ClientDataHolder.modEnabled()
                || !actor.getMainHandItem().is(ModItems.ORBIT.get())) return 0;
        if (actor==Minecraft.getInstance().player && state!=null && actor.level()==level) {
            if (state.mode()==3) return 1;
            if (state.assembly()<=0) return 0;
            return Math.clamp((18-state.assembly()+Math.min(2, Math.max(0,age-1)+partial))/18f,0f,1f);
        }
        var a=armor.get(actor.getId());
        if (a==null) return 0;
        long elapsed=actor.level().getGameTime()-a.tick;
        if (elapsed>5 || elapsed < -3) return 0;
        return Math.clamp(a.progress+Math.clamp(elapsed+partial,0f,3f)/18f,0f,1f);
    }

    public static float phase(float progress, float start, float end) {
        float f=Math.clamp((progress-start)/(end-start),0f,1f);
        return f*f*(3-2*f);
    }

    public static float armorScale(float progress) {
        return 1+phase(progress,.04f,.88f);
    }

    public static float scale(AbstractClientPlayer actor,float partial) {
        return armorScale(armor(actor,partial));
    }
    private static QinuoViewPayload state;
    private static long generation;
    private static long formation;
    private static int age;
    private static Object level;
    public static void reset() {
        RemotePilot.release();
        state=null; generation=formation=0; level=null; armor.clear();
        com.myriad.client.firstperson.ranged.OrbitPoseTracker.resetAll();
    }
    public static void receive(QinuoViewPayload packet) {
        if (!packet.valid() || packet.sequence()<generation) return;
        if (generation!=packet.sequence()) formation=0;
        generation=packet.sequence();
        age=0;
        level=Minecraft.getInstance().level;
        state=packet.mode()<0?null:packet;
        RemotePilot.update(state);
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
        if (v == state && (!v.remote() || RemotePilot.active()))
            Packets.sendToServer(RemotePilot.command(v.sequence(), key));
        return true;
    }
    public static void tick(Minecraft mc) {
        if (mc.level==null) armor.clear();
        else armor.values().removeIf(a->mc.level.getGameTime()-a.tick>5);
        if (++age>15 || level!=mc.level || mc.player==null || !mc.player.isAlive() || mc.player.isSpectator()) state=null;
        if (state == null || view() != state) RemotePilot.release();
        else RemotePilot.flush();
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
