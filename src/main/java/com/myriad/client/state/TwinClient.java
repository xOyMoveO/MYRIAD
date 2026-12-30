package com.myriad.client.state;

import com.myriad.MyriadClient;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.client.gui.lobby.TwinWheel;
import com.myriad.client.ClientDataHolder;
import com.myriad.network.Packets;
import com.myriad.network.payload.*;
import net.minecraft.client.Minecraft;

public final class TwinClient {
    private TwinClient() {}
    private static TwinViewPayload state;
    private static long generation,serial;
    private static int held,age;
    private static Object level;
    private record Costume(TwinPosePayload pose,long expires) {}
    private static final java.util.Map<Integer,Costume> COSTUMES=new java.util.HashMap<>();
    public static void costume(TwinPosePayload pose) {
        var world=Minecraft.getInstance().level;
        if (world!=null) COSTUMES.put(pose.entity(),new Costume(pose,world.getGameTime()+8));
    }
    public static TwinPosePayload pose(int id) {
        var target=COSTUMES.get(id);
        return target==null?null:target.pose();
    }
    public static void reset() { COSTUMES.clear(); state=null; clearPress(); generation=0; level=null; }
    public static void receive(TwinViewPayload v) {
        if (v.sequence()<generation) return;
        if (v.sequence()!=generation || v.body()<0) clearPress();
        generation=v.sequence();
        state=v.body()<0?null:v;
        level=Minecraft.getInstance().level;
        age=0;
    }
    public static TwinViewPayload view() {
        var panel = com.myriad.client.RespawnSpectatorView.panel();
        if (panel != null) return panel.twin();
        return level==Minecraft.getInstance().level && ClientDataHolder.modEnabled()
                && "huzuo".equals(ClientDataHolder.characterId())?state:null;
    }
    public static boolean press(int key) {
        if (!"huzuo".equals(ClientDataHolder.characterId())) return false;
        if (view()==null || com.myriad.client.RespawnSpectatorView.isActive()) return true;
        if (key==4) {
            var mc = Minecraft.getInstance();
            if (held!=0 || !TwinWheel.available(mc) || state.solo()>0 || state.orderMask()==0) return true;
            // Shift+special toggles immediately on the server, never select a second order.
            held = mc.player.isShiftKeyDown() ? -1 : 1;
        }
        com.myriad.client.firstperson.dagger.OperaView.interrupt();
        Packets.sendToServer(new TwinInputPayload(generation,++serial,key,ClientPreferences.Option.TWIN_INHERIT.on()));
        return true;
    }
    private static void clearPress() {
        held = 0;
        TwinWheel.close();
    }

    private static boolean finish(boolean cancel) {
        if (held == 0) return false;
        int key = TwinRules.DISMISS;
        if (held > 0 && !cancel && TwinWheel.available(Minecraft.getInstance()) && state != null
                && state.solo() == 0 && state.orderMask() != 0) {
            key = TwinWheel.isOpen() ? TwinWheel.selection() : TwinRules.TAP;
        }
        clearPress();
        if (level == Minecraft.getInstance().level && ClientDataHolder.modEnabled())
            Packets.sendToServer(new TwinInputPayload(generation, ++serial, key, ClientPreferences.Option.TWIN_INHERIT.on()));
        return true;
    }

    public static boolean release() { return finish(false); }
    public static void cancel() { finish(true); }

    public static void tick(Minecraft mc) {
        if (mc.level==null) COSTUMES.clear();
        else COSTUMES.values().removeIf(v->mc.level.getGameTime()>=v.expires());
        if (++age>15 || level!=mc.level) { cancel(); state=null; }
        if (held!=0) {
            if (view()==null || !TwinWheel.available(mc) || state==null || state.solo()>0 || held>200) cancel();
            else if (!MyriadClient.KEY_SKILL_F.isDown()) release();
            else if (held > 0 && ++held == TwinRules.HOLD_TICKS + 1) {
                if (mc.gui.hud.isHidden()) cancel();
                else TwinWheel.open();
            }
        }
        if (view()==null) return;
        if (mc.gui.screen()==null && mc.options.keyAttack.isDown()) press(5);
    }
    public static String icon(String id) {
        var v=view();
        if (v==null) return id;
        if (v.solo()>0 && (id.equals("huzuo_opening") || id.equals("huzuo_curtain"))) return v.body()==1?"huzuo_hunt":"huzuo_farewell";
        if (id.equals("huzuo_dart") && (v.recast()&1)!=0) return "huzuo_pull";
        if (v.body()==0) return id;
        return switch(id) {
            case "huzuo_dart" -> "huzuo_stab";
            case "huzuo_double" -> "huzuo_veil";
            case "huzuo_bridge" -> "huzuo_leap";
            case "huzuo_masks" -> "huzuo_shadow";
            default -> id;
        };
    }
}
