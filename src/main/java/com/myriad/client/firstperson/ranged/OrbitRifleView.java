package com.myriad.client.firstperson.ranged;

import com.myriad.character.skills.qinuo.OrbitRules;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.platform.*;
import com.myriad.client.state.QinuoClient;
import com.myriad.registry.ModItems;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;

/** Coordinates relative to the pistol grip. No gameplay changes during inspection. */
public final class OrbitRifleView {
    private static final String[] GUNS={"orbit_rifle","orbit_pierce","orbit_suppress","orbit_rail"};
    private static int inspect=-100;
    private OrbitRifleView() {}
    public static void inspect() { inspect=Minecraft.getInstance().player.tickCount; }
    public static void interrupt() { inspect=-100; }
    private static void part(HandRenderContext e,String id,double x,double y,double z,float scale) {
        var stack=e.getPoseStack();
        var item=e.getItemStack().copy();
        item.set(DataComponents.ITEM_MODEL,Identifier.parse("myriad:"+id));
        stack.pushPose();
        stack.translate(x,y,z);
        stack.scale(scale,scale,scale);
        ClientItemRenderer.submit(Minecraft.getInstance().player,item,ItemDisplayContext.NONE,stack,e.getSubmitNodeCollector(),e.getPackedLight());
        stack.popPose();
    }
    public static boolean render(HandRenderContext e) {
        var p=Minecraft.getInstance().player;
        var v=QinuoClient.view();
        if (v==null || e.isCanceled() || e.getHand()!=InteractionHand.MAIN_HAND || !e.getItemStack().is(ModItems.ORBIT.get())) return false;
        e.setCanceled(true);
        if (v.remote()) return true;
        double time=p.tickCount+e.getPartialTick(),t=Math.clamp((time-inspect)/75,0,1);
        double raise=Math.sin(t*Math.PI);
        double kick=v.recoil()/4.0*(v.gun()==3?1.6:1);
        double load=v.reload()>0?(v.reload()-1.0)/OrbitRules.Gun.values()[v.source()].reload:0;
        double tilt=Math.sin(Math.PI*load);
        double drop=Math.sin(Math.PI*Math.clamp(load/.68,0,1));
        double side=p.getMainArm()==HumanoidArm.LEFT?-1:1;
        boolean reduced=LobbyClient.reducedMotion();
        if (reduced) kick*=.25;
        var stack=e.getPoseStack();
        stack.pushPose();
        WeaponMicroMotion.apply(e,reduced?.08:.35,raise>0 || kick>0 || load>0);
        if (v.mode()==3 || v.assembly()>0) {
            float lock=QinuoClient.armor(p,e.getPartialTick());
            float close=QinuoClient.phase(lock,.16f,.62f);
            float rack=QinuoClient.phase(lock,.32f,.74f);
            float barrel=QinuoClient.phase(lock,.58f,.92f);
            for (int sign:new int[]{-1,1}) {
                stack.pushPose();
                double gap=reduced?0:1-close;
                stack.translate(sign*(.58+.44*gap),-.38-.37*gap,-.87+.042*kick);
                stack.rotate(Axis.ZP.rotation((float)(sign*.53*gap)));
                stack.rotate(Axis.YP.rotation((float)(sign*.29)));
                stack.rotate(Axis.XP.rotation(.16f));
                if (close>0) part(e,"qinuo_garb_arm",0,0,0,.69f*close);
                if (rack>0) part(e,"qinuo_garb_pod",sign*(1-rack)*.22,.06,-.22,rack*.59f);
                if (barrel>0) part(e,sign<0?"orbit_suppress":"orbit_rail",0,.08,-.17-.31*barrel,.56f*barrel);
                if (v.mode()==3 && v.w()>68) {
                    stack.rotate(Axis.YP.rotation((float)(sign*Math.sin((80-v.w())*.28))));
                    part(e,"qinuo_garb_blade",0,.12,-.81,1.42f);
                }
                stack.popPose();
            }
        }
        if (v.mode()!=3) {
            if (v.assembly()>0) {
                float lower=QinuoClient.phase(QinuoClient.armor(p,e.getPartialTick()),0,.45f);
                stack.translate(side*.25*lower,-.9*lower,.16*lower);
            }
            if (raise>.08) for (int sign:new int[]{-1,1}) {
                stack.pushPose();
                stack.translate(sign*(1.13-.53*raise),.31+.07*raise,-1.46);
                stack.rotate(Axis.YP.rotation((float)(Math.PI-sign*(.23+.09*raise))));
                stack.rotate(Axis.XP.rotation(-.29f));
                part(e,sign<0?"orbit_falcon":"orbit_chongming",0,0,0,(float)(raise*.49));
                stack.popPose();
            }
            stack.translate(side*(.412-.202*raise),-.329+.14*tilt+.18*raise,-.796+.075*kick-.37*raise);
            stack.rotate(Axis.YP.rotation((float)(side*(.152+1.17*raise+.28*tilt))));
            stack.rotate(Axis.ZP.rotation((float)(side*(-.06+.76*tilt+.29*raise))));
            stack.rotate(Axis.XP.rotation((float)(.11+.09*kick)));
            // Place the trigger in the palm. The magazine and well share this local basis.
            stack.translate(0,.103,-.108);
            int form=raise>.4?((int)(t*8)+v.gun())%4:v.gun();
            part(e,GUNS[form],0,0,0,.78f);
            stack.translate(side*.17*drop,-.14-.44*drop,-.112-.052*drop);
            stack.rotate(Axis.XP.rotation(-.122f));
            part(e,"orbit_mag",0,0,0,.78f);
        }
        stack.popPose();
        return true;
    }
}
