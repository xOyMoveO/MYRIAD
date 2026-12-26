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
            double close=v.mode()==3?1:Math.clamp((18-v.assembly())/12.0,0,1);
            for (int sign:new int[]{-1,1}) {
                part(e,"qinuo_garb_arm",sign*(.72-.29*close),-.47+.18*close,-.76+.08*kick,1.15f);
                if (close>.48) part(e,"qinuo_garb_pod",sign*.41,-.24,-1+.08*kick,(float)close);
            }
        }
        if (v.mode()!=3) {
            if (raise>.08) for (int sign:new int[]{-1,1})
                part(e,"qinuo_garb_pod",sign*(.72-.37*raise),.10,-1.36,(float)raise);
            stack.translate(side*(.32-.23*raise),-.32+.14*tilt+.13*raise,-.67+.075*kick-.19*raise);
            stack.rotate(Axis.YP.rotation((float)(side*(.19+.98*raise+.28*tilt))));
            stack.rotate(Axis.ZP.rotation((float)(side*(-.06+.76*tilt+.48*raise))));
            stack.rotate(Axis.XP.rotation((float)(.11+.09*kick)));
            stack.translate(0,.11,-.10);
            int form=raise>.4?((int)(t*8)+v.gun())%4:v.gun();
            part(e,GUNS[form],0,0,0,.78f);
            part(e,"orbit_mag",side*.17*drop,-.15-.44*drop,-.10,.78f);
        }
        stack.popPose();
        return true;
    }
}
