package com.myriad.client.firstperson.dagger;

import com.mojang.math.Axis;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.platform.*;
import com.myriad.client.state.TwinClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;

public final class OperaView {
    private OperaView() {}
    private static int inspect=-100;
    public static void inspect() { inspect=Minecraft.getInstance().player.tickCount; }
    public static void interrupt() { inspect=-100; }
    private static void part(HandRenderContext e,String id,float scale) {
        var stack=e.getPoseStack();
        var item=e.getItemStack().copy();
        item.set(DataComponents.ITEM_MODEL,Identifier.parse("myriad:"+id));
        stack.pushPose();
        stack.scale(scale,scale,scale);
        ClientItemRenderer.submit(Minecraft.getInstance().player,item,ItemDisplayContext.NONE,stack,e.getSubmitNodeCollector(),e.getPackedLight());
        stack.popPose();
    }
    public static boolean render(HandRenderContext e) {
        var v=TwinClient.view();
        if (v==null || e.isCanceled() || e.getHand()!=InteractionHand.MAIN_HAND || !e.getItemStack().is(ModItems.RED_THREAD.get())) return false;
        e.setCanceled(true);
        var p=Minecraft.getInstance().player;
        boolean wei=v.body()==1,reduced=LobbyClient.reducedMotion();
        float time=p.tickCount+e.getPartialTick();
        double t=Math.clamp((time-inspect)/60,0,1),lift=Math.sin(Math.PI*t);
        double swing=Math.sin(Math.PI*Math.sqrt(e.getSwingProgress()));
        double transition=!com.myriad.client.state.ClientPreferences.Option.TWIN_TRANSITION.on() || v.duration()==0?0:Math.sin(Math.PI*Math.clamp((v.progress()-e.getPartialTick())/v.duration(),0,1));
        int hand=p.getMainArm()==HumanoidArm.LEFT?-1:1;
        var stack=e.getPoseStack();
        stack.pushPose();
        WeaponMicroMotion.apply(e,reduced?.06:.3,lift>0 || swing>0 || transition>0);
        for (int i=0;i<=(wei?1:0);i++) {
            int side=i==0?hand:-hand;
            double cut=swing*(!wei || v.attack()==0 || i==v.attack()%2?1:.16);
            if (reduced) cut*=.42;
            stack.pushPose();
            stack.translate(side*(.397-.234*lift-.225*cut),-.32-.16*e.getEquipProgress()+.15*lift+.12*cut-.16*transition,-.72-.21*lift-.24*cut);
            stack.rotate(Axis.YP.rotation((float)(side*(.22+.55*cut))));
            stack.rotate(Axis.ZP.rotation((float)(side*(.22+.86*cut+.50*lift))));
            stack.rotate(Axis.XP.rotation((float)(-.68+.49*lift-.55*cut)));
            if (!reduced) stack.rotate(Axis.YP.rotation((float)(side*2*Math.PI*t)));
            part(e,wei?(i==0?"opera_long":"opera_short"):"red_thread",wei?.56f:.69f);
            stack.popPose();
        }
        if (lift>.01 || transition>.01 && !reduced) {
            stack.pushPose();
            double a=Math.max(lift,reduced?0:transition);
            stack.translate(-hand*(.57-.225*a),-.18+.28*a,-.81);
            stack.rotate(Axis.ZP.rotation((float)(hand*(1-a))));
            part(e,wei?"opera_zuo_mask":"opera_wei_mask",(float)(a*.37));
            stack.popPose();
        }
        stack.popPose();
        return true;
    }
}
